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

#pragma once

#include "ui_mainwindow.h"

#include <QDir>
#include <QElapsedTimer>
#include <QFileInfo>
#include <QMap>
#include <QMainWindow>
#include <QPointer>
#include <QSet>
#include <QSystemTrayIcon>
#include <QTimer>

#include "genericchatitemwidget.h"

#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "src/core/core.h"
#include "src/core/groupid.h"
#include "src/core/toxfile.h"
#include "src/core/toxid.h"
#include "src/core/toxpk.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airgroupfilestop.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airnotifylevel.h"
#include "src/model/air/airpushpreview.h"
#include "src/model/air/airwake.h"
#include "src/model/air/airalbum.h"
#include "src/model/air/airfileline.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airsounds.h"
#include "src/model/friendmessagedispatcher.h"
#include "src/model/groupmessagedispatcher.h"
#include "src/model/notificationgenerator.h"
#include "src/widget/air/airlockflow.h"
#include "src/widget/trayicons.h"
#if DESKTOP_NOTIFICATIONS
#include "src/platform/desktop_notifications/desktopnotify.h"
#else
#include "src/platform/traynotify.h"
#endif

#include <functional>

#define PIXELS_TO_ACT 7

namespace Ui {
class MainWindow;
}

namespace Air {
struct CommandOffer;
struct ForwardItem;
struct RowFacts;
enum class RowItem;
class FileSteps;
struct OfferPlan;
class SeenReceipts;
struct PrivateEntry;
namespace AutoDelete {
class People;
class Store;
struct End;
}
}

namespace Links {
struct Link;
}

class AddFriendForm;
struct AirMemberMatch;
class AirBand;
class AirBanner;
class AirCallBand;
class AirCallOnTop;
class AirCommandIdRow;
class AirController;
class AirListView;
class AirLinkCard;
class AirLocal;
class AirNewContact;
class AirNewGroup;
class AirNoChat;
class AirSettingsPage;
class AirSource;
class ChatBadgeBook;
class AirYouPage;
class WakeService;
class AlSink;
class AutoLock;
class Camera;
class ChatForm;
class CircleWidget;
class ContentDialog;
class ContentLayout;
class Core;
class FilesForm;
class Friend;
class FriendChatroom;
class FriendListWidget;
class FriendWidget;
class GenericChatroomWidget;
class Group;
class NotesChat;
class NotesDispatcher;
class NotesForm;
class GenericChatForm;
class SessionChatLog;
class GroupChatForm;
class GroupChatroom;
class GroupInvite;
class GroupWidget;
class LockCover;
class MaskablePixmapWidget;
class ProfileInfo;
class QActionGroup;
class QMenu;
class QPushButton;
class QSplitter;
class SystemTrayIcon;
class VideoSurface;
class UpdateCheck;
class UpdateInstaller;
class AirNameBand;
class AirUpdateBand;
class AirUpdateFlow;
class Settings;
class IChatLog;
class ChatHistory;
class OwnGroupLedger;
class NewMemberHistoryService;
class GroupHiddenListService;
class SmileyPack;
class CameraSource;
class Style;
class IMessageBoxManager;
class ContentDialogManager;
class FriendList;
class GroupList;
class IPC;
class ToxSave;
class Nexus;

class Widget final : public QMainWindow
{
    Q_OBJECT

private:
    enum class ActiveToolMenuButton
    {
        AddButton,
        GroupButton,
        TransferButton,
        SettingButton,
        None,
    };

    enum class DialogType
    {
        AddDialog,
        TransferDialog,
        SettingDialog,
        ProfileDialog,
        /** Saved Messages in a window of their own. */
        NotesDialog
    };

    enum class FilterCriteria
    {
        All = 0,
        Online,
        Offline,
        Friends,
        Groups
    };

public:
    Widget(Profile& profile_, IAudioControl& audio_, CameraSource& cameraSource,
        Settings& settings, Style& style, IPC& ipc, Nexus& nexus, QWidget* parent = nullptr);
    ~Widget() override;
    void init();
    void setCentralWidget(QWidget* widget, const QString& widgetName);
    QString getUsername();
    Camera* getCamera();
    static Widget* getInstance(IAudioControl* audio = nullptr);
    void showUpdateDownloadProgress();
    void addFriendDialog(const Friend* frnd, ContentDialog* dialog);
    void addGroupDialog(const Group* group, ContentDialog* dialog);
    /**
     * KHANDAQ (sounds, 29.11.2026): kind and backlog say what came, for its sound
     * (Air::Sounds::soundFor): the notice of a ringing call is Kind::Call, a text that waited in
     * the person's queue is backlog.
     */
    bool newFriendMessageAlert(const ToxPk& friendId, const QString& text,
                               Air::Sounds::Kind kind = Air::Sounds::Kind::Message,
                               bool backlog = false, QString filename = QString(),
                               size_t filesize = 0);
    /**
     * backlog: KHANDAQ (sounds, 29.11.2026) it came with the history sync of the group. mentioned:
     * KHANDAQ (sounds v2, 30.11.2026) it mentions us, which breaks the group's mute but in Khandaq
     * Community (docs/SOUNDS.md, rule 11).
     */
    /** KHANDAQ (task 18, D6): file, the message is a file of the group (its words, groupFileWords). */
    bool newGroupMessageAlert(const GroupId& groupId, const ToxPk& authorPk, const QString& message,
                              bool notify, bool backlog = false, bool mentioned = false, bool file = false,
                              const QString& entry = QString());
    bool getIsWindowMinimized();
    void updateIcons();

    static QString fromDialogType(DialogType type);
    ContentDialog* createContentDialog() const;
    ContentLayout* createContentDialog(DialogType type) const;

    static inline QIcon prepareIcon(QString path, int w = 0, int h = 0);

    bool groupsVisible() const;

    void resetIcon();
    void registerIpcHandlers();
    static bool toxActivateEventHandler(const QByteArray& data, void* userData);
    bool handleToxSave(const QString& path);
    /**
     * KHANDAQ (links, task 11): the card of a link (docs/LINKS.md §7), from Nexus's router, in
     * front: who or what the link is to and the one action there is, which goes only on a tap.
     */
    void showLink(const Links::Link& link);
    /** The card of a link that did not open: "damaged", "update" or "not_khandaq". */
    void showLinkError(const QString& message);
    /**
     * KHANDAQ (parity SYS-01, docs/DESIGN-forward-multi.md section 7): files another program shared,
     * from Nexus once the window is up and the lock open: the window comes to the front and asks
     * the chat they go to (AirShareDialog); that chat opens with them in its usual dialog of files,
     * where Send sends them. Files that are gone by then are left out; a share that comes while
     * another is asked replaces it, with the files of both.
     */
    void shareFiles(const QStringList& files);
    /**
     * KHANDAQ (task 16, stage 5): a link of kind "a" the router gives (docs/LINKS.md §7): its look in the preview of
     * Import appearance, or the link's error screen when the look is refused. Nothing is applied by it.
     */
    void showAppearanceLink(const QString& text);
    /**
     * A profile file opened with the app: it is moved in from the start window, after the question
     * whether to log out of this profile for it. A file that is no profile is said at once.
     */
    bool askImportProfile(const QString& path);

