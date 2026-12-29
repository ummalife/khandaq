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

#include <QPair>
#include <QSet>
#include <QString>
#include <QStringList>
#include <QVector>

#include <functional>

/**
 * The Air screen (design/redesign/02-plan.md, screens 1 and 2) as plain values.
 *
 * A port of khandaq-ios/Antidote/AirListModel.swift and of the Android AirModel.java with the same
 * rules and the same test vectors, so all three clients agree on which section a row stands in,
 * what every filter keeps, every count and empty state, and the small helpers the rows use. Nothing
 * here touches Tox, the database or a widget: AirSource turns friends and groups into these values.
 */
namespace Air {

/** The filter pills. All is the resting state: pressing the active pill again returns to it. */
enum class Filter
{
    All,
    Requests,
    Transit,
    Favorites,
};

/** The pills, in the order they stand on screen. */
QVector<Filter> pillFilters();
/** Stable name for accessibility and the screenshot hook. */
QString filterName(Filter filter);
Filter filterFromName(const QString& name);

// TOX_CONNECTION values, so the model does not need toxcore's header.
constexpr int toxConnectionNone = 0;
constexpr int toxConnectionTcp = 1;
constexpr int toxConnectionUdp = 2;

/** Our own node, for the quiet line under the name in the "you" block. */
enum class NetworkState
{
    /** Online, UDP: peers are reached directly. */
    Direct,
    /** Online through a TCP relay. */
    Relay,
    /** The device has a network, Tox is not connected yet. */
    Connecting,
    /**
     * KHANDAQ (28.11.2026, C5): the device has a network, and for 3 minutes nothing got through it
     * (RestrictedNetworkMode): a whitelist or a shutdown of mobile internet, usually. Tox keeps
     * trying, slowly.
     */
    Restricted,
    /** No network at all: whatever is sent waits on this device. */
    Offline,
};

/** Connecting on a network that let nothing through for 3 minutes (restricted) is Restricted. */
NetworkState networkState(int toxConnection, bool networkReachable, bool restricted = false);

/**
 * KHANDAQ (UX-1, 02.12.2026): whether our own node is online, directly or through a relay. While it
 * is not (no network, connecting, a restricted network), nothing of the others' presence is known:
 * the header of a conversation says the state of our node in place of presence, and the line under
 * the field speaks for it first (head-and-field, "Our own node is off or connecting").
 */
bool nodeOnline(NetworkState state);

/** How the person or group behind a row can be reached right now. */
struct Reach
{
    enum class Kind
    {
        /** Online, the link goes straight to their device. */
        Direct,
        /** Online through a TCP relay. */
        Relay,
        /** Not online; secondsAgo since they were last seen. */
        Away,
        /** Added by our request and never online since: it has not been answered yet. */
        Pending,
        /**
         * Not linked yet, but active within the last day while our own node has only just come
         * online: their link is most likely still being set up, so the row says so instead of a
         * stale "last seen".
         */
        Connecting,
        /** A group and how many of its members are online; zero when nobody is. */
        Group,
        /** Saved messages: never sent anywhere. */
        Local,
        /**
         * KHANDAQ (UX-1, 03.12.2026): our own node is not online (no network, connecting, a
         * restricted network), so nothing of their presence is known and the row says none
         * (head-and-field, "Our own node is off or connecting"). toxcore counts a contact or a
         * group online for a while after the network goes. Not live: what is not delivered yet
         * waits in transit.
         */
        Unknown,
    };

    Kind kind = Kind::Away;
    qint64 secondsAgo = 0;
    int online = 0;

    static Reach direct();
    static Reach relay();
    static Reach pending();
    static Reach connecting();
    static Reach local();
    static Reach away(qint64 secondsAgo);
    /** Away for as long as anyone can tell: a contact never seen with a date. */
    static Reach awayLongAgo();
    static Reach group(int online);
    static Reach unknown();

    /**
     * lastSeenSeconds is 0 or less when the friend was never online since being added.
     * selfLinkSettling: our own node came online less than a minute ago.
     * askedSeconds: for a contact made by accepting their request, when it came (they were online
     * then); 0 or less for a contact made by our own request.
     */
    static Reach friendReach(int toxConnection, qint64 lastSeenSeconds, qint64 nowSeconds,
                             bool selfLinkSettling, qint64 askedSeconds = 0);

    /** A message sent now would arrive now. */
    bool isLive() const;

