/*
    Copyright © 2014-2019 by The qTox Project Contributors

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


#include "nexus.h"
#include "persistence/settings.h"
#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/model/air/airexchange.h"
#include "src/model/groupinvite.h"
#include "src/model/status.h"
#include "src/persistence/credentialstore.h"
#include "src/persistence/locklevel.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/profile.h"
#include "src/persistence/spacefiles.h"
#include "src/persistence/spaceprofile.h"
#include "src/persistence/spaces.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/widget.h"
#include "src/widget/style.h"
#include "video/camerasource.h"
#include "widget/loginscreen.h"
#include "src/widget/tool/messageboxmanager.h"
#include "audio/audio.h"
#include "src/ipc.h"
#include "src/platform/autorun.h"

#include <QApplication>
#include <QCommandLineParser>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QThread>
#include <QtConcurrent/QtConcurrentRun>

#include <vpx/vpx_image.h>

#include <cassert>

#ifdef Q_OS_MAC
#include <QActionGroup>
#include <QMenuBar>
#include <QWindow>
#endif

/**
 * @class Nexus
 *
 * This class is in charge of connecting various systems together
 * and forwarding signals appropriately to the right objects,
 * it is in charge of starting the GUI and the Core.
 */

Q_DECLARE_OPAQUE_POINTER(ToxAV*)

const QString Nexus::linkEventKey = QStringLiteral("uri");

Nexus::Nexus(Settings& settings_, IMessageBoxManager& messageBoxManager_,
    CameraSource& cameraSource_, IPC& ipc_, QObject* parent)
    : QObject(parent)
    , profile{nullptr}
    , settings{settings_}
    , widget{nullptr}
    , cameraSource{cameraSource_}
    , style{new Style()}
    , messageBoxManager{messageBoxManager_}
    , ipc{ipc_}
    // KHANDAQ (links, task 11): beside the global settings, the place of the app's own state.
    , pendingLinks{QDir(settings_.getPaths().getSettingsDirPath())
                       .filePath(QStringLiteral("pending-link.json"))}
    , linkRouter{pendingLinks, [this] { return linksReady(); },
                 [] { return QDateTime::currentMSecsSinceEpoch() / 1000; }}
{
    QObject::connect(this, &Nexus::saveGlobal, &settings, &Settings::saveGlobal);

    // KHANDAQ (links, task 11): both kinds open a card in the main window, which raises itself.
    const auto showLink = [this](const Links::Link& link) { widget->showLink(link); };
    linkRouter.setHandler(QLatin1String(Links::personKind), showLink);
    linkRouter.setHandler(QLatin1String(Links::groupKind), showLink);
    linkRouter.setErrorHandler(
        [this](const QString& message, const QString&) { widget->showLinkError(message); });
    // KHANDAQ (task 16, stage 5): a link of an appearance opens the import preview of Appearance, never applied.
    linkRouter.setKindReader(&Air::Exchange::isAppearanceLink,
                             [this](const QString& text) { widget->showAppearanceLink(text); });
    // The pending link goes once the main window that came up is shown and nothing is before it:
    // queued, after what the window does by itself at its start (New contact, at first launch).
    connect(this, &Nexus::openRequestsReady, this, [this] { linkRouter.deliverPending(); },
            Qt::QueuedConnection);
    // From the start, the start window included: a link another instance was given waits here
    // instead of being dropped after IPC::EVENT_GC_TIMEOUT.
    if (ipc.isAttached()) {
        ipc.registerEventHandler(linkEventKey, &Links::Router::takeEvent, &linkRouter);
    }
    // KHANDAQ (parity SYS-01): shared files wait as links do, for the window and behind the lock,
    // here in memory: the files are the other program's, and a start that does not open them has
    // to be shared again.
    shareInbox.setReady([this] { return linksReady(); });
    shareInbox.setTaker([this](const QStringList& files) { widget->shareFiles(files); });
    connect(this, &Nexus::openRequestsReady, this, [this] { shareInbox.deliver(); },
            Qt::QueuedConnection);
    if (ipc.isAttached()) {
        ipc.registerEventHandler(Air::Share::eventKey, &Air::Share::Inbox::takeEvent, &shareInbox);
    }
}

