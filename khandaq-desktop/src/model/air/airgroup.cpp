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

#include "airgroup.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airmodel.h"
#include "src/model/names/namerules.h"
#include "src/persistence/emojirules.h"
#include "src/persistence/emojishown.h"

#include <QHash>
#include <QRegularExpression>
#include <QSet>

#include <algorithm>
#include <limits>
#include <utility>

namespace Air {

int roleRank(GroupRole role)
{
    switch (role) {
    case GroupRole::Founder:
        return 0;
    case GroupRole::Moderator:
        return 1;
    case GroupRole::Member:
        return 2;
    case GroupRole::Observer:
        return 3;
    }
    return 2;
}

bool canSetRole(GroupRole role, GroupRole target, GroupRole actor)
{
    if (role == target || role == GroupRole::Founder || target == GroupRole::Founder) {
        return false;
    }
    switch (actor) {
    case GroupRole::Founder:
        return true;
    case GroupRole::Moderator:
        return target != GroupRole::Moderator && role != GroupRole::Moderator;
    case GroupRole::Member:
    case GroupRole::Observer:
        return false;
    }
    return false;
}

bool canRemove(GroupRole target, GroupRole actor)
{
    switch (actor) {
    case GroupRole::Founder:
        return target != GroupRole::Founder;
    case GroupRole::Moderator:
        return target == GroupRole::Member || target == GroupRole::Observer;
    case GroupRole::Member:
    case GroupRole::Observer:
        return false;
    }
    return false;
}

QString GroupMember::toneKey() const
{
    return publicKey.isEmpty() ? name : publicKey;
}

bool GroupMember::operator==(const GroupMember& other) const
{
    return peerId == other.peerId && name == other.name && handleName == other.handleName
           && publicKey == other.publicKey && role == other.role && online == other.online
           && isSelf == other.isSelf && listed == other.listed && old == other.old;
}

bool KnownMember::operator==(const KnownMember& other) const
{
    return key == other.key && name == other.name && role == other.role && seenMs == other.seenMs;
}

bool seenRecently(qint64 seenMs, qint64 nowMs)
{
    return seenMs > 0 && nowMs - seenMs <= groupRecentMs;
}

QVector<GroupMember> withKnownMembers(QVector<GroupMember> listed,
                                      const QVector<KnownMember>& known, const QString& selfKey,
                                      qint64 nowMs)
{
    return withKnownMembers(std::move(listed), known, QStringList{selfKey}, nowMs);
}

QVector<GroupMember> withKnownMembers(QVector<GroupMember> listed,
                                      const QVector<KnownMember>& known, const QStringList& ownKeys,
                                      qint64 nowMs)
{
    QHash<QString, qint64> seen;
    for (const KnownMember& member : known) {
        seen.insert(member.key.toUpper(), member.seenMs);
    }
    QSet<QString> keys;
    for (GroupMember& member : listed) {
        if (!member.publicKey.isEmpty()) {
            const QString key = member.publicKey.toUpper();
            keys.insert(key);
            member.seenMs = member.isSelf ? 0 : seen.value(key);
        }
    }
    for (const QString& ownKey : ownKeys) {
        if (!ownKey.isEmpty()) {
            keys.insert(ownKey.toUpper());
        }
    }
    for (const KnownMember& member : known) {
        const QString key = member.key.toUpper();
        if (key.isEmpty() || keys.contains(key)) {
            continue;
        }
        keys.insert(key);
        GroupMember unlisted;
        unlisted.peerId = std::numeric_limits<quint32>::max();
        // KHANDAQ (names, 30.11.2026): kept as it came, shown cleaned (NAMES.md §5.3).
        unlisted.name = Names::keptName(member.name, key, Names::Role::Member);
        unlisted.handleName = Names::sanitizeIncomingName(member.name);
        unlisted.publicKey = key;
        unlisted.role = member.role;
        unlisted.online = false;
        unlisted.listed = false;
        unlisted.seenMs = member.seenMs;
        unlisted.old = !seenRecently(member.seenMs, nowMs);
        listed.append(unlisted);
    }
    return listed;
}

QVector<GroupMember> withSharedNamesMarked(QVector<GroupMember> members)
{
    QStringList names;
    QStringList keys;
    for (const GroupMember& member : members) {
        names.append(member.name);
        keys.append(member.publicKey);
    }
    const QStringList shown = Names::withSharedNamesMarked(names, keys);
    for (int i = 0; i < members.size(); ++i) {
        members[i].name = shown.at(i);
    }
    return members;
}

bool isAutomatedTestName(const QString& name)
{
    // Java's String.trim(): every character up to U+0020 off both ends, and nothing else.
    int start = 0;
    int end = name.size();
    while (start < end && name.at(start).unicode() <= 0x20) {
        ++start;
    }
    while (end > start && name.at(end - 1).unicode() <= 0x20) {
        --end;
    }
    const QString n = name.mid(start, end - start);
    // The reference's \s and \d are ASCII only, and its .* takes no line feed.
    static const QRegularExpression numbered(
        QStringLiteral("\\A(?:tt2|uh2)[\\t\\n\\v\\f\\r ]+[0-9]+\\z"),
        QRegularExpression::CaseInsensitiveOption);
    static const QRegularExpression seid(QStringLiteral("\\A0seid0[-_][^\\n]*\\z"),
                                         QRegularExpression::CaseInsensitiveOption);
    static const QRegularExpression venom(QStringLiteral("\\Avenom-ngc[^\\n]*\\z"),
                                          QRegularExpression::CaseInsensitiveOption);
    return numbered.match(n).hasMatch() || n.contains(QStringLiteral("TrifaMaterial"))
           || n.contains(QStringLiteral("envsh")) || n.startsWith(QStringLiteral("zzzzzoffline"))
           || seid.match(n).hasMatch() || venom.match(n).hasMatch();
}

QSet<QString> testClientKeys(const QString& selfKey, const QVector<KnownMember>& listed,
                             const QVector<KnownMember>& known, const QSet<QString>& contacts)
{
    const QString you = selfKey.toUpper();
    QSet<QString> linked;
    for (const QString& contact : contacts) {
        linked.insert(contact.toUpper());
    }
    // The name toxcore lists a member by wins over the one kept.
    QHash<QString, QString> names;
    for (const KnownMember& member : known) {
        if (!member.key.isEmpty()) {
            names.insert(member.key.toUpper(), member.name);
        }
    }
    for (const KnownMember& member : listed) {
        if (!member.key.isEmpty()) {
            names.insert(member.key.toUpper(), member.name);
        }
    }
    QSet<QString> keys;
    for (auto it = names.cbegin(); it != names.cend(); ++it) {
        if (it.key() != you && !linked.contains(it.key()) && isAutomatedTestName(it.value())) {
            keys.insert(it.key());
        }
    }
    return keys;
}

QVector<GroupMember> withoutTestClients(const QVector<GroupMember>& members,
                                        const QSet<QString>& testKeys)
{
    QVector<GroupMember> kept;
    for (const GroupMember& member : members) {
        if (member.isSelf || !testKeys.contains(member.publicKey.toUpper())) {
            kept.append(member);
        }
    }
    return kept;
}

QVector<GroupMember> sortedRoster(QVector<GroupMember> members)
{
    std::stable_sort(members.begin(), members.end(),
                     [](const GroupMember& left, const GroupMember& right) {
                         if (left.old != right.old) {
                             return right.old;
                         }
                         const int leftRank = roleRank(left.role);
                         const int rightRank = roleRank(right.role);
                         if (leftRank != rightRank) {
                             return leftRank < rightRank;
                         }
                         if (left.online != right.online) {
                             return left.online;
                         }
                         if (!left.online && left.seenMs != right.seenMs) {
                             return left.seenMs > right.seenMs;
                         }
                         const int order = compareTitles(left.name, right.name);
                         if (order != 0) {
                             return order < 0;
                         }
                         if (left.publicKey != right.publicKey) {
                             return left.publicKey < right.publicKey;
                         }
                         return left.peerId < right.peerId;
                     });
    return members;
}

QVector<GroupMember> membersWhileOwnNode(QVector<GroupMember> members, bool nodeOnline)
{
    if (!nodeOnline) {
        for (GroupMember& member : members) {
            member.online = member.online && member.isSelf;
        }
    }
    return members;
}

QVector<GroupMember> filteredRoster(const QVector<GroupMember>& members, const QString& query)
{
    const QString folded = fold(query.trimmed());
    if (folded.isEmpty()) {
        return members;
    }
    QVector<GroupMember> kept;
    for (const GroupMember& member : members) {
        if (fold(member.name).contains(folded)) {
            kept.append(member);
        }
    }
    return kept;
}

bool memberWithKey(const QVector<GroupMember>& members, const QString& publicKey, GroupMember* found)
{
    if (publicKey.isEmpty()) {
        return false;
    }
    for (const GroupMember& member : members) {
        if (member.publicKey.compare(publicKey, Qt::CaseInsensitive) == 0) {
            *found = member;
            return true;
        }
    }
    return false;
}

QVector<GroupMember> askable(const QVector<GroupMember>& members, bool founderOnly)
{
    QVector<GroupMember> kept;
    for (const GroupMember& member : members) {
        if (member.isSelf || !member.listed) {
            continue;
        }
        if (member.role == GroupRole::Founder || (!founderOnly && member.role == GroupRole::Moderator)) {
            kept.append(member);
        }
    }
    // Online first: the one who reads it now comes before the founder who is away.
    std::stable_sort(kept.begin(), kept.end(), [](const GroupMember& left, const GroupMember& right) {
        if (left.online != right.online) {
            return left.online;
        }
        return roleRank(left.role) < roleRank(right.role);
    });
    return kept;
}

GroupReach GroupReach::make(int peerCount, int countedMembers, int online, bool connected,
                            GroupPrivacy privacy, bool anyOld)
{
    GroupReach reach;
    reach.total = std::max({peerCount, countedMembers, 1});
    reach.connected = connected;
    reach.online = connected ? std::min(std::max(online, 0), reach.total - 1) : 0;
    reach.open = privacy != GroupPrivacy::InviteOnly;
    reach.anyOld = anyOld;
    return reach;
}

int GroupReach::recipients() const
{
    return total - 1;
}

bool GroupReach::operator==(const GroupReach& other) const
{
    return total == other.total && online == other.online && connected == other.connected
           && open == other.open && anyOld == other.anyOld;
}

bool groupTakesText(int connection, quint32 peerCount)
{
    return connection >= 0 && peerCount > 1 && peerCount != std::numeric_limits<quint32>::max();
}

constexpr qint64 NodeReturn::quietMs;
constexpr qint64 NodeReturn::longestMs;

NodeReturn::NodeReturn(qint64 quiet_, qint64 longest_)
    : quiet{quiet_}
    , longest{longest_}
{
}

void NodeReturn::setOnline(bool online_, qint64 nowMs)
{
    if (online_ == online) {
        return;
    }
    online = online_;
    settling = online;
    backMs = nowMs;
    grewMs = nowMs;
    // The members it confirms from here on are the ones that came back.
    most = 0;
}

void NodeReturn::setMembers(int confirmed, qint64 nowMs)
{
    if (settling && leftMs(nowMs) == 0) {
        settling = false;
    }
    if (confirmed <= most) {
        return;
    }
    if (settling) {
        grewMs = nowMs;
    }
    most = confirmed;
}

bool NodeReturn::isOnline() const
{
    return online;
}

bool NodeReturn::settled(qint64 nowMs) const
{
    return leftMs(nowMs) == 0;
}

qint64 NodeReturn::leftMs(qint64 nowMs) const
{
    if (!online) {
        return -1;
    }
    if (!settling) {
        return 0;
    }
    const qint64 untilLongest = longest - (nowMs - backMs);
    const qint64 untilQuiet = quiet - (nowMs - grewMs);
    return std::max<qint64>(0, std::min(untilLongest, untilQuiet));
}

bool groupPeerReachable(int peerConnection, int groupRelays)
{
    // TOX_CONNECTION_TCP and TOX_CONNECTION_UDP.
    constexpr int tcp = 1;
    constexpr int udp = 2;
    return peerConnection == udp || (peerConnection == tcp && groupRelays > 0);
}

MemberLink memberLinkOf(int peerConnection, int groupRelays)
{
    // TOX_CONNECTION_UDP: a direct path.
    constexpr int udp = 2;
    if (!groupPeerReachable(peerConnection, groupRelays)) {
        return MemberLink::None;
    }
    return peerConnection == udp ? MemberLink::Direct : MemberLink::Relay;
}

GroupHint GroupHint::make(const GroupReach& reach, NetworkState self)
{
    // No amber dot where Send waits instead (sendWaits): nothing waits in transit then.
    GroupHint hint;
    if (!nodeOnline(self)) {
        // KHANDAQ (UX-1, 02.12.2026): our own node first, as in a person's chat and on the phones
        // (head-and-field, "Our own node is off or connecting"). toxcore counts a group connected,
        // and its members online, for a while after the network goes: the line said "All 6 get it
        // now" and Send let a message go that reached nobody. On a restricted network the app
        // keeps connecting, more slowly (C5). KHANDAQ (UX-1, 03.12.2026): what is sent then waits
        // on this computer, in transit, as on the phones.
        hint.kind = self == NetworkState::Offline ? Kind::SelfOffline : Kind::SelfConnecting;
        hint.dot = ComposeHint::Dot::Transit;
    } else if (!reach.connected) {
        hint.kind = Kind::Offline;
        hint.dot = ComposeHint::Dot::None;
    } else if (!reach.open && reach.recipients() == 0 && !reach.anyOld) {
        // Never in an open group: this device may not have seen the others yet.
        hint.kind = Kind::Alone;
        hint.dot = ComposeHint::Dot::None;
    } else if (reach.online == 0) {
        hint.kind = Kind::Nobody;
        hint.dot = ComposeHint::Dot::None;
    } else if (reach.open || (reach.online == reach.recipients() && reach.anyOld)) {
        // KHANDAQ (task 19A, 03.12.2026): someone gets it now; the field says nothing then, so
        // these kinds have no dot. They are still told apart for the dossier and the cases.
        hint.kind = Kind::Open;
    } else if (reach.online == reach.recipients()) {
        // One other member is a case of its own, not a plural form: Russian takes 21 as "one" too.
        hint.kind = reach.recipients() == 1 ? Kind::OneOther : Kind::All;
    } else {
        hint.kind = Kind::Some;
    }
    return hint;
}

bool GroupHint::sendWaits() const
{
    return kind == Kind::Offline || kind == Kind::Alone || kind == Kind::Nobody;
}

bool GroupHint::operator==(const GroupHint& other) const
{
    return kind == other.kind && dot == other.dot;
}

ComposeRight composeRight(GroupRole self, GroupVoice voice)
{
    if (self == GroupRole::Observer) {
        return ComposeRight::Observer;
    }
    switch (voice) {
    case GroupVoice::All:
        return ComposeRight::Write;
    case GroupVoice::Moderators:
        return self == GroupRole::Founder || self == GroupRole::Moderator
                   ? ComposeRight::Write
                   : ComposeRight::ModeratorsOnly;
    case GroupVoice::Founder:
        return self == GroupRole::Founder ? ComposeRight::Write : ComposeRight::FounderOnly;
    }
    return ComposeRight::Write;
}

bool canRenameGroup(GroupRole self, bool topicLocked)
{
    if (self == GroupRole::Observer) {
        return false;
    }
    return !topicLocked || self == GroupRole::Founder || self == GroupRole::Moderator;
}

bool actionRole(MemberAction action, GroupRole* role)
{
    switch (action) {
    case MemberAction::MakeModerator:
        *role = GroupRole::Moderator;
        return true;
    case MemberAction::MakeMember:
        *role = GroupRole::Member;
        return true;
    case MemberAction::MakeObserver:
        *role = GroupRole::Observer;
        return true;
    case MemberAction::Remove:
        break;
    }
    return false;
}

QVector<MemberAction> memberActions(GroupRole target, GroupRole actor)
{
    QVector<MemberAction> actions;
    for (const MemberAction action :
         {MemberAction::MakeModerator, MemberAction::MakeMember, MemberAction::MakeObserver}) {
        GroupRole role = GroupRole::Member;
        if (actionRole(action, &role) && canSetRole(role, target, actor)) {
            actions.append(action);
        }
    }
    if (canRemove(target, actor)) {
        actions.append(MemberAction::Remove);
    }
    return actions;
}

QVector<MemberItem> memberItems(const MemberFacts& member)
{
    QVector<MemberItem> items;
    if (member.self || member.groupLeft) {
        return items;
    }
    // toxcore refuses an observer's private message (gc_send_private_message).
    if (member.listed && member.selfRole != GroupRole::Observer) {
        items.append(MemberItem::Write);
    }
    if (member.contact) {
        items.append(MemberItem::Open);
    } else if (member.key
               && GroupHiddenList::offersContact(member.listHidden,
                                                 GroupHiddenList::isManager(member.role))) {
        items.append(MemberItem::Add);
    }
    if (member.contact && member.id) {
        items.append(MemberItem::CopyId);
    }
    if (member.key) {
        items.append(member.muted ? MemberItem::Unmute : MemberItem::Mute);
        items.append(member.hidden ? MemberItem::Show : MemberItem::Hide);
        items.append(MemberItem::Details);
    }
    if (!member.contact && isAutomatedTestName(member.name)) {
        items.append(MemberItem::BotInfo);
    }
    if (member.listed) {
        for (const MemberAction action : memberActions(member.role, member.selfRole)) {
            switch (action) {
            case MemberAction::MakeModerator:
                items.append(MemberItem::MakeModerator);
                break;
            case MemberAction::MakeMember:
                items.append(MemberItem::MakeMember);
                break;
            case MemberAction::MakeObserver:
                items.append(MemberItem::MakeObserver);
                break;
            case MemberAction::Remove:
                items.append(MemberItem::Remove);
                break;
            }
        }
    }
    return items;
}

bool memberPageShowsKey(const MemberFacts& member)
{
    return memberItems(member).contains(MemberItem::Details) && !member.contact;
}

bool memberItemAction(MemberItem item, MemberAction* action)
{
    switch (item) {
    case MemberItem::MakeModerator:
        *action = MemberAction::MakeModerator;
        return true;
    case MemberItem::MakeMember:
        *action = MemberAction::MakeMember;
        return true;
    case MemberItem::MakeObserver:
        *action = MemberAction::MakeObserver;
        return true;
    case MemberItem::Remove:
        *action = MemberAction::Remove;
        return true;
    case MemberItem::Write:
    case MemberItem::Open:
    case MemberItem::Add:
    case MemberItem::CopyId:
    case MemberItem::Mute:
    case MemberItem::Unmute:
    case MemberItem::Hide:
    case MemberItem::Show:
    case MemberItem::Details:
    case MemberItem::BotInfo:
        break;
    }
    return false;
}

QString cleanGroupName(const QString& text)
{
    static const QRegularExpression space(QStringLiteral("\\s+"));
    return QString(text).replace(space, QStringLiteral(" ")).trimmed();
}

QString groupShownText(const QString& raw)
{
    const QString drawn = EmojiShown::drawn(Names::sanitizeDisplayText(raw));
    return EmojiRules::isBlank(drawn) ? QString() : drawn.trimmed();
}

QString groupLinkName(const QByteArray& chatId, const QString& topic, const QString& name,
                      const QString& kept)
{
    if (Community::isCommunity(chatId)) {
        return QString::fromLatin1(Community::name);
    }
    for (const QString& text : {topic, name, kept}) {
        const QString shown = groupShownText(text);
        if (!shown.isEmpty()) {
            return shown;
        }
    }
    return QString();
}

int groupNameOverflow(const QString& text)
{
    const int bytes = cleanGroupName(text).toUtf8().size();
    return bytes > groupNameLimitBytes ? bytes - groupNameLimitBytes : 0;
}

bool InviteCandidate::canInvite() const
{
    return friendId >= 0 && !alreadyMember;
}

bool InviteCandidate::operator==(const InviteCandidate& other) const
{
    return friendId == other.friendId && publicKey == other.publicKey && name == other.name
           && online == other.online && alreadyMember == other.alreadyMember;
}

QVector<InviteCandidate> arrangedInvites(QVector<InviteCandidate> candidates, const QString& query)
{
    const QString folded = fold(query.trimmed());
    if (!folded.isEmpty()) {
        QVector<InviteCandidate> kept;
        for (const InviteCandidate& candidate : candidates) {
            if (fold(candidate.name).contains(folded)) {
                kept.append(candidate);
            }
        }
        candidates = kept;
    }
    std::stable_sort(candidates.begin(), candidates.end(),
                     [](const InviteCandidate& left, const InviteCandidate& right) {
                         if (left.canInvite() != right.canInvite()) {
                             return left.canInvite();
                         }
                         if (left.online != right.online) {
                             return left.online;
                         }
                         const int order = compareTitles(left.name, right.name);
                         if (order != 0) {
                             return order < 0;
                         }
                         return left.publicKey < right.publicKey;
                     });
    return candidates;
}

} // namespace Air
