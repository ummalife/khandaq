/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "src/core/icoregroupmessagesender.h"
#include "src/core/icoreidhandler.h"
#include "src/model/air/airgroup.h"
#include "src/model/group.h"
#include "src/model/imessagedispatcher.h"
#include "src/model/message.h"

#include <QElapsedTimer>
#include <QObject>
#include <QString>
#include <QTimer>

#include <cstdint>
#include <deque>
#include <functional>
#include <vector>


/**
 * Sends the texts of a group. One the group does not take now (Air::groupTakesText) is shown and
 * waits on this device, and the ones after it wait behind it: they go in order once the group
 * takes them, a while after the peer list changes (joinGraceMs) or with the next text sent. A
 * member who joins in that while has it in full too (joinGraceLimit). The texts written in the
 * grace of the first member who comes into a group we were alone in wait for it too. One that
 * cannot go as it is fails and lets the others go. A message that waits is pending in the
 * history, whose next start sends it again (ChatHistory::dispatchUnsentMessages).
 * KHANDAQ (UX-1, 03.12.2026): every text waits so while our own node is not online
 * (setSelfOnline), and once it is back until the members the group confirms stop coming
 * (Air::NodeReturn).
 */
class GroupMessageDispatcher : public IMessageDispatcher
{
    Q_OBJECT
public:
    /**
     * How long the texts that wait give a member who just joined: toxcore drops a text from a
     * peer it has no peer info for, and ours reaches them a moment after they are confirmed here.
     */
    static constexpr int joinGraceMs = 2000;
    /**
     * The members who join in a grace put it off again, by a grace each, until it lasted this many
     * graces in all: a stream of joins does not hold the texts that wait back for good.
     */
    static constexpr int joinGraceLimit = 5;
    /**
     * KHANDAQ (inbox #44): how long a caption waits for the offer of its file while none of our
     * files of the group moves (it waits for a member, or stopped), and how long at the most while
     * the files before it go, as Android's OutgoingAttachmentQueue waits.
     */
    static constexpr int captionStillMs = 90 * 1000;
    static constexpr int captionLongestMs = 30 * 60 * 1000;

    /** settleQuietMs, settleLongestMs: those of Air::NodeReturn, shorter in the tests. */
    GroupMessageDispatcher(Group& g_, MessageProcessor processor, ICoreIdHandler& idHandler,
                           ICoreGroupMessageSender& messageSender, int graceMs = joinGraceMs,
                           int stillMs = captionStillMs, int longestMs = captionLongestMs,
                           int settleQuietMs = static_cast<int>(Air::NodeReturn::quietMs),
                           int settleLongestMs = static_cast<int>(Air::NodeReturn::longestMs));

    /**
     * KHANDAQ (UX-1, 03.12.2026): our own node is online or not, as toxcore says
     * (tox_self_get_connection_status, Core::connected and Core::disconnected); online until said
     * otherwise. While it is not, a text waits on this device as one the group does not take:
     * toxcore counts the group connected and its members confirmed for up to 58 s after the
     * network goes (GC_CONFIRMED_PEER_TIMEOUT), and took the text for nobody. Once the node is
     * back, the texts that wait go when the members it confirms stopped coming (Air::NodeReturn).
     */
    void setSelfOnline(bool online);

