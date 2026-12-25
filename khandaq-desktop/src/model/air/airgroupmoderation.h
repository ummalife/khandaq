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
#include <QPair>
#include <QString>
#include <QStringList>
#include <QVector>
#include <QtGlobal>

namespace Air {

/**
 * KHANDAQ (task 51, GRP-33, 25.12.2026): the moderation of a group, one contract for every
 * Khandaq client (docs/GROUP-MODERATION.md; its cases, tools/groups/group_moderation_vectors.json,
 * are run by test_airgroupmoderation). A port of Android's GroupModerationRules.
 *
 * Pure: the packets 02 6F and 02 70 and what a receiver reads from them (rules 17 to 21), the
 * words of the founder of Khandaq Community in packet 162 (rules 57 and 58), which entry is newer
 * and what a device holds within its limits (rules 12 and 16), the time a writer sets (rule 13),
 * whether an entry is taken (rule 14), what travels at a join, an ask and an answer (rules 24 to
 * 28), what an entry keeps out (rules 31, 32, 36 and 37), what our device does when it is removed
 * or banned (rules 39 to 41), and what the sheet, the member menu and the ban list offer (rules 6
 * to 10, 43 to 45 and 52). What toxcore, the store and the clock say comes in from the caller.
 */
namespace GroupModeration {

/** The NGC custom packets of Khandaq start so (DESIGN-ngc-signed-history-sync.md). */
constexpr quint8 magic[] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
constexpr int magicSize = 6;
constexpr quint8 version = 0x02;
constexpr quint8 pktEntries = 0x6F;
constexpr quint8 pktState = 0x70;
/** The magic, the version and the id. */
constexpr int headSize = 8;
/** The head, the flags and how many entries follow. */
constexpr int entriesHeadSize = 10;
constexpr int entrySize = 74;
constexpr int keySize = 32;
constexpr int entriesPerPacket = 18;
constexpr int stateSize = 43;
/** Bit 0 of the flags of a 02 6F: a change, sent to the whole group (rule 17). */
constexpr quint8 flagChange = 0x01;
/** Bit 1: the last packet of an answer (rule 27). */
constexpr quint8 flagLast = 0x02;

/** The kinds of an entry (rule 18). */
constexpr quint8 kindBan = 1;
constexpr quint8 kindUnban = 2;
constexpr quint8 kindPurge = 3;
constexpr quint8 kindDeletion = 4;
/** The anchor kinds of an entry: none, a text by its id, a file by its 32-byte id. */
constexpr quint8 anchorNone = 0;
constexpr quint8 anchorText = 1;
constexpr quint8 anchorFile = 2;
/** The kinds of a 02 70 (rule 21): a manager's state, a joiner's ask. */
constexpr quint8 stateKindState = 1;
constexpr quint8 stateKindAsk = 2;
/** The 15 ASCII bytes the digest starts with (rule 19). */
constexpr char digestLabel[] = "KQ moderation 1";
constexpr int digestLabelSize = 15;

/** An entry whose at is further ahead of our clock than this is dropped (rule 14). */
constexpr quint64 clockSlackSeconds = 300;
/**
 * A device holds at most so many bans, unbans and purges of a group, and at most so many
 * deletions (rule 16).
 */
constexpr int limitRegisters = 512;
constexpr int limitDeletions = 256;
/** The state goes to a peer that joins so long after the join, and up to so much more (rule 24). */
constexpr qint64 joinDelaySeconds = 5;
constexpr qint64 joinJitterSeconds = 6;
/** An ask waits so long for its last packet, and a joiner asks so many times at most (rule 25). */
constexpr qint64 askWaitSeconds = 10;
constexpr int asksPerJoin = 3;
/** A manager answers one ask of a peer in any 60 s, and so many of a group (rule 27). */
constexpr qint64 answerPeerSeconds = 60;
constexpr int answersPerMinute = 10;
constexpr int founderAnswersPerMinute = 60;
/** A banned peer that joins is removed so long after the join (rule 28). */
constexpr qint64 founderRemoveSeconds = 3;
constexpr qint64 removeDelaySeconds = 5;
constexpr qint64 removeJitterSeconds = 4;

/** Packet 162 of the founder (section 10.4): its id, "KQ" and the version, then why. */
constexpr quint8 proofPrefix[] = {0xA2, 0x4B, 0x51, 0x01};
constexpr int proofPrefixSize = 4;
constexpr quint8 whyWord = 0x06;
constexpr quint8 whyRoleAsk = 0x07;
constexpr quint8 whyResult = 0x08;
constexpr int wordSize = 38;
constexpr int roleAskSize = 74;
constexpr int resultSize = 10;
/** The founder's word is checked by member proof within so long (rule 51). */
constexpr qint64 wordCheckSeconds = 10;
/** A why 07 waits so long for its why 08 (rule 53). */
constexpr qint64 roleAnswerSeconds = 10;
/** The roles as toxcore numbers them (TOX_GROUP_ROLE_*): those a why 07 asks for. */
constexpr quint8 toxRoleFounder = 0;
constexpr quint8 toxRoleModerator = 1;
constexpr quint8 toxRoleUser = 2;
constexpr quint8 toxRoleObserver = 3;
/** The results of a why 08 (rule 57), by value; any value past them is read as refused. */
constexpr quint8 resultDone = 0x00;
constexpr quint8 resultNotInGroup = 0x01;
constexpr quint8 resultNotAllowed = 0x02;
constexpr quint8 resultAlready = 0x03;
constexpr quint8 resultRefused = 0x04;
constexpr quint8 resultNotAdmin = 0x05;
constexpr quint8 resultTooMany = 0x06;
constexpr int resultCount = 7;

/**
 * A role as toxcore gives it now (rule 1), or None: a peer toxcore does not know yet, a group we
 * left, or our own messages in the sheet.
 */
enum class Role
{
    Founder,
    Moderator,
    Member,
    Observer,
    None,
};

/** What an entry offered or taken comes to, as the vectors name it (outcomeName). */
enum class Outcome
{
    Taken,
    Same,
    Older,
    Limit,
    Dropped,
    PassedOver,
};

/**
 * Why a packet is dropped, an entry passed over or not taken, as the vectors name it (reasonName).
 */
enum class Reason
{
    None,
    NotThisPacket,
    Length,
    Count,
    Kind,
    Key,
    Time,
    Anchor,
    Admin,
    Role,
    Future,
    Self,
    Founder,
    Moderator,
};

/** What keeps a message out (rule 36), as the vectors name it (keptOutName). */
enum class KeptOut
{
    None,
    Deletion,
    Purge,
    Ban,
};

/** How a message comes (rule 36), or a row held that a serve would send (rule 37). */
enum class Way
{
    Live,
    History,
    Held,
};

/** What comes from a member (rule 32): a message, a file, an edit, a reaction, their own delete. */
enum class What
{
    Message,
    File,
    Edit,
    Reaction,
    Delete,
};

/** The lines of rules 39 and 40 in the group we leave, as the vectors name them (lineName). */
enum class Line
{
    None,
    Removed,
    Banned,
};

/** Whether we may join a group again that we left by rule 39 or 40 (joinAgainName). */
enum class JoinAgain
{
    None,
    Allowed,
    Refused,
};

/** The boxes of the sheet (rule 7), as the vectors name them (boxName). */
enum class Box
{
    Report,
    DeleteAll,
    Ban,
    MakeObserver,
};

/** An item of the member menu (rules 43 and 52), as the vectors name it (itemName), or None. */
enum class Item
{
    None,
    Ban,
    Unban,
    MakeModerator,
    MakeMember,
};

/** What a manager sends a banned peer that joins (rule 28), as the vectors name it (sendName). */
enum class Send
{
    AtJoin,
    BeforeRemoval,
};

/** The names of the vectors; empty for None. */
QString outcomeName(Outcome outcome);
QString reasonName(Reason reason);
QString keptOutName(KeptOut keptOut);
QString lineName(Line line);
QString joinAgainName(JoinAgain joinAgain);
QString boxName(Box box);
QString itemName(Item item);
QString sendName(Send send);
/** The result of a why 08 by its name: "done", "notInGroup", ...; "refused" past them (rule 57). */
QString resultName(quint8 value);

/** A founder or a moderator. */
bool isManager(Role role);
/** Rule 1, by roles: the founder anyone but the founder, a moderator a member or an observer. */
bool mayModerate(Role actor, Role target);

/**
 * One entry, as its 74 bytes (rule 18). Entries compare as their bytes, unsigned, the order of
 * rules 16, 19 and 27.
 */
class Entry
{
public:
    /** No entry. */
    Entry();
    /**
     * The entry of these fields, as a writer lays it out; nothing is checked (readEntry checks).
     */
    static Entry of(quint8 kind, const QByteArray& key, quint64 at, quint8 anchorKind,
                    const QByteArray& anchor);
    static Entry ban(const QByteArray& key, quint64 at);
    static Entry unban(const QByteArray& key, quint64 at);
    static Entry purge(const QByteArray& key, quint64 at);
    /** The deletion of a text by its id, the u32 of its 01 42 (rule 18). */
    static Entry deletionOfText(const QByteArray& key, quint64 at, quint32 textId);
    /** The deletion of a file by its 32-byte id. */
    static Entry deletionOfFile(const QByteArray& key, quint64 at, const QByteArray& fileId);
    /** These 74 bytes as an entry, unchecked; no entry for any other size. */
    static Entry fromBytes(const QByteArray& bytes);

