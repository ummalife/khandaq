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

#include "src/model/air/airgroupmoderation.h"

#include <QByteArray>
#include <QMap>
#include <QPair>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QtGlobal>

namespace Air {

/**
 * KHANDAQ (GRP-16, 28.12.2026): the topics inside a group, one contract for every Khandaq client
 * (docs/DESIGN-group-topics.md section 12; its cases, tools/topics/topic_vectors.json, are run by
 * test_airgrouptopics). A port of Android's ForumTopicRules and ForumTopicListRules.
 *
 * Pure: the block that every message of a topic opens with (12.2), the event that opens, renames,
 * closes or reopens one (12.3), the topic that the id of a file carries (12.4), a topic held and
 * which of two parts is newer (12.5), the packet 02 71 and the digest of what is held (12.6), what
 * is taken from whom (rules 9 and 26), what travels at a join, an ask and an answer (12.7), where
 * a message stands (12.8) and the rows of the list (12.9). A text is read by its code points, as
 * the reference reads it. What toxcore, the store and the clock say comes in from the caller.
 */
namespace GroupTopics {

constexpr char blockPrefix[] = "[KQ|t|";
constexpr char eventPrefix[] = "[KQ|tc|";
/** A block with its line feed: its prefix, 16 digits, "]" and "\n" (rule 1). */
constexpr int blockBytes = 24;
/** The digits of a topic id in a text: 16 of 0 to 9 and a to f, not all 0. */
constexpr int idDigits = 16;
constexpr int idBytes = 8;
constexpr int keyBytes = 32;
constexpr int titleMaxBytes = 128;
constexpr int iconMaxBytes = 64;
constexpr int atMaxDigits = 20;
/** The code points below U+0080 that an icon may hold, as a keycap does. */
constexpr char iconAscii[] = "#*0123456789";

/** Where a message that names no topic stands. */
constexpr char general[] = "general";
/** Where a private message stands (rule 33): in no topic, nor in General. */
constexpr char none[] = "none";

/** The languages of the sentence of an event (rule 6); a writer in another writes English. */
constexpr int wireLanguageCount = 4;
constexpr const char* wireLanguages[wireLanguageCount] = {"en", "ru", "ar", "zh"};

/** The tag of a file alone in a topic (rule 12): "KQT" and version 1. */
constexpr quint8 topicTag[] = {0x4B, 0x51, 0x54, 0x01};
constexpr int topicTagSize = 4;
constexpr int fileIdBytes = 32;
/** Rule 13: the bit of the flags that says a tag carries a topic, and where its id stands. */
constexpr quint8 albumTopicBit = 0x04;
constexpr int albumFlagsAt = 15;
constexpr int albumTopicAt = 16;
constexpr quint8 forwardTopicBit = 0x01;
constexpr int forwardFlagsAt = 13;
constexpr int forwardTopicAt = 14;
constexpr quint8 circleTopicBit = 0x02;
constexpr int circleFlagsAt = 10;
constexpr int circleTopicAt = 20;

/** The packet 02 71 (12.6), its head the magic of GroupModeration, the version and the id. */
constexpr quint8 version = 0x02;
constexpr quint8 pktTopics = 0x71;
constexpr int headSize = 8;
constexpr quint8 kindState = 0x01;
constexpr quint8 kindAsk = 0x02;
constexpr quint8 kindTopic = 0x03;
constexpr int stateSize = 43;
constexpr int topicFixedSize = 77;
constexpr int offsetIconLength = 66;
/** Bit 0 of the flags of a topic: the last of an answer or a list (rule 23). */
constexpr quint8 flagLast = 0x01;
/** The 11 ASCII bytes the digest starts with (rule 25). */
constexpr char digestLabel[] = "KQ topics 1";
constexpr int digestLabelSize = 11;

/** A device holds at most so many topics of a group (rule 19). */
constexpr int limitTopics = 100;
/** An event or a topic whose time is further ahead of our clock than this is dropped. */
constexpr quint64 clockSlackSeconds = 300;
/** What goes to a peer that joins goes so long after the join, and up to so much more. */
constexpr qint64 joinDelaySeconds = 5;
constexpr qint64 joinJitterSeconds = 6;
/** An ask waits so long for its last packet, and a joiner asks so many times at most. */
constexpr qint64 askWaitSeconds = 10;
constexpr int asksPerJoin = 3;
/** A manager answers one ask of a peer in any 60 s, and so many of a group (rule 31). */
constexpr qint64 answerPeerSeconds = 60;
constexpr int answersPerMinute = 10;

/** What an event does to its topic (rule 6). */
enum class Op
{
    New,
    Edit,
    Close,
    Open,
};

/** What an offer, an event or a packet comes to, as the vectors name it (outcomeName). */
enum class Outcome
{
    Taken,
    Unchanged,
    Limit,
    Dropped,
    NotEvent,
};

/**
 * The first check that fails, as the vectors name it (reasonName): of a block, an event, a record,
 * a packet, or what is taken.
 */
enum class Reason
{
    None,
    Prefix,
    Length,
    Hex,
    Zero,
    End,
    Fields,
    Id,
    Op,
    At,
    Icon,
    Title,
    Opened,
    Named,
    State,
    Empty,
    NotThisPacket,
    Kind,
    IconLength,
    TitleLength,
    Private,
    Edit,
    Confirmed,
    Role,
    Future,
};

/** What goes to a peer that joins (rule 29), as the vectors name it (atJoinName). */
enum class AtJoin
{
    Nothing,
    State,
    List,
};

/** The kinds of a message of a group as rule 33 tells them apart. */
enum class MessageKind
{
    Text,
    File,
    /** The caption of a photo or an album. */
    Caption,
    /** The line of a forwarded file. */
    ForwardLine,
    Edit,
    Reaction,
    Deletion,
};

/** The names of the vectors; empty for None. */
QString opName(Op op);
QString outcomeName(Outcome outcome);
QString reasonName(Reason reason);
QString atJoinName(AtJoin what);
/** An op by its name: new, edit, close or open; false for any other. */
bool readOp(const QString& name, Op* op);
/** Whether an op names a topic: new and edit carry its icon and its title. */
bool names(Op op);

/** What a text says of its block (rule 4). */
struct BlockRead
{
    /** The topic, 16 small hex digits; empty when the text opens with no block. */
    QString topic;
    /** Why it opens with none (prefix, length, hex, zero); None when it does. */
    Reason reason = Reason::None;
    /** What follows the block and the line feed right after it; the text whole without one. */
    QString rest;
};

/**
 * Rule 4: a text is of a topic when it starts with "[KQ|t|", then exactly 16 code points of 0 to
 * 9 and a to f, not all 0, then "]". Anything else is no block, and the text is read whole.
 */
BlockRead readBlock(const QString& text);
/** The text without its block, as every reader reads it; the text as it is with none (rule 4). */
QString withoutBlock(const QString& text);
/** Rule 1: the block of topic, its line feed, then the text as it is written without one. */
QString writeBlock(const QString& topic, const QString& text);
/** A topic id as a text writes it: 16 small hex digits, not all 0. */
bool isTopicId(const QString& id);

/** What an event says (rule 6). */
struct Event
{
    QString topic;
    Op op = Op::New;
    /** When it was made, Unix seconds, unsigned. */
    quint64 at = 0;
    /** The icon, empty for none; always empty for close and open. */
    QString icon;
    /** The title of new and edit; null for close and open. */
    QString title;
};

/** A text read as an event: the event, or why it is none. */
struct EventRead
{
    /** The event; its topic is empty when the text is none. */
    Event event;
    /** Why it is none (prefix, end, fields, id, op, at, icon, title); None for an event. */
    Reason reason = Reason::None;