Nexus::~Nexus()
{
    ipc.unregisterEventHandler(linkEventKey);
    ipc.unregisterEventHandler(Air::Share::eventKey);
    // KHANDAQ (task 18, D8): the app quits with the second space open: it closes as it does when it locks, and the log
    // and the global settings are the main space's again.
    if (space) {
        const std::shared_ptr<const ToxEncrypt> key = profile ? profile->getSharedPasskey() : nullptr;
        stopKeepingSpaceFiles();
        leaveProfile();
        SpaceProfile::closed(settings, spaceFolder, key);
        space = false;
    }
    delete widget;
    widget = nullptr;
    delete profile;
    profile = nullptr;
    emit saveGlobal();
#ifdef Q_OS_MAC
    delete globalMenuBar;
#endif
}

/**
 * @brief Sets up invariants and calls showLogin
 *
 * Hides the login screen and shows the GUI for the given profile.
 * Will delete the current GUI, if it exists.
 */
void Nexus::start()
{
    qDebug() << "Starting up";

    // Setup the environment
    qRegisterMetaType<Status::Status>("Status::Status");
    qRegisterMetaType<vpx_image>("vpx_image");
    qRegisterMetaType<uint8_t>("uint8_t");
    qRegisterMetaType<uint16_t>("uint16_t");
    qRegisterMetaType<uint32_t>("uint32_t");
    qRegisterMetaType<const int16_t*>("const int16_t*");
    qRegisterMetaType<int32_t>("int32_t");
    qRegisterMetaType<int64_t>("int64_t");
    qRegisterMetaType<size_t>("size_t");
    qRegisterMetaType<QPixmap>("QPixmap");
    qRegisterMetaType<Profile*>("Profile*");
    qRegisterMetaType<ToxAV*>("ToxAV*");
    qRegisterMetaType<ToxFile>("ToxFile");
    qRegisterMetaType<ToxFile::FileDirection>("ToxFile::FileDirection");
    qRegisterMetaType<std::shared_ptr<VideoFrame>>("std::shared_ptr<VideoFrame>");
    qRegisterMetaType<ToxPk>("ToxPk");
    qRegisterMetaType<ToxId>("ToxId");
    qRegisterMetaType<ToxPk>("GroupId");
    qRegisterMetaType<ToxPk>("ChatId");
    qRegisterMetaType<GroupInvite>("GroupInvite");
    qRegisterMetaType<ReceiptNum>("ReceiptNum");
    qRegisterMetaType<RowId>("RowId");
    qRegisterMetaType<uint64_t>("uint64_t");
    qRegisterMetaType<ExtensionSet>("ExtensionSet");

    qApp->setQuitOnLastWindowClosed(false);

#ifdef Q_OS_MAC
    // TODO: still needed?
    globalMenuBar = new QMenuBar();
    dockMenu = new QMenu(globalMenuBar);

    viewMenu = globalMenuBar->addMenu(QString());

    windowMenu = globalMenuBar->addMenu(QString());
    globalMenuBar->addAction(windowMenu->menuAction());

    fullscreenAction = viewMenu->addAction(QString());
    fullscreenAction->setShortcut(QKeySequence::FullScreen);
    connect(fullscreenAction, &QAction::triggered, this, &Nexus::toggleFullscreen);

    minimizeAction = windowMenu->addAction(QString());
    minimizeAction->setShortcut(Qt::CTRL + Qt::Key_M);
    connect(minimizeAction, &QAction::triggered, [this]() {
        minimizeAction->setEnabled(false);
        QApplication::focusWindow()->showMinimized();
    });

    windowMenu->addSeparator();
    frontAction = windowMenu->addAction(QString());
    connect(frontAction, &QAction::triggered, this, &Nexus::bringAllToFront);

    QAction* quitAction = new QAction(globalMenuBar);
    quitAction->setMenuRole(QAction::QuitRole);
    connect(quitAction, &QAction::triggered, qApp, &QApplication::quit);

    retranslateUi();
#endif
    showMainGUI();
}

