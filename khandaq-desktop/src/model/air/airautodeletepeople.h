/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "src/model/air/airautodelete.h"

#include <QHash>
#include <QList>
#include <QMutex>
#include <QObject>
#include <QPair>
#include <QTimer>

#include <functional>

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in the chats with a person, on this device. It
 * holds the timer of each chat (section 5.1) and the end of each message that has one (section 6),
 * takes the packets 165 and 166 that come, says what goes before a text or a file of ours, refuses a
 * message of theirs that comes after its end and deletes each message at its end (section 7).
 *
 * What it holds is kept in the store (the history's tables of auto-delete, AutoDeleteBook) and in
 * memory; toxcore, the history and the conversation are reached through the functions it is given,
 * so test/model/airautodeletepeople_test.cpp runs it on its own.
 */
namespace Air {
namespace AutoDelete {

/** The end of one message, and what names it. */
struct End
{
    /** Air::textEntryKey or Air::fileEntryKey of the entry. */
    QString entry;
    /** The person's key, 64 hexadecimal characters in upper case. */
    QString chat;
    int kind = kindText;
    /** The author's key in upper case. */
    QString author;
    /** The entry's time, Unix ms. */
    qint64 timeMs = 0;
    /** A text's msgV3 id, a file's id; empty when it has none. */
    QByteArray anchor;
    qint64 expiresMs = 0;
    /** Its author's own (an end of ours, or one its packet carried), never judged again. */
    bool isFinal = false;
    /**
     * A file of theirs that came whole: where the app left it, its length and its last change
     * (ms); empty and -1 for none. It goes at the end only while it is still so (section 7, rule 2:
     * the owner, 13.12.2026, the desktop's download folder).
     */
    QString filePath;
    qint64 fileBytes = -1;
    qint64 fileModifiedMs = -1;
    /**
     * Of a message of a group: the sending, Unix seconds, and the period of the end it came with
     * (or ours went with), which a member serving the row relays as they are (section 8, rule 1);
     * 0 for none.
     */
    qint64 sentSeconds = 0;
    qint64 period = 0;
};

/** What a device holds of a chat (section 5). */
struct Held
{
    Timer timer;
    /** The last keptChanges changes taken, oldest first. */
    QVector<Change> changes;
    /** Our change was confirmed by the contact (section 5.1, rule 7); true while none waits. */
    bool confirmed = true;
    /** When our change last went to toxcore unanswered, Unix ms; 0 for none (section 11). */
    qint64 sentAtMs = 0;
    /** Our own period in a group (section 5.2). */
    qint64 ownPeriod = 0;
};

/**
 * What the person is told under the row and the choices while our change is not confirmed
 * (section 11, rule 3): nothing, `waiting` while the person has not been online since it was made,
 * `unsupported` once they were online for a minute after toxcore took it and nothing came back.
 */
enum class Notice
{
    None,
    Waiting,
    Unsupported,
};

/** The notice of a chat holding held, at nowMs. */
Notice noticeOf(const Held& held, qint64 nowMs);

class Store
{
public:
    virtual ~Store();
    virtual QHash<QString, Held> timers() = 0;
    virtual void saveTimer(const QString& chat, const Held& held) = 0;
    virtual QVector<End> ends() = 0;
    virtual void putEnd(const End& end) = 0;
    virtual void dropEnd(const QString& entry) = 0;
};

/** A message as the engine needs it. */
struct Message
{
    QString entry;
    QString chat;
    int kind = kindText;
    QString author;
    bool ours = false;
    /** Its time: a text's msgV3 stamp, a file's entry (section 3, rule 3); Unix ms. */
    qint64 timeMs = 0;
    /** When it came here; for ours, its time. */
    qint64 arrivedMs = 0;
    QByteArray anchor;
};

class People : public QObject
{
    Q_OBJECT
public:
    /** Ends of theirs that wait for their message: at most this many a contact (section 6, rule 3). */
    static constexpr int pendingMost = 64;
    /** In a group: at most this many, for at most this long (section 6, rule 3). */
    static constexpr int groupPendingMost = 256;
    static constexpr qint64 groupPendingMs = 10 * 60 * 1000;
    /** The private texts of a group that came here without an anchor and may still take one: at
     * most this many a group (section 6, rule 3a). */
    static constexpr int privateArrivalsMost = 64;

    struct Hooks
    {
        /** Sends a friend custom lossless packet to the person; false when toxcore refused it. */
        std::function<bool(const QString& chat, const QByteArray& packet)> send;
        /** The message of the person named so on the wire, here; false when there is none yet. */
        std::function<bool(const QString& chat, int kind, const QByteArray& anchor, Message& found)> find;
        /**
         * Of a group (section 6, rule 3): the message of that author named so, here; false when
         * there is none yet. A text's id is the author's own, so it names nothing without them.
         */
        std::function<bool(const QString& chat, const QString& author, int kind, const QByteArray& anchor,
                           Message& found)>
            findInGroup;
        /** The messages of the chat here at or after a time, for a change taken (section 6, rule 6). */
        std::function<QVector<Message>(const QString& chat, qint64 fromMs)> since;
        /** Deletes the entry from this device as a delete for everyone goes (section 7). */
        std::function<void(const End& end)> goes;
        /** The clock, Unix ms. */
        std::function<qint64()> now;
    };

    People(Store& store, const QString& selfKey, Hooks hooks, QObject* parent = nullptr);

    /** At the start: what is kept is read, what is due goes, the next end is planned (section 6, rule 8). */
    void start();

    Held held(const QString& chat) const;
    /** A change made here (the row of the chat, the default, Apply to chats); it goes to the person. */
    Outcome change(const QString& chat, qint64 period, bool byDefault);
    /** A packet 165 that came from the person; the answer goes when there is one. */
    Outcome takeTimer(const QString& chat, const QByteArray& packet);
    /** The person came online: the timer held goes to them, and the ends that waited are forgotten. */
    void friendOnline(const QString& chat);
    /**
     * The person went offline: a change that went less than a minute before waits for their next
     * connection (section 11, rule 3: `unsupported` only after a minute online).
     */
    void friendOffline(const QString& chat);
    /** A packet 166 that came from the person: kept for their message, or until it comes. */
    void takeEnd(const QString& chat, const QByteArray& packet);

    /** A message of theirs about to be kept: true when it came after its end (section 6, rule 4). */
    bool refuses(const Message& message);
    /**
     * KHANDAQ (task 31, section 6, rule 4; main 14.12.2026, 3c): whether a file of a person that
     * comes now came after its end (the one that went before its offer, else the timer's). Such a
     * file is kept with its transfer, as the offer expects an entry, and goes at the sweep: it is
     * never notified or counted. Takes nothing: its end is bound when the file is kept (stored).
     */
    bool fileCameAfterItsEnd(const Message& message) const;
    /** A message kept here: its end, if it has one, is kept and its deletion planned. */
    void stored(const Message& message);
    /**
     * The packet 166 to send right before a text or an offer of ours; empty for none. Also from the
     * thread of the core (an offer made again when the person comes back): what it reads is
     * changed under a lock that is never held while anything else is called.
     */
    QByteArray endBefore(const Message& ours) const;
    /** A file of theirs came whole, left by the app at path with that length and last change. */
    void fileKept(const QString& entry, const QString& path, qint64 bytes, qint64 modifiedMs);

    /** The end of an entry, Unix ms; 0 for none. */
    qint64 expiresOf(const QString& entry) const;
    /** An entry past its end: shown nowhere, even before the sweep took it (section 6, rule 8). */
    bool hidden(const QString& entry) const;

    /** Every message whose end came goes; then the next end is planned. */
    void sweep();
    /** How long until the next sweep, ms; -1 when none is planned (no end held). */
    qint64 nextSweepInMs() const;

    // KHANDAQ (task 31, docs/AUTO-DELETE.md sections 5.2, 6 and 8): groups.

    /** The key a group's own timer and its ends are kept under: "G:" and its chat id in upper case. */
    static QString groupChat(const QString& groupId);
    static bool isGroupChat(const QString& chat);
    /** Our own period in a group, in seconds; 0, off. */
    qint64 ownPeriod(const QString& groupId) const;
    /**
     * A change of our own timer in a group made here (its row, the default, Apply to chats): it
     * takes effect for the messages we send from now on. The line it shows on this device only,
     * None when it changes nothing (section 5.2).
     */
    Line setOwn(const QString& groupId, qint64 period, bool byDefault);
    /**
     * A packet 02 68 that came from a member, senderKey their key in the group: the author's own
     * (first hand) from anyone; a relayed one only privately, from the member whose serve stored
     * that row here, within a minute of it (section 8, rule 1; version 2.1: noteServedRow). Kept
     * for its message, or until it comes for 10 minutes (a relayed one a minute, for the row its
     * sender serves). ourGroupKey: our key in the group; an end naming a message of ours is
     * dropped.
     *
     * Our own messages are kept under the key of the profile, as the log of a group keeps them;
     * their packets name us by ourGroupKey, the key the members know.
     */
    void takeGroupEnd(const QString& groupId, const QString& senderKey, const QByteArray& packet,
                      bool privately, const QString& ourGroupKey);
    /**
     * A row of the group that the serve of the member serverKey brings, right before it is stored
     * (a text by its message id, a file by its id): the only member whose relayed end may name it,
     * within relayWindowMs (section 8, rule 1; version 2.1). Kept in memory, at most
     * groupPendingMost a group, for a minute.
     */
    void noteServedRow(const QString& groupId, const QString& authorKey, int kind,
                       const QByteArray& anchor, const QString& serverKey);
    /** How many ends of the group wait for their message now (for the tests). */
    int waitingInGroup(const QString& groupId) const;
    /** The packet 02 68 of a message of ours of a group, to send right after it; empty for none. */
    QByteArray groupEndAfter(const Message& ours, const QString& ourGroupKey) const;
    /**
     * A text of ours of a group went and has its id now (one that waited was kept without it): its
     * end keeps the anchor, and its 02 68 is what goes right after it.
     */
    QByteArray ownGroupTextWent(const Message& ours, const QString& ourGroupKey);
    /**
     * KHANDAQ (section 6, rule 2): a private text of ours of a group went to one member. Under our
     * own timer there it takes an id of its own (privateAnchor) and its end, kept here; the packet
     * 02 68 of kind 3 is what goes right after it, to that member alone. Empty: no timer, no end.
     */
    QByteArray ownPrivateTextWent(const Message& ours, const QString& ourGroupKey);
    /**
     * KHANDAQ (section 6, rule 3a): a private text of a member came here. It may take the anchor of
     * the end of kind 3 that its author sends right after it, for 60 s.
     */
    void privateTextCame(const Message& text);
    /**
     * The ends of our own messages of a group sent again to a member who joins (section 6, rule 2):
     * of the last 7 days, with more than 60 s left, the newest 32, oldest first.
     */
    QVector<QByteArray> resendTo(const QString& groupId, const QString& ourGroupKey) const;
    /**
     * Whether a member serves the row of entry to a member asking for the group's history: not with
     * 60 s or less left (section 8, rule 1). before: the 02 68 that goes privately right before it,
     * the end held as it came; empty for a row without an end.
     */
    bool serves(const QString& entry, const QString& ourGroupKey, QByteArray* before) const;

signals:
    /** A change taken here or from the person, with the service line it shows (section 5.1, rule 8). */
    void timerTaken(const QString& chat, Air::AutoDelete::Line line, qint64 period);
    /** What a chat holds changed: its timer, or whether our change is confirmed (the row, the header). */
    void heldChanged(const QString& chat);

private:
    void save(const QString& chat, const Held& held);
    void keepEnd(const End& end);
    void rejudge(const QString& chat);
    void kick(qint64 atMs);
    bool meKeyLower(const QString& chat) const;
    static bool personChat(const QString& chat);

    Store& store;
    const QString selfKey;
    const Hooks hooks;
    QHash<QString, Held> timers;
    QHash<QString, End> endsByEntry;
    /** chat -> (kind and anchor, end), oldest first. */
    QHash<QString, QList<QPair<QByteArray, EndPacket>>> pending;
    /** An end of a group that came before its message. */
    struct GroupWaiting
    {
        QByteArray key;
        EndPacket end;
        bool firstHand = false;
        qint64 cameMs = 0;
        /** The member that sent it, upper case: for a relayed end, the only one whose serve of
         * the row may take it (version 2.1). */
        QString senderKey;
    };
    /** group chat -> ends that wait, oldest first. */
    QHash<QString, QList<GroupWaiting>> groupPending;
    /** How long an end waits for its message: the author's 10 minutes, a relayed one a minute. */
    static qint64 waitsMs(const GroupWaiting& waiting);
    /** A row of a group a member's serve stored here (version 2.1). */
    struct Served
    {
        QByteArray key;
        QString serverKey;
        qint64 storedMs = 0;
    };
    /** group chat -> the rows serves stored in the last minute, oldest first. */
    QHash<QString, QList<Served>> servedRows;
    /** Whether a relayed end from senderKey that came at arrivedMs may name the row key of chat:
     * only when that member's serve stored it, within the window; says in the log, naming nothing,
     * what it refuses. */
    bool relayedTaken(const QString& chat, const QByteArray& key, const QString& senderKey,
                      const QString& author, qint64 arrivedMs) const;
    /** group chat -> the private texts that came without an anchor, oldest first (rule 3a). */
    QHash<QString, QList<Message>> privateArrivals;
    /** An end of kind 3: the private text of its author it names (section 6, rule 3a). */
    void takePrivateEnd(const QString& chat, const QString& author, const EndPacket& end, bool privately,
                        bool firstHand);
    /** The end of a group that waits for message, taken out of the list; null for none. */
    bool takeGroupWaiting(const Message& message, GroupWaiting* found);
    void storedInGroup(const Message& message);
    QTimer sweeper;
    qint64 plannedAt = 0;
    /** Held while timers and endsByEntry change, and while endBefore reads them. */
    mutable QMutex lock;
};

} // namespace AutoDelete
} // namespace Air