    /**
     * KHANDAQ (UX-1, 03.12.2026): this reach as a row says it while our own node is online or not
     * (Air::nodeOnline). Not online, any presence (online, a relay, away, connecting, the members
     * online) is unknown(); a request not answered yet and Saved Messages stay what they are.
     */
    Reach whileOwnNode(bool nodeOnline) const;

    /**
     * How many of a person's undelivered messages wait in transit: all of them while the person
     * is away, none while they are online, when the conversation shows the same messages as
     * leaving or sent (outgoingTextDelivery).
     */
    int messagesInTransit(int undelivered) const;

    bool operator==(const Reach& other) const;
    bool operator!=(const Reach& other) const;
};

/** The state of our own last message in a row, drawn in front of the preview. */
enum class Delivery
{
    /** The last message is not ours, or has no state worth a mark. */
    None,
    Transit,
    Sent,
    Delivered,
    /** KHANDAQ (0.2.57): the person saw it, by their read receipt. */
    Seen,
    /** Desktop only: the message broke and will not be sent (a broken message in the chat log). */
    Failed,
};

/**
 * Our own last text to one person, by the conversation's rule (Air::outgoingTextStatus): in transit
 * while the person is away, a clock while it is leaving, then sent and delivered.
 */
Delivery outgoingTextDelivery(bool isDelivered, bool handedOver, bool personOnline);

/**
 * KHANDAQ (0.2.57): the mark of our last text or file to a person who has seen it, by the rule of
 * the conversation (Air::seenStatus): sent or delivered turns seen, any other mark stays.
 */
Delivery seenDelivery(Delivery delivery, bool seen);

enum class EntryKind
{
    Direct,
    Group,
    Saved,
    /** A contact without a conversation: opening the row starts one. */
    Contact,
};

enum class PreviewStyle
{
    Message,
    Draft,
    Typing,
    /** A quiet explanation instead of a message (a request waiting for an answer, saved messages). */
    Hint,
};

enum class SectionKind
{
    Requests,
    /**
     * KHANDAQ (0.2.57): the pinned rows (Entry::pinned), first of the conversations and without a
     * heading. KHANDAQ (wave 1, 30.11.2026): first of the whole list, over the request cards too:
     * Saved Messages, the chats the person pinned, then Khandaq Community (pinnedOrder).
     */
    Pinned,
    /**
     * KHANDAQ (UX-1, 03.12.2026): every chat of Live and Away while our own node is not online, by
     * its last activity: nothing of the others' presence is known then, so the list says nobody is
     * online and nobody is offline (head-and-field, "Our own node is off or connecting").
     */
    Chats,
    Live,
    Away,
    Saved,
    Messages,
};

/**
 * Request cards carry their own label and a pinned row stands alone; every other section has a
 * heading with its count.
 */
bool sectionHasHeading(SectionKind kind);
QString sectionName(SectionKind kind);

/** One row of the list: a conversation, or a contact who has no conversation yet. */
struct Entry
{
    /** Unique across kinds: "f:" + public key, "c:" + conference id, or "saved". */
    QString id;
    EntryKind kind = EntryKind::Direct;
    QString title;
    Reach reach;
    QString preview;
    PreviewStyle previewStyle = PreviewStyle::Message;
    /**
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): the glyph the line opens with, by the
     * name of its icon (img/air): "image" for a photo, "video", "mic" for a voice message and
     * "images" for an album; empty for none.
     */
    QString previewGlyph;
    /** Where in preview the glyph stands: in a group after the member's name and its colon. */
    int glyphAt = 0;
    /**
     * KHANDAQ (inbox #256, rule 12): what a screen reader hears of the line, when it is not
     * preview: what a picture or an album is, then the words of its caption; empty for preview.
     */
    QString previewSpoken;
    Delivery lastDelivery = Delivery::None;
    QString timeText;
    /** When the conversation last moved, in milliseconds; zero for a contact without one. */
    qint64 activity = 0;
    int transitCount = 0;
    int unreadCount = 0;
    bool isFavorite = false;
    /**
     * KHANDAQ (0.2.57): the row stands first of the conversations, whatever its reach or activity:
     * Khandaq Community (Air::Community), pinned for good. Filters and the search keep it or not as
     * any row, and it is first wherever it is kept; leaving the group is how it goes. KHANDAQ (wave
     * 1, 30.11.2026): also Saved Messages unless the person unpinned it, and the chats the person
     * pinned (pinIndex).
     */
    bool pinned = false;
    /**
     * KHANDAQ (wave 1, 30.11.2026): where the person pinned the chat among their pins, 0 for the one
     * pinned last; -1 when they did not pin it (Saved Messages and Khandaq Community included).
     */
    int pinIndex = -1;
    /**
     * An unread mention of us stands in this group. KHANDAQ (task 19 B, 03.12.2026): by our key,
     * until its message is seen (ChatBadgeBook, docs/DESIGN-chatlist-badges.md), mentionCount of
     * them.
     */
    bool mentioned = false;
    int mentionCount = 0;
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages here, until their message
     * is seen, and the emoji of the newest, which the row shows.
     */
    int reactionCount = 0;
    QString reactionEmoji;
    /** Whose photo the tile shows (a friend's public key), or empty for none. */
    QString photoKey;
    /** Tone index for the initials, from the friend's public key or the group's id. */
    int tone = 0;