void Nexus::setLoginFailure(const QString& profileName, const Air::OpenFailure& failure)
{
    loginFailureProfile = profileName;
    loginFailure = failure;
}

void Nexus::setPendingImport(const QString& path, const QString& fromProfile, const QString& fromKey)
{
    pendingImport = path;
    pendingImportProfile = fromProfile;
    pendingImportKey = fromKey;
}

/**
 * @brief Hides the main GUI, delete the profile, and shows the login screen
 */
int Nexus::showLogin(const QString& profileName)
{
    windowReady = false;
    delete widget;
    widget = nullptr;

    delete profile;
    profile = nullptr;

    LoginScreen loginScreen{settings, *style, profileName};
    connectLoginScreen(loginScreen);

    // A profile just deleted from You: the files that stayed are named over the start window.
    loginScreen.tellLeftovers(deletionLeftovers);
    deletionLeftovers.clear();
    // The profile that did not open by itself at start says why under its field.
    loginScreen.showFailure(loginFailureProfile, loginFailure);
    loginFailureProfile.clear();
    loginFailure = Air::OpenFailure();
    if (!pendingImport.isEmpty()) {
        loginScreen.knowImportOrigin(pendingImportProfile, pendingImportKey);
        loginScreen.moveIn(pendingImport);
        pendingImport.clear();
        pendingImportProfile.clear();
        pendingImportKey.clear();
    }

    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);

    // TODO(kriby): Move core out of profile
    // This is awkward because the core is in the profile
    // The connection order ensures profile will be ready for bootstrap for now
    connect(this, &Nexus::currentProfileChanged, this, &Nexus::bootstrapWithProfile);
    // KHANDAQ (redesign E19, E20): the main window is made as soon as the profile is open and waits
    // behind the start window, which then grows into its frame and gives way to it.
    QObject::connect(&loginScreen, &LoginScreen::readyToOpen, this,
                     [this, &loginScreen](bool addFirstPerson) {
                         if (!widget) {
                             loginScreen.done(QDialog::Accepted);
                             return;
                         }
                         const QRect frame = widget->frameForStart(loginScreen.geometry());
                         loginScreen.growInto(frame, [this, &loginScreen, frame, addFirstPerson] {
                             if (widget) {
                                 widget->showFromStart(frame, addFirstPerson);
                             }
                             loginScreen.done(QDialog::Accepted);
                         });
                     });
    holdWindow = true;
    // KHANDAQ (beta ideas 2026-11-20): a profile file the system asked to open meanwhile moves in.
    startWindow = &loginScreen;
    emit openRequestsReady();
    int returnval = loginScreen.exec();
    startWindow = nullptr;
    holdWindow = false;
    if (returnval == QDialog::Rejected) {
        // Kriby: This will terminate the main application loop, necessary until we refactor
        // away the split startup/return to login behavior.
        qApp->quit();
    }
    disconnect(this, &Nexus::currentProfileChanged, this, &Nexus::bootstrapWithProfile);
    if (returnval == QDialog::Accepted) {
        // What waited for the main window goes to it now.
        emit openRequestsReady();
    }
    return returnval;
}

/**
 * @brief Deletes the profile in use from this computer, then shows the login screen.
 */
void Nexus::removeProfile()
{
    if (!profile) {
        return;
    }
    const QString name = profile->getName();
    deletionLeftovers = profile->remove();
    // KHANDAQ (redesign E17): a password kept for logging in automatically goes with the profile.
    if (CredentialStore::isSupported()) {
        CredentialStore::remove(name);
    }
    showLogin();
}

/**
 * @brief A login at the login screen ends what Log out started (ProfileInfo::logout): the next
 * starts log in by themselves again when logging in automatically is on.
 */
void Nexus::clearLoggedOut()
{
    if (settings.getLoggedOut()) {
        settings.setLoggedOut(false);
        settings.saveGlobal();
    }
}

