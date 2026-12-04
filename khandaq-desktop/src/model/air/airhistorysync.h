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

#include <QByteArray>
#include <QHash>
#include <QList>
#include <QSet>
#include <QString>

#include <cstddef>
#include <cstdint>

namespace Air {

/**
 * KHANDAQ (0.2.63): a text a member relays from the history of a group (history sync), the private
 * NGC custom packet 0x02 of version 1, as Android (HelperGroup) and iOS (OCTNgcGroupHistSync) send
 * it: the magic, 01 02, the id toxcore gave the message (4 bytes, big-endian), the 32-byte key of
 * its author in the group, its time by the author's clock (seconds since 1970, big-endian), a
 * 25-byte name nobody trusts, then the words in UTF-8, 1 to 37000 bytes. The member who relays it
 * is not its author, and nothing proves the author: the key is what that member says (K-01).
 */
struct SyncedText
{
    quint32 messageId = 0;
    QByteArray author;
    quint32 time = 0;
    QString text;
    /**
     * KHANDAQ (inbox #74): the words as the packet carries them, byte for byte: what the ledger of
     * the texts we sent hashed (classifyRelayedText).
     */
    QByteArray words;
};

/** Whether a private packet of a group is a text of its history, version 1, of any length. */
bool isSyncTextPacket(const uint8_t* data, size_t length);
/**
 * Reads a packet 0x02 of version 1. False, and nothing read, for another magic, version, id or
 * length, the message id 0, an author of zeros, or no words. The signed text of version 2 (02 02)
 * is not one. Whose key the author is, and the time, are for the caller (syncTimeAccepted).
 */
bool readSyncText(const QByteArray& packet, SyncedText* text);
/**
 * KHANDAQ (30.11.2026): whether a private packet of a group is a delivery receipt (0x04 of version
 * 1), of any length: a member tells the author of a text that it came.
 */
bool isDeliveryReceiptPacket(const uint8_t* data, size_t length);
/**
 * Reads a delivery receipt as the phones and Core::sendGroupDeliveryReceipt send it: exactly 12
 * bytes, the magic, 01 04, then the id toxcore gave the text, big-endian. False, and nothing
 * read, for another magic, version, packet or length, and for the id 0. Who sent it is for the
 * caller: the key toxcore gives the peer it came from.
 */
bool readDeliveryReceipt(const QByteArray& packet, quint32* messageId);
/**
 * Whether a relayed record of this time may be taken at nowSecs: from 200 minutes before to 5
 * minutes after, as the phones take it, and the files of the history (0x03) here. The members
 * relay the rows of the last 130 minutes only.
 */
bool syncTimeAccepted(quint32 time, qint64 nowSecs);
/** How far back a relayed text is looked for among those kept: the window above, both sides. */
constexpr qint64 syncedTextKnownMs = (200 * 60 + 5 * 60) * 1000LL;
/**
 * The time a relayed text has in the conversation, in milliseconds since 1970: its own to the
 * second, and the last three digits of its id as the milliseconds, so that the parts of a long
 * text sent in one second keep entries of their own (textEntryKey).
 */
qint64 syncedTextTimeMs(const SyncedText& text);

/**
 * KHANDAQ (group notify parity, 2026-11-20): whether a text of another member that a group just
 * showed makes a sound and a notification too, besides counting as unread on the row of the
 * group, as each one does that does not show in front of the person
 * (Widget::newGroupMessageAlert). One relayed from the history of the group never does: it was
 * written while this computer slept or was offline, the testers took such notifications for new
 * messages, and its author is only what the member who relayed it says (K-01). A live one does
 * when it mentions us, or when the group tells of every message (Settings::getGroupAlwaysNotify).
 * A relayed file counts nothing at all (Widget::onGroupFileReceived).
 */
bool groupEntryNotifies(bool relayed, bool mentionsUs, bool alwaysNotify);

/** The request for the history of a group, packet 0x01 of version 1: 8 bytes, nothing after. */
QByteArray historyRequestPacket();
/**
 * KHANDAQ (inbox #137, 04.12.2026): whether a private packet of a group is that request, exactly 8
 * bytes (docs/DESIGN-history-new-members.md rule 37: the desktop answers it now).
 */
bool isHistoryRequestPacket(const uint8_t* data, size_t length);
/** The most bytes of words a text of the history carries (01 02), as readSyncText takes them. */
constexpr int syncTextMaxBytes = 37000;
/**
 * KHANDAQ (inbox #137, 04.12.2026): a text of the history as this device serves it, packet 0x02
 * of version 1, the layout readSyncText reads: the id the group gave it, its author's key in the
 * group, its time (seconds since 1970), the author's name as this device knows it, cut to 25 bytes
 * and padded with zeros, then the words. Empty when the words are empty or over syncTextMaxBytes,
 * the id is 0 or the key is not 32 bytes: such a row is not served. The desktop does not sign:
 * its own texts go as this packet only (rule 37).
 */
QByteArray syncTextPacket(quint32 messageId, const QByteArray& author, quint32 time,
                          const QString& name, const QString& text);
/** The most bytes of a file the history carries whole in one packet (01 03, 0x11). */
constexpr int syncFileMaxBytes = 36701;
/**
 * KHANDAQ (inbox #137, 04.12.2026): a file of the history as this device serves it, packet 0x03 of
 * version 1, as Core reads it: the 32-byte id the file had in the group, its author's key, its time
 * (seconds since 1970), the author's name (25 bytes), the file's name (255 bytes, both cut and
 * padded with zeros), then its bytes, 1 to syncFileMaxBytes. Empty for anything else.
 */
QByteArray syncFilePacket(const QByteArray& fileId, const QByteArray& author, quint32 time,
                          const QString& name, const QString& fileName, const QByteArray& data);

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): whether a relayed record proves who wrote it: only when
 * the member who relayed it is the author it names, as on Android (syncerIsAuthor). toxcore vouches
 * for the member a packet comes from, never for the key a record names. relayer: that member's key
 * in the group, empty when toxcore did not know them.
 */
