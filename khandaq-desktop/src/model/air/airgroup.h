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

#include "src/model/air/airconversation.h"

#include <QString>
#include <QStringList>
#include <QSet>
#include <QVector>

/**
 * What the group screens (E13 to E15) say and allow, apart from any widget: who is in a group and
 * in what order, who gets a message right now, who may write, and what the founder and the
 * moderators may change. A port of khandaq-ios/Antidote/AirGroupModel.swift with the same rules:
 * the protocol is NGC as it is, the client asks toxcore before acting, and these values only decide
 * what to show.
 */
namespace Air {

/** The roles of an NGC group, founder first. */
enum class GroupRole
{
    Founder,
    Moderator,
    Member,
    Observer,
};

/** Who may write: everyone above observer, the moderators and the founder, or the founder alone. */
enum class GroupVoice
{
    All,
    Moderators,
    Founder,
};

/** Who can join: only people a member invites, or anyone who has the group key. */
enum class GroupPrivacy
{
    InviteOnly,
    Open,
    /**
     * KHANDAQ (inbox #105): the group's state has not come. The counts take it as open, better no
     * number than a wrong one (docs/MEMBERS.md). toxcore itself says open until then (GI_PUBLIC).
     */
    Unknown,
};

/** Founder 0, moderator 1, member 2, observer 3. */
int roleRank(GroupRole role);

/**
 * Whether actor may give target the role role: the founder gives any role but founder to anyone
 * else; a moderator moves members and observers between those two roles.
 */
bool canSetRole(GroupRole role, GroupRole target, GroupRole actor);

/** Whether actor may remove a member with the role target from the group. */
bool canRemove(GroupRole target, GroupRole actor);

/** A member of a group as the group screens show them. */
struct GroupMember
{
    quint32 peerId = 0;
    /** The name shown: cleaned, a contact's as the contacts show it (NAMES.md §5). */
    QString name;
    /**
     * KHANDAQ (names, 30.11.2026): the name the member gave themselves in the group, cleaned,
     * which every client derives the @handle from (NAMES.md §4); empty for none. A member made
     * without it takes the handle from the shown name.
     */
    QString handleName;
    /** The member's key in this group (NGC keys are per group), upper-case hex; empty if unknown. */
    QString publicKey;
    GroupRole role = GroupRole::Member;
    bool online = false;
    bool isSelf = false;
    /**
     * KHANDAQ (inbox #50, parity with iOS 29.11): whether toxcore lists the member now. Only a
     * listed member has a peer number, and with it the actions on them and private messages; the
     * others are members this device knew (KnownMember), offline until they reconnect.
     */
    bool listed = true;
    /**
     * KHANDAQ (inbox #105): when this device saw the member in the group last (KnownMember), 0 for
     * never: the order of those offline. No row says it, so operator== leaves it out.
     */
    qint64 seenMs = 0;
    /** KHANDAQ (inbox #105): not listed and not seen recently (seenRecently): in no count. */
    bool old = false;

    /** Where the tone and the initials come from: the key when it is known, else the name. */
    QString toneKey() const;
    bool operator==(const GroupMember& other) const;
};

/**
 * KHANDAQ (inbox #50, parity with iOS 29.11): a member this device knew in a group, by their key in
 * it, which stays while peer numbers change: the name they had last (empty while they had none),
 * their role, and when toxcore listed them, in milliseconds since 1970. After a start toxcore lists
 * only the members who have reconnected, and a group of 19 read 7 and grew back slowly; the others
 * come from here (withKnownMembers). Air::LocalStore keeps them.
 */
struct KnownMember
{
    /** 64 hexadecimal characters in upper case. */
    QString key;
    QString name;
    GroupRole role = GroupRole::Member;
    qint64 seenMs = 0;