void Nexus::bootstrapWithProfile(Profile* p)
{
    // kriby: This is a hack until a proper controller is written

    profile = p;

    if (profile) {
        audioControl = std::unique_ptr<IAudioControl>(Audio::makeAudio(settings));
        assert(audioControl != nullptr);
        profile->getCore().getAv()->setAudio(*audioControl);
#if defined(QTOX_PLATFORM_EXT) && defined(Q_OS_MACOS)
        // KHANDAQ (task 19C, SYS-03): the start with the Mac of an older version named no profile; it names this one.
        Platform::migrateAutorun(settings);
#endif
        start();
    }
}

void Nexus::connectLoginScreen(const LoginScreen& loginScreen)
{
    // TODO(kriby): Move connect sequences to a controller class object instead

    // Nexus -> LoginScreen
    QObject::connect(this, &Nexus::profileLoaded, &loginScreen, &LoginScreen::onProfileLoaded);
    QObject::connect(this, &Nexus::profileCreated, &loginScreen, &LoginScreen::onProfileCreated);
    QObject::connect(this, &Nexus::profileLoadFailed, &loginScreen, &LoginScreen::onProfileLoadFailed);
    // LoginScreen -> Nexus
    QObject::connect(&loginScreen, &LoginScreen::createNewProfile, this, &Nexus::onCreateNewProfile);
    QObject::connect(&loginScreen, &LoginScreen::loadProfile, this, &Nexus::onLoadProfile);
    // KHANDAQ (links, task 11): a pasted invitation waits for the main window like any link.
    QObject::connect(&loginScreen, &LoginScreen::invitationPasted, this, &Nexus::openLink);
    // LoginScreen -> Settings
    QObject::connect(&loginScreen, &LoginScreen::autoLoginChanged, &settings, &Settings::setAutoLogin);
    QObject::connect(&loginScreen, &LoginScreen::autoLoginChanged, &settings, &Settings::saveGlobal);
    // Settings -> LoginScreen
    QObject::connect(&settings, &Settings::autoLoginChanged, &loginScreen,
                     &LoginScreen::onAutoLoginChanged);
}

void Nexus::showMainGUI()
{
    // TODO(kriby): Rewrite as view-model connect sequence only, add to a controller class object
    assert(profile);

    // Create GUI
    widget = new Widget(*profile, *audioControl, cameraSource, settings, *style,
        ipc, *this);
    if (holdWindow) {
        widget->holdForStart();
    }

    // Start GUI
    widget->init();

    // Zetok protection
    // There are small instants on startup during which no
    // profile is loaded but the GUI could still receive events,
    // e.g. between two modal windows. Disable the GUI to prevent that.
    widget->setEnabled(false);

    // Connections
    connect(profile, &Profile::selfAvatarChanged, widget, &Widget::onSelfAvatarLoaded);
    // KHANDAQ (task 18, D4): what waited behind the lock (a link, a file the system handed over) goes once it opens.
    connect(widget, &Widget::lockOpened, this, [this] {
        if (windowReady && !holdWindow) {
            emit openRequestsReady();
        }
    });

    connect(profile, &Profile::coreChanged, widget, &Widget::onCoreChanged);

    profile->startCore();

    widget->setEnabled(true);

    // Other instances hand their files over from now on (their links, from the start: Nexus).
    // KHANDAQ: after Log out the main window is made again, and takes them again.
    if (ipc.isAttached()) {
        registerIpcHandlers();
    }

    // KHANDAQ (beta ideas 2026-11-20): so does the system, once the start window is gone.
    windowReady = true;
    if (!holdWindow) {
        emit openRequestsReady();
    }
}

void Nexus::setStartLock(const StartLock& opened)
{
    startLock = opened;
}

Nexus::StartLock Nexus::takeStartLock()
{
    StartLock taken = startLock;
    startLock = StartLock();
    return taken;
}

void Nexus::leaveProfile()
{
    windowReady = false;
    delete widget;
    widget = nullptr;
    delete profile;
    profile = nullptr;
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
}

