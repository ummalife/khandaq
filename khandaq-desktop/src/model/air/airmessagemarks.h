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
#include <QMap>
#include <QString>
#include <QStringList>
#include <QVector>

#include <cstddef>
#include <cstdint>

namespace Air {

/**
 * An edit, a deletion or a reaction (redesign stage 3, item 10), as Android sends them: the
 * lossless packets 186, 187 and 188 between two people and the NGC custom packets 0x41, 0x42 and
 * 0x43 in a group, byte for byte as khandaq-android-trifa HelperMessageEdit, HelperMessageDelete
 * and HelperMessageReaction build them (MessagePacketFormatTest). KHANDAQ (0.2.63): reactions are
 * sent from here too (friendReactionPacket, groupReactionPacket). KHANDAQ (28.11.2026): and edits
 * (friendEditPacket, groupEditPacket). KHANDAQ (wave 1, 30.11.2026): and deletions
 * (friendDeletePacket, groupDeletePacket).
 */
struct MessageEffect
{
    enum class Kind
    {
        Edit,
        Delete,
        Reaction,
    };
    /** What the packet points at. */
    enum class Anchor
    {
        Text,
        File,
    };

    Kind kind = Kind::Edit;
    Anchor anchor = Anchor::Text;
    /**
     * The message it points at. Between two people: the 32-byte msgV3 hash of a text, or the Tox
     * file id of a file. In a group: the 4-byte id toxcore gave a text, big-endian, or the 32-byte
     * id of a file.
     */
    QByteArray anchorId;
    /**
     * A reaction in a group names the 32-byte key of who wrote the message; empty otherwise.
     * KHANDAQ (0.2.63): empty too for a file named by 32 zero bytes, as iOS sends it: a file is
     * known by its 32-byte id alone.
     */
    QByteArray author;
    /** When it was done, by the sender's clock, in seconds since 1970. */
    quint32 time = 0;
    /** The new words of an edit. */
    QString text;
    /** The emoji of a reaction; a removal only informs (Android sends "*"). */
    QString emoji;
    /** A reaction added, or taken back. */
    bool add = false;
};

/**
 * Reads a friend's lossless packet 186, 187 or 188 of version 1. False, and nothing read, for any
 * other id, version, length or kind of anchor, and for an edit without words or a reaction whose
 * emoji is no emoji.
 */
bool readFriendPacket(const QByteArray& packet, MessageEffect* effect);
/** Reads a group's custom packet 0x41, 0x42 or 0x43 of version 1, by the same rules. */
bool readGroupPacket(const QByteArray& packet, MessageEffect* effect);
/** Whether a friend's lossless packet carries the id of an edit, a deletion or a reaction. */
bool isFriendMarkPacket(const uint8_t* data, size_t length);
/** Whether a group's custom packet carries the NGC header of an edit, a deletion or a reaction. */
bool isGroupMarkPacket(const uint8_t* data, size_t length);
/** The id toxcore gave a group message as the packets of the group carry it: 4 bytes, big-endian. */
QByteArray groupWireId(quint32 messageId);

/**
 * KHANDAQ (28.11.2026): the most bytes of UTF-8 the words of an edit carry (MAX_EDIT_TEXT_BYTES on
 * Android, kOCTMaxEditTextBytes on iOS), the markup of a reply or of mentions before them included.
 * The head of a reply a file was sent as is held to it too.
 */
constexpr int editTextLimitBytes = 1300;
/** KHANDAQ (28.11.2026): how long after it was sent a message may still be edited: 48 hours. */
constexpr qint64 editWindowMs = 48LL * 60 * 60 * 1000;
/**
 * KHANDAQ (28.11.2026, review): how long an edit that toxcore refused while the person is online
 * waits to go again: editRetryBaseMs, a fifth more or less by uniform, from 0 to 1, so that the
 * edits of many chats do not all go again at once.
 */
constexpr int editRetryBaseMs = 30000;
int editRetryMs(double uniform);
/**
 * KHANDAQ (28.11.2026): our edit of a text between two people, packet 186 byte for byte as
 * HelperMessageEdit.buildFriendEditPacket builds it and readFriendPacket reads it: 186, 'K', 'Q',
 * the version, the 32-byte msgV3 id of the text, the time of the edit (seconds since 1970,
 * big-endian), then the whole new text. Empty when the id is not 32 bytes, or the text is blank or
 * longer than editTextLimitBytes.
 */
QByteArray friendEditPacket(const QByteArray& msgV3Id, quint32 time, const QString& text);
/**
 * KHANDAQ (28.11.2026): the same in a group, packet 0x41 to every member
 * (HelperMessageEdit.buildGroupEditPacket): the NGC header, the 4-byte id toxcore gave the text
 * (groupWireId), the time, then the text. Empty for an id of another length or of zeros (a message
 * still on its way), and for a text readGroupPacket would drop.
 */
QByteArray groupEditPacket(const QByteArray& messageId, quint32 time, const QString& text);

/**
 * KHANDAQ (wave 1, 30.11.2026): our deletion for everyone of a message between two people (spec
 * wave 1 B, item 9), packet 187 byte for byte as HelperMessageDelete.buildFriendDeletePacket and
 * buildFriendDeleteFilePacket build it and readFriendPacket reads it: 187, 'K', 'Q', the version,
 * for a file the anchor type 2, the 32-byte msgV3 id of the text or the Tox file id of the file,
 * then the time (seconds since 1970, big-endian). Empty when the id is not 32 bytes.
 */
QByteArray friendDeletePacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                              quint32 time);
/**
 * KHANDAQ (wave 1, 30.11.2026): the same in a group, packet 0x42 to every member
 * (HelperMessageDelete.buildGroupDeletePacket and buildGroupDeleteFilePacket): the NGC header, for
 * a file the anchor type 2 and its 32-byte id, for a text the 4-byte id toxcore gave it
 * (groupWireId), then the time. Empty for other lengths and for a text id 0 (still on its way).
 */