    bool operator==(const KnownMember& other) const;
};

/**
 * KHANDAQ (inbox #105, docs/MEMBERS.md): how long a member toxcore does not list any more still
 * counts as one of the group.
 */
constexpr qint64 groupRecentMs = 30LL * 24 * 60 * 60 * 1000;

/**
 * Whether a member seen last at seenMs was seen within groupRecentMs, its last millisecond
 * included, or in the future (a clock moved back). One never seen (0) was not.
 */
bool seenRecently(qint64 seenMs, qint64 nowMs);

/**
 * KHANDAQ (inbox #50): the members toxcore lists now, and after them each known member it does not
 * list: offline, with no peer number (listed false), under the name they had last, else the start
 * of their key. A key listed now, or selfKey, is not added again, so you count once. KHANDAQ (inbox
 * #105): each has the date they are known with, and one not listed is old unless seen recently.
 */
QVector<GroupMember> withKnownMembers(QVector<GroupMember> listed,
                                      const QVector<KnownMember>& known, const QString& selfKey,
                                      qint64 nowMs);
/**
 * KHANDAQ (inbox #74): the same with every key of ours in the group, the one it knows us by now
 * and those we had in it before (Core::getGroupPreviousSelfKeys): none of them is a member.
 */
QVector<GroupMember> withKnownMembers(QVector<GroupMember> listed,
                                      const QVector<KnownMember>& known,
                                      const QStringList& ownKeys, qint64 nowMs);

/** From this many members on, the dossier offers a search by name. */
constexpr int groupSearchFrom = 20;

/**
 * KHANDAQ (names, 30.11.2026, audit D-3): each member whose name is another's, or looks like it
 * (Names::sharedNameKey), shows the end of their key too, "Isa #A1B2C3" (NAMES.md §5.5). Names are
 * cleaned.
 */
QVector<GroupMember> withSharedNamesMarked(QVector<GroupMember> members);

/**
 * The old ones after all the others (KHANDAQ, inbox #105); in both parts by role, then the ones
 * online now, then, offline, the most recently seen, then by name, by key, by peer number.
 */
QVector<GroupMember> sortedRoster(QVector<GroupMember> members);

/**
 * KHANDAQ (GRP-11, docs/GROUP-SETTINGS.md section 7, rule 6): a name of an automated test client in
 * a public group (Android's HelperGroup.is_automated_test_name, the `bot` cases): with the characters
 * up to U+0020 off both ends, "tt2" or "uh2" (any case), white space and ASCII digits; "TrifaMaterial"
 * or "envsh" anywhere; "zzzzzoffline" at the start; "0seid0" (any case) and a hyphen or an underscore
 * at the start; "venom-ngc" (any case) at the start.
 */
bool isAutomatedTestName(const QString& name);

/**
 * KHANDAQ (GRP-11, docs/MEMBERS.md v2, "Automated test clients"): the keys of the test clients among
 * a group's members, upper case: not selfKey, not a member the group exchange links to a contact
 * (contacts), whose name is a test client's: the name toxcore lists them by (listed), else the one
 * kept (known). A test client is left out as a gone key is: in no part of the list and no number.
 */
QSet<QString> testClientKeys(const QString& selfKey, const QVector<KnownMember>& listed,
                             const QVector<KnownMember>& known, const QSet<QString>& contacts);

/** The members but those whose key is one of testKeys (testClientKeys): the list and its numbers. */
QVector<GroupMember> withoutTestClients(const QVector<GroupMember>& members,
                                        const QSet<QString>& testKeys);

/**
 * KHANDAQ (UX-1, 03.12.2026): the members as this device may say them while our own node is online
 * or not (Air::nodeOnline). Not online, nobody but us is online: toxcore counts the members online
 * for a while after the network goes, and nothing of their presence is known then
 * (head-and-field, "Our own node is off or connecting").
 */
QVector<GroupMember> membersWhileOwnNode(QVector<GroupMember> members, bool nodeOnline);

/** The members whose name holds the query, ignoring case and marks; all of them for no query. */
QVector<GroupMember> filteredRoster(const QVector<GroupMember>& members, const QString& query);

/**
 * KHANDAQ (0.2.58): the member whose key is publicKey, in any case of the hex digits, into found;
 * false when no member has it, or for an empty key.
 */
bool memberWithKey(const QVector<GroupMember>& members, const QString& publicKey, GroupMember* found);

/**
 * Whom someone who may not write can ask for the right to: the founder alone when only the
 * founder writes, otherwise the moderators and the founder; online first. KHANDAQ (inbox #50): only
 * the ones toxcore lists now, as a private message goes to them alone.
 */
QVector<GroupMember> askable(const QVector<GroupMember>& members, bool founderOnly);

/**
 * How many are in the group and how many get a message now: the line under the header and the
 * hint under the field. The count is toxcore's peer count, which includes you, or the members
 * counted here when that is larger; online counts the others, and nobody is online while the group
 * is not connected. KHANDAQ (inbox #105, docs/MEMBERS.md): the old ones (GroupMember::old) are in
 * no count, and of a group that is open no count of its members is said: there is none two devices
 * would agree on.
 */
struct GroupReach
{
    int total = 1;
    int online = 0;
    bool connected = false;
    /** Not known to be by invitation only. */
    bool open = false;
    /** Some of the members are old. */
    bool anyOld = false;

