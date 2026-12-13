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

    struct Hooks
    {
        /** Sends a friend custom lossless packet to the person; false when toxcore refused it. */
        std::function<bool(const QString& chat, const QByteArray& packet)> send;
        /** The message of the person named so on the wire, here; false when there is none yet. */
        std::function<bool(const QString& chat, int kind, const QByteArray& anchor, Message& found)> find;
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
    QTimer sweeper;
    qint64 plannedAt = 0;
    /** Held while timers and endsByEntry change, and while endBefore reads them. */
    mutable QMutex lock;
};

} // namespace AutoDelete
} // namespace Air
