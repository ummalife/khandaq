/*
    Copyright © 2014-2022 by The qTox Project Contributors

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

#include "widget.h"

#include <algorithm>
#include <cassert>
#include <chrono>

#include <QApplication>
#include <QClipboard>
#include <QDebug>
#include <QDesktopServices>
#include <QDir>
#include <QFile>
#include <QRandomGenerator>
#include <QFileInfo>
#include <QFutureWatcher>
#include <QHash>
#include <QInputDialog>
#include <QMessageBox>
#include <QMouseEvent>
#include <QPainter>
#include <QRegularExpression>
#include <QScopedValueRollback>
#include <QScreen>
#include <QSet>
#include <QShortcut>
#include <QStandardPaths>
#include <QString>
#include <QSvgRenderer>
#include <QTime>
#include <QUuid>
#include <QVBoxLayout>
#include <QWindow>
#include <QtConcurrent/QtConcurrentRun>
#ifdef Q_OS_MAC
#include <QMenuBar>
#include <QWindow>
#endif
#ifdef Q_OS_WIN
#include <QtPlatformHeaders/QWindowsWindowFunctions>
#endif
#ifdef KHANDAQ_SCREENSHOT_HOOK
#include "src/chatlog/chatwidget.h"
#include "src/chatlog/content/aircircletile.h"
#include "src/chatlog/content/text.h"
#include "src/platform/callwindow.h"
#include "src/platform/mediaaccess.h"
#include "src/widget/air/airaccessible.h"
#include "src/widget/tool/chatquotepreview.h"

#include <QAbstractButton>
#include <QElapsedTimer>
#include <QApplication>
#include <QGraphicsProxyWidget>
#include <QGraphicsScene>
#include <QGraphicsView>
#include <QKeyEvent>
#include <QKeySequence>
#include <QLineEdit>
#include <QPointer>
#include <QScrollArea>
#include <QTextEdit>

#include "tool/chattextedit.h"
#endif

#include "audio/audio.h"
#include "circlewidget.h"
#include "contentdialog.h"
#include "contentlayout.h"
#include "friendlistwidget.h"
#include "friendwidget.h"
#include "groupwidget.h"
#include "maskablepixmapwidget.h"
#include "splitterrestorer.h"
#include "form/groupchatform.h"
#include "src/chatlog/content/filetransferwidget.h"
#include "src/chatlog/documentcache.h"
#include "src/core/core.h"
#include "src/persistence/emojishown.h"
#include "src/core/coreav.h"
#include "src/core/corefile.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/autolock.h"
#include "src/model/chatbadgebook.h"
#include "src/model/chathistory.h"
#include "src/model/grouphiddenlistservice.h"
#include "src/model/newmemberhistoryservice.h"
#include "src/model/chatroom/friendchatroom.h"
#include "src/model/chatroom/groupchatroom.h"
#include "src/model/friend.h"
#include "src/model/names/namerules.h"
#include "src/model/group.h"
#include "src/model/owngroupledger.h"
#include "src/model/air/airautoaway.h"
#include "src/model/air/airchatfiles.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airshare.h"
#include "src/model/air/airgroupattention.h"
#include "src/model/air/airexchange.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airmemberproof.h"
#include "src/model/air/airgroupfilerepair.h"
#include "src/model/air/airgroupsettings.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airlocation.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airquickreaction.h"
#include "src/model/air/airwrittentime.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airautodeletepeople.h"
#include "src/model/air/airseenreceipts.h"
#include "src/model/groupinvite.h"
#include "src/model/notes.h"
#include "src/model/sessionchatlog.h"
#include "src/model/profile/profileinfo.h"
#include "src/model/status.h"
#include "src/net/updatecheck.h"
#include "src/net/updateinstaller.h"
#include "src/net/wakerelay.h"
#include "src/net/wakeservice.h"
#include "src/nexus.h"
#include "src/persistence/lockerase.h"
#include "src/persistence/locksession.h"
#include "src/persistence/offlinemsgengine.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/platform/apprestart.h"
#include "src/platform/interfacescale.h"
#include "src/platform/capture.h"
#include "src/platform/sleepwatch.h"
#include "src/widget/captureguard.h"
#include "src/widget/lockcover.h"
#include "src/platform/timer.h"
#include "src/widget/air/airband.h"
#include "src/widget/air/aircallwindow.h"
#include "src/widget/air/airframeprobe.h"
#include "src/widget/air/airlockflow.h"
#include "src/widget/air/airchatpicker.h"
#include "src/widget/air/airsharedialog.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircontroller.h"
#include "src/widget/air/aireditmenu.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airgroupsetup.h"
#include "src/widget/air/airlistview.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/aircirclerecorder.h"
#include "src/widget/air/aircameracapture.h"
#include "src/widget/air/airqrcamera.h"
#include "src/video/callvideomode.h"
#include "src/video/cameradevice.h"
#include "src/video/camerasource.h"
#include "src/video/videosource.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airnetworkband.h"
#include "src/widget/air/airlinkcard.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airnewgroup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airownname.h"
#include "src/widget/air/airpanels.h"
#include "src/widget/air/airsettingspage.h"
#include "src/widget/air/airsource.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airupdateband.h"
#include "src/widget/air/airupdateflow.h"
#include "src/widget/air/airvideoplayer.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airvoicerecorder.h"
#include "src/widget/air/airwalk.h"
#include "src/widget/air/airyou.h"
#include "src/widget/contentdialogmanager.h"
#include "src/widget/form/addfriendform.h"
#include "src/widget/form/chatform.h"
#include "src/widget/form/filesform.h"
#include "src/widget/form/notesform.h"
#include "src/widget/form/settings/avform.h"
#include "src/widget/style.h"
#include "src/widget/translator.h"
#include "src/widget/tool/imageviewerwidget.h"
#include "src/widget/tool/messageboxmanager.h"
#include "src/widget/windowticker.h"
#include "tool/removechatdialog.h"
#include "src/persistence/smileypack.h"
#include "src/persistence/spaces.h"
#include "src/persistence/toxsave.h"
#include "src/ipc.h"

namespace {

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the file of an entry at its end: its voice note or audio
 * file stops and the player lets go of it, its circle too, and nothing plays after them; a viewer that shows it
 * closes (ChatHistory::autoDeleteLetGo).
 */
void letGoOfFile(const QString& path)
{
    AirVoicePlayer::instance().release(path);
    AirCirclePlayer::instance().release(path);
    ImageViewerWidget::closeShowing(path);
}

/** A contact as the invitation lists and Core::inviteToGroup take it. */
Air::InviteCandidate inviteCandidateOf(const Friend& frnd)
{
    Air::InviteCandidate candidate;
    candidate.friendId = static_cast<int>(frnd.getId());
    candidate.publicKey = frnd.getPublicKey().toString();
    candidate.name = frnd.getDisplayedName();
    candidate.online = Status::isOnline(frnd.getStatus());
    return candidate;
}

/**
 * The least width of the window with the list and a conversation side by side, as the old window
 * had it (mainwindow.ui): the list column and room for a conversation beside it.
 */
constexpr int leastSideBySideWidth = 775;

/**
 * The least height of the window with the list and a conversation side by side: the Air band over
 * the sections of Settings (eight rows under their heading), or over a conversation with its
 * header, a row not sent, the tray and the composer, none of them squeezed.
 */
constexpr int leastSideBySideHeight = 480;

/**
 * The least height of the list alone, as the old window had it (mainwindow.ui), and of a window
 * that holds Settings or You on its own, where the sections of Settings take 413 px.
 */
constexpr int leastSingleHeight = 420;

#ifdef Q_OS_WIN
/**
 * KHANDAQ (inbox #138): how often the taskbar of Windows is looked at, while the window shows and
 * while it is hidden, as often as AirStyle looks at the appearance of the system.
 */
constexpr int taskbarLookMs = 2000;
constexpr int taskbarLookHiddenMs = 30000;
#endif

/** The least width of a conversation in a window of its own, as the old window had it. */
constexpr int leastSeparateWidth = 720;

/**
 * How long a group the user joined still opens by itself when it comes into the list
 * (Widget::openJoinedGroup): the join of a group being left runs after the next tox_iterate, well
 * within this even on a busy core.
 */
constexpr int joinedGroupOpenWaitMs = 10000;

/**
 * KHANDAQ (0.2.60): how often the invitations kept for offline contacts are tried for those online
 * (a group disconnected when the contact came online), and how long after a contact comes online
 * theirs go: the link settles first.
 */
constexpr int outgoingInviteRetryMs = 60 * 1000;
constexpr int outgoingInviteAfterOnlineMs = 3000;

/** KHANDAQ (0.2.66): how long after the start what an earlier update left goes; the first update
 * check comes a minute later at the soonest. */
constexpr int updateCleanUpDelayMs = 10 * 1000;

/**
 * KHANDAQ (29.11.2026): how long the history's answer about where a key last wrote serves
 * (Widget::keptGroupMember): one keystroke asks about the same key several times.
 */
constexpr qint64 authorPlaceMemoMs = 2000;

const QString activateHandlerKey("activate");
const QString saveHandlerKey("save");

/**
 * The window of the app in front, which news comes over as the band (E22): the main window or a
 * window of chats. Null while another app is in front or the window is minimized, where the system
 * notification says it, and while Notify about new messages is off, where nothing says it.
 */
QWidget* bandWindow(QWidget* mainWindow, bool notify)
{
    if (!notify) {
        return nullptr;
    }
    QWidget* const active = QApplication::activeWindow();
    if (!active || !active->isVisible() || active->isMinimized()) {
        return nullptr;
    }
    if (active == mainWindow || qobject_cast<ContentDialog*>(active) != nullptr) {
        return active;
    }
    return nullptr;
}

/**
 * KHANDAQ (task 18, D6): the words of a band for the body its level gives (Air::Notify::shown): text is what came,
 * a file of a contact by its kind or its name.
 */
QString bandWords(Air::Notify::Body body, const QString& text, const QString& filename)
{
    using AirStrings::Text;
    switch (body) {
    case Air::Notify::Body::Text:
    case Air::Notify::Body::Reaction:
        return text;
    case Air::Notify::Body::FileKind:
        if (!filename.isEmpty()) {
            // KHANDAQ (0.2.64): a voice note, a video or a photo by its kind, any other file by name.
            const QString kind = AirStrings::fileKindWords(filename);
            return kind.isEmpty() ? AirStrings::fileWords(filename) : kind;
        }
        return text;
    case Air::Notify::Body::NewMessage:
        return AirStrings::text(Text::NotifyNewMessage);
    case Air::Notify::Body::NewReaction:
        return AirStrings::text(Text::NotifyNewReaction);
    case Air::Notify::Body::IncomingCall:
        return AirStrings::text(Text::CallIncoming);
    case Air::Notify::Body::NewFile:
        break;
    }
    return AirStrings::text(Text::NotifyIncomingFile);
}

/** At No sender name a band is the app's: its name and its logo, nothing of who wrote or where. */
void appBand(AirBanner::Content* band)
{
    band->title = QString::fromLatin1(Air::Notify::appTitle);
    band->tile = AirBanner::Tile::App;
}

/**
 * The main window comes to the top for what a band opens there. The band is up in a window of the
 * app in front, so this is no forceShow, which hides and shows the window to get it out of the Dock.
 */
void bringForward(QWidget* mainWindow)
{
    if (mainWindow->isMinimized()) {
        mainWindow->showNormal();
    }
    mainWindow->raise();
    mainWindow->activateWindow();
}

/**
 * KHANDAQ (0.2.64): what the alert of a reaction to a message of ours says
 * (AirStrings::reactionWords), of the text of the entry it found or of its file by name.
 */
QString reactionWords(const Air::MessageEffect& effect, const SessionChatLog::EffectResult& result)
{
    const bool isFile = effect.anchor == Air::MessageEffect::Anchor::File;
    return AirStrings::reactionWords(effect.emoji, effect.anchor,
                                     isFile ? result.file.fileName : result.before.content);
}

/**
 * KHANDAQ (0.2.57): an offer of a file of the person whose entry the chat shows, ended, under the
 * same Tox file id: from before an interruption that outlasted the wait, a restart of either side,
 * or Send again (Air::fileResume). An entry that still moves is not one: CoreFile goes on with it.
 * KHANDAQ (0.2.91): what the chat says of it goes to facts; what its path holds is read off the
 * main thread (Air::offerPlan).
 */
/** KHANDAQ (task 14, desktop part 2): the steady clock of the notices (NoticeBook). */
qint64 noticeClockMs()
{
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

void knownOffer(const ChatHistory* chatLog, const ToxFile& offer, Air::OfferFacts& facts)
{
    ToxFile shown;
    if (!chatLog || !chatLog->findFileEntry(offer.resumeFileId, ToxFile::RECEIVING, &shown)) {
        return;
    }
    const bool ended = shown.status == ToxFile::BROKEN || shown.status == ToxFile::CANCELED
                       || shown.status == ToxFile::FINISHED;
    if (!ended) {
        return;
    }
    facts.known = true;
    Air::FileHere& here = facts.here;
    here.id = shown.resumeFileId;
    here.size = static_cast<qint64>(shown.progress.getFileSize());
    here.status = shown.status;
    // Only an interruption goes on by itself. One the person cancelled or declined waits for
    // their tap, also once an offer of it again ended unanswered; one its sender or a failure
    // stopped waits for it or for the downloads rule, as a new offer does.
    here.refused = shown.refusedHere;
    here.accepted = shown.status == ToxFile::BROKEN && !shown.filePath.isEmpty();
    facts.shownPath = shown.filePath;
    facts.shownStamp = shown.stamp;
    facts.placeChosen = shown.placeChosen;
    facts.laterGoesThere = here.accepted && chatLog->laterFileGoesTo(shown);
}

/** KHANDAQ (sounds, 29.11.2026): the file of a sound of docs/SOUNDS.md (IAudioSink::getSound). */
IAudioSink::Sound sinkSound(Air::Sounds::Sound sound)
{
    using Air::Sounds::Sound;
    switch (sound) {
    case Sound::MessageIn:
        return IAudioSink::Sound::MessageIn;
    case Sound::MessageOut:
        return IAudioSink::Sound::MessageOut;
    case Sound::Notification:
        return IAudioSink::Sound::NewMessage;
    case Sound::CallIncoming:
        return IAudioSink::Sound::IncomingCall;
    case Sound::CallWaiting:
        return IAudioSink::Sound::CallWaiting;
    case Sound::CallOutgoing:
        return IAudioSink::Sound::OutgoingCall;
    case Sound::CallConnected:
        return IAudioSink::Sound::CallConnected;
    case Sound::CallEnded:
        return IAudioSink::Sound::CallEnd;
    case Sound::None:
        break;
    }
    assert(false);
    return IAudioSink::Sound::NewMessage;
}

/** Something of this kind came, for its sound (Widget::newMessageAlert). */
Air::Sounds::Facts arrivalOf(Air::Sounds::Kind kind)
{
    Air::Sounds::Facts arrival;
    arrival.event = Air::Sounds::Event::Arrived;
    arrival.kind = kind;
    return arrival;
}

} // namespace

bool Widget::toxActivateEventHandler(const QByteArray& data, void* userData)
{
    std::ignore = data;

    qDebug() << "Handling" << activateHandlerKey << "event from other instance";
    static_cast<Widget*>(userData)->forceShow();
    return true;
}

Widget* Widget::instance{nullptr};

Widget::Widget(Profile& profile_, IAudioControl& audio_, CameraSource& cameraSource_,
               Settings& settings_, Style& style_, IPC& ipc_, Nexus& nexus_, QWidget* parent)
    : QMainWindow(parent)
    , profile{profile_}
    , trayMenu{nullptr}
    , ui(new Ui::MainWindow)
    , activeChatroomWidget{nullptr}
    , eventFlag(false)
    , eventIcon(false)
    , audio(audio_)
    , settings(settings_)
    , notifier{settings}
    , smileyPack(new SmileyPack(settings))
    , documentCache(new DocumentCache(*smileyPack, settings))
    , cameraSource{cameraSource_}
    , style{style_}
    , messageBoxManager(new MessageBoxManager(this))
    , friendList(new FriendList())
    , groupList(new GroupList())
    , contentDialogManager(new ContentDialogManager(*friendList))
    , ipc{ipc_}
    , toxSave(new ToxSave{ipc, *this})
    , nexus{nexus_}
    , fileOffers(new Air::FileSteps)
    , groupFiles(new Air::FileSteps)
{
    installEventFilter(this);
    QString locale = settings.getTranslation();
    Translator::translate(locale);
    space = Spaces::isSpaceName(profile.getName());
}

void Widget::init()
{
    ui->setupUi(this);
    // Voice notes play through the output of calls, and are recorded from their microphone.
    AirVoicePlayer& voicePlayer = AirVoicePlayer::instance();
    voicePlayer.setAudio(&audio);
    AirVoiceRecorder::instance().setAudio(&audio);
    // KHANDAQ (task 26): video messages play their sound through the same output.
    AirCirclePlayer::instance().setAudio(&audio);
    // KHANDAQ (MED-04): and the videos of the viewer.
    AirVideoPlayer::instance().setAudio(&audio);
    // KHANDAQ (task 26, desktop recording): and are recorded from the microphone and the camera of
    // calls. Switch camera turns to the next camera that is not a screen; once the recording
    // ends, the camera of Settings is the one calls open again.
    {
        AirCircleRecorder& circles = AirCircleRecorder::instance();
        circles.setAudio(&audio);
        const auto cameras = [] {
            QStringList names;
            for (const auto& device : CameraDevice::getDeviceList()) {
                if (device.first != QLatin1String("none") && !CameraDevice::isScreen(device.first)) {
                    names.append(device.first);
                }
            }
            return names;
        };
        const auto current = std::make_shared<QString>();
        AirCircleRecorder::Camera camera;
        camera.source = &cameraSource;
        camera.prepare = [this, current] {
            if (cameraSource.isNone()) {
                cameraSource.setupDefault();
            }
            *current = CameraDevice::getDefaultDeviceName(settings);
        };
        camera.canSwitch = [cameras] { return cameras().size() > 1; };
        camera.switchCamera = [this, cameras, current] {
            const QStringList names = cameras();
            if (names.size() < 2) {
                return;
            }
            const QString next = names.at((names.indexOf(*current) + 1) % names.size());
            *current = next;
            // KHANDAQ (task 55): at the size of Camera quality, as a call opens it.
            const VideoMode mode = CallVideoMode::preferred(CameraDevice::getVideoModes(next),
                                                            settings.getCameraQuality());
            cameraSource.setupDevice(next, mode);
        };
        camera.restore = [this, current] {
            if (*current != CameraDevice::getDefaultDeviceName(settings)) {
                cameraSource.setupDefault();
            }
        };
        circles.setCamera(camera);
        connect(&cameraSource, &CameraSource::openFailed, &circles,
                &AirCircleRecorder::cameraFailed, Qt::QueuedConnection);

        // KHANDAQ (parity CNT-03, wave 3): Camera of the QR menu reads with the same camera, the
        // one of Settings; a computer with no camera but the screen has none to offer.
        AirQrCamera::Camera reader;
        reader.source = &cameraSource;
        reader.present = [cameras] { return !cameras().isEmpty(); };
        reader.prepare = [this] {
            if (cameraSource.isNone()) {
                cameraSource.setupDefault();
            }
        };
        AirQrCamera::setCamera(reader);
        connect(&cameraSource, &CameraSource::openFailed, this, [] { AirQrCamera::cameraFailed(); },
                Qt::QueuedConnection);

        // KHANDAQ (parity MED-07): Camera of the attach menu takes photos and videos with the same
        // camera, the one of Settings, turning to another as a circle does, and the microphone of calls.
        AirCameraCapture::Camera shooter;
        shooter.source = &cameraSource;
        shooter.present = [cameras] { return !cameras().isEmpty(); };
        shooter.prepare = camera.prepare;
        shooter.canSwitch = camera.canSwitch;
        shooter.switchCamera = camera.switchCamera;
        shooter.restore = camera.restore;
        // KHANDAQ (task 55): a video in Camera quality of Settings > Calls.
        shooter.quality = [this] { return settings.getCameraQuality(); };
        AirCameraShot::setCamera(shooter);
        AirCameraShot::setAudio(&audio);
        connect(&cameraSource, &CameraSource::openFailed, this, [] { AirCameraShot::cameraFailed(); },
                Qt::QueuedConnection);
    }
    // KHANDAQ (media speed, 30.11.2026): the speed of the notes is the app's, kept for the next
    // start.
    voicePlayer.setSpeed(settings.getVoiceSpeed());
    connect(&voicePlayer, &AirVoicePlayer::speedChanged, this, [this](int percent) {
        settings.setVoiceSpeed(percent);
        settings.saveGlobal();
    });
    // KHANDAQ (sounds v2, 30.11.2026): Choose sound in a chat's menus names the set of the settings
    // and plays what is picked (docs/SOUNDS.md, rule 10).
    AirMuteMenu::setSounds({[this] { return settings.getSoundSet(); },
                            [this](const QString& set) { previewSoundSet(set); },
                            [this] { stopSoundPreview(); }});

#ifndef Q_OS_MAC
    // macOS Dock uses CFBundle icns; setWindowIcon() with tray SVGs causes a white frame.
    QIcon themeIcon = QIcon::fromTheme("khandaq");
    if (!themeIcon.isNull()) {
        setWindowIcon(themeIcon);
    }
#endif

    icon_size = 15;

    actionShow = new QAction(this);
    connect(actionShow, &QAction::triggered, this, &Widget::forceShow);

    // Preparing icons and set their size
    statusOnline = new QAction(this);
    statusOnline->setIcon(
        prepareIcon(Status::getIconPath(Status::Status::Online), icon_size, icon_size));
    connect(statusOnline, &QAction::triggered, this, &Widget::setStatusOnline);

    statusAway = new QAction(this);
    statusAway->setIcon(prepareIcon(Status::getIconPath(Status::Status::Away), icon_size, icon_size));
    connect(statusAway, &QAction::triggered, this, &Widget::setStatusAway);

    statusBusy = new QAction(this);
    statusBusy->setIcon(prepareIcon(Status::getIconPath(Status::Status::Busy), icon_size, icon_size));
    connect(statusBusy, &QAction::triggered, this, &Widget::setStatusBusy);

    actionLogout = new QAction(this);
    actionLogout->setIcon(prepareIcon(":/img/others/logout-icon.svg", icon_size, icon_size));

    actionQuit = new QAction(this);
#ifndef Q_OS_OSX
    actionQuit->setMenuRole(QAction::QuitRole);
#endif

    actionQuit->setIcon(
        prepareIcon(style.getImagePath("rejectCall/rejectCall.svg", settings), icon_size, icon_size));
    connect(actionQuit, &QAction::triggered, qApp, &QApplication::quit);

    layout()->setContentsMargins(0, 0, 0, 0);

    profilePicture = new MaskablePixmapWidget(this, QSize(40, 40), ":/img/avatar_mask.svg");
    profilePicture->setPixmap(QPixmap(":/img/contact_dark.svg"));
    profilePicture->setClickable(true);
    profilePicture->setObjectName("selfAvatar");
    ui->myProfile->insertWidget(0, profilePicture);
    ui->myProfile->insertSpacing(1, 7);

    filterMenu = new QMenu(this);
    filterGroup = new QActionGroup(this);
    filterDisplayGroup = new QActionGroup(this);

    filterDisplayName = new QAction(this);
    filterDisplayName->setCheckable(true);
    filterDisplayName->setChecked(true);
    filterDisplayGroup->addAction(filterDisplayName);
    filterMenu->addAction(filterDisplayName);
    filterDisplayActivity = new QAction(this);
    filterDisplayActivity->setCheckable(true);
    filterDisplayGroup->addAction(filterDisplayActivity);
    filterMenu->addAction(filterDisplayActivity);
    settings.getFriendSortingMode() == FriendListWidget::SortingMode::Name
        ? filterDisplayName->setChecked(true)
        : filterDisplayActivity->setChecked(true);
    filterMenu->addSeparator();

    filterAllAction = new QAction(this);
    filterAllAction->setCheckable(true);
    filterAllAction->setChecked(true);
    filterGroup->addAction(filterAllAction);
    filterMenu->addAction(filterAllAction);
    filterOnlineAction = new QAction(this);
    filterOnlineAction->setCheckable(true);
    filterGroup->addAction(filterOnlineAction);
    filterMenu->addAction(filterOnlineAction);
    filterOfflineAction = new QAction(this);
    filterOfflineAction->setCheckable(true);
    filterGroup->addAction(filterOfflineAction);
    filterMenu->addAction(filterOfflineAction);
    filterFriendsAction = new QAction(this);
    filterFriendsAction->setCheckable(true);
    filterGroup->addAction(filterFriendsAction);
    filterMenu->addAction(filterFriendsAction);
    filterGroupsAction = new QAction(this);
    filterGroupsAction->setCheckable(true);
    filterGroup->addAction(filterGroupsAction);
    filterMenu->addAction(filterGroupsAction);

    ui->searchContactFilterBox->setMenu(filterMenu);

    core = &profile.getCore();
    auto coreExt = core->getExt();

    sharedMessageProcessorParams.reset(new MessageProcessor::SharedParams(core->getMaxMessageSize(), coreExt->getMaxExtendedMessageSize()));
    groupMessageProcessorParams.reset(
        new MessageProcessor::SharedParams(Core::getMaxGroupMessageSize(),
                                           coreExt->getMaxExtendedMessageSize()));

    chatListWidget = new FriendListWidget(*core, this, settings, style,
        *messageBoxManager, *friendList, *groupList, profile, settings.getGroupchatPosition());
    connect(chatListWidget, &FriendListWidget::searchCircle, this, &Widget::searchCircle);
    connect(chatListWidget, &FriendListWidget::connectCircleWidget, this,
            &Widget::connectCircleWidget);
    ui->friendList->setWidget(chatListWidget);
    ui->friendList->setLayoutDirection(Qt::RightToLeft);
    ui->friendList->setContextMenuPolicy(Qt::CustomContextMenu);

    ui->statusLabel->setEditable(true);

    QMenu* statusButtonMenu = new QMenu(ui->statusButton);
    statusButtonMenu->addAction(statusOnline);
    statusButtonMenu->addAction(statusAway);
    statusButtonMenu->addAction(statusBusy);
    ui->statusButton->setMenu(statusButtonMenu);

    // disable proportional scaling
    ui->mainSplitter->setStretchFactor(0, 0);
    ui->mainSplitter->setStretchFactor(1, 1);

    onStatusSet(Status::Status::Offline);

    // Disable some widgets until we're connected to the DHT
    ui->statusButton->setEnabled(false);

    style.setThemeColor(settings, settings.getThemeColor());

    CoreFile* coreFile = core->getCoreFile();
    filesForm = new FilesForm(*coreFile, settings, style, *messageBoxManager, *friendList);
    addFriendForm = new AddFriendForm(core->getSelfId(), settings, style,
        *messageBoxManager, *core);
#if UPDATE_CHECK_ENABLED
    // Before the Air screen, which puts the band of a new version under the band of no network.
    // KHANDAQ (task 15): the last verified manifest is kept apart from the profiles.
    updateCheck = std::unique_ptr<UpdateCheck>(new UpdateCheck(
        settings, UpdateCheck::Setup::forThisCopy(QDir(settings.getPaths().getAppCacheDirPath())
                                                      .filePath(QStringLiteral("update-manifest")))));
    connect(updateCheck.get(), &UpdateCheck::updateAvailable, this, &Widget::onUpdateAvailable);
    {
        UpdateInstaller::Setup installSetup;
        installSetup.manifest = updateCheck->manifestUrl();
        installSetup.layout = updateCheck->layout();
        installSetup.running = updateCheck->runningVersion();
        installSetup.portable = settings.getPaths().isPortable();
        installSetup.downloads = UpdateInstaller::downloadsFolder(installSetup.portable);
        installSetup.noteIntro = AirStrings::text(AirStrings::Text::UpdateNoteIntro);
        installSetup.noteAction = AirStrings::text(AirStrings::Text::UpdateNoteAction);
        // KHANDAQ (task 15): the hand-over waits for a call, a voice recording or a file transfer,
        // and the Linux package is installed with the person's yes (docs/UPDATES.md section 9).
        installSetup.busy = [this] { return updateBusy(); };
#if defined(Q_OS_LINUX)
        installSetup.pkexec = QStringLiteral("/usr/bin/pkexec");
#endif
#if defined(Q_OS_MACOS)
        // KHANDAQ (13.12.2026, UPDATES.md 9.1): a bundle that is not the person's to replace is
        // swapped as root after macOS asks for an administrator's password, in words that name
        // Khandaq and the version.
        installSetup.osascript = QStringLiteral("/usr/bin/osascript");
#endif
        installSetup.adminPrompt = AirStrings::text(AirStrings::Text::UpdateAdminPrompt);
        updateInstaller =
            std::unique_ptr<UpdateInstaller>(new UpdateInstaller(settings, installSetup));
        connect(updateInstaller.get(), &UpdateInstaller::quitRequested, this,
                &Widget::quitForUpdate);
        connect(updateInstaller.get(), &UpdateInstaller::restartRequested, this,
                &Widget::restartForUpdate);
    }
    updateFlow = new AirUpdateFlow(*updateCheck, *updateInstaller, [this] { return updateBusy(); },
                                   this);
#endif
    setupAir();
    profileInfo = new ProfileInfo(core, &profile, settings, nexus);
    youPage = new AirYouPage(*profileInfo);
    // Your photo as the "you" block has it: your initials on the ink tile while you have none.
    youPage->setPhoto(airSource->selfAvatar());
    connect(airSource, &AirSource::selfAvatarChanged, youPage,
            [this] { youPage->setPhoto(airSource->selfAvatar()); });
    // KHANDAQ (My profile, task 20): the state of your node under your name, as the band has it;
    // a press on it opens the state of the network, in Settings, as the line in the band does.
    youPage->setNetwork(airSource->networkState());
    connect(airSource, &AirSource::networkChanged, youPage,
            [this] { youPage->setNetwork(airSource->networkState()); });
    connect(youPage, &AirYouPage::networkRequested, this, [this] {
        onShowSettings();
        settingsScreen().showSection(AirSettingsPage::Section::Network);
    });

    // Made before the check runs, so that an update it finds reaches About.
    settingsScreen();
#if UPDATE_CHECK_ENABLED
    updateCheck->start();
    // What an earlier update left behind goes once the window is up, before any download can start.
    QTimer::singleShot(updateCleanUpDelayMs, updateInstaller.get(), &UpdateInstaller::cleanUp);
#endif

    notificationGenerator.reset(new NotificationGenerator(settings, &profile));
    // A click on the notification brings the window forward, as a click on the icon does, and
    // opens what it spoke of, as a click on the band in the window does (inbox #91).
#if DESKTOP_NOTIFICATIONS
    connect(&notifier, &DesktopNotify::notificationClosed, notificationGenerator.get(),
            &NotificationGenerator::onNotificationActivated);
    connect(&notifier, &DesktopNotify::activated, this, &Widget::openNotified);
#else
    connect(&notifier, &TrayNotify::notificationClosed, notificationGenerator.get(),
            &NotificationGenerator::onNotificationActivated);
    connect(&notifier, &TrayNotify::activated, this, &Widget::openNotified);
#endif

    // connect logout tray menu action
    connect(actionLogout, &QAction::triggered, this, &Widget::askLogout);


    // KHANDAQ (0.2.57): the alert of a file offered is in dispatchFile, which knows whether the
    // offer is a new file or goes on in its entry.
    connect(ui->addButton, &QPushButton::clicked, this, [this] { openNewContact(QString()); });
    connect(ui->transferButton, &QPushButton::clicked, this, &Widget::onTransferClicked);
    connect(ui->settingsButton, &QPushButton::clicked, this, &Widget::onShowSettings);

    // KHANDAQ (Figma): Чаты / Группы / Избранные segmented tabs reuse the existing, tested chat-list
    // filter actions (filterGroup → searchChats), so no new filtering logic is introduced.
    // Избранные has no backing model yet → maps to the friends/contacts filter as a placeholder.
    connect(ui->chatTabChats, &QPushButton::clicked, this, [this]() { filterAllAction->trigger(); });
    connect(ui->chatTabGroups, &QPushButton::clicked, this, [this]() { filterGroupsAction->trigger(); });
    connect(ui->chatTabFavorites, &QPushButton::clicked, this, [this]() { filterFriendsAction->trigger(); });
    connect(profilePicture, &MaskablePixmapWidget::clicked, this, &Widget::showProfile);
    connect(ui->nameLabel, &CroppingLabel::clicked, this, &Widget::showProfile);
    connect(ui->statusLabel, &CroppingLabel::editFinished, this, &Widget::onStatusMessageChanged);
    connect(ui->mainSplitter, &QSplitter::splitterMoved, this, &Widget::onSplitterMoved);
    connect(addFriendForm, &AddFriendForm::friendRequested, this, &Widget::friendRequested);
    // KHANDAQ (power, 01.12.2026): each for itself and only as often as it needs. One timer did the
    // three every second, for as long as the app ran.
    awayTimer.setSingleShot(true);
    connect(&awayTimer, &QTimer::timeout, this, &Widget::onUserAwayCheck);
    connect(&settings, &Settings::autoAwayTimeChanged, this, &Widget::onUserAwayCheck);
    awayTimer.start(1000);
    trayMarkTimer.setInterval(1000);
    connect(&trayMarkTimer, &QTimer::timeout, this, &Widget::onEventIconTick);
    connect(&trayTimer, &QTimer::timeout, this, &Widget::onTryCreateTrayIcon);
    trayTimer.start(1000);
#ifdef Q_OS_WIN
    // KHANDAQ (inbox #138, 04.12.2026): the icon in the tray and on the window's button takes the
    // light or the dark of the taskbar, looked at as often as the appearance of the system is
    // (AirStyle), so a change in the settings of Windows shows without a restart.
    trayIcons.lookAtTaskbar();
    auto* const taskbarLook = new WindowTicker(taskbarLookMs, taskbarLookHiddenMs, this);
    connect(taskbarLook, &WindowTicker::tick, this, [this] {
        if (trayIcons.lookAtTaskbar()) {
            updateIcons();
        }
    });
    taskbarLook->follow(this);
#endif
    connect(ui->searchContactText, &QLineEdit::textChanged, this, &Widget::searchChats);
    connect(filterGroup, &QActionGroup::triggered, this, &Widget::searchChats);
    connect(filterDisplayGroup, &QActionGroup::triggered, this, &Widget::changeDisplayMode);

    // NOTE: Order of these signals as well as the use of QueuedConnection is important!
    // Qt::AutoConnection, signals emitted from the same thread as Widget will
    // be serviced before other signals. This is a problem when we have tight
    // calls between file control and file info callbacks.
    //
    // File info callbacks are called from the core thread and will use
    // QueuedConnection by default, our control path can easily end up on the
    // same thread as widget. This can result in the following behavior if we
    // are not careful
    //
    // * File data is received
    // * User presses pause at the same time
    // * Pause waits for data receive callback to complete (and emit fileTransferInfo)
    // * Pause is executed and emits fileTransferPaused
    // * Pause signal is handled by Qt::DirectConnection
    // * fileTransferInfo signal is handled after by Qt::QueuedConnection
    //
    // This results in stale file state! In these conditions if we are not
    // careful toxcore will think we are paused but our UI will think we are
    // resumed, because the last signal they got was a transmitting file info
    // signal!
    connect(coreFile, &CoreFile::fileTransferInfo, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileSendStarted, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileReceiveRequested, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferAccepted, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferCancelled, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferFinished, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferPaused, this, &Widget::dispatchFile, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferRemotePausedUnpaused, this, &Widget::dispatchFileWithBool, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileTransferBrokenUnbroken, this, &Widget::dispatchFileWithBool, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileSendCut, this, &Widget::onFileSendCut, Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileSendFailed, this, &Widget::dispatchFileSendFailed, Qt::QueuedConnection);
    // KHANDAQ (task 14): a file over the cap, an earlier Khandaq of the person, no room, a failed
    // write: said instead of nothing.
    connect(coreFile, &CoreFile::fileOverLimit, this,
            [this](uint32_t friendId, qint64 bytes) {
                tellAboutFile(friendId,
                              AirStrings::fileIncomingOverLimitText(bytes, Translator::locale()));
            },
            Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileOverTheirLimit, this,
            [this](uint32_t friendId) {
                tellAboutFile(friendId, AirStrings::fileTheirLimitText(Translator::locale()));
            },
            Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileNoRoom, this,
            [this](uint32_t friendId, const QString& fileName, qint64 neededBytes, qint64 freeBytes) {
                tellAboutFile(friendId, AirStrings::fileNoSpaceText(fileName, neededBytes, freeBytes,
                                                                     Translator::locale()));
            },
            Qt::QueuedConnection);
    // KHANDAQ (inbox #106, task 14): a person asks for a file of ours again; ours asked of a person
    // went unanswered.
    connect(coreFile, &CoreFile::fileAskedAgain, this, &Widget::onFileAskedAgain,
            Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileNotOfferedAgain, this,
            [this](uint32_t friendId) {
                const Friend* const f = friendList->findFriend(friendList->id2Key(friendId));
                const QString person = f ? Names::isolate(f->getDisplayedName()) : QString();
                tellAboutFile(friendId,
                              AirStrings::text(AirStrings::Text::FileNotSentAgain).arg(person));
            },
            Qt::QueuedConnection);
    connect(coreFile, &CoreFile::fileWriteFailed, this,
            [this](uint32_t friendId) {
                tellAboutFile(friendId, AirStrings::text(AirStrings::Text::FileNotWritable));
            },
            Qt::QueuedConnection);
    // NOTE: We intentionally do not connect the fileUploadFinished and fileDownloadFinished signals
    // because they are duplicates of fileTransferFinished NOTE: We don't hook up the
    // fileNameChanged signal since it is only emitted before a fileReceiveRequest. We get the
    // initial request with the sanitized name so there is no work for us to do

    // KHANDAQ (task 18, D2): the lock over this window and the app's other windows. What the menu bar, the dock and
    // the tray could do behind it waits until it opens; Show, Quit and the window's own items stay.
    lockCover = new LockCover(*this, this);
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md): the small window of a call over other
    // programs while this window is not in front, its places kept in khandaq.ini.
    callOnTop = new AirCallOnTop(*this, this);
    callOnTop->setEnabled(settings.getCallOnTop());
    AirCallOnTop::Store callPlaces;
    callPlaces.places = [this] { return settings.getCallWindowPlaces(); };
    callPlaces.lastScreen = [this] { return settings.getCallWindowScreen(); };
    callPlaces.keep = [this](const QString& screen, const QPoint& at) {
        settings.setCallWindowPlace(screen, at);
        settings.saveGlobal();
    };
    callOnTop->setStore(callPlaces);
    connect(&settings, &Settings::callOnTopChanged, callOnTop, &AirCallOnTop::setEnabled);
    connect(callOnTop, &AirCallOnTop::openRequested, this, &Widget::openCallOf);
    // KHANDAQ (task 18, D8): Log out leads to the sign-in window of the computer's profiles, which the second space is
    // not one of: it locks instead (Lock), and Log out is not offered in it.
    actionLogout->setVisible(!space);
    for (QAction* const action : {statusOnline, statusAway, statusBusy, actionLogout}) {
        lockCover->guard(action);
    }

    // KHANDAQ (task 18, D3; DESIGN-spaces.md 13.1): Lock in the menu, the tray and Ctrl+L (Command-L on macOS), shown
    // while a lock is set; and the lock that comes by itself, after the interval of this profile.
    lockAction = new QAction(this);
    lockAction->setShortcut(QKeySequence(Qt::CTRL + Qt::Key_L));
    lockAction->setVisible(false);
    connect(lockAction, &QAction::triggered, this, [this] { lockNow(); });
    addAction(lockAction);
    autoLock = new AutoLock(this);
    autoLock->setInterval(settings.getLockInterval());
    connect(&settings, &Settings::lockIntervalChanged, autoLock, &AutoLock::setInterval);
    connect(autoLock, &AutoLock::due, this, [this] { lockNow(); });
    // KHANDAQ (task 18, D10): the tenth wrong try in a row with erasing on, or Erase everything held at the lock.
    connect(lockCover, &LockCover::eraseDue, this, &Widget::eraseEverything);
    connect(lockCover, &LockCover::unlocked, this, [this](int slot, bool withoutPin) {
        if (slot == 1) {
            // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3): the second space's PIN: this space stops and that one opens,
            // in a turn of the event loop of its own, as this window goes with it.
            unlockPassword.reset();
            const std::shared_ptr<LockVault::Opened> opened = lockCover->takeOpened();
            Nexus* const switcher = &nexus;
            QTimer::singleShot(0, switcher, [switcher, opened, withoutPin] { switcher->openSpace(opened, withoutPin); });
            return;
        }
        refreshLock();
        // KHANDAQ (task 18, D4): the window in front is seen now, and what waited for the lock goes (links: Nexus).
        if (isActiveWindow()) {
            seenAtTheWindow();
        }
        emit lockOpened();
        if (withoutPin) {
            // DESIGN-spaces.md 11: opened by a recovery key or the profile's password, a new PIN is set now; it keeps
            // the SK a recovery key opened, or seals this profile's .lockkey again with its password (D6).
            AirLockFlow::Kept kept;
            kept.slot = lockCover->takeOpened();
            kept.password = unlockPassword;
            AirLockFlow::setAfterForgot(this, lockPlace(), kept, [this](bool) { refreshLock(); });
        }
        unlockPassword.reset();
    });

    // keyboard shortcuts
    auto* const quitShortcut = new QShortcut(Qt::CTRL + Qt::Key_Q, this);
    connect(quitShortcut, &QShortcut::activated, qApp, &QApplication::quit);
    new QShortcut(Qt::CTRL + Qt::SHIFT + Qt::Key_Tab, this, SLOT(previousChat()));
    new QShortcut(Qt::CTRL + Qt::Key_Tab, this, SLOT(nextChat()));
    new QShortcut(Qt::CTRL + Qt::Key_PageUp, this, SLOT(previousChat()));
    new QShortcut(Qt::CTRL + Qt::Key_PageDown, this, SLOT(nextChat()));
    new QShortcut(Qt::Key_F11, this, SLOT(toggleFullscreen()));

#ifdef Q_OS_MAC
    QMenuBar* globalMenu = nexus.globalMenuBar;
    QAction* windowMenu = nexus.windowMenu->menuAction();
    QAction* viewMenu = nexus.viewMenu->menuAction();
    QAction* frontAction = nexus.frontAction;

    fileMenu = globalMenu->insertMenu(viewMenu, new QMenu(this));

    editProfileAction = fileMenu->menu()->addAction(QString());
    connect(editProfileAction, &QAction::triggered, this, &Widget::showProfile);
    fileMenu->menu()->addAction(lockAction);

    changeStatusMenu = fileMenu->menu()->addMenu(QString());
    fileMenu->menu()->addAction(changeStatusMenu->menuAction());
    changeStatusMenu->addAction(statusOnline);
    changeStatusMenu->addSeparator();
    changeStatusMenu->addAction(statusAway);
    changeStatusMenu->addAction(statusBusy);

    fileMenu->menu()->addSeparator();
    logoutAction = fileMenu->menu()->addAction(QString());
    connect(logoutAction, &QAction::triggered, this, &Widget::askLogout);

    editMenu = globalMenu->insertMenu(viewMenu, new QMenu(this));
    // KHANDAQ (task 19A, 03.12.2026): Undo, Redo, Cut, Copy, Paste and Select All on what has the
    // focus; the menu stood empty.
    AirEditMenu::fill(*editMenu->menu());

    // qTox's Filter submenu stays out of View: it sorted and filtered the old list, which the
    // window no longer shows, so its "Friends" and "By Activity" changed nothing anyone sees.

    contactMenu = globalMenu->insertMenu(windowMenu, new QMenu(this));

    addContactAction = contactMenu->menu()->addAction(QString());
    connect(addContactAction, &QAction::triggered, this, [this] { openNewContact(QString()); });

    nextConversationAction = new QAction(this);
    nexus.windowMenu->insertAction(frontAction, nextConversationAction);
    nextConversationAction->setShortcut(QKeySequence::SelectNextPage);
    connect(nextConversationAction, &QAction::triggered, [this]() {
        if (contentDialogManager->current() == QApplication::activeWindow())
            contentDialogManager->current()->cycleChats(true);
        else if (QApplication::activeWindow() == this)
            cycleChats(true);
    });

    previousConversationAction = new QAction(this);
    nexus.windowMenu->insertAction(frontAction, previousConversationAction);
    previousConversationAction->setShortcut(QKeySequence::SelectPreviousPage);
    connect(previousConversationAction, &QAction::triggered, [this] {
        if (contentDialogManager->current() == QApplication::activeWindow())
            contentDialogManager->current()->cycleChats(false);
        else if (QApplication::activeWindow() == this)
            cycleChats(false);
    });

    windowMenu->menu()->insertSeparator(frontAction);

    QAction* preferencesAction = viewMenu->menu()->addAction(QString());
    preferencesAction->setMenuRole(QAction::PreferencesRole);
    connect(preferencesAction, &QAction::triggered, this, &Widget::onShowSettings);

    QAction* aboutAction = viewMenu->menu()->addAction(QString());
    aboutAction->setMenuRole(QAction::AboutRole);
    connect(aboutAction, &QAction::triggered, [this]() {
        onShowSettings();
        settingsScreen().showSection(AirSettingsPage::Section::About);
    });
    for (QAction* const action : {editProfileAction, logoutAction, addContactAction, nextConversationAction,
                                  previousConversationAction, preferencesAction, aboutAction}) {
        lockCover->guard(action);
    }

    QMenu* dockChangeStatusMenu = new QMenu(tr("Status"), this);
    dockChangeStatusMenu->addAction(statusOnline);
    statusOnline->setIconVisibleInMenu(true);
    dockChangeStatusMenu->addSeparator();
    dockChangeStatusMenu->addAction(statusAway);
    dockChangeStatusMenu->addAction(statusBusy);
    nexus.dockMenu->addAction(dockChangeStatusMenu->menuAction());

    connect(this, &Widget::windowStateChanged, &nexus, &Nexus::onWindowStateChanged);
#endif

    contentLayout = nullptr;
    onSeparateWindowChanged(settings.getSeparateWindow(), false);

    ui->addButton->setCheckable(true);
    ui->groupButton->setCheckable(true);
    ui->transferButton->setCheckable(true);
    ui->settingsButton->setCheckable(true);

    if (contentLayout) {
        showNoChat();
    }

    // restore window state
    geometryRestored = restoreGeometry(settings.getWindowGeometry());
    restoreState(settings.getWindowState());
    SplitterRestorer restorer(ui->mainSplitter);
    restorer.restore(settings.getSplitterState(), size());
    // The saved state and the restorer bring back the style's handle width; Air draws a hairline.
    ui->mainSplitter->setHandleWidth(static_cast<int>(AirTokens::Stroke::hairline));

    friendRequestsButton = nullptr;

    connect(addFriendForm, &AddFriendForm::friendRequested, this, &Widget::friendRequestsUpdate);
    connect(addFriendForm, &AddFriendForm::friendRequestsSeen, this, &Widget::friendRequestsUpdate);

    // settings
    connect(&settings, &Settings::showSystemTrayChanged, this, &Widget::onSetShowSystemTray);
    connect(&settings, &Settings::separateWindowChanged, this, &Widget::onSeparateWindowClicked);
    connect(&settings, &Settings::compactLayoutChanged, chatListWidget,
            &FriendListWidget::onCompactChanged);
    connect(&settings, &Settings::groupchatPositionChanged, chatListWidget,
            &FriendListWidget::onGroupchatPositionChanged);

    connect(&style, &Style::themeReload, this, &Widget::reloadTheme);

    reloadTheme();
    updateIcons();
    retranslateUi();
    Translator::registerHandler(std::bind(&Widget::retranslateUi, this), this);

    // KHANDAQ (task 18, D3; DESIGN-spaces.md 13.1): with a lock set on this computer, the window opens at the lock
    // screen, before anything of the profile is on the screen. KHANDAQ (task 18, D6): unless the lock opened just now,
    // at the start, before the profile at level 2.
    const Nexus::StartLock startLock = nexus.takeStartLock();
    if (LockSession::exists(settings.getPaths().getSettingsDirPath()) && !startLock.opened) {
        lockNow();
    }
    refreshLock();
    if (startLock.opened && startLock.withoutPin) {
        // DESIGN-spaces.md 11: opened by a recovery key or the profile's password, a new PIN is set once it shows.
        AirLockFlow::Kept kept;
        kept.slot = startLock.slot;
        kept.password = startLock.password;
        QTimer::singleShot(0, this, [this, kept] {
            AirLockFlow::setAfterForgot(this, lockPlace(), kept, [this](bool) { refreshLock(); });
        });
    }

    // Behind the start window the window waits for it to give way (showFromStart).
    if (!settings.getShowSystemTray() && !heldByStart) {
        show();
    }

    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 22): the system says when the computer woke,
    // on this thread; the node takes it on its own, the window in front or not (Core::systemWoke).
    // The watch lives as long as the window, shown, in the tray or behind the start window.
    const SleepWatch* const sleepWatch = new SleepWatch(*this);
    connect(sleepWatch, &SleepWatch::woke, core, &Core::systemWoke, Qt::QueuedConnection);
    // KHANDAQ (task 18, D3): the screen off for the person starts the interval; a wake looks whether it ran out.
    connect(sleepWatch, &SleepWatch::screenOff, autoLock, [this] { autoLock->setScreenOn(false); });
    connect(sleepWatch, &SleepWatch::screenOn, autoLock, [this] { autoLock->setScreenOn(true); });
    connect(sleepWatch, &SleepWatch::woke, autoLock, [this] { autoLock->setScreenOn(true); });
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 8): what ended while the computer slept
    // goes at once, before anything is shown.
    connect(sleepWatch, &SleepWatch::woke, this, [this] {
        if (autoDelete) {
            autoDelete->sweep();
        }
    });

    // KHANDAQ (task 18, D11): Block screenshots on every window of the app while this profile is open.
    if (Capture::canExclude()) {
        new CaptureGuard(settings, this);
    }

#ifdef Q_OS_MAC
    nexus.updateWindows();
#endif
}

bool Widget::lockNow()
{
    if (lockCover->locked()) {
        return true;
    }
    // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3): the second space does not lock over its window: it stops, and the main
    // space starts again, locked. The window goes off the screen at once.
    if (space) {
        if (!leavingSpace) {
            leavingSpace = true;
            hide();
            Nexus* const switcher = &nexus;
            QTimer::singleShot(0, switcher, [switcher] { switcher->closeSpace(); });
        }
        return true;
    }
    Paths& paths = settings.getPaths();
    std::unique_ptr<LockSession> session(new LockSession(paths.getSettingsDirPath(), settings.getLockErase()));
    AirLockScreen::PasswordCheck profilePassword;
    if (profile.isEncrypted()) {
        const QString name = profile.getName();
        // KHANDAQ (task 18, D6): the password that opened it is kept until the new PIN seals this profile's .lockkey.
        unlockPassword = std::make_shared<QString>();
        const std::shared_ptr<QString> kept = unlockPassword;
        // Asked off the GUI thread (LockSession::attemptPassword): it reads the profile's file, not the open profile.
        profilePassword = [name, &paths, kept](const QString& password) {
            const bool opens = Profile::passwordOpens(name, password, paths);
            if (opens) {
                *kept = password;
            }
            return opens;
        };
    }
    // KHANDAQ (CALL-04, 13.12.2026): the small window of a call goes before the lock covers the windows.
    callOnTop->setLocked(true);
    const bool locked = lockCover->lock(std::move(session), std::move(profilePassword));
    refreshLock();
    return locked;
}

bool Widget::isLocked() const
{
    return lockCover && lockCover->locked();
}

void Widget::refreshLock()
{
    // KHANDAQ (SET-05, task 18): while the lock is up, the app's appearance and the title bar are
    // the system's, as the lock is (design/DESIGN.md, "Before a profile is open").
    AirStyle::instance().setLocked(lockCover->locked());
    // KHANDAQ (CALL-04, 13.12.2026): while the lock is up the lock screen carries the call.
    if (callOnTop) {
        callOnTop->setLocked(lockCover->locked());
    }
    const bool lockSet = LockSession::exists(settings.getPaths().getSettingsDirPath());
    lockAction->setVisible(lockSet);
    showLockPlace();
    if (lockSet && !lockCover->locked()) {
        if (!autoLock->watching()) {
            autoLock->start();
        }
    } else {
        autoLock->stop();
    }
}

AirLockFlow::Place Widget::lockPlace()
{
    AirLockFlow::Place place;
    place.folder = settings.getPaths().getSettingsDirPath();
    place.eraseOn = settings.getLockErase();
    // KHANDAQ (task 18, D8): the slot of the space that is open.
    place.slot = space ? 1 : 0;
    // KHANDAQ (task 18, D6): this profile, for its level.
    place.profile =
        AirLockFlow::openProfile(profile.getName(), profile.isEncrypted(), settings.getPaths(), settings.getAutoLogin());
    place.eraseDue = [this] { eraseEverything(); };
    return place;
}

void Widget::eraseEverything()
{
    // DESIGN-spaces.md 11, D10: the marker and the lock now, so that nothing opens a profile from here on; the rest at
    // the next start, before anything of a profile is read, which this one is.
    if (!LockErase::begin(LockErase::foldersOf(settings.getPaths()))) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::LockEraseFailedTitle),
                          AirStrings::text(AirStrings::Text::LockEraseFailedMessage));
        return;
    }
    // Started again without a profile: the start window of a first start.
    AppRestart::request({});
}

void Widget::showLockPlace()
{
    if (autoLock) {
        autoLock->setWindowShown(isVisible() && !isMinimized());
    }
}

bool Widget::eventFilter(QObject* obj, QEvent* event)
{
    QWindowStateChangeEvent* ce = nullptr;
    Qt::WindowStates state = windowState();

    switch (event->type()) {
    case QEvent::Close:
        // It's needed if user enable `Close to tray`
        wasMaximized = state.testFlag(Qt::WindowMaximized);
        break;

    case QEvent::WindowStateChange:
        ce = static_cast<QWindowStateChangeEvent*>(event);
        if (state.testFlag(Qt::WindowMinimized) && obj) {
            wasMaximized = ce->oldState().testFlag(Qt::WindowMaximized);
        }

#ifdef Q_OS_MAC
        emit windowStateChanged(windowState());
#endif
        break;
    case QEvent::LayoutRequest:
        // A pill came or went in the Air band, or its words changed language.
        if (obj == airBand) {
            refreshLeastSize();
        }
        break;
    case QEvent::Show:
        // KHANDAQ (0.2.57): a conversation between two people came into view, in this window or
        // in another (read receipts). It counts once its window has settled.
        for (auto it = chatForms.cbegin(); it != chatForms.cend(); ++it) {
            if (it.value() == obj) {
                const ToxPk shownPk = it.key();
                QTimer::singleShot(0, this, [this, shownPk] { reportSeen(shownPk); });
                break;
            }
        }
        break;
    default:
        break;
    }

    return false;
}

void Widget::updateIcons()
{
    if (!icon) {
        return;
    }

    const QString assetSuffix = Status::getAssetSuffix(static_cast<Status::Status>(
                                    ui->statusButton->property("status").toInt()))
                                + (eventIcon ? QStringLiteral("_event") : QString());

    // Some builds of Qt appear to have a bug in icon loading:
    // QIcon::hasThemeIcon is sometimes unaware that the icon returned
    // from QIcon::fromTheme was a fallback icon, causing hasThemeIcon to
    // incorrectly return true.
    //
    // In qTox this leads to the tray and window icons using the static qTox logo
    // icon instead of an icon based on the current presence status.
    //
    // This workaround checks for an icon that definitely does not exist to
    // determine if hasThemeIcon can be trusted.
    //
    // On systems with the Qt bug, this workaround will always use our included
    // icons but user themes will be unable to override them.
    static bool checkedHasThemeIcon = false;
    static bool hasThemeIconBug = false;

    if (!checkedHasThemeIcon) {
        hasThemeIconBug = QIcon::hasThemeIcon("khandaq-asjkdfhawjkeghdfjgh");
        checkedHasThemeIcon = true;

        if (hasThemeIconBug) {
            qDebug()
                << "Detected buggy QIcon::hasThemeIcon. Icon overrides from theme will be ignored.";
        }
    }

    QIcon ico;
    if (!hasThemeIconBug && QIcon::hasThemeIcon("khandaq-" + assetSuffix)) {
        ico = QIcon::fromTheme("khandaq-" + assetSuffix);
    } else {
        ico = trayIcons.icon(assetSuffix, trayIcons.light(settings.getLightTrayIcon()));
    }

    if (icon) {
        icon->setIcon(ico);
    }
#ifndef Q_OS_MAC
    setWindowIcon(ico);
#endif
}

Widget::~Widget()
{
    // KHANDAQ (NOT-03): the wakes in flight go first, while what they read is still here.
    delete wakeService;
    wakeService = nullptr;
    // KHANDAQ (task 31): the thread of the core asks the engine no more before an offer.
    if (core && autoDelete) {
        core->getCoreFile()->setBeforeOffer(CoreFile::BeforeOffer());
        core->setGroupFileEnd(Core::GroupFileEnd());
    }
    // KHANDAQ (parity 28.11.2026): the unread counts kept for the next start are those the rows
    // show, while the conversations are all still here.
    if (airSource) {
        airSource->settleUnread();
    }
    // The output belongs to the session: a note that plays stops with it, one recorded goes.
    AirVoicePlayer::instance().setAudio(nullptr);
    AirVoiceRecorder::instance().setAudio(nullptr);
    // KHANDAQ (task 26): and a circle; its marks are of the local store, which goes with the window.
    AirCirclePlayer::instance().setAudio(nullptr);
    AirCirclePlayer::instance().stopAll();
    // KHANDAQ (MED-04): a video of the viewer stops with it.
    AirVideoPlayer::instance().close();
    AirVideoPlayer::instance().setAudio(nullptr);
    AirCircleRecorder::instance().setAudio(nullptr);
    AirCircleRecorder::instance().setCamera(AirCircleRecorder::Camera());
    // The camera of calls goes with the window.
    AirQrCamera::setCamera(AirQrCamera::Camera());
    AirCameraShot::setCamera(AirCameraCapture::Camera());
    AirCameraShot::setAudio(nullptr);
    AirCirclePlayer::instance().setPlayedMarks(AirCirclePlayer::PlayedMarks());
    AirMuteMenu::setSounds({});
    ipc.unregisterEventHandler(activateHandlerKey);

    QWidgetList windowList = QApplication::topLevelWidgets();

    for (QWidget* window : windowList) {
        if (window != this) {
            window->close();
        }
    }

    Translator::unregister(this);
    if (icon) {
        icon->hide();
    }

    for (Group* g : groupList->getAllGroups()) {
        removeGroup(g, true);
    }

    for (Friend* f : friendList->getAllFriends()) {
        removeFriend(f, true);
    }

    for (auto form : chatForms) {
        delete form;
    }
    delete notesForm;
    notesForm = nullptr;

    delete youPage;
    // The page holds profileInfo, so it goes first.
    delete settingsPage.data();
    // The band holds the update check and the installer, which go with the members; so does the
    // window of a new version.
    delete updateBand.data();
    delete updateFlow.data();
    delete profileInfo;
    delete addFriendForm;
    delete filesForm;
    awayTimer.stop();
    trayMarkTimer.stop();
    trayTimer.stop();
    delete contentLayout;
    // Out of the content column by now, like the forms above.
    delete noChatView.data();

    friendList->clear();
    groupList->clear();
    delete trayMenu;
    delete ui;
    instance = nullptr;
}

/**
 * @brief Switches to the About settings page.
 */
void Widget::showUpdateDownloadProgress()
{
    onShowSettings();
    settingsScreen().showSection(AirSettingsPage::Section::About);
}

void Widget::moveEvent(QMoveEvent* event)
{
    if (event->type() == QEvent::Move && !isFullScreen() && !isTogglingFullscreen_) {
        saveWindowGeometry();
        saveSplitterGeometry();
    }

    QWidget::moveEvent(event);
}

void Widget::closeEvent(QCloseEvent* event)
{
    if (settings.getShowSystemTray() && settings.getCloseToTray()) {
        QWidget::closeEvent(event);
    } else {
        if (autoAwayActive) {
            emit statusSet(Status::Status::Online);
            autoAwayActive = false;
        }
        saveWindowGeometry();
        saveSplitterGeometry();
        QWidget::closeEvent(event);
        qApp->quit();
    }
}

void Widget::changeEvent(QEvent* event)
{
    if (event->type() == QEvent::WindowStateChange) {
        if (isMinimized() && settings.getShowSystemTray() && settings.getMinimizeToTray()) {
            hide();
        }
        // KHANDAQ (task 18, D3): minimized, the window left the screen.
        showLockPlace();
    }
#if UPDATE_CHECK_ENABLED
    // KHANDAQ (task 15): back in front, a check that is due runs, and the window of a new version
    // may be due (docs/UPDATES.md sections 6 and 7).
    if (event->type() == QEvent::ActivationChange && isActiveWindow() && updateCheck && updateFlow) {
        updateCheck->activated();
        updateFlow->evaluate();
    }
#endif
}

void Widget::resizeEvent(QResizeEvent* event)
{
    if (!isFullScreen() && !isTogglingFullscreen_) {
        saveWindowGeometry();
    }
    QMainWindow::resizeEvent(event);
}

QString Widget::getUsername()
{
    return core->getUsername();
}

void Widget::onSelfAvatarLoaded(const QPixmap& pic)
{
    profilePicture->setPixmap(pic);
}

void Widget::onCoreChanged(Core& core_)
{
    core = &core_;
    connect(core, &Core::connected, this, &Widget::onConnected);
    connect(core, &Core::disconnected, this, &Widget::onDisconnected);
    connect(core, &Core::statusSet, this, &Widget::onStatusSet);
    connect(core, &Core::usernameSet, this, &Widget::setUsername);
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.5): the name band follows our names.
    connect(core, &Core::usernameSet, this, &Widget::checkOwnNames);
    connect(core, &Core::groupSelfNamesChanged, this, &Widget::checkOwnNames);
    connect(core, &Core::statusMessageSet, this, &Widget::setStatusMessage);
    connect(core, &Core::friendAdded, this, &Widget::addFriend);
    connect(core, &Core::failedToAddFriend, this, &Widget::addFriendFailed);
    connect(core, &Core::friendUsernameChanged, this, &Widget::onFriendUsernameChanged);
    connect(core, &Core::friendStatusChanged, this, &Widget::onCoreFriendStatusChanged);
    connect(core, &Core::friendStatusMessageChanged, this, &Widget::onFriendStatusMessageChanged);
    connect(core, &Core::friendRequestReceived, this, &Widget::onFriendRequestReceived);
    connect(core, &Core::friendMessageReceived, this, &Widget::onFriendMessageReceived);
    connect(core, &Core::receiptRecieved, this, &Widget::onReceiptReceived);
    connect(core, &Core::groupInviteReceived, this, &Widget::onGroupInviteReceived);
    connect(core, &Core::groupMessageReceived, this, &Widget::onGroupMessageReceived);
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the notices that v2 BEGINs
    // named, kept with the profile for what history sync brings later.
    noticeBook.storedHas = [this](const QString& key) {
        return airLocal && airLocal->hasNoticeBegin(key);
    };
    noticeBook.store = [this](const QString& key) {
        if (airLocal) {
            airLocal->markNoticeBegin(key);
        }
    };
    connect(core, &Core::groupFileNoticeNamed, this,
            [this](int groupnumber, const ToxPk& sender, const QByteArray& hash) {
                const GroupId groupId = groupList->id2Key(groupnumber);
                noticeBook.beginCame(Air::LargeFiles::noticeKey(groupId.toString(),
                                                                sender.toString(), hash),
                                     noticeClockMs());
            });
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the notice of a file of
    // ours over 200 MiB, in the language of the app, as Android words it; once for a file, after
    // a restart too; and ours hidden when history brings it back.
    core->setGroupFileNotices(
        [](const QString& fileName, qint64 size) {
            return AirStrings::largeFileNoticeText(fileName, size, Translator::locale());
        },
        [this](const QByteArray& fileId) {
            return airLocal != nullptr
                   && airLocal->hasNoticeSent(QString::fromLatin1(fileId.toHex()));
        });
    connect(core, &Core::groupFileNoticeSent, this,
            [this](int groupnumber, const ToxPk& self, const QByteArray& fileId,
                   const QByteArray& hash, const QString& noticeText) {
                std::ignore = noticeText;
                if (airLocal != nullptr) {
                    airLocal->markNoticeSent(QString::fromLatin1(fileId.toHex()));
                }
                const GroupId groupId = groupList->id2Key(groupnumber);
                noticeBook.beginCame(Air::LargeFiles::noticeKey(groupId.toString(),
                                                                self.toString(), hash),
                                     noticeClockMs());
            });
    connect(core, &Core::groupSyncedMessageReceived, this, &Widget::onGroupSyncedMessageReceived);
    connect(core, &Core::groupSyncedTextProved, this, &Widget::onGroupSyncedTextProved);
    connect(core, &Core::groupSyncedOwnTextReceived, this, &Widget::onGroupSyncedOwnTextReceived);
    // KHANDAQ (inbox #74): before Core starts, so that it knows the keys we had in each group
    // from the first text relayed under one of them.
    if (!ownGroupLedger) {
        ownGroupLedger = new OwnGroupLedger(*core, profile.getHistory(), settings, airLocal, this);
    }
    // KHANDAQ (inbox #137, 04.12.2026): the history for new members: this device serves the rows
    // of its groups it got first-hand, and asks for them as a new member
    // (docs/DESIGN-history-new-members.md).
    if (!newMemberHistory && airLocal) {
        History* const history = profile.getHistory();
        const auto firstHandRows = [this, history](const QByteArray& chatId, qint64 fromMs,
                                                   qint64 untilMs, int newest) {
            QVector<NewMemberHistoryService::ServedRow> out;
            if (!history) {
                return out;
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 1): no row with 60 s or less
            // left, and the end of each other one right before it.
            const QString groupKey = GroupId(chatId).toString();
            const int groupNumber = core->historyGroupNumber(chatId);
            const QString ourGroupKey =
                groupNumber >= 0 ? core->getGroupSelfPublicKey(groupNumber).toString() : QString();
            for (const History::FirstHandRow& row :
                 history->firstHandRows(GroupId(chatId), fromMs, untilMs, newest)) {
                NewMemberHistoryService::ServedRow served;
                // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5, rule 6): with the
                // moment it is dated by here; the entry keeps the time on its row (below).
                served.timeMs = row.shownMs;
                served.author = row.author.getByteArray();
                served.authorName = row.authorName;
                served.isFile = row.file;
                if (row.file) {
                    served.fileId = row.messageId;
                    served.fileName = row.fileName;
                    served.filePath = row.filePath;
                    served.fileSize = row.fileSize;
                    served.fileStamp = row.fileStamp;
                } else if (row.messageId.size() == 4) {
                    const uchar* const id = reinterpret_cast<const uchar*>(row.messageId.constData());
                    served.messageId = (static_cast<quint32>(id[0]) << 24)
                                       | (static_cast<quint32>(id[1]) << 16)
                                       | (static_cast<quint32>(id[2]) << 8)
                                       | static_cast<quint32>(id[3]);
                    served.text = row.text;
                } else {
                    continue;
                }
                if (autoDelete) {
                    // Ours are kept under the key of the profile, as the log of the group keeps them.
                    const QString author = row.own ? core->getSelfPublicKey().toString() : row.author.toString();
                    const QString entry = row.file ? Air::fileEntryKey(groupKey, row.messageId)
                                                   : Air::textEntryKey(groupKey, author, row.timeMs);
                    if (!autoDelete->serves(entry, ourGroupKey, &served.endBefore)) {
                        continue;
                    }
                }
                out.append(served);
            }
            return out;
        };
        newMemberHistory = new NewMemberHistoryService(
            *core, airLocal->newMemberHistoryStore(), [this] { airLocal->newMemberHistoryChanged(); },
            firstHandRows, [history] { return history ? history->firstHandSince() : 0; }, this);
    }
    if (newMemberHistory) {
        connect(core, &Core::groupJoinedAsNewMember, newMemberHistory,
                &NewMemberHistoryService::onJoinedAsNewMember);
        connect(core, &Core::groupPeerCameOnline, newMemberHistory,
                &NewMemberHistoryService::onPeerCameOnline);
        connect(core, &Core::groupPeerlistChanged, newMemberHistory,
                &NewMemberHistoryService::onPeersChanged);
        // KHANDAQ (task 19A, PWR-02): a join or an exit comes alone now, not as a change of the list.
        NewMemberHistoryService* const service = newMemberHistory;
        connect(core, &Core::groupPeerJoined, service,
                [service](int group, uint32_t, const ToxPk&) { service->onPeersChanged(group); });
        connect(core, &Core::groupPeerExited, service,
                [service](int group, uint32_t) { service->onPeersChanged(group); });
        connect(core, &Core::newMemberHistoryPacket, newMemberHistory,
                &NewMemberHistoryService::onPacket);
        connect(core, &Core::groupHistoryAsked, newMemberHistory,
                &NewMemberHistoryService::onHistoryAsked);
        // KHANDAQ (task 31, version 2.1): a file of a new member's serve, before it is stored.
        connect(newMemberHistory, &NewMemberHistoryService::servedRow, this,
                [this](int group, const QByteArray& author, const QByteArray& fileId,
                       const QString& serverHex) {
                    noteServedRow(group, author, 0, fileId, serverHex);
                });
        connect(core, &Core::historySessionRowTaken, newMemberHistory,
                &NewMemberHistoryService::onSessionRowTaken);
    }
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): the member list a founder or a
    // moderator hides from the ordinary members: the state of each group, taken from its founder
    // and moderators and sent to whoever joins; its conversation shows what it says.
    if (!groupHiddenList && airLocal) {
        groupHiddenList = new GroupHiddenListService(
            *core, airLocal->groupHiddenListStore(), [this] { airLocal->groupHiddenListChanged(); },
            this);
        connect(groupHiddenList, &GroupHiddenListService::changed, this,
                [this](const QByteArray& chatId) {
                    const QSharedPointer<GroupChatForm> form = groupChatForms.value(GroupId(chatId));
                    if (form) {
                        form->hiddenListChanged();
                    }
                });
        // Rule 26: the line of a change, in the log of the group it changed.
        connect(groupHiddenList, &GroupHiddenListService::lineTaken, this,
                [this](const QByteArray& chatId, const ToxPk& member, bool hidden) {
                    const QSharedPointer<GroupChatForm> form = groupChatForms.value(GroupId(chatId));
                    if (form) {
                        form->addMemberListLine(member, hidden);
                    }
                });
    }
    if (groupHiddenList) {
        connect(core, &Core::groupHiddenListPacket, groupHiddenList,
                &GroupHiddenListService::onPacket);
        // Rule 14: the founder and the moderators tell a member who joins.
        connect(core, &Core::groupPeerCameOnline, groupHiddenList,
                &GroupHiddenListService::onPeerCameOnline);
    }
    connect(core, &Core::groupDeliveryReceiptReceived, this,
            &Widget::onGroupDeliveryReceiptReceived);
    // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): when a member's text that
    // waited on their device was written (02 69): their text in that group takes it.
    connect(core, &Core::groupWrittenTimeReceived, this,
            [this](int groupnumber, const ToxPk& sender, const QByteArray& packet) {
                Air::WrittenTime::Written written;
                if (!Air::WrittenTime::read(packet, &written)) {
                    return;
                }
                const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
                const auto chatLog =
                    std::static_pointer_cast<ChatHistory>(groupChatLogs.value(groupId));
                if (groupId.isEmpty() || !chatLog) {
                    return;
                }
                chatLog->takeWrittenTime(sender, written, QDateTime::currentMSecsSinceEpoch());
            });
    connect(core, &Core::friendMessageEffect, this, &Widget::onFriendMessageEffect);
    connect(core, &Core::friendSeenReceived, this, &Widget::onFriendSeenReceived);
    connect(core, &Core::groupMessageEffect, this, &Widget::onGroupMessageEffect);
    connect(core, &Core::friendFileReplyReceived, this, &Widget::onFriendFileReplyReceived);
    // KHANDAQ (NOT-03, docs/WAKE.md): the phones of contacts who are offline are woken while
    // something of ours waits for them; never from the second space (section 5.7), which keeps no
    // address either.
    if (!wakeService && !Spaces::isSpaceName(profile.getName())) {
        WakeService::Source source;
        source.facts = [this](qint64 nowMs) { return wakeFacts(nowMs); };
        source.address = [this](const QString& key, Air::Wake::Address* out) {
            return Air::Wake::read(settings.getFriendWakeAddress(ToxPk(key)).url.toUtf8(), out);
        };
        source.sender = [this] { return core ? core->getSelfPublicKey().toString() : QString(); };
        source.nowMs = [] { return QDateTime::currentMSecsSinceEpoch(); };
        source.preview = [this](const QString& key) { return wakePreviewOfNewest(ToxPk(key)); };
        std::unique_ptr<WakeRelay> relay(
            new WakeRelay(WakeRelay::Setup::forThisCopy([this] { return settings.getProxy(); })));
        wakeService = new WakeService(std::move(source), std::move(relay), this);
        wakeService->setNodeOnline(ownNodeOnline);
        connect(wakeService, &WakeService::addressDead, this, &Widget::onWakeAddressDead);
    }
    connect(core, &Core::friendWakeAddressReceived, this, &Widget::onFriendWakeAddress);
    connect(core, &Core::friendPushPreviewPacketReceived, this, &Widget::onFriendPushPreviewPacket);
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): a file of ours to a group wakes its members away at its first offer, or
    // (a file of one packet) as it goes, unless it woke them already as it began to wait.
    connect(core, &Core::groupFileOffered, this, [this](int groupnumber, const QByteArray& fileId) {
        const auto sending = groupFileSends.constFind(fileId);
        if (sending != groupFileSends.constEnd()) {
            wakeForGroupFile(sending->groupId, sending->file.fileName, fileId);
        }
        std::ignore = groupnumber;
    });
    connect(core, &Core::groupFileSent, this,
            [this](int groupnumber, const QString& fileName, const QString&, qint64, const QByteArray& fileId,
                   const QString&, qint64) {
                wakeForGroupFile(core->getGroupPersistentId(static_cast<uint32_t>(groupnumber)), fileName, fileId);
            });
    connect(core, &Core::friendLinkChanged, this, [this](uint32_t friendId, int toxConnection) {
        wakeLinks.insert(friendId, toxConnection);
        if (wakeService) {
            wakeService->poke();
        }
    });
    // KHANDAQ (29.11.2026): what Copy on a contact puts from now on (DESIGN-contact-ids.md §2).
    connect(core, &Core::friendAddressKnown, this, [this](uint32_t, const QString& address) {
        if (airLocal) {
            airLocal->keepContactAddress(address);
        }
    });
    // KHANDAQ (29.11.2026, inbox #70): which contacts are in our groups already (packet 162).
    connect(core, &Core::contactGroupKeyKnown, this, &Widget::onContactGroupKeyKnown);
    // KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): the answers about members, and
    // a new key of ours in a group.
    connect(core, &Core::memberKeyAnswered, this, &Widget::onMemberKeyAnswered);
    connect(core, &Core::ownGroupKeyNoted, this, &Widget::onOwnGroupKeyNoted);
    connect(core, &Core::groupFileReplyReceived, this, &Widget::onGroupFileReplyReceived);
    // KHANDAQ (0.2.91): what comes of the files of groups, each in its turn (groupFiles): a file
    // is written off this thread, and what comes after it waits for it. What came under a number
    // another group has taken by its turn is no more of a group here.
    // KHANDAQ (30.11.2026, DESIGN-media-albums.md §0.3.1): but the entry of a member's file is made
    // at once, as its offer comes (startGroupFileEntry): a text does not wait in groupFiles, and
    // the caption the apps send right after a photo's offer stood above the photo, on its own,
    // whenever the photo waited for its write or for the write of an earlier file of a group.
    connect(core, &Core::groupFileReceived, this,
            [this](int groupnumber, const ToxPk& sender, const QString& fileName,
                   const QByteArray& fileData, const QDateTime& timestamp, bool wasSynced,
                   const QByteArray& fileId, bool authorProved, qint64 sentMs) {
                Air::GroupFileBytes bytes;
                bytes.data = fileData;
                bytes.size = fileData.size();
                // KHANDAQ (05.12.2026, K-01): one relayed by another member than its author names
                // nobody (ToxFile::authorUnconfirmed).
                takeGroupFile(groupnumber, sender, fileName, bytes, timestamp, wasSynced, fileId,
                              wasSynced && !authorProved, sentMs);
            });
    // KHANDAQ (task 14, desktop part 2): one of more than one packet comes by the file the core
    // put it together in, never read into memory.
    connect(core, &Core::groupFileArrived, this,
            [this](int groupnumber, const ToxPk& sender, const QString& fileName,
                   const QString& path, qint64 fileSize, const QDateTime& timestamp,
                   const QByteArray& fileId, qint64 sentMs) {
                Air::GroupFileBytes bytes;
                bytes.path = path;
                bytes.size = fileSize;
                takeGroupFile(groupnumber, sender, fileName, bytes, timestamp, false, fileId,
                              false, sentMs);
            });
    connect(core, &Core::groupFileSent, this, &Widget::onGroupFileSent);
    connect(core, &Core::groupFileSendStarted, this, &Widget::onGroupFileSendStarted);
    connect(core, &Core::sentGroupFileWanted, this, &Widget::onSentGroupFileWanted);
    connect(core, &Core::groupFileSendProgress, this, &Widget::onGroupFileSendProgress);
    connect(core, &Core::groupFileOffered, this, &Widget::onGroupFileOffered);
    connect(core, &Core::groupFileSendWaiting, this, &Widget::onGroupFileSendWaiting);
    connect(core, &Core::groupFileSendFailed, this, &Widget::onGroupFileSendFailed);
    connect(core, &Core::groupFileArrivalStarted, this,
            [this](int groupnumber, const ToxPk& sender, const QString& fileName, qint64 fileSize,
                   const QByteArray& fileId, qint64 sentMs) {
                // KHANDAQ (30.11.2026, DESIGN-media-albums.md §0.3.1): a file not coming yet shows
                // at once, at the place and the time of its BEGIN. One coming already, by its
                // BEGIN again or by another member's under its id, goes in its turn, after what
                // came of it before (onGroupFileArrivalStarted). KHANDAQ (GRP-24): dated by when
                // its BEGIN says it was sent (sentMs).
                if (!groupFileArrivals.contains(fileId)) {
                    // KHANDAQ (MED-18): one the person stopped here makes no entry, whether the
                    // history shows it or not: the core handed its BEGIN on before the stop.
                    if (groupFileReached(Air::GroupFileStop::Reached::Offer, groupnumber, fileId)
                        == Air::GroupFileStop::Step::Dropped) {
                        return;
                    }
                    if (groupFileShownBefore(groupnumber, sender, fileId)) {
                        core->dropGroupFileArrival(groupnumber, fileId);
                    } else {
                        startGroupFileEntry(groupnumber, sender, fileName, fileSize, fileId, false,
                                            false, false, QDateTime(), false, sentMs);
                    }
                    return;
                }
                const GroupId cameIn = groupList->id2Key(groupnumber);
                groupFiles->then([=]() {
                    if (groupList->id2Key(groupnumber) == cameIn) {
                        onGroupFileArrivalStarted(groupnumber, sender, fileName, fileSize, fileId,
                                                  sentMs);
                    }
                });
            });
    // KHANDAQ (inbox #106, task 14, MED-17): a file of a member follows the choice of Download
    // attachments, as a person's does: one it does not take by itself waits for a tap, its size on
    // its entry, and nothing of it is kept until then.
    pushGroupFileRule();
    // KHANDAQ (task 14, X-5): what an earlier version held of Khandaq Community goes.
    const QString heldFolder = heldFilesFolder();
    groupFiles->read([heldFolder]() -> Air::FileSteps::Finish {
        QDir(heldFolder).removeRecursively();
        return [] {};
    });
    connect(&settings, &Settings::autoSaveEnabledChanged, this, [this] { pushGroupFileRule(); });
    connect(&settings, &Settings::autoAcceptMaxSizeChanged, this, [this] { pushGroupFileRule(); });
    // KHANDAQ (GRP-09, 10.12.2026): and a file of a member hidden here waits for a tap.
    core->setHiddenGroupMembers(settings.getHiddenMembers());
    connect(core, &Core::groupFileWaitsTap, this,
            [this](int groupnumber, const ToxPk& sender, const QString& fileName, qint64 fileSize,
                   const QByteArray& fileId, qint64 sentMs) {
                // KHANDAQ (MED-18): one the person stopped here waits for no tap: the core handed
                // its BEGIN on before the stop.
                if (groupFileReached(Air::GroupFileStop::Reached::Offer, groupnumber, fileId)
                    == Air::GroupFileStop::Step::Dropped) {
                    return;
                }
                // Its entry made already waits, or moves; one the history keeps is shown already,
                // and a tap fetches it there.
                if (waitingGroupFiles.contains(fileId) || groupFileArrivals.contains(fileId)
                    || groupFileShownBefore(groupnumber, sender, fileId)) {
                    return;
                }
                startGroupFileEntry(groupnumber, sender, fileName, fileSize, fileId, false, false,
                                    true, QDateTime(), false, sentMs);
            });
    // KHANDAQ (MED-17, X-5): a file relayed from the history that the rule leaves to a tap waits
    // in an entry at the time on its row, as one taken would stand.
    connect(core, &Core::groupFileWaitsTapRelayed, this,
            [this](int groupnumber, const ToxPk& author, const QString& fileName, qint64 fileSize,
                   const QByteArray& fileId, const QDateTime& time, bool authorProved) {
                // KHANDAQ (MED-18): one the person stopped here waits for no tap, wherever it
                // came from, until they ask for it again.
                if (groupFileReached(Air::GroupFileStop::Reached::Offer, groupnumber, fileId)
                    == Air::GroupFileStop::Step::Dropped) {
                    return;
                }
                if (waitingGroupFiles.contains(fileId) || groupFileArrivals.contains(fileId)
                    || groupFileShownBefore(groupnumber, author, fileId)) {
                    return;
                }
                startGroupFileEntry(groupnumber, author, fileName, fileSize, fileId, true, true,
                                    true, time, !authorProved);
            });
    connect(core, &Core::groupFileArrivalProgress, this,
            [this](const QByteArray& fileId, qint64 bytesReceived) {
                groupFiles->then([=]() { onGroupFileArrivalProgress(fileId, bytesReceived); });
            });
    connect(core, &Core::groupFileArrivalFailed, this, [this](const QByteArray& fileId) {
        groupFiles->then([=]() { onGroupFileArrivalFailed(fileId); });
    });
    connect(core, &Core::groupPeerlistChanged, this, &Widget::onGroupPeerlistChanged);
    connect(core, &Core::groupPeerJoined, this, &Widget::onGroupPeerJoined);
    connect(core, &Core::groupPeerExited, this, &Widget::onGroupPeerExited);
    connect(core, &Core::groupPeerNameChanged, this, &Widget::onGroupPeerNameChanged);
    connect(core, &Core::groupTitleChanged, this, &Widget::onGroupTitleChanged);
    connect(core, &Core::groupTitleChangeFailed, this, &Widget::onGroupTitleChangeFailed);
    connect(core, &Core::emptyGroupCreated, this, &Widget::onEmptyGroupCreated);
    connect(core, &Core::groupJoined, this, &Widget::onGroupJoined);
    connect(core, &Core::groupInviteAcceptFailed, this, &Widget::onGroupInviteAcceptFailed);
    connect(core, &Core::groupRejoinFailed, this, &Widget::onGroupRejoinFailed);
    connect(core, &Core::groupJoinRefused, this, &Widget::onGroupJoinRefused);
    connect(core, &Core::groupPrivateMessageReceived, this, &Widget::onGroupPrivateMessageReceived);
    connect(core, &Core::groupContactPacketReceived, this, &Widget::onGroupContactPacket);
    connect(core, &Core::friendTypingChanged, this, &Widget::onFriendTypingChanged);
    connect(core, &Core::groupSentFailed, this, &Widget::onGroupSendFailed);
    connect(core, &Core::usernameSet, this, &Widget::refreshPeerListsLocal);

    auto coreExt = core->getExt();

    connect(coreExt, &CoreExt::extendedMessageReceived, this, &Widget::onFriendExtMessageReceived);
    connect(coreExt, &CoreExt::extendedReceiptReceived, this, &Widget::onExtReceiptReceived);
    connect(coreExt, &CoreExt::extendedMessageSupport, this, &Widget::onExtendedMessageSupport);

    connect(this, &Widget::statusSet, core, &Core::setStatus);
    connect(this, &Widget::friendRequested, core, &Core::requestFriendship);
    connect(this, &Widget::friendRequestAccepted, core, &Core::acceptFriendRequest);
    connect(this, &Widget::changeGroupTitle, core, &Core::changeGroupTitle);

    sharedMessageProcessorParams->setPublicKey(core->getSelfPublicKey().toString());
    groupMessageProcessorParams->setPublicKey(core->getSelfPublicKey().toString());
    // KHANDAQ (GRP-19): once the core has started and put its groups in the list.
    QTimer::singleShot(0, this, &Widget::restoreLeftGroups);
}

void Widget::restoreLeftGroups()
{
    if (!airLocal || !core) {
        return;
    }
    for (const Air::LocalStore::LeftGroup& left : airLocal->leftGroups()) {
        const GroupId groupId(QByteArray::fromHex(left.groupKey.toLatin1()));
        const Group* const here = groupList->findGroup(groupId);
        if (here) {
            // toxcore holds it: joined again before this start (section 8, rule 4).
            if (!here->isLeft()) {
                airLocal->forgetLeftGroup(left.groupKey);
            }
            continue;
        }
        createGroup(static_cast<uint32_t>(Group::leftNumber), groupId, &left.name);
    }
}

void Widget::onConnected()
{
    setOwnNodeOnline(true);
    ui->statusButton->setEnabled(true);
    emit core->statusSet(core->getStatus());
    joinCommunity();
}

void Widget::joinCommunity()
{
    // KHANDAQ (0.2.57): Khandaq Community, once per profile (Air::Community). Asked at every
    // connection, the first after a start too, until toxcore takes the join. The groups of the save
    // are in the list by now: Core::loadGroups gave them before the node could connect.
    if (!airLocal) {
        return;
    }
    const QByteArray chatId = Air::Community::chatId();
    const bool alreadyInGroup = groupList->findGroup(GroupId(chatId)) != nullptr;
    const bool joined = airLocal->autoJoinCommunity(true, alreadyInGroup, [this, &chatId] {
        // The group comes into the list during the join (Core::groupJoined, createGroup), unasked
        // for: it does not bring the window forward, which on Windows flashes the button of an app
        // in the background.
        const QScopedValueRollback<bool> unasked(groupComesByItself, true);
        return core->joinGroupByChatId(chatId) != std::numeric_limits<uint32_t>::max();
    });
    if (joined) {
        qDebug() << "Khandaq Community joined by itself";
    }
}

void Widget::onDisconnected()
{
    setOwnNodeOnline(false);
    ui->statusButton->setEnabled(false);
    emit core->statusSet(Status::Status::Offline);
}

void Widget::setOwnNodeOnline(bool online)
{
    ownNodeOnline = online;
    // KHANDAQ (NOT-03, W2): a wake waits for our own node.
    if (wakeService) {
        wakeService->setNodeOnline(online);
    }
    for (const auto& dispatcher : friendMessageDispatchers) {
        dispatcher->setSelfOnline(online);
    }
    for (const auto& dispatcher : groupMessageDispatchers) {
        dispatcher->setSelfOnline(online);
    }
}

QVector<Air::Wake::Plan::Facts> Widget::wakeFacts(qint64 nowMs)
{
    QVector<Air::Wake::Plan::Facts> facts;
    if (!friendList) {
        return facts;
    }
    for (Friend* const f : friendList->getAllFriends()) {
        const ToxPk friendPk = f->getPublicKey();
        const Settings::WakeAddress held = settings.getFriendWakeAddress(friendPk);
        if (held.url.isEmpty()) {
            continue;
        }
        if (!Air::Wake::usable(true, held.receivedMs, false, nowMs)) {
            // Not sent again for addressDays: the relay has dropped what it names.
            if (settings.dropFriendWakeAddress(friendPk)) {
                settings.saveFriendSettings(friendPk);
            }
            continue;
        }
        Air::Wake::Plan::Facts fact;
        fact.key = friendPk.toString();
        fact.online = Status::isOnline(f->getStatus()) || wakeLinks.value(f->getId(), 0) != 0;
        const auto dispatcher = friendMessageDispatchers.value(friendPk);
        fact.waitingMs = dispatcher ? dispatcher->newestWaitingMs() : 0;
        const ChatForm* const form = chatForms.value(friendPk);
        fact.callMs = form ? form->callWaitSinceMs() : 0;
        fact.usable = !held.dead && Air::Wake::read(held.url.toUtf8());
        facts.append(fact);
    }
    return facts;
}

void Widget::onFriendWakeAddress(const ToxPk& friendPk, const QByteArray& bytes)
{
    if (!wakeService || !friendList->findFriend(friendPk)) {
        return;
    }
    Air::Wake::Refusal why = Air::Wake::Refusal::None;
    if (!Air::Wake::read(bytes, nullptr, &why)) {
        // The kept address stays (docs/WAKE.md A8); the log says why, never what.
        qDebug() << "Wake: an address refused," << Air::Wake::refusalCode(why);
        return;
    }
    const QString url = QString::fromLatin1(bytes);
    const Settings::WakeAddress before = settings.getFriendWakeAddress(friendPk);
    const bool could = canWakePhone(friendPk);
    if (settings.setFriendWakeAddress(friendPk, url, QDateTime::currentMSecsSinceEpoch())) {
        settings.saveFriendSettings(friendPk);
    }
    if (before.url != url || before.dead) {
        wakeService->addressChanged(friendPk.toString());
    }
    ChatForm* const form = chatForms.value(friendPk);
    if (form && canWakePhone(friendPk) != could) {
        form->wakePhoneChanged();
    }
}

void Widget::onFriendPushPreviewPacket(const ToxPk& friendPk, const QByteArray& packet)
{
    // Only where wakes run (never in the second space, which keeps nothing of a phone); the friend list writes it for
    // a friend only, never for anyone else.
    if (wakeService) {
        friendList->takePushPreviewPacket(friendPk, packet, settings);
    }
}

Air::Wake::Preview Widget::wakePreviewOfNewest(const ToxPk& friendPk)
{
    const auto chatLog = friendChatLogs.value(friendPk);
    ChatHistory::QueuedMessage newest;
    bool found = false;
    if (chatLog) {
        for (const ChatHistory::QueuedMessage& queued : chatLog->queuedMessages()) {
            if (!queued.failed && (!found || queued.timestamp >= newest.timestamp)) {
                newest = queued;
                found = true;
            }
        }
    }
    const ChatForm* const form = chatForms.value(friendPk);
    const qint64 callMs = form ? form->callWaitSinceMs() : 0;
    // The newest thing that waits shows, as on the phones: a text, or Wait and call's call (WAKE.md W10), one event
    // id for all the wakes of that wait.
    switch (Air::PushPreview::newestShows(found ? newest.timestamp.toMSecsSinceEpoch() : 0, callMs)) {
    case Air::PushPreview::Shows::Nothing:
        return Air::Wake::Preview();
    case Air::PushPreview::Shows::Call: {
        Air::Wake::Preview call =
            sealWakePreview(friendPk,
                            Air::PushPreview::Payload::call(Names::sanitizeIncomingName(core->getUsername()),
                                                            QDateTime::currentSecsSinceEpoch()),
                            QStringLiteral("call ") + QString::number(callMs));
        // An hour for the push services, with a preview or without one (WAKE.md section 4).
        call.ttl = Air::Wake::callTtlSeconds;
        return call;
    }
    case Air::PushPreview::Shows::Text:
        break;
    }
    const QString hash = newest.msgV3Id.size() == 32 ? QString::fromLatin1(newest.msgV3Id.toHex()) : QString();
    return sealWakePreview(friendPk,
                           Air::PushPreview::Payload::text(Air::plainMessageBody(newest.text).trimmed(), hash,
                                                           Names::sanitizeIncomingName(core->getUsername()),
                                                           newest.timestamp.toSecsSinceEpoch()),
                           QStringLiteral("text ") + QString::number(newest.timestamp.toMSecsSinceEpoch()));
}

void Widget::wakeForCall(const ToxPk& friendPk)
{
    if (!wakeService) {
        return;
    }
    // A call of its own: its own event id, which no wait shares.
    const QString call = QUuid::createUuid().toString();
    const QString name = Names::sanitizeIncomingName(core->getUsername());
    wakeService->wakeForCall(friendPk.toString(), [this, friendPk, call, name] {
        Air::Wake::Preview made = sealWakePreview(
            friendPk, Air::PushPreview::Payload::call(name, QDateTime::currentSecsSinceEpoch()),
            QStringLiteral("ring ") + call);
        // An hour for the push services, with a preview or without one (WAKE.md section 4).
        made.ttl = Air::Wake::callTtlSeconds;
        return made;
    });
}

bool Widget::wakeContactAway(const ToxPk& friendPk) const
{
    const Friend* const f = friendList ? friendList->findFriend(friendPk) : nullptr;
    return f && !Status::isOnline(f->getStatus()) && wakeLinks.value(f->getId(), 0) == 0;
}

QVector<Air::PushPreview::Claims> Widget::groupClaims(bool presence) const
{
    QVector<Air::PushPreview::Claims> claims;
    if (!friendList) {
        return claims;
    }
    for (const Friend* const f : friendList->getAllFriends()) {
        const ToxPk pk = f->getPublicKey();
        Air::PushPreview::Claims claim;
        claim.contact = pk.toString();
        claim.hashes = presence ? settings.getFriendGroupPresence(pk) : settings.getFriendGroupWake(pk);
        if (!claim.hashes.isEmpty()) {
            claims.append(claim);
        }
    }
    return claims;
}

void Widget::wakeForReaction(const ToxPk& friendPk, const QByteArray& anchor, const QString& emoji,
                             const QString& reactedKind, const QString& reactedText)
{
    // A reaction wakes only a friend whose key is known: one without previews would read "New message" for it.
    if (!wakeService || settings.getFriendPushPreviewKey(friendPk).size() != Air::PushPreview::keyBytes
        || !wakeContactAway(friendPk)) {
        return;
    }
    const QString anchorHex = QString::fromLatin1(anchor.toHex());
    const QString name = Names::sanitizeIncomingName(core->getUsername());
    const qint64 ts = QDateTime::currentSecsSinceEpoch();
    wakeService->wakeOnce(friendPk.toString(), [this, friendPk, anchorHex, emoji, reactedKind, reactedText, name, ts] {
        return sealWakePreview(friendPk,
                               Air::PushPreview::Payload::reaction(emoji, reactedKind, reactedText, anchorHex, name, ts),
                               QString());
    });
}

void Widget::wakeForGroupReaction(const GroupId& groupId, const QByteArray& author, const QByteArray& anchor,
                                  const QString& emoji, const QString& reactedKind, const QString& reactedText)
{
    const Group* const group = groupList->findGroup(groupId);
    if (!wakeService || !group
        || author == core->getGroupSelfPublicKey(static_cast<int>(group->getId())).getByteArray()) {
        return;
    }
    const ToxPk contact(Air::PushPreview::onlyClaimant(groupClaims(true),
                                                       Air::PushPreview::presenceHash(groupId.getByteArray(), author)));
    if (contact.isEmpty() || settings.getFriendPushPreviewKey(contact).size() != Air::PushPreview::keyBytes
        || !wakeContactAway(contact)) {
        return;
    }
    const QString anchorHex = QString::fromLatin1(anchor.toHex());
    const QString groupName = group->getDisplayedName();
    const QString chat = groupId.toString();
    const QString name = Names::sanitizeIncomingName(core->getUsername());
    const qint64 ts = QDateTime::currentSecsSinceEpoch();
    wakeService->wakeOnce(contact.toString(), [this, contact, emoji, reactedKind, reactedText, anchorHex, groupName,
                                                 chat, name, ts] {
        return sealWakePreview(contact,
                               Air::PushPreview::Payload::groupReaction(emoji, reactedKind, reactedText, anchorHex,
                                                                        groupName, chat, name, ts),
                               QString());
    });
}

void Widget::wakeForGroupText(const GroupId& groupId, const Message& message, bool waits)
{
    const Group* const group = groupList->findGroup(groupId);
    if (!wakeService || !group) {
        return;
    }
    const int number = static_cast<int>(group->getId());
    const QString own = core->getGroupSelfPublicKey(number).toString();
    const QString raw = message.content;
    const QString words = Air::plainMessageBody(raw).trimmed();
    const QString groupName = group->getDisplayedName();
    const QString chat = groupId.toString();
    const QString name = Names::sanitizeIncomingName(core->getUsername());
    const qint64 ts = QDateTime::currentSecsSinceEpoch();
    if (waits) {
        // A text that waits has no id yet: no h, and gp, our key in the group, in its place.
        wakeGroupMembers(groupId, [=](const QString& member) {
            Air::PushPreview::Payload payload =
                Air::PushPreview::Payload::waitingGroupText(words, own, groupName, chat, name, ts);
            payload.mention = Air::mentionsKey(raw, member) ? 1 : -1;
            return payload;
        });
        return;
    }
    if (message.wireId.size() < 4) {
        return;
    }
    const quint32 id = (static_cast<quint32>(static_cast<unsigned char>(message.wireId.at(0))) << 24)
                       | (static_cast<quint32>(static_cast<unsigned char>(message.wireId.at(1))) << 16)
                       | (static_cast<quint32>(static_cast<unsigned char>(message.wireId.at(2))) << 8)
                       | static_cast<quint32>(static_cast<unsigned char>(message.wireId.at(3)));
    wakeGroupMembers(groupId, [=](const QString& member) {
        Air::PushPreview::Payload payload =
            Air::PushPreview::Payload::groupText(words, id, own, groupName, chat, name, ts);
        payload.mention = Air::mentionsKey(raw, member) ? 1 : -1;
        return payload;
    });
}

void Widget::wakeForGroupFile(const GroupId& groupId, const QString& fileName, const QByteArray& fileId)
{
    const Group* const group = groupList->findGroup(groupId);
    if (!wakeService || !group || fileId.size() != 32 || groupFilesWoken.contains(fileId)) {
        return;
    }
    // Once a run: its first offer, or its going as one packet, wakes nobody again when it woke as it began to wait.
    groupFilesWoken.insert(fileId);
    const QString hash = QString::fromLatin1(fileId.toHex());
    const QString groupName = group->getDisplayedName();
    const QString chat = groupId.toString();
    const QString name = Names::sanitizeIncomingName(core->getUsername());
    const qint64 ts = QDateTime::currentSecsSinceEpoch();
    wakeGroupMembers(groupId, [=](const QString&) {
        return Air::PushPreview::Payload::groupFile(fileName, hash, groupName, chat, name, ts);
    });
}

void Widget::wakeGroupMembers(const GroupId& groupId,
                              std::function<Air::PushPreview::Payload(const QString& member)> payloadFor)
{
    const Group* const group = groupList->findGroup(groupId);
    if (!wakeService || !friendList || !group) {
        return;
    }
    const int number = static_cast<int>(group->getId());
    const QByteArray chatId = groupId.getByteArray();
    const QByteArray self = core->getGroupSelfPublicKey(number).getByteArray();
    // The members it knows there: those there now and the saved ones, not ours.
    QSet<QByteArray> members;
    for (const uint32_t peer : core->getGroupPeerList(number)) {
        const QByteArray key = core->getGroupPeerPk(number, static_cast<int>(peer)).getByteArray();
        if (key.size() == 32 && key != self) {
            members.insert(key);
        }
    }
    if (airLocal) {
        for (const Air::KnownMember& known : airLocal->knownMembers(groupId.toString())) {
            const QByteArray key = QByteArray::fromHex(known.key.toLatin1());
            if (key.size() == 32 && key != self) {
                members.insert(key);
            }
        }
    }
    const QVector<Air::PushPreview::GroupWakeTarget> targets = Air::PushPreview::groupWakeTargets(
        chatId, members, groupClaims(false),
        [this, number](const QByteArray& member) { return core->isGroupMemberOnline(number, ToxPk(member)); },
        [this](const QString& key) {
            const ToxPk contact(key);
            return wakeContactAway(contact)
                   && settings.getFriendPushPreviewKey(contact).size() == Air::PushPreview::keyBytes
                   && !settings.getFriendWakeAddress(contact).url.isEmpty();
        });
    if (targets.isEmpty()) {
        return;
    }
    // Three seconds later the member and the contact are looked at again; then one wake each, never again.
    const QString event = QUuid::createUuid().toString();
    QTimer::singleShot(3000, this, [this, groupId, targets, payloadFor, event] {
        const Group* const groupNow = groupList->findGroup(groupId);
        if (!wakeService || !groupNow) {
            return;
        }
        const int numberNow = static_cast<int>(groupNow->getId());
        for (const Air::PushPreview::GroupWakeTarget& target : targets) {
            const ToxPk contact(target.contact);
            if (core->isGroupMemberOnline(numberNow, ToxPk(target.member)) || !wakeContactAway(contact)) {
                continue;
            }
            const QString key = target.contact;
            const QString member = QString::fromLatin1(target.member.toHex()).toUpper();
            wakeService->wakeOnce(key, [this, contact, member, payloadFor, event] {
                return sealWakePreview(contact, payloadFor(member), event);
            });
        }
    });
}

void Widget::onFileSendCut(ToxFile file)
{
    if (!wakeService || file.direction != ToxFile::SENDING || file.resumeFileId.size() != 32) {
        return;
    }
    const ToxPk friendPk = core->getFriendPublicKey(file.friendId);
    if (friendPk.isEmpty() || settings.getFriendPushPreviewKey(friendPk).size() != Air::PushPreview::keyBytes) {
        return;
    }
    const QString fileName = file.fileName;
    const QString id = QString::fromLatin1(file.resumeFileId.toHex());
    // A moment later, if they are still away: a link that comes back at once wakes nobody.
    QTimer::singleShot(3000, this, [this, friendPk, fileName, id] {
        if (!wakeService || !wakeContactAway(friendPk)) {
            return;
        }
        const QString name = Names::sanitizeIncomingName(core->getUsername());
        const qint64 ts = QDateTime::currentSecsSinceEpoch();
        wakeService->wakeOnce(friendPk.toString(), [this, friendPk, fileName, id, name, ts] {
            return sealWakePreview(friendPk, Air::PushPreview::Payload::file(fileName, id, name, ts), QString());
        });
    });
}

Air::Wake::Preview Widget::sealWakePreview(const ToxPk& friendPk, Air::PushPreview::Payload payload,
                                           const QString& event)
{
    const QByteArray key = settings.getFriendPushPreviewKey(friendPk);
    if (key.size() != Air::PushPreview::keyBytes) {
        return Air::Wake::Preview();
    }
    const QByteArray json = payload.toJson();
    if (json.isEmpty()) {
        return Air::Wake::Preview();
    }
    Air::Wake::Preview preview;
    preview.sealed = Air::PushPreview::seal(key, json);
    if (!payload.eventKey.isEmpty()) {
        preview.pid = Air::PushPreview::eventId(key, payload.eventKey);
    } else {
        // Random, once per event, and the same for its retries (docs/PUSH_PREVIEWS.md, "Event id").
        if (wakePidsWithoutKey.size() > 256) {
            wakePidsWithoutKey.clear();
        }
        QString& pid = wakePidsWithoutKey[friendPk.toString() + QLatin1Char(' ') + event];
        if (pid.isEmpty()) {
            pid = Air::PushPreview::randomEventId();
        }
        preview.pid = pid;
    }
    return preview.isEmpty() ? Air::Wake::Preview() : preview;
}

void Widget::onWakeAddressDead(const QString& key)
{
    const ToxPk friendPk(key);
    if (settings.setFriendWakeAddressDead(friendPk)) {
        settings.saveFriendSettings(friendPk);
    }
    if (ChatForm* const form = chatForms.value(friendPk)) {
        form->wakePhoneChanged();
    }
}

bool Widget::canWakePhone(const ToxPk& friendPk) const
{
    if (!wakeService) {
        return false;
    }
    const Settings::WakeAddress held = settings.getFriendWakeAddress(friendPk);
    QNetworkProxy route;
    return !held.url.isEmpty()
           && Air::Wake::usable(true, held.receivedMs, held.dead, QDateTime::currentMSecsSinceEpoch())
           && Air::Wake::read(held.url.toUtf8()) && UpdateNetwork::route(settings.getProxy(), route);
}

void Widget::onStatusSet(Status::Status status)
{
    ui->statusButton->setProperty("status", static_cast<int>(status));
    ui->statusButton->setIcon(prepareIcon(getIconPath(status), icon_size, icon_size));
    updateIcons();
}

void Widget::onSeparateWindowClicked(bool separate)
{
    onSeparateWindowChanged(separate, true);
}

void Widget::onSeparateWindowChanged(bool separate, bool clicked)
{
    if (!separate) {
        QWindowList windowList = QGuiApplication::topLevelWindows();

        for (QWindow* window : windowList) {
            if (window->objectName() == "detachedWindow") {
                window->close();
            }
        }

        QWidget* contentWidget = new QWidget(this);
        contentWidget->setObjectName("contentWidget");

        contentLayout = new ContentLayout(settings, style, contentWidget);
        ui->mainSplitter->addWidget(contentWidget);

        // The list column has the width of the design; the conversation takes the rest.
        ui->statusPanel->setFixedWidth(AirTokens::Size::listColumn);
        refreshLeastSize();

        SplitterRestorer restorer(ui->mainSplitter);
        restorer.restore(settings.getSplitterState(), size());
        ui->mainSplitter->setHandleWidth(static_cast<int>(AirTokens::Stroke::hairline));

        onShowSettings();
    } else {
        int width = ui->friendList->size().width();
        QSize size;
        QPoint pos;

        if (contentLayout) {
            pos = mapToGlobal(ui->mainSplitter->widget(1)->pos());
            size = ui->mainSplitter->widget(1)->size();
        }

        if (contentLayout) {
            contentLayout->clear();
            contentLayout->parentWidget()->setParent(nullptr); // Remove from splitter.
            contentLayout->parentWidget()->hide();
            contentLayout->parentWidget()->deleteLater();
            contentLayout->deleteLater();
            contentLayout = nullptr;
        }

        // Only the list is left in this window: it takes all of it.
        ui->statusPanel->setMinimumWidth(AirTokens::Size::listColumn);
        ui->statusPanel->setMaximumWidth(QWIDGETSIZE_MAX);
        refreshLeastSize();

        if (clicked) {
            showNormal();
            resize(width, height());

            ContentLayout* contentLayout_ = createContentDialog((DialogType::SettingDialog));
            contentLayout_->parentWidget()->resize(size);
            contentLayout_->parentWidget()->move(pos);
            settingsScreen().showIn(contentLayout_);
            setActiveToolMenuButton(ActiveToolMenuButton::None);
        }

        setWindowTitle(QString());
        setActiveToolMenuButton(ActiveToolMenuButton::None);
    }
}

void Widget::setWindowTitle(const QString& title)
{
    if (title.isEmpty()) {
        QMainWindow::setWindowTitle(QApplication::applicationName());
    } else {
        QString tmp = title;
        /// <[^>]*> Regexp to remove HTML tags, in case someone used them in title
        QMainWindow::setWindowTitle(tmp.remove(QRegExp("<[^>]*>")) + QStringLiteral(" - ")
                                    + QApplication::applicationName());
    }
}

void Widget::forceShow()
{
    if (heldByStart) {
        // The start window is in front and this one comes after it: the start window comes up.
        if (QWidget* const modal = QApplication::activeModalWidget()) {
            modal->raise();
            modal->activateWindow();
        }
        return;
    }
    hide(); // Workaround to force minimized window to be restored
    show();
    activateWindow();
}

void Widget::holdForStart()
{
    heldByStart = true;
}

QRect Widget::frameForStart(const QRect& startWindow) const
{
    const QScreen* screen = QGuiApplication::screenAt(startWindow.center());
    if (!screen) {
        screen = QGuiApplication::primaryScreen();
    }
    const QRect available = screen ? screen->availableGeometry() : startWindow;
    if (isFullScreen() && screen) {
        return screen->geometry();
    }
    if (isMaximized()) {
        return available;
    }
    // As the window was left, restored in init(), on the screen it was left on and within it: a frame saved at
    // another scale of the screen can be larger than the screen now (inbox #27). The title bar is not there yet.
    if (geometryRestored) {
        const QScreen* const own = QGuiApplication::screenAt(geometry().center());
        return InterfaceScale::windowWithin(geometry(), own ? own->availableGeometry() : available,
                                            AirTokens::Space::s32);
    }
    // The first time: room for the list and a conversation at its measure, nearly as tall as the
    // screen, in its middle.
    const QSize least = minimumSize().expandedTo(minimumSizeHint());
    const int width =
        qMax(least.width(),
             qMin(AirTokens::Size::listColumn + AirTokens::Size::textMeasure + AirTokens::Space::s64,
                  available.width() - 2 * AirTokens::Space::s32));
    const int height = qMax(least.height(), available.height() - 2 * AirTokens::Space::s64);
    QRect frame(0, 0, width, height);
    frame.moveCenter(available.center());
    return frame;
}

void Widget::showFromStart(const QRect& frame, bool addFirstPerson)
{
    heldByStart = false;
    openedFromStart = true;
    if (!isMaximized() && !isFullScreen()) {
        setGeometry(frame);
    }
    show();
    raise();
    // The start window is still modal for this turn of the loop: the window is made active, and
    // New contact takes the keyboard, once it has gone. The timer goes with the window.
    QTimer::singleShot(0, this, [this, addFirstPerson] {
        raise();
        activateWindow();
        // KHANDAQ (links, task 11): a link that came meanwhile has its card up: it stays on top.
        if (addFirstPerson && !(linkCard && linkCard->isOpen())) {
            openNewContact(QString());
        }
#ifdef KHANDAQ_SCREENSHOT_HOOK
        if (!heldShotScript.isEmpty()) {
            const QString script = heldShotScript;
            heldShotScript.clear();
            runShotScript(script);
        }
#endif
    });
}

bool Widget::askImportProfile(const QString& path)
{
    forceShow();
    // KHANDAQ (task 18, D4; DESIGN-spaces.md 9.5): behind the lock, the question waits for it to open.
    if (isLocked()) {
        lockCover->whenOpen(QStringLiteral("import"), [this, path] {
            AirSettingsPage::moveProfileIn(this, *profileInfo, path, false);
        });
        return true;
    }
    return AirSettingsPage::moveProfileIn(this, *profileInfo, path, false);
}

void Widget::onAddClicked()
{
    if (settings.getSeparateWindow()) {
        if (!addFriendForm->isShown()) {
            addFriendForm->show(createContentDialog(DialogType::AddDialog));
        }

        setActiveToolMenuButton(ActiveToolMenuButton::None);
    } else {
        hideMainForms(nullptr);
        addFriendForm->show(contentLayout);
        setWindowTitle(fromDialogType(DialogType::AddDialog));
        setActiveToolMenuButton(ActiveToolMenuButton::AddButton);
    }
}

void Widget::onTransferClicked()
{
    if (settings.getSeparateWindow()) {
        if (!filesForm->isShown()) {
            filesForm->show(createContentDialog(DialogType::TransferDialog));
        }

        setActiveToolMenuButton(ActiveToolMenuButton::None);
    } else {
        hideMainForms(nullptr);
        filesForm->show(contentLayout);
        setWindowTitle(fromDialogType(DialogType::TransferDialog));
        setActiveToolMenuButton(ActiveToolMenuButton::TransferButton);
    }
}

void Widget::onIconClick(QSystemTrayIcon::ActivationReason reason)
{
    if (heldByStart) {
        forceShow();
        return;
    }
    if (reason == QSystemTrayIcon::Trigger) {
        if (isHidden() || isMinimized()) {
            if (wasMaximized) {
                showMaximized();
            } else {
                showNormal();
            }

            activateWindow();
        } else if (!isActiveWindow()) {
            activateWindow();
        } else {
            wasMaximized = isMaximized();
            hide();
        }
    } else if (reason == QSystemTrayIcon::Unknown) {
        if (isHidden()) {
            forceShow();
        }
    }
}

void Widget::onShowSettings()
{
    AirSettingsPage& page = settingsScreen();
    if (settings.getSeparateWindow()) {
        if (!page.isShown()) {
            page.showIn(createContentDialog(DialogType::SettingDialog));
        }

        setActiveToolMenuButton(ActiveToolMenuButton::None);
    } else {
        hideMainForms(nullptr);
        page.showIn(contentLayout);
        setWindowTitle(fromDialogType(DialogType::SettingDialog));
        setActiveToolMenuButton(ActiveToolMenuButton::SettingButton);
    }
}

AirSettingsPage& Widget::settingsScreen()
{
    if (!settingsPage) {
        // The call devices keep the form of the old Audio and video tab, under Calls.
        auto* const callsForm =
            new AVForm(audio, core->getAv(), cameraSource, &settings, &settings, style);
        settingsPage = new AirSettingsPage(settings, &profile, *profileInfo, *airLocal, callsForm,
                                           updateCheck.get());
        // KHANDAQ (GRP-09, 10.12.2026): Hidden in groups names each member as this device knows
        // them, with the group it knows them in (docs/DESIGN-group-mentions-hidden.md 3.2.2).
        settingsPage->setHiddenMemberFinder([this](const QString& key) {
            AirHiddenMembers::Who who;
            if (!Air::LocalStore::isPublicKey(key)) {
                return who;
            }
            const ToxPk member(key);
            for (const Group* const group : groupList->getAllGroups()) {
                QString name;
                if (group->getPeerList().contains(member)) {
                    name = group->resolveToxPk(member);
                }
                if (name.isEmpty() && airLocal) {
                    name = airLocal->knownMemberName(group->getPersistentId().toString(), key);
                }
                if (!name.isEmpty()) {
                    who.name = Names::sanitizeDisplayText(name);
                    who.group = group->getDisplayedName();
                    break;
                }
            }
            return who;
        });
        // KHANDAQ (MSG-45, docs/QUICK-REACTION.md 4.3): Double-click reaction offers the full list
        // of the menu of a message, in the pictures of its chips.
        const SmileyPack* const pack = smileyPack.get();
        const Settings* const shown = &settings;
        settingsPage->setReactionChoices(
            [pack, shown] {
                return Air::QuickReaction::everyReaction(pack->getEmoticons(),
                                                         shown->getHideLivingEmoji());
            },
            [pack, shown](const QString& emoji) {
                return shown->getUseEmoticons() ? pack->pictureOf(emoji) : QIcon();
            });
        connect(settingsPage, &AirSettingsPage::trayIconChanged, this, &Widget::updateIcons);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 10, rule 3).
        settingsPage->applyAutoDeleteToChats = [this](QWidget* anchor) { applyAutoDeleteToChats(anchor); };
        connect(settingsPage, &AirSettingsPage::restartRequested, this,
                &Widget::restartApplication);
        connect(settingsPage, &AirSettingsPage::soundPreviewRequested, this, &Widget::previewSoundSet);
        connect(settingsPage, &AirSettingsPage::soundPreviewStopped, this, &Widget::stopSoundPreview);
        connect(settingsPage, &AirSettingsPage::lockChanged, this, &Widget::refreshLock);
        connect(settingsPage, &AirSettingsPage::eraseRequested, this, &Widget::eraseEverything);
        // KHANDAQ (task 16, stage 5): a link pasted into Import appearance goes the way of every link.
        connect(settingsPage, &AirSettingsPage::linkOpened, &nexus, &Nexus::openLink);
        connect(settingsPage, &AirSettingsPage::linkRefused, this, &Widget::showLinkError);
        // KHANDAQ (task 18, D8): Delete this space, confirmed with its PIN: it stops and goes (Nexus).
        connect(settingsPage, &AirSettingsPage::spaceDeleteRequested, this, [this] {
            if (leavingSpace) {
                return;
            }
            leavingSpace = true;
            hide();
            Nexus* const switcher = &nexus;
            QTimer::singleShot(0, switcher, [switcher] { switcher->deleteSpace(); });
        });
#if UPDATE_CHECK_ENABLED
        // KHANDAQ (task 15): what Check now finds opens the window; Update goes as in the band.
        connect(settingsPage, &AirSettingsPage::updateCheckRequested, updateFlow,
                &AirUpdateFlow::checkRequested);
        connect(settingsPage, &AirSettingsPage::updateInstallRequested, updateFlow,
                &AirUpdateFlow::install);
#endif
        // Connect again goes to the thread the node runs on.
        const QPointer<Core> node(core);
        settingsPage->setNode(airSource, [node] {
            if (node) {
                QMetaObject::invokeMethod(node.data(), &Core::reconnect, Qt::QueuedConnection);
            }
        });
    }
    return *settingsPage;
}

void Widget::showProfile() // onAvatarClicked, onUsernameClicked
{
    if (settings.getSeparateWindow()) {
        if (!youPage->isShown()) {
            youPage->showIn(createContentDialog(DialogType::ProfileDialog));
        }

        setActiveToolMenuButton(ActiveToolMenuButton::None);
    } else {
        hideMainForms(nullptr);
        youPage->showIn(contentLayout);
        setWindowTitle(fromDialogType(DialogType::ProfileDialog));
        setActiveToolMenuButton(ActiveToolMenuButton::None);
    }
    checkOwnNames();
}

namespace {
/** A name of ours that breaks the name rules; an empty one has nothing in it to mend. */
bool ownNameBroken(const QString& name)
{
    return !name.isEmpty() && !Names::validateOwnName(name).valid;
}
} // namespace

void Widget::checkOwnNames()
{
    if (!nameBand || !core) {
        return;
    }
    bool broken = ownNameBroken(core->getUsername());
    for (const Group* const group : groupList->getAllGroups()) {
        broken = broken || ownNameBroken(core->getGroupSelfName(static_cast<int>(group->getId())));
    }
    nameBand->setBroken(broken);
}

void Widget::fixOwnName()
{
    // The profile name first: the groups without a name of their own take it when it changes.
    if (ownNameBroken(core->getUsername())) {
        showProfile();
        youPage->offerNameFix();
        return;
    }
    for (const Group* const group : groupList->getAllGroups()) {
        if (!ownNameBroken(core->getGroupSelfName(static_cast<int>(group->getId())))) {
            continue;
        }
        const QSharedPointer<GroupChatForm> form = groupChatForms.value(group->getPersistentId());
        if (form) {
            openAirEntry(AirSource::groupEntryId(group->getPersistentId()));
            form->offerSelfNameFix();
        }
        return;
    }
}

void Widget::askLogout()
{
    // The question belongs over the window, which the tray may have hidden.
    forceShow();
    showProfile();
    QTimer::singleShot(0, youPage, [this] { youPage->askLogout(); });
}

void Widget::hideMainForms(GenericChatroomWidget* chatroomWidget)
{
    setActiveToolMenuButton(ActiveToolMenuButton::None);

    if (contentLayout != nullptr) {
        contentLayout->clear();
    }

    if (activeChatroomWidget != nullptr) {
        activeChatroomWidget->setAsInactiveChatroom();
    }

    activeChatroomWidget = chatroomWidget;
    if (airController) {
        airController->setOpenChat(airEntryIdOf(chatroomWidget));
    }
}

void Widget::setUsername(const QString& username)
{
    // KHANDAQ (names, 30.11.2026, NAMES.md §7): our own name as the others see it, cleaned: a
    // name of before that breaks the rules shows as the updated clients show it.
    // The old head stays hidden under the Air band (setupAir): it says no words of its own.
    const QString shown = Names::sanitizeIncomingName(username);
    ui->nameLabel->setText(shown);
    ui->nameLabel->setToolTip(
        shown.isEmpty() ? QString() : Qt::convertFromPlainText(shown, Qt::WhiteSpaceNormal));

    sharedMessageProcessorParams->onUserNameSet(username);
    groupMessageProcessorParams->onUserNameSet(username);
    if (airController) {
        airController->setSelfName(shown);
    }
}

void Widget::onStatusMessageChanged(const QString& newStatusMessage)
{
    // Keep old status message until Core tells us to set it.
    core->setStatusMessage(newStatusMessage);
}

void Widget::setStatusMessage(const QString& statusMessage)
{
    ui->statusLabel->setText(statusMessage);
    // escape HTML from tooltips and preserve newlines
    // TODO: move newspace preservance to a generic function
    ui->statusLabel->setToolTip("<p style='white-space:pre'>" + statusMessage.toHtmlEscaped() + "</p>");
}

/**
 * @brief Plays a sound once via the audioNotification AudioSink
 * @param sound Sound to play
 * @param set KHANDAQ (sounds v2, 30.11.2026): the set of a chat sound (IAudioSink::getSound)
 *
 * KHANDAQ (sounds, 29.11.2026): the tones that loop while a call rings have a sink of their own
 * (refreshCallTone).
 */
void Widget::playNotificationSound(IAudioSink::Sound sound, const QString& set)
{
    if (!settings.getAudioOutDevEnabled()) {
        // don't try to play sounds if audio is disabled
        return;
    }

    if (audioNotification == nullptr) {
        audioNotification = std::unique_ptr<IAudioSink>(audio.makeSink());
        if (audioNotification == nullptr) {
            qDebug() << "Failed to allocate AudioSink";
            return;
        }
    }

    audioNotification->connectTo_finishedPlaying(this, [this](){ cleanupNotificationSound(); });

    audioNotification->playMono16Sound(sound, set);
}

void Widget::cleanupNotificationSound()
{
    audioNotification.reset();
}

Air::Sounds::Decision Widget::playChatSound(Air::Sounds::Facts facts)
{
    facts.now = QDateTime::currentSecsSinceEpoch();
    facts.inCall = callGoesOn();
    facts.busy = core->getStatus() == Status::Status::Busy;
    facts.notifyOn = settings.getNotify();
    facts.notifySound = settings.getNotifySound();
    facts.busySound = settings.getBusySound();
    facts.inChatSounds = settings.getInChatSounds();
    facts.sinceChatSoundMs = lastChatSound.isValid() ? lastChatSound.elapsed() : -1;
    facts.soundSet = settings.getSoundSet();
    const Air::Sounds::Decision decision = Air::Sounds::soundFor(facts);
    if (decision.sound == Air::Sounds::Sound::None) {
        return decision;
    }
    // The bursts are counted from what played (docs/SOUNDS.md, rule 4), and a send is none.
    if (decision.movesBurstClock()) {
        lastChatSound.start();
    }
    playNotificationSound(sinkSound(decision.sound), decision.set);
    return decision;
}

void Widget::playCallChime(const Air::Sounds::Facts& facts)
{
    const Air::Sounds::Decision decision = Air::Sounds::soundFor(facts);
    if (decision.sound != Air::Sounds::Sound::None) {
        playNotificationSound(sinkSound(decision.sound), decision.set);
    }
}

void Widget::previewSoundSet(const QString& set)
{
    // KHANDAQ (sounds v2, 30.11.2026): the person asked for it, so it plays whatever Sound and
    // Sounds in chat say, on a sink of its own that leaving the screen stops (rule 9).
    soundPreview.reset();
    if (!settings.getAudioOutDevEnabled()) {
        return;
    }
    soundPreview = audio.makeSink();
    if (soundPreview == nullptr) {
        qDebug() << "Failed to allocate AudioSink";
        return;
    }
    soundPreview->playMono16Sound(IAudioSink::Sound::NewMessage, Air::Sounds::knownSet(set));
}

void Widget::stopSoundPreview()
{
    soundPreview.reset();
}

bool Widget::callGoesOn() const
{
    if (!ringingCalls.isEmpty()) {
        return true;
    }
    const CoreAV* const av = core->getAv();
    for (const Friend* f : friendList->getAllFriends()) {
        if (av->isCallStarted(f)) {
            return true;
        }
    }
    for (const Group* g : groupList->getAllGroups()) {
        if (av->isCallStarted(g)) {
            return true;
        }
    }
    return false;
}

bool Widget::callConnectedBesides(const ToxPk& friendPk) const
{
    const CoreAV* const av = core->getAv();
    for (const Friend* f : friendList->getAllFriends()) {
        if (f->getPublicKey() != friendPk && av->isCallActive(f)) {
            return true;
        }
    }
    for (const Group* g : groupList->getAllGroups()) {
        if (av->isCallActive(g)) {
            return true;
        }
    }
    return false;
}

void Widget::refreshCallTone()
{
    // A call of theirs that rings here comes before ours that rings on their side.
    ToxPk ringing;
    bool theirs = false;
    for (auto it = ringingCalls.cbegin(); it != ringingCalls.cend() && !theirs; ++it) {
        if (it.value() || ringing.isEmpty()) {
            ringing = it.key();
            theirs = it.value();
        }
    }
    if (ringing.isEmpty()) {
        callTone.reset();
        return;
    }
    Air::Sounds::Facts facts;
    facts.event = theirs ? Air::Sounds::Event::CallRings : Air::Sounds::Event::CallDials;
    facts.inCall = callConnectedBesides(ringing);
    const IAudioSink::Sound tone = sinkSound(Air::Sounds::soundFor(facts).sound);
    if (callTone != nullptr && callToneSound == tone) {
        return;
    }
    callTone.reset();
    if (!settings.getAudioOutDevEnabled()) {
        return;
    }
    callTone = audio.makeSink();
    if (callTone == nullptr) {
        qDebug() << "Failed to allocate AudioSink";
        return;
    }
    callToneSound = tone;
    callTone->playMono16Sound(tone, QString());
    callTone->startLoop();
}

void Widget::incomingNotification(uint32_t friendNum)
{
    const auto& friendId = friendList->id2Key(friendNum);
    newFriendMessageAlert(friendId, {}, Air::Sounds::Kind::Call);

    // loop until call answered or rejected
    ringingCalls.insert(friendId, true);
    refreshCallTone();
}

void Widget::outgoingNotification(const ToxPk& friendPk)
{
    // loop until call answered or rejected
    ringingCalls.insert(friendPk, false);
    refreshCallTone();
}

void Widget::onCallConnected()
{
    Air::Sounds::Facts facts;
    facts.event = Air::Sounds::Event::CallConnected;
    playCallChime(facts);
}

void Widget::onCallEnd(bool connected, bool outgoing)
{
    Air::Sounds::Facts facts;
    facts.event = Air::Sounds::Event::CallEnded;
    facts.connected = connected;
    facts.outgoing = outgoing;
    playCallChime(facts);
}

/**
 * @brief Widget::onStopNotification Stop the notification sound.
 *
 * KHANDAQ (sounds, 29.11.2026): of the call with the person; another one that rings goes on, with
 * the tone that fits it now (refreshCallTone).
 */
void Widget::onStopNotification(const ToxPk& friendPk)
{
    ringingCalls.remove(friendPk);
    refreshCallTone();
}

void Widget::onSentByPerson()
{
    Air::Sounds::Facts facts;
    facts.event = Air::Sounds::Event::Sent;
    playChatSound(facts);
}

/**
 * @brief Dispatches file to the appropriate chatlog and accepts the transfer if necessary
 */
void Widget::dispatchFile(ToxFile file)
{
    // KHANDAQ (0.2.91): an offer is answered once what is on the disk of it is read off this
    // thread, and what comes of the files of people meanwhile waits for it, in the order it came:
    // the answers go to CoreFile as they went, and only then does toxcore send its chunks.
    const ToxPk cameFrom = friendList->id2Key(file.friendId);
    fileOffers->then([this, file, cameFrom]() { dispatchFileInTurn(file, cameFrom, nullptr); });
}

void Widget::dispatchFileInTurn(ToxFile file, const ToxPk& cameFrom, const Air::OfferPlan* plan)
{
    const auto& friendId = friendList->id2Key(file.friendId);
    // KHANDAQ (0.2.91): a number another person has taken by its turn is no more of this file.
    if (friendId != cameFrom) {
        return;
    }
    Friend* f = friendList->findFriend(friendId);
    if (!f) {
        return;
    }

    auto pk = f->getPublicKey();

    // KHANDAQ (inbox #106, task 14): ours called off here is no file to offer again when the person
    // asks for it (onFileAskedAgain); one offered again by its Send again is.
    if (file.direction == ToxFile::SENDING && airLocal && !file.resumeFileId.isEmpty()) {
        const QString key = Air::fileEntryKey(pk.toString(), file.resumeFileId);
        if (file.status == ToxFile::CANCELED && file.cancelledHere) {
            airLocal->markSendCancelled(key);
        } else if (file.status == ToxFile::INITIALIZING) {
            airLocal->clearSendCancelled(key);
        }
    }

    // KHANDAQ (0.2.57): one that waits for its sender is no offer: no alert, sound or unread mark,
    // and no download, each time the sender goes offline.
    const bool offered = Air::isOffer(file);
    if (offered && plan == nullptr) {
        // KHANDAQ (0.2.57): an offer of a file the chat has an entry of goes on in it, with no
        // alert. CoreFile took one that waited for its sender already (continued); one that ended
        // is looked up here.
        Air::OfferFacts facts;
        facts.id = file.resumeFileId;
        facts.size = static_cast<qint64>(file.progress.getFileSize());
        facts.fileName = file.fileName;
        facts.continued = file.continued;
        facts.refused = file.refusedHere;
        if (!file.continued) {
            knownOffer(friendChatLogs.value(pk).get(), file, facts);
        }
        // Download attachments (Settings, Network): Never leaves every file waiting for Accept,
        // except where a folder was chosen for this contact; Small files takes them up to the limit.
        // KHANDAQ (task 18, D9): in the second space, into its own folder, never the Downloads (DESIGN-spaces.md 3.1).
        facts.acceptFolder =
            Air::autoAcceptFolder(settings.getAutoAcceptDir(f->getPublicKey()),
                                  settings.getAutoSaveEnabled(), Spaces::filesFolderOr(settings.getGlobalAutoAcceptDir()),
                                  Spaces::filesFolderOr(QStandardPaths::writableLocation(QStandardPaths::DownloadLocation)),
                                  static_cast<qint64>(settings.getMaxAutoAcceptSize()),
                                  static_cast<qint64>(file.progress.getFileSize()));
        // KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): one asked for again
        // (Download again) is taken when its sender offers it, where its downloads go, whatever the
        // rule or a no of before says.
        if (core->getCoreFile()->takeAskedAgain(file.friendId, file.resumeFileId)) {
            facts.refused = false;
            facts.here.refused = false;
            if (facts.acceptFolder.isEmpty()) {
                facts.acceptFolder = Air::autoAcceptFolder(
                    settings.getAutoAcceptDir(f->getPublicKey()), true,
                    Spaces::filesFolderOr(settings.getGlobalAutoAcceptDir()),
                    Spaces::filesFolderOr(QStandardPaths::writableLocation(QStandardPaths::DownloadLocation)), 0,
                    static_cast<qint64>(file.progress.getFileSize()));
            }
        }
        // KHANDAQ (0.2.57): files come by themselves by default now. A voice note keeps its own
        // place, the folder of the app where Listen takes it too, not the downloads.
        // KHANDAQ (inbox #86): and one comes by itself whatever Download attachments says, as on
        // the phones (Air::voiceNoteComesByItself).
        if (Air::isVoiceNote(file.fileName)
            && (!facts.acceptFolder.isEmpty()
                || Air::voiceNoteComesByItself(file.fileName, facts.size))) {
            facts.acceptFolder = Air::voiceNoteFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
            facts.makeFolder = true;
        }
        fileOffers->read([this, file, cameFrom, facts]() -> Air::FileSteps::Finish {
            const Air::OfferPlan read = Air::offerPlan(facts);
            return [this, file, cameFrom, read]() { dispatchFileInTurn(file, cameFrom, &read); };
        });
        return;
    }
    // An offer comes here with its plan.
    if (plan != nullptr && !file.continued) {
        CoreFile* const coreFile = core->getCoreFile();
        // KHANDAQ (0.2.91): each answer names the offer, as its number may be another's by now.
        switch (plan->resume.step) {
        case Air::FileResume::Step::EndQuietly:
            // All of it is here: its entry, its notification and the file stay as they are.
            coreFile->finishFileRecvQuietly(file.friendId, file.fileNum,
                                            static_cast<uint64_t>(plan->resume.offset),
                                            file.resumeFileId);
            return;
        case Air::FileResume::Step::GoOn:
            file.continued = true;
            coreFile->resumeFileRecv(file.friendId, file.fileNum, plan->goOnPath,
                                     static_cast<uint64_t>(plan->resume.offset),
                                     file.resumeFileId, plan->goOnPlaceChosen);
            break;
        case Air::FileResume::Step::WaitInEntry:
            file.continued = true;
            break;
        case Air::FileResume::Step::AskAgain:
            file.continued = true;
            file.refusedHere = true;
            coreFile->markFileRecvRefused(file.friendId, file.resumeFileId);
            break;
        case Air::FileResume::Step::NewEntry:
            onFileReceiveRequested(file);
            break;
        }
    }

    // KHANDAQ (0.2.57): a file the person cancelled or declined comes only by their tap
    // (Air::downloadsRuleApplies).
    if (plan != nullptr && !plan->acceptPath.isEmpty()) {
        core->getCoreFile()->acceptFileRecvRequest(file.friendId, file.fileNum, plan->acceptPath,
                                                   file.resumeFileId);
    }

    const auto senderPk = (file.direction == ToxFile::SENDING) ? core->getSelfPublicKey() : pk;
    friendChatLogs[pk]->onFileUpdated(senderPk, file);
    // KHANDAQ (0.2.57): a file that comes while the person reads the chat is seen at once.
    if (offered && !file.continued) {
        reportSeen(pk);
    }

    filesForm->onFileUpdated(file);
}

void Widget::dispatchFileWithBool(ToxFile file, bool pausedOrBroken)
{
    std::ignore = pausedOrBroken;
    dispatchFile(file);
}

void Widget::dispatchFileSendFailed(uint32_t friendId, const QString& fileName)
{
    const auto& friendPk = friendList->id2Key(friendId);

    auto chatForm = chatForms.find(friendPk);
    if (chatForm == chatForms.end()) {
        return;
    }

    chatForm.value()->addSystemInfoMessage(QDateTime::currentDateTime(),
                                           SystemMessageType::fileSendFailed, {fileName});
}

void Widget::onFileAskedAgain(uint32_t friendId, const QByteArray& fileId)
{
    const ToxPk friendPk = friendList->id2Key(friendId);
    History* const history = profile.getHistory();
    if (friendList->findFriend(friendPk) == nullptr || history == nullptr) {
        return;
    }
    // Once its budget allows; an ask past it is dropped, as is one for a file that goes already.
    const qint64 nowMs = std::chrono::duration_cast<std::chrono::milliseconds>(
                             std::chrono::steady_clock::now().time_since_epoch())
                             .count();
    if (!reofferBudgets[friendPk].answer(fileId, nowMs)) {
        qDebug() << "onFileAskedAgain: past the budget of friend" << friendId;
        return;
    }
    CoreFile* const coreFile = core->getCoreFile();
    if (coreFile->sendsFile(friendId, fileId)) {
        return;
    }
    const History::SentFile sent = history->sentFile(friendPk, fileId);
    const QFileInfo info(sent.filePath);
    const bool offered = sent.size >= 0;
    const bool deleted = offered && sent.filePath.isEmpty();
    const bool here = info.isFile();
    const bool same =
        here
        && Air::sentFileServable(true, info.size(), info.lastModified().toMSecsSinceEpoch(),
                                 sent.size, sent.sentMs);
    const bool cancelled =
        airLocal && airLocal->isSendCancelled(Air::fileEntryKey(friendPk.toString(), fileId));
    const bool notBlocked = !(airLocal && airLocal->isBlocked(friendPk));
    if (!Air::LargeFiles::reofferServes(offered, here, same, cancelled, notBlocked, deleted)) {
        qDebug() << "onFileAskedAgain: not offered again to friend" << friendId << "offered"
                 << offered << "here" << here << "same" << same << "cancelled" << cancelled
                 << "blocked" << !notBlocked << "deleted" << deleted;
        return;
    }
    // Its entry moves again, as on Send again; one the chat cannot show is offered as nothing new.
    const auto chatLog = friendChatLogs.value(friendPk);
    if (!chatLog || !chatLog->holdsSentFileEntry(fileId, sent.sentMs)) {
        qDebug() << "onFileAskedAgain: no entry of the file for friend" << friendId;
        return;
    }
    qDebug() << "onFileAskedAgain: offered again to friend" << friendId;
    coreFile->sendFile(friendId, sent.fileName, sent.filePath, info.size(), fileId, QString());
}

void Widget::tellAboutFile(uint32_t friendId, const QString& words)
{
    const auto chatForm = chatForms.find(friendList->id2Key(friendId));
    AirToast::post(chatForm == chatForms.end() ? static_cast<QWidget*>(this) : chatForm.value(),
                   words);
}

void Widget::onRejectCall(uint32_t friendId)
{
    CoreAV* const av = core->getAv();
    av->cancelCall(friendId);
}

void Widget::addFriend(uint32_t friendId, const ToxPk& friendPk)
{
    assert(core != nullptr);
    settings.updateFriendAddress(friendPk.toString());
    // Whichever way they became a contact, a request from them is answered now.
    // KHANDAQ (QA 2026-11-14, F2): and the contact keeps the time it came. Until they first
    // connect toxcore has no last-online time for them, which the list read as our own request
    // waiting for a reply; that they asked is known only here.
    if (airLocal) {
        airLocal->acceptRequest(friendPk);
    }
    if (airSource) {
        airSource->setRequestHidden(friendPk.toString(), false);
    }

    Friend* newfriend = friendList->addFriend(friendId, friendPk, settings);
    auto rawChatroom =
        new FriendChatroom(newfriend, contentDialogManager.get(), settings, *groupList);
    std::shared_ptr<FriendChatroom> chatroom(rawChatroom);
    const auto compact = settings.getCompactLayout();
    auto widget = new FriendWidget(chatroom, compact, settings, style);
    connectFriendWidget(*widget);
    auto history = profile.getHistory();

    auto messageProcessor = MessageProcessor(*sharedMessageProcessorParams);
    auto friendMessageDispatcher =
        std::make_shared<FriendMessageDispatcher>(*newfriend, std::move(messageProcessor), *core, *core->getExt());
    // KHANDAQ (UX-1, 03.12.2026): before the history sends what waited (ChatHistory).
    friendMessageDispatcher->setSelfOnline(ownNodeOnline);

    // Note: We do not have to connect the message dispatcher signals since
    // ChatHistory hooks them up in a very specific order
    auto chatHistory =
        std::make_shared<ChatHistory>(*newfriend, history, *core, settings,
                                      *friendMessageDispatcher, *friendList, *groupList, airLocal);
    auto friendForm = new ChatForm(profile, newfriend, *chatHistory,
        *friendMessageDispatcher, *documentCache, *smileyPack, cameraSource,
        settings, style, *messageBoxManager, *contentDialogManager, *friendList,
        *groupList);
    connect(friendForm, &ChatForm::updateFriendActivity, this, &Widget::updateFriendActivity);
    connect(chatHistory.get(), &ChatHistory::entryGone, this,
            [this, friendPk](const QDateTime& time) { settleFriendActivity(friendPk, time); });
    // KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages here.
    const QString friendEntry = AirSource::friendEntryId(friendPk);
    chatHistory->setBadgeBook(
        badgeBook, [] { return ToxPk(); },
        [this, friendEntry](qint64 timeMs) {
            return airSource && airSource->unreadAt(friendEntry, timeMs);
        });
    friendForm->setBadges(badgeBook, friendPk.toString());
    // KHANDAQ (task 31, docs/AUTO-DELETE.md): the ends of the messages of this chat, and the end of
    // a text of ours right before each send of it, on the same connection (section 6, rule 2).
    chatHistory->setAutoDelete(autoDelete);
    // KHANDAQ (17.12.2026, CNT-12): Clear history and Delete of the chat take its files that go.
    chatHistory->setFilesGo(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);
    if (autoDelete) {
        friendMessageDispatcher->setBeforeSend([this, friendPk](const Message& message) {
            const Air::AutoDelete::Message ours = ChatHistory::autoDeleteMessage(
                friendPk.toString(), core->getSelfPublicKey(), core->getSelfPublicKey(),
                Air::AutoDelete::kindText, message.timestamp.toMSecsSinceEpoch(), message.wireId);
            const QByteArray packet = autoDelete->endBefore(ours);
            const Friend* const f = friendList->findFriend(friendPk);
            if (!packet.isEmpty() && f) {
                core->sendFriendLosslessPacket(f->getId(), packet);
            }
        });
    }
    // KHANDAQ (0.2.57): the form coming into view may start the reading (eventFilter).
    friendForm->installEventFilter(this);

    friendMessageDispatchers[friendPk] = friendMessageDispatcher;
    // KHANDAQ (NOT-03, docs/WAKE.md W1): what a wake of their phone depends on, and the words of a
    // wait that say it goes.
    if (wakeService) {
        WakeService* const wakes = wakeService;
        connect(friendMessageDispatcher.get(), &FriendMessageDispatcher::messageWaits, wakes,
                &WakeService::poke);
        connect(newfriend, &Friend::onlineOfflineChanged, wakes, [wakes] { wakes->poke(); });
        connect(friendForm, &ChatForm::callWaitChanged, wakes, &WakeService::poke);
        connect(friendForm, &ChatForm::reactionAdded, this,
                [this, friendPk](const QByteArray& anchor, const QString& emoji, const QString& kind,
                                 const QString& words) { wakeForReaction(friendPk, anchor, emoji, kind, words); });
        connect(friendForm, &ChatForm::callPlaced, this, [this, friendPk] { wakeForCall(friendPk); });
    }
    friendForm->setCanWakePhone([this, friendPk] { return canWakePhone(friendPk); });
    friendChatLogs[friendPk] = chatHistory;
    friendChatrooms[friendPk] = chatroom;
    friendWidgets[friendPk] = widget;
    chatForms[friendPk] = friendForm;
    // KHANDAQ (task 18, D4b): its call, rung or on, is carried by the lock screen while the window is locked.
    connect(friendForm->callBandOfChat(), &AirCallBand::changed, this, &Widget::followCall);
    airSource->watchFriend(*newfriend, chatHistory);
    friendForm->setAir(airSource, airLocal);
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 9): the row, the head and the menu's line.
    friendForm->setAutoDelete(autoDelete);
    // KHANDAQ (wave 1, 30.11.2026): Forward of its messages chooses the chat they go to.
    connect(friendForm, &GenericChatForm::forwardRequested, this,
            [this, friendForm](const QVector<Air::ForwardItem>& items, bool withFiles,
                               const QString& privateOf) {
                forwardMessages(friendForm, items, withFiles, privateOf);
            });
    // Queued: the dossier that asks lives in the form that the removal deletes.
    connect(
        friendForm, &ChatForm::removeFriendRequested, this,
        [this](const ToxPk& friendPk_) { removeConfirmedFriend(friendPk_); }, Qt::QueuedConnection);
    connect(
        friendForm, &ChatForm::blockFriendRequested, this,
        [this](const ToxPk& friendPk_) { blockFriend(friendPk_); }, Qt::QueuedConnection);

    const auto activityTime = settings.getFriendActivity(friendPk);
    const auto chatTime = friendForm->getLatestTime();
    if (chatTime > activityTime && chatTime.isValid()) {
        settings.setFriendActivity(friendPk, chatTime);
    }

    chatListWidget->addFriendWidget(widget);


    auto notifyReceivedCallback = [this, friendPk](const ToxPk& author, const Message& message) {
        std::ignore = author;
        // The words the transcript shows: a reply without its markup, a form this version cannot
        // read in a sentence.
        QString words = AirStrings::messageWords(message.content);
        // KHANDAQ (30.11.2026): the caption of an album that alerted already alerts nobody; one
        // that comes first alerts for the album, its words on the next line.
        const Air::Album::AlertGate::Verdict album =
            albumAlerts.personText(friendPk.toString(), friendPk.toString(), message.wireId, words,
                                   QDateTime::currentMSecsSinceEpoch());
        if (!album.alerts) {
            return;
        }
        // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): the line of a forwarded file
        // alerts nobody once its file alerted, nor does a file whose line came first.
        if (!lineAlerts.personText(friendPk.toString(), friendPk.toString(), message.wireId,
                                   QDateTime::currentMSecsSinceEpoch())) {
            return;
        }
        if (album.album) {
            words = AirStrings::albumAlertText(album.count, album.videos) + QLatin1Char('\n')
                    + words;
        }
        // KHANDAQ (task 31): the entry the alert speaks of, which it goes with (friendEntryGone).
        alertedEntry = Air::textEntryKey(friendPk.toString(), friendPk.toString(),
                                         message.timestamp.toMSecsSinceEpoch());
        newFriendMessageAlert(friendPk, words, Air::Sounds::Kind::Message, friendTextQueued);
    };

    auto notifyReceivedConnection =
        connect(friendMessageDispatcher.get(), &IMessageDispatcher::messageReceived,
                notifyReceivedCallback);

    friendAlertConnections.insert(friendPk, notifyReceivedConnection);
    // KHANDAQ (0.2.57): a message that comes while the person reads the chat is seen at once
    // (after ChatHistory took it, which it hooked up first), and the read receipt owed them goes
    // when they come online.
    connect(friendMessageDispatcher.get(), &IMessageDispatcher::messageReceived, this,
            [this, friendPk] { reportSeen(friendPk); });
    connect(newfriend, &Friend::onlineOfflineChanged, this, [this](const ToxPk& onlinePk, bool online) {
        if (online && seenReceipts) {
            seenReceipts->friendOnline(onlinePk);
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 5.1, rule 6): the timer held goes again.
        if (autoDelete) {
            if (online) {
                autoDelete->friendOnline(onlinePk.toString());
            } else {
                autoDelete->friendOffline(onlinePk.toString());
            }
        }
    });
    connect(newfriend, &Friend::aliasChanged, this, &Widget::onFriendAliasChanged);
    connect(newfriend, &Friend::displayedNameChanged, this, &Widget::onFriendDisplayedNameChanged);
    connect(newfriend, &Friend::statusChanged, this, &Widget::onFriendStatusChanged);
    // KHANDAQ (names, 30.11.2026): an alias may be a name another contact shows (§5.5).
    friendList->markSharedNames();

    connect(friendForm, &ChatForm::incomingNotification, this, &Widget::incomingNotification);
    connect(friendForm, &ChatForm::outgoingNotification, this,
            [this, friendPk] { outgoingNotification(friendPk); });
    connect(friendForm, &ChatForm::stopNotification, this,
            [this, friendPk] { onStopNotification(friendPk); });
    connect(friendForm, &ChatForm::callConnectedNotification, this, &Widget::onCallConnected);
    connect(friendForm, &ChatForm::endCallNotification, this, &Widget::onCallEnd);
    connect(friendForm, &ChatForm::rejectCall, this, &Widget::onRejectCall);
    connect(friendForm, &GenericChatForm::sentByPerson, this, &Widget::onSentByPerson);

    connect(widget, &FriendWidget::newWindowOpened, this, &Widget::openNewDialog);
    connect(widget, &FriendWidget::chatroomWidgetClicked, this, &Widget::onChatroomWidgetClicked);
    connect(widget, &FriendWidget::chatroomWidgetClicked, friendForm, &ChatForm::focusInput);
    connect(widget, &FriendWidget::copyFriendIdToClipboard, this, &Widget::copyFriendIdToClipboard);
    connect(widget, &FriendWidget::newGroupRequested, this,
            [this](const ToxPk& contactPk) { openNewGroup(contactPk.toString()); });
    connect(widget, &FriendWidget::groupInviteRequested, this,
            [this, newfriend](Group* group) { inviteToGroup(*group, *newfriend); });
    connect(widget, &FriendWidget::renameRequested, friendForm, [friendForm](FriendWidget* row) {
        // The chat opens, its input taking the focus, and then the name takes it for the edit.
        emit row->chatroomWidgetClicked(row);
        friendForm->beginRename();
    });
    // KHANDAQ (task 19A, 03.12.2026): Show details opens the chat with its dossier unfolded.
    connect(widget, &FriendWidget::detailsRequested, friendForm, [friendForm](FriendWidget* row) {
        emit row->chatroomWidgetClicked(row);
        friendForm->showDossier();
    });
    // KHANDAQ (task 16, stage 3, part 2): Wallpaper opens the chat with its Wallpaper page over it.
    connect(widget, &FriendWidget::wallpaperRequested, friendForm, [friendForm](FriendWidget* row) {
        emit row->chatroomWidgetClicked(row);
        friendForm->openWallpaper();
    });
    connect(widget, &FriendWidget::contextMenuCalled, widget, &FriendWidget::onContextMenuCalled);
    connect(widget, SIGNAL(removeFriend(const ToxPk&)), this, SLOT(removeFriend(const ToxPk&)));

    connect(&profile, &Profile::friendAvatarSet, widget, &FriendWidget::onAvatarSet);
    connect(&profile, &Profile::friendAvatarRemoved, widget, &FriendWidget::onAvatarRemoved);

    // Try to get the avatar from the cache
    QPixmap avatar = profile.loadAvatar(friendPk);
    if (!avatar.isNull()) {
        friendForm->onAvatarChanged(friendPk, avatar);
        widget->onAvatarSet(friendPk, avatar);
    }

    const QString username = core->getFriendUsername(friendId);
    if (!username.isEmpty()) {
        onFriendUsernameChanged(friendId, username);
    } else if (airLocal) {
        // KHANDAQ (26.11.2026): a member of a group who became a contact goes by their name in the
        // group until their own name comes.
        // KHANDAQ (SEC-08): from the claim too, which is all there is until their yes.
        const Air::LocalStore::MemberContact member = airLocal->memberRecordOfContact(friendPk);
        const QString memberName = Names::keptCleanName(member.memberName, member.memberKey);
        if (!memberName.isEmpty()) {
            newfriend->setName(memberName);
        }
    }
}

void Widget::addFriendFailed(const ToxPk& userId, const QString& errorInfo)
{
    // A request from New contact is answered there, in its words (E21).
    if (newContact && newContact->awaitedKey() == userId.toString()) {
        newContact->requestFailed(userId.toString(), errorInfo);
        return;
    }
    // KHANDAQ (links, task 11): so is one from the card of a link, Add or Accept.
    if (linkCard && linkCard->awaitedKey() == userId.toString()) {
        if (airLocal && airLocal->hasRequest(userId)) {
            airSource->setRequestHidden(userId.toString(), false);
        }
        linkCard->requestFailed(userId.toString());
        return;
    }
    using AirStrings::Text;
    // Accept on a request card: the card comes back and the window says it did not work.
    if (airLocal && airLocal->hasRequest(userId)) {
        airSource->setRequestHidden(userId.toString(), false);
        AirDialog::notice(this, AirStrings::text(Text::ErrorAddContactTitle),
                          AirStrings::text(Text::RequestAcceptFailed));
        return;
    }
    // A request from elsewhere (a tox: link, a member of a group, a list of IDs) is answered over
    // the window, the operation as the title and Tox's reason under it.
    AirDialog::notice(this, AirStrings::text(Text::ErrorAddContactTitle),
                      errorInfo.isEmpty() ? AirStrings::text(Text::TryAgain) : errorInfo);
}

void Widget::onCoreFriendStatusChanged(int friendId, Status::Status status)
{
    const auto& friendPk = friendList->id2Key(friendId);
    Friend* f = friendList->findFriend(friendPk);
    if (!f) {
        return;
    }

    auto const oldStatus = f->getStatus();
    f->setStatus(status);
    auto const newStatus = f->getStatus();

    auto const startedNegotiating = (newStatus == Status::Status::Negotiating && oldStatus != newStatus);
    if (startedNegotiating) {
        // KHANDAQ (sounds, 29.11.2026): what they queued for us comes now (Air::Sounds::waitedInQueue).
        friendConnectedAtMs.insert(friendPk, QDateTime::currentMSecsSinceEpoch());
        constexpr auto negotiationTimeoutMs = 1000;
        auto negotiateTimer = std::unique_ptr<QTimer>(new QTimer);
        negotiateTimer->setSingleShot(true);
        negotiateTimer->setInterval(negotiationTimeoutMs);
        connect(negotiateTimer.get(), &QTimer::timeout, f, &Friend::onNegotiationComplete);
        negotiateTimer->start();
        negotiateTimers[friendPk] = std::move(negotiateTimer);
    }

    // Any widget behavior will be triggered based off of the status
    // transformations done by the Friend class
}

void Widget::onFriendStatusChanged(const ToxPk& friendPk, Status::Status status)
{
    FriendWidget* widget = friendWidgets[friendPk];

    if (Status::isOnline(status)) {
        chatListWidget->moveWidget(widget, Status::Status::Online);
    } else {
        chatListWidget->moveWidget(widget, Status::Status::Offline);
    }

    widget->updateStatusLight();
    if (widget->isActive()) {
        setWindowTitle(widget->getTitle());
    }

    contentDialogManager->updateFriendStatus(friendPk);
    // New group says who is online now.
    if (newGroup) {
        newGroup->refreshCandidates();
    }
    if (Status::isOnline(status)) {
        QTimer::singleShot(outgoingInviteAfterOnlineMs, this, &Widget::sendOutgoingInvites);
        // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): the claims of the contact
        // are asked about, once a connection.
        askMemberClaims(friendPk);
    } else {
        const QString prefix = friendPk.toString() + QLatin1Char(':');
        for (auto it = memberQuestionsAsked.begin(); it != memberQuestionsAsked.end();) {
            it = it->startsWith(prefix) ? memberQuestionsAsked.erase(it) : std::next(it);
        }
    }
}

void Widget::sendOutgoingInvites()
{
    if (!airLocal || !core) {
        return;
    }
    airLocal->pruneOutgoingInvites();
    for (const Air::LocalStore::OutgoingInvite& invite : airLocal->outgoingInvites()) {
        const Friend* const frnd = friendList->findFriend(ToxPk(invite.friendKey));
        const Group* const group =
            groupList->findGroup(GroupId(QByteArray::fromHex(invite.groupKey.toLatin1())));
        // A contact removed or a group left takes its invitations along (AirLocal::forget,
        // forgetGroup); one not in the lists yet, or offline, waits.
        if (!frnd || !group || !Status::isOnline(frnd->getStatus())) {
            continue;
        }
        // KHANDAQ (29.11.2026, inbox #70): one in the group by now needs it no more.
        const QSharedPointer<GroupChatForm> form = groupChatForms.value(group->getPersistentId());
        if (form && form->isInGroup(frnd->getPublicKey())) {
            airLocal->dropOutgoingInvite(invite.friendKey, invite.groupKey);
            continue;
        }
        switch (core->inviteToGroup(frnd->getId(), static_cast<int>(group->getId()))) {
        case Core::GroupInviteResult::Sent:
            qInfo() << "A group invitation kept for an offline contact went";
            airLocal->dropOutgoingInvite(invite.friendKey, invite.groupKey);
            break;
        case Core::GroupInviteResult::Later:
            break;
        case Core::GroupInviteResult::Refused:
            airLocal->dropOutgoingInvite(invite.friendKey, invite.groupKey);
            break;
        }
    }
}

void Widget::onFriendStatusMessageChanged(int friendId, const QString& message)
{
    const auto& friendPk = friendList->id2Key(friendId);
    Friend* f = friendList->findFriend(friendPk);
    if (!f) {
        return;
    }

    QString str = message;
    str.replace('\n', ' ').remove('\r').remove(QChar('\0'));
    f->setStatusMessage(str);

    friendWidgets[friendPk]->setStatusMsg(str);
    chatForms[friendPk]->setStatusMessage(str);
}

void Widget::onFriendDisplayedNameChanged(const QString& displayed)
{
    Friend* f = qobject_cast<Friend*>(sender());
    const auto& friendPk = f->getPublicKey();
    // KHANDAQ (names, 30.11.2026): the name may now be another contact's, or no longer (§5.5);
    // a contact whose suffix comes or goes is told here again, with the same names.
    friendList->markSharedNames();
    for (Group* g : groupList->getAllGroups()) {
        if (g->getPeerList().contains(friendPk)) {
            g->updateUsername(friendPk, displayed);
        }
    }

    FriendWidget* friendWidget = friendWidgets[f->getPublicKey()];
    // setWindowTitle adds the name of the app; adding it here too gave "X - Khandaq - Khandaq".
    if (friendWidget->isActive()) {
        setWindowTitle(displayed);
    }

    chatListWidget->itemsChanged();
}

void Widget::onFriendUsernameChanged(int friendId, const QString& username)
{
    const auto& friendPk = friendList->id2Key(friendId);
    Friend* f = friendList->findFriend(friendPk);
    if (!f) {
        return;
    }

    // KHANDAQ (names, 30.11.2026): the name as it came; the Friend shows it cleaned (NAMES.md
    // §5.4). The line breaks, returns and zero bytes taken out here were a part of what a name
    // must not show, and the rest of it reached every view.
    QString name = username;
    // KHANDAQ (26.11.2026): no name of their own yet: a member of a group keeps their name there.
    if (Names::keptNameIsNone(name, friendPk.toString()) && airLocal) {
        const Air::LocalStore::MemberContact member = airLocal->memberRecordOfContact(friendPk);
        const QString memberName = Names::keptCleanName(member.memberName, member.memberKey);
        if (!memberName.isEmpty()) {
            name = memberName;
        }
    }
    f->setName(name);
}

void Widget::onFriendAliasChanged(const ToxPk& friendId, const QString& alias)
{
    settings.setFriendAlias(friendId, alias);
    settings.savePersonal();
}

void Widget::onChatroomWidgetClicked(GenericChatroomWidget* widget)
{
    openDialog(widget, /* newWindow = */ false);
}

void Widget::openNewDialog(GenericChatroomWidget* widget)
{
    openDialog(widget, /* newWindow = */ true);
}

void Widget::openDialog(GenericChatroomWidget* widget, bool newWindow)
{
    const Friend* frnd = widget->getFriend();
    const Group* group = widget->getGroup();
    // KHANDAQ (beta ideas 2026-11-20): what came while the conversation was not in front, taken
    // before its flag goes down: it opens on the first of that, under "Unread messages".
    int unread = 0;
    QDateTime unreadSince;
    if (airSource) {
        const QString entryId = frnd ? AirSource::friendEntryId(frnd->getPublicKey())
                                     : AirSource::groupEntryId(group->getPersistentId());
        unread = airSource->takeUnread(entryId, widget->getChat()->getEventFlag(), &unreadSince);
    }
    widget->resetEventFlags();
    widget->updateStatusLight();

    GenericChatForm* form;
    bool chatFormIsSet;
    bool wasShown;
    if (frnd) {
        form = chatForms[frnd->getPublicKey()];
        wasShown = form->isVisible();
        contentDialogManager->focusChat(frnd->getPersistentId());
        chatFormIsSet = contentDialogManager->chatWidgetExists(frnd->getPersistentId());
    } else {
        form = groupChatForms[group->getPersistentId()].data();
        // A group's form lives as long as the group. The check keeps GCC's -Wnull-dereference, an
        // error in the Windows build, from seeing QPointer::data() give null right before the read.
        if (!form) {
            return;
        }
        wasShown = form->isVisible();
        contentDialogManager->focusChat(group->getPersistentId());
        chatFormIsSet = contentDialogManager->chatWidgetExists(group->getPersistentId());
    }

    if ((chatFormIsSet || form->isVisible()) && !newWindow) {
        // Its window brought it to the front.
        if (!wasShown) {
            markUnreadOrBadge(form, unread, unreadSince);
        }
        return;
    }

    if (settings.getSeparateWindow() || newWindow) {
        ContentDialog* dialog = nullptr;

        if (!settings.getDontGroupWindows() && !newWindow) {
            dialog = contentDialogManager->current();
        }

        if (dialog == nullptr) {
            dialog = createContentDialog();
        }

        dialog->show();

        if (frnd) {
            addFriendDialog(frnd, dialog);
        } else {
            addGroupDialog(group, dialog);
        }

        dialog->raise();
        dialog->activateWindow();
    } else {
        hideMainForms(widget);
        if (frnd) {
            chatForms[frnd->getPublicKey()]->show(contentLayout);
        } else {
            groupChatForms[group->getPersistentId()]->show(contentLayout);
        }
        widget->setAsActiveChatroom();
        setWindowTitle(widget->getTitle());
    }
    if (!wasShown) {
        markUnreadOrBadge(form, unread, unreadSince);
    }
}

void Widget::markUnreadOrBadge(GenericChatForm* form, int unread, const QDateTime& since)
{
    form->markUnread(unread, since);
    // KHANDAQ (task 19 B, 03.12.2026): with nothing unread, at the first unread mention, or else at
    // the first message with new reactions; the buttons in the chat lead on (§4). KHANDAQ (inbox
    // #123): or else where it was left (DESIGN-resume-position.md section 4).
    if (unread <= 0 && !form->showFirstBadge()) {
        form->restoreReadingPlace();
    }
}

void Widget::onFriendMessageReceived(uint32_t friendnumber, const QString& message, bool isAction,
                                     const QByteArray& msgV3Id, quint32 msgV3Time)
{
    // KHANDAQ (sounds, 29.11.2026): a text that waited in their queue while we were apart comes
    // without a sound (docs/SOUNDS.md, rule 1), and counts and notifies as any other.
    const bool waited = Air::Sounds::waitedInQueue(static_cast<qint64>(msgV3Time) * 1000,
                                                   friendConnectedAtMs.value(friendList->id2Key(friendnumber), 0),
                                                   QDateTime::currentMSecsSinceEpoch());
    // KHANDAQ (MED-07): behind an offer that came before it and is still read (dispatchFile), in the order they came.
    if (fileOffers && !fileOffers->idle()) {
        fileOffers->then([this, friendnumber, message, isAction, msgV3Id, msgV3Time, waited] {
            takeFriendMessage(friendnumber, message, isAction, msgV3Id, msgV3Time, waited);
        });
        return;
    }
    takeFriendMessage(friendnumber, message, isAction, msgV3Id, msgV3Time, waited);
}

void Widget::takeFriendMessage(uint32_t friendnumber, const QString& message, bool isAction,
                               const QByteArray& msgV3Id, quint32 msgV3Time, bool waitedInQueue)
{
    const auto& friendId = friendList->id2Key(friendnumber);
    Friend* f = friendList->findFriend(friendId);
    if (!f) {
        return;
    }

    const auto dispatcher = friendMessageDispatchers.value(f->getPublicKey());
    if (!dispatcher) {
        return;
    }
    // KHANDAQ (0.2.57): a phone sends a msgV3 text again until our receipt of it comes
    // (Core::onFriendMessage), so one whose receipt was lost on the way comes twice. The core
    // confirmed it again; the conversation shows it once.
    const auto chatLog = friendChatLogs.value(f->getPublicKey());
    if (chatLog && chatLog->hasIncomingText(f->getPublicKey(), msgV3Id)) {
        qDebug() << "Widget: a msgV3 text came again from friend" << friendnumber;
        return;
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 4): a text that came after its end is
    // never kept, shown, notified or counted; its receipt went with toxcore's.
    if (autoDelete) {
        const qint64 now = QDateTime::currentMSecsSinceEpoch();
        const Air::AutoDelete::Message theirs = ChatHistory::autoDeleteMessage(
            friendId.toString(), core->getSelfPublicKey(), friendId, Air::AutoDelete::kindText, now,
            msgV3Id);
        if (autoDelete->refuses(theirs)) {
            qInfo() << "Widget: a text of friend" << friendnumber << "came after its end; dropped";
            return;
        }
    }
    const QScopedValueRollback<bool> queued(friendTextQueued, waitedInQueue);
    dispatcher->onMessageReceived(isAction, message, msgV3Id, msgV3Time);
}

void Widget::onReceiptReceived(int friendId, ReceiptNum receipt)
{
    const auto& friendKey = friendList->id2Key(friendId);
    Friend* f = friendList->findFriend(friendKey);
    if (!f) {
        return;
    }

    const auto dispatcher = friendMessageDispatchers.value(f->getPublicKey());
    if (dispatcher) {
        dispatcher->onReceiptReceived(receipt);
    }
}

void Widget::onExtendedMessageSupport(uint32_t friendNumber, bool supported)
{
    const auto& friendKey = friendList->id2Key(friendNumber);
    Friend* f = friendList->findFriend(friendKey);
    if (!f) {
        return;
    }

    f->setExtendedMessageSupport(supported);
}

void Widget::onFriendExtMessageReceived(uint32_t friendNumber, const QString& message)
{
    const auto& friendKey = friendList->id2Key(friendNumber);
    const auto dispatcher = friendMessageDispatchers.value(friendKey);
    if (dispatcher) {
        dispatcher->onExtMessageReceived(message);
    }
}

void Widget::onExtReceiptReceived(uint32_t friendNumber, uint64_t receiptId)
{
    const auto& friendKey = friendList->id2Key(friendNumber);
    const auto dispatcher = friendMessageDispatchers.value(friendKey);
    if (dispatcher) {
        dispatcher->onExtReceiptReceived(receiptId);
    }
}

void Widget::addFriendDialog(const Friend* frnd, ContentDialog* dialog)
{
    const ToxPk& friendPk = frnd->getPublicKey();
    ContentDialog* contentDialog = contentDialogManager->getFriendDialog(friendPk);
    bool isSeparate = settings.getSeparateWindow();
    FriendWidget* widget = friendWidgets[friendPk];
    bool isCurrent = activeChatroomWidget == widget;
    if (!contentDialog && !isSeparate && isCurrent) {
        showNoChat();
    }

    auto form = chatForms[friendPk];
    auto chatroom = friendChatrooms[friendPk];
    FriendWidget* friendWidget =
        contentDialogManager->addFriendToDialog(dialog, chatroom, form);

    friendWidget->setStatusMsg(widget->getStatusMsg());

#if (QT_VERSION >= QT_VERSION_CHECK(5, 7, 0))
    auto widgetRemoveFriend = QOverload<const ToxPk&>::of(&Widget::removeFriend);
#else
    auto widgetRemoveFriend = static_cast<void (Widget::*)(const ToxPk&)>(&Widget::removeFriend);
#endif
    connect(friendWidget, &FriendWidget::removeFriend, this, widgetRemoveFriend);
    connect(friendWidget, &FriendWidget::middleMouseClicked, dialog,
            [=]() { dialog->removeFriend(friendPk); });
    connect(friendWidget, &FriendWidget::copyFriendIdToClipboard, this,
            &Widget::copyFriendIdToClipboard);
    connect(friendWidget, &FriendWidget::newWindowOpened, this, &Widget::openNewDialog);

    // Signal transmission from the created `friendWidget` (which shown in
    // ContentDialog) to the `widget` (which shown in main widget)
    // FIXME: emit should be removed
    connect(friendWidget, &FriendWidget::contextMenuCalled, widget,
            [=](QContextMenuEvent* event) { emit widget->contextMenuCalled(event); });

    connect(friendWidget, &FriendWidget::chatroomWidgetClicked, [=](GenericChatroomWidget* w) {
        std::ignore = w;
        emit widget->chatroomWidgetClicked(widget);
    });
    connect(friendWidget, &FriendWidget::newWindowOpened, [=](GenericChatroomWidget* w) {
        std::ignore = w;
        emit widget->newWindowOpened(widget);
    });
    // FIXME: emit should be removed
    emit widget->chatroomWidgetClicked(widget);

    connect(&profile, &Profile::friendAvatarSet, friendWidget, &FriendWidget::onAvatarSet);
    connect(&profile, &Profile::friendAvatarRemoved, friendWidget, &FriendWidget::onAvatarRemoved);

    QPixmap avatar = profile.loadAvatar(frnd->getPublicKey());
    if (!avatar.isNull()) {
        friendWidget->onAvatarSet(frnd->getPublicKey(), avatar);
    }
}

void Widget::addGroupDialog(const Group* group, ContentDialog* dialog)
{
    const GroupId& groupId = group->getPersistentId();
    ContentDialog* groupDialog = contentDialogManager->getGroupDialog(groupId);
    bool separated = settings.getSeparateWindow();
    GroupWidget* widget = groupWidgets[groupId];
    bool isCurrentWindow = activeChatroomWidget == widget;
    if (!groupDialog && !separated && isCurrentWindow) {
        showNoChat();
    }

    auto chatForm = groupChatForms[groupId].data();
    auto chatroom = groupChatrooms[groupId];
    auto groupWidget =
        contentDialogManager->addGroupToDialog(dialog, chatroom, chatForm);

#if (QT_VERSION >= QT_VERSION_CHECK(5, 7, 0))
    auto removeGroup = QOverload<const GroupId&>::of(&Widget::removeGroup);
#else
    auto removeGroup = static_cast<void (Widget::*)(const GroupId&)>(&Widget::removeGroup);
#endif
    connect(groupWidget, &GroupWidget::removeGroup, this, removeGroup);
    connect(groupWidget, &GroupWidget::chatroomWidgetClicked, chatForm, &GroupChatForm::focusInput);
    // KHANDAQ (task 16, stage 3, part 2): Wallpaper from the row in the chat window, as from the list.
    connect(groupWidget, &GroupWidget::wallpaperRequested, chatForm,
            [chatForm](GroupWidget*) { chatForm->openWallpaper(); });
    connect(groupWidget, &GroupWidget::detailsRequested, chatForm,
            [chatForm](GroupWidget*) { chatForm->showDossier(); });
    connect(groupWidget, &GroupWidget::middleMouseClicked, dialog,
            [=]() { dialog->removeGroup(groupId); });
    connect(groupWidget, &GroupWidget::chatroomWidgetClicked, chatForm, &ChatForm::focusInput);
    connect(groupWidget, &GroupWidget::newWindowOpened, this, &Widget::openNewDialog);
    // A contact dropped on the row in the chat window is invited as on the row it stands for.
    connect(groupWidget, &GroupWidget::inviteRequested, widget, &GroupWidget::inviteRequested);

    // Signal transmission from the created `groupWidget` (which shown in
    // ContentDialog) to the `widget` (which shown in main widget)
    // FIXME: emit should be removed
    connect(groupWidget, &GroupWidget::chatroomWidgetClicked, [=](GenericChatroomWidget* w) {
        std::ignore = w;
        emit widget->chatroomWidgetClicked(widget);
    });

    connect(groupWidget, &GroupWidget::newWindowOpened, [=](GenericChatroomWidget* w) {
        std::ignore = w;
        emit widget->newWindowOpened(widget);
    });

    // FIXME: emit should be removed
    emit widget->chatroomWidgetClicked(widget);
}

bool Widget::newFriendMessageAlert(const ToxPk& friendId, const QString& text,
                                   Air::Sounds::Kind kind, bool backlog, QString filename,
                                   size_t filesize)
{
    bool hasActive;
    QWidget* currentWindow;
    ContentDialog* contentDialog = contentDialogManager->getFriendDialog(friendId);
    Friend* f = friendList->findFriend(friendId);

    if (contentDialog != nullptr) {
        currentWindow = contentDialog->window();
        hasActive = contentDialogManager->isChatActive(friendId);
    } else {
        if (settings.getSeparateWindow() && settings.getShowWindow()) {
            if (settings.getDontGroupWindows()) {
                contentDialog = createContentDialog();
            } else {
                contentDialog = contentDialogManager->current();
                if (!contentDialog) {
                    contentDialog = createContentDialog();
                }
            }

            addFriendDialog(f, contentDialog);
            currentWindow = contentDialog->window();
            hasActive = contentDialogManager->isChatActive(friendId);
        } else {
            currentWindow = window();
            FriendWidget* widget = friendWidgets[friendId];
            hasActive = widget == activeChatroomWidget;
        }
    }

    // Muted, for good or for a time (docs/SOUNDS.md, rule 11): the message still counts as
    // unread, without a sound, a notification or an alert.
    Air::Sounds::Facts arrival = arrivalOf(kind);
    arrival.backlog = backlog;
    arrival.mutedUntil = airLocal ? airLocal->mutedUntil(friendId) : 0;
    arrival.chatSound = airLocal ? airLocal->chatSound(friendId) : QString();
    bool shows = false;
    if (newMessageAlert(currentWindow, hasActive, arrival, true, &shows)) {
        FriendWidget* widget = friendWidgets[friendId];
        f->setEventFlag(true);
        airSource->noteUnread(AirSource::friendEntryId(friendId));
        widget->updateStatusLight();
        ui->friendList->trackWidget(settings, style, widget);
        if (shows) {
            const bool call = kind == Air::Sounds::Kind::Call;
            // With the app in front the band says it in the window; behind, the system does.
            // KHANDAQ (task 31): what spoke of the entry, to take back when it goes (friendEntryGone).
            const QString entry = call ? QString() : alertedEntry;
            if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
                showFriendBand(front, *f, text, filename,
                               call                 ? Air::Notify::Event::Call
                               : filename.isEmpty() ? Air::Notify::Event::Message
                                                    : Air::Notify::Event::File);
                alertedBand = AirBanner::current(front);
                bandEntry = entry;
            } else {
                auto notificationData =
                    call ? notificationGenerator->callNotification(f)
                    : filename.isEmpty()
                        ? notificationGenerator->friendMessageNotification(f, text)
                        : notificationGenerator->fileTransferNotification(f, filename, filesize);
                showSystemNotification(notificationData, [this, friendId] {
                    openAirEntry(AirSource::friendEntryId(friendId));
                });
                notifiedEntry = entry;
            }
        }

        if (contentDialog == nullptr) {
            if (hasActive) {
                setWindowTitle(widget->getTitle());
            }
        } else {
            contentDialogManager->updateFriendStatus(friendId);
        }

        return true;
    }

    return false;
}

bool Widget::albumAlertWords(const GroupId& groupId, const ToxPk& authorPk, QString* words)
{
    const AlbumFileShown shown = albumFileShown;
    if (shown.fileId.isEmpty() || shown.groupId != groupId || shown.sender != authorPk
        || shown.words != *words) {
        return true;
    }
    albumFileShown = AlbumFileShown();
    const Air::Album::AlertGate::Verdict album =
        albumAlerts.file(groupId.toString(), authorPk.toString(), shown.fileId,
                         QDateTime::currentMSecsSinceEpoch());
    if (album.album) {
        *words = AirStrings::albumAlertText(album.count, album.videos);
    }
    return album.alerts;
}

bool Widget::newGroupMessageAlert(const GroupId& groupId, const ToxPk& authorPk,
                                  const QString& message_, bool notify, bool backlog,
                                  bool mentioned, bool file, const QString& entry)
{
    // KHANDAQ (30.11.2026): the item of an album whose entry was just made alerts for its album,
    // or not at all (albumFileShown).
    QString message = message_;
    if (!albumAlertWords(groupId, authorPk, &message)) {
        return false;
    }
    bool hasActive;
    QWidget* currentWindow;
    ContentDialog* contentDialog = contentDialogManager->getGroupDialog(groupId);
    Group* g = groupList->findGroup(groupId);
    GroupWidget* widget = groupWidgets[groupId];

    if (contentDialog != nullptr) {
        currentWindow = contentDialog->window();
        hasActive = contentDialogManager->isChatActive(groupId);
    } else {
        currentWindow = window();
        hasActive = widget == activeChatroomWidget;
    }

    // KHANDAQ (sounds, 29.11.2026): ours, under the key of the profile or of the group, makes no
    // sound, nor does what the history sync brought.
    Air::Sounds::Facts arrival = arrivalOf(Air::Sounds::Kind::Message);
    arrival.own = authorPk == core->getSelfPublicKey()
                  || authorPk == core->getGroupSelfPublicKey(static_cast<int>(g->getId()));
    arrival.backlog = backlog;
    // Muted in the group dossier or its menus, or on the author's row there, for good or for a
    // time: the message still counts as unread, without a sound, an alert or a notification,
    // unless it mentions us outside Khandaq Community (docs/SOUNDS.md, rule 11).
    if (airLocal) {
        arrival.mutedUntil = std::max(airLocal->mutedUntil(ToxPk(groupId.getByteArray())),
                                      airLocal->mutedUntil(authorPk));
        arrival.chatSound = airLocal->chatSound(ToxPk(groupId.getByteArray()));
    }
    arrival.mentioned = mentioned;
    arrival.community = Air::Community::isCommunity(groupId.getByteArray());
    bool shows = false;
    if (!newMessageAlert(currentWindow, hasActive, arrival, notify, &shows)) {
        return false;
    }

    g->setEventFlag(true);
    airSource->noteUnread(AirSource::groupEntryId(groupId));
    widget->updateStatusLight();
    // A message that only counts (no mention while Only when someone mentions you is on) makes no
    // notification either, as it makes no sound.
    if (shows) {
        // KHANDAQ (task 31): what spoke of the entry, to take back when it goes (groupEntryGone).
        if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
            showGroupBand(front, *g, authorPk, message,
                          file ? Air::Notify::Event::GroupFile : Air::Notify::Event::GroupMessage);
            alertedBand = AirBanner::current(front);
            bandEntry = entry;
        } else {
            auto notificationData =
                notificationGenerator->groupMessageNotification(g, authorPk, message, file);
            showSystemNotification(notificationData, [this, groupId] {
                openAirEntry(AirSource::groupEntryId(groupId));
            });
            notifiedEntry = entry;
        }
    }

    if (contentDialog == nullptr) {
        if (hasActive) {
            setWindowTitle(widget->getTitle());
        }
    } else {
        contentDialogManager->updateGroupStatus(groupId);
    }

    return true;
}

bool Widget::friendReactionAlert(const ToxPk& friendPk, const QString& words)
{
    Friend* const f = friendList->findFriend(friendPk);
    // "Mute" in the dossier keeps a reaction as quiet as a message.
    if (f == nullptr || (airLocal && airLocal->isMuted(friendPk))) {
        return false;
    }
    // KHANDAQ (0.2.64): where the chat is shown, as newFriendMessageAlert tells it, but no window
    // of chats is made for a reaction, as none is for a message of a group: the window that shows
    // the chat alerts, else the main window.
    ContentDialog* const contentDialog = contentDialogManager->getFriendDialog(friendPk);
    const FriendWidget* const widget = friendWidgets.value(friendPk);
    QWidget* const currentWindow = contentDialog != nullptr ? contentDialog->window() : window();
    const bool hasActive = contentDialog != nullptr
                               ? contentDialogManager->isChatActive(friendPk)
                               : widget != nullptr && widget == activeChatroomWidget;
    // KHANDAQ (sounds, 29.11.2026): without a sound (docs/SOUNDS.md, rule 1).
    if (!newMessageAlert(currentWindow, hasActive, arrivalOf(Air::Sounds::Kind::Reaction))) {
        return false;
    }
    if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
        showFriendBand(front, *f, words, QString(), Air::Notify::Event::Reaction);
    } else {
        showSystemNotification(notificationGenerator->friendReactionNotification(f, words),
                               [this, friendPk] {
                                   openAirEntry(AirSource::friendEntryId(friendPk));
                               });
    }
    return true;
}

bool Widget::groupReactionAlert(const GroupId& groupId, const ToxPk& reactor, const QString& words)
{
    Group* const g = groupList->findGroup(groupId);
    // "Mute" in the group dossier, or on the row of the member who reacted, as for a message.
    if (g == nullptr
        || (airLocal
            && (airLocal->isMuted(ToxPk(groupId.getByteArray())) || airLocal->isMuted(reactor)))) {
        return false;
    }
    // KHANDAQ (0.2.64): a reaction to a message of ours is meant for us as a mention is, so Only
    // when someone mentions you lets it through as it lets a mention.
    ContentDialog* const contentDialog = contentDialogManager->getGroupDialog(groupId);
    const GroupWidget* const widget = groupWidgets.value(groupId);
    QWidget* const currentWindow = contentDialog != nullptr ? contentDialog->window() : window();
    const bool hasActive = contentDialog != nullptr
                               ? contentDialogManager->isChatActive(groupId)
                               : widget != nullptr && widget == activeChatroomWidget;
    if (!newMessageAlert(currentWindow, hasActive, arrivalOf(Air::Sounds::Kind::Reaction))) {
        return false;
    }
    if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
        showGroupBand(front, *g, reactor, words, Air::Notify::Event::GroupReaction);
    } else {
        showSystemNotification(notificationGenerator->groupReactionNotification(g, reactor, words),
                               [this, groupId] {
                                   openAirEntry(AirSource::groupEntryId(groupId));
                               });
    }
    return true;
}

bool Widget::hidesMember(const ToxPk& member) const
{
    return !member.isEmpty() && settings.getHiddenMembers().contains(member.toString());
}

bool Widget::groupInFront(const GroupId& groupId) const
{
    ContentDialog* const contentDialog = contentDialogManager->getGroupDialog(groupId);
    const QWidget* const currentWindow =
        contentDialog != nullptr ? contentDialog->window() : window();
    const bool hasActive = contentDialog != nullptr
                               ? contentDialogManager->isChatActive(groupId)
                               : groupWidgets.value(groupId) == activeChatroomWidget;
    return hasActive && !isMinimized() && currentWindow->isActiveWindow() && !isLocked();
}

void Widget::onHiddenMembersChanged(const QStringList& keys)
{
    // Section 3.3 rule 2: hiding marks their unread messages read and takes the marks they made,
    // in every group; showing again makes nothing unread.
    for (const QString& key : keys) {
        if (hiddenMembersKnown.contains(key) || !Air::LocalStore::isPublicKey(key)) {
            continue;
        }
        if (badgeBook) {
            badgeBook->dropActor(Air::LocalStore::hashedKey(key));
        }
        const ToxPk member(key);
        for (auto it = groupChatLogs.cbegin(); it != groupChatLogs.cend(); ++it) {
            const QString entryId = AirSource::groupEntryId(it.key());
            const int unread = airSource ? airSource->unreadCount(entryId) : 0;
            if (unread > 0 && it.value()) {
                airSource->dropUnread(
                    entryId,
                    std::static_pointer_cast<ChatHistory>(it.value())->unreadOf(member, unread));
            }
        }
    }
    hiddenMembersKnown = keys;
    if (core) {
        core->setHiddenGroupMembers(keys);
    }
}

void Widget::showFriendBand(QWidget* front, const Friend& f, const QString& text,
                            const QString& filename, Air::Notify::Event event)
{
    using AirStrings::Text;
    const ToxPk key = f.getPublicKey();
    // The sender, then what they wrote or sent, by the level of the profile (DESIGN-spaces.md 9.2): at No text
    // only that something came, at No sender name the words without who.
    const Air::Notify::Shown shown = Air::Notify::shown(settings.getNotifyLevel(), event, false);
    AirBanner::Content band;
    band.body = bandWords(shown.body, text, filename);
    if (shown.title == Air::Notify::Title::Khandaq) {
        appBand(&band);
    } else {
        band.title = f.getDisplayedName();
        band.tile = AirBanner::Tile::Person;
        band.tileName = f.getDisplayedName();
        band.tone = Air::toneIndex(key.toString());
        band.photo = airSource->avatar(key.toString());
    }
    band.hint = AirStrings::text(Text::BandOpensChat);
    AirBanner::post(front, band, [this, key] { openAirEntry(AirSource::friendEntryId(key)); });
}

void Widget::showGroupBand(QWidget* front, const Group& g, const ToxPk& author,
                           const QString& message, Air::Notify::Event event)
{
    using AirStrings::Text;
    const GroupId groupId = g.getPersistentId();
    const Air::Notify::Shown shown = Air::Notify::shown(settings.getNotifyLevel(), event, false);
    AirBanner::Content band;
    band.body = bandWords(shown.body, message, QString());
    if (shown.title == Air::Notify::Title::Khandaq) {
        appBand(&band);
    } else {
        band.title = g.getDisplayedName();
        if (shown.author) {
            // Who wrote, then the words, as the notification of a group says it.
            const QString name = g.resolveToxPk(author);
            band.body = name.isEmpty() ? message : Names::isolate(name) + QStringLiteral(": ") + message;
        }
        band.tile = Air::Community::isCommunity(groupId.getByteArray()) ? AirBanner::Tile::Community
                                                                        : AirBanner::Tile::Group;
        band.tileName = g.getDisplayedName();
        band.tone = Air::toneIndex(groupId.toString());
    }
    band.hint = AirStrings::text(Text::BandOpensChat);
    AirBanner::post(front, band, [this, groupId] { openAirEntry(AirSource::groupEntryId(groupId)); });
}

void Widget::showRequestBand(QWidget* front, const QString& message)
{
    using AirStrings::Text;
    // "Incoming request" and its words under the dashed tile; the key says nothing to a person. It names nobody,
    // so only No text keeps the words out (DESIGN-spaces.md 9.2).
    AirBanner::Content band;
    band.title = AirStrings::text(Text::RequestTag);
    band.body = settings.getNotifyLevel() == Air::Notify::Level::NoText ? QString() : message;
    band.tile = AirBanner::Tile::Request;
    band.hint = AirStrings::text(Text::BandOpensRequest);
    AirBanner::post(front, band, [this] {
        bringForward(this);
        airController->revealRequests();
    });
}

void Widget::showInviteBand(QWidget* front, const Friend& inviter, const QString& groupName)
{
    using AirStrings::Text;
    // Who invites, then to what. The tap opens Requests rather than the card alone: the
    // invitation may have been answered while the band was up.
    const ToxPk key = inviter.getPublicKey();
    AirBanner::Content band;
    if (settings.getNotifyLevel() == Air::Notify::Level::NoSender) {
        // Neither who invites nor the group's name (DESIGN-spaces.md 9.2); an invitation has no text to hide, so
        // No text shows it whole.
        appBand(&band);
        band.body = AirStrings::text(Text::NotifyInvite);
    } else {
        band.title = inviter.getDisplayedName();
        // The name of the group as it came in the invitation: display-safe (NAMES.md §8).
        const QString shownGroup = Names::sanitizeDisplayText(groupName);
        band.body = shownGroup.isEmpty()
                        ? AirStrings::text(Text::NotifyInvite)
                        : AirStrings::text(Text::NotifyInviteTo).arg(Names::isolate(shownGroup));
        band.tile = AirBanner::Tile::Person;
        band.tileName = inviter.getDisplayedName();
        band.tone = Air::toneIndex(key.toString());
        band.photo = airSource->avatar(key.toString());
    }
    band.hint = AirStrings::text(Text::BandOpensInvite);
    AirBanner::post(front, band, [this] {
        bringForward(this);
        airController->revealRequests();
    });
}

QString Widget::fromDialogType(DialogType type)
{
    switch (type) {
    case DialogType::AddDialog:
        // The form only imports a file of IDs now; one ID goes through New contact.
        return AirStrings::text(AirStrings::Text::NcImport);
    case DialogType::TransferDialog:
        return tr("File transfers", "title of the window");
    case DialogType::SettingDialog:
        return AirStrings::text(AirStrings::Text::Settings);
    case DialogType::ProfileDialog:
        return AirStrings::text(AirStrings::Text::YouPageTitle);
    case DialogType::NotesDialog:
        return AirStrings::text(AirStrings::Text::SavedTitle);
    }

    assert(false);
    return QString();
}

bool Widget::newMessageAlert(QWidget* currentWindow, bool isActive, Air::Sounds::Facts arrival,
                             bool notify, bool* shows)
{
    // KHANDAQ (task 18, D4): behind the lock nothing is in front: it is told as for a window behind (9.2).
    bool inactiveWindow = isMinimized() || !currentWindow->isActiveWindow() || isLocked();

    // KHANDAQ (sounds, 29.11.2026): message_in in the chat in front, the notification sound with
    // the notification anywhere else, or nothing (docs/SOUNDS.md, rules 1 and 3).
    arrival.inFront = !inactiveWindow && isActive;
    // KHANDAQ (task 18, D6): at Off the profile's news makes no notification, nor its sound or alert.
    arrival.notified = notify && settings.getNotifyLevel() != Air::Notify::Level::Off;
    const Air::Sounds::Decision decision = playChatSound(arrival);
    if (shows != nullptr) {
        *shows = decision.show;
    }

    if (arrival.inFront) {
        return false;
    }

    // KHANDAQ (sounds v2, 30.11.2026): a muted chat asks for no attention: the window does not
    // come up, the taskbar does not flash and the tray does not mark it (rule 15).
    if (decision.show) {
        if (settings.getShowWindow()) {
            currentWindow->show();
        }

        // KHANDAQ (task 18, D8; DESIGN-spaces.md 9.3): the taskbar, the dock and the tray tell of the main space only.
        if (settings.getNotify() && inactiveWindow && !space) {
            // A system notification says it already; without one the window asks for attention.
            if (!systemNotificationShows()) {
                QApplication::alert(currentWindow);
            }
            eventFlag = true;
            if (!trayMarkTimer.isActive()) {
                trayMarkTimer.start();
            }
        }
    }

    return true;
}

bool Widget::notificationsOn() const
{
    return settings.getNotify() && settings.getNotifyLevel() != Air::Notify::Level::Off;
}

bool Widget::systemNotificationShows() const
{
#if DESKTOP_NOTIFICATIONS
    return settings.getDesktopNotify();
#else
    return TrayNotify::wanted(settings.getNotify(), settings.getDesktopNotify(), notifier.canShow());
#endif
}

void Widget::showSystemNotification(const NotificationData& notification,
                                    std::function<void()> opens)
{
    if (!notificationsOn()) {
        return;
    }
    // One notification is up at a time, the newest: DesktopNotify replaces the one before it, and
    // the tray says only that one was clicked. A click opens what the newest spoke of.
    notificationOpens = std::move(opens);
    // KHANDAQ (task 31): a message of a person names its entry after this (newFriendMessageAlert).
    notifiedEntry.clear();
    notifier.notifyMessage(notification);
}

void Widget::openNotified()
{
#ifdef Q_OS_WIN
    // The click went to the toast, and Windows lets an app behind it only flash its button in the
    // taskbar: the window the person asked for takes the front.
    QWindowsWindowFunctions::setWindowActivationBehavior(
        QWindowsWindowFunctions::AlwaysActivateWindow);
#endif
    forceShow();
    // Nothing opens behind the start window while it holds this one; behind the lock, once it opens, and only the
    // newest (KHANDAQ task 18, D4; DESIGN-spaces.md 9.2).
    if (!heldByStart && notificationOpens) {
        lockCover->whenOpen(QStringLiteral("notification"), notificationOpens);
    }
#ifdef Q_OS_WIN
    QWindowsWindowFunctions::setWindowActivationBehavior(
        QWindowsWindowFunctions::DefaultActivateWindow);
#endif
}

bool Widget::isFriendChatInFront(const ToxPk& friendPk) const
{
    const ChatForm* const form = chatForms.value(friendPk);
    if (form == nullptr || friendList->findFriend(friendPk) == nullptr) {
        return false;
    }
    // Where the chat is shown, as newFriendMessageAlert tells whether it is active.
    const bool inDialog = contentDialogManager->getFriendDialog(friendPk) != nullptr;
    const bool active = inDialog ? contentDialogManager->isChatActive(friendPk)
                                 : friendWidgets.value(friendPk) == activeChatroomWidget;
    const QWidget* const front = form->window();
    const QWindow* const handle = front->windowHandle();

    Air::ReadingFacts facts;
    facts.appActive = QGuiApplication::applicationState() == Qt::ApplicationActive;
    facts.windowShown = front->isVisible();
    facts.windowMinimized = front->isMinimized();
    facts.windowActive = front->isActiveWindow();
    facts.windowExposed = handle != nullptr && handle->isExposed();
    facts.chatShown = active && form->isVisible();
    return Air::isReadingNow(facts);
}

void Widget::reportSeen(const ToxPk& friendPk)
{
    if (seenReceipts == nullptr || !isFriendChatInFront(friendPk)) {
        return;
    }
    const std::shared_ptr<ChatHistory> chatLog = friendChatLogs.value(friendPk);
    if (chatLog) {
        seenReceipts->seen(friendPk, chatLog->newestIncomingAnchor());
    }
}

void Widget::reportSeenInFront()
{
    const QList<ToxPk> keys = chatForms.keys();
    for (const ToxPk& key : keys) {
        reportSeen(key);
    }
}

void Widget::onFriendRequestReceived(const ToxPk& friendPk, const QString& message)
{
    if (!airLocal) {
        return;
    }
    // KHANDAQ (26.11.2026): a member who accepted our offer over a group asks with its nonce: the
    // offer is taken in one step and they become a contact without asking (the accept over the
    // group, should it come too, only brings their whole ID); that they are the member is theirs to
    // confirm (SEC-08, docs/DESIGN-group-member-proof.md). The second answer to an offer answered already
    // finds the contact there and changes nothing; a nonce of no offer of ours makes an ordinary
    // request, shown without its marker, and so does one from a contact removed since: who they
    // were in the group stays kept (LocalStore::forget), but they are no contact now.
    QByteArray nonce;
    QString words;
    const bool marked = Air::readContactRequestMarker(message, &nonce, &words);
    if (marked) {
        const Air::LocalStore::ContactOffer offer = airLocal->takeContactOffer(nonce);
        if (!offer.isNull()) {
            finishContactOffer(offer.groupKey, offer.memberKey, offer.memberName, friendPk);
            return;
        }
        if (!airLocal->memberOfContact(friendPk).isNull() && friendList->findFriend(friendPk)) {
            return;
        }
    }
    const QString shown = marked ? words : message;
    // A request from a blocked key is dropped as it lands, the way Decline drops one: no card, no
    // badge, no notification, and nothing goes back.
    if (airLocal->isBlocked(friendPk)) {
        return;
    }
    // Nothing is accepted without the person (E12): the request waits as a card, with its words,
    // until Accept or Decline. The same request again (toxcore asks anew after a restart) is not
    // news.
    if (!airLocal->addRequest(friendPk, shown)) {
        return;
    }
    newMessageAlert(window(), isActiveWindow(), arrivalOf(Air::Sounds::Kind::Request), true);
    // A notification of its own kind, as the card is a row of its own (E22).
    if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
        showRequestBand(front, shown);
        return;
    }
    auto notificationData = notificationGenerator->friendRequestNotification(friendPk, shown);
    showSystemNotification(notificationData, [this] { airController->revealRequests(); });
}

void Widget::onFileReceiveRequested(const ToxFile& file)
{
    const ToxPk& friendPk = friendList->id2Key(file.friendId);
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 4; main 14.12.2026, 3c): a file that
    // came after its end is kept with its transfer and goes at the sweep, never notified or counted.
    if (autoDelete) {
        const qint64 now = QDateTime::currentMSecsSinceEpoch();
        const Air::AutoDelete::Message theirs =
            ChatHistory::autoDeleteMessage(friendPk.toString(), core->getSelfPublicKey(), friendPk,
                                           Air::AutoDelete::kindFile, now, file.resumeFileId);
        if (autoDelete->fileCameAfterItsEnd(theirs)) {
            qInfo() << "Widget: a file of friend" << file.friendId
                    << "came after its end; not notified";
            return;
        }
    }
    // KHANDAQ (30.11.2026): one alert per album, which says what it holds.
    const Air::Album::AlertGate::Verdict album =
        albumAlerts.file(friendPk.toString(), friendPk.toString(), file.resumeFileId,
                         QDateTime::currentMSecsSinceEpoch());
    if (!album.alerts) {
        return;
    }
    // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): a forwarded file whose line came
    // first alerts nobody; one that comes first alerts, and its line will not.
    if (!lineAlerts.personFile(friendPk.toString(), friendPk.toString(), file.resumeFileId,
                               QDateTime::currentMSecsSinceEpoch())) {
        return;
    }
    alertedEntry = Air::fileEntryKey(friendPk.toString(), file.resumeFileId);
    if (album.album) {
        newFriendMessageAlert(friendPk, AirStrings::albumAlertText(album.count, album.videos),
                              Air::Sounds::Kind::Message);
        return;
    }
    newFriendMessageAlert(friendPk, {}, Air::Sounds::Kind::Message, false, file.fileName,
                          file.progress.getFileSize());
}

void Widget::updateFriendActivity(const Friend& frnd)
{
    moveFriendActivity(frnd, QDateTime::currentDateTime());
}

void Widget::moveFriendActivity(const Friend& frnd, const QDateTime& time)
{
    const ToxPk& pk = frnd.getPublicKey();
    const auto oldTime = settings.getFriendActivity(pk);
    settings.setFriendActivity(pk, time);
    FriendWidget* widget = friendWidgets[frnd.getPublicKey()];
    chatListWidget->moveWidget(widget, frnd.getStatus());
    chatListWidget->updateActivityTime(oldTime); // update old category widget
    airController->refresh();
}

void Widget::settleFriendActivity(const ToxPk& friendPk, const QDateTime& goneTime)
{
    const Friend* const frnd = friendList->findFriend(friendPk);
    const ChatForm* const form = chatForms.value(friendPk);
    const QDateTime activity = settings.getFriendActivity(friendPk);
    if (!frnd || !form || !activity.isValid() || !goneTime.isValid()) {
        return;
    }
    const QDateTime latest = form->getLatestTime();
    const qint64 activityMs = activity.toMSecsSinceEpoch();
    const qint64 settledMs =
        Air::activityAfterRemoval(activityMs, goneTime.toMSecsSinceEpoch(),
                                  latest.isValid() ? latest.toMSecsSinceEpoch() : 0);
    if (settledMs != activityMs) {
        moveFriendActivity(*frnd, settledMs > 0 ? latest : QDateTime());
    }
}

void Widget::removeFriend(Friend* f, bool fake)
{
    assert(f);
    if (fake) {
        dropFriend(f, true);
        return;
    }
    RemoveChatDialog ask(this, *f);
    ask.exec();

    if (!ask.accepted()) {
        return;
    }
    forgetAndDropFriend(f, ask.removeHistory());
}

/**
 * @brief Remove, once confirmed: what this device keeps of the contact (forgetFriend), the contact
 * (dropFriend), then the files of the conversation when its history went with it.
 * KHANDAQ (16.12.2026): those go by the rule of a group deleted (docs/GROUP-SETTINGS.md section 8,
 * rule 5; Air::ChatFiles::removeGone), read while their rows are there, once their transfers closed
 * with the contact and nothing of the chat shows or plays them.
 */
void Widget::forgetAndDropFriend(Friend* f, bool removeHistory)
{
    History* const history = profile.getHistory();
    const ToxPk gone = f->getPublicKey();
    QVector<History::ChatFile> files;
    if (removeHistory && history) {
        files = history->chatFiles(gone);
    }
    forgetFriend(*f, removeHistory);
    dropFriend(f, false);
    if (history) {
        Air::ChatFiles::removeGone(*history, gone, files,
                                   Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);
    }
}

/**
 * @brief What removing a contact clears on this device besides the contact: the history when asked,
 * the queue and the marks.
 */
void Widget::forgetFriend(const Friend& f, bool removeHistory)
{
    History* const history = profile.getHistory();
    if (removeHistory && history) {
        history->removeChatHistory(f.getPersistentId());
    }
    // KHANDAQ (task 19 B, 03.12.2026): the chat goes, and its marks with it (§2.3).
    if (badgeBook) {
        badgeBook->clear(f.getPersistentId().toString());
    }

    // KHANDAQ (NOT-03): no more wakes for them; the address goes with their settings, and their
    // number may be another friend's next.
    if (wakeService) {
        wakeService->forget(f.getPublicKey().toString());
    }
    wakeLinks.remove(f.getId());
    // Nobody is left to send the queue to. Pending rows of a kept history join the queue again
    // if the person is added back, as they did before the queue was kept apart.
    if (Outbox* const outbox = history ? history->getOutbox() : nullptr) {
        outbox->removeChat(f.getPersistentId());
    }
    // Nothing this computer noted about them (online hours, mute, verification) stays either, nor
    // their place among the favorites. Who they are in the groups they were met in stays, as on
    // iOS and Android, shown again only if the same key is added back (LocalStore::forget).
    if (airLocal) {
        airLocal->forget(f.getPublicKey());
    }
    const QString entryId = AirSource::friendEntryId(f.getPublicKey());
    if (settings.isFavoriteChat(entryId)) {
        settings.setFavoriteChat(entryId, false);
        settings.savePersonal();
    }
    unpinGoneChat(entryId);
}

/**
 * @brief Block from the dossier, already confirmed there: the key goes on the block list first,
 * then the contact and the conversation go the way Remove takes them, without a second question.
 */
void Widget::blockFriend(const ToxPk& friendPk)
{
    if (airLocal) {
        airLocal->block(friendPk);
    }
    // KHANDAQ (task 19 B, 03.12.2026): what the key brought goes, in every chat (§2.1).
    if (badgeBook) {
        badgeBook->dropActor(Air::LocalStore::hashedKey(friendPk.toString()));
    }
    removeConfirmedFriend(friendPk);
}

void Widget::removeConfirmedFriend(const ToxPk& friendPk)
{
    Friend* const f = friendList->findFriend(friendPk);
    if (!f) {
        return;
    }
    forgetAndDropFriend(f, true);
}

void Widget::dropFriend(Friend* f, bool fake)
{
    const ToxPk friendPk = f->getPublicKey();
    // KHANDAQ (sounds, 29.11.2026): a call of theirs that rings rings no more with them.
    ringingCalls.remove(friendPk);
    friendConnectedAtMs.remove(friendPk);
    refreshCallTone();
    auto widget = friendWidgets[friendPk];
    widget->setAsInactiveChatroom();
    if (widget == activeChatroomWidget) {
        activeChatroomWidget = nullptr;
        showNoChat();
    }

    friendAlertConnections.remove(friendPk);

    chatListWidget->removeFriendWidget(widget);

    ContentDialog* lastDialog = contentDialogManager->getFriendDialog(friendPk);
    if (lastDialog != nullptr) {
        lastDialog->removeFriend(friendPk);
    }

    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): the key of their previews and their groups leave the profile's file
    // with them now, not at its next save.
    const bool previewsKept = !fake
                              && (!settings.getFriendPushPreviewKey(friendPk).isEmpty()
                                  || !settings.getFriendGroupPresence(friendPk).isEmpty()
                                  || !settings.getFriendGroupWake(friendPk).isEmpty());
    friendList->removeFriend(friendPk, settings, fake);
    if (previewsKept) {
        settings.saveFriendSettings(friendPk);
    }
    friendList->markSharedNames();
    if (!fake) {
        core->removeFriend(f->getId());
        // aliases aren't supported for non-friend peers in groups, revert to basic username
        for (Group* g : groupList->getAllGroups()) {
            if (g->getPeerList().contains(friendPk)) {
                g->updateUsername(friendPk, f->rawNameForStorage());
            }
        }
    }

    friendWidgets.remove(friendPk);

    auto chatForm = chatForms[friendPk];
    chatForms.remove(friendPk);
    delete chatForm;

    delete f;
    if (contentLayout && contentLayout->mainHead->layout()->isEmpty()) {
        showNoChat();
    }
}

void Widget::removeFriend(const ToxPk& friendId)
{
    removeFriend(friendList->findFriend(friendId), false);
}

void Widget::onDialogShown(GenericChatroomWidget* widget)
{
    widget->resetEventFlags();
    widget->updateStatusLight();
    if (airController) {
        // The conversation's row loses its unread mark with the flag.
        airController->refresh();
    }

    ui->friendList->updateTracking(widget);
    resetIcon();
}

void Widget::onFriendDialogShown(const Friend* f)
{
    const ToxPk friendPk = f->getPublicKey();
    onDialogShown(friendWidgets[friendPk]);
    // KHANDAQ (0.2.57): the window of the chat became the active one (read receipts).
    QTimer::singleShot(0, this, [this, friendPk] { reportSeen(friendPk); });
}

void Widget::onGroupDialogShown(Group* g)
{
    const GroupId& groupId = g->getPersistentId();
    onDialogShown(groupWidgets[groupId]);
}

void Widget::toggleFullscreen()
{
    isTogglingFullscreen_ = true;

    if (isFullScreen()) {
        showNormal();

        if (wasMaximizedBeforeFullscreen_) {
            showMaximized();
        } else if (geometryBeforeFullscreen_.isValid()) {
            setGeometry(geometryBeforeFullscreen_);
        }
    } else {
        wasMaximizedBeforeFullscreen_ = isMaximized();
        geometryBeforeFullscreen_ =
            wasMaximizedBeforeFullscreen_ ? normalGeometry() : geometry();
        showFullScreen();
    }

    isTogglingFullscreen_ = false;
}

void Widget::onUpdateAvailable()
{
    ui->settingsButton->setProperty("update-available", true);
    ui->settingsButton->style()->unpolish(ui->settingsButton);
    ui->settingsButton->style()->polish(ui->settingsButton);
}

ContentDialog* Widget::createContentDialog() const
{
    ContentDialog* contentDialog = new ContentDialog(*core, settings, style,
        *messageBoxManager, *friendList, *groupList, profile);

    registerContentDialog(*contentDialog);
    return contentDialog;
}

void Widget::registerContentDialog(ContentDialog& contentDialog) const
{
    contentDialogManager->addContentDialog(contentDialog);
    connect(&contentDialog, &ContentDialog::friendDialogShown, this, &Widget::onFriendDialogShown);
    connect(&contentDialog, &ContentDialog::groupDialogShown, this, &Widget::onGroupDialogShown);
    connect(core, &Core::usernameSet, &contentDialog, &ContentDialog::setUsername);
    connect(&settings, &Settings::groupchatPositionChanged, &contentDialog,
            &ContentDialog::reorderLayouts);
    connect(&contentDialog, &ContentDialog::addFriendDialog, this, &Widget::addFriendDialog);
    connect(&contentDialog, &ContentDialog::addGroupDialog, this, &Widget::addGroupDialog);
    connect(&contentDialog, &ContentDialog::connectFriendWidget, this, &Widget::connectFriendWidget);

#ifdef Q_OS_MAC
    Nexus& n = nexus;
    connect(&contentDialog, &ContentDialog::destroyed, &n, &Nexus::updateWindowsClosed);
    connect(&contentDialog, &ContentDialog::windowStateChanged, &n, &Nexus::onWindowStateChanged);
    connect(contentDialog.windowHandle(), &QWindow::windowTitleChanged, &n, &Nexus::updateWindows);
    n.updateWindows();
#endif
}

ContentLayout* Widget::createContentDialog(DialogType type) const
{
    class Dialog : public ActivateDialog
    {
    public:
        explicit Dialog(DialogType type_, Settings& settings_, Core* core_, Style& style_)
            : ActivateDialog(style_, nullptr, Qt::Window)
            , type(type_)
            , settings(settings_)
            , core{core_}
            , style{style_}
        {
            restoreGeometry(settings.getDialogSettingsGeometry());
            Translator::registerHandler(std::bind(&Dialog::retranslateUi, this), this);
            retranslateUi();
            setWindowIcon(QIcon(":/img/icons/khandaq.svg"));
            reloadTheme();

            connect(core, &Core::usernameSet, this, &Dialog::retranslateUi);
        }

        ~Dialog()
        {
            Translator::unregister(this);
        }

    public slots:

        void retranslateUi()
        {
            setWindowTitle(Names::sanitizeIncomingName(core->getUsername()) + QStringLiteral(" - ")
                           + Widget::fromDialogType(type));
        }

        void reloadTheme() final
        {
            setStyleSheet(style.getStylesheet("window/general.css", settings));
        }

    protected:
        void resizeEvent(QResizeEvent* event) override
        {
            settings.setDialogSettingsGeometry(saveGeometry());
            QDialog::resizeEvent(event);
        }

        void moveEvent(QMoveEvent* event) override
        {
            settings.setDialogSettingsGeometry(saveGeometry());
            QDialog::moveEvent(event);
        }

    private:
        DialogType type;
        Settings& settings;
        Core* core;
        Style& style;
    };

    Dialog* dialog = new Dialog(type, settings, core, style);
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    ContentLayout* contentLayoutDialog = new ContentLayout(settings, style, dialog);

    dialog->setObjectName("detached");
    dialog->setLayout(contentLayoutDialog);
    dialog->layout()->setMargin(0);
    dialog->layout()->setSpacing(0);
    dialog->setMinimumSize(leastSeparateWidth, leastSingleHeight);
    dialog->setAttribute(Qt::WA_DeleteOnClose);
    dialog->show();

#ifdef Q_OS_MAC
    connect(dialog, &Dialog::destroyed, &nexus, &Nexus::updateWindowsClosed);
    connect(dialog, &ActivateDialog::windowStateChanged, &nexus,
            &Nexus::updateWindowsStates);
    connect(dialog->windowHandle(), &QWindow::windowTitleChanged, &nexus,
            &Nexus::updateWindows);
    nexus.updateWindows();
#endif

    return contentLayoutDialog;
}

void Widget::copyFriendIdToClipboard(const ToxPk& friendId)
{
    Friend* f = friendList->findFriend(friendId);
    if (f != nullptr) {
        QClipboard* clipboard = QApplication::clipboard();
        // KHANDAQ (29.11.2026): their whole ID once it is known (DESIGN-contact-ids.md §2).
        const QString address = airLocal ? airLocal->contactAddress(friendId) : QString();
        clipboard->setText(address.isEmpty() ? friendId.toString() : address,
                           QClipboard::Clipboard);
    }
}

void Widget::onGroupInviteReceived(const GroupInvite& inviteInfo)
{
    const uint32_t friendId = inviteInfo.getFriendId();
    const ToxPk& friendPk = friendList->id2Key(friendId);
    const Friend* f = friendList->findFriend(friendPk);
    if (!f) {
        return;
    }
    updateFriendActivity(*f);

    if (settings.getAutoGroupInvite(f->getPublicKey())) {
        onGroupInviteAccepted(inviteInfo);
        return;
    }
    // The invitation waits as a card above the list until Join or Decline (E12); toxcore hands it
    // over only once, so it is kept with the profile until then.
    if (!airLocal
        || airLocal->addInvite(friendPk, inviteInfo.getGroupName(), inviteInfo.getInvite()).isEmpty()) {
        return;
    }
    newMessageAlert(window(), isActiveWindow(), arrivalOf(Air::Sounds::Kind::Request), true);
    if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
        showInviteBand(front, *f, inviteInfo.getGroupName());
        return;
    }
    auto notificationData =
        notificationGenerator->groupInvitationNotification(f, inviteInfo.getGroupName());
    showSystemNotification(notificationData, [this] { airController->revealRequests(); });
}

void Widget::onGroupInviteAccepted(const GroupInvite& inviteInfo)
{
    if (!acceptGroupInvite(inviteInfo, QString())) {
        qWarning() << "onGroupInviteAccepted: Unable to accept group invite";
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorJoinGroupTitle),
                          AirStrings::text(AirStrings::Text::TryAgain));
    }
}

void Widget::onContactGroupKeyKnown(const QString& groupKey, const QString& contactKey,
                                    const QString& memberKey, bool alreadyInNotice)
{
    // A contact removed, or a group left, since the packet came keeps nothing: their entries went.
    const Friend* const frnd = friendList->findFriend(ToxPk(contactKey));
    if (!airLocal || !frnd
        || !groupList->findGroup(GroupId(QByteArray::fromHex(groupKey.toLatin1())))) {
        return;
    }
    airLocal->keepContactGroupKey(groupKey, contactKey, memberKey);
    // They are in: an invitation of ours that waits for them to be online goes
    // (DESIGN-group-invite-members.md §2).
    airLocal->dropOutgoingInvite(contactKey, groupKey);
    if (alreadyInNotice) {
        GroupChatForm::tellAlreadyMember(airList, frnd->getDisplayedName());
    }
}

bool Widget::acceptGroupInvite(const GroupInvite& inviteInfo, const QString& inviteId,
                               const QString& typedPassword)
{
    // toxcore's invitation starts with the chat id.
    const QByteArray& invite = inviteInfo.getInvite();
    if (invite.size() < GroupId::size) {
        return core->joinGroupchat(inviteInfo, typedPassword)
               != std::numeric_limits<uint32_t>::max();
    }
    const GroupId groupId(invite.left(GroupId::size));
    if (invitesJoining.contains(groupId)) {
        // Its group is being joined already; a second accept would replace what the first joins.
        return true;
    }
    // Before the accept: the group joined at once is said within it (onGroupJoined).
    invitesJoining.insert(groupId, inviteId);
    if (core->joinGroupchat(inviteInfo, typedPassword) != std::numeric_limits<uint32_t>::max()) {
        return true;
    }
    invitesJoining.remove(groupId);
    return false;
}

void Widget::onGroupInviteAcceptFailed(const QByteArray& chatId)
{
    if (chatId.size() != GroupId::size) {
        return;
    }
    const GroupId groupId(chatId);
    // A group joined by its ID that went for the invitation keeps its row: the core joins it by
    // its ID again, and groupJoined binds the row to the new instance (createGroup).
    if (groupToOpenWhenJoined == groupId) {
        groupToOpenWhenJoined = GroupId();
    }
    if (invitesJoining.remove(groupId) == 0) {
        // Not one the user accepted: one asked of friends is joined without a word.
        return;
    }
    // As for an invitation refused at once: its card, if it has one, stays for another try.
    AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorJoinGroupTitle),
                      AirStrings::text(AirStrings::Text::TryAgain));
}

void Widget::onGroupRejoinFailed(const QByteArray& chatId, uint32_t groupNumber)
{
    if (chatId.size() != GroupId::size) {
        return;
    }
    Group* const g = groupList->findGroup(GroupId(chatId));
    // Bound to another instance meanwhile (createGroup), the row keeps it.
    if (!g || g->getId() != groupNumber) {
        return;
    }
    // toxcore holds no instance of the group, and may give its number to another one: the row
    // goes, with nothing to leave (fake), and the texts that wait stay pending. The next start
    // joins the group by its ID again, and they go then.
    discardGroup(g, true);
}

void Widget::onGroupJoinRefused(const QByteArray& chatId, int reason)
{
    // KHANDAQ (parity GRP-05): Khandaq Community is joined by itself, so the person is not told
    // that it did not let them in, as on iOS; the core asks it again in its time.
    if (chatId.size() != GroupId::size || Air::Community::isCommunity(chatId)) {
        return;
    }
    const GroupId groupId(chatId);
    const Group* const g = groupList->findGroup(groupId);
    if (!g) {
        // Left since.
        return;
    }
    using AirStrings::Text;
    const auto refusal = static_cast<Air::GroupRefusal>(reason);
    const bool takesPassword = refusal == Air::GroupRefusal::InvalidPassword
                               && core->groupTakesPassword(chatId);
    const Text why = refusal == Air::GroupRefusal::InvalidPassword ? Text::GroupBadPassword
                     : refusal == Air::GroupRefusal::PeerLimit     ? Text::GroupIsFull
                                                                   : Text::InviteJoinFailed;
    const QString title = AirStrings::text(Text::ErrorJoinGroupTitle);
    const QString message =
        Names::isolate(g->getDisplayedName()) + QLatin1Char('\n') + AirStrings::text(why);
    if (!takesPassword) {
        AirDialog::notice(this, title, message);
        return;
    }
    AirDialog::confirm(this, title, message, AirStrings::text(Text::GroupEnterPassword),
                       AirDialog::Verb::Ink, [this, groupId] { askGroupPassword(groupId); });
}

void Widget::clearGroupHistory(const GroupId& groupId)
{
    const auto chatLog = groupChatLogs.value(groupId);
    if (!chatLog) {
        return;
    }
    // The texts that wait for the group go with their rows, and unsaid: a mark of one that fails
    // refers to its row (discardGroup).
    if (const auto dispatcher = groupMessageDispatchers.value(groupId)) {
        dispatcher->dropWaiting(false);
    }
    // What a member could relay is kept deleted by the ids the local store has: it forgets them
    // after. Nor while the rows may be there: a private message without its mark is shown as one of
    // the group (29.11.2026, P0).
    if (!chatLog->clearHistory()) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorClearHistoryTitle),
                          AirStrings::text(AirStrings::Text::TryAgain));
        return;
    }
    if (airLocal) {
        airLocal->forgetGroupHistory(groupId.toString());
    }
}

void Widget::askGroupPassword(const GroupId& groupId)
{
    // KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rules 6 and 9.3): the field of Join with a
    // password, its Join off while empty, in place of joining by key: a group begun by an
    // invitation shows no key, and one by invitation only never does. A group this device synced
    // is joined as a new member, which the person is told first.
    const QByteArray chatId = groupId.getByteArray();
    if (!core->groupTakesPassword(chatId)) {
        return;
    }
    const AirGroupPasswordPrompt::Kind kind = core->groupSyncedHere(chatId)
                                                  ? AirGroupPasswordPrompt::Kind::EnterAsNewMember
                                                  : AirGroupPasswordPrompt::Kind::Enter;
    AirGroupPasswordPrompt::ask(this, kind, [this, groupId](const QString& typed) {
        if (core->joinGroupByChatId(groupId.getByteArray(), typed)
            == std::numeric_limits<uint32_t>::max()) {
            AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorJoinGroupTitle),
                              AirStrings::text(AirStrings::Text::TryAgain));
        }
    });
}

void Widget::onGroupJoinByIdPrompt()
{
    // Joining by key is the second page of New group: the key field checks what is typed.
    openJoinGroup();
}

QString Widget::noticeKeyOf(const GroupId& groupId, const ToxPk& author, const QString& text)
{
    return Air::LargeFiles::noticeKey(groupId.toString(), author.toString(),
                                      Air::LargeFiles::noticeHash(text));
}

void Widget::onGroupMessageReceived(int groupnumber, const ToxPk& author, const QString& message,
                                    bool isAction, uint32_t messageId)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    // A message queued before the group went has nobody to tell (discardGroup).
    const auto dispatcher = groupMessageDispatchers.value(groupId);
    if (!dispatcher) {
        return;
    }
    // KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the notice for old members
    // of a file over 200 MiB is hidden where its file comes: when its BEGIN came before it or comes
    // within 10 s after it. Only a text that reads like one waits those 10 s, its alert with it.
    if (!isAction && Air::LargeFiles::looksLikeNotice(message)) {
        const QString key = noticeKeyOf(groupId, author, message);
        const qint64 cameAt = noticeClockMs();
        switch (noticeBook.textCame(key, message, cameAt)) {
        case Air::LargeFiles::NoticeBook::Fate::Hide:
            qDebug() << "onGroupMessageReceived: the notice of a file that comes here; hidden";
            return;
        case Air::LargeFiles::NoticeBook::Fate::Hold:
            QTimer::singleShot(Air::LargeFiles::noticeHoldMs, this,
                               [this, groupId, author, message, messageId, key, cameAt] {
                                   if (noticeBook.release(key, cameAt)
                                       == Air::LargeFiles::NoticeBook::Fate::Hide) {
                                       return;
                                   }
                                   const auto later = groupMessageDispatchers.value(groupId);
                                   if (later) {
                                       later->onMessageReceived(author, false, message, messageId);
                                   }
                               });
            return;
        case Air::LargeFiles::NoticeBook::Fate::Show:
            break;
        }
    }
    // KHANDAQ (beta feedback 2026-11-22): a text its author deleted before it came is neither
    // shown nor alerted.
    if (messageId != 0
        && deletedInGroup(groupId, author, Air::MessageEffect::Anchor::Text,
                          Air::groupWireId(messageId))) {
        qDebug() << "onGroupMessageReceived: a text its author deleted came; dropped";
        return;
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 4): one that came after its end is
    // acknowledged and never kept.
    if (groupTextEnded(groupId, author, messageId, QDateTime::currentMSecsSinceEpoch())) {
        core->sendGroupDeliveryReceipt(groupnumber, author, messageId);
        return;
    }

    dispatcher->onMessageReceived(author, isAction, message, messageId);
}

bool Widget::groupTextEnded(const GroupId& groupId, const ToxPk& author, uint32_t messageId, qint64 timeMs)
{
    if (!autoDelete || messageId == 0 || Air::Community::isCommunity(groupId.getByteArray())) {
        return false;
    }
    Air::AutoDelete::Message incoming;
    incoming.chat = Air::AutoDelete::People::groupChat(groupId.toString());
    incoming.kind = Air::AutoDelete::kindText;
    incoming.author = author.toString();
    incoming.timeMs = timeMs;
    incoming.arrivedMs = QDateTime::currentMSecsSinceEpoch();
    incoming.anchor = Air::AutoDelete::textAnchor(messageId);
    if (!autoDelete->refuses(incoming)) {
        return false;
    }
    qDebug() << "A text of a group came after its end; acknowledged, not kept";
    return true;
}

void Widget::onGroupSyncedMessageReceived(int groupnumber, const ToxPk& author,
                                          const QString& message, uint32_t messageId,
                                          const QDateTime& sentAt, bool authorProved)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    const auto dispatcher = groupMessageDispatchers.value(groupId);
    if (!dispatcher) {
        return;
    }
    // KHANDAQ (task 14, desktop part 2, section 3): the notice of a file whose BEGIN came, in this
    // run or one before, is hidden when history sync brings it too.
    if (Air::LargeFiles::looksLikeNotice(message)
        && noticeBook.syncedTextCame(noticeKeyOf(groupId, author, message), message)
               == Air::LargeFiles::NoticeBook::Fate::Hide) {
        return;
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8, rule 2): a row of history that comes after its
    // end is never stored, whatever path brings it.
    if (sentAt.isValid() && groupTextEnded(groupId, author, messageId, sentAt.toMSecsSinceEpoch())) {
        return;
    }

    dispatcher->onSyncedMessageReceived(author, message, messageId, sentAt, authorProved);
}

void Widget::onGroupSyncedTextProved(int groupnumber, const ToxPk& author, const QString& message,
                                     uint32_t messageId, bool live)
{
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    const auto chatLog = groupChatLogs.find(groupId);
    // KHANDAQ (GRP-09): a member hidden here is kept and confirmed as anyone.
    if (chatLog == groupChatLogs.end()) {
        return;
    }
    const int named = std::static_pointer_cast<ChatHistory>(chatLog.value())
                          ->confirmRelayedAuthor(author, Air::groupWireId(messageId), message);
    qDebug() << "A copy from its author named" << named << "entries of a relayed text";
    // KHANDAQ (K-01, 30.11.2026, inbox #72): a live copy gets the receipt the relayed one did not,
    // as a live text does: not one its author deleted (onGroupMessageReceived).
    const auto dispatcher = groupMessageDispatchers.value(groupId);
    if (dispatcher
        && !deletedInGroup(groupId, author, Air::MessageEffect::Anchor::Text,
                           Air::groupWireId(messageId))) {
        dispatcher->onSyncedTextProved(author, messageId, live);
    }
}

void Widget::onGroupSyncedOwnTextReceived(int groupnumber, const ToxPk& author,
                                          const QString& message, const QByteArray& words,
                                          uint32_t messageId, const QDateTime& sentAt)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    const auto dispatcher = groupMessageDispatchers.value(groupId);
    if (!dispatcher) {
        return;
    }
    // KHANDAQ (task 14, desktop part 2): the notice of a file of ours, which our conversation
    // never keeps, stays out of it when history brings it back.
    if (Air::LargeFiles::looksLikeNotice(message)
        && noticeBook.syncedTextCame(noticeKeyOf(groupId, author, message), message)
               == Air::LargeFiles::NoticeBook::Fate::Hide) {
        return;
    }
    dispatcher->onSyncedOwnTextReceived(author, message, words, messageId, sentAt);
}

void Widget::onGroupDeliveryReceiptReceived(int groupnumber, const ToxPk& member,
                                            uint32_t messageId)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    // A receipt queued before the group went has nothing to confirm (discardGroup).
    const auto dispatcher = groupMessageDispatchers.value(groupId);
    if (!dispatcher) {
        return;
    }
    dispatcher->onDeliveryReceipt(member, messageId);
}

void Widget::onFriendMessageEffect(uint32_t friendnumber, const QByteArray& packet)
{
    Air::MessageEffect effect;
    if (!Air::readFriendPacket(packet, &effect)) {
        // DESIGN.md "Unknown markup": another version, length or kind is dropped, never shown.
        qDebug() << "Dropped a lossless packet"
                 << static_cast<int>(static_cast<uint8_t>(packet.at(0))) << "of" << packet.size()
                 << "bytes that is no edit, deletion or reaction";
        return;
    }
    const ToxPk friendPk = friendList->id2Key(friendnumber);
    const std::shared_ptr<ChatHistory> chatLog = friendChatLogs.value(friendPk);
    if (!chatLog) {
        return;
    }
    using Change = SessionChatLog::EffectResult::Change;
    const SessionChatLog::EffectResult result =
        chatLog->applyEffect(friendPk, effect, core->getSelfPublicKey());
    if (result.change == Change::None) {
        // A text between two people is known by its msgV3 hash: one kept before 0.2.57 has none,
        // and only the entries loaded are searched.
        qDebug() << "An edit, deletion or reaction from a friend points at nothing shown here";
        return;
    }
    // A file deleted while it still comes or waits for Accept: the transfer stops as well.
    const ToxFile& file = result.file;
    const bool live = file.status == ToxFile::INITIALIZING || file.status == ToxFile::PAUSED
                      || file.status == ToxFile::TRANSMITTING;
    if (result.change == Change::Deleted && effect.anchor == Air::MessageEffect::Anchor::File
        && file.direction == ToxFile::RECEIVING && live) {
        core->getCoreFile()->cancelFileRecv(friendnumber, file.fileNum);
    }
    // KHANDAQ (task 31, docs/AUTO-DELETE.md section 7: as a delete for everyone goes): what it
    // alerted of goes with it.
    if (result.change == Change::Deleted && result.matched) {
        const QString chat = friendPk.toString();
        friendEntryGone(friendPk, result.idx,
                        effect.anchor == Air::MessageEffect::Anchor::File
                            ? Air::fileEntryKey(chat, file.resumeFileId)
                            : Air::textEntryKey(chat, result.author.toString(),
                                                result.timestamp.toMSecsSinceEpoch()));
    }
    // KHANDAQ (0.2.64): a reaction of theirs to a message of ours alerts as a message would.
    // Reactions come only live, from the packet of the friend; what the history loads takes its
    // marks without applyEffect (ChatHistory::loadHistoryIntoSessionChatLog), so nothing from
    // before alerts, and the same one sent again is no news (EffectResult::reactedToOwn).
    // KHANDAQ (task 27, docs/DESIGN-emoji.md): a reaction the rules hide does not alert.
    if (result.reactedToOwn && EmojiShown::offered(effect.emoji)) {
        friendReactionAlert(friendPk, reactionWords(effect, result));
    }
}

void Widget::onFriendSeenReceived(uint32_t friendnumber, const QByteArray& packet)
{
    Air::SeenReceipt receipt;
    if (!Air::readSeenPacket(packet, &receipt)) {
        // Another length, magic, version or kind of anchor: dropped, never shown.
        qDebug() << "Dropped a read receipt of" << packet.size() << "bytes from friend" << friendnumber;
        return;
    }
    const ToxPk friendPk = friendList->id2Key(friendnumber);
    const std::shared_ptr<ChatHistory> chatLog = friendChatLogs.value(friendPk);
    if (!chatLog || airLocal == nullptr || friendList->findFriend(friendPk) == nullptr) {
        return;
    }
    Air::SeenAnchor anchor;
    anchor.anchor = receipt.anchor;
    anchor.id = receipt.anchorId;
    const qint64 sentMs = chatLog->ownItemTime(anchor);
    if (sentMs < 0) {
        qDebug() << "A read receipt from friend" << friendnumber
                 << "points at no message of ours in the chat";
        return;
    }
    // What we sent up to that message, and the message itself, shows seen. KHANDAQ (wave 1,
    // 30.11.2026): read at the time the receipt came, as the line under the menu says it.
    airLocal->raiseSeenUpTo(friendPk, sentMs, QDateTime::currentMSecsSinceEpoch());
    qDebug() << "A read receipt from friend" << friendnumber << "marks what we sent up to" << sentMs
             << "as seen";
}

void Widget::onGroupMessageEffect(int groupnumber, const ToxPk& sender, const QByteArray& packet)
{
    Air::MessageEffect effect;
    if (!Air::readGroupPacket(packet, &effect)) {
        qDebug() << "Dropped a group packet of" << packet.size()
                 << "bytes that is no edit, deletion or reaction";
        return;
    }
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    const auto chatLog = groupChatLogs.find(groupId);
    // KHANDAQ (GRP-09, 10.12.2026): what a member hidden here edits, deletes or reacts with is
    // kept as anyone's (docs/DESIGN-group-mentions-hidden.md 3.3 rule 4); their reactions are not
    // shown (ChatHistory::shownMarks) and tell nobody.
    if (chatLog == groupChatLogs.end()) {
        return;
    }
    const auto result = std::static_pointer_cast<ChatHistory>(chatLog.value())
                            ->applyEffect(sender, effect, core->getGroupSelfPublicKey(groupnumber));
    if (result.change == SessionChatLog::EffectResult::Change::None) {
        qDebug() << "An edit, deletion or reaction in a group points at nothing shown here";
    }
    // KHANDAQ (0.2.64): as between two people. A reaction comes only live, from the packet of the
    // member, whom toxcore vouches for; the history a member relays carries texts and files and
    // never a reaction, and none of ours either (Core drops a record that names us).
    // KHANDAQ (task 27): a reaction the rules hide does not alert.
    if (result.reactedToOwn && EmojiShown::offered(effect.emoji) && !hidesMember(sender)) {
        groupReactionAlert(groupId, sender, reactionWords(effect, result));
    }
}

void Widget::onFriendFileReplyReceived(uint32_t friendnumber, const QByteArray& packet)
{
    Air::FileReply reply;
    if (!Air::readFriendFileReplyPacket(packet, &reply)) {
        // Another version, anchor or length, or a head that is no reply alone: dropped.
        qDebug() << "Dropped a file reply of" << packet.size() << "bytes from friend"
                 << friendnumber;
        return;
    }
    const ToxPk friendPk = friendList->id2Key(friendnumber);
    const std::shared_ptr<ChatHistory> chatLog = friendChatLogs.value(friendPk);
    if (!chatLog) {
        return;
    }
    chatLog->applyFileReply(friendPk, reply);
}

void Widget::onGroupFileReplyReceived(int groupnumber, const ToxPk& sender,
                                      const QByteArray& packet)
{
    Air::FileReply reply;
    if (!Air::readGroupFileReplyPacket(packet, &reply)) {
        qDebug() << "Dropped a group file reply of" << packet.size() << "bytes";
        return;
    }
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    const auto chatLog = groupChatLogs.find(groupId);
    // KHANDAQ (GRP-09): kept for a file of a member hidden here too, which is kept.
    if (chatLog == groupChatLogs.end()) {
        return;
    }
    std::static_pointer_cast<ChatHistory>(chatLog.value())->applyFileReply(sender, reply);
}

void Widget::onGroupPrivateMessageReceived(int groupnumber, const ToxPk& peerPk,
                                           const QString& message, bool isAction)
{
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    Group* const group = groupList->findGroup(groupId);
    if (!group || !airLocal) {
        return;
    }
    const QString text = isAction ? ChatForm::ACTION_PREFIX + message : message;
    airLocal->addPrivateLine(groupId.toString(), peerPk.toString(), false, text);
    // KHANDAQ (26.11.2026): it stands in the feed of the group too, private to us.
    Air::PrivateEntry entry;
    entry.peerKey = peerPk.toString();
    entry.peerName = group->resolveToxPk(peerPk);
    const QDateTime came = QDateTime::currentDateTime();
    addPrivateFeedEntry(groupId, peerPk, text, entry, came);
    privateTextAutoDelete(groupId, peerPk, came, peerPk.toString());
    // KHANDAQ (GRP-09, 10.12.2026): one of a member hidden here is kept, and not shown, read and
    // telling nobody (docs/DESIGN-group-mentions-hidden.md 3.3).
    Air::GroupAttention::Arrival privateArrival;
    privateArrival.kind = Air::GroupAttention::Kind::Private;
    privateArrival.hidden = hidesMember(peerPk);
    if (!Air::GroupAttention::attentionOf(privateArrival).counts) {
        return;
    }

    const QSharedPointer<GroupChatForm> form = groupChatForms.value(groupId);
    const bool muted = airLocal->isMuted(ToxPk(groupId.getByteArray())) || airLocal->isMuted(peerPk);
    if (form && form->isVisible() && form->isPrivateOpen(peerPk.toString())) {
        // Read where it lands. KHANDAQ (sounds, 29.11.2026): with message_in while its window is
        // in front; nothing notifies of it.
        const QWidget* const front = form->window();
        Air::Sounds::Facts arrival = arrivalOf(Air::Sounds::Kind::Message);
        arrival.mutedUntil = std::max(airLocal->mutedUntil(ToxPk(groupId.getByteArray())),
                                      airLocal->mutedUntil(peerPk));
        arrival.chatSound = airLocal->chatSound(ToxPk(groupId.getByteArray()));
        arrival.inFront = !front->isMinimized() && front->isActiveWindow();
        arrival.notified = false;
        playChatSound(arrival);
        return;
    }
    // KHANDAQ (GRP-08, 10.12.2026): it counts unread on the row of the group as a message of the
    // group does, muted or not, unless the feed it stands in is in front.
    if (!groupInFront(groupId)) {
        group->setEventFlag(true);
        airSource->noteUnread(AirSource::groupEntryId(groupId));
    }
    if (muted) {
        return;
    }
    const QString name = group->resolveToxPk(peerPk);
    const QString key = peerPk.toString();
    if (!newMessageAlert(window(), false, arrivalOf(Air::Sounds::Kind::Message), true)) {
        return;
    }
    QWidget* const front = bandWindow(this, notificationsOn() && !isLocked());
    const QString words = AirStrings::messageWords(text);
    // A click on the band, or on the system notification, opens the private messages.
    const auto opens = [this, groupId, key] {
        openAirEntry(AirSource::groupEntryId(groupId));
        const QSharedPointer<GroupChatForm> shown = groupChatForms.value(groupId);
        if (shown) {
            shown->openPrivate(key);
        }
    };
    if (!front) {
        showSystemNotification(
            notificationGenerator->groupMessageNotification(group, peerPk, words), opens);
        return;
    }
    // The band names who wrote, under the group's tile; at No text without the words, at No sender name the words
    // alone (DESIGN-spaces.md 9.2).
    using AirStrings::Text;
    const Air::Notify::Level level = settings.getNotifyLevel();
    AirBanner::Content band;
    if (level == Air::Notify::Level::NoSender) {
        appBand(&band);
        band.body = words;
    } else {
        band.title = AirStrings::text(Text::PrivateReceived).arg(Names::isolate(name));
        band.body = level == Air::Notify::Level::NoText ? QString() : words;
        band.tile = Air::Community::isCommunity(groupId.getByteArray()) ? AirBanner::Tile::Community
                                                                        : AirBanner::Tile::Group;
        band.tileName = group->getDisplayedName();
        band.tone = Air::toneIndex(groupId.toString());
    }
    band.hint = AirStrings::text(Text::BandOpensChat);
    AirBanner::post(front, band, opens);
}

void Widget::addPrivateFeedEntry(const GroupId& groupId, const ToxPk& author, const QString& text,
                                 const Air::PrivateEntry& entry, const QDateTime& time)
{
    // Every log of a group is a ChatHistory (createGroup), as the files of a group find it too.
    const auto chatLog = groupChatLogs.find(groupId);
    if (chatLog == groupChatLogs.end() || !chatLog.value()) {
        return;
    }
    std::static_pointer_cast<ChatHistory>(chatLog.value())->addPrivateEntry(author, text, time, entry);
}

void Widget::privateTextAutoDelete(const GroupId& groupId, const ToxPk& author, const QDateTime& time,
                                   const QString& peerKey)
{
    const auto chatLog = groupChatLogs.find(groupId);
    const Group* const group = groupList->findGroup(groupId);
    if (!autoDelete || !group || chatLog == groupChatLogs.end() || !chatLog.value()
        || Air::Community::isCommunity(groupId.getByteArray())) {
        return;
    }
    const qint64 timeMs = time.toMSecsSinceEpoch();
    const Air::AutoDelete::Message message = std::static_pointer_cast<ChatHistory>(chatLog.value())
        ->autoDeleteOf(author, Air::AutoDelete::kindPrivate, timeMs, timeMs, QByteArray());
    if (!message.ours) {
        autoDelete->privateTextCame(message);
        return;
    }
    const int number = static_cast<int>(group->getId());
    const QByteArray packet = autoDelete->ownPrivateTextWent(message, core->getGroupSelfPublicKey(number).toString());
    // Right after the text, to that member alone, lossless: it comes after its text (rule 2).
    if (!packet.isEmpty() && !core->sendGroupCustomPrivatePacket(number, ToxPk(peerKey), packet)) {
        qDebug() << "Auto-delete: the end of a private message did not go in group" << number;
    }
}

void Widget::onGroupContactPacket(int groupnumber, const ToxPk& member, bool accept,
                                  const QByteArray& address, const QByteArray& nonce)
{
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    Group* const group = groupList->findGroup(groupId);
    const QString memberKey = member.toString();
    if (!group || !airLocal || !core) {
        return;
    }
    const ToxId contactId(address);
    const ToxPk contactPk = contactId.getPublicKey();
    // An offer from a blocked person goes the way their requests go. KHANDAQ (GRP-09): one of a
    // member hidden here is not taken either, while their accept of an offer we made is
    // (docs/DESIGN-group-mentions-hidden.md 3.3 rule 7).
    if (!Air::takesGroupContactPacket(accept ? Air::GroupContactPacket::Kind::Accept
                                             : Air::GroupContactPacket::Kind::Offer,
                                      airLocal->isBlocked(contactPk), hidesMember(member))) {
        return;
    }
    const QString groupKey = groupId.toString();
    // KHANDAQ (CNT-11, inbox #141): one toxcore lists by no name yet is named as the group knows
    // them otherwise: as it listed them last, or in its history.
    QString memberName = group->resolveToxPk(member);
    if (Names::keptNameIsNone(memberName, memberKey)) {
        memberName = groupMemberNameNow(groupKey, memberKey, true);
    }
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): the ID of the packet is only
    // what the member says it is. A member linked to that contact already has proven it; anyone
    // else makes a claim, which only that contact's yes over their own connection makes a link.
    const bool isContact = friendList->findFriend(contactPk) != nullptr;
    const Air::LocalStore::MemberContact link = airLocal->memberContact(groupKey, memberKey);
    const bool linked = !link.isNull() && link.contactKey == contactPk.toString();
    Air::LocalStore::MemberContact claim;
    claim.groupKey = groupKey;
    claim.memberKey = memberKey;
    claim.contactKey = contactPk.toString();
    claim.address = contactId.toString();
    claim.memberName = memberName;
    claim.nonce = nonce;
    claim.since = QDateTime::currentMSecsSinceEpoch();
    if (accept) {
        // It counts only from the member our offer with this nonce went to, in this group, and it
        // takes the offer in one step. It adds nobody (SEC-08): a key that is no contact is added by
        // their own request with the nonce, and a contact is asked first.
        const Air::LocalStore::ContactOffer pending = airLocal->contactOffer(nonce);
        const bool offerMatches = !pending.isNull() && pending.groupKey == groupKey
                                  && pending.memberKey == memberKey;
        const Air::LocalStore::MemberContact record = airLocal->memberRecord(groupKey, memberKey);
        const bool withoutId = !record.isNull() && record.contactKey == contactPk.toString()
                               && record.address.isEmpty() && isContact;
        const Air::MemberProof::ClaimActions actions = Air::MemberProof::onClaim(
            Air::MemberProof::Event::Accept, isContact, linked, offerMatches, withoutId);
        if (actions.fillId) {
            // Their request came first: the whole ID fills what is kept, the contact's own once
            // the member is linked. Not for a contact removed since, whose ID went with them.
            Air::LocalStore::MemberContact filled = record;
            filled.address = contactId.toString();
            airLocal->keepMemberContact(filled);
            if (record.confirmed) {
                airLocal->keepContactAddress(contactId.toString());
            }
            return;
        }
        if (!actions.takeOffer) {
            // A key that is no contact: the offer waits for their own request with its nonce.
            return;
        }
        const Air::LocalStore::ContactOffer offer =
            airLocal->takeContactOffer(nonce, groupKey, memberKey);
        if (offer.isNull()) {
            return;
        }
        if (actions.keepId) {
            Air::LocalStore::MemberContact filled = link;
            filled.address = contactId.toString();
            airLocal->keepMemberContact(filled);
            airLocal->keepContactAddress(contactId.toString());
        }
        if (actions.claim) {
            claim.memberName = offer.memberName.isEmpty() ? memberName : offer.memberName;
            keepMemberClaim(claim);
        }
        return;
    }

    // An offer the check above took.
    const Air::MemberProof::ClaimActions actions = Air::MemberProof::onClaim(
        Air::MemberProof::Event::Offer, isContact, linked, false, false);
    if (actions.acceptNow) {
        // Linked to that contact already: the accept goes back at once, and nothing is asked.
        if (actions.keepId) {
            Air::LocalStore::MemberContact filled = link;
            filled.address = contactId.toString();
            airLocal->keepMemberContact(filled);
            airLocal->keepContactAddress(contactId.toString());
        }
        if (core->sendGroupContactPacket(groupnumber, member, true, nonce)
            != Core::ContactPacketResult::Sent) {
            qDebug() << "The accept of an offer of a contact did not go to group" << groupnumber;
        }
        return;
    }
    if (actions.claim) {
        // A contact: nothing goes to the member and nothing is asked of the person. The contact
        // is asked; their yes sends the accept (onMemberKeyAnswered).
        claim.acceptWaits = actions.acceptWaits;
        keepMemberClaim(claim);
        return;
    }
    Air::LocalStore::WaitingRequest offer;
    offer.publicKey = contactPk.toString();
    offer.address = contactId.toString();
    offer.groupKey = groupKey;
    offer.groupName = group->getDisplayedName();
    offer.memberKey = memberKey;
    offer.memberName = memberName;
    offer.nonce = nonce;
    if (!airLocal->addGroupRequest(offer)) {
        return;
    }
    // As a request: a card of its own kind, which says who they are in which group.
    newMessageAlert(window(), isActiveWindow(), arrivalOf(Air::Sounds::Kind::Request), true);
    // KHANDAQ (task 18, D6): these words name the member and the group, which No sender name keeps out
    // (DESIGN-spaces.md 9.2): "Incoming request" alone then.
    const QString words =
        settings.getNotifyLevel() == Air::Notify::Level::NoSender
            ? QString()
            : AirStrings::text(AirStrings::Text::GroupContactBand)
                  .arg(Names::isolate(Air::requesterName(memberName, QString(), memberKey)),
                       Names::isolate(Names::sanitizeDisplayText(offer.groupName)));
    if (QWidget* const front = bandWindow(this, notificationsOn() && !isLocked())) {
        showRequestBand(front, words);
        return;
    }
    showSystemNotification(notificationGenerator->friendRequestNotification(contactPk, words),
                           [this] { airController->revealRequests(); });
}

bool Widget::offerGroupContact(const GroupId& groupId, const ToxPk& member, QWidget* anchor)
{
    Group* const group = groupList->findGroup(groupId);
    if (!group || !airLocal || !core || member.isEmpty()) {
        return false;
    }
    using AirStrings::Text;
    const QString memberKey = member.toString();
    QString name = group->resolveToxPk(member).trimmed();
    if (name.isEmpty()) {
        // KHANDAQ (29.11.2026): not in the group now: the name kept with them there.
        const AirMemberMatch kept = keptGroupMember(member);
        name = kept.groupKey == groupId.toString()
                   ? Names::keptName(kept.memberName, memberKey, Names::Role::Member)
                   : Air::unnamedAuthorName(memberKey);
    }
    // A member who is a contact already: their conversation.
    const Air::LocalStore::MemberContact known =
        airLocal->memberContact(groupId.toString(), memberKey);
    if (!known.isNull() && friendList->findFriend(ToxPk(known.contactKey))) {
        openAirEntry(AirSource::friendEntryId(ToxPk(known.contactKey)));
        return true;
    }
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): nobody the group's list hides
    // from us is asked through it, wherever the question came from.
    if (groupHidesMember(*group, member)) {
        return false;
    }
    Air::LocalStore::ContactOffer offer;
    offer.groupKey = groupId.toString();
    offer.memberKey = memberKey;
    offer.memberName = name;
    offer.nonce = Air::newContactOfferNonce();
    offer.date = QDateTime::currentMSecsSinceEpoch();
    switch (
        core->sendGroupContactPacket(static_cast<int>(group->getId()), member, false, offer.nonce)) {
    case Core::ContactPacketResult::Offline:
        // KHANDAQ (29.11.2026): it waits for them, and goes the first time they are online in the
        // group (sendWaitingOffers, DESIGN-contact-ids.md §3).
        offer.waiting = true;
        airLocal->keepContactOffer(offer);
        AirToast::post(anchor, AirStrings::text(Text::GroupContactWaiting)
                                   .arg(Names::isolate(name), Names::isolate(group->getDisplayedName())));
        return true;
    case Core::ContactPacketResult::Failed:
        AirToast::post(anchor, AirStrings::text(Text::GroupContactFailed));
        return false;
    case Core::ContactPacketResult::Sent:
        break;
    }
    // Their answer comes through this thread after this, so the offer waits for it already.
    airLocal->keepContactOffer(offer);
    AirToast::post(anchor, AirStrings::text(Text::GroupContactSent).arg(Names::isolate(name)));
    return true;
}

void Widget::sendWaitingOffers(const Group& group)
{
    if (!airLocal || !core) {
        return;
    }
    const QString groupKey = group.getPersistentId().toString();
    for (const Air::LocalStore::ContactOffer& offer : airLocal->waitingOffers()) {
        if (offer.groupKey != groupKey
            || core->sendGroupContactPacket(static_cast<int>(group.getId()), ToxPk(offer.memberKey),
                                            false, offer.nonce)
                   != Core::ContactPacketResult::Sent) {
            continue;
        }
        // It went: an ordinary offer from now on, which waits for their answer from when it went.
        Air::LocalStore::ContactOffer sent = offer;
        sent.waiting = false;
        sent.date = QDateTime::currentMSecsSinceEpoch();
        airLocal->keepContactOffer(sent);
        qDebug() << "A contact offer that waited went to a member of group" << group.getId();
    }
}

bool Widget::keepMemberClaim(Air::LocalStore::MemberContact claim)
{
    if (!airLocal) {
        return false;
    }
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): a claim the contact denied
    // less than a day ago is dropped as it comes.
    if (!Air::MemberProof::keptOnArrival(
            airLocal->memberDeniedMsAgo(claim.groupKey, claim.memberKey, ToxPk(claim.contactKey)))) {
        qDebug() << "A claim of a member that its contact denied lately: dropped";
        return false;
    }
    claim.confirmed = false;
    airLocal->keepMemberContact(claim);
    askMemberClaims(ToxPk(claim.contactKey));
    return true;
}

void Widget::askMemberClaims(const ToxPk& contactPk)
{
    if (!airLocal || !core || contactPk.isEmpty()) {
        return;
    }
    airLocal->pruneClaims();
    const Friend* const frnd = friendList->findFriend(contactPk);
    const bool online = frnd && Status::isOnline(frnd->getStatus());
    for (const Air::LocalStore::MemberContact& claim : airLocal->claimsOfContact(contactPk)) {
        const QString asked = contactPk.toString() + QLatin1Char(':') + claim.groupKey
                              + QLatin1Char(':') + claim.memberKey;
        if (!Air::MemberProof::mayAsk(online, memberQuestionsAsked.contains(asked),
                                      claim.confirmed)) {
            continue;
        }
        // One toxcore refused is asked at the next connection.
        if (core->askMemberKey(contactPk, QByteArray::fromHex(claim.groupKey.toLatin1()),
                               QByteArray::fromHex(claim.memberKey.toLatin1()))) {
            memberQuestionsAsked.insert(asked);
        }
    }
}

void Widget::onMemberKeyAnswered(const ToxPk& friendPk, const QByteArray& subject, bool yes)
{
    if (!airLocal || !core || !friendList->findFriend(friendPk)) {
        return;
    }
    bool removeContact = false;
    // Only an answer to a question about a claim of this very contact counts.
    for (const Air::LocalStore::MemberContact& claim : airLocal->claimsOfContact(friendPk)) {
        if (Air::MemberProof::subject(QByteArray::fromHex(claim.groupKey.toLatin1()),
                                      QByteArray::fromHex(claim.memberKey.toLatin1()))
            != subject) {
            continue;
        }
        const Group* const group =
            groupList->findGroup(GroupId(QByteArray::fromHex(claim.groupKey.toLatin1())));
        const int groupNumber = group ? static_cast<int>(group->getId()) : -1;
        const bool memberOnline =
            groupNumber >= 0 && core->isGroupMemberOnline(groupNumber, ToxPk(claim.memberKey));
        const Air::MemberProof::AnswerActions actions = Air::MemberProof::onAnswer(
            yes, claim.acceptWaits, memberOnline, claim.madeByExchange,
            !airLocal->membersOfContact(friendPk).isEmpty(), !claim.address.isEmpty());
        if (actions.link) {
            const QString selfKey =
                groupNumber >= 0 ? core->getGroupSelfPublicKey(groupNumber).toString() : QString();
            airLocal->confirmClaim(claim.groupKey, claim.memberKey, friendPk, selfKey);
            qDebug() << "A contact confirmed a member of group" << groupNumber;
        }
        if (actions.keepId) {
            airLocal->keepContactAddress(claim.address);
        }
        if (actions.acceptNow
            && core->sendGroupContactPacket(groupNumber, ToxPk(claim.memberKey), true, claim.nonce)
                   == Core::ContactPacketResult::Sent) {
            airLocal->setAcceptWaits(claim.groupKey, claim.memberKey, false);
        }
        if (actions.drop) {
            airLocal->dropClaim(claim.groupKey, claim.memberKey);
            qDebug() << "A contact denied a member of group" << groupNumber;
        }
        if (actions.quiet) {
            airLocal->noteMemberDenial(claim.groupKey, claim.memberKey, friendPk);
        }
        removeContact = removeContact || actions.removeContact;
    }
    // A contact the exchange made, whom no link stands on, goes as Remove contact takes one.
    if (removeContact && airLocal->membersOfContact(friendPk).isEmpty()) {
        removeConfirmedFriend(friendPk);
    }
}

void Widget::sendWaitingAccepts(const Group& group)
{
    if (!airLocal || !core) {
        return;
    }
    airLocal->pruneClaims();
    const int groupNumber = static_cast<int>(group.getId());
    for (const Air::LocalStore::MemberContact& link :
         airLocal->linksOfGroup(group.getPersistentId().toString())) {
        if (!link.acceptWaits || !core->isGroupMemberOnline(groupNumber, ToxPk(link.memberKey))) {
            continue;
        }
        if (core->sendGroupContactPacket(groupNumber, ToxPk(link.memberKey), true, link.nonce)
            == Core::ContactPacketResult::Sent) {
            airLocal->setAcceptWaits(link.groupKey, link.memberKey, false);
            qDebug() << "An accept that waited for its proof went to a member of group"
                     << groupNumber;
        }
    }
}

void Widget::onOwnGroupKeyNoted(const QByteArray& chatId, const ToxPk& key, bool firstOfGroup)
{
    Q_UNUSED(firstOfGroup)
    if (!airLocal || !core || key.isEmpty()) {
        return;
    }
    // KHANDAQ (GRP-21, docs/DESIGN-group-member-proof.md section 7): every member we were linked
    // with in the group hears a silent offer from our new key, which they prove as any other.
    const QString groupKey = QString::fromLatin1(chatId.toHex().toUpper());
    bool offered = false;
    for (const Air::LocalStore::MemberContact& link : airLocal->linksOfGroup(groupKey)) {
        const bool isContact = friendList->findFriend(ToxPk(link.contactKey)) != nullptr;
        const Air::MemberProof::Reoffer reoffer =
            Air::MemberProof::reoffer(true, isContact, link.selfKey, key.toString());
        if (reoffer.goes) {
            Air::LocalStore::ContactOffer offer;
            offer.groupKey = groupKey;
            offer.memberKey = link.memberKey;
            offer.memberName = link.memberName;
            offer.nonce = Air::newContactOfferNonce();
            offer.date = QDateTime::currentMSecsSinceEpoch();
            offer.waiting = true;
            offer.silent = true;
            airLocal->keepContactOffer(offer);
            offered = true;
        }
        airLocal->setLinkSelfKey(link.groupKey, link.memberKey, reoffer.keptSelfKeyAfter);
    }
    const Group* const group = groupList->findGroup(GroupId(chatId));
    if (offered && group) {
        sendWaitingOffers(*group);
    }
}

void Widget::acceptGroupOffer(const ToxPk& contactPk)
{
    const Air::LocalStore::WaitingRequest offer = airLocal->request(contactPk);
    if (!offer.fromGroup()) {
        return;
    }
    // Who they are in the group is kept before Core adds them, so the new contact takes their name
    // there until their own comes (addFriend). KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md
    // section 3): as a claim, made by the exchange, which their yes makes a link; their no takes
    // the contact away again.
    const bool isContact = friendList->findFriend(contactPk) != nullptr;
    const Air::LocalStore::MemberContact link = airLocal->memberContact(offer.groupKey, offer.memberKey);
    const bool linked = !link.isNull() && link.contactKey == offer.publicKey;
    const Air::MemberProof::ClaimActions actions = Air::MemberProof::onClaim(
        Air::MemberProof::Event::CardAccept, isContact, linked, false, false);
    if (actions.claim) {
        Air::LocalStore::MemberContact claim;
        claim.groupKey = offer.groupKey;
        claim.memberKey = offer.memberKey;
        claim.contactKey = offer.publicKey;
        claim.address = offer.address;
        claim.memberName = offer.memberName;
        claim.nonce = offer.nonce;
        claim.madeByExchange = actions.madeByExchange;
        claim.since = QDateTime::currentMSecsSinceEpoch();
        keepMemberClaim(claim);
    } else if (actions.keepId) {
        airLocal->keepContactAddress(offer.address);
    }
    // The request reaches them wherever they are; the accept over the group reaches them at once
    // while they are there. Either one makes us their contact.
    const QString words =
        AirStrings::text(AirStrings::Text::GroupContactWords).arg(offer.groupName);
    emit friendRequested(ToxId(offer.address), Air::contactRequestMessage(offer.nonce, words));
    const Group* const group =
        groupList->findGroup(GroupId(QByteArray::fromHex(offer.groupKey.toLatin1())));
    if (group
        && core->sendGroupContactPacket(static_cast<int>(group->getId()), ToxPk(offer.memberKey),
                                        true, offer.nonce)
               != Core::ContactPacketResult::Sent) {
        qDebug() << "The member who offered a contact is not in the group now: the request goes";
    }
}

void Widget::finishContactOffer(const QString& groupKey, const QString& memberKey,
                                const QString& memberName, const ToxPk& contactPk)
{
    // KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): their request carried our
    // nonce, so they are added without asking; that they are the member is theirs to confirm.
    const Air::MemberProof::ClaimActions actions = Air::MemberProof::onClaim(
        Air::MemberProof::Event::Request, false, false, true, false);
    Air::LocalStore::MemberContact claim;
    claim.groupKey = groupKey;
    claim.memberKey = memberKey;
    claim.contactKey = contactPk.toString();
    claim.memberName = memberName;
    claim.madeByExchange = actions.madeByExchange;
    claim.since = QDateTime::currentMSecsSinceEpoch();
    keepMemberClaim(claim);
    // We asked them: that lifts a block of their key, as sending a request does.
    if (airLocal->isBlocked(contactPk)) {
        airLocal->unblock(contactPk.toString());
    }
    if (!friendList->findFriend(contactPk)) {
        emit friendRequestAccepted(contactPk);
    }
    AirToast::post(airList, AirStrings::text(AirStrings::Text::GroupContactAdded)
                                .arg(Names::isolate(Names::keptName(memberName, memberKey,
                                                                    Names::Role::Member))));
}

QString Widget::groupMemberNameNow(const QString& groupKey, const QString& memberKey,
                                   bool withHistory) const
{
    const ToxPk member(memberKey);
    if (member.isEmpty()) {
        return QString();
    }
    const auto chatLog = groupChatLogs.constFind(GroupId(QByteArray::fromHex(groupKey.toLatin1())));
    if (chatLog != groupChatLogs.constEnd() && chatLog.value()) {
        return std::static_pointer_cast<ChatHistory>(chatLog.value())
            ->memberNameNow(member, withHistory);
    }
    const QString kept = airLocal ? airLocal->knownMemberName(groupKey, memberKey) : QString();
    return Names::keptNameIsNone(kept, memberKey) ? QString() : kept;
}

AirMemberMatch Widget::groupMemberWithKey(const QString& key) const
{
    if (key.size() != Air::toxKeyHexLength || !core) {
        return AirMemberMatch();
    }
    const ToxPk memberPk(key);
    if (memberPk.isEmpty()) {
        return AirMemberMatch();
    }
    AirMemberMatch match;
    for (Group* const group : groupList->getAllGroups()) {
        const QMap<ToxPk, QString>& peers = group->getPeerList();
        const auto peer = peers.constFind(memberPk);
        // The key the group knows us by is nobody to ask; nor is a member its list hides from us.
        if (peer == peers.constEnd() || isGroupSelfKey(*group, memberPk)
            || groupHidesMember(*group, memberPk)) {
            continue;
        }
        match.groupKey = group->getPersistentId().toString();
        match.groupName = group->getDisplayedName();
        match.memberKey = memberPk.toString();
        match.memberName = Names::keptName(peer.value(), match.memberKey, Names::Role::Member);
        break;
    }
    if (match.isNull()) {
        match = keptGroupMember(memberPk);
    }
    if (match.isNull() || !airLocal) {
        return match;
    }
    const Air::LocalStore::MemberContact contact =
        airLocal->memberContact(match.groupKey, match.memberKey);
    // A contact removed since is a member only again.
    if (!contact.isNull() && friendList->findFriend(ToxPk(contact.contactKey))) {
        match.contactKey = contact.contactKey;
    }
    match.waiting = !airLocal->waitingOffer(match.groupKey, match.memberKey).isNull();
    return match;
}

AirMemberMatch Widget::keptGroupMember(const ToxPk& memberPk) const
{
    const QString memberKey = memberPk.toString();
    // Where this device keeps them, a group in the list each: our offers to them, the member who
    // became a contact, the private messages of a group, the authors of its history.
    struct Kept
    {
        QString groupKey;
        QString name;
    };
    QVector<Kept> kept;
    if (airLocal) {
        for (const Air::LocalStore::ContactOffer& offer : airLocal->contactOffers()) {
            if (offer.memberKey == memberKey) {
                kept.append({offer.groupKey, offer.memberName});
            }
        }
        for (const Group* const group : groupList->getAllGroups()) {
            const QString groupKey = group->getPersistentId().toString();
            const Air::LocalStore::MemberContact contact =
                airLocal->memberContact(groupKey, memberKey);
            if (!contact.isNull()) {
                kept.append({groupKey, contact.memberName});
            }
            if (!airLocal->privateLines(groupKey, memberKey).isEmpty()) {
                kept.append({groupKey, QString()});
            }
        }
    }
    // A query walks the history, so its answer for a key serves for a moment.
    History* const history = profile.getHistory();
    if (history
        && (authorPlaceKey != memberKey || !authorPlaceAge.isValid()
            || authorPlaceAge.hasExpired(authorPlaceMemoMs))) {
        const History::AuthorPlace place = history->lastPlaceOf(memberPk);
        authorPlaceKey = memberKey;
        authorPlaceChat = place.chatUuid;
        authorPlaceName = place.name;
        authorPlaceAge.start();
    }
    const bool placeKnown = history && authorPlaceKey == memberKey;
    if (placeKnown && !authorPlaceChat.isEmpty()) {
        kept.append({QString::fromLatin1(authorPlaceChat.toHex().toUpper()), authorPlaceName});
    }

    for (const Kept& place : kept) {
        const Group* const group =
            groupList->findGroup(GroupId(QByteArray::fromHex(place.groupKey.toLatin1())));
        // The key the group knows us by is nobody to ask; nor is a member its list hides from us.
        if (!group || isGroupSelfKey(*group, memberPk) || groupHidesMember(*group, memberPk)) {
            continue;
        }
        // The name kept with their newest message, else the one kept with them here.
        QString name = placeKnown ? authorPlaceName : QString();
        if (name.trimmed().isEmpty() && history) {
            name = history->lastAuthorName(memberPk);
        }
        if (name.trimmed().isEmpty()) {
            name = place.name;
        }
        AirMemberMatch match;
        match.groupKey = group->getPersistentId().toString();
        match.groupName = group->getDisplayedName();
        match.memberKey = memberKey;
        match.memberName = Names::keptName(name, memberKey, Names::Role::Member);
        return match;
    }
    return AirMemberMatch();
}

bool Widget::groupHidesMember(const Group& group, const ToxPk& member) const
{
    const QSharedPointer<GroupChatForm> form = groupChatForms.value(group.getPersistentId());
    return form && form->hidesMember(member.toString());
}

bool Widget::isGroupSelfKey(const Group& group, const ToxPk& key) const
{
    // KHANDAQ (inbox #74): a key we had in the group before is ours too.
    const int groupNumber = static_cast<int>(group.getId());
    return core
           && (core->getGroupSelfPublicKey(groupNumber) == key
               || core->isGroupPreviousSelfKey(groupNumber, key));
}

void Widget::onGroupPeerlistChanged(uint32_t groupnumber)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    Group* g = groupList->findGroup(groupId);
    if (!g) {
        // A late signal for a group that is gone from the list: nothing to update.
        qWarning() << "onGroupPeerlistChanged: no group for number" << groupnumber;
        return;
    }
    // KHANDAQ (task 19A, 03.12.2026): every join, exit and rename asks, and a group coming online
    // asks once for each member: the asks of a moment are one read.
    g->regeneratePeerListSoon();
    // KHANDAQ (29.11.2026): a member our offer waits for may be online there now.
    sendWaitingOffers(*g);
    sendWaitingAccepts(*g);
}

void Widget::onGroupPeerJoined(uint32_t groupnumber, uint32_t peerId, const ToxPk& peerPk)
{
    Group* const g = groupList->findGroup(groupList->id2Key(groupnumber));
    if (!g) {
        qWarning() << "onGroupPeerJoined: no group for number" << groupnumber;
        return;
    }
    // KHANDAQ (task 19A, PWR-02, 05.12.2026): the member who came, and no one else.
    g->peerJoined(peerId, peerPk);
    sendWaitingOffers(*g);
    sendWaitingAccepts(*g);
}

void Widget::onGroupPeerExited(uint32_t groupnumber, uint32_t peerId)
{
    Group* const g = groupList->findGroup(groupList->id2Key(groupnumber));
    if (!g) {
        qWarning() << "onGroupPeerExited: no group for number" << groupnumber;
        return;
    }
    // KHANDAQ (task 19A, PWR-02, 05.12.2026): the member who went, and no one else.
    g->peerExited(peerId);
    sendWaitingOffers(*g);
}

namespace {
QString sanitizeGroupFileName(const QString& fileName)
{
    // KHANDAQ (names, 30.11.2026, audit X-1, NAMES.md §8): display-safe first, as a file of a person
    // (CoreFile::onFileReceiveCallback): no bidi controls or invisible characters, one line.
    QString name = QFileInfo(Names::sanitizeDisplayText(fileName)).fileName();
    name.replace(QRegularExpression(QStringLiteral("[\\\\/:*?\"<>|]")), QStringLiteral("_"));
    if (name.isEmpty() || name == QLatin1String(".") || name == QLatin1String("..")) {
        name = QStringLiteral("file.bin");
    }
    return name;
}

/**
 * KHANDAQ (0.2.64): what the alert of a file of a group says after who sent it: a voice note, a
 * video or a photo by its kind (Air::fileKindOf), any other file by its name, as before.
 */
QString groupFileWords(const QString& fileName)
{
    // The name the entry shows, not the one that came (NAMES.md §8).
    const QString name = sanitizeGroupFileName(fileName);
    const QString kind = AirStrings::fileKindWords(name);
    return kind.isEmpty() ? name : kind;
}

// The number of a file we send into a group, as ToxFile wants one.
uint32_t nextSentGroupFileNumber()
{
    static uint32_t groupFileNum = 800000;
    return ++groupFileNum;
}

// The number of a file that comes into a group, from its BEGIN or once it is here.
uint32_t nextReceivedGroupFileNumber()
{
    static uint32_t groupFileNum = 700000;
    return ++groupFileNum;
}

} // namespace

void Widget::alertGroupFile(const GroupId& groupId, const ToxPk& sender, const QString& fileName)
{
    Air::GroupAttention::Arrival arrival;
    arrival.kind = Air::GroupAttention::Kind::File;
    arrival.mentionsOnly = !settings.getGroupAlwaysNotify();
    arrival.hidden = hidesMember(sender);
    const Air::GroupAttention::Attention attention = Air::GroupAttention::attentionOf(arrival);
    if (attention.counts) {
        newGroupMessageAlert(groupId, sender, groupFileWords(fileName), attention.notifies, false,
                             false, true);
    }
}

QString Widget::groupDownloadDir(const Group* g) const
{
    QString base = settings.getGlobalAutoAcceptDir();
    if (base.isEmpty()) {
        base = QStandardPaths::writableLocation(QStandardPaths::DownloadLocation);
    }
    // KHANDAQ (task 18, D9): the second space's groups keep their files in its own folder.
    base = Spaces::filesFolderOr(base);
    // A folder of the disk: by the name the group shows (NAMES.md §8), never by bidi controls; by
    // its id when that name is no folder of its own in Khandaq Groups (Air::groupFilesFolder).
    return Air::groupFilesFolder(base, g->getDisplayedName(),
                                 g->getPersistentId().toString().left(16));
}

void Widget::dispatchGroupFileToChatLog(const GroupId& groupId, const ToxPk& sender,
                                        ToxFile file)
{
    // INITIALIZING creates the history record, FINISHED marks it complete and
    // makes the widget render the final state (preview + open buttons).
    file.status = ToxFile::INITIALIZING;
    updateGroupFileInChatLog(groupId, sender, file);
    file.status = ToxFile::FINISHED;
    updateGroupFileInChatLog(groupId, sender, file);
}

bool Widget::deletedInGroup(const GroupId& groupId, const ToxPk& author,
                            Air::MessageEffect::Anchor anchor, const QByteArray& anchorId) const
{
    const auto chatLog = groupChatLogs.constFind(groupId);
    if (chatLog == groupChatLogs.constEnd()) {
        return false;
    }
    const auto chatHistory = std::static_pointer_cast<ChatHistory>(chatLog.value());
    return chatHistory->isDeleted(author, anchor, anchorId);
}

bool Widget::groupFileShownBefore(int groupnumber, const ToxPk& sender,
                                  const QByteArray& fileId) const
{
    // One that stopped coming in this run goes on in its entry (startGroupFileEntry).
    if (stoppedGroupFileArrivals.contains(fileId)) {
        return false;
    }
    const auto chatLog = groupChatLogs.constFind(groupList->id2Key(groupnumber));
    if (chatLog == groupChatLogs.constEnd()) {
        return false;
    }
    const auto chatHistory = std::static_pointer_cast<ChatHistory>(chatLog.value());
    if (!chatHistory->keepsReceivedFile(sender, fileId)) {
        return false;
    }
    qDebug() << "A file of a member came again, one the group showed before; dropped";
    return true;
}

Air::GroupFileStop::Step Widget::groupFileReached(Air::GroupFileStop::Reached reached,
                                                  int groupnumber, const QByteArray& fileId) const
{
    return Air::GroupFileStop::step(reached, core->groupFileStopped(groupnumber, fileId));
}

void Widget::updateGroupFileInChatLog(const GroupId& groupId, const ToxPk& sender,
                                      const ToxFile& file)
{
    auto chatLogIt = groupChatLogs.find(groupId);
    if (chatLogIt == groupChatLogs.end()) {
        return;
    }
    std::static_pointer_cast<ChatHistory>(chatLogIt.value())->onFileUpdated(sender, file);
    // KHANDAQ (30.11.2026): the entry of an item of an album is made at its offer
    // (startGroupFileEntry): the alert that follows it there speaks for the album
    // (newGroupMessageAlert). A relayed one, or one going on in its entry of before, alerts nobody.
    // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): a forwarded file's line is its
    // author's next text, which then alerts nobody (lineAlerts.groupText).
    if (file.status == ToxFile::INITIALIZING && !file.relayed && !file.continued) {
        lineAlerts.groupFile(groupId.toString(), sender.toString(), file.resumeFileId,
                             QDateTime::currentMSecsSinceEpoch());
    }
    if (file.status == ToxFile::INITIALIZING && !file.relayed && !file.continued
        && Air::Album::readTag(file.resumeFileId, Air::Album::Where::File)) {
        albumFileShown = AlbumFileShown{groupId, sender, file.resumeFileId,
                                        groupFileWords(file.fileName)};
        const QByteArray fileId = file.resumeFileId;
        QTimer::singleShot(0, this, [this, fileId] {
            if (albumFileShown.fileId == fileId) {
                albumFileShown = AlbumFileShown();
            }
        });
    }
}

void Widget::takeGroupFile(int groupnumber, const ToxPk& sender, const QString& fileName,
                           const Air::GroupFileBytes& bytes, const QDateTime& timestamp,
                           bool wasSynced, const QByteArray& fileId, bool authorUnconfirmed,
                           qint64 sentMs)
{
    // KHANDAQ (MED-18): one the person stopped here is not kept and makes no entry, wherever it
    // came from: the core handed it on before the stop, or it was relayed from the history.
    if (groupFileReached(Air::GroupFileStop::Reached::Whole, groupnumber, fileId)
        == Air::GroupFileStop::Step::Dropped) {
        dropGroupFileBytes(bytes);
        return;
    }
    // KHANDAQ (X-5, MED-17): one the downloads rule leaves to a tap waits for it.
    if (leaveGroupFileForTap(groupnumber, sender, fileName, bytes, timestamp, wasSynced, fileId,
                             authorUnconfirmed, sentMs)) {
        return;
    }
    // One that came with no BEGIN, whole in one packet or relayed from the history. One that is
    // coming already (its BEGIN made its entry) goes on in that entry.
    if (!groupFileArrivals.contains(fileId)) {
        if (groupFileShownBefore(groupnumber, sender, fileId)) {
            dropGroupFileBytes(bytes);
            return;
        }
        startGroupFileEntry(groupnumber, sender, fileName, bytes.size, fileId, true, wasSynced,
                            false, timestamp, authorUnconfirmed, sentMs);
    }
    const GroupId cameIn = groupList->id2Key(groupnumber);
    groupFiles->then([=]() {
        if (groupList->id2Key(groupnumber) == cameIn) {
            onGroupFileReceived(groupnumber, sender, fileName, bytes, timestamp, wasSynced, fileId,
                                authorUnconfirmed, sentMs);
        } else {
            dropGroupFileBytes(bytes);
        }
    });
}

void Widget::dropGroupFileBytes(const Air::GroupFileBytes& bytes)
{
    if (bytes.path.isEmpty()) {
        return;
    }
    groupFiles->read([bytes]() -> Air::FileSteps::Finish {
        Air::dropGroupFile(bytes);
        return [] {};
    });
}

void Widget::onGroupFileReceived(int groupnumber, const ToxPk& sender, const QString& fileName,
                                 const Air::GroupFileBytes& bytes, const QDateTime& timestamp,
                                 bool wasSynced, const QByteArray& fileId, bool authorUnconfirmed,
                                 qint64 sentMs)
{
    // KHANDAQ (MED-18): one the person stopped here while it waited for its turn is not written.
    if (groupFileReached(Air::GroupFileStop::Reached::Whole, groupnumber, fileId)
        == Air::GroupFileStop::Step::Dropped) {
        dropGroupFileBytes(bytes);
        return;
    }
    const GroupId& groupId = groupList->id2Key(groupnumber);
    // 0.2.57: the entry its offer made (startGroupFileEntry) goes on as this file's; where no
    // entry of the file is made below, it ends as not come (stopGroupFileArrival).
    const auto arrival = groupFileArrivals.constFind(fileId);
    const bool arrived = arrival != groupFileArrivals.constEnd() && arrival->groupId == groupId
                         && arrival->sender == sender;
    const uint32_t fileNum = arrived ? arrival->file.fileNum : nextReceivedGroupFileNumber();
    Group* g = groupList->findGroup(groupId);
    if (g == nullptr) {
        dropGroupFileBytes(bytes);
        stopGroupFileArrival(fileId);
        return;
    }
    // KHANDAQ (beta feedback 2026-11-22): a file its sender deleted, relayed again by a member who
    // missed the deletion, or still coming when it came, is neither written nor shown.
    if (deletedInGroup(groupId, sender, Air::MessageEffect::Anchor::File, fileId)) {
        qDebug() << "onGroupFileReceived: a file its sender deleted; dropped";
        dropGroupFileBytes(bytes);
        stopGroupFileArrival(fileId);
        return;
    }
    // KHANDAQ (inbox #137, 04.12.2026): the full picture of one kept as a preview of the history
    // for new members takes its place (rule 31). A preview itself comes relayed (wasSynced); the
    // picture whole comes from its author.
    if (!wasSynced && airLocal && !fileId.isEmpty()
        && airLocal->isNewMemberHistoryPreview(groupId.getByteArray(), fileId)) {
        const auto chatLog = groupChatLogs.find(groupId);
        if (chatLog != groupChatLogs.end()) {
            std::static_pointer_cast<ChatHistory>(chatLog.value())->dropPreview(fileId, sender);
        }
        airLocal->unmarkNewMemberHistoryPreview(groupId.getByteArray(), fileId);
    }
    // KHANDAQ (inbox #106, task 14): one the person asked for by a tap is written at once.
    const bool asked = wantedGroupFiles.remove(fileId);
    // KHANDAQ (X-5, MED-17, docs/LARGE-FILES.md section 2): one the downloads rule leaves to a tap
    // (in Khandaq Community every file of others) keeps nothing.
    if (!asked
        && leaveGroupFileForTap(groupnumber, sender, fileName, bytes, timestamp, wasSynced, fileId,
                                authorUnconfirmed, sentMs)) {
        return;
    }

    // KHANDAQ (audit 2026-08-20): bound what one group may write to the user's disk unattended.
    //
    // Every file any member of a group sends lands in the download folder immediately, with no
    // prompt and, until now, no limit — up to KHANDAQ_V1_FILE_TRANSFER_BYTES (200 MB) per file, as
    // often as the sender likes, from anyone at all in a public group. Android and iOS both gate
    // this on the user's attachment-download setting; desktop has no such setting, so a per-group
    // per-run ceiling is the smallest thing that turns "unbounded" into "bounded".
    //
    // The cap is NOT an early return on the receive path in general: the bytes only exist in memory
    // here and desktop has no "download later" affordance, so refusing would lose the file outright
    // rather than defer it. Past the ceiling the file is dropped and said so once, which is the
    // honest outcome — the alternative is filling the disk silently.
    static constexpr quint64 kGroupAutoSaveSessionCap = 2ULL * 1024 * 1024 * 1024; // per group, per run
    static QHash<GroupId, quint64> groupAutoSavedBytes;
    static QSet<GroupId> groupAutoSaveWarned;
    quint64& savedForGroup = groupAutoSavedBytes[groupId];
    // KHANDAQ (inbox #106, task 14): the ceiling is of what comes by itself: a tap is no unattended
    // write.
    if (!asked && savedForGroup + static_cast<quint64>(bytes.size) > kGroupAutoSaveSessionCap) {
        if (!groupAutoSaveWarned.contains(groupId)) {
            groupAutoSaveWarned.insert(groupId);
            qWarning() << "onGroupFileReceived: group auto-save cap reached for" << g->getName()
                       << "- further files from this group will not be written this session";
        }
        dropGroupFileBytes(bytes);
        stopGroupFileArrival(fileId);
        return;
    }

    // KHANDAQ (0.2.91): the folder is made and the file written off this thread
    // (Air::writeGroupFile), as Downloads may wait for the privacy question of macOS, and what
    // comes of the files of groups meanwhile waits for it (groupFiles).
    const QString folder = groupDownloadDir(g);
    ToxFile file(fileNum, static_cast<uint32_t>(groupnumber), sanitizeGroupFileName(fileName),
                 QString(), static_cast<uint64_t>(bytes.size), ToxFile::RECEIVING);
    // The id of the file in its packets, which its sender's deletion and the reactions point at.
    file.resumeFileId = fileId;
    // KHANDAQ (0.2.57): who sent a relayed file is what the member who relayed it says (Report).
    file.relayed = wasSynced;
    // KHANDAQ (inbox #137, 04.12.2026): Core gives a relayed file the time on its row (01 03, a
    // preview, a voice note of a serve): where no entry of it is made yet, it stands there.
    if (wasSynced) {
        file.relayedTime = timestamp;
        file.authorUnconfirmed = authorUnconfirmed;
    } else if (sentMs > 0) {
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a live one when it says it was sent.
        file.sentTime = QDateTime::fromMSecsSinceEpoch(sentMs);
    }
    const GroupId writtenIn = groupId;
    groupFiles->read([this, folder, bytes, writtenIn, sender, fileName, file, wasSynced,
                      arrived]() -> Air::FileSteps::Finish {
        const QString filePath = Air::putGroupFile(
            folder, file.fileName, bytes, QString::fromLatin1(file.resumeFileId.toHex().left(16)));
        return [this, writtenIn, sender, fileName, file, wasSynced, arrived, filePath]() {
            // Booked once the write happened, so one that could not be costs nothing. The next
            // file of a group is checked against it: it waited for this one (groupFiles).
            if (!filePath.isEmpty()) {
                groupAutoSavedBytes[writtenIn] += file.progress.getFileSize();
            }
            groupFileWritten(writtenIn, sender, fileName, file, wasSynced, arrived, filePath);
        };
    });
}

void Widget::groupFileWritten(const GroupId& groupId, const ToxPk& sender,
                              const QString& fileName, ToxFile file, bool wasSynced,
                              bool arrived, const QString& filePath)
{
    const QByteArray fileId = file.resumeFileId;
    // As on its way in: one not written, or whose group went or whose sender deleted it
    // meanwhile, makes no entry, and the entry its offer made ends as not come.
    if (filePath.isEmpty() || !groupList->findGroup(groupId)
        || deletedInGroup(groupId, sender, Air::MessageEffect::Anchor::File, fileId)) {
        stopGroupFileArrival(fileId);
        return;
    }
    // KHANDAQ (MED-18): one the person stopped as it was written goes, and its entry stays as the
    // stop left it.
    const int groupnumber = static_cast<int>(groupList->findGroup(groupId)->getId());
    if (groupFileReached(Air::GroupFileStop::Reached::Written, groupnumber, fileId)
        == Air::GroupFileStop::Step::Removed) {
        Air::GroupFileBytes written;
        written.path = filePath;
        dropGroupFileBytes(written);
        return;
    }
    if (!arrived) {
        stopGroupFileArrival(fileId);
    }
    groupFileArrivals.remove(fileId);
    file.setFilePath(filePath);
    file.progress.addSample(file.progress.getFileSize(), QTime::currentTime());

    dispatchGroupFileToChatLog(groupId, sender, file);
    // Once its entry is made, as startGroupFileEntry marks one relayed.
    if (wasSynced && airLocal && !fileId.isEmpty()) {
        airLocal->markRelayed(Air::fileEntryKey(groupId.toString(), fileId));
    }

    // KHANDAQ (external audit 2026-08-21, K-01) — the desktop clause: "renders unverified legacy
    // rows visibly and suppresses notifications for them".
    //
    // The notification half, which is the security-relevant one. A synced row's `sender` is 32 bytes
    // the RELAYING peer chose; nothing authenticated it, and desktop cannot verify it even in
    // principle, because it drops version 0x02 at the parser and has no signed-history consumer. So
    // any group member could make this desktop pop an OS notification attributed to any other
    // member, at will, simply by relaying a fabricated history row. The file itself is still saved
    // and still appears in the chat log — it just no longer interrupts the user under a name nobody
    // stands behind.
    //
    // Live rows are unaffected: toxcore authenticates their sender.
    //
    // KHANDAQ (group notify parity, 2026-11-20): a file whose offer made its entry alerted then
    // (startGroupFileEntry), and not again. A synced file, unlike a relayed text, does not
    // count as unread either: the ids of the files that came are kept in memory only
    // (ngcFileMsgIdSeen), so after a restart the history sync can bring a small file of the last
    // hours again, and each such copy would count once more.
    if (wasSynced) {
        qDebug() << "onGroupFileReceived: synced row, storing without a notification"
                 << "(attribution to" << sender.toString().left(8) << "is unauthenticated)";
    } else if (!arrived) {
        alertGroupFile(groupId, sender, fileName);
    }
}

QString Widget::heldFilesFolder() const
{
    // KHANDAQ (task 18, D9): the second space holds them in its own folder, named by no profile.
    const QString open = Spaces::openFolder();
    if (!open.isEmpty()) {
        return open + QStringLiteral("held");
    }
    return QDir(settings.getPaths().getAppCacheDirPath())
        .filePath(QStringLiteral("held-files/") + profile.getName());
}

bool Widget::leaveGroupFileForTap(int groupnumber, const ToxPk& sender, const QString& fileName,
                                  const Air::GroupFileBytes& bytes, const QDateTime& timestamp,
                                  bool wasSynced, const QByteArray& fileId,
                                  bool authorUnconfirmed, qint64 sentMs)
{
    // A relayed file (history sync) is never ours, whatever key it names.
    const bool ours = !wasSynced
                      && (sender == core->getSelfPublicKey()
                          || sender == core->getGroupSelfPublicKey(groupnumber));
    // KHANDAQ (MED-17): the downloads rule of every group, Khandaq Community's among them
    // (Core::groupFileComesByItself), for a file whole as for one of chunks. KHANDAQ (GRP-09,
    // 10.12.2026): a file of a member hidden here always waits for a tap
    // (docs/DESIGN-group-mentions-hidden.md 3.3 rule 5).
    if (wantedGroupFiles.contains(fileId) || ours
        || (!hidesMember(sender)
            && core->groupFileComesByItself(static_cast<uint32_t>(groupnumber), fileName,
                                            bytes.size))) {
        return false;
    }
    dropGroupFileBytes(bytes);
    // One coming that nobody asked for ends as not come; Download again fetches it.
    if (groupFileArrivals.contains(fileId)) {
        stopGroupFileArrival(fileId);
        return true;
    }
    // Its entry made already waits; one the history keeps is shown already, and a tap fetches it
    // there.
    if (!waitingGroupFiles.contains(fileId) && !groupFileShownBefore(groupnumber, sender, fileId)) {
        qDebug() << "A file of a member waits for a tap," << bytes.size << "bytes";
        startGroupFileEntry(groupnumber, sender, fileName, bytes.size, fileId, true, wasSynced,
                            true, timestamp, authorUnconfirmed, sentMs);
    }
    return true;
}

void Widget::onGroupFileSent(int groupnumber, const QString& fileName, const QString& localPath,
                             qint64 fileSize, const QByteArray& fileId,
                             const QString& replyHeader, qint64 sentMs)
{
    // A file whose chunks went: its entry is there since the first of them.
    const auto sending = groupFileSends.find(fileId);
    if (sending != groupFileSends.end()) {
        const GroupId sentTo = sending->groupId;
        ToxFile file = sending->file;
        groupFileSends.erase(sending);
        file.progress.addSample(file.progress.getFileSize(), QTime::currentTime());
        file.status = ToxFile::FINISHED;
        updateGroupFileInChatLog(sentTo, core->getSelfPublicKey(), file);
        // KHANDAQ (inbox #44): a caption that still waits for it goes.
        if (const auto dispatcher = groupMessageDispatchers.value(sentTo)) {
            dispatcher->fileEnded(fileId);
        }
        return;
    }

    const GroupId& groupId = groupList->id2Key(groupnumber);
    if (!groupList->findGroup(groupId)) {
        return;
    }

    ToxFile file(nextSentGroupFileNumber(), static_cast<uint32_t>(groupnumber),
                 sanitizeGroupFileName(fileName), localPath, static_cast<uint64_t>(fileSize),
                 ToxFile::SENDING);
    file.progress.addSample(file.progress.getFileSize(), QTime::currentTime());
    file.resumeFileId = fileId;
    // KHANDAQ (28.11.2026): the quote of the reply it went as, which the history keeps for it.
    file.replyHeader = replyHeader;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): its entry stands at when it was sent, the
    // time its packet says.
    if (sentMs > 0) {
        file.sentTime = QDateTime::fromMSecsSinceEpoch(sentMs);
    }

    dispatchGroupFileToChatLog(groupId, core->getSelfPublicKey(), file);
}

void Widget::onSentGroupFileWanted(int groupnumber, const QByteArray& chatId,
                                   const QByteArray& fileId)
{
    History* const history = profile.getHistory();
    // KHANDAQ (inbox #106): one the person cancelled is given to nobody, in a later launch too.
    const bool cancelled =
        chatId.size() == GroupId::size && airLocal
        && airLocal->isSendCancelled(Air::fileEntryKey(GroupId(chatId).toString(), fileId));
    if (history != nullptr && chatId.size() == GroupId::size && !cancelled) {
        const History::SentFile sent = history->sentFile(GroupId(chatId), fileId);
        const QFileInfo file(sent.filePath);
        if (!sent.filePath.isEmpty()
            && Air::sentFileServable(file.isFile(), file.size(),
                                     file.lastModified().toMSecsSinceEpoch(), sent.size,
                                     sent.sentMs)) {
            // KHANDAQ (28.11.2026): with the reply it went as, which goes after its BEGIN again.
            const QString replyHeader =
                airLocal ? Air::keptFileReply(*airLocal, GroupId(chatId).toString(), fileId,
                                              QString())
                         : QString();
            core->restoreSentGroupFile(groupnumber, chatId, fileId, sent.fileName, sent.filePath,
                                       sent.size, replyHeader, sent.sentMs);
            return;
        }
        if (!sent.filePath.isEmpty()) {
            qDebug() << "A member asks for" << sent.fileName
                     << "again, which is ours but no longer as it went";
        }
    }
    core->sentGroupFileUnknown(fileId);
}

void Widget::cancelGroupFileSend(const GroupId& groupId, const ToxFile& entry)
{
    const QByteArray fileId = entry.resumeFileId;
    const auto sending = groupFileSends.find(fileId);
    if (fileId.isEmpty() || sending == groupFileSends.end() || sending->groupId != groupId) {
        return;
    }
    // The core first: what it says of a file that went whole or failed meanwhile comes after.
    if (!core->cancelGroupFileSend(fileId)) {
        return;
    }
    if (airLocal) {
        airLocal->markSendCancelled(Air::fileEntryKey(groupId.toString(), fileId));
    }
    ToxFile file = sending->file;
    groupFileSends.erase(sending);
    // The history keeps it as not sent; the entry says so.
    file.status = ToxFile::CANCELED;
    updateGroupFileInChatLog(groupId, core->getSelfPublicKey(), file);
    if (const auto dispatcher = groupMessageDispatchers.value(groupId)) {
        dispatcher->fileEnded(fileId);
    }
}

void Widget::sendGroupFileAgain(const GroupId& groupId, const ToxFile& entry)
{
    const Group* const group = groupList->findGroup(groupId);
    const QByteArray fileId = entry.resumeFileId;
    // One that goes already, a second click before its start among them, is not queued twice.
    if (group == nullptr || fileId.isEmpty() || groupFileSends.contains(fileId)
        || resentGroupFiles.contains(fileId)) {
        return;
    }
    // The file that went, by the rule a member's request for it again follows
    // (onSentGroupFileWanted): where it went from, as long, and not changed since.
    bool same = false;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the time of its row, which the file sent
    // again under its id says again.
    qint64 sentMs = 0;
    if (History* const history = profile.getHistory()) {
        const History::SentFile sent = history->sentFile(groupId, fileId);
        const QFileInfo file(entry.filePath);
        same = !sent.filePath.isEmpty() && sent.filePath == entry.filePath
               && Air::sentFileServable(file.isFile(), file.size(),
                                        file.lastModified().toMSecsSinceEpoch(), sent.size,
                                        sent.sentMs);
        sentMs = sent.sentMs;
    }
    const int number = static_cast<int>(group->getId());
    bool queued = false;
    if (same) {
        resentGroupFiles.insert(fileId);
        queued = core->queueGroupAlbumItem(number, entry.fileName, entry.filePath,
                                           entry.replyHeader, fileId, sentMs);
        if (!queued) {
            resentGroupFiles.remove(fileId);
        }
    } else {
        queued = core->sendGroupFileFromPath(number, entry.fileName, entry.filePath,
                                             entry.replyHeader);
    }
    if (!queued) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                          AirStrings::text(AirStrings::Text::FileGroupNotConnected));
    }
}

void Widget::resumeWaitingGroupFiles(const GroupId& groupId)
{
    const Group* const group = groupList->findGroup(groupId);
    History* const history = profile.getHistory();
    const auto chatLog = groupChatLogs.value(groupId);
    if (group == nullptr || history == nullptr || !chatLog || !core
        || groupFilesResumed.contains(groupId)) {
        return;
    }
    groupFilesResumed.insert(groupId);
    const auto chatHistory = std::static_pointer_cast<ChatHistory>(chatLog);
    const int number = static_cast<int>(group->getId());
    for (const History::SentFile& waiting : history->waitingSentFiles(groupId)) {
        // One this run sends already, or a second pass, is not queued twice.
        if (groupFileSends.contains(waiting.fileId) || resentGroupFiles.contains(waiting.fileId)) {
            continue;
        }
        // Its entry of before, to go on in, also when the conversation has not loaded it.
        chatHistory->holdsSentFileEntry(waiting.fileId, waiting.sentMs);
        // The file it was, by the rule a member's request for it again follows: where it went from,
        // as long, and not changed since (Core::queueWaitingGroupFile); under its id of before, a
        // circle under its tag.
        const QString replyHeader = airLocal ? Air::keptFileReply(*airLocal, groupId.toString(),
                                                                  waiting.fileId, QString())
                                             : QString();
        resentGroupFiles.insert(waiting.fileId);
        const bool queued =
            core->queueWaitingGroupFile(number, waiting.fileName, waiting.filePath, waiting.size,
                                        waiting.sentMs, replyHeader, waiting.fileId);
        if (!queued) {
            resentGroupFiles.remove(waiting.fileId);
        }
        if (queued) {
            qDebug() << "A file of ours a run before did not send whole goes again into group"
                     << number;
            continue;
        }
        // It cannot go on its own: "Not sent", with Send again where its file is still there.
        history->setGroupFileState(groupId, waiting.fileId, ToxFile::BROKEN, ToxFile::SENDING);
        ToxFile entry;
        if (chatHistory->findFileEntry(waiting.fileId, ToxFile::SENDING, &entry)) {
            entry.status = ToxFile::BROKEN;
            updateGroupFileInChatLog(groupId, core->getSelfPublicKey(), entry);
        }
    }
}

void Widget::onGroupFileSendStarted(int groupnumber, const QString& fileName,
                                    const QString& localPath, qint64 fileSize,
                                    const QByteArray& fileId, const QString& replyHeader,
                                    qint64 sentMs)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    // KHANDAQ (task 14): one sent again goes on in its entry of before (sendGroupFileAgain).
    const bool resent = resentGroupFiles.remove(fileId);
    if (!groupList->findGroup(groupId)) {
        return;
    }

    ToxFile file(nextSentGroupFileNumber(), static_cast<uint32_t>(groupnumber),
                 sanitizeGroupFileName(fileName), localPath, static_cast<uint64_t>(fileSize),
                 ToxFile::SENDING);
    file.resumeFileId = fileId;
    // KHANDAQ (28.11.2026): the quote of the reply it goes as, which the history keeps for it.
    file.replyHeader = replyHeader;
    // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): its entry stands at when it was sent, the
    // time its packets say; one sent again keeps the entry of before, of that time.
    if (sentMs > 0) {
        file.sentTime = QDateTime::fromMSecsSinceEpoch(sentMs);
    }
    // INITIALIZING creates the history record, or opens that of before again for one sent again;
    // TRANSMITTING shows the bar, which the chunks move.
    file.status = ToxFile::INITIALIZING;
    file.continued = resent;
    updateGroupFileInChatLog(groupId, core->getSelfPublicKey(), file);
    file.continued = false;
    file.status = ToxFile::TRANSMITTING;
    file.progress.addSample(0, QTime::currentTime());
    updateGroupFileInChatLog(groupId, core->getSelfPublicKey(), file);
    groupFileSends.insert(fileId, GroupFileSend{groupId, file});
}

void Widget::onGroupFileSendProgress(const QByteArray& fileId, qint64 bytesSent)
{
    const auto sending = groupFileSends.find(fileId);
    if (sending == groupFileSends.end()) {
        return;
    }
    sending->file.progress.addSample(static_cast<uint64_t>(bytesSent), QTime::currentTime());
    updateGroupFileInChatLog(sending->groupId, core->getSelfPublicKey(), sending->file);
    // KHANDAQ (inbox #44): the files of the group go: a caption waits on for its own file.
    if (const auto dispatcher = groupMessageDispatchers.value(sending->groupId)) {
        dispatcher->filesMoved();
    }
}

void Widget::onGroupFileOffered(int groupnumber, const QByteArray& fileId)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    if (const auto dispatcher = groupMessageDispatchers.value(groupId)) {
        dispatcher->fileOffered(fileId);
    }
}

void Widget::onGroupFileSendWaiting(const QByteArray& fileId, bool waiting)
{
    const auto sending = groupFileSends.find(fileId);
    if (sending == groupFileSends.end()) {
        return;
    }
    if (waiting) {
        // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "A file that waits"): it wakes the members away as it begins to wait.
        wakeForGroupFile(sending->groupId, sending->file.fileName, fileId);
    }
    ToxFile& file = sending->file;
    if (waiting) {
        // Nobody in the group to send it to: the entry says it waits for someone.
        file.status = ToxFile::PAUSED;
    } else {
        // It goes again from its start (Air::GroupFileQueue::setMembers), and the bar with it.
        file.status = ToxFile::TRANSMITTING;
        file.progress = ToxFileProgress(file.progress.getFileSize());
        file.progress.addSample(0, QTime::currentTime());
    }
    updateGroupFileInChatLog(sending->groupId, core->getSelfPublicKey(), file);
}

void Widget::onGroupFileSendFailed(const QByteArray& fileId)
{
    const auto sending = groupFileSends.find(fileId);
    if (sending == groupFileSends.end()) {
        return;
    }
    const GroupId sentTo = sending->groupId;
    ToxFile file = sending->file;
    groupFileSends.erase(sending);
    // The history keeps it as not sent; the entry says so.
    file.status = ToxFile::BROKEN;
    updateGroupFileInChatLog(sentTo, core->getSelfPublicKey(), file);
    // KHANDAQ (inbox #44): its caption goes all the same, as words of their own.
    if (const auto dispatcher = groupMessageDispatchers.value(sentTo)) {
        dispatcher->fileEnded(fileId);
    }
}

void Widget::onGroupFileArrivalStarted(int groupnumber, const ToxPk& sender,
                                       const QString& fileName, qint64 fileSize,
                                       const QByteArray& fileId, qint64 sentMs)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    const auto known = groupFileArrivals.find(fileId);
    if (known != groupFileArrivals.end()) {
        if (known->groupId == groupId && (sender.isEmpty() || known->sender == sender)) {
            // Its BEGIN again, from a sender that starts it over: the bar starts over with it.
            ToxFile& file = known->file;
            file.progress = ToxFileProgress(static_cast<uint64_t>(fileSize));
            file.progress.addSample(0, QTime::currentTime());
            updateGroupFileInChatLog(known->groupId, known->sender, file);
            return;
        }
        // Another member declares it now: the entry of the first ends, and this one is new.
        stopGroupFileArrival(fileId);
        stoppedGroupFileArrivals.remove(fileId);
    } else if (groupFileReached(Air::GroupFileStop::Reached::Offer, groupnumber, fileId)
               == Air::GroupFileStop::Step::Dropped) {
        // KHANDAQ (MED-18): its entry ended as the person stopped it meanwhile, and it makes no
        // other: the core handed its BEGIN on before the stop.
        return;
    }
    startGroupFileEntry(groupnumber, sender, fileName, fileSize, fileId, false, false, false,
                        QDateTime(), false, sentMs);
}

void Widget::startGroupFileEntry(int groupnumber, const ToxPk& sender, const QString& fileName,
                                 qint64 fileSize, const QByteArray& fileId, bool whole,
                                 bool relayed, bool waitsTap, const QDateTime& relayedTime,
                                 bool authorUnconfirmed, qint64 sentMs)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    // No entry for a file whose sender toxcore cannot name yet, nor one its sender deleted:
    // onGroupFileReceived makes its entry, or drops it, once it is here. KHANDAQ (GRP-09): one of
    // a member hidden here has its entry, which the log does not show.
    if (fileId.isEmpty() || sender.isEmpty() || !groupList->findGroup(groupId)
        || deletedInGroup(groupId, sender, Air::MessageEffect::Anchor::File, fileId)) {
        return;
    }
    ToxFile file(nextReceivedGroupFileNumber(), static_cast<uint32_t>(groupnumber),
                 sanitizeGroupFileName(fileName), QString(), static_cast<uint64_t>(fileSize),
                 ToxFile::RECEIVING);
    file.resumeFileId = fileId;
    // KHANDAQ (0.2.57): who sent a relayed file is what the member who relayed it says (Report).
    file.relayed = relayed;
    // KHANDAQ (inbox #137, 04.12.2026): and it stands at the time on its row, not at now.
    if (relayed) {
        file.relayedTime = relayedTime;
        // KHANDAQ (05.12.2026, K-01): and names nobody when another member relayed it.
        file.authorUnconfirmed = authorUnconfirmed;
    } else if (sentMs > 0) {
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a live one is dated by when its first
        // packet says it was sent, never later than it came, and stands at when it came.
        file.sentTime = QDateTime::fromMSecsSinceEpoch(sentMs);
    }
    // One that stopped coming before has its entry of then back, as its BEGIN comes again. A whole
    // one makes its own, as it did once written: a member's copy relayed from the history never
    // takes the entry of the live file of its id.
    const bool entryOfBefore = !whole && stoppedGroupFileArrivals.remove(fileId);
    file.continued = entryOfBefore;
    // INITIALIZING creates the history record; TRANSMITTING shows the bar, which the chunks move,
    // and which is full for one whose bytes are all here until it is written.
    file.status = ToxFile::INITIALIZING;
    updateGroupFileInChatLog(groupId, sender, file);
    file.continued = false;
    if (waitsTap) {
        // KHANDAQ (inbox #106, task 14): it waits for Accept, its size on its entry.
        waitingGroupFiles.insert(fileId, GroupFileArrival{groupId, sender, file});
    } else {
        file.status = ToxFile::TRANSMITTING;
        file.progress.addSample(whole ? file.progress.getFileSize() : 0, QTime::currentTime());
        updateGroupFileInChatLog(groupId, sender, file);
        groupFileArrivals.insert(fileId, GroupFileArrival{groupId, sender, file});
    }
    // KHANDAQ (0.2.57, review): once the entry of a relayed file is made, the local store marks
    // it, so a Report on it names nobody in a later launch too (GroupChatForm::prepareReport),
    // one that ends as not come included.
    if (relayed) {
        if (airLocal) {
            airLocal->markRelayed(Air::fileEntryKey(groupId.toString(), fileId));
        }
        // KHANDAQ (K-01): a synced row alerts nobody and counts nothing (groupFileWritten).
        return;
    }
    // KHANDAQ (group notify parity, 2026-11-20): a file of a member alerts once, as its entry
    // shows, as a file of a person does once it is offered (onFileReceiveRequested), not when the
    // last of its chunks came, minutes later for a large one: onGroupFileReceived says nothing of
    // a file whose entry its offer made. One that goes on in its entry of before is no news, as
    // between two people. A live file comes only from the member toxcore vouches for.
    if (!entryOfBefore) {
        alertGroupFile(groupId, sender, fileName);
    }
}

void Widget::onGroupFileArrivalProgress(const QByteArray& fileId, qint64 bytesReceived)
{
    const auto arrival = groupFileArrivals.find(fileId);
    if (arrival == groupFileArrivals.end()) {
        return;
    }
    arrival->file.progress.addSample(static_cast<uint64_t>(bytesReceived), QTime::currentTime());
    updateGroupFileInChatLog(arrival->groupId, arrival->sender, arrival->file);
}

void Widget::onGroupFileArrivalFailed(const QByteArray& fileId)
{
    // KHANDAQ (task 14, desktop part 2): one a tap asked for (Accept, Download again, a file of
    // Khandaq Community over 200 MiB) that its sender did not send is said so, by their name: they
    // may have it no more, or be away. The words of a file of a person asked for again
    // (docs/LARGE-FILES.md section 10); it stays wanted, so a later offer of it is still taken.
    const bool asked = wantedGroupFiles.contains(fileId);
    const auto arrival = groupFileArrivals.constFind(fileId);
    if (arrival != groupFileArrivals.constEnd()
        && Air::LargeFiles::tellsNotSent(asked, arrival->file.progress.getBytesSent())) {
        const Group* const g = groupList->findGroup(arrival->groupId);
        const auto form = groupChatForms.value(arrival->groupId);
        if (g != nullptr) {
            const QString member = Names::isolate(g->getDisplayedName(arrival->sender));
            AirToast::post(form ? static_cast<QWidget*>(form.data()) : static_cast<QWidget*>(this),
                           AirStrings::text(AirStrings::Text::FileNotSentAgain).arg(member));
        }
    }
    stopGroupFileArrival(fileId);
}

void Widget::pushGroupFileRule()
{
    const qint64 limit = static_cast<qint64>(settings.getMaxAutoAcceptSize());
    core->setGroupFileRule(Air::attachmentMode(settings.getAutoSaveEnabled(), limit), limit);
}

void Widget::onGroupFileWanted(const GroupId& groupId, const ToxFile& entry, bool wanted)
{
    const QByteArray fileId = entry.resumeFileId;
    Group* const g = groupList->findGroup(groupId);
    if (g == nullptr || fileId.isEmpty() || entry.direction != ToxFile::RECEIVING) {
        return;
    }
    const int groupnumber = static_cast<int>(g->getId());
    // Its entry in this run, which waits or moves; otherwise the one the history keeps.
    const auto waiting = waitingGroupFiles.constFind(fileId);
    const auto moving = groupFileArrivals.constFind(fileId);
    const bool current = waiting != waitingGroupFiles.constEnd() || moving != groupFileArrivals.constEnd();
    const GroupFileArrival now = waiting != waitingGroupFiles.constEnd() ? waiting.value()
                                 : moving != groupFileArrivals.constEnd() ? moving.value()
                                                                          : GroupFileArrival();
    ToxPk sender = now.sender;
    if (sender.isEmpty()) {
        const auto chatLog = groupChatLogs.constFind(groupId);
        if (chatLog != groupChatLogs.constEnd()) {
            sender = std::static_pointer_cast<ChatHistory>(chatLog.value())->receivedFileSender(fileId);
        }
    }
    if (sender.isEmpty()) {
        qWarning() << "onGroupFileWanted: who sent the file is not known";
        return;
    }
    // The entry it goes on in: the one in this run keeps its number; one that ended takes a new
    // one and comes back (ToxFile::continued).
    ToxFile file = current ? now.file : entry;
    if (!wanted) {
        core->stopGroupFile(groupnumber, fileId);
        waitingGroupFiles.remove(fileId);
        groupFileArrivals.remove(fileId);
        wantedGroupFiles.remove(fileId);
        if (!current) {
            return;
        }
        // The history keeps it as not come; the entry offers Download again.
        file.status = ToxFile::CANCELED;
        updateGroupFileInChatLog(groupId, sender, file);
        return;
    }
    const qint64 size = static_cast<qint64>(entry.progress.getFileSize());
    const Core::GroupFileFetch fetch =
        core->fetchGroupFile(groupnumber, sender, fileId, entry.fileName, size);
    if (!fetch.started) {
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 7): without room, over the group's chat.
        if (fetch.neededBytes > 0) {
            const QSharedPointer<GroupChatForm> form = groupChatForms.value(groupId);
            AirToast::post(form ? static_cast<QWidget*>(form.data()) : static_cast<QWidget*>(this),
                           AirStrings::fileNoSpaceText(entry.fileName, fetch.neededBytes,
                                                       fetch.freeBytes, Translator::locale()));
        }
        return;
    }
    waitingGroupFiles.remove(fileId);
    stoppedGroupFileArrivals.remove(fileId);
    wantedGroupFiles.insert(fileId);
    if (moving != groupFileArrivals.constEnd()) {
        return;
    }
    if (!current) {
        file = ToxFile(nextReceivedGroupFileNumber(), static_cast<uint32_t>(groupnumber),
                       entry.fileName, QString(), static_cast<uint64_t>(size), ToxFile::RECEIVING);
        file.resumeFileId = fileId;
        file.relayed = entry.relayed;
        file.continued = true;
        file.status = ToxFile::INITIALIZING;
        updateGroupFileInChatLog(groupId, sender, file);
        file.continued = false;
    }
    file.status = ToxFile::TRANSMITTING;
    file.progress = ToxFileProgress(static_cast<uint64_t>(size));
    file.progress.addSample(0, QTime::currentTime());
    updateGroupFileInChatLog(groupId, sender, file);
    groupFileArrivals.insert(fileId, GroupFileArrival{groupId, sender, file});
}

/**
 * @brief 0.2.57: the entry of a file that came in part ends: the history keeps it as not come,
 * and the entry says the download stopped. A file that comes again later has that entry back.
 */
void Widget::stopGroupFileArrival(const QByteArray& fileId)
{
    const auto arrival = groupFileArrivals.find(fileId);
    if (arrival == groupFileArrivals.end()) {
        return;
    }
    const GroupFileArrival stopped = arrival.value();
    groupFileArrivals.erase(arrival);
    ToxFile file = stopped.file;
    file.status = ToxFile::BROKEN;
    updateGroupFileInChatLog(stopped.groupId, stopped.sender, file);
    stoppedGroupFileArrivals.insert(fileId);
}

void Widget::onGroupPeerNameChanged(uint32_t groupnumber, const ToxPk& peerPk, const QString& newName)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    Group* g = groupList->findGroup(groupId);
    if (!g) {
        // A late signal for a group that is gone from the list: nothing to update.
        qWarning() << "onGroupPeerNameChanged: no group for number" << groupnumber;
        return;
    }

    // The name as it came: the group shows it cleaned (Group::updateUsername).
    g->updateUsername(peerPk, newName);
}

void Widget::onGroupTitleChanged(uint32_t groupnumber, const QString& author, const QString& title,
                                 const ToxPk& authorKey)
{
    const GroupId& groupId = groupList->id2Key(groupnumber);
    Group* g = groupList->findGroup(groupId);
    if (!g) {
        // A late signal for a group that is gone from the list: nothing to update.
        qWarning() << "onGroupTitleChanged: no group for number" << groupnumber;
        return;
    }

    GroupWidget* widget = groupWidgets[groupId];
    if (widget->isActive()) {
        setWindowTitle(Air::Community::groupTitle(groupId.getByteArray(), title));
    }

    g->setTitle(author, title, authorKey);
    chatListWidget->itemsChanged();
}

void Widget::titleChangedByUser(const QString& title)
{
    const auto* group = qobject_cast<Group*>(sender());
    assert(group != nullptr);
    emit changeGroupTitle(group->getId(), title);
}

void Widget::onGroupTitleChangeFailed(uint32_t groupnumber)
{
    const auto& groupId = groupList->id2Key(groupnumber);
    // A failure queued before the group went has nowhere to show (discardGroup).
    const QSharedPointer<GroupChatForm> form = groupChatForms.value(groupId);
    if (!form) {
        return;
    }
    // KHANDAQ (inbox #13, 27.11): the group kept its title (Group::setName), and the error says
    // why, over its conversation while that shows, as its other changes refused do.
    QWidget* const anchor = form->isVisible() ? static_cast<QWidget*>(form.data()) : this;
    AirDialog::notice(anchor, AirStrings::text(AirStrings::Text::ErrorGroupRenameTitle),
                      AirStrings::text(AirStrings::Text::GroupChangeFailed));
}

void Widget::removeGroup(Group* g, bool fake)
{
    assert(g);
    if (!fake) {
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8): the question of Leave the group, or of
        // Delete for a group we left, as the dossier and the menu of the row ask them. It asked with a
        // check box and took the group off the list either way.
        askLeaveGroup(g->getPersistentId());
        return;
    }
    discardGroup(g, fake, false);
}

void Widget::askLeaveGroup(const GroupId& groupId)
{
    const Group* const group = groupList->findGroup(groupId);
    if (!group) {
        return;
    }
    if (group->isLeft()) {
        AirGroupDossier::askDelete(this, group->getDisplayedName(),
                                   [this, groupId] { deleteGroup(groupId); });
        return;
    }
    // The key lets nobody back into a group by invitation only.
    const bool open = core->isGroupPublic(static_cast<int>(group->getId()));
    AirGroupDossier::askLeave(this, group->getDisplayedName(), open,
                              [this, groupId](bool keepHistory) { leaveGroup(groupId, keepHistory); });
}

void Widget::leaveGroup(const GroupId& groupId, bool keepHistory)
{
    Group* const g = groupList->findGroup(groupId);
    if (!g || g->isLeft()) {
        return;
    }
    if (keepHistory) {
        keepLeftGroup(g);
        return;
    }
    // Rule 3: as Leave and keep the history, then the group goes as Delete takes it.
    deleteGroup(groupId);
}

void Widget::deleteGroup(const GroupId& groupId)
{
    Group* const g = groupList->findGroup(groupId);
    if (!g) {
        return;
    }
    // KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): its files go from this device
    // with it, read while their rows are here.
    QVector<History::ChatFile> files;
    History* const history = profile.getHistory();
    if (history) {
        files = history->chatFiles(groupId);
        history->removeChatHistory(groupId);
    }
    // Those under way stop first, while the group has its number: what comes of one goes with its
    // scratch file, and one of ours never goes on.
    if (!g->isLeft()) {
        core->dropGroupFileArrivals(static_cast<int>(g->getId()));
        for (const History::ChatFile& file : qAsConst(files)) {
            if (file.direction == ToxFile::SENDING) {
                core->cancelGroupFileSend(file.fileId);
            }
        }
    }
    // Left first while we are in it (discardGroup).
    discardGroup(g, false, true);
    // Then its files, once nothing of its chat shows or plays them.
    if (history) {
        Air::ChatFiles::removeGone(*history, groupId, files,
                                   Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);
    }
}

void Widget::keepLeftGroup(Group* g)
{
    const GroupId groupId = g->getPersistentId();
    const auto groupnumber = g->getId();
    // Before the leave: whether its dossier shows its key once it is left.
    const bool sharesKey = core->isGroupPublic(static_cast<int>(groupnumber));
    // As discardGroup: the texts that wait for the group go no more; they fail, and their rows stay
    // with the history.
    if (const auto dispatcher = groupMessageDispatchers.value(groupId)) {
        dispatcher->dropWaiting(true);
    }
    // KHANDAQ (task 19 B): its marks go, as the place it was read at (rule 7).
    if (badgeBook) {
        badgeBook->clear(groupId.toString());
    }
    // The leave notice, then tox_group_leave; toxcore may give the number to the next group joined.
    core->removeGroup(static_cast<int>(groupnumber));
    groupList->unbindGroupNumber(groupnumber, groupId);
    g->setLeft(true);
    if (airLocal) {
        // Its mute and the private messages with its members go; the members it knew stay for its
        // dossier, the marks of its private entries with its history.
        airLocal->forgetGroup(groupId.toString(), true);
        // KHANDAQ (0.2.57): Khandaq Community, left, is never joined by itself again.
        airLocal->noteGroupLeft(groupId.getByteArray());
        airLocal->keepLeftGroup(groupId.toString(), g->getDisplayedName(), sharesKey);
    }
    // KHANDAQ (inbox #137): a join again is a new member's (rule 8).
    if (newMemberHistory) {
        newMemberHistory->onLeft(groupId.getByteArray());
    }
    // KHANDAQ (task 16, stage 3, part 2): and its wallpaper.
    settings.resetChatWallpaperOf(groupId.toString());
    // KHANDAQ (0.2.57): the files that came and wait for a tap can no longer be fetched.
    for (auto it = groupFileArrivals.begin(); it != groupFileArrivals.end();) {
        it = it->groupId == groupId ? groupFileArrivals.erase(it) : std::next(it);
    }
    if (const auto widget = groupWidgets.value(groupId)) {
        widget->updateStatusLight();
    }
}

void Widget::discardGroup(Group* g, bool fake, bool historyRemoved)
{
    assert(g);
    // A copy: the group, and the id it holds, are deleted on the way.
    const GroupId groupId = g->getPersistentId();
    const auto groupnumber = g->getId();
    auto groupWidgetIt = groupWidgets.find(groupId);
    if (groupWidgetIt == groupWidgets.end()) {
        qWarning() << "Tried to remove group" << groupnumber << "but GroupWidget doesn't exist";
        return;
    }
    // 0.2.56: the texts that wait for the group go no more, nor at the end of a grace that runs.
    // A group left or deleted takes them along: they fail, so that no later start or join of it
    // sends them. Not once its history went with their rows: the mark refers to its row
    // (broken_messages), and one that fails keeps the database inside its transaction.
    if (const auto dispatcher = groupMessageDispatchers.value(groupId)) {
        dispatcher->dropWaiting(!fake && !historyRemoved);
    }
    // KHANDAQ (task 19 B, 03.12.2026): a group left or deleted takes its marks along (§2.3).
    if (!fake && badgeBook) {
        badgeBook->clear(groupId.toString());
    }
    auto widget = groupWidgetIt.value();
    widget->setAsInactiveChatroom();
    if (static_cast<GenericChatroomWidget*>(widget) == activeChatroomWidget) {
        activeChatroomWidget = nullptr;
        showNoChat();
    }

    groupList->removeGroup(groupId, fake);
    ContentDialog* contentDialog = contentDialogManager->getGroupDialog(groupId);
    if (contentDialog != nullptr) {
        contentDialog->removeGroup(groupId);
    }

    if (!fake) {
        // KHANDAQ (GRP-19): a group we left has nothing more to leave (section 8, rule 5).
        if (!g->isLeft()) {
            core->removeGroup(groupnumber);
        }
        // Its mute and the private messages with its members leave with it.
        if (airLocal) {
            airLocal->forgetGroup(groupId.toString());
            airLocal->forgetLeftGroup(groupId.toString());
            // KHANDAQ (29.11.2026, P0): the marks of its private entries only with its history. Kept
            // without them, those entries were shown as messages of the group once it was joined
            // again, and their Reply and Quote went to every member.
            if (historyRemoved) {
                airLocal->forgetPrivateEntries(groupId.toString());
            }
            // KHANDAQ (0.2.57): Khandaq Community, left, is never joined by itself again.
            airLocal->noteGroupLeft(groupId.getByteArray());
        }
        // KHANDAQ (inbox #137, 04.12.2026): and what the history for new members kept for it: a
        // join again is a new member's (rule 8).
        if (newMemberHistory) {
            newMemberHistory->onLeft(groupId.getByteArray());
        }
        // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 28): and the state of its list,
        // which Leave and keep the history keeps.
        if (groupHiddenList) {
            groupHiddenList->onDeleted(groupId.getByteArray());
        }
        unpinGoneChat(AirSource::groupEntryId(groupId));
        // KHANDAQ (task 16, stage 3, part 2): a group left or deleted takes its wallpaper along; a
        // contact's goes with its settings (Settings::removeFriendSettings).
        settings.resetChatWallpaperOf(groupId.toString());
    }
    // KHANDAQ (0.2.57): the files that came go with its conversation.
    for (auto it = groupFileArrivals.begin(); it != groupFileArrivals.end();) {
        it = it->groupId == groupId ? groupFileArrivals.erase(it) : std::next(it);
    }
    chatListWidget->removeGroupWidget(widget); // deletes widget

    groupWidgets.remove(groupId);
    auto groupChatFormIt = groupChatForms.find(groupId);
    if (groupChatFormIt == groupChatForms.end()) {
        qWarning() << "Tried to remove group" << groupnumber << "but GroupChatForm doesn't exist";
        return;
    }
    groupChatForms.erase(groupChatFormIt);
    groupAlertConnections.remove(groupId);
    // The chat log holds the dispatcher, and both the group. The callbacks of the texts it put in
    // the history run on the database thread and use it: the ones still queued run first.
    if (History* const history = profile.getHistory()) {
        history->sync();
    }
    groupChatLogs.remove(groupId);
    groupMessageDispatchers.remove(groupId);

    delete g;
    if (contentLayout && contentLayout->mainHead->layout()->isEmpty()) {
        showNoChat();
    }
}

void Widget::removeGroup(const GroupId& groupId)
{
    removeGroup(groupList->findGroup(groupId));
}

Group* Widget::createGroup(uint32_t groupnumber, const GroupId& groupId, const QString* leftName)
{
    assert(core != nullptr);
    const bool left = leftName != nullptr;
    // KHANDAQ (0.2.57): Khandaq Community here, however it came, is never joined by itself again.
    if (!left && airLocal && airLocal->noteGroupHere(groupId.getByteArray())) {
        qDebug() << "Khandaq Community is here: it is never joined by itself again";
    }

    Group* g = groupList->findGroup(groupId);
    if (g) {
        if (left) {
            // toxcore holds it: we are in it again.
            return g;
        }
        // Same persistent group rejoined: the tox group number may have
        // changed (friend-assisted rejoin replaces the instance), rebind it.
        groupList->updateGroupNumber(groupnumber, groupId);
        g->setToxGroupNum(static_cast<int>(groupnumber));
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 4): a group we left with its history
        // and join again is the same chat: its history stays, and we are a member again.
        if (g->isLeft()) {
            g->setLeft(false);
            if (airLocal) {
                airLocal->forgetLeftGroup(groupId.toString());
            }
            if (const auto widget = groupWidgets.value(groupId)) {
                widget->updateStatusLight();
            }
        }
        const QString realName = core->getGroupName(static_cast<int>(groupnumber));
        if (!realName.isEmpty()) {
            g->setTitle(QString(), realName);
        }
        return g;
    }

    // prefer the real NGC group name; "Group" with the start of its key is only a fallback until
    // the shared state arrives, the same one Core gives a group that has no name
    QString groupName = left ? *leftName : core->getGroupName(static_cast<int>(groupnumber));
    if (groupName.isEmpty()) {
        //: Name of a group until its own name arrives; %1 is the start of the group key
        groupName = tr("Group %1").arg(groupId.toString().left(8));
    }
    const bool enabled = !left && core->getGroupAvEnabled(groupnumber);
    // KHANDAQ (beta feedback 2026-11-22): our name in this group, which may be its own.
    const auto selfNameIn = [this](uint32_t number) {
        const QString name = core->getGroupSelfName(static_cast<int>(number));
        return name.isEmpty() ? core->getUsername() : name;
    };
    Group* newgroup = groupList->addGroup(*core, groupnumber, groupId, groupName, enabled,
                                          left ? core->getUsername() : selfNameIn(groupnumber),
                                          *friendList);
    assert(newgroup);
    if (left) {
        // KHANDAQ (GRP-19): no toxcore number; its chat reads it as one we left from the start.
        groupList->unbindGroupNumber(groupnumber, groupId);
        newgroup->setLeft(true);
    }

    if (enabled) {
        connect(newgroup, &Group::userLeft, [=](const ToxPk& user){
            CoreAV *av = core->getAv();
            assert(av);
            av->invalidateGroupCallPeerSource(*newgroup, user);
        });
    }
    auto rawChatroom = new GroupChatroom(newgroup, contentDialogManager.get(), *friendList);
    std::shared_ptr<GroupChatroom> chatroom(rawChatroom);

    const auto compact = settings.getCompactLayout();
    auto widget = new GroupWidget(chatroom, compact, settings, style);
    auto messageProcessor = MessageProcessor(*groupMessageProcessorParams);
    auto messageDispatcher =
        std::make_shared<GroupMessageDispatcher>(*newgroup, std::move(messageProcessor), *core,
                                                 *core);
    // KHANDAQ (UX-1, 03.12.2026): before the history sends what waited (ChatHistory).
    messageDispatcher->setSelfOnline(ownNodeOnline);

    auto history = profile.getHistory();
    // Note: We do not have to connect the message dispatcher signals since
    // ChatHistory hooks them up in a very specific order
    auto chatHistory =
        std::make_shared<ChatHistory>(*newgroup, history, *core, settings, *messageDispatcher,
                                      *friendList, *groupList, airLocal);
    // KHANDAQ (17.12.2026, GRP-06): Clear history takes the files of the group that go.
    chatHistory->setFilesGo(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()), letGoOfFile);
    // KHANDAQ (task 31, docs/AUTO-DELETE.md sections 5.2 and 6): the ends of the group's messages,
    // and the end of a text of ours right after it went; never in Khandaq Community.
    if (autoDelete && !Air::Community::isCommunity(groupId.getByteArray())) {
        chatHistory->setAutoDelete(autoDelete);
        messageDispatcher->setAfterSend([this, groupId](const Message& message) {
            const Group* const group = groupList->findGroup(groupId);
            if (!autoDelete || !group || message.wireId.size() != 4) {
                return;
            }
            const int number = static_cast<int>(group->getId());
            const QString self = core->getSelfPublicKey().toString();
            Air::AutoDelete::Message ours;
            ours.chat = Air::AutoDelete::People::groupChat(groupId.toString());
            ours.kind = Air::AutoDelete::kindText;
            ours.author = self;
            ours.ours = true;
            ours.timeMs = message.timestamp.toMSecsSinceEpoch();
            ours.arrivedMs = ours.timeMs;
            ours.anchor = message.wireId + QByteArray(Air::AutoDelete::anchorLength - 4, '\0');
            ours.entry = Air::textEntryKey(groupId.toString(), self, ours.timeMs);
            const QByteArray packet =
                autoDelete->ownGroupTextWent(ours, core->getGroupSelfPublicKey(number).toString());
            if (!packet.isEmpty()) {
                core->sendGroupCustomPacket(number, packet);
            }
        });
    }

    // KHANDAQ (group notify parity, 2026-11-20): a text a member relayed from the history of the
    // group (synced) was written while this computer slept or was offline. It counts as unread,
    // and a mention of us marks the row, as a live text does, muted group or not; but it makes no
    // sound, notification or blink (Air::groupEntryNotifies). The history tells only of one it did
    // not keep already (ChatHistory::syncedMessageAdded), so what was read before counts nothing.
    const auto alertGroupText = [this, groupId](const ToxPk& author, const Message& message,
                                                bool synced) {
        auto isTargeted = std::any_of(message.metadata.begin(), message.metadata.end(),
                                      [](MessageMetadata metadata) {
                                          return metadata.type == MessageMetadataType::selfMention;
                                      });
        // KHANDAQ (GRP-08, GRP-09, 10.12.2026): docs/DESIGN-group-mentions-hidden.md: a hidden
        // member's text is kept read and tells nobody; with Only when someone mentions you on,
        // one that does not mention us counts without a sound or a notification.
        Air::GroupAttention::Arrival arrival;
        arrival.kind = Air::GroupAttention::Kind::Text;
        arrival.mentionsUs = isTargeted;
        arrival.relayed = synced;
        arrival.mentionsOnly = !settings.getGroupAlwaysNotify();
        arrival.hidden = hidesMember(author);
        const Air::GroupAttention::Attention attention =
            Air::GroupAttention::attentionOf(arrival);
        if (!attention.counts) {
            return;
        }
        // KHANDAQ (30.11.2026): the caption of an album that alerted already alerts nobody. A
        // synced row alerts nobody anyway, as the items it came with.
        if (!synced) {
            Air::Location place;
            const bool plain = !message.isAction && !Air::messageLocation(message.content, place)
                               && !Air::plainMessageBody(message.content).trimmed().isEmpty();
            // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): nor does the line of a
            // forwarded file, its author's first text within 5 s of it that opens with a header.
            const qint64 nowMs = QDateTime::currentMSecsSinceEpoch();
            if (!albumAlerts.groupText(groupId.toString(), author.toString(), plain, nowMs).alerts
                || !lineAlerts.groupText(groupId.toString(), author.toString(), !plain,
                                         message.content, nowMs)) {
                // Silent, but a mention of us in it still marks the row.
                Group* const group = isTargeted ? groupList->findGroup(groupId) : nullptr;
                if (group) {
                    group->setMentionedFlag(true);
                }
                return;
            }
        }
        // KHANDAQ (task 31): the entry the alert speaks of, as the auto-delete names it.
        const bool alerted =
            newGroupMessageAlert(groupId, author, AirStrings::messageWords(message.content),
                                 attention.notifies, synced, isTargeted, false,
                                 Air::textEntryKey(groupId.toString(), author.toString(),
                                                   message.timestamp.toMSecsSinceEpoch()));
        // The row carries an @ until the group is opened (GroupChatroom::resetEventFlags).
        if (alerted && isTargeted) {
            if (Group* group = groupList->findGroup(groupId)) {
                group->setMentionedFlag(true);
            }
        }
    };
    auto notifyReceivedCallback = [alertGroupText](const ToxPk& author, const Message& message) {
        alertGroupText(author, message, false);
    };

    auto notifyReceivedConnection =
        connect(messageDispatcher.get(), &IMessageDispatcher::messageReceived, notifyReceivedCallback);
    groupAlertConnections.insert(groupId, notifyReceivedConnection);
    connect(chatHistory.get(), &ChatHistory::syncedMessageAdded, this,
            [alertGroupText](const ToxPk& author, const Message& message) {
                alertGroupText(author, message, true);
            });

    auto form = new GroupChatForm(*core, newgroup, *chatHistory, *messageDispatcher,
        settings, *documentCache, *smileyPack, style, *messageBoxManager, *friendList, *groupList);
    connect(&settings, &Settings::nameColorsChanged, form, &GenericChatForm::setColorizedNames);
    form->setColorizedNames(settings.getEnableGroupChatsColor());
    form->setAir(airLocal, airSource);
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): our reactions and texts here may wake the members away.
    connect(form, &GroupChatForm::groupReactionAdded, this,
            [this, groupId](const QByteArray& author, const QByteArray& anchor, const QString& emoji,
                            const QString& kind, const QString& words) {
                wakeForGroupReaction(groupId, author, anchor, emoji, kind, words);
            });
    connect(messageDispatcher.get(), &GroupMessageDispatcher::textWentAtOnce, this,
            [this, groupId](const Message& message) { wakeForGroupText(groupId, message, false); });
    connect(messageDispatcher.get(), &GroupMessageDispatcher::textBeganToWait, this,
            [this, groupId](const Message& message) { wakeForGroupText(groupId, message, true); });
    // KHANDAQ (task 31): our own timer here and the line under the menu; none in Khandaq Community.
    if (!Air::Community::isCommunity(groupId.getByteArray())) {
        form->setAutoDelete(autoDelete);
    }
    // KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions
    // of us here, by the key the group knows us by now.
    const QString groupEntry = AirSource::groupEntryId(groupId);
    chatHistory->setBadgeBook(
        badgeBook,
        [this, groupId] {
            const Group* const known = groupList->findGroup(groupId);
            return known ? core->getGroupSelfPublicKey(static_cast<int>(known->getId())) : ToxPk();
        },
        [this, groupEntry](qint64 timeMs) {
            return airSource && airSource->unreadAt(groupEntry, timeMs);
        });
    form->setBadges(badgeBook, groupId.toString());
    // KHANDAQ (wave 1, 30.11.2026): Forward of its messages chooses the chat they go to.
    connect(form, &GenericChatForm::forwardRequested, this,
            [this, form](const QVector<Air::ForwardItem>& items, bool withFiles,
                         const QString& privateOf) {
                forwardMessages(form, items, withFiles, privateOf);
            });
    // The form goes with the group, so leaving waits until the dossier's click is over.
    connect(form, &GroupChatForm::leaveRequested, this, &Widget::leaveGroup, Qt::QueuedConnection);
    // KHANDAQ (GRP-19): Delete in the dossier of a group we left.
    connect(form, &GroupChatForm::deleteRequested, this, &Widget::deleteGroup, Qt::QueuedConnection);
    connect(form, &GroupChatForm::passwordAsked, this, &Widget::askGroupPassword);
    connect(form, &GroupChatForm::clearHistoryRequested, this, &Widget::clearGroupHistory);
    // KHANDAQ (inbox #137, 04.12.2026): the founder chose the history for new members.
    if (newMemberHistory) {
        connect(form, &GroupChatForm::newMemberHistoryChosen, newMemberHistory,
                &NewMemberHistoryService::onSettingChosen);
    }
    // KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list. The
    // switch shows the change once the service holds it; a change refused says why, over the
    // conversation while it shows, as the group's other settings refused do.
    if (groupHiddenList) {
        const QPointer<GroupChatForm> hidingForm(form);
        connect(form, &GroupChatForm::hiddenListChosen, this,
                [this, hidingForm](const QByteArray& chatId, bool hidden) {
                    using Change = GroupHiddenListService::Change;
                    using AirStrings::Text;
                    const Change done = groupHiddenList->change(chatId, hidden);
                    if (done == Change::Done || done == Change::Same || !hidingForm) {
                        return;
                    }
                    hidingForm->hiddenListChanged();
                    QWidget* const anchor =
                        hidingForm->isVisible() ? static_cast<QWidget*>(hidingForm.data()) : this;
                    AirDialog::notice(anchor, AirStrings::text(Text::ErrorGroupSettingTitle),
                                      AirStrings::text(done == Change::NotConnected
                                                           ? Text::GroupSettingsOffline
                                                           : Text::GroupChangeFailed));
                });
    }
    // KHANDAQ (inbox #13, 27.11): the list's menu offers Rename as the dossier does.
    const QPointer<GroupChatForm> renamesForm(form);
    widget->setRenameOffered([renamesForm] { return renamesForm && renamesForm->offersRename(); });
    connect(form, &GroupChatForm::groupFileSendCancelled, this, &Widget::cancelGroupFileSend);
    connect(form, &GroupChatForm::groupFileSentAgain, this, &Widget::sendGroupFileAgain);
    connect(form, &GroupChatForm::groupFileWanted, this, &Widget::onGroupFileWanted);
    // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a long send goes to a person instead.
    connect(form, &GroupChatForm::personalSendAsked, this,
            [this, form](const QStringList& paths, const QString& caption, bool asAlbum) {
                choosePersonForFiles(form, paths, caption, asAlbum);
            });
    // KHANDAQ (26.11.2026): a member to contacts, and our private messages in the feed.
    connect(form, &GroupChatForm::contactOfferRequested, this,
            [this, form](const GroupId& offerGroup, const ToxPk& member) {
                offerGroupContact(offerGroup, member, form);
            });
    connect(form, &GroupChatForm::contactConversationRequested, this,
            [this](const ToxPk& contactKey) {
                openAirEntry(AirSource::friendEntryId(contactKey));
            });
    connect(form, &GroupChatForm::privateMessageSent, this,
            [this](const GroupId& sentGroup, const QString& peerKey, const QString& peerName,
                   const QString& text) {
                Air::PrivateEntry entry;
                entry.peerKey = peerKey;
                entry.peerName = peerName;
                entry.ours = true;
                const QDateTime went = QDateTime::currentDateTime();
                addPrivateFeedEntry(sentGroup, core->getSelfPublicKey(), text, entry, went);
                privateTextAutoDelete(sentGroup, core->getSelfPublicKey(), went, peerKey);
            });
    connect(form, &GenericChatForm::sentByPerson, this, &Widget::onSentByPerson);
    groupMessageDispatchers[groupId] = messageDispatcher;
    groupChatLogs[groupId] = chatHistory;
    groupWidgets[groupId] = widget;
    groupChatrooms[groupId] = chatroom;
    groupChatForms[groupId] = QSharedPointer<GroupChatForm>(form);
    airSource->watchGroup(*newgroup, chatHistory);

    chatListWidget->addGroupWidget(widget);
    widget->updateStatusLight();
    if (!groupComesByItself) {
        chatListWidget->activateWindow();
    }

    connect(widget, &GroupWidget::chatroomWidgetClicked, this, &Widget::onChatroomWidgetClicked);
    connect(widget, &GroupWidget::newWindowOpened, this, &Widget::openNewDialog);
#if (QT_VERSION >= QT_VERSION_CHECK(5, 7, 0))
    auto widgetRemoveGroup = QOverload<const GroupId&>::of(&Widget::removeGroup);
#else
    auto widgetRemoveGroup = static_cast<void (Widget::*)(const GroupId&)>(&Widget::removeGroup);
#endif
    connect(widget, &GroupWidget::removeGroup, this, widgetRemoveGroup);
    connect(widget, &GroupWidget::middleMouseClicked, this, [=]() { removeGroup(groupId); });
    connect(widget, &GroupWidget::inviteRequested, this, [this, newgroup](const ToxPk& friendPk) {
        if (const Friend* frnd = friendList->findFriend(friendPk)) {
            inviteToGroup(*newgroup, *frnd);
        }
    });
    connect(widget, &GroupWidget::chatroomWidgetClicked, form, &ChatForm::focusInput);
    // KHANDAQ (task 16, stage 3, part 2): Wallpaper opens the group with its Wallpaper page over it.
    connect(widget, &GroupWidget::wallpaperRequested, form, [form](GroupWidget* row) {
        emit row->chatroomWidgetClicked(row);
        form->openWallpaper();
    });
    // KHANDAQ (parity CNT-12): Info opens the group with its dossier unfolded, as for a person.
    connect(widget, &GroupWidget::detailsRequested, form, [form](GroupWidget* row) {
        emit row->chatroomWidgetClicked(row);
        form->showDossier();
    });
    connect(newgroup, &Group::titleChangedByUser, this, &Widget::titleChangedByUser);
    // A rename of the profile passes to the group unless it has a name of our own
    // (Core::setUsername).
    connect(core, &Core::usernameSet, newgroup, [newgroup, selfNameIn] {
        if (!newgroup->isLeft()) {
            newgroup->setSelfName(selfNameIn(newgroup->getId()));
        }
    });
    // KHANDAQ (names, 30.11.2026): our name in it may be one from before the name rules.
    checkOwnNames();
    // KHANDAQ (docs/LARGE-FILES.md section 5, 13.12.2026): our files that a run before did not
    // send whole go on, once the group stands with its form and its log.
    QTimer::singleShot(0, this, [this, groupId] { resumeWaitingGroupFiles(groupId); });

    return newgroup;
}

void Widget::onEmptyGroupCreated(uint32_t groupnumber, const GroupId& groupId, const QString& title)
{
    Group* group = createGroup(groupnumber, groupId);
    if (!group) {
        return;
    }
    if (title.isEmpty()) {
        // Only rename group if groups are visible.
        if (groupsVisible()) {
            groupWidgets[groupId]->editName();
        }
    } else {
        group->setTitle(QString(), title);
    }
}

void Widget::onGroupJoined(int groupNum, const GroupId& groupId)
{
    createGroup(groupNum, groupId);
    // An invitation into it that the user accepted is done (acceptGroupInvite): its card goes.
    const auto joining = invitesJoining.find(groupId);
    if (joining != invitesJoining.end()) {
        const QString inviteId = joining.value();
        invitesJoining.erase(joining);
        if (airLocal && !inviteId.isEmpty()) {
            airLocal->removeInvite(inviteId);
        }
    }
    if (!groupToOpenWhenJoined.isEmpty() && groupId == groupToOpenWhenJoined) {
        groupToOpenWhenJoined = GroupId();
        openAirEntry(AirSource::groupEntryId(groupId));
    }
}

/**
 * @brief Used to reset the blinking icon.
 */
void Widget::resetIcon()
{
    eventIcon = false;
    eventFlag = false;
    trayMarkTimer.stop();
    updateIcons();
}

bool Widget::event(QEvent* e)
{
    switch (e->type()) {
    case QEvent::Show:
    case QEvent::Hide:
        // KHANDAQ (task 18, D3): hidden to the tray, or by the system with the app (Command-H): it left the screen.
        if (autoLock) {
            autoLock->setWindowShown(e->type() == QEvent::Show && !isMinimized());
        }
        break;
    case QEvent::MouseButtonPress:
    case QEvent::MouseButtonDblClick:
        focusChatInput();
        break;
    case QEvent::Paint:
        ui->friendList->updateVisualTracking();
        break;
    case QEvent::WindowActivate:
        // KHANDAQ (power, 01.12.2026): here again: the status does not wait for the next look.
        if (autoAwayActive) {
            onUserAwayCheck();
        }
        // KHANDAQ (task 18, D4): behind the lock nothing was seen; that comes when it opens.
        if (!isLocked()) {
            seenAtTheWindow();
        }

#ifdef Q_OS_MAC
        emit windowStateChanged(windowState());

    case QEvent::WindowStateChange:
        nexus.updateWindowsStates();
#endif
        break;
    default:
        break;
    }

    return QMainWindow::event(e);
}

void Widget::followCall()
{
    // The call that asks for the person first: one that rings, then one on, then ours that rings.
    using Phase = AirCallBand::Phase;
    AirCallBand* chosen = nullptr;
    int rank = 0;
    for (ChatForm* const form : chatForms) {
        AirCallBand* const band = form ? form->callBandOfChat() : nullptr;
        if (!band) {
            continue;
        }
        const Phase phase = band->phase();
        const int bandRank = phase == Phase::Incoming ? 3 : phase == Phase::Active ? 2 : phase == Phase::Outgoing ? 1 : 0;
        if (bandRank > rank) {
            rank = bandRank;
            chosen = band;
        }
    }
    // The caller's name at the profile's level (DESIGN-spaces.md 9.2), as the system notification of the call shows
    // it: not at Off or No sender name, nor while the level moved over from Hide message text is not picked.
    const Air::Notify::Shown shown = Air::Notify::shown(settings.getNotifyLevel(), Air::Notify::Event::Call, false);
    lockCover->setCall(chosen, shown.shown && shown.title != Air::Notify::Title::Khandaq
                                   && !settings.getNotifyNameless());

    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md section 2): the small window shows a call that
    // is on, else ours that rings; never theirs that rings.
    AirCallBand* onTop = nullptr;
    int onTopRank = 0;
    for (ChatForm* const form : chatForms) {
        AirCallBand* const band = form ? form->callBandOfChat() : nullptr;
        if (!band) {
            continue;
        }
        const Phase phase = band->phase();
        const int bandRank = phase == Phase::Active ? 2 : phase == Phase::Outgoing ? 1 : 0;
        if (bandRank > onTopRank) {
            onTopRank = bandRank;
            onTop = band;
        }
    }
    if (callOnTop) {
        callOnTop->setCall(onTop);
    }
}

void Widget::openCallOf(AirCallBand* band)
{
    // As Show of the tray, then the chat of the call in front. A platform that shows a minimised
    // window minimised again (offscreen) keeps it so through forceShow: it is restored here.
    forceShow();
    if (isMinimized()) {
        setWindowState(windowState() & ~Qt::WindowMinimized);
        raise();
        activateWindow();
    }
    for (auto it = chatForms.constBegin(); it != chatForms.constEnd(); ++it) {
        if (it.value() && it.value()->callBandOfChat() == band) {
            openAirEntry(AirSource::friendEntryId(it.key()));
            return;
        }
    }
}

void Widget::seenAtTheWindow()
{
    if (activeChatroomWidget) {
        activeChatroomWidget->resetEventFlags();
        activeChatroomWidget->updateStatusLight();
        setWindowTitle(activeChatroomWidget->getTitle());
        if (airController) {
            // The open conversation's row loses its unread mark with the flag.
            airController->refresh();
        }
    }

    if (eventFlag) {
        resetIcon();
    }
    // Back at the window, the person has seen what the notifications counted.
    if (notificationGenerator) {
        notificationGenerator->onNotificationActivated();
    }
    // KHANDAQ (0.2.57): and the chat in front, once the window is the active one.
    QTimer::singleShot(0, this, &Widget::reportSeenInFront);

    focusChatInput();
}

void Widget::onUserAwayCheck()
{
#ifdef QTOX_PLATFORM_EXT
    uint32_t autoAwayTime = settings.getAutoAwayTime() * 60 * 1000;
    bool online = static_cast<Status::Status>(ui->statusButton->property("status").toInt())
                  == Status::Status::Online;
    const uint32_t idleTime = autoAwayTime ? Platform::getIdleTime() : 0;
    bool away = autoAwayTime && idleTime >= autoAwayTime;

    if (online && away) {
        qDebug() << "auto away activated at" << QTime::currentTime().toString();
        emit statusSet(Status::Status::Away);
        autoAwayActive = true;
    } else if (autoAwayActive && !away) {
        qDebug() << "auto away deactivated at" << QTime::currentTime().toString();
        emit statusSet(Status::Status::Online);
        autoAwayActive = false;
    }
    awayTimer.start(Air::AutoAway::nextLookMs(autoAwayTime, idleTime, autoAwayActive));
#endif
}

void Widget::onEventIconTick()
{
    if (eventFlag) {
        eventIcon ^= true;
        updateIcons();
    }
}

void Widget::onTryCreateTrayIcon()
{
    static int32_t tries = 15;
    if (!icon && tries--) {
        if (QSystemTrayIcon::isSystemTrayAvailable()) {
            icon = std::unique_ptr<QSystemTrayIcon>(new QSystemTrayIcon);
#if !DESKTOP_NOTIFICATIONS
            // The icon carries the system notifications of this build.
            notifier.setTrayIcon(icon.get());
#endif
            updateIcons();
            trayMenu = new QMenu(this);

            // adding activate to the top, avoids accidentally clicking quit
            trayMenu->addAction(actionShow);
            trayMenu->addAction(lockAction);
            trayMenu->addSeparator();
            trayMenu->addAction(statusOnline);
            trayMenu->addAction(statusAway);
            trayMenu->addAction(statusBusy);
            trayMenu->addSeparator();
            trayMenu->addAction(actionLogout);
            trayMenu->addAction(actionQuit);
            icon->setContextMenu(trayMenu);

            connect(icon.get(), &QSystemTrayIcon::activated, this, &Widget::onIconClick);

            if (settings.getShowSystemTray()) {
                icon->show();
                // Started in the tray, the window stays there; not once a person opened it from
                // the start window, and not while that window is up.
                if (!heldByStart && !openedFromStart) {
                    setHidden(settings.getAutostartInTray());
                }
            } else if (!heldByStart) {
                show();
            }

#ifdef Q_OS_MAC
            nexus.dockMenu->setAsDockMenu();
#endif
        } else if (!isVisible() && !heldByStart) {
            show();
        }
    } else {
        trayTimer.stop();
        if (!icon) {
            qWarning() << "No system tray detected!";
            if (!heldByStart) {
                show();
            }
        }
    }
}

void Widget::setStatusOnline()
{
    if (!ui->statusButton->isEnabled()) {
        return;
    }

    // KHANDAQ (power, 01.12.2026): a status the person chose stays, though the computer was left a
    // moment ago (onUserAwayCheck); so in the two below.
    autoAwayActive = false;
    core->setStatus(Status::Status::Online);
}

void Widget::setStatusAway()
{
    if (!ui->statusButton->isEnabled()) {
        return;
    }

    autoAwayActive = false;
    core->setStatus(Status::Status::Away);
}

void Widget::setStatusBusy()
{
    if (!ui->statusButton->isEnabled()) {
        return;
    }

    autoAwayActive = false;
    core->setStatus(Status::Status::Busy);
}

void Widget::onGroupSendFailed(uint32_t groupnumber)
{
    const auto& groupId = groupList->id2Key(groupnumber);
    // A failure queued before the group went has nowhere to show (discardGroup).
    const QSharedPointer<GroupChatForm> form = groupChatForms.value(groupId);
    if (!form) {
        return;
    }

    const auto curTime = QDateTime::currentDateTime();
    form->addSystemInfoMessage(curTime, SystemMessageType::messageSendFailed, {});
}

void Widget::onFriendTypingChanged(uint32_t friendnumber, bool isTyping)
{
    const auto& friendId = friendList->id2Key(friendnumber);
    Friend* f = friendList->findFriend(friendId);
    if (!f) {
        return;
    }

    chatForms[f->getPublicKey()]->setFriendTyping(isTyping);
    airSource->setTyping(f->getPublicKey(), isTyping);
}

void Widget::onSetShowSystemTray(bool newValue)
{
    if (icon) {
        icon->setVisible(newValue);
    }
}

void Widget::saveWindowGeometry()
{
    if (isFullScreen() || isTogglingFullscreen_) {
        return;
    }

    settings.setWindowGeometry(saveGeometry());
    settings.setWindowState(saveState());
}

void Widget::quitForUpdate()
{
    // KHANDAQ (task 15): never in the middle of a call, a voice recording or a file transfer; the
    // hand-over waited for them, and this is asked once more as Khandaq quits.
    if (updateBusy() && updateFlow) {
        updateFlow->whenIdle([this] { quitForUpdate(); });
        return;
    }
    // The installer or the helper waits for this process to end, then starts the new version.
    saveWindowGeometry();
    saveSplitterGeometry();
    qApp->quit();
}

void Widget::restartForUpdate()
{
    // KHANDAQ (task 15): the package manager installed the new version; it starts in place of this
    // one once nothing is cut by it.
    if (updateBusy() && updateFlow) {
        updateFlow->whenIdle([this] { restartForUpdate(); });
        return;
    }
    restartApplication();
}

bool Widget::updateBusy() const
{
    // KHANDAQ (task 15): what an update never cuts (docs/UPDATES.md section 7). The sign-in screen
    // comes before this window, so it never has to be asked about.
    const CoreAV* const av = core ? static_cast<const Core*>(core)->getAv() : nullptr;
    const CoreFile* const files = core ? core->getCoreFile() : nullptr;
    return (av && av->anyCall()) || AirVoiceRecorder::instance().isRecording()
           || (files && files->transferring()) || (core && core->movingGroupFiles());
}

void Widget::restartApplication()
{
    saveWindowGeometry();
    saveSplitterGeometry();
    // The same profile again: one without a password, or with its password kept, opens by itself;
    // another stops at the sign-in with this profile chosen. KHANDAQ (task 18, D8): the second space never starts by
    // itself (DESIGN-spaces.md 3.3): the app starts as it would, at the main space.
    AppRestart::request(space ? QStringList() : QStringList{QStringLiteral("-p"), profile.getName()});
}

void Widget::saveSplitterGeometry()
{
    if (!settings.getSeparateWindow()) {
        settings.setSplitterState(ui->mainSplitter->saveState());
    }
}

void Widget::onSplitterMoved(int pos, int index)
{
    std::ignore = pos;
    std::ignore = index;
    saveSplitterGeometry();
}

void Widget::cycleChats(bool forward)
{
    // The old list is hidden: Ctrl+Tab walks the rows as the Air list shows them.
    const QString next = airController->chatNextTo(forward);
    if (!next.isEmpty()) {
        openAirEntry(next);
    }
}

bool Widget::filterGroups(FilterCriteria index)
{
    switch (index) {
    case FilterCriteria::Offline:
    case FilterCriteria::Friends:
        return true;
    default:
        return false;
    }
}

bool Widget::filterOffline(FilterCriteria index)
{
    switch (index) {
    case FilterCriteria::Online:
    case FilterCriteria::Groups:
        return true;
    default:
        return false;
    }
}

bool Widget::filterOnline(FilterCriteria index)
{
    switch (index) {
    case FilterCriteria::Offline:
    case FilterCriteria::Groups:
        return true;
    default:
        return false;
    }
}

void Widget::reloadTheme()
{
    setStyleSheet("");
    QWidgetList wgts = findChildren<QWidget*>();
    for (auto x : wgts) {
        x->setStyleSheet("");
    }

    setStyleSheet(style.getStylesheet("window/general.css", settings));
    QString statusPanelStyle = style.getStylesheet("window/statusPanel.css", settings);
    ui->tooliconsZone->setStyleSheet(style.getStylesheet("tooliconsZone/tooliconsZone.css", settings));
    ui->statusPanel->setStyleSheet(statusPanelStyle);
    ui->statusHead->setStyleSheet(statusPanelStyle);
    ui->friendList->setStyleSheet(style.getStylesheet("friendList/friendList.css", settings));
    ui->statusButton->setStyleSheet(style.getStylesheet("statusButton/statusButton.css", settings));

    profilePicture->setStyleSheet(style.getStylesheet("window/profile.css", settings));

    // The loop above cleared the Air widgets' own sheets too.
    AirStyle::instance().refresh();
}

void Widget::nextChat()
{
    cycleChats(true);
}

void Widget::previousChat()
{
    cycleChats(false);
}

// Preparing needed to set correct size of icons for GTK tray backend
inline QIcon Widget::prepareIcon(QString path, int w, int h)
{
#ifdef Q_OS_LINUX

    QString desktop = QString::fromUtf8(getenv("XDG_CURRENT_DESKTOP"));
    if (desktop.isEmpty()) {
        desktop = QString::fromUtf8(getenv("DESKTOP_SESSION"));
    }

    desktop = desktop.toLower();
    if (desktop == "xfce" || desktop.contains("gnome") || desktop == "mate" || desktop == "x-cinnamon") {
        if (w > 0 && h > 0) {
            QSvgRenderer renderer(path);

            QPixmap pm(w, h);
            pm.fill(Qt::transparent);
            QPainter painter(&pm);
            renderer.render(&painter, pm.rect());

            return QIcon(pm);
        }
    }
#else
    std::ignore = w;
    std::ignore = h;
#endif
    return QIcon(path);
}

void Widget::searchChats()
{
    QString searchString = ui->searchContactText->text();
    FilterCriteria filter = getFilterCriteria();

    chatListWidget->searchChatrooms(searchString, filterOnline(filter), filterOffline(filter),
                                       filterGroups(filter));

    updateFilterText();
}

void Widget::changeDisplayMode()
{
    filterDisplayGroup->setEnabled(false);

    if (filterDisplayGroup->checkedAction() == filterDisplayActivity) {
        chatListWidget->setMode(FriendListWidget::SortingMode::Activity);
    } else if (filterDisplayGroup->checkedAction() == filterDisplayName) {
        chatListWidget->setMode(FriendListWidget::SortingMode::Name);
    }

    searchChats();
    filterDisplayGroup->setEnabled(true);

    updateFilterText();
}

void Widget::updateFilterText()
{
    QString action = filterDisplayGroup->checkedAction()->text();
    QString text = filterGroup->checkedAction()->text();
    text = action + QStringLiteral(" | ") + text;
    ui->searchContactFilterBox->setText(text);
}

Widget::FilterCriteria Widget::getFilterCriteria() const
{
    QAction* checked = filterGroup->checkedAction();

    if (checked == filterOnlineAction)
        return FilterCriteria::Online;
    else if (checked == filterOfflineAction)
        return FilterCriteria::Offline;
    else if (checked == filterFriendsAction)
        return FilterCriteria::Friends;
    else if (checked == filterGroupsAction)
        return FilterCriteria::Groups;

    return FilterCriteria::All;
}

void Widget::searchCircle(CircleWidget& circleWidget)
{
    if (chatListWidget->getMode() == FriendListWidget::SortingMode::Name) {
        FilterCriteria filter = getFilterCriteria();
        QString text = ui->searchContactText->text();
        circleWidget.search(text, true, filterOnline(filter), filterOffline(filter));
    }
}

bool Widget::groupsVisible() const
{
    FilterCriteria filter = getFilterCriteria();
    return !filterGroups(filter);
}

void Widget::friendRequestsUpdate()
{
    delete friendRequestsButton;
    friendRequestsButton = nullptr;
}

void Widget::setActiveToolMenuButton(ActiveToolMenuButton newActiveButton)
{
    ui->addButton->setChecked(newActiveButton == ActiveToolMenuButton::AddButton);
    ui->addButton->setDisabled(newActiveButton == ActiveToolMenuButton::AddButton);
    ui->groupButton->setChecked(newActiveButton == ActiveToolMenuButton::GroupButton);
    ui->groupButton->setDisabled(newActiveButton == ActiveToolMenuButton::GroupButton);
    ui->transferButton->setChecked(newActiveButton == ActiveToolMenuButton::TransferButton);
    ui->transferButton->setDisabled(newActiveButton == ActiveToolMenuButton::TransferButton);
    ui->settingsButton->setChecked(newActiveButton == ActiveToolMenuButton::SettingButton);
    ui->settingsButton->setDisabled(newActiveButton == ActiveToolMenuButton::SettingButton);
}

void Widget::retranslateUi()
{
    ui->retranslateUi(this);
    setUsername(core->getUsername());
    setStatusMessage(core->getStatusMessage());

    statusOnline->setText(tr("Online", "Button to set your status to 'Online'"));
    statusAway->setText(tr("Away", "Button to set your status to 'Away'"));
    statusBusy->setText(tr("Busy", "Button to set your status to 'Busy'"));
    actionLogout->setText(AirStrings::text(AirStrings::Text::YouLogout));
    actionQuit->setText(tr("Exit", "Tray action menu to exit Tox"));
    actionShow->setText(tr("Show", "Tray action menu to show Khandaq window"));
    lockAction->setText(AirStrings::text(AirStrings::Text::LockNow));

    if (!settings.getSeparateWindow() && settingsPage && settingsPage->isVisible()) {
        setWindowTitle(fromDialogType(DialogType::SettingDialog));
    }
    if (!settings.getSeparateWindow() && youPage && youPage->isVisible()) {
        setWindowTitle(fromDialogType(DialogType::ProfileDialog));
    }

    friendRequestsUpdate();


#ifdef Q_OS_MAC
    nexus.retranslateUi();

    fileMenu->setText(tr("File"));
    editMenu->setText(tr("Edit"));
    contactMenu->setText(tr("Contacts"));
    changeStatusMenu->menuAction()->setText(tr("Change status"));
    // Named as the page it opens is named.
    editProfileAction->setText(AirStrings::text(AirStrings::Text::YouPageTitle));
    logoutAction->setText(AirStrings::text(AirStrings::Text::YouLogout));
    addContactAction->setText(tr("Add contact..."));
    nextConversationAction->setText(tr("Next conversation"));
    previousConversationAction->setText(tr("Previous conversation"));
#endif
}

void Widget::focusChatInput()
{
    // KHANDAQ (parity MSG-14, 03.12.2026): an open dossier or Attachments keeps its focus when the
    // window comes back or a click lands on its body; the composer is under it.
    if (AirFoldPanel::holdsFocus(focusWidget())) {
        return;
    }
    if (activeChatroomWidget) {
        if (const Friend* f = activeChatroomWidget->getFriend()) {
            chatForms[f->getPublicKey()]->focusInput();
        } else if (Group* g = activeChatroomWidget->getGroup()) {
            groupChatForms[g->getPersistentId()]->focusInput();
        }
    }
}

void Widget::refreshPeerListsLocal(const QString& username)
{
    for (Group* g : groupList->getAllGroups()) {
        g->updateUsername(core->getSelfPublicKey(), username);
    }
}

void Widget::connectCircleWidget(CircleWidget& circleWidget)
{
    connect(&circleWidget, &CircleWidget::newContentDialog, this, &Widget::registerContentDialog);
}

void Widget::connectFriendWidget(FriendWidget& friendWidget)
{
    connect(&friendWidget, &FriendWidget::updateFriendActivity, this, &Widget::updateFriendActivity);
    // KHANDAQ (29.11.2026, inbox #70): "Invite to group" offers no group the contact is in already.
    friendWidget.setInGroup([this](const Group& group, const ToxPk& friendPk) {
        const QSharedPointer<GroupChatForm> form = groupChatForms.value(group.getPersistentId());
        return form && form->isInGroup(friendPk);
    });
}

void Widget::registerIpcHandlers()
{
    ipc.registerEventHandler(activateHandlerKey, &toxActivateEventHandler, this);
    ipc.registerEventHandler(saveHandlerKey, &ToxSave::toxSaveEventHandler, toxSave.get());
}

bool Widget::handleToxSave(const QString& path)
{
    return toxSave->handleToxSave(path);
}

void Widget::showLink(const Links::Link& link)
{
    forceShow();
    if (newContact) {
        newContact->close();
    }
    if (newGroup) {
        newGroup->close();
    }
    linkCard->showLink(link);
}

void Widget::shareFiles(const QStringList& files)
{
    // The files of a question still up come along: one question at a time.
    QStringList now = sharedFiles;
    for (const QString& file : files) {
        if (!now.contains(file)) {
            now.append(file);
        }
    }
    // Read again here: a file deleted while the share waited is gone.
    now = Air::Share::filesOf(now);
    if (AirDialog* const before = shareQuestion.data()) {
        before->cancel();
    }
    sharedFiles = now;
    if (now.isEmpty()) {
        return;
    }
    forceShow();
    const auto chosen = [this](const QString& entryId) {
        const QStringList going = Air::Share::filesOf(sharedFiles);
        sharedFiles.clear();
        openAirEntry(entryId);
        if (GenericChatForm* const form = formOfEntry(entryId)) {
            form->offerSharedFiles(going);
        }
    };
    AirDialog* const dialog = AirShareDialog::ask(this, forwardChats(true), chosen);
    shareQuestion = dialog;
    if (!dialog) {
        sharedFiles.clear();
        return;
    }
    // Cancel, Esc or a click beside it: the share is dropped.
    connect(dialog, &AirDialog::finished, this, [this, dialog](bool confirmed) {
        if (!confirmed && shareQuestion == dialog) {
            sharedFiles.clear();
        }
    });
    // A chat that goes while the picker is open goes from it, and one that takes no file now dims.
    const QPointer<AirChatPicker> picker(AirShareDialog::pickerOf(dialog));
    if (airSource) {
        connect(airSource, &AirSource::changed, dialog, [this, picker] {
            if (AirChatPicker* const shown = picker.data()) {
                shown->updateChats(forwardChats(true));
            }
        });
    }
}

void Widget::showLinkError(const QString& message)
{
    forceShow();
    if (newContact) {
        newContact->close();
    }
    if (newGroup) {
        newGroup->close();
    }
    linkCard->showError(message);
}

void Widget::showAppearanceLink(const QString& text)
{
    const Air::Exchange::Read read = Air::Exchange::readLink(text);
    if (!read.ok) {
        // The code and the step: never the link.
        qDebug() << "A link of an appearance was refused:" << read.code << read.detail;
        showLinkError(Air::Exchange::linkMessageOf(read.code));
        return;
    }
    forceShow();
    if (newContact) {
        newContact->close();
    }
    if (newGroup) {
        newGroup->close();
    }
    onShowSettings();
    settingsScreen().previewAppearance(read.look);
}

void Widget::setupLinkCard()
{
    using Links::Relation;
    AirLinkCard::Lookup lookup;
    lookup.ownPublicKey = [this] { return core->getSelfPublicKey().toString(); };
    lookup.ownName = [this] { return Names::sanitizeIncomingName(core->getUsername()); };
    // The first that holds (docs/LINKS.md §7): blocked, a contact, our request, theirs.
    lookup.personRelation = [this](const QString& key) {
        return AirLinkCard::personRelationOf(ToxPk(key), *airLocal, *friendList,
                                             [this](const Friend& frnd) {
                                                 return airSource->reachOf(frnd).kind
                                                        == Air::Reach::Kind::Pending;
                                             });
    };
    lookup.groupRelation = [this](const QString& key) {
        return groupList->findGroup(GroupId(QByteArray::fromHex(key.toLatin1()))) ? Relation::Member
                                                                                  : Relation::None;
    };
    lookup.localName = [this](const QString& key) {
        if (key.size() != Air::toxKeyHexLength) {
            return QString();
        }
        if (const Friend* const frnd = friendList->findFriend(ToxPk(key))) {
            // Until their own name comes, the list calls them by the label of their key, which
            // the card takes for no name. KHANDAQ (names, 01.12.2026): "Contact #A1B2C3" now.
            return frnd->getDisplayedName();
        }
        const Group* const group = groupList->findGroup(GroupId(QByteArray::fromHex(key.toLatin1())));
        return group ? group->getDisplayedName() : QString();
    };
    linkCard = new AirLinkCard(std::move(lookup), ui->statusPanel, ui->centralwidget);
    // Add goes the way of New contact, with its greeting (Core::requestFriendship).
    connect(linkCard, &AirLinkCard::addRequested, this, [this](const QString& toxId) {
        emit friendRequested(ToxId(toxId), AirStrings::text(AirStrings::Text::NcGreeting));
    });
    connect(linkCard, &AirLinkCard::unblockRequested, this,
            [this](const QString& key) { airLocal->unblock(key); });
    connect(linkCard, &AirLinkCard::acceptRequested, this, &Widget::acceptAirRequest);
    connect(linkCard, &AirLinkCard::openChatRequested, this,
            [this](const QString& key) { openAirEntry(AirSource::friendEntryId(ToxPk(key))); });
    connect(linkCard, &AirLinkCard::openGroupRequested, this, [this](const QString& key) {
        openAirEntry(AirSource::groupEntryId(GroupId(QByteArray::fromHex(key.toLatin1()))));
    });
    // KHANDAQ (GRP-30, docs/LINKS.md section 7): Join goes through Join a group with the key, which
    // asks for a password the founder set before anything is sent, as on the phones, and joins by
    // key (joinAirGroup). The card goes first: the focus it gives back to the command line as it
    // closes then goes on to the form.
    connect(linkCard, &AirLinkCard::joinRequested, this, [this](const QString& groupKey) {
        linkCard->close();
        openJoinGroup(groupKey);
    });
    connect(linkCard, &AirLinkCard::enterIdRequested, this, [this] { openNewContact(QString()); });
    connect(linkCard, &AirLinkCard::updateRequested, this,
            [] { QDesktopServices::openUrl(QUrl(QStringLiteral("https://khandaq.org/#download"))); });
    connect(linkCard, &AirLinkCard::openChanged, this, [this](bool open) {
        if (!open) {
            airBand->focusCommandLine();
        }
    });
    // A request that went or came, a block lifted, a group joined: the card says so.
    connect(airSource, &AirSource::changed, linkCard, [this] {
        if (linkCard->isOpen()) {
            linkCard->refresh();
        }
    });
}

namespace {
/** KHANDAQ (task 31): the timers and ends of auto-delete for a run without a history. */
class AutoDeleteMemory : public Air::AutoDelete::Store
{
public:
    QHash<QString, Air::AutoDelete::Held> timers() override
    {
        return held;
    }
    void saveTimer(const QString& chat, const Air::AutoDelete::Held& made) override
    {
        held.insert(chat, made);
    }
    QVector<Air::AutoDelete::End> ends() override
    {
        return kept.values().toVector();
    }
    void putEnd(const Air::AutoDelete::End& end) override
    {
        kept.insert(end.entry, end);
    }
    void dropEnd(const QString& entry) override
    {
        kept.remove(entry);
    }

private:
    QHash<QString, Air::AutoDelete::Held> held;
    QHash<QString, Air::AutoDelete::End> kept;
};
} // namespace

void Widget::setupAutoDelete()
{
    // KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in the chats with a person. Its timers
    // and ends are kept beside the history; without one, for this run.
    History* const history = profile.getHistory();
    Air::AutoDelete::Store* store = history ? history->getAutoDeleteBook() : nullptr;
    if (!store) {
        autoDeleteMemory.reset(new AutoDeleteMemory);
        store = autoDeleteMemory.get();
    }
    Air::AutoDelete::People::Hooks hooks;
    hooks.send = [this](const QString& chat, const QByteArray& packet) {
        const Friend* const f = friendList->findFriend(ToxPk(chat));
        return f != nullptr && core->sendFriendLosslessPacket(f->getId(), packet);
    };
    hooks.find = [this](const QString& chat, int kind, const QByteArray& anchor,
                        Air::AutoDelete::Message& found) {
        const auto chatLog = friendChatLogs.value(ToxPk(chat));
        return chatLog && chatLog->autoDeleteFind(kind, anchor, found);
    };
    hooks.since = [this](const QString& chat, qint64 fromMs) {
        const auto chatLog = friendChatLogs.value(ToxPk(chat));
        return chatLog ? chatLog->autoDeleteSince(fromMs) : QVector<Air::AutoDelete::Message>();
    };
    hooks.findInGroup = [this](const QString& chat, const QString& author, int kind,
                               const QByteArray& anchor, Air::AutoDelete::Message& found) {
        const GroupId groupId(QByteArray::fromHex(chat.mid(2).toLatin1()));
        const auto chatLog = std::static_pointer_cast<ChatHistory>(groupChatLogs.value(groupId));
        return chatLog && chatLog->autoDeleteFindInGroup(ToxPk(author), kind, anchor, found);
    };
    hooks.goes = [this](const Air::AutoDelete::End& end) {
        if (Air::AutoDelete::People::isGroupChat(end.chat)) {
            autoDeleteGroupEntry(end);
            return;
        }
        const ToxPk friendPk(end.chat);
        const auto chatLog = friendChatLogs.value(friendPk);
        // What plays of it stops first (section 7, rule 6): the file goes free before it goes.
        if (chatLog) {
            chatLog->autoDeleteLetGo(end, letGoOfFile);
        }
        if (end.kind == Air::AutoDelete::kindFile) {
            autoDeleteFile(friendPk, end);
        }
        bool keptGone = false;
        if (chatLog) {
            ChatLogIdx gone{0};
            if (chatLog->autoDeleteEntry(end, &gone, nullptr, &keptGone)) {
                friendEntryGone(friendPk, gone, end.entry);
                // A reply being written to it and an edit of it end (section 7, rule 6).
                if (ChatForm* const form = chatForms.value(friendPk)) {
                    form->autoDeleteGone(gone);
                }
            }
        } else if (History* const kept = profile.getHistory()) {
            keptGone = ChatHistory::autoDeleteKept(*kept, friendPk, end);
        }
        if (keptGone) {
            keptEntryGone(AirSource::friendEntryId(friendPk), end,
                          ToxPk(end.author) != core->getSelfPublicKey());
            if (FriendWidget* const row = friendWidgets.value(friendPk)) {
                row->updateStatusLight();
            }
        }
    };
    hooks.now = [] { return QDateTime::currentMSecsSinceEpoch(); };
    autoDelete = new Air::AutoDelete::People(*store, core->getSelfPublicKey().toString(), hooks, this);
    connect(core, &Core::friendAutoDeleteReceived, this, [this](uint32_t friendId, const QByteArray& packet) {
        const ToxPk friendPk = friendList->id2Key(friendId);
        if (friendPk.isEmpty() || packet.isEmpty()) {
            return;
        }
        if (static_cast<quint8>(packet.at(0)) == Air::AutoDelete::timerPacketId) {
            autoDelete->takeTimer(friendPk.toString(), packet);
        } else {
            autoDelete->takeEnd(friendPk.toString(), packet);
        }
    });
    // The end of a file of ours before each offer of it (section 6, rule 2); also from the thread
    // of the core, when an offer goes again.
    Air::AutoDelete::People* const people = autoDelete;
    const ToxPk self = core->getSelfPublicKey();
    core->getCoreFile()->setBeforeOffer(
        [people, self](const ToxPk& friendPk, const QByteArray& fileId, qint64 offeredMs) {
            return people->endBefore(ChatHistory::autoDeleteMessage(
                friendPk.toString(), self, self, Air::AutoDelete::kindFile, offeredMs, fileId));
        });
    // The service line of each change taken, at the time this device took it (section 5.1, rule 8).
    connect(autoDelete, &Air::AutoDelete::People::timerTaken, this,
            [this](const QString& chat, Air::AutoDelete::Line line, qint64 period) {
                // Our own timer in a group: its line on this device only (section 5.2, rule 3).
                if (Air::AutoDelete::People::isGroupChat(chat)) {
                    const GroupId groupId(QByteArray::fromHex(chat.mid(2).toLatin1()));
                    const auto groupLog = std::static_pointer_cast<ChatHistory>(groupChatLogs.value(groupId));
                    if (groupLog) {
                        SystemMessage message;
                        message.messageType = SystemMessageType::autoDeleteChanged;
                        message.timestamp = QDateTime::currentDateTime();
                        message.args = {Air::AutoDelete::lineKey(line), QString::number(period), QString(),
                                        QString()};
                        groupLog->addSystemMessage(message);
                    }
                    return;
                }
                const ToxPk friendPk(chat);
                const auto chatLog = friendChatLogs.value(friendPk);
                const Friend* const f = friendList->findFriend(friendPk);
                if (!chatLog || !f) {
                    return;
                }
                SystemMessage message;
                message.messageType = SystemMessageType::autoDeleteChanged;
                message.timestamp = QDateTime::currentDateTime();
                message.args = {Air::AutoDelete::lineKey(line), QString::number(period),
                                f->getDisplayedName(), friendPk.toString()};
                chatLog->addSystemMessage(message);
            });
    // A chat that begins takes the default timer (section 10, rule 2): one this device holds
    // nothing of, never Saved Messages.
    connect(core, &Core::friendBegun, this, [this](uint32_t, const ToxPk& friendPk) {
        const qint64 period = settings.getAutoDeleteDefault();
        const QString chat = friendPk.toString();
        if (period > 0 && autoDelete && autoDelete->held(chat).timer.version == 0) {
            autoDelete->change(chat, period, true);
        }
    });
    setupGroupAutoDelete();
    // At the start, before the chat list or a notification shows: what ended goes (section 6, rule 8).
    autoDelete->start();
}

void Widget::setupGroupAutoDelete()
{
    // KHANDAQ (task 31, docs/AUTO-DELETE.md sections 5.2, 6 and 8): groups. An end that came from
    // a member: first hand to the group, or to us alone (again at a join, or before a served row).
    connect(core, &Core::groupAutoDeleteReceived, this,
            [this](int groupnumber, const ToxPk& sender, const QByteArray& packet, bool privately) {
                const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
                if (!autoDelete || groupId.isEmpty() || Air::Community::isCommunity(groupId.getByteArray())) {
                    return;
                }
                autoDelete->takeGroupEnd(groupId.toString(), sender.toString(), packet, privately,
                                         core->getGroupSelfPublicKey(groupnumber).toString());
            });
    // Where a row of the history came from (section 8, rule 1; version 2.1): only the member whose
    // serve brings it may name it in a relayed end.
    connect(core, &Core::groupServedRow, this,
            [this](int groupnumber, const ToxPk& author, uint32_t messageId,
                   const QByteArray& fileId, const ToxPk& server) {
                noteServedRow(groupnumber, author.getByteArray(), messageId, fileId,
                              server.toString());
            });
    // The ends of our own messages go again to a member who joins, 5 + random(0..6) s later
    // (section 6, rule 2), privately.
    connect(core, &Core::groupPeerJoined, this, [this](int groupnumber, uint32_t, const ToxPk& peerPk) {
        const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
        if (!autoDelete || groupId.isEmpty() || peerPk.isEmpty()
            || Air::Community::isCommunity(groupId.getByteArray())) {
            return;
        }
        const int waitMs = 5000 + static_cast<int>(QRandomGenerator::global()->bounded(6001));
        QTimer::singleShot(waitMs, this, [this, groupId, peerPk] {
            const Group* const group = groupList->findGroup(groupId);
            if (!autoDelete || !group || group->isLeft()) {
                return;
            }
            const int number = static_cast<int>(group->getId());
            const QVector<QByteArray> again =
                autoDelete->resendTo(groupId.toString(), core->getGroupSelfPublicKey(number).toString());
            for (const QByteArray& packet : again) {
                if (!core->sendGroupCustomPrivatePacket(number, peerPk, packet)) {
                    break;
                }
            }
            if (!again.isEmpty()) {
                qDebug() << "Auto-delete: the ends of" << again.size() << "messages of ours went again to a member"
                         << "who joined group" << number;
            }
        });
    });
    // The end of a file of ours after each BEGIN, from the thread of the node.
    Air::AutoDelete::People* const people = autoDelete;
    Core* const node = core;
    const QString self = core->getSelfPublicKey().toString();
    core->setGroupFileEnd([people, node, self](int groupnumber, const QByteArray& fileId) {
        const QString groupId = node->getGroupPersistentId(static_cast<uint32_t>(groupnumber)).toString();
        if (groupId.isEmpty() || Air::Community::isCommunity(QByteArray::fromHex(groupId.toLatin1()))) {
            return QByteArray();
        }
        Air::AutoDelete::Message ours;
        ours.chat = Air::AutoDelete::People::groupChat(groupId);
        ours.kind = Air::AutoDelete::kindFile;
        ours.author = self;
        ours.ours = true;
        ours.timeMs = QDateTime::currentMSecsSinceEpoch();
        ours.arrivedMs = ours.timeMs;
        ours.anchor = fileId;
        ours.entry = Air::fileEntryKey(groupId, fileId);
        return people->groupEndAfter(ours, node->getGroupSelfPublicKey(groupnumber).toString());
    });
    // A group this device creates or joins takes the default as our own timer (section 10, rule 2).
    const auto begins = [this](int groupnumber, Air::AutoDelete::Begins how) {
        const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
        const QString id = groupId.isEmpty() ? core->getGroupPersistentId(static_cast<uint32_t>(groupnumber)).toString()
                                             : groupId.toString();
        if (!autoDelete || id.isEmpty() || Air::Community::isCommunity(QByteArray::fromHex(id.toLatin1()))
            || autoDelete->ownPeriod(id) != 0) {
            return;
        }
        const qint64 period = Air::AutoDelete::defaultOwn(how, settings.getAutoDeleteDefault());
        if (period > 0) {
            autoDelete->setOwn(id, period, true);
        }
    };
    // Only a group created now: Core::loadGroups tells each group held at every start with
    // emptyGroupCreated as well, and a timer turned off there came back on with the default.
    connect(core, &Core::groupCreatedHere, this, [begins](int groupnumber) {
        begins(groupnumber, Air::AutoDelete::Begins::GroupCreated);
    }, Qt::QueuedConnection);
    connect(core, &Core::groupJoinedAsNewMember, this, [begins](int groupnumber, const QByteArray&) {
        begins(groupnumber, Air::AutoDelete::Begins::GroupJoined);
    }, Qt::QueuedConnection);
}

void Widget::noteServedRow(int groupnumber, const QByteArray& author, uint32_t messageId,
                           const QByteArray& fileId, const QString& serverHex)
{
    const GroupId groupId = groupList->id2Key(static_cast<uint32_t>(groupnumber));
    if (!autoDelete || groupId.isEmpty() || Air::Community::isCommunity(groupId.getByteArray())) {
        return;
    }
    const bool file = !fileId.isEmpty();
    autoDelete->noteServedRow(groupId.toString(), QString::fromLatin1(author.toHex().toUpper()),
                              file ? Air::AutoDelete::kindFile : Air::AutoDelete::kindText,
                              file ? fileId : Air::AutoDelete::textAnchor(messageId), serverHex);
}

void Widget::autoDeleteGroupEntry(const Air::AutoDelete::End& end)
{
    const GroupId groupId(QByteArray::fromHex(end.chat.mid(2).toLatin1()));
    const auto chatLog = std::static_pointer_cast<ChatHistory>(groupChatLogs.value(groupId));
    // What plays of it stops first (section 7, rule 6): the file goes free before it goes.
    if (chatLog) {
        chatLog->autoDeleteLetGo(end, letGoOfFile);
    }
    // A file of theirs the app left in the download folder goes while it is still so.
    if (end.kind == Air::AutoDelete::kindFile
        && Air::fileUntouchedAt(end.filePath, end.fileBytes, end.fileModifiedMs)
        && !QFile::remove(end.filePath)) {
        qWarning() << "Auto-delete: a file of an ended message of a group could not be removed";
    }
    if (end.kind == Air::AutoDelete::kindFile) {
        // A transfer still going stops (section 7, rule 2): ours leaves the queue and never goes
        // on (rule 8), theirs stops coming (the audit of MSG-34, 2h).
        core->cancelGroupFileSend(end.anchor);
        if (const Group* const here = groupList->findGroup(groupId)) {
            core->dropGroupFileArrival(static_cast<int>(here->getId()), end.anchor);
        }
        const ToxPk author(end.author);
        if (author == core->getSelfPublicKey()
            || core->getOwnGroupKeys(groupId.getByteArray()).contains(author)) {
            dropOwnCopy(groupId, end);
        }
    }
    // A private message goes from its conversation with the member too, ours or theirs.
    const Air::PrivateEntry privateLine =
        end.kind == Air::AutoDelete::kindPrivate && airLocal ? airLocal->privateEntry(end.entry) : Air::PrivateEntry();
    ChatLogIdx gone{0};
    Message removed;
    // An entry the log of this run had not loaded goes from the history (autoDeleteEntry erases it
    // then, and the history once more only when that did not): the unread count of the row loses
    // it as one that was loaded.
    bool keptGone = false;
    if (chatLog && chatLog->autoDeleteEntry(end, &gone, &removed, &keptGone)) {
        groupEntryGone(groupId, *chatLog, gone, end.entry);
        // A reply being written to it and an edit of it end (section 7, rule 6).
        if (const QSharedPointer<GroupChatForm> form = groupChatForms.value(groupId)) {
            form->autoDeleteGone(gone);
        }
    } else if (!keptGone) {
        if (History* const kept = profile.getHistory()) {
            keptGone = ChatHistory::autoDeleteKept(*kept, groupId, end);
        }
    }
    if (keptGone) {
        // Ours, under any key we had in the group, and a hidden member's (GRP-09) never counted.
        const ToxPk author(end.author);
        const bool theirs = author != core->getSelfPublicKey()
                            && !core->getOwnGroupKeys(groupId.getByteArray()).contains(author)
                            && !hiddenMembersKnown.contains(end.author, Qt::CaseInsensitive);
        keptEntryGone(AirSource::groupEntryId(groupId), end, theirs);
    }
    if (!privateLine.isNull()) {
        const QString text =
            removed.content.isEmpty() ? QString()
            : removed.isAction        ? ChatForm::ACTION_PREFIX + removed.content
                                      : removed.content;
        airLocal->removePrivateLine(groupId.toString(), privateLine.peerKey, privateLine.ours, text, end.timeMs);
    }
}

void Widget::groupEntryGone(const GroupId& groupId, const ChatHistory& chatLog, ChatLogIdx idx,
                            const QString& entry)
{
    if (airSource) {
        const QString entryId = AirSource::groupEntryId(groupId);
        const int unread = airSource->unreadCount(entryId);
        if (unread > 0 && chatLog.countedUnread(idx, unread)) {
            airSource->dropUnread(entryId, 1);
            if (!airSource->anyUnread()) {
                resetIcon();
            }
        }
    }
    // KHANDAQ (task 31): the band or the notification that spoke of it, as for a person.
    entryAlertGone(entry);
}

void Widget::friendEntryGone(const ToxPk& friendPk, ChatLogIdx idx, const QString& entry)
{
    const auto chatLog = friendChatLogs.value(friendPk);
    if (airSource && chatLog) {
        const QString entryId = AirSource::friendEntryId(friendPk);
        const int unread = airSource->unreadCount(entryId);
        if (unread > 0 && chatLog->countedUnread(idx, unread)) {
            // The row's count and its mark (the friend's event flag goes with the last one).
            airSource->dropUnread(entryId, 1);
            if (FriendWidget* const row = friendWidgets.value(friendPk)) {
                row->updateStatusLight();
            }
            // The tray's mark stands for unread messages; with none left anywhere it goes.
            if (!airSource->anyUnread()) {
                resetIcon();
            }
        }
    }
    entryAlertGone(entry);
}

void Widget::keptEntryGone(const QString& entryId, const Air::AutoDelete::End& end, bool theirs)
{
    if (airSource && theirs && airSource->dropKeptUnread(entryId, end.timeMs)
        && !airSource->anyUnread()) {
        resetIcon();
    }
    entryAlertGone(end.entry);
}

void Widget::entryAlertGone(const QString& entry)
{
    if (entry.isEmpty()) {
        return;
    }
    // The band that spoke of it, while it is still the one up (another may have taken its place).
    if (entry == bandEntry && alertedBand && AirBanner::current(alertedBand) == alertedBand.data()) {
        AirBanner::dismiss(alertedBand);
    }
    if (entry == bandEntry) {
        bandEntry.clear();
    }
    if (entry == notifiedEntry) {
        notifiedEntry.clear();
        // The tray icon's message of macOS and Linux cannot be taken back through Qt: it goes by
        // itself (docs/PARITY.md MSG-34).
#if DESKTOP_NOTIFICATIONS
        notifier.closeShown();
#endif
    }
}

void Widget::applyAutoDeleteToChats(QWidget* anchor)
{
    const qint64 period = settings.getAutoDeleteDefault();
    if (!autoDelete || !airSource || period <= 0) {
        return;
    }
    // The chats where this device may have a timer (section 2): a person's, not Saved Messages,
    // a request or a key blocked, which the picker of forwards never lists; a group but Khandaq
    // Community, one where we only observe dimmed.
    const auto chats = [this] {
        QVector<Air::ForwardChat> made;
        for (const Air::ForwardChat& chat : forwardChats(false)) {
            // A person offline takes the change at their next connection, as a forward waits.
            if (chat.entry.kind == Air::EntryKind::Direct || chat.entry.kind == Air::EntryKind::Contact) {
                made.append(chat);
            } else if (chat.entry.kind == Air::EntryKind::Group) {
                const Air::ForwardRoute route = Air::forwardRoute(chat.entry.id);
                const QByteArray chatId = QByteArray::fromHex(route.key.toLatin1());
                if (!Air::Community::isCommunity(chatId)) {
                    made.append(chat);
                }
            }
        }
        return made;
    };
    auto* const picker = new AirChatPicker();
    picker->setCommentShown(false);
    picker->setChats(chats());
    const QPointer<AirChatPicker> shown(picker);
    // As a change made in each chat's row, not marked default (section 10, rule 3).
    AirDialog* const dialog = AirDialog::confirm(
        anchor, AirStrings::text(AirStrings::Text::AutoDeleteApply), QString(),
        AirStrings::text(AirStrings::Text::SettingsApply), AirDialog::Verb::Ink, [this, shown, period] {
            if (!shown || !autoDelete) {
                return;
            }
            for (const QString& id : shown->chosenIds()) {
                const Air::ForwardRoute route = Air::forwardRoute(id);
                if (route.kind == Air::ForwardRoute::Kind::Friend) {
                    autoDelete->change(route.key, period, false);
                } else if (route.kind == Air::ForwardRoute::Kind::Group) {
                    // Our own timer there, as its row sets it.
                    autoDelete->setOwn(route.key, period, false);
                }
            }
        });
    if (!dialog) {
        delete picker;
        return;
    }
    dialog->setContent(picker);
    const QPointer<AirDialog> asking(dialog);
    const auto follow = [asking, shown] {
        if (asking && shown) {
            asking->setVerbEnabled(!shown->chosenIds().isEmpty());
        }
    };
    connect(picker, &AirChatPicker::choiceChanged, dialog, follow);
    connect(picker, &AirChatPicker::heightChanged, dialog, &AirDialog::contentChanged);
    connect(picker, &AirChatPicker::sendAsked, dialog, [asking] {
        if (asking) {
            asking->accept();
        }
    });
    connect(airSource, &AirSource::changed, picker, [shown, chats] {
        if (shown) {
            shown->updateChats(chats());
        }
    });
    follow();
    picker->focusSearch();
}

void Widget::autoDeleteFile(const ToxPk& friendPk, const Air::AutoDelete::End& end)
{
    // A transfer still going is cancelled first (section 7, rule 2).
    const auto chatLog = friendChatLogs.value(friendPk);
    const Friend* const f = friendList->findFriend(friendPk);
    CoreFile* const coreFile = core->getCoreFile();
    for (const ToxFile::FileDirection direction : {ToxFile::SENDING, ToxFile::RECEIVING}) {
        ToxFile file;
        if (!chatLog || !f || !chatLog->findFileEntry(end.anchor, direction, &file)) {
            continue;
        }
        const bool going = file.status == ToxFile::INITIALIZING || file.status == ToxFile::PAUSED
                           || file.status == ToxFile::TRANSMITTING;
        if (!going) {
            continue;
        }
        if (direction == ToxFile::SENDING) {
            coreFile->cancelFileSend(f->getId(), file.fileNum);
        } else {
            coreFile->cancelFileRecv(f->getId(), file.fileNum);
        }
    }
    if (ToxPk(end.author) == core->getSelfPublicKey()) {
        dropOwnCopy(friendPk, end);
    }
    // A file of theirs the app left in the download folder goes while it is still as the app left
    // it: the same place, the same length and the same last change (the owner, 13.12.2026). A file
    // the person moved, renamed or changed is theirs; one never recorded stays.
    if (Air::fileUntouchedAt(end.filePath, end.fileBytes, end.fileModifiedMs)
        && !QFile::remove(end.filePath)) {
        qWarning() << "Auto-delete: a file of an ended message could not be removed";
    }
}

void Widget::dropOwnCopy(const ChatId& chatId, const Air::AutoDelete::End& end)
{
    History* const history = profile.getHistory();
    if (!history || end.anchor.isEmpty()) {
        return;
    }
    const QString path = history->sentFile(chatId, end.anchor).filePath;
    const QString mediaRoot = Spaces::mediaRoot(settings.getPaths().getAppDataDirPath());
    if (!Air::MediaClean::isAppCopy(path, mediaRoot)
        || history->keepsFileElsewhere(path, chatId, end.anchor)) {
        return;
    }
    if (!QFile::remove(path) && QFile::exists(path)) {
        qWarning() << "Auto-delete: a copy made to send a file could not be removed";
    }
}

void Widget::setupAir()
{
    AirStyle::instance().follow(settings, style, this);

    airBand = new AirBand(ui->centralwidget);
    // KHANDAQ (0.2.57): the band of no network hangs right under the Air band, with no gap between
    // the two whatever the spacing of the style; their holder stands where the Air band stood.
    auto* const top = new QWidget(ui->centralwidget);
    auto* const topLayout = new QVBoxLayout(top);
    topLayout->setContentsMargins(0, 0, 0, 0);
    topLayout->setSpacing(0);
    topLayout->addWidget(airBand);
    ui->verticalLayout_4->insertWidget(0, top);
    // The window keeps the band's width as its least, as the band's pills come and go.
    airBand->installEventFilter(this);

    // The Air list takes the place of the old head, search field, tabs, list and tool bar. They
    // stay in the window, hidden, so everything that still talks to them keeps working.
    ui->statusHead->hide();
    ui->searchContactsContainer->hide();
    ui->chatTabsContainer->hide();
    ui->friendList->hide();
    ui->tooliconsZone->hide();
    airList = new AirListView(ui->statusPanel);
    ui->statusLayout->addWidget(airList, 1);

    airSource = new AirSource(*core, profile, settings, *friendList, *groupList, this);
    // KHANDAQ (0.2.57): over the list and the conversation, which it pushes down.
    topLayout->addWidget(new AirNetworkBand(*airSource, *this, top));
#if UPDATE_CHECK_ENABLED
    // KHANDAQ (0.2.66): and under it, the band of a new version.
    updateBand = new AirUpdateBand(*updateCheck, *updateInstaller, *updateFlow, top);
    topLayout->addWidget(updateBand);
#endif
    // KHANDAQ (names, 30.11.2026, NAMES.md §3.5): and the band of an own name from before the
    // name rules, until it is mended or hidden for this run.
    nameBand = new AirNameBand(top);
    topLayout->addWidget(nameBand);
    connect(nameBand, &AirNameBand::fixRequested, this, &Widget::fixOwnName);
    // At the start, once the profile and its groups are in.
    QTimer::singleShot(0, this, &Widget::checkOwnNames);
    airController = new AirController(*airSource, *airBand, *airList, settings, this);
    airLocal = new AirLocal(settings, this);
    // Requests and invitations wait in the local store until they are answered (E12).
    airSource->setLocal(airLocal);
    // KHANDAQ (CNT-11, inbox #141): the card of a member's request takes a name known later.
    airSource->setMemberNames([this](const QString& groupKey, const QString& memberKey) {
        return groupMemberNameNow(groupKey, memberKey, false);
    });
    // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the circles of theirs played with sound to
    // their end, a mark of this device only.
    AirLocal* const played = airLocal;
    AirCirclePlayer::PlayedMarks circleMarks;
    circleMarks.played = [played](const QByteArray& fileId) {
        return played->isCirclePlayed(fileId);
    };
    circleMarks.mark = [played](const QByteArray& fileId) { played->markCirclePlayed(fileId); };
    AirCirclePlayer::instance().setPlayedMarks(circleMarks);
    // KHANDAQ (task 19 B, 03.12.2026): the new reactions and unread mentions of every chat, kept
    // with the history of this device, which the rows read from memory.
    badgeBook = new ChatBadgeBook(profile.getHistory(), this);
    airSource->setBadges(badgeBook);
    // KHANDAQ (GRP-09, 10.12.2026): a member hidden here takes back what they brought. Known before
    // the auto-delete sweeps at its start (keptEntryGone).
    hiddenMembersKnown = settings.getHiddenMembers();
    setupAutoDelete();
    connect(&settings, &Settings::hiddenMembersChanged, this, &Widget::onHiddenMembersChanged);
    // KHANDAQ (29.11.2026, P0): the private messages members sent us lately, which a member may
    // relay to us again as the group's history (Core::handleSyncedGroupText), after a restart too.
    const qint64 privateSince = QDateTime::currentMSecsSinceEpoch() - Air::syncedTextKnownMs;
    for (const Air::LocalStore::PrivateLine& line : airLocal->privateLinesSince(privateSince)) {
        if (!line.ours && Air::LocalStore::isPublicKey(line.peerKey)) {
            core->notePrivateGroupText(QByteArray::fromHex(line.groupKey.toLatin1()),
                                       ToxPk(line.peerKey), line.text);
        }
    }
    // KHANDAQ (0.2.60): and ours for contacts who were offline, until they are online.
    outgoingInviteTimer = new QTimer(this);
    outgoingInviteTimer->setInterval(outgoingInviteRetryMs);
    connect(outgoingInviteTimer, &QTimer::timeout, this, &Widget::sendOutgoingInvites);
    outgoingInviteTimer->start();
    // KHANDAQ (0.2.57): the read receipts we send; those still owed stay in the local store.
    seenReceipts = new Air::SeenReceipts(
        *airLocal,
        [this](const ToxPk& toPk, const QByteArray& packet) {
            const Friend* const f = friendList->findFriend(toPk);
            return f != nullptr && core->sendSeenReceipt(f->getId(), packet);
        },
        [this](const ToxPk& toPk) {
            const Friend* const f = friendList->findFriend(toPk);
            return f != nullptr && Status::isOnline(f->getStatus());
        },
        Air::SeenReceipts::defaultGapMs, this);
    // KHANDAQ (beta ideas 2026-11-20): unless the person turned them off in Settings, Privacy.
    seenReceipts->setEnabled(settings.getSendReadReceipts());
    connect(&settings, &Settings::sendReadReceiptsChanged, seenReceipts,
            &Air::SeenReceipts::setEnabled);
    connect(qApp, &QGuiApplication::applicationStateChanged, this, [this](Qt::ApplicationState state) {
        if (state == Qt::ApplicationActive) {
            // KHANDAQ (task 31, section 6 rule 8): what ended goes when the app comes to the front.
            if (autoDelete) {
                autoDelete->sweep();
            }
            QTimer::singleShot(0, this, &Widget::reportSeenInFront);
        }
    });

    // New contact (E11): a panel that drops over the list column, under the band.
    AirNewContact::Lookup lookup;
    lookup.ownAddress = [this] { return core->getSelfId().toString(); };
    lookup.isContact = [this](const QString& key) {
        return friendList->findFriend(ToxPk(key)) != nullptr;
    };
    lookup.hasRequest = [this](const QString& key) {
        const QVector<Air::Request> requests = airSource->requests();
        return std::any_of(requests.cbegin(), requests.cend(),
                           [&key](const Air::Request& request) { return request.publicKey == key; });
    };
    lookup.isBlocked = [this](const QString& key) { return airLocal->isBlocked(ToxPk(key)); };
    lookup.contactName = [this](const QString& key) {
        const Friend* const frnd = friendList->findFriend(ToxPk(key));
        return frnd ? frnd->getDisplayedName() : QString();
    };
    lookup.memberOf = [this](const QString& key) { return groupMemberWithKey(key); };
    lookup.isOwnGroupKey = [this](const QString& key) {
        const ToxPk keyPk(key);
        const QList<Group*> groups = groupList->getAllGroups();
        return std::any_of(groups.cbegin(), groups.cend(), [this, &keyPk](const Group* group) {
            return isGroupSelfKey(*group, keyPk);
        });
    };
    newContact = new AirNewContact(std::move(lookup), ui->statusPanel, ui->centralwidget);
    // KHANDAQ (26.11.2026): the whole key of a member of one of our groups: a request over it.
    connect(newContact, &AirNewContact::memberOfferRequested, this,
            [this](const QString& groupKey, const QString& memberKey) {
                offerGroupContact(GroupId(QByteArray::fromHex(groupKey.toLatin1())),
                                  ToxPk(memberKey), newContact);
            });
    connect(newContact, &AirNewContact::sendRequested, this,
            [this](const QString& address, const QString& message) {
                emit friendRequested(ToxId(address), message);
            });
    connect(newContact, &AirNewContact::openChatRequested, this,
            [this](const QString& key) { openAirEntry(AirSource::friendEntryId(ToxPk(key))); });
    connect(newContact, &AirNewContact::openRequestsRequested, this,
            [this] { airController->setFilter(Air::Filter::Requests); });
    connect(newContact, &AirNewContact::importRequested, this, &Widget::openImportContacts);
    // KHANDAQ (parity CNT-03): a code that is not for the form that read it.
    connect(newContact, &AirNewContact::groupCodeFound, this, &Widget::showLink);
    connect(newContact, &AirNewContact::openChanged, this, [this](bool open) {
        // Folded away, the panel hands the keyboard back to the command line it came from.
        if (!open) {
            airBand->focusCommandLine();
        }
    });
    connect(core, &Core::requestSent, this, &Widget::onRequestSent);
    connect(airSource, &AirSource::changed, this, &Widget::followNewContact);

    // New group (E15): the same kind of panel, which also joins a group by its key.
    AirNewGroup::Lookup groupLookup;
    groupLookup.candidates = [this] { return inviteCandidates(); };
    groupLookup.hasGroup = [this](const QString& key) {
        const Group* const group = groupList->findGroup(GroupId(QByteArray::fromHex(key.toLatin1())));
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 4): a group we left is joined again
        // by its key, the same chat.
        return group && !group->isLeft();
    };
    groupLookup.asksPassword = [this](const QString& key) {
        return core->groupTakesPassword(QByteArray::fromHex(key.toLatin1()));
    };
    newGroup = new AirNewGroup(std::move(groupLookup), ui->statusPanel, ui->centralwidget);
    connect(newGroup, &AirNewGroup::createRequested, this, &Widget::createAirGroup);
    connect(newGroup, &AirNewGroup::joinRequested, this, &Widget::joinAirGroup);
    connect(newGroup, &AirNewGroup::personCodeFound, this, [this](const Air::QrOutcome& outcome) {
        if (outcome.kind == Air::QrOutcome::Kind::Link) {
            showLink(outcome.link);
        } else {
            openNewContact(outcome.value);
        }
    });
    connect(newGroup, &AirNewGroup::openGroupRequested, this, [this](const QString& key) {
        newGroup->close();
        openAirEntry(AirSource::groupEntryId(GroupId(QByteArray::fromHex(key.toLatin1()))));
    });
    connect(newGroup, &AirNewGroup::openChanged, this, [this](bool open) {
        if (!open) {
            airBand->focusCommandLine();
        }
    });
    setupLinkCard();

    // The start of an ID in the command line (E3): a row over the list offers New contact, and a
    // whole group key one more that joins the group, or opens it once it is in the list.
    commandIdRow = new AirCommandIdRow(ui->statusPanel);
    commandIdRow->hide();
    ui->statusLayout->insertWidget(ui->statusLayout->indexOf(airList), commandIdRow);
    commandGroupRow = new AirCommandIdRow(ui->statusPanel);
    commandGroupRow->setObjectName(QStringLiteral("commandGroup"));
    commandGroupRow->hide();
    ui->statusLayout->insertWidget(ui->statusLayout->indexOf(airList), commandGroupRow);
    connect(airBand, &AirBand::idStartChanged, this, &Widget::showCommandIdStart);
    connect(commandIdRow, &AirCommandIdRow::clicked, this, [this] {
        const AirMemberMatch member = commandIdRow->member();
        if (!member.isNull()) {
            // The line keeps the key while nothing went, to ask again.
            if (offerGroupContact(GroupId(QByteArray::fromHex(member.groupKey.toLatin1())),
                                  ToxPk(member.memberKey), airList)) {
                airBand->commandLine()->clear();
            }
            return;
        }
        const QString idStart = commandIdRow->idStart();
        airBand->commandLine()->clear();
        openNewContact(idStart);
    });
    connect(commandGroupRow, &AirCommandIdRow::clicked, this, [this] {
        const QString groupKey = commandGroupRow->groupKey();
        airBand->commandLine()->clear();
        openGroupByKey(groupKey);
    });
    connect(airBand, &AirBand::groupKeyEntered, this, &Widget::openGroupByKey);

    // Saved Messages: kept in the profile database whether the history is on or off.
    History* const history = profile.getHistory();
    SavedNotes* const savedNotes = history ? history->getSavedNotes() : nullptr;
    notesChat.reset(new NotesChat());
    notesChat->setName(AirStrings::text(AirStrings::Text::SavedTitle));
    notesDispatcher.reset(new NotesDispatcher(savedNotes));
    // KHANDAQ (task 14, desktop part 2, G6): the copies of its files, a folder of the profile that
    // goes and is renamed with it.
    notesDispatcher->setSavedFolder(
        Profile::savedFilesFolder(profile.getName(), settings.getPaths()));
    connect(&profile, &Profile::renamed, this, [this](const QString& newName) {
        notesDispatcher->moveSavedFolder(Profile::savedFilesFolder(newName, settings.getPaths()));
    });
    notesLog = makeNotesLog(savedNotes, *notesDispatcher, *core, *friendList, *groupList);
    notesForm =
        new NotesForm(*core, *notesChat, *notesLog, *notesDispatcher, *documentCache, *smileyPack,
                      settings, style, *messageBoxManager, *friendList, *groupList);
    connect(notesForm, &GenericChatForm::sentByPerson, this, &Widget::onSentByPerson);
    // KHANDAQ (wave 1, 30.11.2026): its pinned message, and Forward of its notes.
    notesForm->setPinStore(airLocal, AirSource::savedEntryId());
    connect(notesForm, &GenericChatForm::forwardRequested, this,
            [this](const QVector<Air::ForwardItem>& items, bool withFiles, const QString& privateOf) {
                forwardMessages(notesForm, items, withFiles, privateOf);
            });
    airSource->watchNotes(*notesLog);

    connect(airController, &AirController::chatRequested, this, &Widget::openAirEntry);
    connect(airController, &AirController::newContactRequested, this,
            [this](const QString& address) {
                // Enter takes what the rows over the list offer: the key of a group in the list
                // opens that group, as its row alone says.
                const Air::CommandOffer offer = commandOffer(address);
                if (offer.groupListed) {
                    openGroupByKey(offer.groupKey);
                    return;
                }
                // KHANDAQ (26.11.2026): so does the key of a member of one of our groups.
                const AirMemberMatch member = groupMemberWithKey(offer.contactId);
                if (!member.isNull()) {
                    if (offerGroupContact(GroupId(QByteArray::fromHex(member.groupKey.toLatin1())),
                                          ToxPk(member.memberKey), airList)) {
                        airBand->commandLine()->clear();
                    }
                    return;
                }
                openNewContact(address);
            });
    connect(airController, &AirController::favoriteToggled, this,
            [this](const QString& entryId, bool favorite) {
                settings.setFavoriteChat(entryId, favorite);
                settings.savePersonal();
            });
    connect(airController, &AirController::entryMenuRequested, this, &Widget::showAirEntryMenu);
    connect(airController, &AirController::requestAccepted, this, &Widget::acceptAirRequest);
    connect(airController, &AirController::requestDeclined, this, &Widget::declineAirRequest);
    connect(airController, &AirController::requestJoinWithPassword, this,
            &Widget::askInvitePassword);
    connect(airController, &AirController::backgroundMenuRequested, this,
            &Widget::showAirBackgroundMenu);
    // KHANDAQ (parity CNT-07, 10.12.2026): Delete over the chats chosen in the list.
    connect(airController, &AirController::chosenChatsDeleteRequested, this,
            &Widget::askDeleteChosenChats);
    connect(airBand, &AirBand::profileRequested, this, &Widget::showProfile);
    // The line under your name opens the state of the network, in Settings.
    connect(airBand, &AirBand::networkRequested, this, [this] {
        onShowSettings();
        settingsScreen().showSection(AirSettingsPage::Section::Network);
    });
    connect(airBand, &AirBand::statusMenuRequested, this, &Widget::showStatusMenu);
    connect(airBand, &AirBand::groupsRequested, this, [this] { openNewGroup(); });
    connect(airBand, &AirBand::transfersRequested, this, &Widget::onTransferClicked);
    connect(airBand, &AirBand::settingsRequested, this, &Widget::onShowSettings);
    connect(&AirStyle::instance(), &AirStyle::changed, this, &Widget::restyleAir);

    // "/" reaches the command line from anywhere but a text field: fields take the key for
    // themselves (ShortcutOverride), so a slash typed in a message stays a slash.
    auto* const commandShortcut = new QShortcut(QKeySequence(Qt::Key_Slash), this);
    connect(commandShortcut, &QShortcut::activated, airBand, &AirBand::focusCommandLine);

    airController->setSelfName(Names::sanitizeIncomingName(core->getUsername()));
    restyleAir();

#ifdef KHANDAQ_SCREENSHOT_HOOK
    // KHANDAQ (task 18, D8): scripts separated by ";", one for each main window of the run in its order (the main
    // space, the second space after the switch, the main space again).
    static int shotWindows = 0;
    const QString shotScript =
        qEnvironmentVariable("KHANDAQ_SHOT_SCRIPT").split(QLatin1Char(';')).value(shotWindows++);
    if (!shotScript.isEmpty()) {
        // Behind the start window, the script waits for the window to show (showFromStart).
        if (heldByStart) {
            heldShotScript = shotScript;
        } else {
            runShotScript(shotScript);
        }
    }
#endif
}

void Widget::restyleAir()
{
    // The hairline between the list and the conversation; the legacy sheet paints the handle white.
    const QColor line = AirStyle::instance().color(AirTokens::Color::Line);
    ui->mainSplitter->setStyleSheet(
        QStringLiteral("QSplitter::handle { background: %1; }").arg(line.name(QColor::HexArgb)));
}

int Widget::airMinimumWidth() const
{
    return airBand ? airBand->minimumSizeHint().width() : 0;
}

void Widget::refreshLeastSize()
{
    // The list and the conversation side by side take what the old window took; the list alone,
    // with conversations in windows of their own, its tool bar. Either way the Air band fits whole,
    // with the pills it shows now: the window grows when one comes in, rather than cutting it.
    const int floor = contentLayout ? leastSideBySideWidth : ui->tooliconsZone->sizeHint().width();
    setMinimumSize(std::max(floor, airMinimumWidth()),
                   contentLayout ? leastSideBySideHeight : leastSingleHeight);
}

QString Widget::airEntryIdOf(const GenericChatroomWidget* widget) const
{
    if (!widget) {
        return QString();
    }
    if (const Friend* frnd = widget->getFriend()) {
        return AirSource::friendEntryId(frnd->getPublicKey());
    }
    if (const Group* group = widget->getGroup()) {
        return AirSource::groupEntryId(group->getPersistentId());
    }
    return QString();
}

GenericChatroomWidget* Widget::chatroomWidgetOf(const QString& entryId) const
{
    const QString key = entryId.mid(2);
    if (entryId.startsWith(QStringLiteral("f:"))) {
        return friendWidgets.value(ToxPk(key), nullptr);
    }
    if (entryId.startsWith(QStringLiteral("c:"))) {
        return groupWidgets.value(GroupId(QByteArray::fromHex(key.toLatin1())), nullptr);
    }
    return nullptr;
}

void Widget::openAirEntry(const QString& entryId)
{
    if (entryId == AirSource::savedEntryId()) {
        openNotes();
        return;
    }
    GenericChatroomWidget* widget = chatroomWidgetOf(entryId);
    if (widget) {
        // The same path as a click on the old list: it opens the chat and focuses its input.
        emit widget->chatroomWidgetClicked(widget);
    }
}

void Widget::openNotes()
{
    if (!notesForm) {
        return;
    }
    if (settings.getSeparateWindow()) {
        if (notesForm->isVisible()) {
            notesForm->window()->activateWindow();
        } else {
            notesForm->show(createContentDialog(DialogType::NotesDialog));
        }
        notesForm->focusInput();
        return;
    }
    const bool wasShown = notesForm->isVisible();
    hideMainForms(nullptr);
    notesForm->show(contentLayout);
    setWindowTitle(AirStrings::text(AirStrings::Text::SavedTitle));
    if (airController) {
        airController->setOpenChat(AirSource::savedEntryId());
    }
    // KHANDAQ (inbox #123): Saved Messages open where they were left, as any chat.
    if (!wasShown) {
        notesForm->restoreReadingPlace();
    }
    notesForm->focusInput();
}

void Widget::openNewContact(const QString& address)
{
    if (newGroup) {
        newGroup->close();
    }
    if (newContact) {
        newContact->open(address);
    }
}

void Widget::openNewGroup(const QString& inviteKey)
{
    if (newContact) {
        newContact->close();
    }
    if (newGroup) {
        newGroup->openCreate(inviteKey);
    }
}

void Widget::openJoinGroup(const QString& text)
{
    if (newContact) {
        newContact->close();
    }
    if (newGroup) {
        newGroup->openJoin(text);
    }
}

QVector<Air::InviteCandidate> Widget::inviteCandidates() const
{
    QVector<Air::InviteCandidate> candidates;
    for (Friend* const frnd : friendList->getAllFriends()) {
        candidates.append(inviteCandidateOf(*frnd));
    }
    return candidates;
}

void Widget::createAirGroup(const QString& name, Air::GroupPrivacy privacy,
                            const QVector<Air::InviteCandidate>& invited)
{
    // By invitation only is a private group in NGC; Open is a public one, found by its key.
    const int groupNumber = core->createGroup(name, privacy == Air::GroupPrivacy::InviteOnly
                                                        ? TOX_GROUP_PRIVACY_STATE_PRIVATE
                                                        : TOX_GROUP_PRIVACY_STATE_PUBLIC);
    if (groupNumber < 0) {
        newGroup->createFailed();
        return;
    }
    // Core::emptyGroupCreated has put the group in the list already.
    const GroupId groupId = core->getGroupPersistentId(static_cast<uint32_t>(groupNumber));
    const Air::InviteTally tally = GroupChatForm::sendInvites(
        *core, airLocal, static_cast<uint32_t>(groupNumber), groupId, invited);
    newGroup->close();
    openAirEntry(AirSource::groupEntryId(groupId));
    if (!invited.isEmpty()) {
        GroupChatForm::tellInvites(airList, this, tally);
    }
}

void Widget::inviteToGroup(const Group& group, const Friend& frnd)
{
    // KHANDAQ (29.11.2026, inbox #70): one in the group already is not invited again.
    const QSharedPointer<GroupChatForm> form = groupChatForms.value(group.getPersistentId());
    if (form && form->isInGroup(frnd.getPublicKey())) {
        GroupChatForm::tellAlreadyMember(airList, frnd.getDisplayedName());
        return;
    }
    const Air::InviteTally tally = GroupChatForm::sendInvites(
        *core, airLocal, group.getId(), group.getPersistentId(), {inviteCandidateOf(frnd)});
    GroupChatForm::tellInvites(airList, this, tally);
}

void Widget::joinAirGroup(const QString& groupKey, const QString& password)
{
    const uint32_t groupNumber = core->joinGroupByChatIdHex(groupKey, password);
    if (groupNumber == std::numeric_limits<uint32_t>::max()) {
        newGroup->joinFailed();
        return;
    }
    newGroup->close();
    // It opens, waiting for the members.
    openJoinedGroup(GroupId(QByteArray::fromHex(groupKey.toLatin1())));
}

void Widget::openJoinedGroup(const GroupId& groupId)
{
    if (groupList->findGroup(groupId)) {
        // Core::groupJoined has put it in the list already.
        groupToOpenWhenJoined = GroupId();
        openAirEntry(AirSource::groupEntryId(groupId));
        return;
    }
    // QA live F11: a group the user was still leaving joins after the next tox_iterate. Should
    // the join not happen, the group does not open by itself on a later one.
    groupToOpenWhenJoined = groupId;
    QTimer::singleShot(joinedGroupOpenWaitMs, this, [this, groupId] {
        if (groupToOpenWhenJoined == groupId) {
            groupToOpenWhenJoined = GroupId();
        }
    });
}

void Widget::openImportContacts()
{
    addFriendForm->setMode(AddFriendForm::ImportContacts);
    onAddClicked();
}

void Widget::showNoChat()
{
    if (!contentLayout) {
        return;
    }
    hideMainForms(nullptr);
    if (!noChatView) {
        noChatView = new AirNoChat();
    }
    contentLayout->setFlush(true);
    contentLayout->mainContent->layout()->addWidget(noChatView);
    noChatView->show();
    setWindowTitle(QString());
}

void Widget::showCommandIdStart(const QString& hex)
{
    if (!commandIdRow || !commandGroupRow || !newContact) {
        return;
    }
    // hex is the start of an ID only: the line itself also tells a group's link and its key.
    const Air::CommandOffer offer = hex.isEmpty() ? commandOffer(airBand->commandLine()->text())
                                                  : commandOffer(hex);
    if (offer.contactId.isEmpty()) {
        commandIdRow->hide();
    } else {
        commandIdRow->setIdStart(offer.contactId, newContact->commandVerdict(offer.contactId));
        // KHANDAQ (26.11.2026): the whole key of a member of one of our groups asks them over it.
        // KHANDAQ (29.11.2026): any other key says whose it is (DESIGN-contact-ids.md §3).
        commandIdRow->setKey(newContact->keyMatch(offer.contactId));
        commandIdRow->show();
    }
    if (offer.groupKey.isEmpty()) {
        commandGroupRow->hide();
        return;
    }
    const Group* const group =
        groupList->findGroup(GroupId(QByteArray::fromHex(offer.groupKey.toLatin1())));
    commandGroupRow->setGroup(offer.groupKey, offer.groupListed,
                              group ? group->getDisplayedName() : QString());
    commandGroupRow->show();
}

Air::CommandOffer Widget::commandOffer(const QString& text) const
{
    const auto isGroup = [this](const QString& key) {
        return groupList->findGroup(GroupId(QByteArray::fromHex(key.toLatin1()))) != nullptr;
    };
    // A key that is a contact's, a request's or your own is no group to join; nor is the key of a
    // member of one of our groups (KHANDAQ 26.11.2026).
    const auto isContact = [this](const QString& key) {
        if (friendList->findFriend(ToxPk(key)) || core->getSelfPublicKey().toString() == key
            || !groupMemberWithKey(key).isNull()) {
            return true;
        }
        const QVector<Air::Request> requests = airSource->requests();
        return std::any_of(requests.cbegin(), requests.cend(), [&key](const Air::Request& request) {
            return request.publicKey == key;
        });
    };
    return Air::CommandOffer::of(text, isGroup, isContact);
}

void Widget::openGroupByKey(const QString& groupKey)
{
    const GroupId groupId(QByteArray::fromHex(groupKey.toLatin1()));
    if (groupList->findGroup(groupId)) {
        if (newGroup) {
            newGroup->close();
        }
        openAirEntry(AirSource::groupEntryId(groupId));
        return;
    }
    openJoinGroup(groupKey);
}

void Widget::onRequestSent(const ToxPk& friendPk, const QString& message)
{
    std::ignore = message;
    // Sending a request lifts the block of the key (DESIGN.md, "Block, on every client").
    if (airLocal && airLocal->isBlocked(friendPk)) {
        airLocal->unblock(friendPk.toString());
    }
    if (newContact) {
        newContact->requestSent(friendPk.toString());
    }
    // KHANDAQ (links, task 11): the card the request went from turns to "Request sent".
    if (linkCard) {
        linkCard->requestSent(friendPk.toString());
    }
}

void Widget::acceptAirRequest(const QString& requestId)
{
    if (requestId.startsWith(Air::Request::invitationId(QString()))) {
        joinAirInvite(requestId.mid(Air::Request::invitationId(QString()).size()));
        return;
    }
    const ToxPk friendPk(requestId);
    if (!airLocal || !airLocal->hasRequest(friendPk)) {
        return;
    }
    // The card leaves at once; the person's row comes when Core has added them (addFriend), and
    // the card comes back if it could not (addFriendFailed).
    airSource->setRequestHidden(requestId, true);
    // KHANDAQ (26.11.2026): the offer of a member of a group is answered with our own request.
    if (airLocal->request(friendPk).fromGroup()) {
        acceptGroupOffer(friendPk);
        return;
    }
    emit friendRequestAccepted(friendPk);
}

void Widget::declineAirRequest(const QString& requestId)
{
    const QString prefix = Air::Request::invitationId(QString());
    const bool invitation = requestId.startsWith(prefix);
    const QString inviteId = invitation ? requestId.mid(prefix.size()) : QString();
    if (!airLocal
        || (invitation ? airLocal->invite(inviteId).isNull()
                       : !airLocal->hasRequest(ToxPk(requestId)))) {
        return;
    }
    // Decline asks nothing: the card leaves, and only a toast gone without Undo removes the request
    // for good. Tox has no refusal, so nothing goes back to the person; closing the window in those
    // seconds keeps the request for the next start.
    airSource->setRequestHidden(requestId, true);
    using AirStrings::Text;
    QPointer<AirSource> source = airSource;
    QPointer<AirLocal> local = airLocal;
    AirToast::post(
        airList, AirStrings::text(invitation ? Text::InviteDeclined : Text::RequestDeclined),
        AirStrings::text(Text::Undo),
        [source, requestId] {
            if (source) {
                source->setRequestHidden(requestId, false);
            }
        },
        [source, local, requestId, invitation, inviteId] {
            if (local) {
                if (invitation) {
                    local->removeInvite(inviteId);
                } else {
                    local->declineRequest(ToxPk(requestId));
                }
            }
            if (source) {
                source->setRequestHidden(requestId, false);
            }
        });
}

void Widget::joinAirInvite(const QString& inviteId, const QString& typedPassword)
{
    const Air::LocalStore::WaitingInvite invite = airLocal->invite(inviteId);
    if (invite.isNull()) {
        return;
    }
    Friend* const inviter = friendList->findFriend(ToxPk(invite.inviterKey));
    if (!inviter) {
        // The inviter is gone, and Join went through them.
        airLocal->removeInvite(inviteId);
        return;
    }
    using AirStrings::Text;
    // toxcore joins through the inviter, which fails while they are away: the card stays where it
    // is, and it lights up with the words on it that say so, next to Join (E21).
    if (!airSource->reachOf(*inviter).isLive()) {
        airController->lightRequest(Air::Request::invitationId(inviteId));
        return;
    }
    if (!acceptGroupInvite(GroupInvite(inviter->getId(), invite.data, invite.groupName), inviteId,
                           typedPassword)) {
        AirDialog::notice(this, AirStrings::text(Text::ErrorJoinGroupTitle),
                          AirStrings::text(Text::TryAgain));
        return;
    }
    // It opens, as a joined conversation does. toxcore's invitation starts with the chat id.
    if (invite.data.size() >= GroupId::size) {
        openJoinedGroup(GroupId(invite.data.left(GroupId::size)));
    } else {
        airLocal->removeInvite(inviteId);
    }
}

void Widget::askInvitePassword(const QString& requestId)
{
    const QString prefix = Air::Request::invitationId(QString());
    if (!airLocal || !requestId.startsWith(prefix)) {
        return;
    }
    const QString inviteId = requestId.mid(prefix.size());
    const Air::LocalStore::WaitingInvite invite = airLocal->invite(inviteId);
    const Friend* const inviter =
        invite.isNull() ? nullptr : friendList->findFriend(ToxPk(invite.inviterKey));
    if (!inviter) {
        // Gone meanwhile: Join says so, as it would.
        joinAirInvite(inviteId);
        return;
    }
    // toxcore joins through the inviter: while they are away the card lights up with the words
    // that say so (E21), before anything is typed for nothing.
    if (!airSource->reachOf(*inviter).isLive()) {
        airController->lightRequest(requestId);
        return;
    }
    // An empty field is Join (9.1): the password held for the group, else none.
    AirGroupPasswordPrompt::ask(this, AirGroupPasswordPrompt::Kind::Invitation,
                                [this, inviteId](const QString& typed) {
                                    joinAirInvite(inviteId, typed);
                                });
}

void Widget::followNewContact()
{
    const QString key = newContact ? newContact->awaitedKey() : QString();
    const Friend* const frnd = key.isEmpty() ? nullptr : friendList->findFriend(ToxPk(key));
    if (!frnd) {
        return;
    }
    const Air::Reach reach = airSource->reachOf(*frnd);
    if (!reach.isLive()) {
        return;
    }
    // Until their own name comes, the list calls them "Contact #A1B2C3": not a name yet.
    QString name = frnd->getDisplayedName();
    if (Names::keptNameIsNone(name, key)) {
        name.clear();
    }
    newContact->personAccepted(name, Air::linkState(reach));
}

void Widget::showAirEntryMenu(const QString& entryId, const QPoint& globalPos)
{
    using AirStrings::Text;
    // KHANDAQ (parity CNT-12, X-1): the items and the order of docs/MESSAGE-MENU.md 5.1
    // (Air::rowItems): the list keeps Pin, Mute notifications, the favourite, Select, Leave the
    // group and Delete; the row adds its own. Leave the group, Delete and Remove contact stand
    // last, after a separator, each asking once.
    Air::RowFacts facts;
    QMap<Air::RowItem, QAction*> given;
    const bool saved = entryId == AirSource::savedEntryId();
    // KHANDAQ (wave 1, 30.11.2026): Pin or Unpin; Saved Messages by its flag.
    const bool pinned =
        saved ? !settings.getSavedUnpinned() : settings.getPinnedChats().contains(entryId);
    facts.pinned = pinned;
    QAction pinAction(AirStrings::text(pinned ? Text::ChatUnpin : Text::ChatPin));
    connect(&pinAction, &QAction::triggered, this,
            [this, entryId, pinned] { setChatPinned(entryId, !pinned); });
    given.insert(Air::RowItem::Pin, &pinAction);
    given.insert(Air::RowItem::Unpin, &pinAction);
    // KHANDAQ (parity CNT-07, 10.12.2026): Select, as on iOS: choosing chats to delete starts with
    // this one. A row that cannot be chosen (Air::isChoosable) has none.
    QAction selectAction(AirStrings::text(Text::ChatSelect));
    connect(&selectAction, &QAction::triggered, this, [this, entryId] {
        if (airList) {
            airList->startChoice(entryId);
        }
    });
    if (airList && airList->canChoose(entryId)) {
        given.insert(Air::RowItem::Select, &selectAction);
    }
    // Delete asks once, as the chat's kind has it asked (5.1), and goes as several chats chosen
    // go (deleteChosenChats).
    QAction deleteAction(AirStrings::text(Text::Delete));
    given.insert(Air::RowItem::Delete, &deleteAction);

    if (saved) {
        facts.kind = Air::RowKind::Saved;
        connect(&deleteAction, &QAction::triggered, this, [this, entryId] {
            AirDialog::confirm(this, AirStrings::text(Text::ChatDeleteTitle), QString(),
                               AirStrings::text(Text::Delete), AirDialog::Verb::Danger,
                               [this, entryId] { deleteChosenChats({entryId}); });
        });
        showRowMenu(globalPos, facts, given);
        return;
    }
    GenericChatroomWidget* widget = chatroomWidgetOf(entryId);
    if (!widget) {
        return;
    }
    const bool favorite = settings.isFavoriteChat(entryId);
    facts.favorite = favorite;
    QAction favoriteAction(AirStrings::text(favorite ? Text::RemoveFavorite : Text::AddFavorite));
    connect(&favoriteAction, &QAction::triggered, this, [this, entryId, favorite] {
        settings.setFavoriteChat(entryId, !favorite);
        settings.savePersonal();
    });
    given.insert(Air::RowItem::Favorite, &favoriteAction);
    given.insert(Air::RowItem::Unfavorite, &favoriteAction);
    // KHANDAQ (sounds v2, 30.11.2026): Mute notifications, a submenu (docs/SOUNDS.md, rules 11
    // and 15).
    QMenu muteMenu(AirStrings::text(Text::MuteNotifications));
    const auto addMute = [this, &muteMenu, &given](const ToxPk& key) {
        AirMuteMenu::fill(muteMenu, AirMuteMenu::Chat{airLocal, key}, this);
        if (!muteMenu.isEmpty()) {
            given.insert(Air::RowItem::Mute, muteMenu.menuAction());
        }
    };
    if (auto* friendWidget = qobject_cast<FriendWidget*>(widget)) {
        const ToxPk friendPk = friendWidget->getFriend()->getPublicKey();
        // A contact with no conversation yet has Invite to group, Rename and Remove contact.
        Air::EntryKind kind = Air::EntryKind::Direct;
        const bool contact =
            airList && airList->entryKind(entryId, &kind) && kind == Air::EntryKind::Contact;
        facts.kind = contact ? Air::RowKind::Contact : Air::RowKind::Person;
        addMute(friendPk);
        connect(&deleteAction, &QAction::triggered, this, [this, entryId] {
            AirDialog::confirm(this, AirStrings::text(Text::ChatDeleteTitle),
                               AirStrings::text(Text::ChatDeleteMessage),
                               AirStrings::text(Text::Delete), AirDialog::Verb::Danger,
                               [this, entryId] { deleteChosenChats({entryId}); });
        });
        friendWidget->showContextMenu(globalPos, facts, given);
    } else if (auto* groupWidget = qobject_cast<GroupWidget*>(widget)) {
        Group* const group = groupWidget->getGroup();
        // A group by invitation only shares no key, as its dossier shows none. KHANDAQ (11.12.2026):
        // nor one whose privacy toxcore cannot read, which may be by invitation only.
        facts.sharesKey = core->isGroupPublic(static_cast<int>(group->getId()));
        const GroupId groupId = group->getPersistentId();
        // Khandaq Community is pinned by the product: no Pin or Unpin for it.
        facts.kind = Air::Community::isCommunity(groupId.getByteArray()) ? Air::RowKind::Community
                                                                          : Air::RowKind::Group;
        facts.renames = groupWidget->offersRename();
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left offers what a
        // group we are not a member of offers (no Mute, Wallpaper, Copy Group ID, Rename or Leave).
        facts.joined = !group->isLeft();
        addMute(ToxPk(groupId.getByteArray()));
        // Leave the group asks what the dossier asks (AirGroupDossier::askLeave): keep the history
        // or delete it.
        QAction leaveAction(AirStrings::text(Text::GroupLeave));
        connect(&leaveAction, &QAction::triggered, this, [this, groupId] { askLeaveGroup(groupId); });
        given.insert(Air::RowItem::LeaveGroup, &leaveAction);
        connect(&deleteAction, &QAction::triggered, this, [this, entryId, groupId] {
            const Group* const deleting = groupList->findGroup(groupId);
            if (!deleting) {
                return;
            }
            // GROUP-SETTINGS.md 8.5: "Delete %1?", the group left first while we are in it.
            const QString name = Names::isolate(deleting->getDisplayedName());
            AirDialog::confirm(
                this, AirStrings::text(Text::GroupDeleteTitle).arg(name),
                AirStrings::text(Text::GroupDeleteMessage), AirStrings::text(Text::Delete),
                AirDialog::Verb::Danger, [this, entryId] { deleteChosenChats({entryId}); });
        });
        groupWidget->showContextMenu(globalPos, facts, given);
    }
}

void Widget::showRowMenu(const QPoint& globalPos, const Air::RowFacts& facts,
                         const QMap<Air::RowItem, QAction*>& given)
{
    // Saved Messages: Pin or Unpin, Select, then Delete after a separator (MESSAGE-MENU.md 5.1).
    QMenu menu(this);
    bool apart = false;
    for (const Air::RowItem item : Air::rowItems(facts)) {
        QAction* const action = given.value(item, nullptr);
        if (!action) {
            continue;
        }
        if (Air::rowItemIsLast(item) && !apart) {
            menu.addSeparator();
            apart = true;
        }
        menu.addAction(action);
    }
    menu.exec(globalPos);
}

void Widget::setChatPinned(const QString& entryId, bool pin)
{
    if (entryId == AirSource::savedEntryId()) {
        settings.setSavedUnpinned(!pin);
        settings.savePersonal();
        return;
    }
    // A removed contact or a group left counts no more against the limit.
    QSet<QString> present;
    for (auto it = friendWidgets.constBegin(); it != friendWidgets.constEnd(); ++it) {
        present.insert(AirSource::friendEntryId(it.key()));
    }
    for (auto it = groupWidgets.constBegin(); it != groupWidgets.constEnd(); ++it) {
        present.insert(AirSource::groupEntryId(it.key()));
    }
    QStringList pins = Air::presentPins(settings.getPinnedChats(), present);
    if (Air::pinChat(&pins, entryId, pin) == Air::PinChange::Full) {
        AirToast::post(this, AirStrings::text(AirStrings::Text::ChatPinLimit));
        return;
    }
    settings.setPinnedChats(pins);
    settings.savePersonal();
}

void Widget::unpinGoneChat(const QString& entryId)
{
    QStringList pins = settings.getPinnedChats();
    if (pins.removeAll(entryId) > 0) {
        settings.setPinnedChats(pins);
        settings.savePersonal();
    }
}

void Widget::askDeleteChosenChats(const QStringList& entryIds)
{
    using AirStrings::Text;
    if (entryIds.isEmpty()) {
        return;
    }
    // The words of iOS (E21): the count in the question, what happens in one sentence, the verb.
    AirDialog::confirm(
        this, AirStrings::text(Text::ChatsDeleteTitle).arg(AirStrings::appNumber(entryIds.size())),
        AirStrings::text(Text::ChatsDeleteMessage), AirStrings::text(Text::Delete),
        AirDialog::Verb::Danger, [this, entryIds] {
            deleteChosenChats(entryIds);
            if (airList) {
                airList->endChoice();
            }
        });
}

void Widget::deleteChosenChats(const QStringList& entryIds)
{
    bool failed = false;
    for (const QString& entryId : entryIds) {
        // A chat gone while the question was open is simply not found.
        const Air::ForwardRoute route = Air::forwardRoute(entryId);
        switch (route.kind) {
        case Air::ForwardRoute::Kind::Friend:
            failed = !deleteFriendConversation(ToxPk(route.key)) || failed;
            break;
        case Air::ForwardRoute::Kind::Group:
            // The chat and its history go, left first while we are in it (MESSAGE-MENU.md 5.1,
            // Delete; GROUP-SETTINGS.md section 8, rule 5).
            deleteGroup(GroupId(QByteArray::fromHex(route.key.toLatin1())));
            break;
        case Air::ForwardRoute::Kind::Saved:
            // Every note goes (MESSAGE-MENU.md 5.1, Delete); the row stays, as Saved Messages does.
            if (notesForm) {
                notesForm->deleteAllNotes();
            }
            break;
        case Air::ForwardRoute::Kind::None:
            break;
        }
    }
    settings.savePersonal();
    if (failed) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::ErrorClearHistoryTitle),
                          AirStrings::text(AirStrings::Text::TryAgain));
    }
}

bool Widget::deleteFriendConversation(const ToxPk& friendPk)
{
    Friend* const frnd = friendList->findFriend(friendPk);
    const std::shared_ptr<ChatHistory> chatLog = friendChatLogs.value(friendPk);
    if (!frnd || !chatLog) {
        return true;
    }
    // As Clear history in the dossier: the log takes what waits for the person with it.
    if (!chatLog->clearHistory()) {
        return false;
    }
    const QString entryId = AirSource::friendEntryId(friendPk);
    unpinGoneChat(entryId);
    if (settings.isFavoriteChat(entryId)) {
        settings.setFavoriteChat(entryId, false);
    }
    // KHANDAQ (a chat's own sound, 30.11.2026, as iOS's ChatNotifications.chatWillBeDeleted): its
    // sound goes with it.
    if (airLocal) {
        airLocal->setChatSound(friendPk, QString());
    }
    // What was unread went with it, and the row's mark with the flag (AirSource::unreadFor).
    if (FriendWidget* const widget = friendWidgets.value(friendPk)) {
        widget->resetEventFlags();
        widget->updateStatusLight();
    }
    // The row stands among the contacts with no conversation, by name, as on iOS.
    if (settings.getFriendActivity(friendPk).isValid()) {
        moveFriendActivity(*frnd, QDateTime());
    }
    return true;
}

GenericChatForm* Widget::formOfEntry(const QString& entryId) const
{
    const Air::ForwardRoute route = Air::forwardRoute(entryId);
    switch (route.kind) {
    case Air::ForwardRoute::Kind::Saved:
        return notesForm;
    case Air::ForwardRoute::Kind::Friend:
        return chatForms.value(ToxPk(route.key), nullptr);
    case Air::ForwardRoute::Kind::Group:
        return groupChatForms.value(GroupId(QByteArray::fromHex(route.key.toLatin1()))).data();
    case Air::ForwardRoute::Kind::None:
        break;
    }
    return nullptr;
}

QVector<Air::ForwardChat> Widget::forwardChats(bool withFiles) const
{
    QVector<Air::ForwardChat> chats;
    if (!airSource) {
        return chats;
    }
    for (const Air::Entry& entry : airSource->entries()) {
        GenericChatForm* const form = formOfEntry(entry.id);
        if (!form) {
            continue;
        }
        Air::ForwardChat chat;
        chat.entry = entry;
        // KHANDAQ (inbox #122): a chat whose Send is off now is dimmed with the words of its hint.
        chat.refusal = form->forwardRefusal(withFiles);
        chats.append(chat);
    }
    return chats;
}

void Widget::forwardMessages(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                             bool withFiles, const QString& privateOf)
{
    if (!airSource || items.isEmpty()) {
        return;
    }
    auto* const picker = new AirChatPicker();
    picker->setChats(forwardChats(withFiles), privateOf);
    const QPointer<AirChatPicker> shown(picker);
    const QPointer<GenericChatForm> source(from);
    AirDialog* const dialog =
        AirDialog::confirm(from, AirStrings::text(AirStrings::Text::ForwardTitle), QString(),
                           AirStrings::text(AirStrings::Text::ForwardSend), AirDialog::Verb::Ink,
                           [this, shown, source, items] {
                               if (shown) {
                                   sendForward(source.data(), items, shown->chosenIds(),
                                               shown->comment());
                               }
                               // KHANDAQ (inbox #168): Send ends the choice of Select it came
                               // from; Cancel and Esc leave it.
                               if (source) {
                                   source->forwardSent();
                               }
                           });
    if (!dialog) {
        delete picker;
        return;
    }
    dialog->setContent(picker);
    // KHANDAQ (inbox #122): Send counts the chats chosen and is off while none is; Enter and a
    // double click send as it does.
    const QPointer<AirDialog> asking(dialog);
    const auto follow = [asking, shown] {
        if (!asking || !shown) {
            return;
        }
        const int count = shown->chosenIds().size();
        asking->setVerb(count > 0 ? AirStrings::forwardSendText(count)
                                  : AirStrings::text(AirStrings::Text::ForwardSend),
                        AirStrings::forwardSendSpoken(count));
        asking->setVerbEnabled(count > 0);
    };
    connect(picker, &AirChatPicker::choiceChanged, dialog, follow);
    connect(picker, &AirChatPicker::heightChanged, dialog, &AirDialog::contentChanged);
    connect(picker, &AirChatPicker::sendAsked, dialog, [asking] {
        if (asking) {
            asking->accept();
        }
    });
    // A chat that goes while the picker is open goes from it, and one whose Send turns off dims.
    connect(airSource, &AirSource::changed, picker, [this, shown, withFiles] {
        if (shown) {
            shown->updateChats(forwardChats(withFiles));
        }
    });
    follow();
    picker->focusSearch();
}

void Widget::choosePersonForFiles(GroupChatForm* from, const QStringList& paths,
                                  const QString& caption, bool asAlbum)
{
    if (!airSource || paths.isEmpty()) {
        return;
    }
    // People only: no group, no Khandaq Community, no Saved Messages.
    const auto people = [this] {
        QVector<Air::ForwardChat> chats;
        for (const Air::ForwardChat& chat : forwardChats(true)) {
            if (chat.entry.kind == Air::EntryKind::Direct
                || chat.entry.kind == Air::EntryKind::Contact) {
                chats.append(chat);
            }
        }
        return chats;
    };
    auto* const picker = new AirChatPicker();
    picker->setOneChat(true);
    picker->setChats(people());
    const QPointer<AirChatPicker> shown(picker);
    AirDialog* const dialog = AirDialog::confirm(
        from, AirStrings::text(AirStrings::Text::LongSendPersonal), QString(),
        AirStrings::text(AirStrings::Text::ComposeSend), AirDialog::Verb::Ink,
        [this, shown, paths, caption, asAlbum] {
            if (!shown || shown->chosenIds().isEmpty()) {
                return;
            }
            const QString id = shown->chosenIds().constFirst();
            sendFilesToPerson(id, shown->titleOf(id), paths, caption, asAlbum);
        });
    if (!dialog) {
        delete picker;
        return;
    }
    dialog->setContent(picker);
    const QPointer<AirDialog> asking(dialog);
    const auto follow = [asking, shown] {
        if (asking && shown) {
            asking->setVerbEnabled(!shown->chosenIds().isEmpty());
        }
    };
    connect(picker, &AirChatPicker::choiceChanged, dialog, follow);
    connect(picker, &AirChatPicker::heightChanged, dialog, &AirDialog::contentChanged);
    connect(picker, &AirChatPicker::sendAsked, dialog, [asking] {
        if (asking) {
            asking->accept();
        }
    });
    connect(airSource, &AirSource::changed, picker, [shown, people] {
        if (shown) {
            shown->updateChats(people());
        }
    });
    follow();
    picker->focusSearch();
}

void Widget::sendFilesToPerson(const QString& entryId, const QString& title,
                               const QStringList& paths, const QString& caption, bool asAlbum)
{
    const Air::ForwardRoute route = Air::forwardRoute(entryId);
    const ToxPk key =
        route.kind == Air::ForwardRoute::Kind::Friend ? ToxPk(route.key) : ToxPk();
    ChatForm* const form = key.isEmpty() ? nullptr : chatForms.value(key, nullptr);
    const bool friendNow = form != nullptr && friendList->findFriend(key) != nullptr;
    const bool blocked = !key.isEmpty() && airLocal != nullptr && airLocal->isBlocked(key);
    if (!Air::takesPersonalSend(friendNow, blocked)) {
        AirDialog::notice(this, AirStrings::text(AirStrings::Text::FileNotSentTitle),
                          AirStrings::text(AirStrings::Text::LongSendBlocked)
                              .arg(Names::isolate(title)));
        return;
    }
    openAirEntry(entryId);
    form->sendFilesFrom(paths, caption, asAlbum);
}

void Widget::sendForward(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                         const QStringList& chosen, const QString& comment)
{
    // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): a photo or a video that came as one is cleaned again when
    // it is forwarded, off the main thread, so what an older client left in it does not go on to a third person; a
    // file goes as it is. What cannot be cleaned is left out and offered as a file to the same chats.
    const QStringList media = Air::MediaClean::forwardMedia(items);
    if (media.isEmpty()) {
        sendForwardPrepared(from, items, chosen, comment);
        return;
    }
    const QString folder =
        Air::MediaClean::sentFolder(Spaces::mediaRoot(settings.getPaths().getAppDataDirPath()));
    const QPointer<GenericChatForm> source(from);
    using Copies = QHash<QString, QString>;
    auto* const preparing = new QFutureWatcher<Copies>(this);
    connect(preparing, &QFutureWatcher<Copies>::finished, this,
            [this, preparing, source, items, chosen, comment] {
                const Copies copies = preparing->result();
                preparing->deleteLater();
                QStringList refused;
                const QVector<Air::ForwardItem> going = Air::MediaClean::forwardPrepared(items, copies, &refused);
                // When nothing went, the comment waits with the files for the answer.
                if (!going.isEmpty()) {
                    sendForwardPrepared(source.data(), going, chosen, comment);
                }
                QVector<Air::ForwardItem> asFiles;
                for (const QString& path : refused) {
                    Air::ForwardItem file;
                    file.filePath = path;
                    // KHANDAQ (15.12.2026): as a file, under the name it came with.
                    for (const Air::ForwardItem& item : items) {
                        if (item.filePath == path) {
                            file.fileName = item.fileName;
                            break;
                        }
                    }
                    asFiles.append(file);
                }
                const QString words = going.isEmpty() ? comment : QString();
                const QPointer<Widget> self(this);
                GenericChatForm::offerAsFiles(this, refused, [self, source, asFiles, chosen, words] {
                    if (Widget* const window = self.data()) {
                        window->sendForwardPrepared(source.data(), asFiles, chosen, words);
                    }
                });
            });
    preparing->setFuture(QtConcurrent::run(&Air::fileReads(), [media, folder]() {
        Copies copies;
        for (const QString& path : media) {
            const Air::MediaClean::Prepared prepared = Air::MediaClean::prepare(path, folder);
            if (prepared.outcome != Air::MediaClean::Prepared::Outcome::Refused) {
                copies.insert(path, prepared.path);
            }
        }
        return copies;
    }));
}

void Widget::sendForwardPrepared(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                                 const QStringList& chosen, const QString& comment)
{
    // What goes is read now: a message deleted since the picker opened is left out.
    const QVector<Air::ForwardFacts> facts =
        Air::forwardFactsOf(items, [from](const Air::ForwardItem& item) {
            return !from || from->stillForwardable(item);
        });
    QStringList going;
    QHash<QString, QString> titles;
    for (const Air::ForwardChat& chat : forwardChats(false)) {
        titles.insert(chat.entry.id, chat.entry.title);
    }
    for (const QString& id : chosen) {
        // A chat gone since is no longer anywhere to send to.
        if (formOfEntry(id)) {
            going.append(id);
        }
    }
    const Air::ForwardPlan plan = Air::forwardPlan(going, facts, comment);
    // KHANDAQ (02.12.2026, inbox #113): the header goes in our language where every client reads
    // it so, in English otherwise (task 25, batch 0: in a language they do not read, always).
    Air::ForwardWords words;
    words.from = AirStrings::text(AirStrings::Text::ForwardedFrom);
    words.nobody = AirStrings::text(AirStrings::Text::ForwardedNobody);
    const Air::ForwardWords header = Air::readableForwardWords(words, Translator::locale().name());
    const QVector<Air::ForwardOutcome> outcomes =
        Air::forwardEach(plan, items, header,
                         [this, &titles](const QString& id, const QVector<Air::ForwardPiece>& pieces) {
                             Air::ForwardOutcome outcome;
                             outcome.title = titles.value(id);
                             if (GenericChatForm* const form = formOfEntry(id)) {
                                 const GenericChatForm::ForwardTaken taken = form->takeForward(pieces);
                                 outcome.went = taken.went;
                                 outcome.refusal = taken.refusal;
                             }
                             return outcome;
                         });
    const Air::ForwardResult result = Air::forwardResult(outcomes, plan.deleted);
    if (!result.open.isEmpty()) {
        openAirEntry(result.open);
    }
    // One sound for the whole forward, as for one Send (docs/SOUNDS.md).
    if (result.sound) {
        onSentByPerson();
    }
    if (!result.lines.isEmpty()) {
        const QString said = AirStrings::forwardToastText(result.lines);
        if (result.held) {
            AirToast::postHeld(this, said, AirStrings::text(AirStrings::Text::Close));
        } else {
            AirToast::post(this, said);
        }
    }
}

void Widget::showAirBackgroundMenu(const QPoint& globalPos)
{
    // Creating and joining a group are found in one place: New group, whose panel also joins.
    QMenu menu(this);
    QAction* const newContactAction = menu.addAction(AirStrings::text(AirStrings::Text::NewContact));
    QAction* const newGroupAction = menu.addAction(AirStrings::text(AirStrings::Text::NewGroupTitle));
    QAction* const chosenAction = menu.exec(globalPos);
    if (chosenAction == newContactAction) {
        openNewContact(QString());
    } else if (chosenAction == newGroupAction) {
        openNewGroup();
    }
}

void Widget::showStatusMenu(const QPoint& globalPos)
{
    QMenu menu(this);
    menu.addAction(statusOnline);
    menu.addAction(statusAway);
    menu.addAction(statusBusy);
    // KHANDAQ (task 18, D3): the window's own menu, on every system, has Lock while a lock is set.
    if (lockAction->isVisible()) {
        menu.addSeparator();
        menu.addAction(lockAction);
    }
    menu.exec(globalPos);
}

#ifdef KHANDAQ_SCREENSHOT_HOOK
/**
 * Test builds only (cmake -DKHANDAQ_SCREENSHOT_HOOK=ON): plays a script of window states and saves
 * the window to PNG files, for the redesign review pages. One command per line:
 * wait <ms> | size <w> <h> | theme system|light|dark | lang <code> | filter <name> |
 * query <text> | open <title> | send <title>|<text> | favorite|unfavorite <title> |
 * compact on|off | settings [section] | reveal <object name> | add | click <object name> |
 * press <name> | drag <object name> <x1> <y1> <x2> <y2> | type <text> | hours <title>|<hours ago,...> |
 * notedelete|noteedit <text> |
 * newcontact [text] | toxlink <tox:...> | fill <object name>|<text> | key <key> | focuslist |
 * card accept|decline|password <words> | newgroup [contact] | joingroup [text] | private <member> |
 * groupask <member>|moderator|member|observer|remove | sendfile <title>|<path>[|<path>...] |
 * forwardfile <title>|<path> |
 * memberwrite <group title>|<key>|<text> | membermenu <key> | msgmenu <n>[|<share>] |
 * personwrite <title or *>|<seconds ago>|<text> |
 * caption <text> |
 * hidemember|showmember <group title>|<key> |
 * pace <members> [relayed] | access microphone|camera granted|undecided|denied |
 * voicefile <path>|off | circlepreview <title>|<mp4>|<ms> | selfid <path> | groupid <path> |
 * hold <object name> down|up | frameprobe <path> <ms> <runs> |
 * network offline|online|report <path>|diagnostics <path> |
 * waitband <words>|<ms> | band hold|leave|open | minimize | restore | link <address> | clear |
 * callcamera <picture>[|<picture>...] | callmic <path> | waitcall <phase>|<ms> | wakecall <title> | trayhide |
 * quote <text> | spoken list|log | grab <file.png> | grabpopup <file.png> |
 * frames <count> <ms> <path prefix> | audit <label> | idle <ms> <label> |
 * least <name> <depth> <label> | lock | quit
 * The title "saved" names the saved messages; the group commands act on the open group. access
 * sets what the system answers before a call, without asking it; voicefile records the voice
 * notes from a file of raw 16-bit samples at 48 kHz instead of the microphone. A click lands once
 * the line is done, so a menu it opens does not hold the script; grabpopup saves that menu, and key
 * goes to it.
 * waitband holds the script until news that comes over the network is up as the band. spoken writes
 * what a screen reader is offered in the list or the open transcript into the log, one line each.
 * frames, audit and idle are the ones of AirWalk: the window saved while a motion runs, the focus
 * order, names and room of its controls, and what it paints while nothing happens.
 */
void Widget::runShotScript(const QString& path)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly | QIODevice::Text)) {
        qWarning() << "Screenshot script not readable:" << path;
        return;
    }
    auto lines = std::make_shared<QStringList>(QString::fromUtf8(file.readAll()).split('\n'));
    const auto entryByTitle = [this](const QString& title) {
        if (title == QStringLiteral("saved")) {
            return AirSource::savedEntryId();
        }
        for (Friend* frnd : friendList->getAllFriends()) {
            if (frnd->getDisplayedName() == title) {
                return AirSource::friendEntryId(frnd->getPublicKey());
            }
        }
        for (Group* group : groupList->getAllGroups()) {
            if (group->getDisplayedName() == title) {
                return AirSource::groupEntryId(group->getPersistentId());
            }
        }
        return QString();
    };
    const auto openGroupForm = [this]() -> QSharedPointer<GroupChatForm> {
        const Group* const group = activeChatroomWidget ? activeChatroomWidget->getGroup() : nullptr;
        return group ? groupChatForms.value(group->getPersistentId())
                     : QSharedPointer<GroupChatForm>();
    };
    auto* const runner = new QTimer(this);
    runner->setSingleShot(true);
    // How long waitband has held the script so far.
    auto waited = std::make_shared<QElapsedTimer>();
    connect(runner, &QTimer::timeout, this, [this, lines, runner, entryByTitle, openGroupForm, waited] {
        int delay = 150;
        while (!lines->isEmpty()) {
            const QString line = lines->takeFirst().trimmed();
            if (line.isEmpty() || line.startsWith('#')) {
                continue;
            }
            const QString command = line.section(' ', 0, 0);
            const QString rest = line.section(' ', 1);
            qDebug() << "Screenshot script:" << line;
            if (command == QStringLiteral("wait")) {
                delay = rest.toInt();
            } else if (command == QStringLiteral("size")) {
                showNormal();
                resize(rest.section(' ', 0, 0).toInt(), rest.section(' ', 1, 1).toInt());
            } else if (command == QStringLiteral("theme")) {
                settings.setThemeMode(rest == QStringLiteral("dark")    ? Settings::ThemeMode::Dark
                                      : rest == QStringLiteral("light") ? Settings::ThemeMode::Light
                                                                        : Settings::ThemeMode::System);
                delay = 600;
            } else if (command == QStringLiteral("lang")) {
                settings.setTranslation(rest);
                Translator::translate(settings.getTranslation());
                delay = 600;
            } else if (command == QStringLiteral("filter")) {
                airController->setFilter(Air::filterFromName(rest));
            } else if (command == QStringLiteral("query")) {
                airBand->commandLine()->setText(rest);
            } else if (command == QStringLiteral("open")) {
                openAirEntry(entryByTitle(rest));
            } else if (command == QStringLiteral("autodelete")) {
                // KHANDAQ (task 31): autodelete <title>|<seconds>: the timer of the chat with that
                // person, or our own timer in that group, as its row sets it, of any whole minutes, so
                // that a walk need not wait an hour for the first end (as Android's debug hook
                // AUTO_DELETE).
                const QString entryId = entryByTitle(rest.section('|', 0, 0).trimmed());
                const qint64 seconds = rest.section('|', 1).trimmed().toLongLong();
                if (autoDelete && entryId.startsWith(QStringLiteral("f:"))) {
                    autoDelete->change(entryId.mid(2), seconds, false);
                } else if (autoDelete && entryId.startsWith(QStringLiteral("c:"))) {
                    autoDelete->setOwn(entryId.mid(2), seconds, false);
                } else {
                    qWarning() << "No chat with a person for auto-delete:" << rest;
                }
            } else if (command == QStringLiteral("wakecall")) {
                // wakecall <title>: the wake of a call to the contact (Widget::wakeForCall, WAKE.md W10), with no
                // call at all: a walk wakes a test phone so and never opens this computer's microphone. Only in a
                // build with this hook, which no release has.
                const QString entryId = entryByTitle(rest.trimmed());
                if (entryId.startsWith(QStringLiteral("f:"))) {
                    wakeForCall(ToxPk(entryId.mid(2)));
                }
            } else if (command == QStringLiteral("send")) {
                // send <title>|<text>: titles may hold spaces.
                const QString entryId = entryByTitle(rest.section('|', 0, 0).trimmed());
                const QString text = rest.section('|', 1);
                if (entryId == AirSource::savedEntryId()) {
                    notesDispatcher->sendMessage(false, text);
                } else if (entryId.startsWith(QStringLiteral("f:"))) {
                    const auto dispatcher = friendMessageDispatchers.value(ToxPk(entryId.mid(2)));
                    if (dispatcher) {
                        dispatcher->sendMessage(false, text);
                    }
                } else if (entryId.startsWith(QStringLiteral("c:"))) {
                    const auto dispatcher = groupMessageDispatchers.value(
                        GroupId(QByteArray::fromHex(entryId.mid(2).toLatin1())));
                    if (dispatcher) {
                        dispatcher->sendMessage(false, text);
                    }
                }
            } else if (command == QStringLiteral("notedelete")
                       || command == QStringLiteral("noteedit")) {
                // notedelete <text>: asks to delete the newest saved message with this text;
                // noteedit <text>: puts it into the field to be edited, as its menu does.
                bool found = false;
                for (auto idx = notesLog->getNextIdx(); idx > notesLog->getFirstIdx() && !found;) {
                    idx = idx - 1;
                    const ChatLogItem& item = notesLog->at(idx);
                    if (notesLog->isShown(idx) && item.getContentType() == ChatLogItem::ContentType::message
                        && item.getContentAsMessage().message.content == rest) {
                        if (command == QStringLiteral("notedelete")) {
                            notesForm->askToDelete(idx);
                        } else {
                            notesForm->startEdit(idx);
                        }
                        found = true;
                    }
                }
                if (!found) {
                    qWarning() << "No saved message to"
                               << (command == QStringLiteral("notedelete") ? "delete:" : "edit:")
                               << rest;
                }
            } else if (command == QStringLiteral("favorite")
                       || command == QStringLiteral("unfavorite")) {
                settings.setFavoriteChat(entryByTitle(rest), command == QStringLiteral("favorite"));
            } else if (command == QStringLiteral("network")) {
                // network offline: the node reads this computer's network as gone, as without one.
                // network online: as it is again. The band of no network follows both.
                // network report <path>: the network part of the log for support, into a file.
                // network diagnostics <path>: what Copy diagnostics copies, into a file.
                if (rest == QStringLiteral("offline") || rest == QStringLiteral("online")) {
                    airSource->setNetworkForWalk(rest == QStringLiteral("online"));
                    // The next step comes at once, so a grab after a short wait catches the
                    // change halfway through its cross-fade.
                    delay = 0;
                } else if (rest.startsWith(QStringLiteral("report "))) {
                    QFile report(rest.mid(7));
                    if (!report.open(QIODevice::WriteOnly | QIODevice::Truncate)
                        || report.write(airSource->networkReport().toUtf8()) < 0) {
                        qWarning() << "Network report not saved:" << report.fileName();
                    }
                } else if (rest.startsWith(QStringLiteral("diagnostics "))) {
                    QFile diagnostics(rest.mid(12));
                    if (!diagnostics.open(QIODevice::WriteOnly | QIODevice::Truncate)
                        || diagnostics.write(airSource->networkDiagnostics().toUtf8()) < 0) {
                        qWarning() << "Network diagnostics not saved:" << diagnostics.fileName();
                    }
                } else {
                    qWarning() << "No network state named" << rest;
                }
            } else if (command == QStringLiteral("compact")) {
                settings.setCompactLayout(rest == QStringLiteral("on"));
            } else if (command == QStringLiteral("settings")) {
                // settings [section]: the settings page, at a section named as its object names
                // say it (appearance, notifications, sounds, privacy, transfer, network, window,
                // about).
                onShowSettings();
                AirSettingsPage::Section section = AirSettingsPage::Section::Appearance;
                if (!rest.isEmpty() && !AirSettingsPage::sectionNamed(rest, &section)) {
                    qWarning() << "No settings section named" << rest;
                }
                settingsScreen().showSection(section);
            } else if (command == QStringLiteral("reveal")) {
                // reveal <object name>: scrolls the content column to a widget, a settings group.
                QWidget* const target =
                    contentLayout ? contentLayout->mainContent->findChild<QWidget*>(rest) : nullptr;
                QScrollArea* scroller = nullptr;
                for (QWidget* parent = target ? target->parentWidget() : nullptr;
                     parent && !scroller; parent = parent->parentWidget()) {
                    scroller = qobject_cast<QScrollArea*>(parent);
                }
                if (scroller) {
                    scroller->ensureWidgetVisible(target);
                } else {
                    qWarning() << "Nothing to reveal:" << rest;
                }
            } else if (command == QStringLiteral("add")) {
                onAddClicked();
            } else if (command == QStringLiteral("newcontact")) {
                // newcontact [text]: New contact, with text in its ID field as if pasted.
                openNewContact(rest);
            } else if (command == QStringLiteral("toxlink")) {
                // toxlink <link>: a link as another instance hands it over (KHANDAQ, links, task 11).
                nexus.openLink(rest);
            } else if (command == QStringLiteral("toxsave")) {
                // toxsave <path>: a profile file opened with the app while a profile is open.
                askImportProfile(rest);
            } else if (command == QStringLiteral("newgroup")) {
                // newgroup [contact]: New group, with that contact chosen for the invitations.
                const QString entryId = rest.isEmpty() ? QString() : entryByTitle(rest);
                openNewGroup(entryId.startsWith(QStringLiteral("f:")) ? entryId.mid(2) : QString());
            } else if (command == QStringLiteral("joingroup")) {
                // joingroup [text]: New group on joining by key, with text in the key field.
                // KHANDAQ (GRP-19): joingroup @<title>: the key of the group in the list so titled
                // (a walk does not know the key a group of another instance got).
                QString text = rest;
                if (rest.startsWith(QLatin1Char('@'))) {
                    for (const Group* const group : groupList->getAllGroups()) {
                        if (group->getDisplayedName() == rest.mid(1).trimmed()) {
                            text = group->getPersistentId().toString();
                        }
                    }
                }
                openJoinGroup(text);
            } else if (command == QStringLiteral("private")) {
                // private <member>: the private messages with that member of the open group.
                const QSharedPointer<GroupChatForm> form = openGroupForm();
                const Group* const group =
                    activeChatroomWidget ? activeChatroomWidget->getGroup() : nullptr;
                QString key;
                if (group) {
                    const int number = static_cast<int>(group->getId());
                    for (const uint32_t peerId : core->getGroupPeerList(number)) {
                        if (core->getGroupPeerName(number, static_cast<int>(peerId)) == rest) {
                            key = core->getGroupPeerPk(number, static_cast<int>(peerId)).toString();
                        }
                    }
                }
                if (form && !key.isEmpty()) {
                    form->openPrivate(key);
                } else {
                    qWarning() << "No member to write to:" << rest;
                }
            } else if (command == QStringLiteral("memberwrite")) {
                // memberwrite <group title>|<key>|<text>: KHANDAQ (GRP-09) a text of that member
                // comes live to that group, as toxcore hands it over.
                static uint32_t shotWireId = 0x5A000000;
                const QString title = rest.section('|', 0, 0).trimmed();
                const Group* found = nullptr;
                for (Group* const group : groupList->getAllGroups()) {
                    if (group->getDisplayedName() == title) {
                        found = group;
                    }
                }
                if (found) {
                    onGroupMessageReceived(static_cast<int>(found->getId()),
                                           ToxPk(rest.section('|', 1, 1).trimmed()),
                                           rest.section('|', 2), false, ++shotWireId);
                } else {
                    qWarning() << "No group to write to:" << title;
                }
            } else if (command == QStringLiteral("personwrite")) {
                // personwrite <title>|<seconds ago>|<text>: KHANDAQ (inbox #198) a msgV3 text of that
                // contact comes now, its trailer saying it was written that long ago (it waited for
                // us), as toxcore hands it over.
                static quint8 shotTextId = 0;
                const QString title = rest.section('|', 0, 0).trimmed();
                const qint64 ago = rest.section('|', 1, 1).trimmed().toLongLong();
                Friend* found = nullptr;
                for (Friend* const frnd : friendList->getAllFriends()) {
                    // "*": the first contact, whose name a walk may not know.
                    if (frnd->getDisplayedName() == title || (title == QStringLiteral("*") && !found)) {
                        found = frnd;
                    }
                }
                if (found) {
                    onFriendMessageReceived(found->getId(), rest.section('|', 2), false,
                                            QByteArray(32, static_cast<char>(0x40 + ++shotTextId)),
                                            static_cast<quint32>(QDateTime::currentSecsSinceEpoch() - ago));
                } else {
                    qWarning() << "No person to write from:" << title;
                }
            } else if (command == QStringLiteral("membermenu")) {
                // membermenu <key>: the menu of that member of the open group (grabpopup, key).
                if (const QSharedPointer<GroupChatForm> form = openGroupForm()) {
                    form->memberMenuForShots(rest.trimmed());
                }
            } else if (command == QStringLiteral("memberitem")) {
                // memberitem <key or name>|<item>: KHANDAQ (GRP-02) an item of that member's menu in
                // the open group, by the word of the vectors (details opens their own page).
                if (const QSharedPointer<GroupChatForm> form = openGroupForm()) {
                    form->memberItemForShots(rest.section('|', 0, 0).trimmed(),
                                             rest.section('|', 1).trimmed());
                }
            } else if (command == QStringLiteral("hidemember")
                       || command == QStringLiteral("showmember")) {
                // hidemember|showmember <group title>|<key>: KHANDAQ (GRP-09) as the member's menu
                // in that group does it, open or not.
                const QString title = rest.section('|', 0, 0).trimmed();
                QSharedPointer<GroupChatForm> form;
                for (Group* const group : groupList->getAllGroups()) {
                    if (group->getDisplayedName() == title) {
                        form = groupChatForms.value(group->getPersistentId());
                    }
                }
                if (form) {
                    form->hideMemberForShots(rest.section('|', 1, 1).trimmed(),
                                             command == QStringLiteral("hidemember"));
                } else {
                    qWarning() << "No group to hide a member in:" << title;
                }
            } else if (command == QStringLiteral("groupask")) {
                // groupask <member>|<action>: the question before an action on that member.
                const QSharedPointer<GroupChatForm> form = openGroupForm();
                const QString verb = rest.section('|', 1).trimmed();
                const Air::MemberAction action =
                    verb == QStringLiteral("moderator")  ? Air::MemberAction::MakeModerator
                    : verb == QStringLiteral("member")   ? Air::MemberAction::MakeMember
                    : verb == QStringLiteral("observer") ? Air::MemberAction::MakeObserver
                                                         : Air::MemberAction::Remove;
                if (form) {
                    form->askMemberActionForShots(rest.section('|', 0, 0).trimmed(), action);
                }
            } else if (command == QStringLiteral("fill")) {
                // fill <object name>|<text>: types text into a field of New contact, as a person.
                AirTextField* field = nullptr;
                for (AirTextField* candidate :
                     findChildren<AirTextField*>(rest.section('|', 0, 0).trimmed())) {
                    if (candidate->isVisible()) {
                        field = candidate;
                        break;
                    }
                }
                // KHANDAQ (GRP-10): or a password field, the place of a group's password and its
                // question.
                AirSecretField* secret = nullptr;
                for (AirSecretField* candidate :
                     findChildren<AirSecretField*>(rest.section('|', 0, 0).trimmed())) {
                    if (!field && candidate->isVisible()) {
                        secret = candidate;
                        break;
                    }
                }
                // KHANDAQ (inbox #114): or a plain line, the field of the search of a conversation
                // (searchLine), whatever letters it takes.
                QLineEdit* plain = nullptr;
                for (QLineEdit* candidate :
                     findChildren<QLineEdit*>(rest.section('|', 0, 0).trimmed())) {
                    if (!field && !secret && candidate->isVisible()) {
                        plain = candidate;
                        break;
                    }
                }
                if (field) {
                    field->edit()->setFocus();
                    field->edit()->selectAll();
                    field->edit()->insertPlainText(rest.section('|', 1));
                } else if (secret) {
                    secret->edit()->setFocus();
                    secret->edit()->selectAll();
                    secret->edit()->insert(rest.section('|', 1));
                } else if (plain) {
                    plain->setFocus();
                    plain->selectAll();
                    plain->insert(rest.section('|', 1));
                } else {
                    qWarning() << "No field to fill:" << rest;
                }
            } else if (command == QStringLiteral("key")) {
                // key <key>: one press of a key, such as Return, Esc, Backspace or /, for the
                // widget with the focus; it goes through the shortcuts first, as a real one does,
                // which needs the window to be the active one.
                activateWindow();
                // KHANDAQ (task 18, D8): a run the system did not bring to the front is told so by Qt, as the window
                // after a switch of spaces is a new one.
                QApplication::setActiveWindow(this);
                const QKeySequence sequence = QKeySequence::fromString(rest);
                // A menu that is open takes the key, else the widget with the focus.
                const auto keyTarget = [this]() -> QWidget* {
                    if (QWidget* const popup = QApplication::activePopupWidget()) {
                        return popup;
                    }
                    QWidget* const focus = QApplication::focusWidget();
                    // KHANDAQ (task 18, D8): behind the lock the keys are the lock screen's, as they are when the
                    // window is in front; a run the system did not bring to the front has no focus to send them to.
                    AirLockScreen* const lockScreen = isLocked() ? lockCover->screen() : nullptr;
                    if (lockScreen && (!focus || !lockScreen->isAncestorOf(focus))) {
                        return static_cast<QWidget*>(lockScreen);
                    }
                    return focus ? focus : this;
                };
                QWidget* const target = keyTarget();
                if (sequence.isEmpty()) {
                    qWarning() << "Unknown key:" << rest;
                } else {
                    const int code = sequence[0];
                    const auto key = static_cast<Qt::Key>(code & ~Qt::KeyboardModifierMask);
                    const auto modifiers =
                        static_cast<Qt::KeyboardModifiers>(code & Qt::KeyboardModifierMask);
                    QString text;
                    if (key >= Qt::Key_Space && key <= Qt::Key_AsciiTilde) {
                        text = QString(QChar(key)).toLower();
                    } else if (key == Qt::Key_Return || key == Qt::Key_Enter) {
                        text = QStringLiteral("\r");
                    } else if (key == Qt::Key_Escape) {
                        text = QString(QChar(0x1b));
                    } else if (key == Qt::Key_Backspace) {
                        text = QStringLiteral("\b");
                    } else if (key == Qt::Key_Tab) {
                        text = QStringLiteral("\t");
                    }
                    QKeyEvent press(QEvent::KeyPress, key, modifiers, text);
                    QCoreApplication::sendEvent(target, &press);
                    QKeyEvent release(QEvent::KeyRelease, key, modifiers, text);
                    QCoreApplication::sendEvent(keyTarget(), &release);
                }
            } else if (command == QStringLiteral("click")) {
                // click <object name>: a button of the window, the chat title for the dossier, say.
                QAbstractButton* button = nullptr;
                for (QAbstractButton* candidate : findChildren<QAbstractButton*>(rest)) {
                    if (candidate->isVisible()) {
                        button = candidate;
                        break;
                    }
                }
                // The entries of a transcript live in its scene, so their buttons are no children
                // of the window: the one in the transcript that shows is taken.
                const QWidgetList everyWidget = QApplication::allWidgets();
                for (QWidget* const candidate : everyWidget) {
                    auto* const embedded = qobject_cast<QAbstractButton*>(candidate);
                    if (button || !embedded || embedded->objectName() != rest
                        || !embedded->isVisible()) {
                        continue;
                    }
                    QGraphicsProxyWidget* const proxy = embedded->window()->graphicsProxyWidget();
                    const QList<QGraphicsView*> views =
                        proxy && proxy->scene() ? proxy->scene()->views() : QList<QGraphicsView*>();
                    for (QGraphicsView* const view : views) {
                        if (view->isVisible()) {
                            button = embedded;
                        }
                    }
                }
                if (button) {
                    // After this line: a menu the click opens runs its own loop, which the next
                    // lines of the script then run in.
                    QTimer::singleShot(0, button, &QAbstractButton::click);
                } else {
                    qWarning() << "Nothing to click:" << rest;
                }
            } else if (command == QStringLiteral("press")) {
                // press <name>: the button on screen that is named so or says so, for the switches,
                // menu fields and choices of the settings, which have no object names.
                QAbstractButton* button = nullptr;
                for (QAbstractButton* const candidate : findChildren<QAbstractButton*>()) {
                    if (candidate->isVisible()
                        && (candidate->accessibleName() == rest || candidate->text() == rest)) {
                        button = candidate;
                        break;
                    }
                }
                if (button) {
                    QTimer::singleShot(0, button, &QAbstractButton::click);
                } else {
                    qWarning() << "Nothing to press:" << rest;
                }
            } else if (command == QStringLiteral("hold")) {
                // KHANDAQ (MED-19, 14.12.2026): hold <object name> down|up: the left button
                // pressed in the middle of the widget so named that shows, and let go there by a
                // later line: a hold of the field's button records a voice note while it lasts.
                QWidget* target = nullptr;
                for (QWidget* const candidate : findChildren<QWidget*>(rest.section(' ', 0, 0))) {
                    if (candidate->isVisible()) {
                        target = candidate;
                        break;
                    }
                }
                const QString way = rest.section(' ', 1, 1);
                if (!target || (way != QStringLiteral("down") && way != QStringLiteral("up"))) {
                    qWarning() << "Nothing to hold:" << rest;
                } else {
                    const QPoint middle = target->rect().center();
                    QMouseEvent event(way == QStringLiteral("down") ? QEvent::MouseButtonPress
                                                                   : QEvent::MouseButtonRelease,
                                      middle, target->mapToGlobal(middle), Qt::LeftButton,
                                      way == QStringLiteral("down") ? Qt::LeftButton : Qt::NoButton,
                                      Qt::NoModifier);
                    QCoreApplication::sendEvent(target, &event);
                }
            } else if (command == QStringLiteral("drag")) {
                // KHANDAQ (parity MED-02, 11.12.2026): drag <object name> <x1> <y1> <x2> <y2>: the left button
                // pressed at the first point of the widget so named that shows, moved there in eight steps to the
                // second and let go, the points in fractions of its width and height (a line drawn on a photo).
                QWidget* target = nullptr;
                for (QWidget* const candidate : findChildren<QWidget*>(rest.section(' ', 0, 0))) {
                    if (candidate->isVisible()) {
                        target = candidate;
                        break;
                    }
                }
                if (target) {
                    const auto point = [target, &rest](int first) {
                        return QPoint(qRound(target->width() * rest.section(' ', first, first).toDouble()),
                                      qRound(target->height() * rest.section(' ', first + 1, first + 1).toDouble()));
                    };
                    const QPoint from = point(1);
                    const QPoint to = point(3);
                    QMouseEvent press(QEvent::MouseButtonPress, from, target->mapToGlobal(from), Qt::LeftButton,
                                      Qt::LeftButton, Qt::NoModifier);
                    QCoreApplication::sendEvent(target, &press);
                    constexpr int steps = 8;
                    for (int step = 1; step <= steps; ++step) {
                        const QPoint at = from + (to - from) * step / steps;
                        QMouseEvent move(QEvent::MouseMove, at, target->mapToGlobal(at), Qt::NoButton,
                                         Qt::LeftButton, Qt::NoModifier);
                        QCoreApplication::sendEvent(target, &move);
                    }
                    QMouseEvent release(QEvent::MouseButtonRelease, to, target->mapToGlobal(to), Qt::LeftButton,
                                        Qt::NoButton, Qt::NoModifier);
                    QCoreApplication::sendEvent(target, &release);
                } else {
                    qWarning() << "Nothing to drag:" << rest;
                }
            } else if (command == QStringLiteral("type")) {
                // type <text>: the message field of the open conversation; \n starts a new line.
                auto* const field =
                    contentLayout ? contentLayout->mainContent->findChild<ChatTextEdit*>() : nullptr;
                if (field) {
                    field->setFocus();
                    field->setPlainText(
                        QString(rest).replace(QStringLiteral("\\n"), QStringLiteral("\n")));
                    field->moveCursor(QTextCursor::End);
                } else {
                    qWarning() << "No message field to type into";
                }
            } else if (command == QStringLiteral("focuslist")) {
                // focuslist: the list takes the keyboard as Tab gives it, cursor and all.
                activateWindow();
                airList->setFocus(Qt::TabFocusReason);
            } else if (command == QStringLiteral("rowmenu")) {
                // KHANDAQ (parity CNT-07): rowmenu <title>: the menu of the row of the chat with that
                // title, as a right click opens it; the next lines run in its loop (grabpopup, key).
                const QString entryId = entryByTitle(rest);
                AirListView::SpokenLine row;
                if (!airList->spokenLine(QStringLiteral("entry:") + entryId, &row)) {
                    qWarning() << "No row for a menu:" << rest;
                } else {
                    const QPoint at = airList->viewport()->mapToGlobal(row.rect.center());
                    QTimer::singleShot(0, this, [this, entryId, at] { showAirEntryMenu(entryId, at); });
                }
            } else if (command == QStringLiteral("msgmenu")) {
                // KHANDAQ (parity MSG-29): msgmenu <n>[|<share>]: the menu of the n-th entry the
                // open transcript shows, counted from its end, as a right click at that share of
                // its width (0.5 by default) opens it; the next lines run with it open.
                ChatWidget* log = nullptr;
                for (ChatWidget* const candidate : findChildren<ChatWidget*>()) {
                    if (candidate->isVisible()) {
                        log = candidate;
                    }
                }
                const std::vector<std::pair<ChatLogIdx, QRect>> shown =
                    log ? log->shownEntries() : std::vector<std::pair<ChatLogIdx, QRect>>();
                const int nth = rest.section('|', 0, 0).toInt();
                bool hasShare = false;
                const double share = rest.section('|', 1, 1).toDouble(&hasShare);
                if (!log || nth < 1 || static_cast<size_t>(nth) > shown.size()) {
                    qWarning() << "No entry for a menu:" << rest;
                } else {
                    const QRect box = shown.at(shown.size() - static_cast<size_t>(nth)).second;
                    const double across = hasShare ? share : 0.5;
                    const int x = box.left() + static_cast<int>(across * box.width());
                    const QPoint at = log->viewport()->mapTo(log, QPoint(x, box.center().y()));
                    const QPointer<ChatWidget> target(log);
                    QTimer::singleShot(0, this, [target, at] {
                        if (target) {
                            emit target->customContextMenuRequested(at);
                        }
                    });
                }
            } else if (command == QStringLiteral("caption")) {
                // KHANDAQ (parity MSG-29): caption <text>: the caption of the photos and videos
                // asked to be sent now, as a person types it under them.
                QLineEdit* field = nullptr;
                for (OutgoingAlbum* const album : findChildren<OutgoingAlbum*>()) {
                    if (album->isVisible()) {
                        field = album->findChild<QLineEdit*>();
                    }
                }
                if (field) {
                    field->setText(rest);
                } else {
                    qWarning() << "No caption to fill:" << rest;
                }
            } else if (command == QStringLiteral("listclick")) {
                // KHANDAQ (parity CNT-07): listclick <title>[|ctrl|shift]: a click on the row of the
                // chat with that title, with the key held, as the mouse gives it.
                const QString entryId = entryByTitle(rest.section('|', 0, 0).trimmed());
                const QString held = rest.section('|', 1).trimmed();
                const Qt::KeyboardModifiers modifiers =
                    held == QStringLiteral("ctrl")    ? Qt::ControlModifier
                    : held == QStringLiteral("shift") ? Qt::ShiftModifier
                                                      : Qt::NoModifier;
                AirListView::SpokenLine row;
                if (!airList->spokenLine(QStringLiteral("entry:") + entryId, &row)) {
                    qWarning() << "No row to click:" << rest;
                } else {
                    activateWindow();
                    airList->setFocus(Qt::MouseFocusReason);
                    const QPoint at = row.rect.center();
                    QMouseEvent press(QEvent::MouseButtonPress, at, airList->viewport()->mapToGlobal(at),
                                      Qt::LeftButton, Qt::LeftButton, modifiers);
                    QCoreApplication::sendEvent(airList->viewport(), &press);
                    QMouseEvent release(QEvent::MouseButtonRelease, at,
                                        airList->viewport()->mapToGlobal(at), Qt::LeftButton,
                                        Qt::NoButton, modifiers);
                    QCoreApplication::sendEvent(airList->viewport(), &release);
                }
            } else if (command == QStringLiteral("card")) {
                // card accept|decline|password <words>: answers the request or invitation card
                // whose message, group name or key starts with the words, as its button does.
                const QString verb = rest.section(' ', 0, 0);
                const QString words = rest.section(' ', 1).trimmed();
                QString requestId;
                for (const Air::Request& request : airSource->requests()) {
                    if (!words.isEmpty()
                        && (request.message.startsWith(words) || request.groupName.startsWith(words)
                            || request.publicKey.startsWith(words, Qt::CaseInsensitive))) {
                        requestId = request.id;
                        break;
                    }
                }
                if (requestId.isEmpty()) {
                    qWarning() << "No card:" << rest;
                } else if (verb == QStringLiteral("accept")) {
                    acceptAirRequest(requestId);
                } else if (verb == QStringLiteral("password")) {
                    // KHANDAQ (GRP-10): Join with a password on an invitation's card.
                    askInvitePassword(requestId);
                } else {
                    declineAirRequest(requestId);
                }
            } else if (command == QStringLiteral("sendfile")) {
                // sendfile <title>|<path>: a file from this computer to a person, through the
                // checks of the paperclip, so a refusal is said as it is to a person. KHANDAQ (task
                // 24, D2): to a group as a file pasted there, its question and all.
                const QString entryId = entryByTitle(rest.section('|', 0, 0).trimmed());
                // KHANDAQ (MED-25): several paths are chosen at once, as photos of an album are.
                QStringList paths;
                for (const QString& one : rest.section('|', 1).split(QLatin1Char('|'))) {
                    if (!one.trimmed().isEmpty()) {
                        paths.append(one.trimmed());
                    }
                }
                QObject* form = nullptr;
                const char* method = "sendLocalFiles";
                if (entryId.startsWith(QStringLiteral("f:"))) {
                    form = chatForms.value(ToxPk(entryId.mid(2)));
                } else if (entryId == AirSource::savedEntryId()) {
                    // KHANDAQ (MED-04): into Saved Messages, as a file chosen there is.
                    form = notesForm;
                    method = "onPasteFiles";
                } else if (entryId.startsWith(QStringLiteral("c:"))) {
                    form = groupChatForms
                               .value(GroupId(QByteArray::fromHex(entryId.mid(2).toLatin1())))
                               .data();
                    method = "onPasteFiles";
                }
                if (!form || paths.isEmpty()
                    || !QMetaObject::invokeMethod(form, method, Qt::DirectConnection,
                                                  Q_ARG(QStringList, paths))) {
                    qWarning() << "Nothing to send:" << rest;
                }
            } else if (command == QStringLiteral("forwardfile")) {
                // forwardfile <title>|<path>: KHANDAQ (MED-25) a file of this computer forwarded to
                // the chat of title as Forward sends a file that came (sendForward), a photo or a
                // video cleaned first.
                const QString entryId = entryByTitle(rest.section('|', 0, 0).trimmed());
                Air::ForwardItem item;
                item.filePath = rest.section('|', 1).trimmed();
                if (entryId.isEmpty() || item.filePath.isEmpty()) {
                    qWarning() << "Nothing to forward:" << rest;
                } else {
                    sendForward(nullptr, {item}, {entryId}, QString());
                }
            } else if (command == QStringLiteral("pace")) {
                // pace <members> [relayed]: KHANDAQ (task 24, D2) the members and the relay every
                // group's files are weighed by from now on; 0 gives each group its own again.
                const bool relayed = rest.section(' ', 1, 1) == QStringLiteral("relayed");
                core->setGroupSendPaceForShots(rest.section(' ', 0, 0).toInt(), relayed);
            } else if (command == QStringLiteral("access")) {
                // access microphone|camera granted|undecided|denied
                const QString what = rest.section(' ', 1, 1);
                MediaAccess::setStateForShots(rest.section(' ', 0, 0) == QStringLiteral("camera")
                                                  ? MediaAccess::Device::Camera
                                                  : MediaAccess::Device::Microphone,
                                              what == QStringLiteral("denied") ? MediaAccess::State::Denied
                                              : what == QStringLiteral("undecided")
                                                  ? MediaAccess::State::Undecided
                                                  : MediaAccess::State::Granted);
            } else if (command == QStringLiteral("camerastandins")) {
                // KHANDAQ (parity MED-07): camerastandins: Camera of the attach menu takes a made-up
                // camera and microphone from now on; those of the computer are never opened.
                AirCameraShot::useStandIns();
            } else if (command == QStringLiteral("camera")) {
                // camera <title>: Camera of the attach menu of that chat, as chosen in the menu.
                const QString entryId = entryByTitle(rest.trimmed());
                QObject* form = nullptr;
                if (entryId.startsWith(QStringLiteral("f:"))) {
                    form = chatForms.value(ToxPk(entryId.mid(2)));
                } else if (entryId == AirSource::savedEntryId()) {
                    form = notesForm;
                } else if (entryId.startsWith(QStringLiteral("c:"))) {
                    form = groupChatForms.value(GroupId(QByteArray::fromHex(entryId.mid(2).toLatin1()))).data();
                }
                if (!form || !QMetaObject::invokeMethod(form, "openCamera")) {
                    qWarning() << "No chat to open the camera of:" << rest;
                }
            } else if (command == QStringLiteral("qrcamera")) {
                // KHANDAQ (parity CNT-03, wave 3): qrcamera <picture>[|<picture>...]|none: Camera
                // of the QR menu reads made-up pictures of the walk (AirWalk::pictureCamera), or the
                // computer has no camera; its own camera stays off either way.
                static QPointer<VideoSource> walkCamera;
                delete walkCamera.data();
                AirQrCamera::Camera camera;
                if (rest != QStringLiteral("none")) {
                    // split() and removeAll(): Qt::SkipEmptyParts came in Qt 5.14, after Windows' 5.12.
                    QStringList paths = rest.split(QLatin1Char('|'));
                    paths.removeAll(QString());
                    std::unique_ptr<VideoSource> made = AirWalk::pictureCamera(paths);
                    if (made) {
                        made->setParent(this);
                        walkCamera = made.release();
                        camera.source = walkCamera.data();
                    }
                }
                const bool present = camera.source != nullptr;
                camera.present = [present] { return present; };
                AirQrCamera::setCamera(camera);
            } else if (command == QStringLiteral("callcamera")) {
                // KHANDAQ (CALL-04, 13.12.2026): callcamera <picture>[|<picture>...]: the camera of
                // calls (the call and our box of the stage) shows made-up pictures of the walk
                // (AirWalk::pictureCamera); the computer's own camera stays off. Before any call.
                static QPointer<VideoSource> callCamera;
                cameraSource.setStandIn(nullptr);
                delete callCamera.data();
                QStringList paths = rest.split(QLatin1Char('|'));
                paths.removeAll(QString());
                std::unique_ptr<VideoSource> made = AirWalk::pictureCamera(paths);
                if (made) {
                    made->setParent(this);
                    callCamera = made.release();
                    cameraSource.setStandIn(callCamera.data());
                } else {
                    qWarning() << "No camera of pictures for calls:" << rest;
                }
            } else if (command == QStringLiteral("callmic")) {
                // KHANDAQ (CALL-04, 13.12.2026): callmic <path>: the microphone of calls says raw
                // 16-bit samples at 48 kHz from a file (AirWalk::fileCallAudio), not the computer's
                // microphone. Before any call: the calls keep the sound they started with.
                static std::unique_ptr<IAudioControl> callAudio;
                std::unique_ptr<IAudioControl> made = AirWalk::fileCallAudio(audio, rest);
                if (made) {
                    core->getAv()->setAudio(*made);
                    callAudio = std::move(made);
                } else {
                    qWarning() << "No sound for the microphone of calls:" << rest;
                }
            } else if (command == QStringLiteral("trayhide")) {
                // KHANDAQ (CALL-04, 13.12.2026): trayhide: the window goes to the tray, as Close does
                // with Close to tray on.
                hide();
            } else if (command == QStringLiteral("circlefile")) {
                // KHANDAQ (MED-19): circlefile <chat title>|<mp4>|<ms>: a circle of ours from that
                // file, sent the way a recording sends one (GenericChatForm::sendCircleForShots).
                GenericChatForm* const form = formOfEntry(entryByTitle(rest.section('|', 0, 0)));
                if (!form) {
                    qWarning() << "No chat for a circle:" << rest;
                } else {
                    form->sendCircleForShots(rest.section('|', 1, 1),
                                             rest.section('|', 2, 2).toLongLong());
                }
            } else if (command == QStringLiteral("circlepreview")) {
                // KHANDAQ (MED-19, 13.12.2026): circlepreview <chat title>|<mp4>|<ms>: a circle of
                // ours from that file in its preview, as a recording stopped there; "click
                // composerSend" then sends it as a person would
                // (GenericChatForm::showCirclePreviewForShots).
                GenericChatForm* const form = formOfEntry(entryByTitle(rest.section('|', 0, 0)));
                if (!form) {
                    qWarning() << "No chat for a circle:" << rest;
                } else {
                    form->showCirclePreviewForShots(rest.section('|', 1, 1),
                                                    rest.section('|', 2, 2).toLongLong());
                }
            } else if (command == QStringLiteral("selfid")) {
                // KHANDAQ (13.12.2026): selfid <path>: our Tox ID into a file, for a second
                // instance of a walk to add us (newcontact), never through the clipboard.
                QFile out(rest);
                if (!out.open(QIODevice::WriteOnly | QIODevice::Truncate)
                    || out.write(core->getSelfId().toString().toUtf8()) < 0) {
                    qWarning() << "Own ID not saved:" << rest;
                }
            } else if (command == QStringLiteral("groupid")) {
                // KHANDAQ (task 32): groupid <path>: the chat id of the open group into a file, for a
                // second start that names it the QA Community (KHANDAQ_QA_COMMUNITY).
                const QSharedPointer<GroupChatForm> form = openGroupForm();
                const Group* const group = activeChatroomWidget ? activeChatroomWidget->getGroup() : nullptr;
                QFile out(rest);
                if (!form || !group || !out.open(QIODevice::WriteOnly | QIODevice::Truncate)
                    || out.write(group->getPersistentId().getByteArray().toHex().toUpper()) < 0) {
                    qWarning() << "Group ID not saved:" << rest;
                }
            } else if (command == QStringLiteral("voicefile")) {
                // voicefile <path>|off: the sound of a voice note from a file, not the microphone.
                if (rest == QStringLiteral("off")) {
                    AirVoiceRecorder::instance().setTestMicrophone(nullptr);
                } else {
                    const QString soundPath = rest;
                    AirVoiceRecorder::instance().setTestMicrophone(
                        [soundPath] { return AirWalk::fileMicrophone(soundPath); });
                }
            } else if (command == QStringLiteral("waitband")) {
                // waitband <words>|<ms>: holds the script until the band that is up says the words
                // in its title or text, ms at most; news from the network comes when it comes.
                const QString words = rest.section('|', 0, 0).trimmed();
                const qint64 most = rest.section('|', 1).trimmed().toLongLong();
                const AirBanner* const band = AirBanner::current(this);
                const bool found = band && !words.isEmpty()
                                   && (band->content().title.contains(words)
                                       || band->content().body.contains(words));
                if (!waited->isValid()) {
                    waited->start();
                }
                if (!found && waited->elapsed() < most) {
                    lines->prepend(line);
                    delay = 100;
                } else {
                    if (!found) {
                        qWarning() << "No band came:" << words;
                    }
                    waited->invalidate();
                }
            } else if (command == QStringLiteral("waitcall")) {
                // KHANDAQ (CALL-04, 13.12.2026): waitcall incoming|outgoing|active|none|<ms>: holds the
                // script until the call band of a chat is in that phase (none: of every chat), ms at
                // most; the other side calls and answers when the network brings it.
                const QString wanted = rest.section('|', 0, 0).trimmed();
                const qint64 most = rest.section('|', 1).trimmed().toLongLong();
                bool found = wanted == QStringLiteral("none");
                for (ChatForm* const form : chatForms) {
                    const AirCallBand* const callBand = form ? form->callBandOfChat() : nullptr;
                    if (!callBand) {
                        continue;
                    }
                    const AirCallBand::Phase phase = callBand->phase();
                    const QString named = phase == AirCallBand::Phase::Incoming   ? QStringLiteral("incoming")
                                          : phase == AirCallBand::Phase::Outgoing ? QStringLiteral("outgoing")
                                          : phase == AirCallBand::Phase::Active   ? QStringLiteral("active")
                                          : phase == AirCallBand::Phase::Waiting  ? QStringLiteral("waiting")
                                                                                  : QStringLiteral("none");
                    if (wanted == QStringLiteral("none")) {
                        found = found && named == wanted;
                    } else if (named == wanted) {
                        found = true;
                    }
                }
                if (!waited->isValid()) {
                    waited->start();
                }
                if (!found && waited->elapsed() < most) {
                    lines->prepend(line);
                    delay = 100;
                } else {
                    if (!found) {
                        qWarning() << "No call came to be" << wanted;
                    }
                    waited->invalidate();
                }
            } else if (command == QStringLiteral("band")) {
                // band hold|leave|open: the pointer comes over the band that is up, goes off it,
                // or clicks it, as the mouse gives it.
                AirBanner* const band = AirBanner::current(this);
                if (!band) {
                    qWarning() << "No band to" << rest;
                } else if (rest == QStringLiteral("hold") || rest == QStringLiteral("leave")) {
                    QEvent crossing(rest == QStringLiteral("hold") ? QEvent::Enter : QEvent::Leave);
                    QCoreApplication::sendEvent(band, &crossing);
                } else if (rest == QStringLiteral("open")) {
                    const QPoint at = band->rect().center();
                    QMouseEvent press(QEvent::MouseButtonPress, at, band->mapToGlobal(at),
                                      Qt::LeftButton, Qt::LeftButton, Qt::NoModifier);
                    QCoreApplication::sendEvent(band, &press);
                    QMouseEvent release(QEvent::MouseButtonRelease, at, band->mapToGlobal(at),
                                        Qt::LeftButton, Qt::NoButton, Qt::NoModifier);
                    QCoreApplication::sendEvent(band, &release);
                } else {
                    qWarning() << "No band action" << rest;
                }
            } else if (command == QStringLiteral("minimize")) {
                // minimize: the window goes to the Dock, so news is the system's to say.
                showMinimized();
            } else if (command == QStringLiteral("restore")) {
                showNormal();
                raise();
                activateWindow();
            } else if (command == QStringLiteral("link")) {
                // link <address>: a click on the message that is this link alone, in the transcript
                // on screen, given to its view as the mouse gives it.
                bool clicked = false;
                const QList<ChatWidget*> views =
                    contentLayout ? contentLayout->mainContent->findChildren<ChatWidget*>()
                                  : QList<ChatWidget*>();
                for (ChatWidget* const view : views) {
                    // ChatWidget keeps a scene of its own under the same name as the view's.
                    QGraphicsScene* const scene = static_cast<QGraphicsView*>(view)->scene();
                    if (clicked || !view->isVisible() || !scene) {
                        continue;
                    }
                    const QList<QGraphicsItem*> items = scene->items();
                    for (QGraphicsItem* const item : items) {
                        if (item->type() != ChatLineContent::ChatLineContentType) {
                            continue;
                        }
                        const Text* const text =
                            qobject_cast<const Text*>(static_cast<ChatLineContent*>(item));
                        if (!text || !text->isVisible() || text->getText() != rest) {
                            continue;
                        }
                        // The link starts the first line, at the start edge of the interface:
                        // right to left, a line stands at the right.
                        const QRectF box = text->sceneBoundingRect();
                        const qreal start = view->isRightToLeft()
                                                ? box.right() - AirTokens::Space::s8
                                                : box.left() + AirTokens::Space::s8;
                        const QPoint at = view->mapFromScene(QPointF(start, box.center().y()));
                        if (!view->viewport()->rect().contains(at)) {
                            continue;
                        }
                        const QPoint global = view->viewport()->mapToGlobal(at);
                        QMouseEvent press(QEvent::MouseButtonPress, at, global, Qt::LeftButton,
                                          Qt::LeftButton, Qt::NoModifier);
                        QCoreApplication::sendEvent(view->viewport(), &press);
                        QMouseEvent release(QEvent::MouseButtonRelease, at, global, Qt::LeftButton,
                                            Qt::NoButton, Qt::NoModifier);
                        QCoreApplication::sendEvent(view->viewport(), &release);
                        clicked = true;
                        break;
                    }
                }
                if (!clicked) {
                    qWarning() << "No link to click:" << rest;
                }
            } else if (command == QStringLiteral("clear")) {
                // clear: Clear displayed messages of the open group or of the saved messages, which
                // asks first, as its menu item does.
                QWidget* form = nullptr;
                if (const QSharedPointer<GroupChatForm> group = openGroupForm()) {
                    form = group.data();
                } else if (notesForm && notesForm->isVisible()) {
                    form = notesForm;
                }
                if (!form
                    || !QMetaObject::invokeMethod(form, "clearChatArea", Qt::DirectConnection,
                                                  Q_ARG(bool, true), Q_ARG(bool, true))) {
                    qWarning() << "Nothing to clear";
                }
            } else if (command == QStringLiteral("quote")) {
                // quote <text>: the open conversation quotes text, as Quote does with a selection.
                bool quoted = false;
                for (ChatQuotePreview* const preview : findChildren<ChatQuotePreview*>()) {
                    if (preview->parentWidget() && preview->parentWidget()->isVisible()) {
                        preview->setQuoteText(rest);
                        quoted = true;
                        break;
                    }
                }
                if (!quoted) {
                    qWarning() << "No conversation to quote in";
                }
            } else if (command == QStringLiteral("spoken")) {
                QWidget* target = nullptr;
                if (rest == QStringLiteral("list")) {
                    target = findChild<AirListView*>();
                } else {
                    for (ChatWidget* const log : findChildren<ChatWidget*>()) {
                        if (log->isVisible()) {
                            target = log;
                            break;
                        }
                    }
                }
                if (!target) {
                    qWarning() << "Nothing to speak in" << rest;
                } else {
                    for (const QString& said : AirAccessible::spokenTree(target)) {
                        qDebug().noquote() << "Spoken:" << said;
                    }
                }
            } else if (command == QStringLiteral("grab")) {
                if (!grab().save(rest)) {
                    qWarning() << "Screenshot not saved:" << rest;
                }
            } else if (command == QStringLiteral("frameprobe")) {
                // KHANDAQ (APP-10, 14.12.2026): frameprobe <path> <ms> <runs>: how evenly
                // animations of ms are stepped here, runs times, and what this computer offers to
                // step them by (AirFrameProbe::run), into path; the script goes on meanwhile.
                AirFrameProbe::run(this, rest.section(' ', 0, 0), rest.section(' ', 1, 1).toInt(),
                                   rest.section(' ', 2, 2).toInt());
            } else if (command == QStringLiteral("frames")) {
                AirWalk::frames(this, rest.section(' ', 0, 0).toInt(),
                                rest.section(' ', 1, 1).toInt(), rest.section(' ', 2));
            } else if (command == QStringLiteral("audit")) {
                AirWalk::audit(this, rest);
            } else if (command == QStringLiteral("idle")) {
                AirWalk::idle(this, rest.section(' ', 0, 0).toInt(), rest.section(' ', 1));
            } else if (command == QStringLiteral("least")) {
                // least <object name or "window"> <depth> <label>
                const QString name = rest.section(' ', 0, 0);
                QWidget* const root = name == QStringLiteral("window") ? static_cast<QWidget*>(this)
                                                                       : findChild<QWidget*>(name);
                AirWalk::least(root, rest.section(' ', 1, 1).toInt(), rest.section(' ', 2));
            } else if (command == QStringLiteral("grabpopup")) {
                // grabpopup <file.png>: the menu that is open, on its own.
                QWidget* const popup = QApplication::activePopupWidget();
                if (!popup || !popup->grab().save(rest)) {
                    qWarning() << "No menu to save:" << rest;
                }
            } else if (command == QStringLiteral("openfile")
                       || command == QStringLiteral("tapcircle")) {
                // openfile <file name>: KHANDAQ (MED-04) Open of the entry of that file in the
                // transcript on screen, as a click on its picture does. One * stands for any
                // words, as for the copy a send makes (video_ and eight hex digits, MED-25).
                // tapcircle <file name>: KHANDAQ (MED-19) a tap on the tile of that circle.
                const QString head = rest.section(QLatin1Char('*'), 0, 0);
                const QString tail = rest.contains(QLatin1Char('*'))
                                         ? rest.section(QLatin1Char('*'), 1)
                                         : QString();
                FileTransferWidget* entry = nullptr;
                for (QWidget* const candidate : QApplication::allWidgets()) {
                    auto* const shown = qobject_cast<FileTransferWidget*>(candidate);
                    const QString name = shown ? shown->file().fileName : QString();
                    const bool matches = rest.contains(QLatin1Char('*'))
                                             ? name.startsWith(head) && name.endsWith(tail)
                                                   && name.size() >= head.size() + tail.size()
                                             : name == rest;
                    if (shown && matches) {
                        entry = shown;
                    }
                }
                if (!entry) {
                    qWarning() << "No entry of a file to open";
                } else if (command == QStringLiteral("tapcircle")) {
                    if (AirCircleTile* const tile = entry->circleTile()) {
                        tile->tap();
                    } else {
                        qWarning() << "Not a circle:" << rest;
                    }
                } else {
                    entry->perform(Air::FileAction::Open);
                }
            } else if (command == QStringLiteral("window")) {
                // window <object name> grab <file.png> | key <key> | click <button name>: KHANDAQ
                // (MED-04) a window of its own that shows now, such as the viewer of a picture or a
                // video: its picture, a key to the widget with its focus, or a click on a button.
                // KHANDAQ (CALL-04, 13.12.2026): | tap: a press and a release in the middle of its
                // top edge, 4 px down | drag <dx> <dy>: from there by so much | where: its place and
                // size into the log, with its screen's work area and whether it shows.
                const QString name = rest.section(' ', 0, 0);
                const QString verb = rest.section(' ', 1, 1);
                const QString what = rest.section(' ', 2);
                QWidget* window = nullptr;
                for (QWidget* const candidate : QApplication::topLevelWidgets()) {
                    if ((candidate->isVisible() || verb == QStringLiteral("where"))
                        && candidate->objectName() == name) {
                        window = candidate;
                    }
                }
                QAbstractButton* const button =
                    window && verb == QStringLiteral("click")
                        ? window->findChild<QAbstractButton*>(what)
                        : nullptr;
                const QKeySequence sequence = QKeySequence::fromString(what);
                const auto mouseOn = [](QWidget* target, QEvent::Type type, const QPoint& local,
                                        Qt::MouseButtons buttons) {
                    const Qt::MouseButton which =
                        type == QEvent::MouseMove ? Qt::NoButton : Qt::LeftButton;
                    QMouseEvent event(type, local, target->mapToGlobal(local), which, buttons,
                                      Qt::NoModifier);
                    QCoreApplication::sendEvent(target, &event);
                };
                if (!window) {
                    qWarning() << "No window" << name;
                } else if (verb == QStringLiteral("tap") || verb == QStringLiteral("drag")) {
                    const QPoint from(window->width() / 2, 4);
                    const QPoint by(what.section(' ', 0, 0).toInt(), what.section(' ', 1, 1).toInt());
                    // Global points as the press saw them: a window that moves under the pointer
                    // does not move the points.
                    const QPoint globalFrom = window->mapToGlobal(from);
                    const auto at = [window, globalFrom](const QPoint& offset) {
                        return window->mapFromGlobal(globalFrom + offset);
                    };
                    mouseOn(window, QEvent::MouseButtonPress, from, Qt::LeftButton);
                    if (verb == QStringLiteral("drag")) {
                        mouseOn(window, QEvent::MouseMove, at(by / 2), Qt::LeftButton);
                        mouseOn(window, QEvent::MouseMove, at(by), Qt::LeftButton);
                    }
                    mouseOn(window, QEvent::MouseButtonRelease, at(verb == QStringLiteral("drag") ? by : QPoint()),
                            Qt::NoButton);
                } else if (verb == QStringLiteral("where")) {
                    const QScreen* const screen = QGuiApplication::screenAt(window->geometry().center());
                    qDebug().noquote() << "Walk window" << name << "at" << window->geometry()
                                       << "work area" << (screen ? screen->availableGeometry() : QRect())
                                       << "shown" << window->isVisible() << "app active"
                                       << (QGuiApplication::applicationState() == Qt::ApplicationActive)
                                       << "main shown" << (isVisible() && !isMinimized());
                    if (window->isVisible()) {
                        qDebug().noquote() << "Walk window" << name << "native"
                                           << CallWindow::nativeState(window->windowHandle());
                    }
                } else if (verb == QStringLiteral("grab")) {
                    if (!window->grab().save(what)) {
                        qWarning() << "Screenshot not saved:" << what;
                    }
                } else if (verb == QStringLiteral("key") && !sequence.isEmpty()) {
                    const int code = sequence[0];
                    const auto key = static_cast<Qt::Key>(code & ~Qt::KeyboardModifierMask);
                    const auto modifiers =
                        static_cast<Qt::KeyboardModifiers>(code & Qt::KeyboardModifierMask);
                    QWidget* const focus = window->focusWidget() ? window->focusWidget() : window;
                    QKeyEvent press(QEvent::KeyPress, key, modifiers);
                    QCoreApplication::sendEvent(focus, &press);
                    QKeyEvent release(QEvent::KeyRelease, key, modifiers);
                    QCoreApplication::sendEvent(focus, &release);
                } else if (button) {
                    QTimer::singleShot(0, button, &QAbstractButton::click);
                } else {
                    qWarning() << "Nothing to do in the window:" << line;
                }
            } else if (command == QStringLiteral("lock")) {
                // KHANDAQ (task 18, D8): Lock, as the menu, the tray and the shortcut take it.
                lockNow();
            } else if (command == QStringLiteral("quit")) {
                qApp->quit();
                return;
            } else {
                qWarning() << "Unknown screenshot command:" << line;
            }
            break;
        }
        if (!lines->isEmpty()) {
            runner->start(delay);
        }
    });
    runner->start(0);
}
#endif