    static GroupReach make(int peerCount, int countedMembers, int online, bool connected,
                           GroupPrivacy privacy = GroupPrivacy::InviteOnly, bool anyOld = false);
    /** Everyone a message is for: the members but you. */
    int recipients() const;
    bool operator==(const GroupReach& other) const;
};

/**
 * Whether a text sent to the group now reaches someone, as toxcore has it at the moment of sending:
 * connection is tox_group_is_connected of this fork (-1 disconnected, 0 connecting, 1 connected),
 * peerCount is tox_group_peer_count, which counts you too and is UINT32_MAX when it fails.
 * tox_group_send_message sends to the members toxcore confirmed, and succeeds with none: what
 * counts is someone confirmed besides you. Connected alone is not enough: toxcore calls a group
 * connected at its first sync response, before it confirmed anyone, and keeps it so after every
 * member timed out; a group just made is connected with its founder alone. Connecting is enough
 * with members: a founder's group back from the save stays connecting while they reach it, for it
 * asks nobody for a sync, and the group's page counts it connected then (GroupChatForm). The rule
 * of iOS (0.2.56).
 */
bool groupTakesText(int connection, quint32 peerCount);

/**
 * KHANDAQ (UX-1, 03.12.2026, #109): when what waited on this device while our own node was not
 * online may go into a group. toxcore sends a group packet only to the members it has confirmed at
 * that moment, and they come back one by one once our node is: on Android a text went 2 s after the
 * node was back, most likely before the founder was among them, and the founder never got it.
 * What waits goes once the count of the confirmed members has not grown past the most it was since
 * the node came back for quietMs, or longestMs after the node came back, whichever comes first: a
 * member who left and came back is no member who came, as on iOS and Android. A member who comes
 * after that holds nothing back. Times are milliseconds of a steady clock. Online, and settled,
 * until told otherwise.
 */
class NodeReturn
{
public:
    static constexpr qint64 quietMs = 3000;
    static constexpr qint64 longestMs = 15000;

    explicit NodeReturn(qint64 quiet = quietMs, qint64 longest = longestMs);
    /**
     * Our own node is online or not at nowMs (tox_self_get_connection_status); the same again
     * changes nothing.
     */
    void setOnline(bool online, qint64 nowMs);
    /**
     * toxcore confirms this many members of the group at nowMs (us included or not, the same way
     * each time).
     */
    void setMembers(int confirmed, qint64 nowMs);
    bool isOnline() const;
    /** Whether what waits may go at nowMs: our node is online, and the members came back. */
    bool settled(qint64 nowMs) const;
    /**
     * How long from nowMs until settled with no member more: 0 once it is, -1 while our node is
     * not online.
     */
    qint64 leftMs(qint64 nowMs) const;

private:
    qint64 quiet;
    qint64 longest;
    bool online = true;
    /** Since the node came back, until it settled: members who come put it off. */
    bool settling = false;
    qint64 backMs = 0;
    qint64 grewMs = 0;
    /**
     * The most members confirmed since our node came back: one more than it is a member who came,
     * one who left and came back is not.
     */
    int most = 0;
};

/**
 * Whether a member of a group is reachable now, for the counts of the group's page: peerConnection
 * is tox_group_peer_get_connection_status (a TOX_CONNECTION value), groupRelays the TCP relays the
 * groups are connected to (NetworkDiagnostics::groupRelayCount). toxcore says UDP while direct
 * packets came from the member in the last 16 s (its pings come every 12), and TCP for every
 * member it has no direct path to, with or without a relay to reach them through: without one, it
 * has no path to them at all, and what it sends them waits until they time out.
 */
bool groupPeerReachable(int peerConnection, int groupRelays);

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 5): how this computer reaches a member now,
 * which the member's own page says under Link in the words of a contact's dossier.
 */
enum class MemberLink
{
    /** Not reachable now (groupPeerReachable): the page shows no Link. */
    None,
    /** UDP: "Direct, with no relay." */
    Direct,
    /** TCP through a relay of the groups: "Via a relay. ..." */
    Relay,
};

/** The link of a member, read as groupPeerReachable reads its arguments. */
MemberLink memberLinkOf(int peerConnection, int groupRelays);

/**
 * Who gets a message of a group sent now. KHANDAQ (task 19A, 03.12.2026, docs/MEMBERS.md): the
 * line under the field says only the kinds that keep it from going (Offline, Alone, Nobody) and our
 * own node away; the kinds that someone gets it (OneOther, All, Some, Open) are said in the dossier.
 */