    bool isEvent() const;
};

/**
 * Rule 7: a text is an event when it starts with "[KQ|tc|" and what stands between its "[KQ|" and
 * its first "]" is 6 fields split by "|", each as rule 6 says. What follows the "]" is not read,
 * and a text that opens with a block is never one.
 */
EventRead readEvent(const QString& text);
/** A language of the sentence: the writer's when it is one of wireLanguages, else "en". */
QString wireLanguage(const QString& language);
/**
 * Rule 6: the sentence of an event for an older client, in the writer's language (wireLanguage):
 * the line of section 7 for its op with title, or the words for a topic with no title when title
 * is null, "[KQ/end]" taken out of the title until none is left.
 */
QString sentence(Op op, const QString& title, const QString& language);
/**
 * Rule 6: an event, its line feed and its sentence. Close and open carry no icon and no title;
 * their sentence holds heldTitle, the title this device holds (null for none). Empty for a topic
 * that is no topic id, and for a new or an edit whose icon or title rule 6 does not take.
 */
QString writeEvent(const QString& topic, Op op, quint64 at, const QString& icon,
                   const QString& title, const QString& language, const QString& heldTitle);
/**
 * An icon as a text holds it: empty, or at most 64 bytes in UTF-8 of code points that are no
 * control character and no U+FFFD, one of them at least U+0080, each one below U+0080 one of # *
 * 0 to 9 (a keycap). Half of a pair of UTF-16 units is no code point: no icon.
 */
bool iconOk(const QString& icon);
/** A title's bytes as a title: 1 to 128 bytes of valid UTF-8, no control character; else null. */
QString titleOf(const QByteArray& raw);
/**
 * UTF-8 as Unicode says it is well formed (its table 3-7), as the reference's decoder takes it: no
 * overlong form, no surrogate, nothing past U+10FFFF, no sequence cut short.
 */
bool validUtf8(const QByteArray& bytes);

/**
 * A topic held (rule 16): three parts, each unknown while its time is 0. The times are Unix
 * seconds, unsigned. The icon and the title are their UTF-8 bytes, both empty while the name is
 * unknown, the icon empty for none too. A part unknown holds nothing else: the opener all zero,
 * the state open. topicOf keeps it so.
 */
struct Topic
{
    quint64 openedAt = 0;
    /** The key in the group of whoever opened it, 32 bytes. */
    QByteArray opener = QByteArray(keyBytes, '\0');
    quint64 namedAt = 0;
    QByteArray icon;
    QByteArray title;
    quint64 stateAt = 0;
    bool closed = false;