    /**
     * The start window is up (E19, E20): the window is made but waits behind it, and shows when
     * showFromStart() says so, not by itself.
     */
    void holdForStart();
    /** Where the window will stand, for the start window, which stands at startWindow, to grow into. */
    QRect frameForStart(const QRect& startWindow) const;
    /** Shows the window in frame, where the start window grew to; addFirstPerson opens New contact. */
    void showFromStart(const QRect& frame, bool addFirstPerson);
    /**
     * KHANDAQ (task 18, D2): locks now, over this window and the app's other windows: false, and nothing done,
     * without a lock set on this device. The menu item, the shortcut and the automatic lock come with D3.
     */
    bool lockNow();
    bool isLocked() const;
    /**
     * KHANDAQ (task 18, D3): after the lock was set, changed, opened or taken off: Lock is offered while a lock is
     * set, and the automatic lock watches while the window is open.
     */
    void refreshLock();

public slots:
    void reloadTheme();
    void onShowSettings();
    void onSeparateWindowClicked(bool separate);
    void onSeparateWindowChanged(bool separate, bool clicked);
    void setWindowTitle(const QString& title);
    void forceShow();
    void onConnected();
    void onDisconnected();
    void onStatusSet(Status::Status status);
    void onSelfAvatarLoaded(const QPixmap& pic);
    void setUsername(const QString& username);
    void setStatusMessage(const QString& statusMessage);
    void addFriend(uint32_t friendId, const ToxPk& friendPk);
    void addFriendFailed(const ToxPk& userId, const QString& errorInfo = QString());
    void onCoreFriendStatusChanged(int friendId, Status::Status status);
    void onFriendStatusChanged(const ToxPk& friendPk, Status::Status status);
    void onFriendStatusMessageChanged(int friendId, const QString& message);
    void onFriendDisplayedNameChanged(const QString& displayed);
    void onFriendUsernameChanged(int friendId, const QString& username);
    void onFriendAliasChanged(const ToxPk& friendId, const QString& alias);
    void onFriendMessageReceived(uint32_t friendnumber, const QString& message, bool isAction,
                                 const QByteArray& msgV3Id, quint32 msgV3Time);
    /**
     * KHANDAQ (MED-07): a text of a person in its turn: behind the offers that came before it and still wait for what
     * is on the disk of them (fileOffers), so that a caption that comes right after its photo stands after its entry
     * and is its caption (Air::isCaption), as on the phones. waitedInQueue: it waited in their queue (sounds).
     */
    void takeFriendMessage(uint32_t friendnumber, const QString& message, bool isAction, const QByteArray& msgV3Id,
                           quint32 msgV3Time, bool waitedInQueue);
    void onReceiptReceived(int friendId, ReceiptNum receipt);
    void onExtendedMessageSupport(uint32_t friendNumber, bool supported);
    void onFriendExtMessageReceived(uint32_t friendNumber, const QString& message);
    void onExtReceiptReceived(uint32_t friendNumber, uint64_t receiptId);
    void onFriendRequestReceived(const ToxPk& friendPk, const QString& message);
    void onFileReceiveRequested(const ToxFile& file);
    void onEmptyGroupCreated(uint32_t groupnumber, const GroupId& groupId, const QString& title);
    void onGroupJoined(int groupNum, const GroupId& groupId);
    void onGroupInviteReceived(const GroupInvite& inviteInfo);
    void onGroupInviteAccepted(const GroupInvite& inviteInfo);
    /**
     * KHANDAQ (29.11.2026, inbox #70): a contact told us their key in one of our groups (Core,
     * packet 162): kept for the invite list, an invitation of ours that waits for them goes, and
     * the toast says they are in the group already when our invitation to it just went.
     */
    void onContactGroupKeyKnown(const QString& groupKey, const QString& contactKey,
                                const QString& memberKey, bool alreadyInNotice);
    /**
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 4): a contact answered our
     * question about a member: yes makes the claim a link, no drops it, and a contact the exchange
     * made goes with it.
     */
    void onMemberKeyAnswered(const ToxPk& friendPk, const QByteArray& subject, bool yes);
    /**
     * KHANDAQ (GRP-21, section 7): toxcore gave us a new key in a group (we joined it again): the
     * members we were linked with there hear a silent offer from it.
     */
    void onOwnGroupKeyNoted(const QByteArray& chatId, const ToxPk& key, bool firstOfGroup);
    void onGroupInviteAcceptFailed(const QByteArray& chatId);
    void onGroupRejoinFailed(const QByteArray& chatId, uint32_t groupNumber);
    /**
     * KHANDAQ (parity GRP-05): the members of the group did not let us in (Air::GroupRefusal): said
     * once for each reason, and a wrong password is asked for again.
     */
    void onGroupJoinRefused(const QByteArray& chatId, int reason);
    /** KHANDAQ (parity GRP-06): the history of the group goes from this device; the group stays. */
    void clearGroupHistory(const GroupId& groupId);
    /** KHANDAQ (parity GRP-05): joining by key opens with the key of the group, on its password. */
    void askGroupPassword(const GroupId& groupId);
    void onGroupJoinByIdPrompt();
    void onGroupMessageReceived(int groupnumber, const ToxPk& author, const QString& message,
                                bool isAction, uint32_t messageId);
    /**
     * KHANDAQ (0.2.63): a text a member relayed from the history of the group
     * (Core::groupSyncedMessageReceived): shown under the time it was written, alerting nobody.
     * KHANDAQ (group notify parity, 2026-11-20): it counts as unread as a live one does, still
     * without a sound or a notification (ChatHistory::syncedMessageAdded).
     */
    void onGroupSyncedMessageReceived(int groupnumber, const ToxPk& author, const QString& message,
                                      uint32_t messageId, const QDateTime& sentAt,
                                      bool authorProved);
    /**
     * KHANDAQ (K-01, 29.11.2026, inbox #72): the author's own copy of a text relayed with its
     * author unproved came (Core::groupSyncedTextProved): its entry takes the author's name, here
     * and in the history. Nothing new shows, and nothing alerts. A live copy is confirmed to the
     * author as a live text is (GroupMessageDispatcher::onSyncedTextProved).
     */
    void onGroupSyncedTextProved(int groupnumber, const ToxPk& author, const QString& message,
                                 uint32_t messageId, bool live);
    /**
     * KHANDAQ (inbox #74): a text a member relayed under a key we had in the group before
     * (Core::groupSyncedOwnTextReceived), for the conversation of the group to tell whether it is
     * ours (GroupMessageDispatcher::onSyncedOwnTextReceived). Never an alert.
     */
    void onGroupSyncedOwnTextReceived(int groupnumber, const ToxPk& author, const QString& message,
                                      const QByteArray& words, uint32_t messageId,
                                      const QDateTime& sentAt);
    /**
     * KHANDAQ (30.11.2026): a member got the text the group gave messageId
     * (Core::groupDeliveryReceiptReceived): one of ours shows two checks once a member did.
     */
    void onGroupDeliveryReceiptReceived(int groupnumber, const ToxPk& member, uint32_t messageId);
    /**
     * KHANDAQ (task 14, desktop part 2): bytes, in memory or the file the core assembled them in
     * (Core::groupFileArrived), which goes where the file goes, or is deleted when it goes nowhere.
     */
    void onGroupFileReceived(int groupnumber, const ToxPk& sender, const QString& fileName,
                             const Air::GroupFileBytes& bytes, const QDateTime& timestamp,
                             bool wasSynced, const QByteArray& fileId, bool authorUnconfirmed,
                             qint64 sentMs = 0);
    /**
     * KHANDAQ (task 14, desktop part 2): a file of a group that comes, in memory or by its path.
     * KHANDAQ (05.12.2026, K-01): authorUnconfirmed, of a relayed one, another member than its
     * author relayed it (ToxFile::authorUnconfirmed).
     */
    void takeGroupFile(int groupnumber, const ToxPk& sender, const QString& fileName,
                       const Air::GroupFileBytes& bytes, const QDateTime& timestamp, bool wasSynced,
                       const QByteArray& fileId, bool authorUnconfirmed, qint64 sentMs = 0);
    /** KHANDAQ (task 14, desktop part 2): the file of the core of bytes goes, off this thread. */
    void dropGroupFileBytes(const Air::GroupFileBytes& bytes);
    void onGroupFileSent(int groupnumber, const QString& fileName, const QString& localPath,
                         qint64 fileSize, const QByteArray& fileId, const QString& replyHeader,
                         qint64 sentMs);
    /**
     * 0.2.56: a file we send into a group in chunks shows its progress while they go.
     * KHANDAQ (28.11.2026): and the quote of the reply it goes as (ToxFile::replyHeader).
     */
    void onGroupFileSendStarted(int groupnumber, const QString& fileName, const QString& localPath,
                                qint64 fileSize, const QByteArray& fileId,
                                const QString& replyHeader, qint64 sentMs);
    void onGroupFileSendProgress(const QByteArray& fileId, qint64 bytesSent);
    /** KHANDAQ (inbox #44): the BEGIN of our file went: the caption that waits for it goes. */
    void onGroupFileOffered(int groupnumber, const QByteArray& fileId);
    /**
     * KHANDAQ (0.2.60): a member asks for chunks of a group file the node does not hold: the
     * history says whether it is ours and may still go (Core::restoreSentGroupFile).
     */
    void onSentGroupFileWanted(int groupnumber, const QByteArray& chatId, const QByteArray& fileId);
    void onGroupFileSendWaiting(const QByteArray& fileId, bool waiting);
    void onGroupFileSendFailed(const QByteArray& fileId);
    /** 0.2.57: a file that comes into a group in chunks shows from its BEGIN, as under way. */
    void onGroupFileArrivalStarted(int groupnumber, const ToxPk& sender, const QString& fileName,
                                   qint64 fileSize, const QByteArray& fileId, qint64 sentMs);
    void onGroupFileArrivalProgress(const QByteArray& fileId, qint64 bytesReceived);
    void onGroupFileArrivalFailed(const QByteArray& fileId);
    /** An edit, a deletion or a reaction a friend sent (stage 3, item 10). */
    void onFriendMessageEffect(uint32_t friendnumber, const QByteArray& packet);
    /** KHANDAQ (0.2.57): a read receipt a friend sent, lossless packet 189. */
    void onFriendSeenReceived(uint32_t friendnumber, const QByteArray& packet);
    /** An edit, a deletion or a reaction a member sent to a group (stage 3, item 10). */
    void onGroupMessageEffect(int groupnumber, const ToxPk& sender, const QByteArray& packet);
    /** KHANDAQ (28.11.2026): the reply a file of a friend was sent as, packet 191. */
    void onFriendFileReplyReceived(uint32_t friendnumber, const QByteArray& packet);
    /** KHANDAQ (28.11.2026): the reply a file of a member was sent as, packet 0x45. */
    void onGroupFileReplyReceived(int groupnumber, const ToxPk& sender, const QByteArray& packet);
    void onGroupPeerlistChanged(uint32_t groupnumber);
    void onGroupPeerJoined(uint32_t groupnumber, uint32_t peerId, const ToxPk& peerPk);
    void onGroupPeerExited(uint32_t groupnumber, uint32_t peerId);
    void onGroupPeerNameChanged(uint32_t groupnumber, const ToxPk& peerPk, const QString& newName);
    void onGroupTitleChanged(uint32_t groupnumber, const QString& author, const QString& title,
                             const ToxPk& authorKey);
    void titleChangedByUser(const QString& title);
    /** KHANDAQ (inbox #13, 27.11): toxcore refused a rename of the group. */
    void onGroupTitleChangeFailed(uint32_t groupnumber);
    void onGroupSendFailed(uint32_t groupnumber);
    void onFriendTypingChanged(uint32_t friendnumber, bool isTyping);
    void nextChat();
    void previousChat();
    void onFriendDialogShown(const Friend* f);
    void onGroupDialogShown(Group* g);
    void toggleFullscreen();
    void refreshPeerListsLocal(const QString& username);
    void onUpdateAvailable();
    void onCoreChanged(Core& core);

signals:
    /** KHANDAQ (task 18, D4): the lock opened: what waited for it may go (the links of Nexus). */
    void lockOpened();
    void friendRequestAccepted(const ToxPk& friendPk);
    void friendRequested(const ToxId& friendAddress, const QString& message);
    void statusSet(Status::Status status);
    void statusSelected(Status::Status status);
    void usernameChanged(const QString& username);
    void changeGroupTitle(uint32_t groupnumber, const QString& title);
    void statusMessageChanged(const QString& statusMessage);
    void resized();
    void windowStateChanged(Qt::WindowStates states);

private slots:
    /**
     * KHANDAQ (inbox #91): the person clicked the system notification: the window comes forward,
     * as from the tray, and shows what the notification spoke of (showSystemNotification).
     */
    void openNotified();
    void onAddClicked();
    void onTransferClicked();
    void showProfile();
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): whether the profile name or our name in a group
     * breaks the name rules, kept from before them; the name band shows while one does. Asked at
     * the start, when You opens and when one of the names changes.
     */
    void checkOwnNames();
    /** Fix of the name band: the field of the first such name, with the name cleaned in it. */
    void fixOwnName();
    void openNewDialog(GenericChatroomWidget* widget);
    void onChatroomWidgetClicked(GenericChatroomWidget* widget);
    void onStatusMessageChanged(const QString& newStatusMessage);
    void removeFriend(const ToxPk& friendId);
    void copyFriendIdToClipboard(const ToxPk& friendId);
    void removeGroup(const GroupId& groupId);
    void setStatusOnline();
    void setStatusAway();
    void setStatusBusy();
    void onIconClick(QSystemTrayIcon::ActivationReason reason);
    void onUserAwayCheck();
    void onEventIconTick();
    void onTryCreateTrayIcon();
    void onSetShowSystemTray(bool newValue);
    void onSplitterMoved(int pos, int index);
    void friendRequestsUpdate();
    void onDialogShown(GenericChatroomWidget* widget);
    /** KHANDAQ (sounds, 29.11.2026): our call to the person rings on their side. */
    void outgoingNotification(const ToxPk& friendPk);
    /** connected: the call had connected; outgoing: it was ours (Air::Sounds::Event::CallEnded). */
    void onCallEnd(bool connected, bool outgoing);
    void incomingNotification(uint32_t friendNum);
    void onRejectCall(uint32_t friendId);
    /** The call with the person rings no more: answered, declined, ended or failed. */
    void onStopNotification(const ToxPk& friendPk);
    /** KHANDAQ (sounds, 29.11.2026): a call connected, ours or theirs. */
    void onCallConnected();
    /** KHANDAQ (sounds, 29.11.2026): the person sent from a conversation (message_out). */
    void onSentByPerson();
    /** KHANDAQ (0.2.91): in its turn (fileOffers, dispatchFileInTurn). */
    void dispatchFile(ToxFile file);
    void dispatchFileWithBool(ToxFile file, bool pausedOrBroken);
    void dispatchFileSendFailed(uint32_t friendId, const QString& fileName);
    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 7): why a file of the person did not come or
     * go, as a toast over their conversation, or over the window when it has none.
     */
    void tellAboutFile(uint32_t friendId, const QString& words);
    /**
     * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): the person asks for a file of
     * ours again: it is offered again under its id when Air::LargeFiles::reofferServes says so and
     * their budget allows it; otherwise nothing is answered.
     */
    void onFileAskedAgain(uint32_t friendId, const QByteArray& fileId);
    void connectCircleWidget(CircleWidget& circleWidget);
    void connectFriendWidget(FriendWidget& friendWidget);
    void searchCircle(CircleWidget& circleWidget);
    void updateFriendActivity(const Friend& frnd);
    void registerContentDialog(ContentDialog& contentDialog) const;