bool relayProvesAuthor(const QByteArray& relayer, const QByteArray& author);

/**
 * KHANDAQ (K-01, 29.11.2026, inbox #72): what the history keeps of a relayed text whose author
 * nothing proved, in the msgv3_id of its row, which every other text of a group leaves NULL:
 * "K01U" and the id the group gave it (Air::groupWireId), 8 bytes, never the 32 of a msgV3 id.
 * The author's own copy clears it (History::confirmGroupTextAuthor).
 */
QByteArray unconfirmedAuthorStamp(const QByteArray& wireId);
/** Whether a msgv3_id of a group's text is such a stamp; wireId takes the id it keeps. */
bool readUnconfirmedAuthorStamp(const QByteArray& stamp, QByteArray* wireId);

/**
 * The texts of groups seen in this session, live or relayed, by group, author, id and words: a
 * relayed copy of one that came is dropped, and so is a live one after its relayed copy. The
 * words are part of the key, as on the phones, so that a record a member forges with someone
 * else's id takes nothing away from the real one. The newest `limit` are kept.
 *
 * KHANDAQ (K-01, 29.11.2026, inbox #72): each text also keeps whether a copy from its author came,
 * live or relayed by the author (relayProvesAuthor). The first such copy of a text shown under
 * "Author not confirmed" proves it: the entry takes the author's name, and nothing else is shown.
 */
class SyncedTextLedger
{
public:
    static constexpr int limit = 8192;

    /** What a copy of a text is, given the copies seen before it. */
    enum class Copy
    {
        /** The first copy of the text: it is shown. */
        New,
        /** A copy of a text shown already that proves nothing new: it is dropped. */
        Again,
        /** The first copy from its author of a text shown without its author proved. */
        Proves,
    };

    /**
     * Takes a copy of a text: fromAuthor when it came from the author's own peer, live or relayed.
     * The text is seen from now on either way, and proved once a copy from its author came.
     */
    Copy take(const QByteArray& groupChatId, const QByteArray& author, quint32 messageId,
              const QString& text, bool fromAuthor);

private:
    /** By the key of each text: whether a copy from its author came. */
    QHash<QByteArray, bool> proved;
    QList<QByteArray> order;
};

/**
 * KHANDAQ (29.11.2026, P0): the private messages members of groups sent us, by group, author and
 * words. A record of the history carries no private mark, so a client that serves private rows
 * (iOS before 0.2.40 did) relays one as a message of the group; shown so, its Reply and Quote sent
 * the private words to every member. A relayed text that is one of these is dropped
 * (Core::handleSyncedGroupText). The newest `limit` are kept: a relayed text is at most
 * syncedTextKnownMs old (syncTimeAccepted), and that many private messages do not come in that time.
 */
class PrivateTextLedger
{
public:
    static constexpr int limit = 8192;

    /** Keeps a private message the author sent us in that group; nothing for an empty part. */
    void note(const QByteArray& groupChatId, const QByteArray& author, const QString& text);
    /** Whether the author sent us these very words privately in that group. */
    bool knows(const QByteArray& groupChatId, const QByteArray& author, const QString& text) const;

private:
    QSet<QByteArray> keys;
    QList<QByteArray> order;
};

/**
 * How much the relayed texts of one group may bring in one run of the app, as the phones bound it
 * (NgcHistorySyncBudget, OCTNgcGroupHistSync): maxTexts texts and maxBytes bytes of words. A member
 * can make up any number of records within the window of time; past the budget the rest are
 * dropped until the next start. The live texts of the group count for nothing.
 */
class SyncedTextBudget
{
public:
    static constexpr int maxTexts = 5000;
    static constexpr qint64 maxBytes = 8 * 1024 * 1024;

    /** Whether a text of textBytes bytes of UTF-8 still fits; one that fits is counted. */
    bool take(const QByteArray& groupChatId, int textBytes);
    /** How many texts of the group did not fit in this run. */
    int refused(const QByteArray& groupChatId) const;

private:
    struct Spent
    {
        int texts = 0;
        qint64 bytes = 0;
        int refused = 0;
    };
    QHash<QByteArray, Spent> spent;
};

/**
 * When the history of a public group is asked of a member: a moment after they join, or after we
 * do (between minDelayMs and maxDelayMs, so that the members do not all ask at once), and once in
 * gapMs at most for each group and member, the pause the phones keep between two serves.
 */
class HistoryRequestPace
{
public:
    static constexpr int minDelayMs = 1000;
    static constexpr int maxDelayMs = 7000;
    static constexpr qint64 gapMs = 20000;

    /** Whether the member may be asked at nowMs, a steady clock. */
    bool mayAsk(const QByteArray& groupChatId, const QByteArray& peerKey, qint64 nowMs) const;
    /** The member was asked at nowMs. */
    void asked(const QByteArray& groupChatId, const QByteArray& peerKey, qint64 nowMs);

private:
    QHash<QByteArray, qint64> lastAsked;
};

} // namespace Air