    bool opened() const;
    bool named() const;
    bool stated() const;
    bool operator==(const Topic& other) const;
    bool operator!=(const Topic& other) const;
};

/**
 * A topic of these parts, a part unknown holding nothing else: an opener that is not 32 bytes is
 * none, as is the opener, the icon, the title or closed of a part whose time is 0.
 */
Topic topicOf(quint64 openedAt, const QByteArray& opener, quint64 namedAt, const QByteArray& icon,
              const QByteArray& title, quint64 stateAt, bool closed);

/** What a device holds for one group: each topic by its id. */
using Held = QMap<QString, Topic>;

/**
 * Rule 17: what an event sets, with its at and its author's key: new all three parts (opened by
 * its author, named, open), edit the name, close and open the state.
 */
Topic ofEvent(const Event& event, const QByteArray& author);
/**
 * Rule 18: part by part, a part known beats one unknown; the smaller openedAt, of two equal the
 * smaller key; the greater namedAt, of two equal the greater bytes of icon length, icon, title
 * length and title; the greater stateAt, of two equal closed. Times compare unsigned.
 */
Topic merge(const Topic& held, const Topic& came);

/** What an offer of a topic came to, and the topic that went for it, if one did. */
struct Offer
{
    Outcome outcome = Outcome::Dropped;
    /** The id of the topic that went past the limit; empty for none. */
    QString gone;
};

/**
 * Rules 18 and 19: came merged into what held holds for id. When a topic new here makes 101, the
 * one with the greatest openedAt goes, an unknown one counted above any, of two equal the greater
 * id; when that is the one just offered, it is not taken. held changes as the outcome says.
 */
Offer offer(Held* held, const QString& id, const Topic& came);
/**
 * Rule 20: the at of an event that this device writes: now for new; else max(now, held + 1), held
 * being the time of the part that the event sets as this device holds it, 0 when unknown.
 */
quint64 writeAt(Op op, const Topic& held, quint64 nowS);

/** Rule 23: a topic's record, its bytes from id to closed, a part unknown written as zeros. */
QByteArray record(const QString& id, const Topic& topic);

/** A record read, with its id and its topic, or why it does not read. */
struct RecordRead
{
    /** Empty when it does not read. */
    QString id;
    Topic topic;
    /** Why it does not read (id, opened, named, state, empty); None when it does. */
    Reason reason = Reason::None;