struct GroupHint
{
    enum class Kind
    {
        /** No connection to the group. */
        Offline,
        /**
         * Our own node looks for the network: a message waits in transit and goes on its own
         * (KHANDAQ UX-1, 03.12.2026), as in a person's chat.
         */
        SelfConnecting,
        /** This computer has no network: a message waits in transit and goes on its own. */
        SelfOffline,
        /** Nobody else is in the group yet. */
        Alone,
        /** Nobody else is online. */
        Nobody,
        /** The one other member is online. */
        OneOther,
        /** Every other member is online. */
        All,
        /** Some of the others are online. */
        Some,
        /**
         * KHANDAQ (inbox #105): some are online, and of how many is not said: the group is open, or
         * everyone counted is online and there are old members.
         */
        Open,
    };

    Kind kind = Kind::Offline;
    ComposeHint::Dot dot = ComposeHint::Dot::None;

    /**
     * While our own node is not online (self, Air::nodeOnline), the line says so first, whatever
     * toxcore still counts of the group: nothing of the members' presence is known then (KHANDAQ
     * UX-1, 02.12.2026; it used to keep a group's own words while toxcore counted it connected).
     * KHANDAQ (UX-1, 03.12.2026): and what is sent then waits in transit, with the dot of waiting,
     * and goes once our node is back (GroupMessageDispatcher::setSelfOnline): Send lets nothing go.
     */
    static GroupHint make(const GroupReach& reach, NetworkState self = NetworkState::Direct);
    /**
     * Whether Send waits, for want of anyone to get the message: no connection to the group while
     * our own node is online, nobody else in the group, or nobody else online. NGC keeps no
     * history, and this client serves none to members who come online, so a message sent then
     * would reach nobody (the phones differ here: they keep and sync group history). One that gets to toxcore all the same, as the last member leaves,
     * waits on this device until the group takes it (groupTakesText, GroupMessageDispatcher).
     */
    bool sendWaits() const;
    bool operator==(const GroupHint& other) const;
};

/** Whether you may write in the group now. Observers never may; the voice state can narrow it. */
enum class ComposeRight
{
    Write,
    Observer,
    ModeratorsOnly,
    FounderOnly,
};

ComposeRight composeRight(GroupRole self, GroupVoice voice);

/**
 * KHANDAQ (inbox #13, 27.11): whether you may rename the group, which sets its topic, as toxcore
 * decides it (gc_set_topic): an observer never; while the topic lock is on, as toxcore makes a
 * group, the founder and the moderators only; while it is off, everyone else. The rule of Android
 * (AirGroupSettingsModel.canEditTopic).
 */
bool canRenameGroup(GroupRole self, bool topicLocked);

/** What the founder or a moderator can do to one member, in the order of the menu. */
enum class MemberAction
{
    MakeModerator,
    MakeMember,
    MakeObserver,
    Remove,
};

/** The actions on target that actor may take, by the rules above. */
QVector<MemberAction> memberActions(GroupRole target, GroupRole actor);

/** The role a role action gives; false for Remove. */
bool actionRole(MemberAction action, GroupRole* role);

/**
 * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 2): an item of the menu of a member, from
 * their row in the group's dossier and from their name in the group's chat, in the order of the menu.
 */
enum class MemberItem
{
    Write,
    Open,
    Add,
    CopyId,
    Mute,
    Unmute,
    Hide,
    Show,
    Details,
    BotInfo,
    MakeModerator,
    MakeMember,
    MakeObserver,
    Remove,
};

/** What the menu of a member reads of them: the `member` of a `menu` case of the vectors. */
struct MemberFacts
{
    /** Our own row, or a key this device had in the group before (rule 1). */
    bool self = false;
    /** A row of a group we left (section 8, rule 1). */
    bool groupLeft = false;
    /** toxcore lists the member now, with a peer number. */
    bool listed = false;
    /** Their key is known. */
    bool key = false;
    /** The member is a contact (DESIGN-contact-ids.md). */
    bool contact = false;
    /** An ID of theirs is known (DESIGN-contact-ids.md section 2). */
    bool id = false;
    bool muted = false;
    bool hidden = false;
    /** The name they gave themselves, which isAutomatedTestName reads. */
    QString name;
    GroupRole role = GroupRole::Member;
    GroupRole selfRole = GroupRole::Member;
    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 22): the founder or a moderator hid
     * the group's list from us: Add to contacts is offered for the founder and the moderators alone.
     */
    bool listHidden = false;
};

/**
 * The items of the menu of a member, by rule 2: Write privately while toxcore lists them and our role
 * is not observer; Open the conversation for a contact, Add to contacts for anyone else whose key is
 * known (KHANDAQ task 46, GRP-31: but an ordinary member of a list hidden from us, listHidden);
 * Copy ID for a contact whose ID is known; Mute or Unmute, Hide or Show and Key and link
 * while their key is known; What is this bot? for a test client who is not a contact; the role
 * actions and Remove of rule 3 (memberActions) while toxcore lists them. Nothing for our own row and
 * for every row of a group we left (rule 1): a menu with no item does not open.
 */
