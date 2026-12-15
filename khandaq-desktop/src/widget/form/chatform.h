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

#include <QElapsedTimer>
#include <QHash>
#include <QLabel>
#include <QLocale>
#include <QMap>
#include <QPointer>
#include <QSet>
#include <QTimer>

#include <functional>
#include <set>

#include "genericchatform.h"
#include "src/core/core.h"
#include "src/model/air/airwordsafterfile.h"
#include "src/model/ichatlog.h"
#include "src/model/imessagedispatcher.h"
#include "src/model/status.h"
#include "src/persistence/history.h"
#include "src/widget/tool/screenshotgrabber.h"
#include "src/video/netcamview.h"

class AirCallBand;
class AirDossier;
class AirFailedList;
class AirLocal;
class AirSource;
class AirTray;
class ChatHistory;
class FileTransferInstance;
struct AirDossierInfo;
class Friend;
class History;
class OfflineMsgEngine;
class QPixmap;
class QHideEvent;
class QMoveEvent;
class DocumentCache;
class SmileyPack;
class Settings;
class Style;
class Profile;
namespace Air {
struct Reach;
namespace AutoDelete {
class People;
}
}
class IMessageBoxManager;
class ContentDialogManager;
class FriendList;
class GroupList;

class ChatForm : public GenericChatForm
{
    Q_OBJECT
public:
    ChatForm(Profile& profile, Friend* chatFriend, IChatLog& chatLog_,
        IMessageDispatcher& messageDispatcher_, DocumentCache& documentCache, SmileyPack& smileyPack,
        CameraSource& cameraSource, Settings& settings, Style& style, IMessageBoxManager& messageBoxManager,
        ContentDialogManager& contentDialogManager, FriendList& friendList, GroupList& groupList);
    ~ChatForm() override;
    void setStatusMessage(const QString& newMessage);

    void setFriendTyping(bool isTyping_);

    /**
     * Where the conversation learns how far the person is (the list's view of the network) and
     * what this device remembers about them (online hours, mute, verification).
     */
    void setAir(AirSource* source, AirLocal* local);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9): the timers and ends of auto-delete: the row
     * of the dossier, the timer in the head and the line under the menu of a message with an end.
     */
    void setAutoDelete(Air::AutoDelete::People* people);

    void show(ContentLayout* contentLayout_) final;
    /** KHANDAQ (task 18, D4b): the band of a call of this chat, which the lock screen carries while locked. */
    AirCallBand* callBandOfChat() const;
    /**
     * KHANDAQ (NOT-03, docs/WAKE.md W1): since when Wait and call runs for the person (ms since
     * 1970), 0 while it does not.
     */
    qint64 callWaitSinceMs() const;
    /**
     * KHANDAQ (NOT-03): asks whether a wake can go to the person's phone now: an address of theirs
     * is held and alive, and the proxy of the profile can be used. The words of a wait say so, as
     * on the phones.
     */
    void setCanWakePhone(std::function<bool()> canWake);
    /** KHANDAQ (NOT-03): whether a wake can go to their phone changed: the words of a wait follow. */
    void wakePhoneChanged();

    static const QString ACTION_PREFIX;