    SectionKind section() const;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the row wears the pin among its flags: Saved Messages pinned,
     * or a chat the person pinned. Khandaq Community, pinned by the product, wears none.
     */
    bool showsPin() const;
    bool operator==(const Entry& other) const;
    bool operator!=(const Entry& other) const;
};

/**
 * KHANDAQ (wave 1, 30.11.2026): the order of the pinned rows: Saved Messages first, then the chats
 * the person pinned, the one pinned last first (pinIndex), then the rows pinned by the product
 * (Khandaq Community) by rowOrder.
 */
bool pinnedOrder(const Entry& first, const Entry& second);

/**
 * KHANDAQ (wave 1, 30.11.2026): how many chats the person may pin, Saved Messages and Khandaq
 * Community not counted.
 */
constexpr int pinnedChatsLimit = 5;

/** KHANDAQ (wave 1, 30.11.2026): what pinChat did. */
enum class PinChange
{
    Pinned,
    Unpinned,
    /** Already as asked: nothing changed. */
    Same,
    /** pinnedChatsLimit chats are pinned already: nothing changed. */
    Full,
};

/**
 * KHANDAQ (wave 1, 30.11.2026): pins (the one pinned last first) with chatId pinned or unpinned. A
 * new pin goes first; past pinnedChatsLimit nothing changes and Full says so.
 */
PinChange pinChat(QStringList* pins, const QString& chatId, bool pin);

/**
 * KHANDAQ (wave 1, 30.11.2026): pins without the chats that are gone (present does not hold them):
 * a removed contact or a group left leaves its place, and it counts no more against the limit.
 */
QStringList presentPins(const QStringList& pins, const QSet<QString>& present);

/**
 * KHANDAQ (wave 1, 30.11.2026): marks the pinned rows of entries: Saved Messages unless the person
 * unpinned it (savedUnpinned, as Settings keeps it), and each chat among pins (the one pinned last
 * first) with its pinIndex. A row pinned by the product (Khandaq Community) stays as it is, last of
 * the pinned, whatever pins say.
 */
void applyPins(QVector<Entry>* entries, const QStringList& pins, bool savedUnpinned);

/** KHANDAQ (beta ideas 2026-11-20): the most of a draft a row takes; it elides by its width. */
constexpr int draftWordsLimit = 200;

/**
 * KHANDAQ (beta ideas 2026-11-20): the words of a draft, typed in a conversation and not sent, as
 * its row shows them after "Draft:": on one line, at most draftWordsLimit characters, no character
 * cut in two; empty for a draft of nothing but spaces.
 */
QString draftWords(const QString& draft);

/**
 * An incoming friend request or an invitation to a group, drawn as a card above the sections until
 * it is answered (E12).
 */
struct Request
{
    enum class Kind
    {
        Friend,
        /** An invitation to a group from a contact. */
        Group,
    };

    Kind kind = Kind::Friend;
    /**
     * A friend request: the public key, upper case, one card per person however often they ask.
     * An invitation: "invite:" and the invitation's id.
     */
    QString id;
    /** Who asks: the person, or the contact who invites. */
    QString publicKey;
    QString message;
    /**
     * An invitation: the name of the group, and the inviter as the list calls them. KHANDAQ
     * (26.11.2026): a request of a member of a group (fromGroup) has the group's name here too.
     */
    QString groupName;
    QString inviterName;
    /** KHANDAQ (26.11.2026): a request of a member of a group: their name in it. */
    QString memberName;
    /** An invitation: Join goes through the inviter, so it can go now only while they are online. */
    bool inviterOnline = false;
    QString timeText;
    /** When it arrived, in milliseconds. */
    qint64 date = 0;

