/*
    Copyright © 2022 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "appmanager.h"

#include "src/widget/tool/messageboxmanager.h"
#include "src/persistence/settings.h"
#include "src/persistence/toxsave.h"
#include "src/persistence/credentialstore.h"
#include "src/persistence/profile.h"
#include "src/ipc.h"
#include "src/persistence/lockerase.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/locksession.h"
#include "src/persistence/spacefiles.h"
#include "src/persistence/spaces.h"
#include "src/model/air/airshare.h"
#include "src/model/links/linkrouter.h"
#include "src/widget/air/airstartlock.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"
#include "src/nexus.h"
#include "src/platform/apprestart.h"
#include "src/platform/fileopenrouter.h"
#include "src/platform/interfacescale.h"
#include "src/widget/nativeframeguard.h"
#include "src/widget/screenrateanimationdriver.h"
#include "src/widget/style.h"
#include "src/widget/widget.h"
#include "src/video/camerasource.h"

#if defined(Q_OS_UNIX)
#include "src/platform/posixsignalnotifier.h"
#endif
#if defined(Q_OS_MACOS)
#include "src/platform/appnap.h"
#endif

#include <QApplication>
#include <QFontDatabase>
#include <QCommandLineParser>
#include <QDialog>
#include <QDir>
#include <QObject>

namespace
{
// logMessageHandler and associated data must be static due to qInstallMessageHandler's
// inability to register a void* to get back to a class
#ifdef LOG_TO_FILE
QAtomicPointer<FILE> logFileFile = nullptr;
QList<QByteArray>* logBuffer =
    new QList<QByteArray>(); // Store log messages until log file opened
QMutex* logBufferMutex = new QMutex();
#endif

void logMessageHandler(QtMsgType type, const QMessageLogContext& ctxt, const QString& msg)
{
    // KHANDAQ (task 18, D7; docs/DESIGN-spaces.md 9.11): while a second space is live the log takes no line at all,
    // so that nothing of it (its folder, its contacts, what it did) is written where the main space reads.
    if (Spaces::live()) {
        return;
    }
    // Silence qWarning spam due to bug in QTextBrowser (trying to open a file for base64 images)
    if (QString::fromUtf8(ctxt.function) == QString("virtual bool QFSFileEngine::open(QIODevice::OpenMode)")
        && msg == QString("QFSFileEngine::open: No file name specified")) {
        return;
    }
    if (msg.startsWith("Unable to find any suggestion for")) {
        // Prevent sonnet's complaints from leaking user chat messages to logs
        return;
    }

    if (msg == QString("attempted to send message with network family 10 (probably IPv6) on IPv4 socket")) {
        // non-stop c-toxcore spam for IPv4 users: https://github.com/TokTok/c-toxcore/issues/1432
        return;
    }

    QRegExp snoreFilter{QStringLiteral("Snore::Notification.*was already closed")};
    if (type == QtWarningMsg
        && msg.contains(snoreFilter))
    {
        // snorenotify logs this when we call requestCloseNotification correctly. The behaviour still works, so we'll
        // just mask the warning for now. The issue has been reported upstream:
        // https://github.com/qTox/qTox/pull/6073#pullrequestreview-420748519
        return;
    }

    QString file = QString::fromUtf8(ctxt.file);
    // We're not using QT_MESSAGELOG_FILE here, because that can be 0, NULL, or
    // nullptr in release builds.
    QString path = QString(__FILE__);
    path = path.left(path.lastIndexOf('/') + 1);
    if (file.startsWith(path)) {
        file = file.mid(path.length());
    }

    // Time should be in UTC to save user privacy on log sharing
    QTime time = QDateTime::currentDateTime().toUTC().time();
    QString LogMsg =
        QString("[%1 UTC] %2:%3 : ").arg(time.toString("HH:mm:ss.zzz")).arg(file).arg(ctxt.line);
    switch (type) {
    case QtDebugMsg:
        LogMsg += "Debug";
        break;
    case QtInfoMsg:
        LogMsg += "Info";
        break;
    case QtWarningMsg:
        LogMsg += "Warning";
        break;
    case QtCriticalMsg:
        LogMsg += "Critical";
        break;
    case QtFatalMsg:
        LogMsg += "Fatal";
        break;
    default:
        break;
    }

    LogMsg += ": " + msg + "\n";
    QByteArray LogMsgBytes = LogMsg.toUtf8();
    fwrite(LogMsgBytes.constData(), 1, LogMsgBytes.size(), stderr);

#ifdef LOG_TO_FILE
#if (QT_VERSION >= QT_VERSION_CHECK(5, 14, 0))
    FILE* logFilePtr = logFileFile.loadRelaxed(); // atomically load the file pointer
#else
    FILE* logFilePtr = logFileFile.load(); // atomically load the file pointer
#endif
    if (!logFilePtr) {
        logBufferMutex->lock();
        if (logBuffer)
            logBuffer->append(LogMsgBytes);

        logBufferMutex->unlock();
    } else {
        logBufferMutex->lock();
        if (logBuffer) {
            // empty logBuffer to file
            foreach (QByteArray bufferedMsg, *logBuffer)
                fwrite(bufferedMsg.constData(), 1, bufferedMsg.size(), logFilePtr);

            delete logBuffer; // no longer needed
            logBuffer = nullptr;
        }
        logBufferMutex->unlock();

        fwrite(LogMsgBytes.constData(), 1, LogMsgBytes.size(), logFilePtr);
        fflush(logFilePtr);
    }
#endif
}

} // namespace

QtMessageHandler AppManager::messageHandler()
{
    return logMessageHandler;
}

AppManager::AppManager(int& argc, char** argv)
    : qapp((preConstructionInitialization(argc > 0 ? argv[0] : nullptr),
            new QApplication(argc, argv)))
    , messageBoxManager(new MessageBoxManager(nullptr))
    , settings(new Settings(*messageBoxManager))
    , ipc(new IPC(settings->getCurrentProfileId()))
{
}

void AppManager::preConstructionInitialization(const char* argv0)
{
#if (QT_VERSION >= QT_VERSION_CHECK(5, 6, 0))
    QApplication::setAttribute(Qt::AA_EnableHighDpiScaling);
    QApplication::setAttribute(Qt::AA_UseHighDpiPixmaps);
#endif
    qInstallMessageHandler(logMessageHandler);
    // The size of the interface chosen in Settings: Qt reads it from the environment when the
    // application object is made, so it is set now, from khandaq.ini.
    InterfaceScale::applyBeforeApplication(argv0);
}

int AppManager::run()
{
#if defined(Q_OS_MACOS)
    // KHANDAQ (beta ideas 2026-11-20): macOS hands a tox: link or a profile file to the app as an
    // event, never as an argument, also the one it launches the app with: the router takes them
    // from the first turn of the loop on and keeps them until a window can take them.
    openRouter.reset(new FileOpenRouter());
    qapp->installEventFilter(openRouter.get());
#endif
#if defined(Q_OS_UNIX)
    // PosixSignalNotifier is used only for terminating signals,
    // so it's connected directly to quit() without any filtering.
    connect(&PosixSignalNotifier::globalInstance(), &PosixSignalNotifier::activated,
                     qapp.get(), &QApplication::quit);
    PosixSignalNotifier::watchCommonTerminatingSignals();
#endif

    qapp->setApplicationName("Khandaq");
    qapp->setOrganizationName("Khandaq");
    qapp->setOrganizationDomain("khandaq.org");
#if QT_VERSION >= QT_VERSION_CHECK(5, 7, 0)
    qapp->setDesktopFileName("org.khandaq.messenger");
#endif
    qapp->setApplicationVersion("\nGit commit: " + QString(GIT_VERSION));

    // KHANDAQ (task 18, D10; DESIGN-spaces.md 11): an erase under way ends before anything of a profile is read, the
    // log among them, whatever stopped the run that began it; the app then starts as at its first start.
    if (LockErase::pending(settings->getPaths().getSettingsDirPath())) {
        const QStringList left = LockErase::finish(LockErase::foldersOf(settings->getPaths()));
        settings->reloadGlobal();
        ipc->setProfileId(settings->getCurrentProfileId());
        if (!left.isEmpty()) {
            qWarning() << "Erase everything:" << left.size() << "entries could not be removed; the next start tries again";
        }
    }

    // KHANDAQ (task 18, D9; DESIGN-spaces.md 3.1): the plain copies a second space left when the app stopped with it
    // open (a crash, a power cut) go before anything else; the space opens only through its PIN, from its store.
    SpaceFiles::removeEveryOpen(settings->getPaths().getSettingsDirPath());

    // Install Unicode 6.1 supporting font
    // Keep this as close to the beginning of `main()` as possible, otherwise
    // on systems that have poor support for Unicode qTox will look bad.
    if (QFontDatabase::addApplicationFont("://font/DejaVuSans.ttf") == -1) {
        qWarning() << "Couldn't load font";
    }
    // The redesign's type, IBM Plex, becomes the application font. This also creates the AirStyle
    // instance here, before any translation callback runs, which must not register handlers.
    AirStyle::installFonts();
    // A control that takes the focus inside a scrolled page comes into view, in every window.
    AirFocus::followIntoView();
#ifdef Q_OS_MACOS
    // KHANDAQ (APP-10): the app's animations once a frame of the screen, 120 Hz on a ProMotion
    // Mac, where Qt steps them at 60 Hz; Qt's 60 Hz under a power saver and reduced motion. Only
    // macOS, where Qt gives a window its frames from the display link: Windows and Linux keep Qt's
    // timer, not measured there.
    animationDriver.reset(new ScreenRateAnimationDriver());
    animationDriver->install();
#endif
#ifdef Q_OS_WIN
    // KHANDAQ (SET-05): Windows erased a window white and drew its title bar light before the first
    // frame of a dark theme. Every window gets the theme's ground and title bar before it shows: the
    // theme of the settings, the start window's too, before AirStyle follows a window.
    Settings* const theme = settings.get();
    nativeFrame.reset(new NativeFrameGuard(
        [theme] { return Style::isDarkTheme(*theme); },
        [](bool dark) {
            const AirStyle& air = AirStyle::instance();
            return air.isDark() == dark ? air.color(AirTokens::Color::Surface)
                                        : AirStyle::paletteColor(air.paletteTheme(), dark, air.paletteBlack(),
                                                                 AirTokens::Color::Surface);
        },
        nullptr));
    connect(&AirStyle::instance(), &AirStyle::changed, nativeFrame.get(), &NativeFrameGuard::prepareAll);
#endif

    QString locale = settings->getTranslation();
    // We need to init the resources in the translations_library explicitely.
    // See https://doc.qt.io/qt-5/resources.html#using-resources-in-a-library
    Q_INIT_RESOURCE(translations);
    Translator::translate(locale);

    // Process arguments
    QCommandLineParser parser;
    parser.setApplicationDescription("Khandaq Messenger, version: " + QString(GIT_VERSION));
    parser.addHelpOption();
    parser.addVersionOption();
    parser.addPositionalArgument("uri", tr("Tox URI to parse"));
    parser.addOption(
        QCommandLineOption(QStringList() << "p"
                                         << "profile",
                           tr("Starts new instance and loads specified profile."),
                           tr("profile")));
    parser.addOption(
        QCommandLineOption(QStringList() << "l"
                                         << "login",
                           tr("Starts new instance and opens the login screen.")));
    parser.addOption(QCommandLineOption(QStringList() << "I"
                                                      << "IPv6",
                                        tr("Sets IPv6 <on>/<off>. Default is ON."),
                                        tr("on/off")));
    parser.addOption(QCommandLineOption(QStringList() << "U"
                                                      << "UDP",
                                        tr("Sets UDP <on>/<off>. Default is ON."),
                                        tr("on/off")));
    parser.addOption(
        QCommandLineOption(QStringList() << "L"
                                         << "LAN",
                           tr(
                               "Sets LAN discovery <on>/<off>. UDP off overrides. Default is ON."),
                           tr("on/off")));
    parser.addOption(QCommandLineOption(QStringList() << "P"
                                                      << "proxy",
                                        tr("Sets proxy settings. Default is NONE."),
                                        tr("(SOCKS5/HTTP/NONE):(ADDRESS):(PORT)")));
    parser.process(*qapp);
    // KHANDAQ (0.2.60): Restart in Settings starts Khandaq again with the network options of this
    // run, so that a proxy given here is not left out of the next.
    QStringList restartArguments;
    for (const QString& name : {QStringLiteral("IPv6"), QStringLiteral("UDP"),
                                QStringLiteral("LAN"), QStringLiteral("proxy")}) {
        if (parser.isSet(name)) {
            restartArguments << QStringLiteral("--") + name << parser.value(name);
        }
    }
    AppRestart::keep(restartArguments);

    if (ipc->isAttached()) {
        connect(settings.get(), &Settings::currentProfileIdChanged, ipc.get(), &IPC::setProfileId);
    } else {
        qWarning() << "Can't init IPC, maybe we're in a jail? Continuing with reduced multi-client functionality.";
    }

#ifdef LOG_TO_FILE
    QString logFileDir = settings->getPaths().getAppCacheDirPath();
    QDir(logFileDir).mkpath(".");

    QString logfile = logFileDir + "khandaq.log";
    FILE* mainLogFilePtr = fopen(logfile.toLocal8Bit().constData(), "a");

    // Trim log file if over 1MB
    if (QFileInfo(logfile).size() > 1000000) {
        qDebug() << "Log file over 1MB, rotating...";

        // close old logfile (need for windows)
        if (mainLogFilePtr)
            fclose(mainLogFilePtr);

        QDir dir(logFileDir);

        // Check if log.1 already exists, and if so, delete it
        if (dir.remove(logFileDir + "khandaq.log.1"))
            qDebug() << "Removed old log successfully";
        else
            qWarning() << "Unable to remove old log file";

        if (!dir.rename(logFileDir + "khandaq.log", logFileDir + "khandaq.log.1"))
            qCritical() << "Unable to move logs";

        // open a new logfile
        mainLogFilePtr = fopen(logfile.toLocal8Bit().constData(), "a");
    }

    if (!mainLogFilePtr)
        qCritical() << "Couldn't open logfile" << logfile;

#if (QT_VERSION >= QT_VERSION_CHECK(5, 14, 0))
    logFileFile.storeRelaxed(mainLogFilePtr); // atomically set the logFile
#else
    logFileFile.store(mainLogFilePtr); // atomically set the logFile
#endif
#endif

    // Windows platform plugins DLL hell fix
    QCoreApplication::addLibraryPath(QCoreApplication::applicationDirPath());
    qapp->addLibraryPath("platforms");

    qDebug() << "commit: " << GIT_VERSION;

    QString profileName;
    bool autoLogin = settings->getAutoLogin();

    uint32_t ipcDest = 0;
    bool doIpc = ipc->isAttached();
    QString eventType, firstParam;
    if (parser.isSet("p")) {
        profileName = parser.value("p");
        if (!Profile::exists(profileName, settings->getPaths())) {
            qWarning() << "-p profile" << profileName + ".tox"
                       << "doesn't exist, opening login screen";
            doIpc = false;
            autoLogin = false;
        } else {
            ipcDest = Settings::makeProfileId(profileName);
            autoLogin = true;
        }
    } else if (parser.isSet("l")) {
        doIpc = false;
        autoLogin = false;
    } else {
        profileName = settings->getCurrentProfile();
    }

    // KHANDAQ (redesign E17): after Log out every start opens the login screen until a login there,
    // whatever the stored password or -p would allow; the profile stays chosen on it.
    if (settings->getLoggedOut()) {
        qDebug() << "Logged out at the end of the last session: opening the login screen";
        autoLogin = false;
    }

    // Links. If there's already another instance running, we ask it to handle the link and we
    // exit; otherwise we start a new instance and process it ourselves.
    // KHANDAQ (links, task 11): every link parse_link calls ours (docs/LINKS.md §2), not only
    // tox:; anything else starts the app as no argument does, where it used to stop it.
    // KHANDAQ (parity SYS-01): files another program shares (Send to, Open with) go the same way.
    const Air::Share::Start start = Air::Share::startOf(parser.positionalArguments());
    QStringList sharedFiles;
    switch (start.kind) {
    case Air::Share::Start::Kind::None:
        if (!parser.positionalArguments().empty()) {
            qWarning() << "The arguments are no Khandaq link, profile file or file to share: left alone";
        }
        eventType = "activate";
        break;
    case Air::Share::Start::Kind::Link:
        eventType = Nexus::linkEventKey;
        firstParam = start.argument;
        break;
    case Air::Share::Start::Kind::ProfileFile:
        eventType = ToxSave::eventHandlerKey;
        firstParam = start.argument;
        break;
    case Air::Share::Start::Kind::Files:
        eventType = Air::Share::eventKey;
        sharedFiles = start.files;
        break;
    }

    if (doIpc && !ipc->isCurrentOwner() && eventType == Air::Share::eventKey) {
        // Every part to the instance that runs; it was taken when the last one was.
        if (Air::Share::handOver(*ipc, sharedFiles, ipcDest)) {
            qDebug() << "Event" << eventType << "was handled by other client.";
            return EXIT_SUCCESS;
        }
    } else if (doIpc && !ipc->isCurrentOwner()) {
        const QByteArray eventData = eventType == Nexus::linkEventKey
                                         ? Links::eventDataOf(firstParam, IPC::EVENT_DATA_SIZE)
                                         : firstParam.toUtf8();
        time_t event = ipc->postEvent(eventType, eventData, ipcDest);
        // If someone else processed it, we're done here, no need to actually start qTox
        if (ipc->waitUntilAccepted(event, 2)) {
            if (eventType == "activate") {
                qDebug()
                    << "Another Khandaq instance is already running. If you want to start a second "
                       "instance, please open login screen (qtox -l) or start with a profile (qtox "
                       "-p <profile name>).";
            } else {
                qDebug() << "Event" << eventType << "was handled by other client.";
            }
            return EXIT_SUCCESS;
        }
    }

    if (!Settings::verifyProxySettings(parser)) {
        return -1;
    }

#if defined(Q_OS_MACOS)
    // KHANDAQ (0.2.57): this instance runs (no other one took the event): from here on the window
    // may be hidden or covered for hours while Tox has to keep answering the network.
    AppNap::disable();
#endif

    // TODO(kriby): Consider moving application initializing variables into a globalSettings object
    //  note: Because Settings is shouldering global settings as well as model specific ones it
    //  cannot be integrated into a central model object yet
    cameraSource = std::unique_ptr<CameraSource>(new CameraSource{*settings});
    nexus = std::unique_ptr<Nexus>(new Nexus{*settings, *messageBoxManager, *cameraSource, *ipc});
    // KHANDAQ (links, task 11): the link waits for the main window, whichever comes first, the
    // start window or the profile that opens by itself.
    if (eventType == Nexus::linkEventKey) {
        nexus->openLink(firstParam);
        eventType.clear();
    }
    // KHANDAQ (parity SYS-01): no instance took the files: this one asks where they go, once it can.
    if (eventType == Air::Share::eventKey) {
        nexus->shareFiles(sharedFiles);
        eventType.clear();
    }
    if (openRouter) {
        openRouter->setTaker([this](const FileOpenRouter::Request& request) {
            if (nexus && request.shared) {
                // Waits in the share's inbox; the files of one Open with come one event each.
                nexus->shareFiles({request.target});
                return true;
            }
            return nexus && nexus->takeOpenRequest(request.profileFile, request.target);
        });
        // Queued: what waited goes once the window that came up is shown and in front.
        connect(nexus.get(), &Nexus::openRequestsReady, openRouter.get(), &FileOpenRouter::deliver,
                Qt::QueuedConnection);
    }
    // Autologin
    // TODO (kriby): Shift responsibility of linking views to model objects from nexus
    // Further: generate view instances separately (loginScreen, mainGUI, audio)
    // KHANDAQ (task 18, D8): when the second space closes, the main space starts again as it does here.
    nexus->setMainStart([this] { startMainAgain(); });
    StartLockAnswer answer = StartLockAnswer::SignIn;
    Profile* profile = openByItself(profileName, autoLogin, &parser, answer);
    if (answer == StartLockAnswer::Erase) {
        // The erase has begun; it finishes at the next start, before any profile is read.
        return EXIT_SUCCESS;
    }
    if (profile) {
        nexus->bootstrapWithProfile(profile);
    } else if (answer == StartLockAnswer::Space) {
        // The second space opened from the start lock; its window is up.
        profile = nexus->getProfile();
    } else {
        // A profile file opened with the app is moved in from the start window (E20).
        if (eventType == ToxSave::eventHandlerKey) {
            nexus->setPendingImport(firstParam);
            eventType.clear();
        }
        nexus->setParser(&parser);
        int returnval = nexus->showLogin(profileName);
        if (returnval == QDialog::Rejected) {
            return -1;
        }
        profile = nexus->getProfile();
    }

    // Event was not handled by already running instance therefore we handle it ourselves
    // KHANDAQ (task 18, D8): to the window there is, whichever space it is; none when the app is quitting.
    if (eventType == ToxSave::eventHandlerKey && nexus->getProfile()) {
        nexus->handleToxSave(firstParam);
    }

    connect(qapp.get(), &QApplication::aboutToQuit, this, &AppManager::cleanup);

    return qapp->exec();
}

AppManager::~AppManager() = default;

Profile* AppManager::openByItself(const QString& profileName, bool autoLogin, const QCommandLineParser* parser,
                                  StartLockAnswer& answer)
{
    answer = StartLockAnswer::SignIn;
    if (!autoLogin || !Profile::exists(profileName, settings->getPaths())) {
        return nullptr;
    }
    QString loginPassword;
    const bool encrypted = Profile::isEncrypted(profileName, settings->getPaths());
    // KHANDAQ (task 18, D6; DESIGN-spaces.md 5.6): at level 2 the lock opens the profile; no copy of its password
    // is read, and one that is there anyway goes.
    const QString settingsFolder = settings->getPaths().getSettingsDirPath();
    const bool levelTwo =
        encrypted && LockLevel::isOn(settingsFolder, profileName) && LockSession::exists(settingsFolder);
    if (levelTwo && CredentialStore::isSupported()) {
        CredentialStore::remove(profileName);
    }
    bool canAutoLogin = !encrypted
                        || (!levelTwo && CredentialStore::isSupported()
                            && CredentialStore::load(profileName, loginPassword));
    if (levelTwo) {
        answer = askStartLock(profileName, loginPassword);
        if (answer == StartLockAnswer::Erase || answer == StartLockAnswer::Space) {
            return nullptr;
        }
        canAutoLogin = answer == StartLockAnswer::Opened;
    }
    if (!canAutoLogin) {
        return nullptr;
    }
    Air::OpenFailure failure;
    Profile* const profile = Profile::loadProfile(profileName, loginPassword, *settings, parser, *cameraSource,
                                                  *messageBoxManager, &failure);
    loginPassword.fill(QChar(0));
    if (!profile) {
        // Said under the password field of the start window that comes next (E21).
        nexus->setLoginFailure(profileName, failure);
    }
    return profile;
}

void AppManager::startMainAgain()
{
    // As at a start without arguments (DESIGN-spaces.md 3.3: main, locked if the lock is on): the profile of the last
    // start opens by itself where it may, and its window opens at the lock screen; else the sign-in window comes.
    const QString profileName = settings->getCurrentProfile();
    StartLockAnswer answer = StartLockAnswer::SignIn;
    Profile* const profile =
        openByItself(profileName, settings->getAutoLogin() && !settings->getLoggedOut(), nullptr, answer);
    if (answer == StartLockAnswer::Erase) {
        qApp->quit();
        return;
    }
    if (profile) {
        nexus->bootstrapWithProfile(profile);
        return;
    }
    if (answer != StartLockAnswer::Space) {
        nexus->showLogin(profileName);
    }
}

AppManager::StartLockAnswer AppManager::askStartLock(const QString& profileName, QString& password)
{
    Paths& paths = settings->getPaths();
    const QString folder = paths.getSettingsDirPath();
    std::unique_ptr<LockSession> session(new LockSession(folder, settings->getLockErase()));
    if (!session->available()) {
        return StartLockAnswer::SignIn;
    }
    AirStartLock lock(folder, profileName, std::move(session),
                      [profileName, &paths](const QString& typed) { return Profile::passwordOpens(profileName, typed, paths); });
    lock.beginErase = [&paths] {
        if (!LockErase::begin(LockErase::foldersOf(paths))) {
            return false;
        }
        AppRestart::request({});
        return true;
    };
    lock.exec();
    const AirStartLock::Outcome& outcome = lock.outcome();
    Nexus::StartLock opened;
    switch (outcome.kind) {
    case AirStartLock::Outcome::Kind::Erase:
        return StartLockAnswer::Erase;
    case AirStartLock::Outcome::Kind::Space:
        // KHANDAQ (task 18, D8): the second space opens; the profile of this start stays closed.
        nexus->openSpace(outcome.slot, outcome.withoutPin);
        return StartLockAnswer::Space;
    case AirStartLock::Outcome::Kind::Closed:
        return StartLockAnswer::SignIn;
    case AirStartLock::Outcome::Kind::KeyFailed:
        // The lock opened and the .lockkey did not: the profile's password, at sign-in, and no PIN after it.
        opened.opened = true;
        opened.withoutPin = outcome.withoutPin;
        opened.slot = outcome.slot;
        nexus->setStartLock(opened);
        nexus->setLoginFailure(profileName, Air::OpenFailure(Air::OpenFailure::Kind::WrongPassword,
                                                             QStringLiteral("lockkey")));
        return StartLockAnswer::SignIn;
    case AirStartLock::Outcome::Kind::Opened:
        break;
    }
    opened.opened = true;
    opened.withoutPin = outcome.withoutPin;
    opened.slot = outcome.slot;
    if (outcome.withoutPin && !outcome.slot) {
        // The profile's password opened it: the open profile's .lockkey is sealed again under the new PIN (11).
        opened.password = std::make_shared<QString>(outcome.password);
    }
    nexus->setStartLock(opened);
    password = outcome.password;
    return StartLockAnswer::Opened;
}

void AppManager::cleanup()
{
    // force save early even though destruction saves, because Windows OS will
    // close qTox before cleanup() is finished if logging out or shutting down,
    // once the top level window has exited, which occurs in ~Widget within
    // ~nexus-> Re-ordering Nexus destruction is not trivial.
    if (settings) {
        settings->saveGlobal();
        settings->savePersonal();
        settings->sync();
    }

    nexus.reset();
    settings.reset();
    qDebug() << "Cleanup success";

    #ifdef LOG_TO_FILE
    #if (QT_VERSION >= QT_VERSION_CHECK(5, 14, 0))
        FILE* f = logFileFile.loadRelaxed();
    #else
        FILE* f = logFileFile.load();
    #endif
        if (f != nullptr) {
            fclose(f);
    #if (QT_VERSION >= QT_VERSION_CHECK(5, 14, 0))
            logFileFile.storeRelaxed(nullptr); // atomically disable logging to file
    #else
            logFileFile.store(nullptr); // atomically disable logging to file
    #endif
        }
    #endif
}