private:
    // QMainWindow overrides
    bool eventFilter(QObject* obj, QEvent* event) final;
    bool event(QEvent* e) final;
    void closeEvent(QCloseEvent* event) final;
    void changeEvent(QEvent* event) final;
    void resizeEvent(QResizeEvent* event) final;
    void moveEvent(QMoveEvent* event) final;

    /**
     * KHANDAQ (sounds, 29.11.2026): arrival says what came (kind, own, backlog, muted_until); the
     * sound of it is message_in in the chat in front, else the notification sound with the
     * notification, as Air::Sounds::soundFor decides (playChatSound). notify: the settings let it
     * show. KHANDAQ (sounds v2, 30.11.2026): shows, when given, tells whether it shows (the popup
     * or the band); a muted chat's does not, nor does the taskbar alert for it (rule 15). Returns
     * whether it counts as unread: its chat is not the one in front.
     */
    bool newMessageAlert(QWidget* currentWindow, bool isActive, Air::Sounds::Facts arrival,
                         bool notify = true, bool* shows = nullptr);
    /**
     * KHANDAQ (0.2.64): someone reacted to a message or a file of ours
     * (SessionChatLog::EffectResult::reactedToOwn): the sound, the band or the system notification
     * and the window's attention of a new message of that chat (newMessageAlert), on the same
     * terms: nothing while the chat is in front, nothing while it, or in a group the member who
     * reacted, is muted. A reaction is no message: nothing counts as unread, and no window of a
     * chat is made for it. In a group it alerts as a mention does, whatever the group setting.
     * @param words What it says (AirStrings::reactionWords).
     * @return Whether it alerted.
     */
    bool friendReactionAlert(const ToxPk& friendPk, const QString& words);
    bool groupReactionAlert(const GroupId& groupId, const ToxPk& reactor, const QString& words);
    /**
     * KHANDAQ (GRP-08, GRP-09, 10.12.2026): a file of sender came to the group, its entry made: it
     * alerts as Air::GroupAttention says, with Only when someone mentions you and the members
     * hidden here (newGroupMessageAlert).
     */
    void alertGroupFile(const GroupId& groupId, const ToxPk& sender, const QString& fileName);
    /**
     * KHANDAQ (GRP-09, 10.12.2026): a member this profile hides (Settings::getHiddenMembers): what
     * they send is kept and not shown, and tells nobody (docs/DESIGN-group-mentions-hidden.md 3.3).
     */
    bool hidesMember(const ToxPk& member) const;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): the list of hidden members changed: each member hidden now
     * takes back their marks and their unread messages, and Core leaves their files to a tap.
     */
    void onHiddenMembersChanged(const QStringList& keys);
    /**
     * KHANDAQ (GRP-08, 10.12.2026): whether the conversation of the group is in front of the
     * person, as newMessageAlert tells it: what comes to it is read where it lands.
     */
    bool groupInFront(const GroupId& groupId) const;
    /**
     * The band in front for news while the app is in front (E22), in place of the system
     * notification: a message or a file of a contact, a message of a group, a request, an invitation.
     * KHANDAQ (task 18, D6): event, what came, which the level of the profile shows as
     * Air::Notify::shown says (DESIGN-spaces.md 9.2).
     */
    void showFriendBand(QWidget* front, const Friend& f, const QString& text,
                        const QString& filename, Air::Notify::Event event);
    void showGroupBand(QWidget* front, const Group& g, const ToxPk& author, const QString& message,
                       Air::Notify::Event event);
    void showRequestBand(QWidget* front, const QString& message);
    void showInviteBand(QWidget* front, const Friend& inviter, const QString& groupName);
    /**
     * KHANDAQ (task 18, D6): Notify about new messages is on and the profile's level is not Off: a band or a system
     * notification may show.
     */
    bool notificationsOn() const;
    /** Whether a system notification shows for news now; the window is not alerted when it does. */
    bool systemNotificationShows() const;
    /**
     * KHANDAQ (inbox #91): shows the system notification, and keeps opens, what a click on it
     * opens: the chat, the private messages or Requests, as the band in the window opens them.
     */
    void showSystemNotification(const NotificationData& notification, std::function<void()> opens);
    /**
     * KHANDAQ (0.2.57): whether the person reads the chat with friendPk right now: it is shown in a
     * window that is active, visible and not minimized, with the app in front (read receipts).
     */
    bool isFriendChatInFront(const ToxPk& friendPk) const;
    /** Tells friendPk what we have seen of theirs, when their chat is in front. */
    void reportSeen(const ToxPk& friendPk);
    /** reportSeen for every chat between two people that is in front now. */
    void reportSeenInFront();
    /** Settings, made the first time they are opened and kept for the session. */
    AirSettingsPage& settingsScreen();
    void setActiveToolMenuButton(ActiveToolMenuButton newActiveButton);
    void hideMainForms(GenericChatroomWidget* chatroomWidget);
    /** Log out from the tray or the menu bar: You opens and asks, as its own button does. */
    void askLogout();
    /**
     * The group's row, chat and dossier, or the group bound to groupnumber again when it is in the list
     * already (a join again: KHANDAQ GRP-19, a group we left becomes ours again, its history kept).
     * KHANDAQ (GRP-19): leftName, for a group we left with its history, restored at a start
     * (restoreLeftGroups): its name, no toxcore number, read only.
     */
    Group* createGroup(uint32_t groupnumber, const GroupId& groupId,
                       const QString* leftName = nullptr);
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): at a start, the groups left with their
     * history come back into the list, read only, unless toxcore holds them (a join again).
     */
    void restoreLeftGroups();
    void removeFriend(Friend* f, bool fake = false);
    void forgetFriend(const Friend& f, bool removeHistory);
    void forgetAndDropFriend(Friend* f, bool removeHistory);
    void dropFriend(Friend* f, bool fake);
    void blockFriend(const ToxPk& friendPk);
    /** Remove, confirmed in the dossier: the contact and the conversation, without a second
     * question. */
    void removeConfirmedFriend(const ToxPk& friendPk);
    /** The activity of frnd, which orders the rows, takes time (invalid: none); the lists follow. */
    void moveFriendActivity(const Friend& frnd, const QDateTime& time);
    /**
     * KHANDAQ (inbox #61): an entry of the conversation with friendPk, of goneTime, left it
     * (ChatHistory::entryGone). If it was the newest, the activity goes back to the newest entry
     * left (Air::activityAfterRemoval), as the row's words and time do (AirSource::friendEntry).
     */
    void settleFriendActivity(const ToxPk& friendPk, const QDateTime& goneTime);
    void removeGroup(Group* g, bool fake = false);
    /**
     * Takes the group out of the list and, unless fake, out of toxcore, without asking. fake: only
     * this window lets go of it (the app closes, or toxcore holds it no more), and its texts that
     * wait stay pending. historyRemoved: its history went just before.
     */
    void discardGroup(Group* g, bool fake, bool historyRemoved = false);
    /**
     * Leave the group, confirmed in its dossier or the menu of its row. KHANDAQ (GRP-19,
     * docs/GROUP-SETTINGS.md section 8): keepHistory, the group stays in the list as one we left, read
     * only (keepLeftGroup, rule 2); else it goes from this device with its history (deleteGroup, rule 3).
     */
    void leaveGroup(const GroupId& groupId, bool keepHistory);
    /**
     * KHANDAQ (GRP-19, section 8, rule 2): the group is left in toxcore and stays in the list as one we
     * left: its history and files stay, its members as this device saw them last; nothing comes and
     * nothing goes, and its mute, wallpaper and the marks of its row go (rule 7).
     */
    void keepLeftGroup(Group* g);
    /**
     * KHANDAQ (GRP-19, section 8, rules 3 and 5): the group, its history and its files go from this
     * device, left first while we are in it.
     */
    void deleteGroup(const GroupId& groupId);
    /** KHANDAQ (GRP-19): Leave the group asked as section 8 asks it, over this window. */
    void askLeaveGroup(const GroupId& groupId);
    void onGroupPrivateMessageReceived(int groupnumber, const ToxPk& peerPk, const QString& message,
                                       bool isAction);
    /**
     * KHANDAQ (26.11.2026): a private message with a member stands in the feed of the group too,
     * for us alone (Air::PrivateEntry): ours, or come to us.
     */
    void addPrivateFeedEntry(const GroupId& groupId, const ToxPk& author, const QString& text,
                             const Air::PrivateEntry& entry, const QDateTime& time);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rules 2 and 3a): a private text of a group
     * as auto-delete takes it: one of a member may take the end its author sends right after it;
     * one of ours under our own timer takes an id and its end, which goes right after it to that
     * member alone.
     */
    void privateTextAutoDelete(const GroupId& groupId, const ToxPk& author, const QDateTime& time,
                               const QString& peerKey);
    /**
     * KHANDAQ (26.11.2026): an offer of a member of a group to become contacts, or the accept of
     * ours (airgroupcontact.h), from the member toxcore names; Core let it through its checks.
     */
    void onGroupContactPacket(int groupnumber, const ToxPk& member, bool accept,
                              const QByteArray& address, const QByteArray& nonce);
    /**
     * KHANDAQ (26.11.2026): "Add to contacts" on a member of a group: our ID goes to them over the
     * group and the offer waits for their answer, or a toast over anchor says why nothing went. A
     * member who is a contact already opens their conversation. False when nothing went.
     * KHANDAQ (29.11.2026): to a member not online in the group the offer goes once they are, and
     * waits until then (sendWaitingOffers, DESIGN-contact-ids.md §3).
     */
    bool offerGroupContact(const GroupId& groupId, const ToxPk& member, QWidget* anchor);
    /** KHANDAQ (29.11.2026): the offers that wait for members of the group who are online now go. */
    void sendWaitingOffers(const Group& group);
    /**
     * KHANDAQ (26.11.2026): Accept on the card of a member's offer: our request goes to their ID,
     * and the accept over the group while they are there.
     */
    void acceptGroupOffer(const ToxPk& contactPk);
    /**
     * KHANDAQ (26.11.2026): the member our offer went to answered it with their request with its
     * nonce: they become a contact, named as in the group until their own name comes.
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md section 3): a claim made by the exchange,
     * which only their yes makes a link; their accept over the group adds nobody any more.
     */
    void finishContactOffer(const QString& groupKey, const QString& memberKey,
                            const QString& memberName, const ToxPk& contactPk);
    /**
     * KHANDAQ (SEC-08, section 3): keeps a claim of the exchange and asks its contact at once when
     * they are online; a claim the contact denied less than a day ago is dropped. False when it
     * was dropped.
     */
    bool keepMemberClaim(Air::LocalStore::MemberContact claim);
    /** KHANDAQ (SEC-08, section 4): the questions about the claims of a contact online now. */
    void askMemberClaims(const ToxPk& contactPk);
    /** KHANDAQ (SEC-08, section 4): the accepts that waited for members of the group online now. */
    void sendWaitingAccepts(const Group& group);
    /**
     * KHANDAQ (26.11.2026): the member of one of our groups whose key there is key, upper case;
     * a null match for none.
     * KHANDAQ (29.11.2026): a member in the group now first, then one this device knows of while
     * they are not (keptGroupMember); with the contact they are and whether our offer waits.
     */
    AirMemberMatch groupMemberWithKey(const QString& key) const;
    /**
     * KHANDAQ (29.11.2026): a member who is not in a group now, as far as this device knows them:
     * our offers to them, the members who became contacts, the private messages of a group, and the
     * authors of a group's history (DESIGN-contact-ids.md §3). Only groups in the list count.
     */
    AirMemberMatch keptGroupMember(const ToxPk& memberPk) const;
    /**
     * KHANDAQ (CNT-11, inbox #141): the name the member of memberKey is known by in the group of
     * groupKey now (ChatHistory::memberNameNow), with or without its history; for a group no longer
     * here, as it listed them last. Empty when nothing here names them.
     */
    QString groupMemberNameNow(const QString& groupKey, const QString& memberKey,
                               bool withHistory) const;
    bool isGroupSelfKey(const Group& group, const ToxPk& key) const;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): whether the list of group is
     * hidden from us and member is neither its founder nor a moderator
     * (GroupChatForm::hidesMember): their key finds no member of it, and nothing asks them through
     * it to be a contact.
     */
    bool groupHidesMember(const Group& group, const ToxPk& member) const;
    /**
     * The folder the files of g go to. KHANDAQ (0.2.91): made when a file is written there
     * (Air::writeGroupFile), off this thread.
     */
    QString groupDownloadDir(const Group* g) const;
    void dispatchGroupFileToChatLog(const GroupId& groupId, const ToxPk& sender, ToxFile file);
    /**
     * KHANDAQ (0.2.91): the rest of onGroupFileReceived, once file is written off this thread to
     * filePath (empty: it could not be).
     */
    void groupFileWritten(const GroupId& groupId, const ToxPk& sender, const QString& fileName,
                          ToxFile file, bool wasSynced, bool arrived, const QString& filePath);
    void updateGroupFileInChatLog(const GroupId& groupId, const ToxPk& sender, const ToxFile& file);
    /**
     * KHANDAQ (beta feedback 2026-11-22): whether author deleted that text or file of the group
     * (ChatHistory::isDeleted): a copy that comes again is dropped before anything shows, alerts
     * or is written.
     */
    bool deletedInGroup(const GroupId& groupId, const ToxPk& author,
                        Air::MessageEffect::Anchor anchor, const QByteArray& anchorId) const;
    /**
     * KHANDAQ (01.12.2026): whether a file of sender with this id, which is not coming already, is
     * a copy of one the group showed before, in an earlier run too
     * (ChatHistory::keepsReceivedFile): it shows, writes and alerts nothing again, and one that
     * finished, was cancelled or declined does not start over; toxcore may hand its offer over
     * again. One that stopped coming in this run goes on in its entry, as before.
     */
    bool groupFileShownBefore(int groupnumber, const ToxPk& sender, const QByteArray& fileId) const;
    /**
     * KHANDAQ (MED-18): what the window does with what reached it of a file of a member
     * (Air::GroupFileStop::step), by whether the person stopped the file here and did not ask for
     * it again (Core::groupFileStopped): what the core handed on before the stop comes after it.
     */
    Air::GroupFileStop::Step groupFileReached(Air::GroupFileStop::Reached reached, int groupnumber,
                                              const QByteArray& fileId) const;
    void saveWindowGeometry();
    void saveSplitterGeometry();
    /**
     * Restart in Settings (the interface size): the window keeps its place as on a close, and
     * Khandaq starts again on this profile once this run has let go of it (AppRestart).
     */
    void restartApplication();
    /** KHANDAQ (0.2.66): the update installer or helper waits for Khandaq to quit, as Quit does. */
    void quitForUpdate();
    /** KHANDAQ (task 15): after the Linux package manager installed the update. */
    void restartForUpdate();
    /** KHANDAQ (task 15): a call, a voice recording or a file transfer, which an update waits for. */
    bool updateBusy() const;
    void cycleChats(bool forward);
    void searchChats();
    void changeDisplayMode();
    void updateFilterText();
    FilterCriteria getFilterCriteria() const;
    static bool filterGroups(FilterCriteria index);
    static bool filterOnline(FilterCriteria index);
    static bool filterOffline(FilterCriteria index);
    void retranslateUi();
    void focusChatInput();
    void openDialog(GenericChatroomWidget* widget, bool newWindow);
    /**
     * KHANDAQ (task 19 B, 03.12.2026): where a chat opened from its row stands: under "Unread
     * messages", or else at its first unread mention or new reaction (DESIGN-chatlist-badges.md §4).
     */
    void markUnreadOrBadge(GenericChatForm* form, int unread, const QDateTime& since);
    void playNotificationSound(IAudioSink::Sound sound, const QString& set);
    /**
     * KHANDAQ (sounds v2, 30.11.2026): the notification of a set, as Sound set and Choose sound
     * play it when one is picked (docs/SOUNDS.md, rule 9); stopSoundPreview cuts it short.
     */
    void previewSoundSet(const QString& set);
    void stopSoundPreview();
    void cleanupNotificationSound();
    /**
     * KHANDAQ (sounds, 29.11.2026): a chat sound (Event::Arrived or Event::Sent), with how things
     * stand filled in: the settings, Busy, a call that goes on and the time of the last one.
     */
    Air::Sounds::Decision playChatSound(Air::Sounds::Facts facts);
    /** A call sound that plays once: call_connected or call_ended. */
    void playCallChime(const Air::Sounds::Facts& facts);
    /**
     * The tone that loops while a call rings (ringingCalls): the ringtone of a call of theirs, or
     * call_waiting while another call is connected, else the ringback of ours. Nothing loops once
     * none rings.
     */
    void refreshCallTone();
    /** A call rings or is connected, here or with anyone: chat sounds keep silent (rule 6). */
    bool callGoesOn() const;
    /** A call other than the one with friendPk is connected. */
    bool callConnectedBesides(const ToxPk& friendPk) const;
    /**
     * KHANDAQ (0.2.91): what dispatchFile did, once what came of the files before is through, for
     * the person the number of file was of when it came (cameFrom). An offer first reads what is
     * on the disk of it off this thread (Air::offerPlan), and comes here again with what that said
     * (plan).
     */
    void dispatchFileInTurn(ToxFile file, const ToxPk& cameFrom, const Air::OfferPlan* plan);

    // The Air screen (design/redesign stage 1): band, list and their glue.
    void setupAir();
    /** KHANDAQ (links, task 11): the card a link opens, what it asks and what its taps do. */
    void setupLinkCard();
    void restyleAir();
    int airMinimumWidth() const;
    /** Sets the least size of the window: room for the Air band and what the window holds. */
    void refreshLeastSize();
    QString airEntryIdOf(const GenericChatroomWidget* widget) const;
    GenericChatroomWidget* chatroomWidgetOf(const QString& entryId) const;
    void openAirEntry(const QString& entryId);
    /** Saved Messages: the notes to yourself. */
    void openNotes();
    /** New contact over the list column; address, whole or not, goes into its ID field. */
    void openNewContact(const QString& address);
    /** New group over the list column (E15); a contact's key chooses them for the invitations. */
    void openNewGroup(const QString& inviteKey = QString());
    /** The same panel on joining by key; text goes into the key field. */
    void openJoinGroup(const QString& text = QString());
    void createAirGroup(const QString& name, Air::GroupPrivacy privacy,
                        const QVector<Air::InviteCandidate>& invited);
    void joinAirGroup(const QString& groupKey, const QString& password);
    /**
     * Invites a contact to a group from the menu of the contact or a drop on the group's row: now,
     * or once they are online (GroupChatForm::sendInvites), the toast saying which. One in the
     * group already is not invited, and the toast says so (KHANDAQ 29.11.2026, inbox #70).
     */
    void inviteToGroup(const Group& group, const Friend& frnd);
    /**
     * Opens the group the user just joined. A group they were still leaving is joined only after
     * toxcore let go of the old instance (Core::replaceLeavingGroup), once this has returned: it
     * opens when Core::groupJoined puts it in the list (onGroupJoined).
     */
    void openJoinedGroup(const GroupId& groupId);
    /**
     * KHANDAQ (0.2.57): joins Khandaq Community once per profile and never after it was left
     * (Air::Community); it does not open.
     */
    void joinCommunity();
    /**
     * KHANDAQ (UX-1, 03.12.2026): our own node came online or went (Core::connected,
     * Core::disconnected): every conversation's messages wait while it is not
     * (FriendMessageDispatcher::setSelfOnline, GroupMessageDispatcher::setSelfOnline).
     */
    void setOwnNodeOnline(bool online);
    /**
     * KHANDAQ (NOT-03, docs/WAKE.md): the facts of every contact whose phone has an address, for
     * the wakes (WakeService); an address older than Air::Wake::addressDays goes here.
     */
    QVector<Air::Wake::Plan::Facts> wakeFacts(qint64 nowMs);
    /** KHANDAQ (NOT-03): a packet 181 of a contact: the address of their phone, kept or refused. */
    void onFriendWakeAddress(const ToxPk& friendPk, const QByteArray& bytes);
    /** KHANDAQ (NOT-03): the relay does not know the address of their phone any more. */
    void onWakeAddressDead(const QString& key);
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): a whole packet 190 of a contact: the key of the previews of their
     * phone (190/01), or their groups (190/02, 190/03), kept in the profile. From a friend only; never logged.
     */
    void onFriendPushPreviewPacket(const ToxPk& friendPk, const QByteArray& packet);
    /**
     * KHANDAQ (NOT-03): what a wake of the plan to them carries: the newest thing that waits, a text or Wait and call's
     * call (WAKE.md W10, one event id for the whole wait).
     */
    Air::Wake::Preview wakePreviewOfNewest(const ToxPk& friendPk);
    /** KHANDAQ (NOT-03, WAKE.md W10): our call to them started: their phone is woken once, with a call of its own. */
    void wakeForCall(const ToxPk& friendPk);
    /**
     * KHANDAQ (NOT-03): payload sealed for their phone with their key and the relay's id of its event; empty without a
     * key. An event without h takes a random id, the same for its retries: event names it here.
     */
    Air::Wake::Preview sealWakePreview(const ToxPk& friendPk, Air::PushPreview::Payload payload, const QString& event);
    /** KHANDAQ (NOT-03): whether the contact is away now: offline, and no Tox link of theirs is up. */
    bool wakeContactAway(const ToxPk& friendPk) const;
    /** KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): every contact's 190/02 (presence) or 190/03 hashes. */
    QVector<Air::PushPreview::Claims> groupClaims(bool presence) const;
    /** KHANDAQ (NOT-03): a reaction we added to their message wakes their phone once, when their key is known. */
    void wakeForReaction(const ToxPk& friendPk, const QByteArray& anchor, const QString& emoji,
                         const QString& reactedKind, const QString& reactedText);
    /** KHANDAQ (NOT-03): a reaction we added to a member's message wakes the contact who is that member, once. */
    void wakeForGroupReaction(const GroupId& groupId, const QByteArray& author, const QByteArray& anchor,
                              const QString& emoji, const QString& reactedKind, const QString& reactedText);
    /** KHANDAQ (NOT-03): a text of ours to the group that went at once, or began to wait, wakes the members away. */
    void wakeForGroupText(const GroupId& groupId, const Message& message, bool waits);
    /** KHANDAQ (NOT-03): a file of ours to the group wakes the members away once a run, as it waits or first goes. */
    void wakeForGroupFile(const GroupId& groupId, const QString& fileName, const QByteArray& fileId);
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Group message wakes"): wakes each contact away who alone claims a member
     * of the group (190/03) not connected there and whose key and address are known, three seconds later if that
     * still holds, once, with the preview payloadFor makes for the member's key (64 upper-case hex).
     */
    void wakeGroupMembers(const GroupId& groupId,
                          std::function<Air::PushPreview::Payload(const QString& member)> payloadFor);
    /** KHANDAQ (NOT-03): a file of ours to a friend whose link went waits: their phone is woken once, if still away. */
    void onFileSendCut(ToxFile file);
    /**
     * KHANDAQ (NOT-03): whether a wake can go to their phone now: wakes run in this profile, an
     * address of theirs is held and alive, and the proxy of the profile can be used.
     */
    bool canWakePhone(const ToxPk& friendPk) const;
    /**
     * KHANDAQ (0.2.60): sends the invitations kept for contacts who were offline, to those online
     * now (AirLocal::outgoingInvites): when one comes online, and every outgoingInviteRetryMs.
     */
    void sendOutgoingInvites();
    /**
     * KHANDAQ (inbox #106, PARITY MED-12): Cancel on a file of ours that goes into the group or
     * waits there: stopped (Core::cancelGroupFileSend), marked so that no member gets it later
     * (AirLocal::markSendCancelled), and its entry says it was not sent. A caption that waited for
     * it goes as words of their own, as for a file that failed. Nothing changes for a file that
     * went whole or failed meanwhile: its entry is told so.
     */
    void cancelGroupFileSend(const GroupId& groupId, const ToxFile& entry);
    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 2.5): Send again on a file of ours that
     * failed in the group: queued again under its id while it is the file that went, as the history
     * keeps it, so that a member who has it drops the copy, one who has not gets it, and its entry,
     * the cell of an item of an album too, moves again (resentGroupFiles). A file changed since is
     * another file: it goes under a new id, in an entry of its own. A group that takes no packets
     * now is said.
     */
    void sendGroupFileAgain(const GroupId& groupId, const ToxFile& entry);
    /**
     * KHANDAQ (docs/LARGE-FILES.md section 5, 13.12.2026): the files of ours a run before this one
     * did not send whole into the group and nobody cancelled (History::waitingSentFiles) are
     * queued again in their entries of before, under their ids, once in a run: they wait for our
     * node and a member as they did, and go on their own from their start, as on the phones; their
     * entries said "Not sent" after a start. One that is no longer the file it was, or that the
     * group does not take now, says "Not sent" and offers Send again where it can.
     */
    void resumeWaitingGroupFiles(const GroupId& groupId);
    /**
     * KHANDAQ (task 14): where an earlier version held the files of Khandaq Community for Show: the
     * profile's folder of the cache, emptied as the window starts (X-5: nothing is held any more).
     */
    QString heldFilesFolder() const;
    /**
     * KHANDAQ (X-5, MED-17, docs/LARGE-FILES.md section 2): a file of a member that came whole
     * without a tap (one packet, relayed, or a BEGIN whose sender toxcore could not name yet) and
     * that the downloads rule leaves to a tap (Core::groupFileComesByItself; in Khandaq Community
     * every one) keeps nothing: its bytes go, and its entry waits for the tap that fetches it from
     * its sender, as one its BEGIN left to a tap does. False, and nothing done, for any other.
     */
    bool leaveGroupFileForTap(int groupnumber, const ToxPk& sender, const QString& fileName,
                              const Air::GroupFileBytes& bytes, const QDateTime& timestamp,
                              bool wasSynced, const QByteArray& fileId, bool authorUnconfirmed,
                              qint64 sentMs = 0);
    /** The contacts New group offers to invite. */
    QVector<Air::InviteCandidate> inviteCandidates() const;
    /** The legacy form, kept for importing a file of IDs. */
    void openImportContacts();
    /** The conversation column with nothing open: where to look and what to paste. */
    void showNoChat();
    void showCommandIdStart(const QString& hex);
    /** What the command line offers for text, as the rows over the list show it. */
    Air::CommandOffer commandOffer(const QString& text) const;
    /** The group with this key: opened when it is in the list, otherwise joined from New group. */
    void openGroupByKey(const QString& groupKey);
    void onRequestSent(const ToxPk& friendPk, const QString& message);
    /** The person New contact waits on came online: they accepted the request. */
    void followNewContact();
    /** Accept on a request card, or Join on an invitation card (E12). */
    void acceptAirRequest(const QString& requestId);
    /** Decline on a card: it leaves at once, and a toast can bring it back for five seconds. */
    void declineAirRequest(const QString& requestId);
    /**
     * KHANDAQ (GRP-10): typedPassword is what Join with a password was given; null for Join
     * (docs/GROUP-SETTINGS.md section 4, rules 8 and 9.1).
     */
    void joinAirInvite(const QString& inviteId, const QString& typedPassword = QString());
    /**
     * KHANDAQ (GRP-10, rule 9.1): Join with a password on the card of an invitation: the field
     * Group password, "If the founder set one", refused past 32 bytes, and Join.
     */
    void askInvitePassword(const QString& requestId);
    /**
     * Accepts the invitation, whose card (@a inviteId; none when empty) goes once its group is
     * joined. False when toxcore refused it now. KHANDAQ (GRP-10): with the password typed on the
     * card, null for none typed.
     */
    bool acceptGroupInvite(const GroupInvite& inviteInfo, const QString& inviteId,
                           const QString& typedPassword = QString());
    void showAirEntryMenu(const QString& entryId, const QPoint& globalPos);
    /** The menu of Saved Messages' row: the items of facts that given holds, the last apart. */
    void showRowMenu(const QPoint& globalPos, const Air::RowFacts& facts,
                     const QMap<Air::RowItem, QAction*>& given);
    /**
     * KHANDAQ (wave 1, 30.11.2026): Pin or Unpin of a row's menu: Saved Messages by its flag, any
     * other chat among the person's pins (Air::pinChat), a toast when pinnedChatsLimit are pinned.
     */
    void setChatPinned(const QString& entryId, bool pin);
    /** KHANDAQ (wave 1, 30.11.2026): a chat that is gone leaves the pins. */
    void unpinGoneChat(const QString& entryId);
    /**
     * KHANDAQ (parity CNT-07, 10.12.2026): Delete over the chats chosen in the list, as iOS asks it
     * ("Delete selected chats (N)?"); Delete in the question deletes them (deleteChosenChats) and
     * ends the choice, Cancel leaves it as it was.
     */
    void askDeleteChosenChats(const QStringList& entryIds);
    /**
     * The chats chosen, deleted the way iOS deletes them (ChatListContent.removeChats): a group is
     * left without a question of its own, its history with it (leaveGroup); a conversation with a
     * person goes (deleteFriendConversation) and the contact stays.
     */
    void deleteChosenChats(const QStringList& entryIds);
    /**
     * The conversation with a person goes from this device as iOS deletes a chat: its history and
     * what still waits for them, as Clear history takes them, and what was the chat's own here (its
     * place among the pins, the favourites and by its last activity, its sound, its unread mark).
     * The contact stays, a row with no conversation. False when the history could not be cleared.
     */
    bool deleteFriendConversation(const ToxPk& friendPk);
    /**
     * KHANDAQ (wave 1, 30.11.2026): Forward on messages of the form from (spec-wave1 B, item 6).
     * KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md): the chats they go to are chosen in the
     * picker (AirChatPicker), several at once, with a comment; Send goes through sendForward.
     * withFiles: a file or an album is among them; privateOf: the group of a private message among
     * them, which is not offered.
     */
    void forwardMessages(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                         bool withFiles, const QString& privateOf);
    /**
     * KHANDAQ (inbox #122): the chats a forward may go to, as the list has them, each dimmed with
     * the words of its hint while its Send is off (GenericChatForm::forwardRefusal).
     */
    QVector<Air::ForwardChat> forwardChats(bool withFiles) const;
    /**
     * KHANDAQ (inbox #122): Send of the picker: items, read again (deleted since?), go to each chat
     * of chosen in its own way (Air::forwardEach, GenericChatForm::takeForward); then one chat
     * opens, or the toast says how many got them and which did not, and why; the sound plays once.
     */
    void sendForward(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                     const QStringList& chosen, const QString& comment);
    /**
     * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): sendForward of items whose photos and videos are their
     * clean copies already, or that go as files.
     */
    void sendForwardPrepared(GenericChatForm* from, const QVector<Air::ForwardItem>& items,
                             const QStringList& chosen, const QString& comment);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): Send in a personal chat on
     * the question before a long send to a group: a picker of people only, one of them, and the
     * files with the caption of the send go to the one chosen as a person's files
     * (sendFilesToPerson).
     */
    void choosePersonForFiles(GroupChatForm* from, const QStringList& paths, const QString& caption,
                              bool asAlbum);
    /**
     * The files go to the person of entryId, whose chat opens; to one who is no friend of ours now,
     * or whom this device blocked, nothing goes, and the window says so by title
     * (Air::takesPersonalSend).
     */
    void sendFilesToPerson(const QString& entryId, const QString& title, const QStringList& paths,
                           const QString& caption, bool asAlbum);
    /** KHANDAQ (wave 1, 30.11.2026): the form of the chat of a row of the list; null for none. */
    GenericChatForm* formOfEntry(const QString& entryId) const;
    void showAirBackgroundMenu(const QPoint& globalPos);
    void showStatusMenu(const QPoint& globalPos);
    /** KHANDAQ (task 18, D3): tells the automatic lock whether the window is on the screen. */
    void showLockPlace();
    /** What the person at the window has seen: the chat in front, the notifications counted, the tray's mark. */
    void seenAtTheWindow();
    /**
     * KHANDAQ (task 18, D4b): the call the lock screen carries, from the bands of the chats.
     * KHANDAQ (CALL-04, 13.12.2026): and the one the small window of a call shows.
     */
    void followCall();
    /** KHANDAQ (CALL-04, 13.12.2026): a click on the small window: this window, with the call's chat. */
    void openCallOf(AirCallBand* band);
    /** KHANDAQ (task 18, D3): where the lock is kept, for its questions. */
    AirLockFlow::Place lockPlace();
    /**
     * KHANDAQ (task 18, D10): Erase everything: its first step now, then Khandaq starts again, and the start finishes
     * it before a profile is read.
     */
    void eraseEverything();