    static Request make(const QString& publicKey, const QString& message, const QString& timeText,
                        qint64 date);
    static Request invitation(const QString& inviteId, const QString& inviterKey,
                              const QString& groupName, const QString& inviterName,
                              bool inviterOnline, const QString& timeText, qint64 date);
    /**
     * KHANDAQ (26.11.2026): a member of a group who offers to become contacts over it: a card of a
     * person, under the name the group knows them by, which says the group.
     */
    static Request fromMember(const QString& publicKey, const QString& memberName,
                              const QString& groupName, const QString& timeText, qint64 date);
    /** The id an invitation's card carries. */
    static QString invitationId(const QString& inviteId);
    bool isInvitation() const;
    /** A request of a member of a group, made by fromMember. */
    bool fromGroup() const;
    bool operator==(const Request& other) const;
};

/** A message that matched the command line, listed under the rows while searching. */
struct MessageHit
{
    QString id;
    /** The entry id of the conversation it belongs to. */
    QString chatId;
    QString title;
    QString snippet;
    QString timeText;

    bool operator==(const MessageHit& other) const;
};

/** One item of a section: exactly one of the payloads is used, the one type names. */
struct Item
{
    enum class Type
    {
        Request,
        Entry,
        Message,
    };

    Type type = Type::Entry;
    Request request;
    Entry entry;
    MessageHit message;

    static Item of(const Request& request);
    static Item of(const Entry& entry);
    static Item of(const MessageHit& hit);

    /** Identity for animated updates: a person keeps the same id when their row changes section. */
    QString id() const;
    bool operator==(const Item& other) const;
};

/** What the list says when it has nothing to show for the current filter or query. */
enum class EmptyState
{
    None,
    /** No contacts and no requests yet: only saved messages. */
    NothingYet,
    /** The command line matched nothing, and it is not the start of an ID, which has its own
     * row over the list. */
    NoMatch,
    NoRequests,
    NoTransit,
    /** Nothing starred: only saved messages. */
    NoFavorites,
};

/** The numbers on the pills, counted over everything whatever the filter or the query. */
struct Counts
{
    int requests = 0;
    int transit = 0;

    bool operator==(const Counts& other) const;
};

struct Section
{
    SectionKind kind = SectionKind::Away;
    QVector<Item> items;
};

/**
 * One line of the list: a section heading or an item. The heading of a section keeps its id when
 * its count changes, so the view rolls the number instead of replacing the line.
 */
struct Row
{
    enum class Type
    {
        Header,
        Request,
        Entry,
        Message,
    };

    Type type = Type::Header;
    SectionKind section = SectionKind::Away;
    /** For a heading: how many items the section holds. */
    int count = 0;
    /** Unused for a heading. */
    Item item;

    QString id() const;
};

struct Snapshot
{
    QVector<Section> sections;
    Counts counts;
    EmptyState emptyState = EmptyState::None;

    int itemCount() const;
    const Section* section(SectionKind kind) const;
    /** Headings and items in the order they are drawn. */
    QVector<Row> rows() const;
};

/**
 * KHANDAQ (UX-1, 03.12.2026): presenceKnown is false while our own node is not online
 * (Air::nodeOnline): the chats of Live and Away stand then in one section, Chats, in the same
 * order; the pinned rows, the requests and Saved Messages stay as they are.
 */
Snapshot build(const QVector<Entry>& entries, const QVector<Request>& requests,
               const QVector<MessageHit>& messageHits, Filter filter, const QString& query,
               bool presenceKnown = true);
/** The section of a chat's row: Entry::section(), or Chats for Live and Away, presence unknown. */
SectionKind sectionOf(const Entry& entry, bool presenceKnown);
bool matches(const Entry& entry, Filter filter);
/** Latest activity first; contacts without a conversation (no activity) last, by name. */
bool rowOrder(const Entry& first, const Entry& second);
/**
 * KHANDAQ (inbox #61): the activity of a conversation with a person, in milliseconds, once an
 * entry of it is gone (its author deleted it, or we took a message back before it went). goneMs is
 * the time of that entry, latestMs that of the newest entry still there, or 0 for none. The newest
 * entry takes the activity down with it, to the newest one left, as the row's words and time go
 * back to that one; when an older entry goes, or the activity is that of what is left already, it
 * stays as it is.
 */
qint64 activityAfterRemoval(qint64 activityMs, qint64 goneMs, qint64 latestMs);

struct IndexPath
{
    int section = 0;
    int row = 0;

    IndexPath() = default;
    IndexPath(int sectionIndex, int rowIndex)
        : section{sectionIndex}
        , row{rowIndex}
    {
    }