    std::pair<DispatchedMessageId, DispatchedMessageId> sendMessage(bool isAction,
                                                                    QString const& content) override;
    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): a text of ours kept pending
     * from an earlier start goes as sendMessage sends one, with the time it was written
     * (Message::timestamp, when valid): once toxcore takes it more than 10 s after, the members
     * hear when (02 69). Its id is the one toxcore gives it now.
     */
    std::pair<DispatchedMessageId, DispatchedMessageId> resendMessage(const Message& message) override;
    /**
     * KHANDAQ (MSG-35): the wall clock the time a text went is read from (Unix ms); the system's
     * by default, the tests' own when they set one.
     */
    void setWallClock(std::function<qint64()> now);

    std::pair<DispatchedMessageId, DispatchedMessageId> sendExtendedMessage(const QString& content,
                            ExtensionSet extensions) override;
    /**
     * KHANDAQ (inbox #44, #47): the caption of a file of ours whose BEGIN goes later, from the
     * loop of the node. A member draws the file's entry from its BEGIN and takes a text of its
     * author that comes 0 to 5 s after it for its caption (Air::isCaption); words sent at once came
     * before the photo, long before it for a file that waits its turn. Shown at once, and waiting
     * (messageSent, as the phones write the caption's row with the photo), each part goes once
     * fileOffered names that file; or once the file ended without one (fileEnded); or once none of
     * our files of the group moved for the still time (filesMoved), or the longest time passed.
     * Other texts do not wait for it, as on the phones; behind texts that wait it waits as one
     * written then. No fileId sends it as sendMessage does.
     */
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendCaption(bool isAction, const QString& content, const QByteArray& fileId) override;
    /** KHANDAQ (inbox #44): the BEGIN of our file went (Core::groupFileOffered). */
    void fileOffered(const QByteArray& fileId);
    /** KHANDAQ (inbox #44): our file went whole, or failed (Core::groupFileSent, groupFileSendFailed). */
    void fileEnded(const QByteArray& fileId);
    /** KHANDAQ (inbox #44): a file of ours moved in the group (Core::groupFileSendProgress). */
    void filesMoved();
    /** KHANDAQ (inbox #44): how many captions wait for the offer of their file. */
    size_t heldCaptions() const;
    /** KHANDAQ (inbox #137, 04.12.2026): toxcore's key of ours in the group now. */
    ToxPk groupSelfKey() const override;
    /** KHANDAQ (27.12.2026): the next stamp of the group, as its texts take it. */
    QDateTime nextEntryTime() override;
    void onMessageReceived(ToxPk const& sender, bool isAction, QString const& content,
                           uint32_t wireId = 0);
    /**
     * KHANDAQ (0.2.63): a text a member relayed from the history of the group
     * (Core::groupSyncedMessageReceived): as a received one, but with the time it was written, and
     * told as messageSynced. Its author is told it arrived (a delivery receipt), so that their
     * phone stops relaying it here.
     * KHANDAQ (K-01, 29.11.2026, inbox #72): authorProved when the author relayed it themselves
     * (Core::groupSyncedMessageReceived); otherwise its entry shows "Author not confirmed".
     * KHANDAQ (K-01, 30.11.2026, inbox #72): and only then does the receipt go, as on the phones.
     */
    void onSyncedMessageReceived(const ToxPk& author, const QString& content, uint32_t wireId,
                                 const QDateTime& sentAt, bool authorProved = false);
    /**
     * KHANDAQ (K-01, 30.11.2026, inbox #72): the author's own copy of a text relayed with its
     * author unproved came (Core::groupSyncedTextProved), which went without a receipt. A live
     * copy is confirmed to the author as any live text is; one the author relayed is not, as on
     * Android and iOS. None goes to us or for no id; a member hidden here gets theirs (GRP-09).
     */
    void onSyncedTextProved(const ToxPk& author, uint32_t wireId, bool live);
    /**
     * KHANDAQ (inbox #74): a text a member relayed from the history of the group under a key we
     * had in it before the one we have now (Core::groupSyncedOwnTextReceived), its bytes as the
     * packet carried them: processed as a synced one and told as ownTextSynced, for the ledger
     * of what we sent to tell whether it is ours (ChatHistory::onOwnTextSynced). No delivery
     * receipt goes.
     */
    void onSyncedOwnTextReceived(const ToxPk& author, const QString& content,
                                 const QByteArray& words, uint32_t wireId,
                                 const QDateTime& sentAt);
    /**
     * KHANDAQ (30.11.2026): a member got the text the group gave wireId
     * (Core::groupDeliveryReceiptReceived): told as messageConfirmed. Not one from nobody, from
     * either of our keys or naming no text; one of a member hidden here counts (GRP-09).
     */
    void onDeliveryReceipt(const ToxPk& member, uint32_t wireId);
    /**
     * The group leaves this window (Widget::discardGroup): the texts that wait go no more, and a
     * grace that runs sends nothing. broken: they fail as well, for a group left or deleted whose
     * history stays, so that no later start or join of the group sends them. Otherwise they stay
     * pending in the history, which the next start sends, or go with that history.
     */
    void dropWaiting(bool broken);
    /**
     * KHANDAQ (parity MSG-29): Delete of a text of ours that waits for the group, or a part of a
     * caption that waits for its file: it goes no more. False for one that went already.
     */
    bool cancelMessage(DispatchedMessageId id) override;
    /**
     * KHANDAQ (parity MSG-03, X-9 3.1): a text of ours that waits for the group, or a part of a
     * caption that waits for its file, never went: it changes in place.
     */
    bool isWaiting(DispatchedMessageId id) override;
    bool changeWaiting(DispatchedMessageId id, const QString& content) override;

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 6, rule 2): what runs right after a text of
     * ours went and toxcore gave its id (the end of the text goes to the group then), also for a
     * text that waited.
     */
    void setAfterSend(std::function<void(const Message& message)> after);