    bool isNull() const;
    quint8 kind() const;
    QByteArray key() const;
    /** The key in upper-case hex, as the desktop keeps a member's key. */
    QString keyHex() const;
    /** Unsigned, as the packet carries it. */
    quint64 at() const;
    quint8 anchorKind() const;
    QByteArray anchor() const;
    QString anchorHex() const;
    /** The id of the text a deletion names; 0 for any other entry. */
    quint32 textId() const;
    /** The 74 bytes; empty for no entry. */
    const QByteArray& bytes() const;
    /** The 74 bytes in upper-case hex. */
    QString hex() const;
    /** A ban or an unban: the register of a key (rule 12). */
    bool isRegister() const;

    bool operator==(const Entry& other) const;
    bool operator!=(const Entry& other) const;
    /** By the bytes, unsigned. */
    bool operator<(const Entry& other) const;

private:
    QByteArray raw;
};

/** A text's anchor: its id in the first 4 bytes, 28 zero bytes after it (rule 18). */
QByteArray textAnchor(quint32 textId);
/** Unsigned, byte by byte, then the shorter first: below 0, 0 or above 0. */
int compareBytes(const QByteArray& a, const QByteArray& b);

/** An entry read, or the reason it is passed over: the first check of rule 20 that fails. */
struct EntryRead
{
    Entry entry;
    Reason reason = Reason::None;