    bool operator==(const IndexPath& other) const;
    bool operator<(const IndexPath& other) const;
};

struct RowMove
{
    IndexPath from;
    IndexPath to;

    bool operator==(const RowMove& other) const;
};

/**
 * What changed between two snapshots: deletions and moves' sources by old index paths, insertions
 * and moves' destinations by new ones.
 */
struct Changes
{
    QSet<int> deletedSections;
    QSet<int> insertedSections;
    QVector<IndexPath> deletedRows;
    QVector<IndexPath> insertedRows;
    QVector<RowMove> movedRows;

    int count() const;
    bool isEmpty() const;
};

/** Beyond this many operations an animation reads as noise; the caller reloads instead. */
constexpr int maximumAnimatedChanges = 40;

/**
 * The update that turns oldSnapshot into newSnapshot. Returns false when it should not be animated:
 * too many changes, or a set that does not add up.
 *
 * Only rows that really changed place are moved: within a section, the rows kept in their relative
 * order (one longest increasing run) stay put, so a person who comes online is the one row that
 * slides. A row cannot move out of a section that disappears or into one that appears in the same
 * update, so such a row is removed and inserted instead.
 */
bool diff(const Snapshot& oldSnapshot, const Snapshot& newSnapshot, Changes& changes);

/** Positions (into values) of one longest strictly increasing run. */
QSet<int> longestIncreasingRun(const QVector<int>& values);

/** What the command line holds: a search, or a whole Tox ID that opens "new contact". */
struct Command
{
    enum class Type
    {
        Empty,
        Query,
        ContactAddress,
    };

    Type type = Type::Empty;
    /** The trimmed query, the address in upper case, or empty. */
    QString value;

    static Command parse(const QString& raw);
    bool operator==(const Command& other) const;
};

constexpr int toxAddressHexLength = 76;

/**
 * A full 76-character Tox ID typed or pasted on its own, in upper case; a null string for anything
 * else. Spaces, line breaks, invisible formatting characters and one "tox:"-style prefix are
 * allowed, but every other character has to be part of the ID: a search like "cafe bead" stays a
 * search. A 64-character key is not accepted, since it is also the length of a group ID. The
 * checksum is left to New contact, which already validates it.
 */
QString standaloneToxAddress(const QString& raw);

// ---- New contact (E11) and the start of an ID in the command line (E3) ----------------------------

constexpr int toxKeyHexLength = 64;
constexpr int toxAntispamHexLength = 8;
/** toxcore's tox_max_friend_request_length(): the message of a request, in UTF-8 bytes. */
constexpr int friendRequestMaxBytes = 1016;
/** The command line reads a hex run this long, with a digit in it, as the start of an ID. */
constexpr int commandIdMinimum = 12;

/**
 * The hex of an ID in any usual shape: spaces, line breaks, invisible characters, one "tox:"-style
 * prefix, lower case, or a sentence around it ("my ID: ..."), whose words are not taken for hex
 * once a whole ID stands in it. Upper case, at most 76 characters (khandaq-ios AirToxId.clean).
 */
QString cleanToxId(const QString& raw);

/**
 * The same cleaning for hex of another length: a group key is 64 characters, and "khandaq:group:"
 * in front of it must not lend it the hex letters of its words.
 */
QString cleanHex(const QString& raw, int length);

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): what the key field of Join a group takes from a text,
 * by the branches of both phones' AirGroupKeyVerdict.of in their order. The text is cleaned as
 * theirs: full-width letters and digits as the ordinary ones, upper case, no spaces or line breaks
 * of any kind, the prefix of a group's legacy link (khandaq:group:, khandaq://group/) taken off.
 * Hex alone is a key or the start of one, a person's whole ID at 76 characters and no key at any
 * other length past 64. A text with more than hex in it gives the key of a group's link of today
 * in it, the web or the app form (Links::groupKeyIn), or is a person's when it holds their link;
 * else it is no key, though a key or an ID stands in it: a sentence, an invisible character, a
 * prefix that is not a group's, another site's address. The field keeps a refused text as it came,
 * and Join says why it waits.
 */
struct GroupKeyText
{
    enum class Refusal
    {
        None,
        /** A person's whole ID or link: a person is added with New contact. */
        Person,
        /** A link of ours that does not open: no key, as any other (the phones' NOT_KEY). */
        Link,
        /** No key: more than hex, or hex past 64 but not a person's 76 (the phones' NOT_KEY). */
        NotKey,
    };