#ifdef KHANDAQ_SCREENSHOT_HOOK
    void runShotScript(const QString& path);
#endif

private:
    Profile& profile;
    std::unique_ptr<QSystemTrayIcon> icon;
    TrayIcons trayIcons;
    QMenu* trayMenu;
    QAction* statusOnline;
    QAction* statusAway;
    QAction* statusBusy;
    QAction* actionLogout;
    QAction* actionQuit;
    QAction* actionShow;

    QMenu* filterMenu;

    QActionGroup* filterGroup;
    QAction* filterAllAction;
    QAction* filterOnlineAction;
    QAction* filterOfflineAction;
    QAction* filterFriendsAction;
    QAction* filterGroupsAction;

    QActionGroup* filterDisplayGroup;
    QAction* filterDisplayName;
    QAction* filterDisplayActivity;

    Ui::MainWindow* ui;
    QSplitter* centralLayout;
    QPoint dragPosition;
    ContentLayout* contentLayout;
    AddFriendForm* addFriendForm;

    ProfileInfo* profileInfo;
    /** You (E17): your ID, name, status, password and profile file. */
    AirYouPage* youPage = nullptr;

    /** Settings (E18), in the content column like You. */
    QPointer<AirSettingsPage> settingsPage;
    /** KHANDAQ (parity SYS-01): the question of a share while it is up, and its files. */
    QPointer<AirDialog> shareQuestion;
    QStringList sharedFiles;
    std::unique_ptr<UpdateCheck> updateCheck; // ownership should be moved outside Widget once non-singleton
    /** KHANDAQ (0.2.66): downloads and puts in place the version the check found, when asked. */
    std::unique_ptr<UpdateInstaller> updateInstaller;
    QPointer<AirUpdateBand> updateBand;
    QPointer<AirUpdateFlow> updateFlow;
    /** KHANDAQ (names, 30.11.2026): checkOwnNames. */
    AirNameBand* nameBand = nullptr;
    FilesForm* filesForm;
    static Widget* instance;
    GenericChatroomWidget* activeChatroomWidget;
    FriendListWidget* chatListWidget;
    MaskablePixmapWidget* profilePicture;
    bool notify(QObject* receiver, QEvent* event);
    bool autoAwayActive = false;
    /** The next look whether nobody is at the computer (Air::AutoAway). */
    QTimer awayTimer;
    /** Runs while the tray marks something new (eventFlag). */
    QTimer trayMarkTimer;
    /** Runs until the tray has the icon, or there is no tray. */
    QTimer trayTimer;
    QTimer* outgoingInviteTimer = nullptr;
    bool eventFlag;
    bool eventIcon;
    bool wasMaximized = false;
    QRect geometryBeforeFullscreen_;
    bool wasMaximizedBeforeFullscreen_ = false;
    bool isTogglingFullscreen_ = false;
    QPushButton* friendRequestsButton;
    int icon_size;

    IAudioControl& audio;
    std::unique_ptr<IAudioSink> audioNotification;
    /**
     * KHANDAQ (sounds, 29.11.2026): the tone that loops while a call rings (refreshCallTone), apart
     * from audioNotification, so that a chime and the tone do not cut each other off.
     */
    std::unique_ptr<IAudioSink> callTone;
    IAudioSink::Sound callToneSound = IAudioSink::Sound::IncomingCall;
    /** KHANDAQ (sounds v2, 30.11.2026): the set a person picks, heard once (previewSoundSet). */
    std::unique_ptr<IAudioSink> soundPreview;
    /** The calls that ring now, by person: true for theirs, false for ours. */
    QMap<ToxPk, bool> ringingCalls;
    /** Since the last message_in or notification (Air::Sounds::Facts). */
    QElapsedTimer lastChatSound;
    /** When each contact's connection to us came up, ms since 1970 (Air::Sounds::waitedInQueue). */
    QMap<ToxPk, qint64> friendConnectedAtMs;
    /**
     * KHANDAQ (SEC-08, section 4): the claims asked about in the connection of their contact now,
     * "contact:group:member"; a contact's go when they go offline.
     */
    QSet<QString> memberQuestionsAsked;
    /** True while a text that waited in its sender's queue goes to its conversation. */
    bool friendTextQueued = false;
    Settings& settings;

    QMap<ToxPk, FriendWidget*> friendWidgets;
    // Shared pointer because qmap copies stuff all over the place
    QMap<ToxPk, std::shared_ptr<FriendMessageDispatcher>> friendMessageDispatchers;
    // Stop gap method of linking our friend messages back to a group id.
    // Eventual goal is to have a notification manager that works on
    // Messages hooked up to message dispatchers but we aren't there
    // yet
    QMap<ToxPk, QMetaObject::Connection> friendAlertConnections;
    QMap<ToxPk, std::shared_ptr<ChatHistory>> friendChatLogs;
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the notices for old members
     * that v2 BEGINs named (Core::groupFileNoticeNamed): a group text that reads like one is hidden
     * where its file came, or held for 10 s for its BEGIN (onGroupMessageReceived).
     */
    Air::LargeFiles::NoticeBook noticeBook;
    /** KHANDAQ (task 14, desktop part 2): the key of the notice text of author in groupId. */
    static QString noticeKeyOf(const GroupId& groupId, const ToxPk& author, const QString& text);
    /** KHANDAQ (inbox #106): the asks of each person for our files, answered within budget. */
    QHash<ToxPk, Air::LargeFiles::ReofferBudget> reofferBudgets;
    QMap<ToxPk, std::shared_ptr<FriendChatroom>> friendChatrooms;
    QMap<ToxPk, ChatForm*> chatForms;
    /** KHANDAQ (NOT-03): the wakes of this profile's contacts' phones; none in the second space. */
    WakeService* wakeService = nullptr;
    /**
     * KHANDAQ (NOT-03, W2): toxcore's link with each friend, by number. A friend whose link is up is
     * not woken, also before their status says online: their packet 181 comes on that link first.
     */
    QHash<uint32_t, int> wakeLinks;
    /** KHANDAQ (NOT-03): the random event ids of previews without h, one per event (sealWakePreview). */
    QHash<QString, QString> wakePidsWithoutKey;
    /** KHANDAQ (NOT-03): the group files of ours that woke the members this run (wakeForGroupFile). */
    QSet<QByteArray> groupFilesWoken;
    std::map<ToxPk, std::unique_ptr<QTimer>> negotiateTimers;

    QMap<GroupId, GroupWidget*> groupWidgets;
    QMap<GroupId, std::shared_ptr<GroupMessageDispatcher>> groupMessageDispatchers;
    /** KHANDAQ (UX-1, 03.12.2026): whether our own node is online, as Core said it last. */
    bool ownNodeOnline = false;

    // Stop gap method of linking our group messages back to a group id.
    // Eventual goal is to have a notification manager that works on
    // Messages hooked up to message dispatchers but we aren't there
    // yet
    QMap<GroupId, QMetaObject::Connection> groupAlertConnections;
    QMap<GroupId, std::shared_ptr<IChatLog>> groupChatLogs;
    QMap<GroupId, std::shared_ptr<GroupChatroom>> groupChatrooms;
    QMap<GroupId, QSharedPointer<GroupChatForm>> groupChatForms;
    /** 0.2.56: a file we send into a group while its chunks go (Core::groupFileSendStarted). */
    struct GroupFileSend
    {
        GroupId groupId;
        ToxFile file;
    };
    /** By the id of the file in its packets. */
    QHash<QByteArray, GroupFileSend> groupFileSends;
    /**
     * KHANDAQ (task 14): the ids of files of ours sent again into a group whose start has not come
     * yet: their entry of before goes on (onGroupFileSendStarted).
     */
    QSet<QByteArray> resentGroupFiles;
    /** KHANDAQ (13.12.2026): the groups whose waiting files of ours this run queued again. */
    QSet<GroupId> groupFilesResumed;
    /**
     * 0.2.57: a file that comes into a group while its chunks come (Core::groupFileArrivalStarted),
     * by the id of the file in its packets. It ends in onGroupFileReceived or as not come.
     */
    struct GroupFileArrival
    {
        GroupId groupId;
        ToxPk sender;
        ToxFile file;
    };
    QHash<QByteArray, GroupFileArrival> groupFileArrivals;
    /** 0.2.57: the files that stopped coming this run: one that comes again has its entry back. */
    QSet<QByteArray> stoppedGroupFileArrivals;
    void stopGroupFileArrival(const QByteArray& fileId);
    /**
     * KHANDAQ (30.11.2026, DESIGN-media-albums.md §0.3.1): the entry of a member's file, made as
     * its offer comes (its BEGIN, or the file whole in one packet or relayed from the history),
     * as an arrival: its place and its time are those of the offer, not of the write that waits
     * in groupFiles, so a text that comes meanwhile, as the caption the apps send right after the
     * offer, stands after it. onGroupFileReceived ends it, or it ends as not come.
     * @param whole All of the file is here: its bar is full, and it takes no entry of before.
     * @param relayed A member relayed it from the history of the group: it alerts nobody (K-01).
     * @param relayedTime Of a relayed one, the time on its row, where its entry stands (inbox
     * #137); not read for any other, which stands at the time of its offer.
     * @param authorUnconfirmed Of a relayed one, another member than its author relayed it: its
     * entry says "Author not confirmed" (K-01); not read for any other.
     */
    void startGroupFileEntry(int groupnumber, const ToxPk& sender, const QString& fileName,
                             qint64 fileSize, const QByteArray& fileId, bool whole, bool relayed,
                             bool waitsTap = false,
                             const QDateTime& relayedTime = QDateTime(),
                             bool authorUnconfirmed = false, qint64 sentMs = 0);
    /**
     * KHANDAQ (inbox #106, task 14): the files of members whose entry waits for a tap
     * (Core::groupFileWaitsTap), by the id of the file in its packets: Accept fetches one.
     */
    QHash<QByteArray, GroupFileArrival> waitingGroupFiles;
    /**
     * KHANDAQ (inbox #106, task 14): the files asked for by a tap (Core::fetchGroupFile): written
     * once here, a file of Khandaq Community too, and past the ceiling of a group's run.
     */
    QSet<QByteArray> wantedGroupFiles;
    /**
     * KHANDAQ (inbox #106, task 14): Accept or Download again (wanted) on a file of a member, or
     * Decline or Cancel. A file held already (Khandaq Community) shows as Show does.
     */
    void onGroupFileWanted(const GroupId& groupId, const ToxFile& entry, bool wanted);
    /** KHANDAQ (inbox #106, task 14): the choice of Download attachments, to the core. */
    void pushGroupFileRule();
    /**
     * KHANDAQ (30.11.2026): one alert per album (DESIGN-media-albums.md 5.5): its first row alerts
     * with what it holds, its other rows and its caption alert nobody and count nothing.
     */
    Air::Album::AlertGate albumAlerts;
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1): a forwarded file and its line alert
     * once, the first of the two to come; the other alerts nobody.
     */
    Air::FileLine::AlertGate lineAlerts;
    /**
     * KHANDAQ (30.11.2026): the item of an album of a group whose entry was just made
     * (updateGroupFileInChatLog), for the alert that follows it in the same turn of the loop
     * (newGroupMessageAlert), which then speaks for its album, or keeps quiet.
     */
    struct AlbumFileShown
    {
        GroupId groupId;
        ToxPk sender;
        QByteArray fileId;
        QString words;
    };
    AlbumFileShown albumFileShown;
    /** KHANDAQ (30.11.2026): the words of an alert for a file: the album's, or none for none. */
    bool albumAlertWords(const GroupId& groupId, const ToxPk& authorPk, QString* words);
    /**
     * KHANDAQ (29.11.2026): the last key keptGroupMember asked the history about, where its author
     * last wrote and with what name, for a moment: the command line and New contact ask about the
     * same key several times for one keystroke.
     */
    mutable QString authorPlaceKey;
    mutable QByteArray authorPlaceChat;
    mutable QString authorPlaceName;
    mutable QElapsedTimer authorPlaceAge;
    /** The group the user joined that opens once it comes into the list (openJoinedGroup). */
    GroupId groupToOpenWhenJoined;
    /**
     * KHANDAQ (0.2.57): a group comes into the list now that nobody asked for (the auto-join of
     * Khandaq Community), so createGroup does not bring the window forward.
     */
    bool groupComesByItself = false;
    /**
     * 0.2.56: the invitations the user accepts, by their group, with the id of their card (none for
     * one accepted by itself): the card goes once the group is joined (onGroupJoined), as toxcore
     * may accept an invitation only after it let go of another instance of its group, and refuse it
     * then (onGroupInviteAcceptFailed).
     */
    QMap<GroupId, QString> invitesJoining;
    Core* core = nullptr;


    std::unique_ptr<MessageProcessor::SharedParams> sharedMessageProcessorParams;
    /** The same for groups, whose messages may be longer (TOX_GROUP_MAX_MESSAGE_LENGTH). */
    std::unique_ptr<MessageProcessor::SharedParams> groupMessageProcessorParams;
    std::unique_ptr<NotificationGenerator> notificationGenerator;
    // System notifications (E22): snorenotify where the build has it (the Windows release), else
    // the tray icon, which macOS and Linux show through their own notification service.