QByteArray groupDeletePacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                             quint32 time);

/**
 * KHANDAQ (28.11.2026): a file sent as a reply (SPEC 28.11, item 2, protocol v1). Between two
 * people the lossless packet 191: 191, 'K', 'Q', the version, the anchor type 2 (a file), the Tox
 * file id (32 bytes), the time (4 bytes, big-endian, seconds since 1970, which only informs), then
 * the head of the reply as a text reply carries it (Air::replyHead, no words of its own), 1 to
 * editTextLimitBytes bytes of UTF-8. In a group the NGC custom packet 0x45 with the same fields
 * after the NGC header; the file id is the msg id of the file's 0x11 or 0x12.
 */
struct FileReply
{
    QByteArray fileId;
    quint32 time = 0;
    /** The head of the reply: "[KQ|id|TAIL|time|name]", the quote and "[KQ/end]" on lines of their own. */
    QString head;
};
/** The packet 191 of a file reply; empty for an id that is not 32 bytes or no head of a reply alone. */
QByteArray friendFileReplyPacket(const FileReply& reply);
/** The packet 0x45 of a file reply in a group, by the same rules. */
QByteArray groupFileReplyPacket(const FileReply& reply);
/**
 * Reads a packet 191 of version 1. False, and nothing read, for another id, version, anchor type
 * or length, and for a head that does not read as a reply or carries anything after its footer
 * and line feed (isFileReplyHead).
 */
bool readFriendFileReplyPacket(const QByteArray& packet, FileReply* reply);
/** Reads a group's packet 0x45 of version 1, by the same rules. */
bool readGroupFileReplyPacket(const QByteArray& packet, FileReply* reply);
/** Whether a friend's lossless packet has the id of a file reply, whatever its shape. */
bool isFriendFileReplyPacket(const uint8_t* data, size_t length);
/** Whether a group's custom packet has the NGC header of a file reply, whatever follows it. */
bool isGroupFileReplyPacket(const uint8_t* data, size_t length);
/**
 * Whether head is the head of a reply and nothing else (Air::replyHeadLength), as a file's reply
 * carries it: no words of its own after it, and 1 to editTextLimitBytes bytes. KHANDAQ (28.11.2026,
 * review, SPEC 28.11 item 2): it ends exactly with "[KQ/end]" and a line feed, as Air::replyHead
 * writes it; one without them, with "\r\n", a space or a line after them is none.
 */
bool isFileReplyHead(const QString& head);

/**
 * KHANDAQ (28.11.2026): the replies of files that came before the files' entries (SPEC 28.11,
 * item 2): each waits up to keepMs, by who sent the file and its id, and at most limit of them
 * wait; a newer one takes the place of the oldest.
 */