    /** Upper case, at most 64 characters; empty when refused. */
    QString hex;
    Refusal refusal = Refusal::None;

    bool refused() const;
    static GroupKeyText of(const QString& raw);
};

/** Groups of four, the way an ID is read aloud and compared. */
QString groupedHex(const QString& hex);

/**
 * toxcore's check of a whole ID: its last two bytes are the XOR of the even and of the odd bytes of
 * the key and the antispam. False for anything but 76 hex characters.
 */
bool toxIdCheckMatches(const QString& hex);

/**
 * Whether toxcore takes the key of a whole ID: the last of its 32 bytes is under 0x80
 * (ToxId::hasUsableKey). False for anything but 76 hex characters.
 */
bool toxIdKeyUsable(const QString& hex);

/**
 * The start of an ID in the command line: 12 to 76 hex characters with at least one digit and
 * nothing else, spaces, line breaks, invisible characters and one prefix aside. Upper case, or a
 * null string for a name, a word or a sentence.
 */
QString commandIdCandidate(const QString& raw);

/**
 * What the command line offers over the list for what it holds (E3): New contact for the start of
 * an ID, and the group for a whole group key, to join, or to open once it is in the list. A key of
 * 64 characters is a group key and the start of a Tox ID alike, so both are offered, New contact
 * first; the key of a group in the list is that group alone, and the key of a contact, of a
 * request or your own is never a group to join. "khandaq:group:" in front, as in the QR code of a
 * group, makes it a group key alone. KHANDAQ (GRP-30): so does a group's link of today, alone or in
 * its invitation (Links::groupKeyIn).
 */
struct CommandOffer
{
    /** The hex for New contact (commandIdCandidate), or a null string. */
    QString contactId;
    /** The whole group key in upper case, or a null string. */
    QString groupKey;
    /** The group with groupKey is in the list: it opens instead of joining. */
    bool groupListed = false;

    using KeyTest = std::function<bool(const QString& key)>;

    /** The tests get keys in upper case. */
    static CommandOffer of(const QString& raw, const KeyTest& isGroup, const KeyTest& isContact);
};

/** The verdict under the ID field of New contact, decided in the order of the kinds. */
struct IdVerdict
{
    enum class Kind
    {
        Empty,
        /** Characters still missing: left. */
        Partial,
        BadCheck,
        /**
         * The check holds but the key is none: its last byte is 0x80 or more, a key toxcore refuses
         * (public_key_valid), answering a request to it as a failed checksum.
         */
        BadKey,
        /** Your own ID, with any antispam. */
        Own,
        /** Already a contact, also one whose request is still on its way; value is the key. */
        Contact,
        /** This person already sent you a request: it waits in Requests. */
        TheyAsked,
        /** The key is blocked on this device; sending the request lifts the block. */
        Blocked,
        Ok,
    };

    /** The check part of the ruler: it turns green or red only once the ID is whole. */
    enum class Check
    {
        Filling,
        Good,
        Bad,
    };

    using KeyTest = std::function<bool(const QString& publicKey)>;

    Kind kind = Kind::Empty;
    int left = 0;
    /** The contact's public key (Contact), the whole address (Blocked, Ok), or empty. */
    QString value;

    /** Where "Send request" sends, when it may go; a null string otherwise. */
    QString address() const;
    Check check() const;

    /** The tests get public keys in upper case. */
    static IdVerdict of(const QString& hex, const QString& ownAddress, const KeyTest& isContact,
                        const KeyTest& hasRequest, const KeyTest& isBlocked);
    bool operator==(const IdVerdict& other) const;
    bool operator!=(const IdVerdict& other) const;
};

/** One part of the ruler under the ID field, and how much of it is typed. */
struct RulerPart
{
    int filled = 0;
    int size = 0;

    /** Key 64, antispam 8 and check 4, for count characters typed. */
    static QVector<RulerPart> parts(int count);
    bool operator==(const RulerPart& other) const;
};

/**
 * What the ID field shows after an edit, and where its caret stands: only the hex of an ID, in
 * groups of four, whatever was typed or pasted (khandaq-ios AirNewContactController.edit).
 */
struct IdFieldState
{
    QString text;
    int caret = 0;