QVector<MemberItem> memberItems(const MemberFacts& member);

/**
 * Rule 5: whether the member's own page shows their key in this group with its sentence and Copy
 * key: while they are not a contact, a contact being a confirmed link (DESIGN-contact-ids.md
 * section 2, docs/DESIGN-group-member-proof.md section 6), whose page has Open the conversation and
 * Copy ID of rule 2 in its place. A row with no Key and link (rule 1, or no key) has no page.
 */
bool memberPageShowsKey(const MemberFacts& member);

/** The action of rule 3 an item takes; false for the other items. */
bool memberItemAction(MemberItem item, MemberAction* action);

/**
 * NGC carries at most 1372 bytes in one group message (TOX_GROUP_MAX_MESSAGE_LENGTH) and toxcore
 * refuses a longer one instead of cutting it. The field of the group counts down its last tenth
 * (composeRoom) and a longer text goes in parts, cut at this limit (GroupMessageDispatcher); a
 * private message to a member is one message of one byte less (groupPrivateMessageLimitBytes),
 * so its Send waits over that.
 */
constexpr int groupMessageLimitBytes = 1372;

/**
 * KHANDAQ (30.11.2026): a private message to a member holds 1371 bytes, not 1372. toxcore sends
 * the byte of its type before the text, and every released toxcore counts that byte too when the
 * message arrives (handle_gc_private_message: 1 + 1372 > TOX_GROUP_MAX_MESSAGE_LENGTH). The sender
 * takes 1372 bytes, but the member never takes them: nothing is confirmed, the packet goes again
 * and holds back all that follows it, and about 58 s later the sender drops the member with all
 * it sent them since. The private Send waits over this limit (AirPrivateThread), and Core sends
 * nothing longer (Core::sendGroupPrivateMessage).
 */
constexpr int groupPrivateMessageLimitBytes = groupMessageLimitBytes - 1;

/** NGC takes at most 48 bytes of a group name (TOX_GROUP_MAX_GROUP_NAME_LENGTH). */
constexpr int groupNameLimitBytes = 48;

/** One line: a pasted line break or a run of spaces becomes one space, and the ends are trimmed. */
QString cleanGroupName(const QString& text);

/**
 * KHANDAQ (GRP-30): a group's name or topic as it is shown (docs/NAMES.md section 8), display-safe
 * and without the emoji the rules hide (docs/DESIGN-emoji.md); empty when nothing visible is left
 * of it, an emoji the app never draws or invisible points alone (Android group_display_text).
 */
QString groupShownText(const QString& raw);

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 5): the name the link of a group carries, as Android
 * names a group (HelperGroup.get_effective_group_title): its topic as toxcore holds it, else its
 * name there, else the name this device kept, the first that groupShownText leaves something of;
 * else none. Khandaq Community goes by its own name (Air::Community::name), whatever its topic.
 */
QString groupLinkName(const QByteArray& chatId, const QString& topic, const QString& name,
                      const QString& kept);

/** 0 while the cleaned name fits; otherwise the bytes over the limit. */
int groupNameOverflow(const QString& text);

/** A contact on the invitation lists of New group and the group dossier. */
struct InviteCandidate
{
    /** Tox's friend number; negative when there is none. */
    int friendId = -1;
    QString publicKey;
    QString name;
    bool online = false;
    /**
     * KHANDAQ (29.11.2026, inbox #70): in the group already, as the client knows it
     * (Air::RosterMembers::hasContact): the row stays, says so, and cannot be chosen.
     */
    bool alreadyMember = false;

    /**
     * Any contact with a friend number who is not in the group already. tox_group_invite_friend
     * goes over the friend connection, so the invitation of a contact offline now waits on this
     * device and goes once they are online (KHANDAQ 0.2.60; before, only those online could be
     * chosen).
     */
    bool canInvite() const;
    bool operator==(const InviteCandidate& other) const;
};

/** KHANDAQ (0.2.60): how a round of invitations went. */
struct InviteTally
{
    /** Sent now. */
    int sent = 0;
    /** Kept until the contact is online (or the group connected again). */
    int later = 0;
    /** The group or the contact is gone. */
    int refused = 0;
};

/** Those online first, then by name; a query keeps the names that hold it. */
QVector<InviteCandidate> arrangedInvites(QVector<InviteCandidate> candidates, const QString& query);

} // namespace Air