signals:
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md "Group message wakes"): a text of ours went as it was written, with the id
     * toxcore gave it (wireId), or began to wait for a member; the window may wake the members away. A text that
     * waited says nothing when it finally goes.
     */
    void textWentAtOnce(const Message& message);
    void textBeganToWait(const Message& message);

private:
    std::function<void(const Message& message)> afterSend;
    std::function<qint64()> wallClock;
    struct WaitingText
    {
        DispatchedMessageId id;
        Message message;
    };

    /** KHANDAQ (inbox #44): the parts of a caption, shown, that wait for the offer of fileId. */
    struct HeldCaption
    {
        QByteArray fileId;
        std::vector<WaitingText> parts;
        QElapsedTimer since;
    };

    /** KHANDAQ (parity MSG-03): the text of ours with id that waits here; null for none. */
    WaitingText* waitingText(DispatchedMessageId id);
    /**
     * The parts of a text written now, or at writtenAt when it is valid (resendMessage): each goes
     * at once, or waits behind the texts that wait.
     */
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendParts(bool isAction, const QString& content, const QDateTime& writtenAt);
    /** KHANDAQ (MSG-35): now, by wallClock or the system's clock. */
    qint64 wallNowMs() const;
    /** Hands the text to toxcore; one that went gets the id toxcore gave it. */
    ICoreGroupMessageSender::SendResult send(Message& message);
    /** Sends the texts that wait, in order, until the group takes no more. */
    void sendWaiting();
    /** KHANDAQ (UX-1, 03.12.2026): tells nodeReturn the members now, and times their settling. */
    void followMembers();
    /** KHANDAQ (UX-1, 03.12.2026): sends what waits once settled, or waits as long as is left. */
    void settleOrWait();
    /**
     * KHANDAQ (inbox #44): the held captions for which released says so go, in the order they
     * were written, as texts written now: behind the texts that wait, if any.
     */
    void releaseCaptions(const std::function<bool(const HeldCaption&)>& released);
    /** Marks a message whose mention block names the key the group knows us by as a mention. */
    void markMentionOfUs(Message& message) const;

    Group& group;
    MessageProcessor processor;
    ICoreIdHandler& idHandler;
    ICoreGroupMessageSender& messageSender;
    DispatchedMessageId nextMessageId{0};
    std::deque<WaitingText> waiting;
    QTimer graceTimer;
    /** When the grace that runs began, before the members who joined in it put it off. */
    QElapsedTimer graceBegan;
    /** Whether the peer list last had someone else in it: the first one to come has the grace. */
    bool someoneElse = false;
    /** KHANDAQ (inbox #44): the captions that wait for their file's offer, in the order written. */
    std::deque<HeldCaption> captions;
    /** Runs out once none of our files of the group moved for the still time (filesMoved). */
    QTimer captionStillTimer;
    int captionLongest;
    /** KHANDAQ (UX-1, 03.12.2026): our own node and the members who came back after it. */
    Air::NodeReturn nodeReturn;
    /** Its steady clock. */
    QElapsedTimer clock;
    /** Runs out when the members may have settled (Air::NodeReturn::leftMs). */
    QTimer settleTimer;
};