    bool reads() const;
};

/** Rule 24: a record whose lengths were checked: its icon and title lengths fit what follows. */
RecordRead readRecord(const QByteArray& data, int from);
/** Whether a group's custom packet is a 02 71, whatever its length past its head. */
bool isOurs(const QByteArray& data);

/** A 02 71 read: its kind with what it carries, or why it is dropped. */
struct PacketRead
{
    /** kindState, kindAsk or kindTopic; 0 when it does not read. */
    quint8 kind = 0;
    int count = 0;
    QByteArray digest;
    bool last = false;
    QString id;
    Topic topic;
    /**
     * Why it is dropped (notThisPacket, length, kind, iconLength, titleLength or what its record
     * says); None when it reads.
     */
    Reason reason = Reason::None;

    bool reads() const;
};

/** Rules 22 to 24: a packet as it reads, in the order of its checks. */
PacketRead readPacket(const QByteArray& data);
/** Rule 22: a state (a manager's) or an ask (a member's), with the count and the digest held. */
QByteArray statePacket(quint8 kind, int count, const QByteArray& digest);
/** Rule 23: one topic held, last for the last of an answer or a list. */
QByteArray topicPacket(bool last, const QString& id, const Topic& topic);
/** Rule 31: every topic held, in ascending order of their ids, one a packet, the last flagged. */
QVector<QByteArray> answerPackets(const Held& held);
/** Rule 25: the 11 bytes of its label, then each record held in ascending order of their ids. */
QByteArray preimage(const Held& held);
/** Rule 25: SHA-256 of the preimage. */
QByteArray digest(const Held& held);

/** Whether an event or a packet is taken, and if not, why, as the vectors name it. */
struct Taking
{
    Outcome outcome = Outcome::Dropped;
    /** Why not: the event's own reason for NotEvent, the packet's when it does not read. */
    Reason reason = Reason::None;
    /** The reason is why the packet does not read. */
    bool reads = false;

    bool taken() const;
    /** The reason as the vectors name it: "reads:" and the packet's for one that does not read. */
    QString reasonText() const;
};

/**
 * Rule 9, in its order: it reads (rule 7) and is a message of the group; it is the first text of
 * its message, never an edit's; live, its sender's role now; from the history, a row that names
 * its author (authorNamed), whose role now is a manager's, which needs the author online; its at
 * at most now + 300, compared unsigned. A role not known (the author not online) is no manager's.
 */
Taking takeEvent(const EventRead& read, bool privateMessage, bool edit, bool history,
                 bool authorNamed, GroupModeration::Role role, quint64 nowS);
/**
 * Rule 26, for a state or a topic: only from a founder or a moderator as toxcore gives the sender
 * now; one that reads; a topic each of whose times is at most now + 300, compared unsigned.
 */
Taking takePacket(const PacketRead& read, GroupModeration::Role role, quint64 nowS);

/** Rules 29, 31 and 41: whether this device sends a state or topics of a group at all. */
bool sends(GroupModeration::Role ourRole, int held, bool community);
/**
 * Rule 29: what a manager that holds topics sends to a peer that joins: every topic to an
 * observer, which cannot ask, the state to anyone else; nothing from a member, from one that
 * holds none, or from the founder of Khandaq Community (rule 41).
 */
AtJoin atJoin(GroupModeration::Role ourRole, int held, GroupModeration::Role peerRole, bool community);
/** The wait before what goes to a peer that joins (rule 29): 5 s and jitterMs of 0 to 6 s. */
qint64 joinDelayMs(qint64 jitterMs);

/**
 * Rule 30: the asks of a joiner for one join of its own. A manager's state that differs from what
 * it holds is asked about, one ask at a time, in the order the states came, each compared with
 * what it holds when its turn comes, at most 3 for the join. One instance a group, on one thread.
 */
class Asking
{
public:
    /**
     * A state from manager (its role as toxcore gave it with the state) whose count and digest are
     * theirs, ours what this device holds: whom to ask now, or empty. While an ask waits, the
     * state waits its turn.
     */
    QString state(const QString& manager, GroupModeration::Role role, const QString& theirs,
                  const QString& ours);
    /** The ask waiting ended, answered or not: whom to ask next, with ours held now, or empty. */
    QString settled(const QString& ours);
    /** The manager whose answer is awaited, or empty. */
    QString asked() const;

private:
    QString next(const QString& manager, const QString& theirs, const QString& ours);