class FileReplyWaits
{
public:
    static constexpr qint64 keepMs = 2 * 60 * 1000;
    static constexpr int limit = 64;

    /** Keeps the head of a reply for the file of sender with fileId, from nowMs (monotonic). */
    void keep(const QByteArray& sender, const QByteArray& fileId, const QString& head, qint64 nowMs);
    /** The head that waits for that file, taken out of the waits; empty when none waits any more. */
    QString take(const QByteArray& sender, const QByteArray& fileId, qint64 nowMs);
    /** How many wait at nowMs. */
    int size(qint64 nowMs);

private:
    struct Wait
    {
        QByteArray sender;
        QByteArray fileId;
        QString head;
        qint64 since = 0;
    };
    void prune(qint64 nowMs);

    QVector<Wait> waits;
};

/**
 * KHANDAQ (0.2.63): the emoji a message or a file is reacted with from the menu, in the order and
 * the bytes of the phones (HelperMessageReaction.QUICK_REACTIONS, BubbleView): the heart keeps its
 * variation selector U+FE0F.
 */
QStringList quickReactions();
/**
 * KHANDAQ (task 19C, SET-03): the quick reactions without the faces (laughing, surprised, crying)
 * while Hide emoji of living beings is on, as on the phones; the heart, the hands and the fire
 * stay (the lead, 04.12.2026).
 */
QStringList quickReactions(bool hideLivingBeings);
/**
 * KHANDAQ (MSG-07): the most a reaction packet carries of an emoji, in UTF-8; a packet with a longer
 * one is neither sent nor read (MSG-45, docs/QUICK-REACTION.md section 11).
 */
constexpr int maxEmojiBytes = 16;
/** KHANDAQ (task 19C, SET-03): one of the faces of quickReactions, which the switch takes away. */
bool isLivingQuickReaction(const QString& emoji);
/**
 * KHANDAQ (0.2.63): who our own reaction is kept under in EntryMarks, the marker the phones keep
 * theirs under. Nobody else's key gives it (LocalStore::hashedKey is hexadecimal).
 */
QString ownReactionActor();
/**
 * KHANDAQ (0.2.63): our reaction to a message or a file of a conversation between two people,
 * packet 188 as HelperMessageReaction builds it. It carries the state, not the change: the emoji
 * we chose (add), or that we chose none any more (add false, sent with "*" as its emoji).
 * anchorId: the 32-byte msgV3 id of a text, or the Tox file id of a file; time: now, in seconds
 * since 1970, which only informs. Empty when the id is not 32 bytes, or an emoji added is one
 * readFriendPacket would drop.
 */
QByteArray friendReactionPacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                                quint32 time, const QString& emoji, bool add);
/**
 * KHANDAQ (0.2.63): the same in a group, packet 0x43 to every member. anchorId: the 4-byte id
 * toxcore gave a text (groupWireId), or the 32-byte id of a file; author: the 32-byte key in the
 * group of who wrote it, ours for one of ours. Empty for other lengths, a text id 0 (a message
 * still on its way), an author of zeros, or an emoji added that readGroupPacket would drop.
 */
QByteArray groupReactionPacket(MessageEffect::Anchor anchor, const QByteArray& anchorId,
                               const QByteArray& author, quint32 time, const QString& emoji,
                               bool add);
/**
 * KHANDAQ (01.12.2026): the time our next reaction on a message of a group goes with, in seconds
 * since 1970: now, or a second after the one our reaction before it on that message went with
 * (sentBefore) when that is not older than now. The members keep the newest reaction of each
 * member by it (EntryMarks::reactAt), and two of ours in one second would be one to them.
 */
quint32 nextReactionTime(quint32 sentBefore, quint32 now);

/**
 * KHANDAQ (0.2.57): a read receipt between two people, the friend's lossless packet 189 of
 * version 1, byte for byte as Android and iOS build it (read receipts, protocol v1): exactly 41
 * bytes, 189, 'K', 'Q', the version, the anchor type (1 a text by its msgV3 id, 2 a file by its Tox
 * file id), the 32-byte id, then the time the reader saw it, by their clock, in seconds since
 * 1970, big-endian. It says "I have seen every message and file you sent me, up to and including
 * this one". The time only informs.
 */
struct SeenReceipt
{
    MessageEffect::Anchor anchor = MessageEffect::Anchor::Text;
    QByteArray anchorId;
    quint32 time = 0;
};