    bool ok() const;
};

/** The 74 bytes at offset: an entry, or why it is passed over (rules 18 and 20). */
EntryRead readEntry(const QByteArray& data, int offset);

/** Whether a group's custom packet is this contract's, 02 6F or 02 70, by its head alone. */
bool isOurs(const QByteArray& packet);
/** 02 6F: the flags and up to 18 entries (rule 17); empty bytes for more. */
QByteArray entriesPacket(quint8 flags, const QVector<Entry>& entries);

/** What a receiver reads from a 02 6F: its bits and its entries, or why it drops it (rule 20). */
struct EntriesRead
{
    Reason reason = Reason::None;
    bool change = false;
    bool last = false;
    QVector<EntryRead> entries;

    bool dropped() const;
};

EntriesRead readEntries(const QByteArray& packet);
/** 02 70: a manager's state or a joiner's ask, its count and its 32-byte digest (rule 21). */
QByteArray statePacket(quint8 kind, int count, const QByteArray& digest);

/** What a receiver reads from a 02 70, or why it drops it (rule 20). The count is not checked. */
struct StateRead
{
    Reason reason = Reason::None;
    quint8 kind = 0;
    int count = 0;
    QByteArray digest;

    bool dropped() const;
};

StateRead readState(const QByteArray& packet);

/** Whether a friend's packet 162 is a word of the founder, why 06, 07 or 08, by its head alone. */
bool isFounderPacket(const QByteArray& packet);
/**
 * Why 06, the founder's word: the chat id of the group, and 1 for "you are my admin", 0 for not.
 */
QByteArray wordPacket(const QByteArray& chatId, quint8 admin);
/**
 * Why 07, an admin's ask: the chat id, the member's key in it, the role toxcore numbers, a nonce.
 */
QByteArray roleAskPacket(const QByteArray& chatId, const QByteArray& member, quint8 role,
                         quint32 nonce);
/** Why 08, the founder's answer: the nonce of the ask and its result. */
QByteArray resultPacket(quint32 nonce, quint8 result);

/** What a receiver reads from a why 06, 07 or 08, or why it drops it (rule 58). */
struct ProofRead
{
    Reason reason = Reason::None;
    quint8 why = 0;
    QByteArray chatId;
    quint8 admin = 0;
    QByteArray member;
    quint8 role = 0;
    quint32 nonce = 0;
    quint8 value = 0;