    /**
     * The field after any edit: the hex of edited (cleanToxId) in groups of four, with the caret
     * after the same hex character it followed in edited, at the start of the next group when it
     * closed one.
     */
    static IdFieldState regroup(const QString& edited, int caret, int hexLength = toxAddressHexLength);
    /**
     * KHANDAQ (GRP-30): regroup for the key of a group, whose full-width letters and digits (a
     * Chinese or Japanese keyboard) go in as the ordinary ones, as GroupKeyText reads them.
     */
    static IdFieldState regroupKey(const QString& edited, int caret);
    /**
     * Backspace, or Delete with forwards, at caret with nothing selected. The space between two
     * groups is never what goes: the character beyond it does, so the key does not stick on it.
     */
    static IdFieldState erase(const QString& text, int caret, bool forwards,
                              int hexLength = toxAddressHexLength);
    bool operator==(const IdFieldState& other) const;
};

/** Case- and diacritic-insensitive form for matching a query. */
QString fold(const QString& text);

/** Names in the order of the language, ignoring case: negative when first comes before second. */
int compareTitles(const QString& first, const QString& second);

/** Where every occurrence of the query starts and ends in text, ignoring case and marks. */
QVector<QPair<int, int>> matchRanges(const QString& text, const QString& query);

/**
 * The first letters of the first two words, or one letter for a single word. KHANDAQ (task 25,
 * batch 0): the mark of a key ("#A1B2C3", isolated or not) is no word of the name, and bidi
 * controls around a word are not its letters: "Contact #A1B2C3" is "C", "عضو #A1B2C3" is "ع".
 */
QString initials(const QString& title);

constexpr int toneCount = 6;

/**
 * A stable tone for a key (a public key or a group id): the same person keeps the same colour on
 * every launch and every client, so the hash is spelled out (FNV-1a, 32 bit, over the upper-cased
 * UTF-8 bytes).
 */
int toneIndex(const QString& key);
int wrapTone(int index);

/**
 * KHANDAQ (0.2.60): the tone of "You" over our own entries, tone-5 (the teal next to the app's own) on
 * every platform. In ink-2 it read as a line of the text under it, and users could not tell who wrote.
 */
constexpr int youTone = 4;

/**
 * The first twelve characters of a key in groups of four: enough to compare with what the person
 * sent, never mistaken for a whole ID.
 */
QString groupedKey(const QString& publicKey);

/**
 * A message as the transcript shows it (stage 3, item 10), read by the rules of khandaq-ios
 * MessageReplyHelper and GroupMentionHelper: the reply header ("[KQ|id|tail|time|name]" ...
 * "[KQ/end]", or the older "----" quote) becomes the quote, the mention block ("[KQ|m|...][KQ/m]",
 * or the older "[KQ|m]...[|KQ|m]") goes, and other Khandaq markup this build cannot read shows the
 * words after it (DESIGN.md "Unknown markup").
 */
struct MessageText
{
    /** It answers another message: who wrote that one (empty when unknown) and its first words. */
    bool reply = false;
    QString replyName;
    QString replyPreview;
    /** Its own words: control characters other than line breaks dropped, trimmed. */
    QString body;
    /** Markup this build cannot read with nothing after it: the message is said in words instead. */
    bool unreadable = false;
    /** It opens with Khandaq markup (a reply, a mention block, a form this build cannot read). */
    bool marked = false;
};

MessageText readMessageText(const QString& raw);

/**
 * The words an entry of the transcript shows for a message: readMessageText's body when the
 * message opens with Khandaq markup, else the text as it came, so a plain message keeps its spaces
 * and lines. Empty for a message this build cannot read. KHANDAQ (28.11.2026): a place
 * (messageLocation) shows its coordinates, under its map (AirLocationCard).
 */
QString entryWords(const QString& raw);

/**
 * The visible body of a message for a one-line preview or a search hit: readMessageText's body,
 * empty for a message this build cannot read.
 */
QString plainMessageBody(const QString& raw);

/**
 * Where the words a message's author wrote begin in raw: after a reply's header and quote, after
 * markup this build cannot read, else at 0. A mention block stays in, as it names whom it mentions.
 * Whether a message mentions you is read from here on, so a reply to your message, whose header
 * and quote carry your name and words, is not taken for a mention.
 */
int ownWordsStart(const QString& raw);

/**
 * KHANDAQ (28.11.2026): where the words its author may change begin in raw (SPEC 28.11, item 1):
 * after the head and the quote of a reply, after a block of mentions, after markup this build
 * cannot read, and after the line breaks that end them; 0 for a message without markup, which is
 * all words, its spaces and lines too. An edit keeps raw.left() of it byte for byte and puts the
 * new words after it, so the quote and the mentions stay over the words on every reader.
 */
int editableWordsStart(const QString& raw);