void Nexus::startMain()
{
    if (mainStart) {
        mainStart();
    } else {
        showLogin(settings.getCurrentProfile());
    }
}

void Nexus::setMainStart(std::function<void()> start)
{
    mainStart = std::move(start);
}

bool Nexus::inSpace() const
{
    return space;
}

void Nexus::openSpace(std::shared_ptr<LockVault::Opened> slot, bool recovery)
{
    if (!slot || slot->slot != 1 || !Spaces::enabled()) {
        return;
    }
    // One live space at a time (3.3): the main space is gone before anything of the second is read.
    leaveProfile();
    SpaceProfile::Failure failure = SpaceProfile::Failure::None;
    Profile* const opened = SpaceProfile::open(settings, slot->contents, cameraSource, messageBoxManager, &failure);
    if (!opened) {
        // Its key file or its profile did not open: said once, and the main space comes back, locked.
        messageBoxManager.showError(AirStrings::text(AirStrings::Text::LockSpaceOpenFailedTitle),
                                    AirStrings::text(AirStrings::Text::LockSpaceOpenFailed));
        startMain();
        return;
    }
    space = true;
    // KHANDAQ (task 18, D9): its plain files sealed while it is open, once they stood still for a pass.
    spaceFolder = Spaces::folderOf(settings.getPaths().getSettingsDirPath(), slot->contents.spaceId);
    spaceSeen = std::make_shared<SpaceFiles::Seen>();
    if (!spaceKeeper) {
        spaceKeeper = new QTimer(this);
        spaceKeeper->setInterval(60 * 1000);
        connect(spaceKeeper, &QTimer::timeout, this, &Nexus::keepSpaceFiles);
    }
    spaceKeeper->start();
    // Its window opens without the lock, just opened; after its recovery key, a new PIN for it is asked at once (11).
    StartLock open;
    open.opened = true;
    open.withoutPin = recovery;
    open.slot = open.withoutPin ? slot : std::shared_ptr<LockVault::Opened>();
    setStartLock(open);
    bootstrapWithProfile(opened);
    if (widget) {
        widget->forceShow();
    }
}

void Nexus::closeSpace()
{
    if (!space) {
        return;
    }
    // KHANDAQ (task 18, D9): the key that seals its files, taken before its profile goes; they are sealed once nothing
    // of the space writes them any more.
    const std::shared_ptr<const ToxEncrypt> key = profile ? profile->getSharedPasskey() : nullptr;
    stopKeepingSpaceFiles();
    leaveProfile();
    SpaceProfile::closed(settings, spaceFolder, key);
    space = false;
    spaceFolder.clear();
    startMain();
}

void Nexus::deleteSpace()
{
    if (!space) {
        return;
    }
    stopKeepingSpaceFiles();
    leaveProfile();
    // Its slots first, which takes its key, then its folder (13.3).
    LockSetup::removeSecond(settings.getPaths().getSettingsDirPath());
    SpaceProfile::closed(settings, spaceFolder);
    space = false;
    spaceFolder.clear();
    startMain();
}

void Nexus::keepSpaceFiles()
{
    if (!space || !profile || spaceKeeping || spaceFolder.isEmpty()) {
        return;
    }
    const std::shared_ptr<const ToxEncrypt> key = profile->getSharedPasskey();
    if (!key) {
        return;
    }
    const QString folder = spaceFolder;
    const std::shared_ptr<SpaceFiles::Seen> seen = spaceSeen;
    spaceKeeping = new QFutureWatcher<int>(this);
    connect(spaceKeeping, &QFutureWatcher<int>::finished, this, [this] {
        spaceKeeping->deleteLater();
        spaceKeeping = nullptr;
    });
    spaceKeeping->setFuture(QtConcurrent::run([key, folder, seen] { return SpaceFiles::keep(*key, folder, false, seen.get()); }));
}

void Nexus::stopKeepingSpaceFiles()
{
    if (spaceKeeper) {
        spaceKeeper->stop();
    }
    if (spaceKeeping) {
        spaceKeeping->waitForFinished();
        delete spaceKeeping;
        spaceKeeping = nullptr;
    }
}