/** The packet of a receipt; empty when the id is not 32 bytes. */
QByteArray seenPacket(const SeenReceipt& receipt);
/**
 * Reads a packet 189. False, and nothing read, for any other length, id, magic, version or anchor
 * type.
 */
bool readSeenPacket(const QByteArray& packet, SeenReceipt* receipt);
/** Whether a friend's lossless packet has the id of a read receipt, whatever its shape. */
bool isSeenPacket(const uint8_t* data, size_t length);

/**
 * KHANDAQ (0.2.57): a message between two people that a read receipt can name, a text by its msgV3
 * id or a file by its Tox file id, with the time it has in the conversation, by our clock, in
 * milliseconds since 1970.
 */
struct SeenAnchor
{
    MessageEffect::Anchor anchor = MessageEffect::Anchor::Text;
    QByteArray id;
    qint64 timeMs = 0;

    bool isEmpty() const
    {
        return id.isEmpty();
    }
};

/** One emoji on a message and who chose it. */
struct Reaction
{
    QString emoji;
    /** Who chose it, by LocalStore::hashedKey of their key, in the order they came. */
    QStringList actors;

    bool operator==(const Reaction& other) const;
};

/**
 * What happened to a message after it came: an edit by its author and the reactions on it. One
 * reaction per person, as on Android: a new one takes the place of the old, a removal takes it back.
 */
struct EntryMarks
{
    /** As HelperMessageReaction caps a row, so that nobody can balloon it. */
    static constexpr int maxEmoji = 12;
    static constexpr int maxActors = 128;

    /** KHANDAQ (01.12.2026): the most reaction times kept (reactedAt), as many as actors. */
    static constexpr int maxReactionTimes = maxEmoji * maxActors;

    bool edited = false;
    /** When the author last changed it, by their clock, in seconds since 1970. */
    quint32 editedAt = 0;
    QVector<Reaction> reactions;
    /**
     * KHANDAQ (01.12.2026): the time of the newest reaction (packet 0x43) each member of a group
     * sent on it, by their clock, in seconds since 1970, under the key their reaction is kept
     * under; kept after they took it back too (reactAt). At most maxReactionTimes.
     */
    QMap<QString, quint32> reactedAt;

    bool isEmpty() const;
    bool operator==(const EntryMarks& other) const;
    bool operator!=(const EntryMarks& other) const;
    /** Applies one reaction of actor; returns whether anything changed. */
    bool react(const QString& actor, const QString& emoji, bool add);
    /**
     * KHANDAQ (01.12.2026): applies the reaction of a member of a group, the state its packet
     * carries with the time it was sent, by the rule the three clients keep: the newest of each
     * actor wins. One older than the newest kept changes nothing, nor does one of its second with
     * the state the actor has now, a copy that toxcore hands over again included; another state
     * in that second goes as it came (two quick taps of a build before 01.12.2026). A time of 0
     * is none: applied as react does. Returns whether the marks changed, the time kept included.
     */
    bool reactAt(const QString& actor, const QString& emoji, bool add, quint32 time);
    /** KHANDAQ (0.2.63): the emoji actor reacted with; empty for none. */
    QString emojiOf(const QString& actor) const;
    /**
     * Applies an edit of its author made at time; false for one older than the edit shown, or the
     * same edit again.
     */
    bool acceptsEdit(quint32 time, const QString& newText, const QString& shownText) const;
    /** "❤️ 2  👍": each emoji, with its count once more than one person chose it; empty for none. */
    QString reactionsText() const;
};

/**
 * Where an entry's marks are kept between launches: a hash under a hash of its conversation, so a
 * removed contact or a left group takes its marks along (entryKeyPrefix). A text is known by who
 * wrote it and when, to the millisecond, as the history keeps it; a file by its Tox file id.
 */
QString textEntryKey(const QString& chatKey, const QString& authorKey, qint64 timeMs);
QString fileEntryKey(const QString& chatKey, const QByteArray& fileId);
QString entryKeyPrefix(const QString& chatKey);
/**
 * KHANDAQ (28.11.2026, review): where the head of the reply a file was sent as is kept, under its
 * conversation as the marks: by the file's Tox file id and whose file it is, the key of the
 * contact or the member who sent it, empty for a file of ours. A file of someone else that comes
 * with the id of ours, or of another member's, keeps a reply of its own and takes none of theirs.
 */