/** KHANDAQ (28.11.2026): what an edit of a text to some words comes to (editedText). */
enum class EditOutcome
{
    /** The edited text is what goes and is kept. */
    Save,
    /** Words of none but spaces: nothing is saved, and the editor stays. */
    Blank,
    /** The same words: nothing is saved, and nothing is marked edited. */
    Same,
    /** Over the limit with its markup: nothing is saved, the editor stays and says why. */
    TooLong,
};

/**
 * KHANDAQ (28.11.2026): the text before with words in place of its own (SPEC 28.11, item 1): the
 * markup before them (editableWordsStart) byte for byte, then words, into edited. TooLong when
 * the whole of it takes more than limitBytes of UTF-8, as one edit carries it whole.
 */
EditOutcome editedText(const QString& before, const QString& words, int limitBytes,
                       QString* edited);

/**
 * KHANDAQ (0.2.58): a reply to an entry of the transcript, with what its header carries, as
 * khandaq-ios and Android hold it (MessageReplyHelper.ReplyMeta).
 */
struct ReplyMeta
{
    /**
     * Non-negative and the same for the entry every time (stableLocalId). The phones compare it
     * with ids of their own only, so it never names one of their messages.
     */
    qint64 localId = 0;
    /** The key of whoever wrote the entry, as the conversation knows them (keyTail goes on the wire). */
    QString authorKey;
    /**
     * When the entry was written, in milliseconds since 1970: the phones look for it within five
     * seconds of this, with the same key tail.
     */
    qint64 timeMs = 0;
    /** The name the others know the author by: ours too, never "You" (iOS 0.2.56). */
    QString authorName;
    /** The words the entry shows (AirStrings::messageWords), or the name of a file. */
    QString words;
};

/**
 * What goes before the words of a reply, as MessageReplyHelper.encode writes it on iOS and Android:
 * "[KQ|<id>|<TAIL>|<time>|<name>]\n<quote>\n[KQ/end]\n". readMessageText reads it back.
 */
QString replyHead(const ReplyMeta& meta);

/**
 * The quote a reply carries (MessageReplyHelper.truncatePreview): the words on one line, line
 * breaks as spaces and other control characters left out, without the markers of a reply
 * ("[KQ/end]", "[KQ|"), trimmed, and at most 200 characters as people count them; longer words
 * keep 199 of them and an ellipsis. It also stays within 600 bytes of UTF-8, which only words of
 * many-part characters such as emoji families reach first.
 */
QString replyQuote(const QString& words);

/**
 * A name as the header of a reply carries it (MessageReplyHelper.sanitizeField): on one line, "]"
 * and "|" as spaces, without the markers of a reply, trimmed.
 */
QString replyHeaderName(const QString& name);

/** The last eight characters of a key in upper case, a shorter key whole (MessageReplyHelper.pubkeyTail). */
QString keyTail(const QString& key);

/** djb2 over the UTF-8 bytes of an identifier, kept non-negative (iOS MessageReplyHelper.stableLocalId). */
qint64 stableLocalId(const QString& uniqueIdentifier);

/**
 * How long the head of a reply in raw is, as replyHead writes it: the header, the quote, the footer
 * and the line break after it, so that raw.mid() of it is the reply's own words. 0 for a text that
 * does not open with a reply in this form.
 */
int replyHeadLength(const QString& raw);

/**
 * The head of a reply in the form replyHead writes, read back into meta: the tail of the key
 * stands in authorKey, the name and the quote as they travel. KHANDAQ (29.11.2026, #146): one
 * without the footer too, its quote the first line after the header, as readMessageText and the
 * phones read it; replyHeadLength gives it no length. False for any other text.
 */
bool readReplyHead(const QString& raw, ReplyMeta* meta);

/**
 * Where the first characters of text end, up to limit of them, as a person counts them and as iOS
 * counts a String: a flag, an emoji joined of several, a letter with its marks is one character,
 * never cut in half (QTextBoundaryFinder::Grapheme). The nth end, in units of UTF-16, closes the
 * first n characters; the first is 0, for none.
 */
QVector<int> characterEnds(const QString& text, int limit);

/** "Away" words for a row: which of the reach strings applies and the number it carries. */
struct AwayWords
{
    enum class Unit
    {
        JustNow,
        Minutes,
        Hours,
        Days,
        LongAgo,
    };

    Unit unit = Unit::JustNow;
    qint64 amount = 0;

    static AwayWords of(qint64 secondsAgo);
};

} // namespace Air