    QVector<QPair<QString, QString>> waiting;
    QString askedNow;
    int asks = 0;
};

/**
 * Rule 31: the asks of a group that a manager answers: at most one of a peer in any 60 s and 10 of
 * the group in any 60 s; an ask past these is dropped, and only an ask answered counts. One
 * instance a group, on one thread; the seconds of a clock that does not go back.
 */
class AnswerPace
{
public:
    bool answers(const QString& peer, qint64 nowS);

private:
    QVector<QPair<QString, qint64>> answered;
};

/**
 * Rule 31: whether an ask is answered: by a manager that sends at all (rule 29), not one whose
 * count and digest are its own (same), within the pace.
 */
bool answersAsk(GroupModeration::Role ourRole, int held, bool community, bool same,
                AnswerPace* pace, const QString& peer, qint64 nowS);

/**
 * Rule 14: the topic that a file of a group stands in by its id (32 bytes): in a topic tag ("KQT",
 * version 1, the id not all 0), or in a tag that reads as its document says
 * (FileLine::readTag) with the bit of rule 13 set and an id there that is not all 0. Empty for
 * General: any other id, a topic tag of another version too, and every id outside a group.
 */
QString fileTopic(const QByteArray& fileId, bool group);

/** A message of a group as rule 33 reads it. */
struct Message
{
    bool isPrivate = false;
    MessageKind kind = MessageKind::Text;
    /** Its text: a text's, a caption's, a line's. */
    QString text;
    /** A file's id, 32 bytes; a caption's and a line's, that of their file. */
    QByteArray fileId;
    /** An edit, a reaction, a deletion: where the message they name stands; empty for General. */
    QString targetStandsIn;
    /** A reply whose quoted message is here: where that one stands; empty for none here. */
    QString quotedStandsIn;
};

/**
 * Rule 33: where a message of the group stands, by the first of these that applies: none for a
 * private message; an edit, a deletion, a reaction where the message that they name stands; a
 * file in the topic of its id, else in General, and its caption or its line where it stands; an
 * event in the topic that it names; a reply where the message that it quotes stands, when that
 * message is here; a text in the topic of its block, else in General. Returns none, general or
 * the topic id.
 */
QString standsIn(const Message& message);

/**
 * Rule 35: General, then the topics held by the time of their latest message here, newest first,
 * one with none by its openedAt, one with neither last; then the ids of messages here that are
 * not held, by their latest message; of two at one time the smaller id; at most 100 rows of
 * topics. openedAt: the topics held, each with its openedAt in seconds, 0 when unknown. latestMs:
 * the time of the latest message here of each topic id but General's, in ms, as it is shown.
 */
QStringList rows(const QMap<QString, quint64>& openedAt, const QMap<QString, qint64>& latestMs);

} // namespace GroupTopics
} // namespace Air