/**
 * @brief Get current user profile.
 * @return nullptr if not started, profile otherwise.
 */
Profile* Nexus::getProfile()
{
    return profile;
}

/**
 * @brief Creates a new profile and replaces the current one.
 * @param name New username
 * @param pass New password
 * @param photo The photo chosen at first launch, ready to set; empty for none.
 */
void Nexus::onCreateNewProfile(const QString& fileName, const QString& selfName,
                               const QString& pass, bool autoLogin, const QByteArray& photo)
{
    Air::OpenFailure failure;
    Profile* p = Profile::createProfile(fileName, pass, settings, parser, cameraSource,
                                        messageBoxManager, &failure, selfName);
    // KHANDAQ (deep review 2026-08-23, RR3-09): storing the password and skipping the login screen
    // happen only when the person creating the profile asked for them.
    //
    // Both used to happen unconditionally, at the moment the profile was made, with nothing on
    // screen saying so. The password to a profile is the key to the whole local history; putting a
    // copy of it in Keychain / Credential Manager and turning off the prompt is a real reduction in
    // what an attacker with the unlocked machine has to get past, and it is not a decision to make
    // on somebody's behalf. The create-profile page now carries the checkbox that asks.
    if (p && autoLogin && !pass.isEmpty() && CredentialStore::isSupported()) {
        if (CredentialStore::save(fileName, pass)) {
            settings.setAutoLogin(true);
            settings.saveGlobal();
        }
    }
    if (p) {
        clearLoggedOut();
    }
    setProfile(p, failure, true);
    // KHANDAQ (beta ideas 2026-11-20): the photo chosen with the name, set as You sets one now that
    // the profile and its core are there: kept with the profile, encrypted when it has a password.
    if (p && !photo.isEmpty()) {
        p->setAvatar(photo);
    }
    parser = nullptr; // only apply cmdline proxy settings once
}

/**
 * Loads an existing profile and replaces the current one.
 */
void Nexus::onLoadProfile(const QString& name, const QString& pass, bool withoutProxy)
{
    Air::OpenFailure failure;
    Profile* p = Profile::loadProfile(name, pass, settings, parser, cameraSource, messageBoxManager,
                                      &failure, withoutProxy);
    if (p) {
        // KHANDAQ (task 18, D6): at level 2 no copy of the password is written (DESIGN-spaces.md 5.1).
        if (settings.getAutoLogin() && LockLevel::copyAllowed(settings.getPaths().getSettingsDirPath(), name)) {
            if (!pass.isEmpty() && CredentialStore::isSupported()) {
                CredentialStore::save(name, pass);
            }
        } else if (CredentialStore::isSupported()) {
            CredentialStore::remove(name);
        }
        clearLoggedOut();
    }
    setProfile(p, failure, false);
    parser = nullptr; // only apply cmdline proxy settings once
}

/**
 * Changes the loaded profile and notifies listeners.
 * @param p
 */
void Nexus::setProfile(Profile* p, const Air::OpenFailure& failure, bool created)
{
    if (!p) {
        // Why it failed is said under the field of the start window.
        emit profileLoadFailed(failure);
        return;
    }
    // The ID is read before the core runs on its own thread.
    const QString id = created ? p->getCore().getSelfId().toString() : QString();
    // The main window is made first, held behind the start window, so the start window can grow
    // into its frame once it is told the profile is open.
    emit currentProfileChanged(p);
    if (created) {
        emit profileCreated(id);
    } else {
        emit profileLoaded();
    }
}

void Nexus::setParser(QCommandLineParser* parser_)
{
    parser = parser_;
}

void Nexus::registerIpcHandlers()
{
    widget->registerIpcHandlers();
}

bool Nexus::handleToxSave(const QString& path)
{
    assert(widget);
    return widget->handleToxSave(path);
}

void Nexus::openLink(const QString& text)
{
    linkRouter.open(text);
}