    bool dropped() const;
    /** A why 08's result by its name (resultName). */
    QString result() const;
};

ProofRead readProof(const QByteArray& packet);

/** Rule 12: the greater at, unsigned; at an equal at in a register, the ban. */
bool newer(const Entry& entry, const Entry& held);
/** Rule 16: the smaller at goes first; of two at the same at, the one whose bytes are greater. */
bool goesBefore(const Entry& a, const Entry& b);
/**
 * Rule 19: SHA-256 over the 15 bytes of the label, then over every entry, in ascending order of
 * the bytes; the order the entries come in does not count.
 */
QByteArray digest(const QVector<Entry>& entries);

/** What an entry offered to a store comes to (rules 12 and 16), and the entry that went for it. */
struct Offer
{
    Outcome outcome = Outcome::Dropped;
    Entry gone;

    bool taken() const;
};

/**
 * The entries of one group on one device (rules 11, 12 and 16): ban, unban and purge together in
 * one store of at most 512, deletions in one of at most 256. A key's register is its ban or its
 * unban; it has one purge; it has one deletion of each anchor. Keys are hex, in either case. Not
 * thread-safe: one thread owns it.
 */
class Store
{
public:
    Store();
    /** A store of other limits: for the tests of their order. */
    Store(int registers, int deletions);

    /**
     * An entry that passed every other check of rule 14: newer, the same, older, or past the limit.
     */
    Offer offer(const Entry& entry);
    /** Every entry held, in ascending order of its bytes (rules 19 and 27). */
    QVector<Entry> entries() const;
    int count() const;
    QByteArray digest() const;
    /** The ban or the unban held for a key; no entry for none. */
    Entry registerFor(const QString& keyHex) const;
    Entry purgeFor(const QString& keyHex) const;
    Entry deletionFor(const QString& keyHex, quint8 anchorKind, const QByteArray& anchor) const;
    /** Whether a key is banned here: its register is a ban (rule 11). */
    bool banned(const QString& keyHex) const;
    /** The bans held, the newest first, of two at one second the smaller key first (rule 44). */
    QVector<Entry> bans() const;
    /** The purge and the deletions held for a key: what keeps its messages out (rule 36). */
    QVector<Entry> about(const QString& keyHex) const;

private:
    int registersLimit;
    int deletionsLimit;
    QHash<QString, Entry> registersHeld;
    QHash<QString, Entry> deletionsHeld;
};

/** What an entry from a sender comes to (rule 14), and the entry it took or that went for it. */
struct Taken
{
    Outcome outcome = Outcome::Dropped;
    Reason reason = Reason::None;
    Entry entry;
    Entry gone;

    bool taken() const;
};

/**
 * Rule 14, in its order, for the 74 bytes at offset from a sender: its role (toxcore's now), its
 * key (empty: not known), the role of the entry's key (toxcore's now, else the one kept, rule 1),
 * and this device's clock in seconds. An entry taken is in the store.
 */
Taken take(Role senderRole, const QString& senderKey, Role targetRole, const QByteArray& data,
           int offset, quint64 nowS, Store* store);
/**
 * Rule 13: for a ban, an unban or a purge, after the at held for the same key (its register, its
 * purge; 0 with none); for a deletion, now.
 */
quint64 writeAt(quint8 kind, quint64 heldAt, quint64 nowS);

/**
 * Rule 31: whether a purge of a key up to at takes a message of the group. Taken at the moment of
 * the action (bit 0), every message of that key held then; any other way, those whose time on this
 * device is at most at.
 */
bool purgeTakes(const QString& purgeKey, quint64 at, bool moment, const QString& author,
                quint64 timeS);

/**
 * Whether a message is stored (live or by history) or a row held is served, and what keeps it out.
 */
struct Admit
{
    bool admitted = true;
    KeptOut keptOut = KeptOut::None;
};

/**
 * Rules 32, 36 and 37 for a message of the group by author, coming the way way, being what; the
 * anchor names it (empty: none); timeS is its time on this device, and live it is nowS.
 */
Admit admits(const Store& store, const QString& author, quint8 anchorKind, const QByteArray& anchor,
             Way way, What what, quint64 timeS, quint64 nowS);

/** Rule 24: a manager that holds an entry sends the state to a peer that joins, not an observer. */
bool sendsState(Role ourRole, int held, Role peerRole);
/**
 * When the state goes to a peer that joins (rule 24), in ms, for a random draw of 0 to 6,000 ms.
 */
qint64 stateDelayMs(qint64 drawMs);

/**
 * Rule 25, the asks of a joiner for one join of its own: at most three, one at a time, to the
 * managers whose states differ, in the order the states came, each compared with what is held when
 * its turn comes. A peer is named by the caller, never empty; a state by what the device compares
 * (count and digest). Not thread-safe: one thread owns it.
 */
class Asks
{
public:
    /** Our own join: three asks again, nothing waits. */
    void joined();
    /**
     * A state from a peer of a role. A manager's is kept to be asked in its turn, and it replaces
     * that manager's earlier one, which goes to the end.
     */
    void stateCame(const QString& peer, Role role, const QString& theirs);
    /**
     * The manager to ask now, given what this device holds; empty while an ask waits, once three
     * went, or when no state left differs. The one returned waits for its answer.
     */
    QString next(const QString& current);
    /** The answer of the peer asked ended with its last packet, or its 10 s ran out. */
    void ended(const QString& peer);
    /** The peer whose answer waits; empty for none. */
    QString waiting() const;

private:
    QVector<QPair<QString, QString>> queue;
    int left = asksPerJoin;
    QString waitingPeer;
};

/**
 * Rule 27: every entry held, in ascending order of its bytes, 18 to a packet, the last with bit 1.
 */
QVector<QByteArray> answerPackets(const QVector<Entry>& held);

/**
 * Rule 27, which asks are answered: at most one of a peer in any 60 s and at most 10 of a group
 * (60 for the founder of Khandaq Community); none whose count and digest are ours; only an ask
 * answered counts. Times are in ms; one of these per group, kept in memory. Not thread-safe.
 */
class AnswerPace
{
public:
    explicit AnswerPace(bool communityFounder);
    bool answer(Role ourRole, const QString& peer, qint64 nowMs, bool same);

private:
    int limit;
    QVector<QPair<QString, qint64>> answered;
};

/** Rule 28: what a manager does at the join of a key banned here. */
struct BanJoin
{
    /** False, and nothing else, for a join it leaves alone. */
    bool acts = false;
    /** The ban goes at the join and again right before the removal. */
    QVector<Send> sends;
    qint64 afterSeconds = 0;
    qint64 jitterSeconds = 0;