QString fileReplyKey(const QString& chatKey, const QByteArray& fileId, const QString& authorKey);

/**
 * A private message of a group that its feed shows among the others, to its sender and to its
 * recipient alone (DESIGN-group-contacts-private-mentions.md, part 2): the member it went to or
 * came from. Kept on this device under the entry's textEntryKey, never in the words, so that no
 * member can make a message to the group look private.
 */
struct PrivateEntry
{
    /** The member's key in the group, 64 hexadecimal characters in upper case. */
    QString peerKey;
    /** Their name in the group when it was written: the member may have left since. */
    QString peerName;
    /** We wrote it to them; otherwise it came from them. */
    bool ours = false;

    bool isNull() const;
    bool operator==(const PrivateEntry& other) const;
};

/**
 * KHANDAQ (30.11.2026): the members who confirmed a text of ours in a group (delivery receipts),
 * by LocalStore::hashedKey of their keys, are counted up to so many: one gives it its two checks,
 * and the phones keep as many (Android's three syncer keys, iOS's confirmations).
 */
constexpr int groupConfirmersKept = 3;
/**
 * Counts member among confirmers: false, and nothing counted, for no member, one counted already,
 * or confirmers full (groupConfirmersKept).
 */
bool countConfirmer(QStringList* confirmers, const QString& member);

/**
 * Keeps, between launches, what the history of a conversation has no place for: the marks of its
 * entries and the ids a group gave its messages, both under the keys above, and the names of the
 * members a group listed (knownMemberName).
 */
class EntryMarksStore
{
public:
    virtual ~EntryMarksStore();
    /** The marks kept under key; empty marks when none are. */
    virtual EntryMarks entryMarks(const QString& key) const = 0;
    /** Keeps marks under key; empty marks forget it. */
    virtual void setEntryMarks(const QString& key, const EntryMarks& marks) = 0;
    /** The id a group gave the message kept under key (groupWireId); empty when none is kept. */
    virtual QByteArray wireId(const QString& key) const = 0;
    /** Keeps the id a group gave a message; an empty id forgets it. */
    virtual void setWireId(const QString& key, const QByteArray& wireId) = 0;
    /**
     * KHANDAQ (0.2.63): whether the entry kept under key came relayed from the history of its
     * group instead of from its author: nothing vouches for the author it names.
     */
    virtual bool isRelayed(const QString& key) const = 0;
    /** Keeps the mark of an entry that came relayed. */
    virtual void markRelayed(const QString& key) = 0;
    /** The private message of a group kept under key; a null one for any other entry. */
    virtual PrivateEntry privateEntry(const QString& key) const = 0;
    /** Keeps the mark of a private message that a group's feed shows. */
    virtual void markPrivateEntry(const QString& key, const PrivateEntry& entry) = 0;
    /**
     * KHANDAQ (28.11.2026): the head of the reply the file kept under key (fileReplyKey) was sent
     * as (FileReply); empty when it was sent as no reply.
     */
    virtual QString fileReply(const QString& key) const = 0;
    /** Keeps the head of the reply a file was sent as; an empty head forgets it. */
    virtual void setFileReply(const QString& key, const QString& head) = 0;
    /**
     * KHANDAQ (inbox #76, 29.11.2026): the name the member of memberKey gave themselves when the
     * group of groupKey (its persistent id as text) listed them last (LocalStore::knownMembers):
     * what their entries show while toxcore does not list them. Empty when no such member is
     * known there, or they gave none.
     */
    virtual QString knownMemberName(const QString& groupKey, const QString& memberKey) const = 0;
    /**
     * KHANDAQ (30.11.2026): the members who confirmed the text of ours kept under key
     * (countConfirmer), in the order they did; empty when none did, or it is not kept.
     */
    virtual QStringList confirmers(const QString& key) const = 0;
    /** Keeps who confirmed a text of ours; none forgets it. */
    virtual void setConfirmers(const QString& key, const QStringList& members) = 0;
};

/**
 * KHANDAQ (28.11.2026, review): the head of the reply the file was sent as, kept under its
 * fileReplyKey; when none is, the one kept under its fileEntryKey, where the first builds of
 * 28.11.2026 kept the reply of every file of that id.
 */
QString keptFileReply(const EntryMarksStore& store, const QString& chatKey,
                      const QByteArray& fileId, const QString& authorKey);

} // namespace Air