bool Nexus::linksReady() const
{
    // KHANDAQ (task 18, D4; DESIGN-spaces.md 9.5): a link waits behind the lock, and goes once it opens.
    return widget && windowReady && !holdWindow && !widget->isLocked();
}

void Nexus::shareFiles(const QStringList& files, int quietMs)
{
    shareInbox.add(files, quietMs);
}

bool Nexus::takeOpenRequest(bool profileFile, const QString& target)
{
    if (!profileFile) {
        openLink(target);
        return true;
    }
    if (widget && windowReady && !holdWindow) {
        // Taken, whatever comes of it: a file that holds no profile says so, as at start.
        widget->handleToxSave(target);
        return true;
    }
    if (startWindow && !widget && profileFile) {
        return startWindow->moveIn(target);
    }
    return false;
}

#ifdef Q_OS_MAC
void Nexus::retranslateUi()
{
    viewMenu->menuAction()->setText(tr("View", "OS X Menu bar"));
    windowMenu->menuAction()->setText(tr("Window", "OS X Menu bar"));
    minimizeAction->setText(tr("Minimize", "OS X Menu bar"));
    frontAction->setText((tr("Bring All to Front", "OS X Menu bar")));
}

void Nexus::onWindowStateChanged(Qt::WindowStates state)
{
    minimizeAction->setEnabled(QApplication::activeWindow() != nullptr);

    if (QApplication::activeWindow() != nullptr && sender() == QApplication::activeWindow()) {
        if (state & Qt::WindowFullScreen)
            minimizeAction->setEnabled(false);

        if (state & Qt::WindowFullScreen)
            fullscreenAction->setText(tr("Exit Fullscreen"));
        else
            fullscreenAction->setText(tr("Enter Fullscreen"));

        updateWindows();
    }

    updateWindowsStates();
}

void Nexus::updateWindows()
{
    updateWindowsArg(nullptr);
}

void Nexus::updateWindowsArg(QWindow* closedWindow)
{
    QWindowList windowList = QApplication::topLevelWindows();
    delete windowActions;
    windowActions = new QActionGroup(this);

    windowMenu->addSeparator();

    QAction* dockLast;
    if (!dockMenu->actions().isEmpty())
        dockLast = dockMenu->actions().first();
    else
        dockLast = nullptr;

    QWindow* activeWindow;

    if (QApplication::activeWindow())
        activeWindow = QApplication::activeWindow()->windowHandle();
    else
        activeWindow = nullptr;

    for (int i = 0; i < windowList.size(); ++i) {
        if (closedWindow == windowList[i])
            continue;

        QAction* action = windowActions->addAction(windowList[i]->title());
        action->setCheckable(true);
        action->setChecked(windowList[i] == activeWindow);
        connect(action, &QAction::triggered, [=] { onOpenWindow(windowList[i]); });
        windowMenu->addAction(action);
        dockMenu->insertAction(dockLast, action);
    }

    if (dockLast && !dockLast->isSeparator())
        dockMenu->insertSeparator(dockLast);
}

void Nexus::updateWindowsClosed()
{
    updateWindowsArg(static_cast<QWidget*>(sender())->windowHandle());
}

void Nexus::updateWindowsStates()
{
    bool exists = false;
    QWindowList windowList = QApplication::topLevelWindows();

    for (QWindow* window : windowList) {
        if (!(window->windowState() & Qt::WindowMinimized)) {
            exists = true;
            break;
        }
    }

    frontAction->setEnabled(exists);
}

void Nexus::onOpenWindow(QObject* object)
{
    QWindow* window = static_cast<QWindow*>(object);

    if (window->windowState() & QWindow::Minimized)
        window->showNormal();

    window->raise();
    window->requestActivate();
}

void Nexus::toggleFullscreen()
{
    QWidget* window = QApplication::activeWindow();

    if (window->isFullScreen())
        window->showNormal();
    else
        window->showFullScreen();
}

void Nexus::bringAllToFront()
{
    QWindowList windowList = QApplication::topLevelWindows();
    QWindow* focused = QApplication::focusWindow();

    for (QWindow* window : windowList)
        window->raise();

    focused->raise();
}
#endif