signals:
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): we added a reaction to a message of theirs: its anchor (the msgV3 id
     * or the file's id), the emoji, the kind of the message and, for a text, its words. The window may wake their
     * phone once. Removing a reaction says nothing.
     */
    void reactionAdded(const QByteArray& anchor, const QString& emoji, const QString& reactedKind,
                       const QString& reactedText);
    /** KHANDAQ (NOT-03, docs/WAKE.md W10): our call to them started (they are online): the window wakes their phone. */
    void callPlaced();

    void incomingNotification(uint32_t friendId);
    void outgoingNotification();
    void stopNotification();
    /** KHANDAQ (sounds, 29.11.2026): the call connected, ours or theirs (call_connected). */
    void callConnectedNotification();
    /**
     * The call ended, or ours failed to start. KHANDAQ (sounds, 29.11.2026): connected, the call
     * had connected; outgoing, it was ours and rang on their side or failed (call_ended).
     */
    void endCallNotification(bool connected, bool outgoing);
    void rejectCall(uint32_t friendId);
    void acceptCall(uint32_t friendId);
    void updateFriendActivity(Friend& frnd);
    /** "Remove" in the dossier, confirmed there: the main window removes the contact. */
    void removeFriendRequested(const ToxPk& friendPk);
    void blockFriendRequested(const ToxPk& friendPk);
    /** KHANDAQ (NOT-03): Wait and call began or ended (callWaitSinceMs). */
    void callWaitChanged();

public slots:
    void onAvInvite(uint32_t friendId, bool video);
    void onAvStart(uint32_t friendId, bool video);
    void onAvEnd(uint32_t friendId, bool error);
    void onAvatarChanged(const ToxPk& friendPk, const QPixmap& pic);
    void onExtensionSupportChanged(ExtensionSet extensions);
    void clearChatArea();
    /** The name of the person, edited in place in the head; the dossier folds first. */
    void beginRename();
    /** Unfolds the dossier, as a click on the name does; an open one stays open. */
    void showDossier();
    void onShowMessagesClicked();
    void onSplitterMoved(int pos, int index);
    void reloadTheme() final;

private slots:
    void updateFriendActivityForFile(const ToxFile& file);
    void onAttachClicked() override;
    void onPasteFiles(const QStringList& paths) override;
    void onScreenshotClicked() override;

    void onTextEditChanged();
    void onCallTriggered();
    void onVideoCallTriggered();
    void onRejectCallTriggered();
    void onMicMuteToggle();
    void onVolMuteToggle();
    /** KHANDAQ (CALL-04, 13.12.2026): Camera of the stage turns our camera off or on. */
    void onCameraToggle();

    void onFriendStatusChanged(const ToxPk& friendPk, Status::Status status);
    void onFriendTypingChanged(quint32 friendId, bool isTyping_);
    void onFriendNameChanged(const QString& name);
    void onStatusMessage(const QString& message);
    void onUpdateTime();
    void sendLocalFiles(const QStringList& paths);
    void doScreenshot();

    void callUpdateFriendActivity();

private:
    void updateMuteMicButton();
    void updateMuteVolButton();
    void updateCameraButton();
    /** KHANDAQ (CALL-04, 13.12.2026): who the call band's call is with, for the small window. */
    void refreshCallFace();
    void retranslateUi();
    /**
     * KHANDAQ (13.12.2026): the person's name wherever the conversation shows it: the head's
     * title and its tile's initial, the file entries and a waiting call. A person who gave no name
     * is called by the fallback label in the language in force ("Contact #A1B2C3", NAMES.md
     * §5.2), so it is made again when the language changes as well as when the name does.
     */
    void refreshName();
    void startCounter();
    void stopCounter();
    void updateCallButtons();
    /**
     * KHANDAQ (beta ideas 2026-11-20): files chosen, pasted or dropped are listed in a dialog and
     * go on Send (offerFiles); while the person is offline nothing could go, and that is said at
     * once instead.
     */
    void askToSendFiles(const QStringList& paths);

    // A call (E9): access is asked first, someone offline can be waited for, every failure is said.
    /** A call or a video call from the head: asks for access, then calls or offers to wait. */
    void requestCall(bool video);
    /** Calls now; a refusal of toxav is said in a dialog. */
    void placeCall(bool video);
    /** "Yusuf is offline: the call will not get through", with Wait and call. */
    void askToWait(bool video);
    void cancelWaiting();
    /** KHANDAQ (NOT-03): Wait and call begins or ends, and says so (callWaitChanged). */
    void setWaitingToCall(bool waiting);
    /** KHANDAQ (NOT-03): whether a wake can go to the person's phone now (setCanWakePhone). */
    bool wakesPhone() const;
    /** Answer on the band: the microphone first, the camera for With video, then the answer. */
    void answerIncoming(bool video);
    /** Their call still rings: they may hang up while the system asks for access. */
    bool stillRinging() const;
    void finishAnswer(bool video);
    /** Asks for the microphone, and the camera for video; proceed gets what may be used. */
    void checkCallAccess(bool video, std::function<void(bool video)> proceed);
    void explainMicrophone();
    void explainCamera(std::function<void(bool video)> proceed);
    /** One entry of the transcript per call, at its end. */
    void recordCall(bool answered, bool error);
    void showNetcam();
    void hideNetcam();

    void refreshHead();
    /**
     * KHANDAQ (inbox #81): the group the person is online in while not linked to us, the first
     * such in the order of the chat list (Air::groupSeenIn); empty when there is none. Only a
     * member behind the contact counts (the exchange of IDs through a group): a contact made by ID
     * or QR has none.
     */
    QString groupSeen(const Air::Reach& reach);
    void refreshQueue();
    /**
     * KHANDAQ (UX-1, 03.12.2026): whether a message to the person goes now: they are online, and
     * so is our own node (Air::nodeOnline). Not, our messages wait in the tray.
     */
    bool personReachable() const;
    /** Tab goes down the column as it shows: messages, unsent rows, the tray, then the field. */
    void orderTabs();
    void refreshCounter();
    void refreshPhoto();
    void toggleDossier();
    AirDossierInfo dossierInfo() const;
    QLocale interfaceLocale() const;
    void editQueued(qint64 id);
    void cancelQueued(qint64 id);
    void retryQueued(qint64 id);
    bool editLastQueued();
    /** KHANDAQ (0.2.63): our reactions that have not gone yet go now, while toxcore takes them. */
    void sendPendingReactions();
    /**
     * KHANDAQ (28.11.2026): and our edits (packet 186), while toxcore takes them; KHANDAQ
     * (28.11.2026, review): one it refuses while they are online goes again a while later
     * (Air::editRetryMs), until it went.
     */
    void sendPendingEdits();
    /** KHANDAQ (task 28): our typing here ends: 0 goes if 1 went. */
    void stopTyping();

protected:
    /** KHANDAQ (0.2.58): the person by their own name and key, and us by ours. */
    ReplyAuthor replyAuthorOf(const ChatLogItem& item) const override;
    /**
     * KHANDAQ (0.2.63): a message or a file with the 32-byte id a reaction between two people
     * points at (packet 188); a text of an old client has none.
     */
    bool canReactTo(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (0.2.63): the entry shows it at once; while the person is offline it waits, the
     * newest state for each entry, and goes once they are online (sendPendingReactions).
     */
    void reactTo(ChatLogIdx idx, const QString& emoji) override;
    /** KHANDAQ (28.11.2026): a text of ours with its msgV3 hash, as the edit 186 points at it. */
    bool canEdit(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (parity MSG-03, X-9 3.1): a text of ours in the queue that never left changes in
     * place; one that left waits for its receipt; once it came, the packet 186 within 48 hours.
     */
    Air::EditWay editWayOf(ChatLogIdx idx) const override;
    bool changeInPlace(ChatLogIdx idx, const QString& raw) override;
    /**
     * KHANDAQ (28.11.2026): the entry shows the text at once, and packet 186 carries it; while the
     * person is offline it waits, the newest edit of each text, and goes once they are online
     * (sendPendingEdits).
     */
    void sendEdit(ChatLogIdx idx, const QString& raw) override;
    void sendPreparedFiles(const QStringList& paths) override;
    void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum) override;
    void sendForwardedWithLine(const QStringList& paths, const QString& line,
                               bool asAlbum) override;
    /**
     * KHANDAQ (MED-07, design/DESIGN.md "A caption"): the words go once the offer of the file at path went
     * (CoreFile::fileSendStarted), so they come after its entry here and on the person's device, where a phone and
     * the desktop take them for its caption (Air::isCaption); at once for a file that did not go, after a failed
     * offer, or after wordsAfterFileMs at the most.
     */
    void sendWordsAfterFile(bool isAction, const QString& words, const QString& path) override;

public:
    /** The longest words wait for the offer of their file. */
    static constexpr int wordsAfterFileMs = 15000;

protected:
    QString voiceRefusal() const override;
    /** KHANDAQ (task 26): a circle goes as a Tox file whose id is its tag. */
    void sendCircle(const QString& path, const QByteArray& tag) override;
    bool offersCircles() const override;
    /**
     * KHANDAQ (30.11.2026): sendLocalFiles, and the files that pass its checks go as one album
     * when asAlbum and they can (Air::Album::plan): each under its tag as its Tox file id and a
     * name of its own, the reply on the first, the caption with its tag after them. caption, not
     * empty, goes once something went: the album's, or words after the last file. fileId:
     * KHANDAQ (task 26), the Tox file id of a file that goes alone, a circle's tag; none by default.
     * forwardLine: KHANDAQ (inbox #171), caption is the line of a forward (sendForwardedWithLine).
     */
    void sendFilesAsChosen(const QStringList& paths, const QString& caption, bool asAlbum,
                           const QByteArray& fileId = QByteArray(), bool forwardLine = false);
    /**
     * KHANDAQ (wave 1, 30.11.2026): Delete for Everyone on a message or a file of ours with its
     * 32-byte id, as the phones send it: packet 187 (Air::friendDeletePacket) goes before the
     * entry leaves, and while the person is offline it waits as an edit does, in its place
     * (sendPendingEdits).
     */
    Air::DeleteFacts deleteFacts(ChatLogIdx idx) const override;
    void deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone) override;
    /** KHANDAQ (wave 1, 30.11.2026): read, delivered or sending, with their times when known. */
    Air::MessageFooter menuFooter(ChatLogIdx idx) const override;
    qint64 menuExpires(ChatLogIdx idx) const override;
    /**
     * KHANDAQ (parity MSG-29): a text of ours that waits in the queue is taken back (as Cancel in
     * the tray takes it), a file of ours on its way is cancelled, one of theirs not here declined
     * or stopped.
     */
    bool stopInTransit(ChatLogIdx idx) override;
    std::unique_ptr<NetCamView> createNetcam();
    void dragEnterEvent(QDragEnterEvent* ev) final;
    void dropEvent(QDropEvent* ev) final;
    void hideEvent(QHideEvent* event) final;
    void showEvent(QShowEvent* event) final;

private:
    /** Sends words that waited for their file (sendWordsAfterFile), in their order. */
    void sendWaitedWords(const QVector<Air::WordsAfterFile::Words>& words);
    /** The words of a file whose offer went go once its entry stands in the log. */
    void sendWordsOfEnteredFiles();

    Core& core;
    Friend* f;
    Air::WordsAfterFile wordsAfterFiles;
    /** The files whose offer went, by their path, with their id: their entry is awaited in the log. */
    QHash<QString, QByteArray> offeredNotEntered;
    QTimer wordsAfterWait;
    AirCallBand* callBand;
    /** Wait and call was chosen: the call starts once the person is online. */
    bool waitingToCall = false;
    /** KHANDAQ (NOT-03): since when, ms since 1970. */
    qint64 waitingSinceMs = 0;
    std::function<bool()> canWakePhone;
    bool waitingVideo = false;
    /** The call that rings or is on came from them. */
    bool callIncoming = false;
    QTimer* callDurationTimer;
    QTimer typingTimer;
    QElapsedTimer timeElapsed;
    bool isTyping;
    bool friendTyping = false;
    bool lastCallIsVideo;
    /** The queue of this conversation; null only where the log is not a ChatHistory. */
    ChatHistory* queueLog = nullptr;
    QPointer<AirSource> airSource;
    QPointer<AirLocal> airLocal;
    AirFailedList* failedList;
    AirTray* tray;
    AirDossier* dossier;
    /** "offline for 25 minutes" ages while nothing happens; the head reads it again now and then. */
    QTimer headTicker;
    /** KHANDAQ (0.2.63): our reaction to an entry, as it goes: its emoji, empty for none. */
    struct PendingReaction
    {
        Air::MessageEffect::Anchor anchor;
        QByteArray id;
        QString emoji;
    };
    /**
     * KHANDAQ (0.2.63): our reactions that did not go, by their anchor; in memory only, as the
     * phones keep theirs until the person is online.
     */
    QMap<QByteArray, PendingReaction> pendingReactions;
    /**
     * KHANDAQ (28.11.2026): our edits that did not go, the packet of each by the msgV3 hash of
     * its text; AirLocal keeps them across a restart.
     */
    QMap<QByteArray, QByteArray> pendingEdits;
    /** KHANDAQ (28.11.2026, review): sendPendingEdits again, while they are online. */
    QTimer editRetry;
    /**
     * KHANDAQ (wave 1, 30.11.2026): an entry of ours seen on its way in this run that reached the
     * person now keeps when (AirLocal::noteDelivered), for the line under its menu.
     */
    void noteDelivery(ChatLogIdx idx);
    std::set<ChatLogIdx> onItsWay;
    /** Many changes come in bursts; the head is read once after them. */
    QTimer headLater;
    /** KHANDAQ (task 31): the chat's timers and ends; null without them. */
    QPointer<Air::AutoDelete::People> autoDelete;
    /** The choices of Auto-delete messages, from the dossier (section 9, rule 2). */
    void chooseAutoDelete(const QPoint& globalPos);
    /** The timer at the picture of the head while the chat's timer is on (section 9, rule 3). */
    void showAutoDeleteTimer();
    QPixmap photo;
    std::unique_ptr<NetCamView> netcam;
    CameraSource& cameraSource;
    Settings& settings;
    Style& style;
    ContentDialogManager& contentDialogManager;
    Profile& profile;
};