#if DESKTOP_NOTIFICATIONS
    DesktopNotify notifier;
#else
    TrayNotify notifier;
#endif
    /** What a click on the newest system notification opens (showSystemNotification). */
    std::function<void()> notificationOpens;

#ifdef Q_OS_MAC
    QAction* fileMenu;
    QAction* editMenu;
    QAction* contactMenu;
    QMenu* changeStatusMenu;
    QAction* editProfileAction;
    QAction* logoutAction;
    QAction* addContactAction;
    QAction* nextConversationAction;
    QAction* previousConversationAction;
#endif
    std::unique_ptr<SmileyPack> smileyPack;
    std::unique_ptr<DocumentCache> documentCache;
    CameraSource& cameraSource;
    Style& style;
    IMessageBoxManager* messageBoxManager = nullptr; // freed by Qt on destruction
    std::unique_ptr<FriendList> friendList;
    std::unique_ptr<GroupList> groupList;
    std::unique_ptr<ContentDialogManager> contentDialogManager;
    IPC& ipc;
    std::unique_ptr<ToxSave> toxSave;
    Nexus& nexus;
    /** The start window is in front: nothing shows this window until it gives way (holdForStart). */
    bool heldByStart = false;
    /** KHANDAQ (task 18, D8): this window is the second space's (DESIGN-spaces.md 3.1), and it is on its way out. */
    bool space = false;
    bool leavingSpace = false;
    /** The start window gave way to this window: the tray does not hide it again at start. */
    bool openedFromStart = false;
    /**
     * The frame saved in the settings was restored in init(). Qt 5.12 restores none saved on a screen whose width
     * changed by more than a quarter, as at a new scale of the screen: such a window opens as the first time.
     */
    bool geometryRestored = false;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /** The screenshot script waits for the window to show from the start window. */
    QString heldShotScript;