    /** The delay of the removal in ms, for a random draw of 0 to the jitter. */
    qint64 removeDelayMs(qint64 drawMs) const;
};

/** Rule 28: acts at the join of a key banned here whose role is member or observer. */
BanJoin banJoin(Role ourRole, bool banned, Role peerRole);

/** What our device does when toxcore removes us or a ban of our key is taken (rules 39 to 41). */
struct SelfOutcome
{
    bool leave = false;
    Line line = Line::None;
    JoinAgain joinAgain = JoinAgain::None;
    /** Whether it comes back by itself, as an older client does: never once it leaves (Q4). */
    bool byItself = false;
};

/**
 * Rules 39 to 41: a kick whose target is our own peer, or a ban of our own key from a sender of a
 * role, while we hold a role in the group; deleted: the person deleted the group since.
 */
SelfOutcome selfOutcome(bool ourKey, bool kick, Role senderRole, Role ourRole, bool deleted);
/** Rule 40: joining a group again is refused while it is kept with the line of a ban. */
bool refusesJoin(Line line);

/** A message chosen for Delete, as the sheet sees it (rule 6). */
struct SheetMessage
{
    /** The author's key; empty for one of ours. */
    QString author;
    Role role = Role::None;
    bool listed = true;
    /** Rule 18 can name it: a text whose id is not 0, a file with its 32-byte id. */
    bool named = false;
    bool isPrivate = false;

    static SheetMessage ours(bool canBeNamed);
};

/** What the sheet shows (rule 7) and what Continue makes (rules 8 to 10). */
struct Sheet
{
    /** False: no sheet, today's question. */
    bool shown = false;
    bool several = false;
    QVector<Box> boxes;
    int deletions = 0;
    int own = 0;
    /** The one author of the members' messages, upper-case; empty with several (rule 10). */
    QStringList authors;
};

/** Rules 6 to 10: the sheet and its boxes, or none for today's question. */
Sheet sheet(bool connected, Role ourRole, const QVector<SheetMessage>& messages);
/** Rule 43: Ban, or Unban for a key banned here; None for neither. */
Item menu(bool self, bool banned, bool connected, bool keyKnown, Role ourRole, Role targetRole);
/** Rules 44 and 45: the count the row Banned shows a manager while a key is banned; 0, no row. */
int banListRow(Role ourRole, int banned);
/**
 * Rules 51 and 52: Make moderator or Make member, while the founder's word stands (admin) and was
 * checked by member proof (checked) and toxcore gives us the role moderator; None for neither.
 */
Item founderItem(bool admin, bool checked, Role ourRole, bool self, bool listed, Role targetRole);

} // namespace GroupModeration
} // namespace Air