#endif

    AirBand* airBand = nullptr;
    AirListView* airList = nullptr;
    AirSource* airSource = nullptr;
    AirController* airController = nullptr;
    AirLocal* airLocal = nullptr;
    /** KHANDAQ (inbox #74): our keys in the groups and the ledger of what we sent, kept. */
    OwnGroupLedger* ownGroupLedger = nullptr;
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions
     * of us of every chat (docs/DESIGN-chatlist-badges.md).
     */
    ChatBadgeBook* badgeBook = nullptr;
    /** KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in the chats with a person. */
    Air::AutoDelete::People* autoDelete = nullptr;
    /** Where it keeps its timers and ends when there is no history: memory, for this run. */
    std::unique_ptr<Air::AutoDelete::Store> autoDeleteMemory;
    void setupAutoDelete();
    /** KHANDAQ (task 31, section 7, rule 2): the transfer and the file of an entry at its end. */
    void autoDeleteFile(const ToxPk& friendPk, const Air::AutoDelete::End& end);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2h): a copy the app made to send a file of ours
     * (MED-25, Air::MediaClean::isAppCopy) goes at the file's end, once no other message keeps it;
     * a file the person chose stays where it is. Before the history erases the entry.
     */
    void dropOwnCopy(const ChatId& chatId, const Air::AutoDelete::End& end);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10, rule 3): Apply to chats of Settings, Privacy:
     * the picker of chats, several at once; Apply makes the default the timer of each one chosen.
     */
    void applyAutoDeleteToChats(QWidget* anchor);
    /** KHANDAQ (task 31, sections 5.2, 6 and 8): the ends of groups, our own timers, the default. */
    void setupGroupAutoDelete();
    /** KHANDAQ (task 31, section 6, rule 4): a text of a member that came after its end. */
    bool groupTextEnded(const GroupId& groupId, const ToxPk& author, uint32_t messageId, qint64 timeMs);
    /** KHANDAQ (task 31): a message of a group at its end, with its file and its unread count. */
    void autoDeleteGroupEntry(const Air::AutoDelete::End& end);
    /** KHANDAQ (task 31, version 2.1): the member serverHex serves the row of author (a text by its
     * message id, a file by its id): only that member's relayed end may name it. */
    void noteServedRow(int groupnumber, const QByteArray& author, uint32_t messageId,
                       const QByteArray& fileId, const QString& serverHex);
    /** KHANDAQ (task 31): the band or the system notification that spoke of entry goes with it. */
    void entryAlertGone(const QString& entry);
    void groupEntryGone(const GroupId& groupId, const ChatHistory& chatLog, ChatLogIdx idx,
                        const QString& entry);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7, rules 3 and 4): an entry of a chat with a
     * person went, deleted by its author or at its end: it counts as unread no more, the tray's mark
     * goes with the last unread message, and the band or the notification that spoke of it is taken
     * back. entry is its key (Air::textEntryKey, Air::fileEntryKey).
     */
    void friendEntryGone(const ToxPk& friendPk, ChatLogIdx idx, const QString& entry);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2i): an entry the chat's log had not loaded went from
     * the history alone, as one whose end passed while the app was closed goes at the start. The
     * row counted it unread when it was theirs and came after the chat was last read
     * (AirSource::unreadAt, as the marks of the row count it); its band or notification goes too.
     */
    void keptEntryGone(const QString& entryId, const Air::AutoDelete::End& end, bool theirs);
    /**
     * The entry the newest alert of a message of a person is for; the band that spoke of an entry
     * and that entry; the entry the newest system notification spoke of.
     */
    QString alertedEntry;
    QPointer<AirBanner> alertedBand;
    QString bandEntry;
    QString notifiedEntry;
    /** KHANDAQ (GRP-09): the members hidden when onHiddenMembersChanged last ran. */
    QStringList hiddenMembersKnown;
    /** KHANDAQ (inbox #137, 04.12.2026): the history for new members, served and asked for. */
    NewMemberHistoryService* newMemberHistory = nullptr;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md): the state of each group's member list,
     * taken from its founder and moderators, sent to whoever joins, and changed by Hide the member
     * list; made with the first core, as newMemberHistory.
     */
    GroupHiddenListService* groupHiddenList = nullptr;
    /** KHANDAQ (0.2.57): the read receipts we send (reportSeen). */
    Air::SeenReceipts* seenReceipts = nullptr;
    AirNewContact* newContact = nullptr;
    AirNewGroup* newGroup = nullptr;
    /** KHANDAQ (links, task 11): the card a link opens. */
    AirLinkCard* linkCard = nullptr;
    /** "New contact with this ID" over the list while the command line holds the start of one. */
    AirCommandIdRow* commandIdRow = nullptr;
    /** Under it, the group for a whole group key: Join it, or Open it once it is in the list. */
    AirCommandIdRow* commandGroupRow = nullptr;
    /** Out of the content column while a conversation is open, so the window deletes it. */
    QPointer<AirNoChat> noChatView;

    // Saved Messages: the chat with nobody, its log and the form; the form goes first.
    std::unique_ptr<NotesChat> notesChat;
    std::unique_ptr<NotesDispatcher> notesDispatcher;
    std::unique_ptr<SessionChatLog> notesLog;
    NotesForm* notesForm = nullptr;

    /**
     * KHANDAQ (0.2.91): what comes of the files of people (dispatchFile) and of the files of
     * groups (onGroupFileReceived, the arrivals, Accept on a held file), each in its turn: what
     * one reads or writes on the disk goes off this thread (Air::FileSteps), and what comes after
     * it waits for it, in the order it came. Last, so they go first: nothing they wait for comes
     * back to a window that goes.
     */
    std::unique_ptr<Air::FileSteps> fileOffers;
    std::unique_ptr<Air::FileSteps> groupFiles;
    LockCover* lockCover = nullptr;
    /** KHANDAQ (CALL-04, 13.12.2026): the small window of a call over other programs. */
    AirCallOnTop* callOnTop = nullptr;
    AutoLock* autoLock = nullptr;
    QAction* lockAction = nullptr;
    /** KHANDAQ (task 18, D6): the profile's password that opened the lock, until the new PIN takes it. */
    std::shared_ptr<QString> unlockPassword;
};
