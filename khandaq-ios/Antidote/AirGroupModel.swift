// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

// What the group screens say and allow, apart from any view: who is in the group and in what order,
// who gets a message right now, who may write, and what the founder and the moderators may change.
// The rules mirror NGC (toxcore): the client asks the submanager before acting, these only decide what
// to show.

/// A member of a group as the group screens show them.
struct AirGroupMember: Equatable {
    let peerId: UInt32
    let name: String
    /// The member's key in this group (NGC keys are per group), uppercase hex; empty when unknown.
    let publicKey: String
    let role: OCTToxGroupRole
    let isOnline: Bool
    /// When this device last saw the member online, 0 when it never did.
    let lastSeen: TimeInterval
    let isSelf: Bool
    /// KHANDAQ (names, docs/NAMES.md §4): the member's cleaned name, "" when they have none of their own and `name` is
    /// the label of their key, the one their handle is made of; nil where a list was made without it (`name` then).
    /// `name` may carry " #A1B2C3" when another member has the same name (§5.5).
    var cleanName: String? = nil
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 2): what shows of the member's presence is approximate
    /// (OnlineSeenNow.member): no dot, the words of 12.7, and a place among the ones offline without a date. `isOnline`
    /// stays the connection, which the counts, the hints and what may be sent go by. Never your own row.
    var approximate = false

    /// Shown as online: with the dot and the word "online", first among the ones of their role.
    var showsOnline: Bool {
        return isOnline && !approximate
    }

    /// The online dot on the member's tile (PRS-01; PRS-02, docs/DESIGN-online-badge.md 12.6): shown as online, and
    /// never on your own tile.
    var showsDot: Bool {
        return showsOnline && !isSelf
    }

    /// When the member was last seen as the list orders them: none of somebody approximate.
    var shownLastSeen: TimeInterval {
        return approximate ? 0 : lastSeen
    }

    /// The key the member's tone and initials come from: the group key when known, else the name.
    var toneKey: String {
        return publicKey.isEmpty ? name : publicKey
    }

    /// KHANDAQ (inbox #50): the peer id of a member toxcore does not list now, one this device knew from before: after
    /// a start toxcore lists only the members that have reconnected. toxcore never gives this id to a peer.
    static let unlistedPeerId = UInt32.max

    /// Whether toxcore lists the member now: only a listed member has a peer id, and with it a sheet and private
    /// messages. The others are offline until they reconnect.
    var isListed: Bool {
        return peerId != AirGroupMember.unlistedPeerId
    }

    /// Who the member is from one list of the members to the next: the key, which stays, while the peer id changes
    /// and the members toxcore does not list share one.
    var identity: String {
        return publicKey.isEmpty ? "#\(peerId)" : publicKey
    }

    /// The same member, online or not and seen then.
    func with(isOnline: Bool, lastSeen: TimeInterval) -> AirGroupMember {
        return AirGroupMember(peerId: peerId, name: name, publicKey: publicKey, role: role, isOnline: isOnline,
                              lastSeen: lastSeen, isSelf: isSelf, cleanName: cleanName, approximate: approximate)
    }

    /// KHANDAQ (PRS-02): the same member, their presence shown `approximately` or exactly; your own row stays exact.
    func shown(approximately: Bool) -> AirGroupMember {
        var member = self
        member.approximate = approximately && !isSelf
        return member
    }
}

enum AirGroupRoles {
    /// Founder first, observers last.
    static func rank(_ role: OCTToxGroupRole) -> Int {
        switch role {
            case .founder:
                return 0
            case .moderator:
                return 1
            case .user:
                return 2
            case .observer:
                return 3
        }
    }

    /// The role as a member list says it: "founder", "moderator", "member", "observer".
    static func name(_ role: OCTToxGroupRole) -> String {
        switch role {
            case .founder:
                return String(localized: "air_group_role_founder")
            case .moderator:
                return String(localized: "air_group_role_moderator")
            case .user:
                return String(localized: "air_group_role_user")
            case .observer:
                return String(localized: "air_group_role_observer")
        }
    }

    /// "Your role" in the dossier: what this role may do, in one or two sentences. KHANDAQ (02.12.2026, GRP-05): a
    /// member of a group whose founder left the writing to the moderators or to themselves reads it, so the line says
    /// that in the words of the bar in place of the field (`AirGroupComposeRight.readOnlyText`), not that they write in
    /// the group. The founder, a moderator and an observer keep their sentences whoever writes, as on Android and the
    /// desktop (design/DESIGN.md, Your role).
    static func explanation(_ role: OCTToxGroupRole, voiceState: OCTToxGroupVoiceState) -> String {
        switch role {
            case .founder:
                return String(localized: "air_group_you_founder")
            case .moderator:
                return String(localized: "air_group_you_moderator")
            case .user:
                return AirGroupComposeRight.make(selfRole: role, voiceState: voiceState).readOnlyText
                    ?? String(localized: "air_group_you_user")
            case .observer:
                return String(localized: "air_group_you_observer")
        }
    }

    /// Whether `actor` may give `target` the role `role`: the founder gives any role but founder to
    /// anyone else; a moderator moves members and observers between those two roles.
    static func canSet(_ role: OCTToxGroupRole, on target: OCTToxGroupRole, by actor: OCTToxGroupRole) -> Bool {
        guard role != target, role != .founder, target != .founder else {
            return false
        }
        switch actor {
            case .founder:
                return true
            case .moderator:
                return target != .moderator && role != .moderator
            case .user, .observer:
                return false
        }
    }

    /// Whether `actor` may remove a member with the role `target` from the group.
    static func canKick(_ target: OCTToxGroupRole, by actor: OCTToxGroupRole) -> Bool {
        switch actor {
            case .founder:
                return target != .founder
            case .moderator:
                return target == .user || target == .observer
            case .user, .observer:
                return false
        }
    }
}

/// The members in the order of the dossier: by role, then the ones online now, then, of those offline, the most
/// recently seen, then by name, then by key (docs/MEMBERS.md, "The list"). KHANDAQ (PRS-02, docs/DESIGN-online-badge.md
/// 12.6, rule 5): somebody whose presence shows approximately stands as somebody offline without a date, after those
/// with one, by name: neither their link nor their time moves them.
enum AirGroupRoster {
    /// From this many members on, the dossier offers a search by name. They are every member the group has, the ones
    /// offline too (inbox #55): counted by the members toxcore listed, the field went away at 20 members when one of
    /// them went offline.
    static let searchThreshold = 20

    /// Whether the dossier offers the search by name: from `searchThreshold` members on, and, once it has offered it,
    /// until the screen closes, so that a member who leaves does not take the field away from under a search.
    static func offersSearch(memberCount: Int, offeredBefore: Bool) -> Bool {
        return offeredBefore || memberCount >= searchThreshold
    }

    static func sorted(_ members: [AirGroupMember]) -> [AirGroupMember] {
        return members.sorted { left, right in
            let leftRank = AirGroupRoles.rank(left.role)
            let rightRank = AirGroupRoles.rank(right.role)
            if leftRank != rightRank {
                return leftRank < rightRank
            }
            if left.showsOnline != right.showsOnline {
                return left.showsOnline
            }
            // KHANDAQ (inbox #105): the ones online by name; when this device saw them says nothing of them.
            if !left.showsOnline && left.shownLastSeen != right.shownLastSeen {
                return left.shownLastSeen > right.shownLastSeen
            }
            let order = left.name.localizedStandardCompare(right.name)
            if order != .orderedSame {
                return order == .orderedAscending
            }
            if left.identity != right.identity {
                return left.identity < right.identity
            }
            return left.peerId < right.peerId
        }
    }

    /// The members whose name contains the query, ignoring case and diacritics.
    static func filtered(_ members: [AirGroupMember], query: String) -> [AirGroupMember] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return members
        }
        return members.filter {
            $0.name.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive]) != nil
        }
    }

    /// The moderators and the founder, in the order of the dossier.
    static func moderators(_ members: [AirGroupMember]) -> [AirGroupMember] {
        return sorted(members.filter { !$0.isSelf && ($0.role == .moderator || $0.role == .founder) })
    }

    /// Whom the button under a read-only bar writes to, privately: the moderators and the founder
    /// where only they write, the founder alone where only the founder writes (as the desktop asks),
    /// and nobody for an observer, whose private messages toxcore refuses.
    static func askable(_ members: [AirGroupMember], right: AirGroupComposeRight) -> [AirGroupMember] {
        // A private message goes only to a member toxcore lists now (inbox #50).
        let listed = members.filter { $0.isListed }
        switch right {
            case .moderatorsOnly:
                return moderators(listed)
            case .founderOnly:
                return moderators(listed).filter { $0.role == .founder }
            case .write, .observer:
                return []
        }
    }

    /// The second line of a member row: the role, then "online" or how long ago this device saw them.
    /// A moderator or the founder to ask for the right to write, in the sheet of the read-only bar: the name isolated
    /// before the words of their status (UX-1, CNT-09).
    static func askLine(for member: AirGroupMember, now: TimeInterval) -> String {
        return NameDisplay.isolate(member.name) + ", " + statusLine(for: member, now: now)
    }

    static func statusLine(for member: AirGroupMember, now: TimeInterval) -> String {
        return String(localized: "air_group_member_status_format", AirGroupRoles.name(member.role), presenceLine(for: member, now: now))
    }

    /// The presence alone: "online", or how long ago this device saw them. KHANDAQ (redesign v2, C06): the second line
    /// of the kit's member row, whose role stands at its end (AirGroupMemberRow). KHANDAQ (PRS-02, docs/DESIGN-online-badge.md
    /// 12.7): the approximate words of somebody whose presence shows approximately.
    static func presenceLine(for member: AirGroupMember, now: TimeInterval) -> String {
        if member.approximate {
            return OnlineSeenWords.of(online: member.isOnline,
                                      secondsAgo: member.lastSeen > 0 ? now - member.lastSeen : nil).text
        }
        if member.isOnline {
            return String(localized: "air_reach_live")
        }
        if member.lastSeen > 0 {
            return AirPresenceLine.awayText(seconds: max(0, now - member.lastSeen))
        }
        return String(localized: "air_group_member_offline")
    }
}

/// How many are in the group and how many get a message now: the line under the header, the hint under the field and
/// the note over the members. KHANDAQ (inbox #105, docs/MEMBERS.md): the numbers of AirGroupMemberCounts. A public group
/// says who is online now and no total; an invite-only one says its total, of the members this device knows and saw
/// within 30 days.
struct AirGroupReach: Equatable {
    let total: Int
    let online: Int
    let connected: Bool
    /// Not known to be invite-only: privacy not known yet is public too, better no number than a wrong one.
    let isPublic: Bool
    /// Somebody this device knows was not seen within 30 days: "the rest when they come online" are they.
    let hasOld: Bool
    /// KHANDAQ (UX-1, NET-01): our own node. While it is not online nothing of the members' presence is known: the line
    /// under the header says its state in the words of the Network screen, with no count, and the group counts as not
    /// connected, nobody online in it.
    let ownNode: AirNetworkState

    /// `peerCount`: toxcore's count, you included, less the keys it lists that are gone or yours from before;
    /// `knownMembers`: you, the members toxcore lists and those seen within 30 days; `online`: the members online
    /// besides you.
    init(peerCount: Int, knownMembers: Int, online: Int, connected: Bool, isPublic: Bool = false, hasOld: Bool = false,
         ownNode: AirNetworkState = .direct) {
        let total = max(peerCount, knownMembers, 1)
        let reachable = connected && ownNode.isOnline
        self.total = total
        self.online = reachable ? min(max(online, 0), total - 1) : 0
        self.connected = reachable
        self.isPublic = isPublic
        self.hasOld = hasOld
        self.ownNode = ownNode
    }

    /// Everyone a message is for: the members but you.
    var recipients: Int {
        return total - 1
    }

    /// What the line under the header says.
    enum Header: Equatable {
        /// "52 online".
        case online(Int)
        /// "only you online now".
        case onlyYou
        /// "not connected to the group".
        case offline
        /// "9 members, 4 online" (no "now" since task 19A).
        case membersOnline(members: Int, online: Int)
        /// "9 members, only you online".
        case membersOnlyYou(members: Int)
        /// "9 members, not connected to the group".
        case membersOffline(members: Int)
        /// KHANDAQ (UX-1, NET-01): "No network", "Connecting", "No connection through this internet": our own node.
        case ownNode(AirNetworkState)
    }

    var header: Header {
        if !ownNode.isOnline {
            return .ownNode(ownNode)
        }
        if isPublic {
            return !connected ? .offline : online > 0 ? .online(online) : .onlyYou
        }
        return !connected ? .membersOffline(members: total)
            : online > 0 ? .membersOnline(members: total, online: online) : .membersOnlyYou(members: total)
    }

    var headerText: String {
        switch header {
            case .online(let online):
                return String(localized: "air_reach_group_online", online)
            case .onlyYou:
                return String(localized: "air_group_header_open_none")
            case .offline:
                return String(localized: "air_group_header_open_offline")
            case .membersOnline(let members, let online):
                return String(localized: "air_group_header_format", String(localized: "air_group_members_count", members), online)
            case .membersOnlyYou(let members):
                // Connected means you are online, and your own row in the member list says so: with none of the others
                // online the header says only you, not nobody (tester 26.11).
                return String(localized: "air_group_header_none_format", String(localized: "air_group_members_count", members))
            case .membersOffline(let members):
                return String(localized: "air_group_header_offline_format", String(localized: "air_group_members_count", members))
            case .ownNode(let state):
                return AirNetworkReport(state: state).title
        }
    }

    /// KHANDAQ (redesign v2, C06, the kit's group header; Android AirGroupPanel.liveCounts): the part of headerText said
    /// in the live colour, who is online now: the whole line of a public group with somebody online ("52 online"), the
    /// part after the members of an invite-only one ("4 online" of "9 members, 4 online"); nil for the lines that say
    /// nobody is (only you, not connected, our own node), which stay in the second ink.
    var headerLivePart: String? {
        let text = headerText
        switch header {
            case .online:
                return text.isEmpty ? nil : text
            case .membersOnline(let members, _):
                let membersText = String(localized: "air_group_members_count", members)
                guard !membersText.isEmpty, text.hasPrefix(membersText) else {
                    return nil
                }
                let rest = text.dropFirst(membersText.count).drop {
                    $0.isWhitespace || AirPresenceFit.listSeparators.contains($0)
                }
                return rest.isEmpty ? nil : String(rest)
            default:
                return nil
        }
    }

    /// What the hint under the field says. The kinds stay computed (the dossier note, the cross-client cases of tools/members), though under the field only
    /// the first three, which keep a message waiting, say anything (task 19A).
    enum Hint: Equatable {
        case offline
        /// Nobody but you, and nobody old.
        case alone
        /// Nobody else online.
        case nobody
        /// Everyone online in a public group, or with members not seen for long: never "of N".
        case open(Int)
        case oneOther
        case all(Int)
        /// Some of the members online.
        case some(Int, of: Int)
    }

    var hintKind: Hint {
        guard connected else {
            return .offline
        }
        if isPublic {
            // Never alone: this device may simply not have seen anybody yet.
            return online == 0 ? .nobody : .open(online)
        }
        if recipients == 0 && !hasOld {
            return .alone
        }
        if online == 0 {
            return .nobody
        }
        if online == recipients {
            if hasOld {
                return .open(online)
            }
            return recipients == 1 ? .oneOther : .all(online)
        }
        return .some(online, of: recipients)
    }

    /// Under the field only what keeps a message from going now (task 19A, docs/MEMBERS.md): no connection to the
    /// group, alone, nobody else online. While someone gets a message it says nothing; who gets it now is the note over
    /// the members in the group dossier. Before task 19A it also said "4 of 8 get it now, the rest when they come
    /// online", "All 4 get it now" and "The other member is online and gets it now". KHANDAQ (UX-1, NET-01): our own
    /// node first, as under the field.
    var hint: AirComposeHint {
        if let own = AirComposeHint.ownNode(ownNode) {
            return own
        }
        switch hintKind {
            case .offline:
                return AirComposeHint(text: String(localized: "air_group_hint_offline"), dot: .transit)
            case .alone:
                return AirComposeHint(text: String(localized: "air_group_hint_alone"), dot: .none)
            case .nobody:
                return AirComposeHint(text: String(localized: "air_group_hint_none"), dot: .transit)
            case .open, .oneOther, .all, .some:
                return AirComposeHint.none
        }
    }

    /// What the note over the members says to whoever may write.
    enum Note: Equatable {
        /// What the hint under the field says: only a waiting kind (offline, alone, nobody) comes here.
        case hint
        /// "Online now: 52, not counting you."
        case online(Int)
        /// "Online now: 4 of 8, not counting you."
        case onlineOf(Int, of: Int)
    }

    var noteKind: Note {
        if !connected || recipients == 0 || (isPublic && online == 0) {
            return .hint
        }
        return isPublic ? .online(online) : .onlineOf(online, of: recipients)
    }

    var noteText: String {
        switch noteKind {
            case .hint:
                return hint.text
            case .online(let online):
                return String(localized: "air_group_who_gets_now_open_note_format", online)
            case .onlineOf(let online, let recipients):
                return String(localized: "air_group_who_gets_now_note_format", online, recipients)
        }
    }
}

/// KHANDAQ (inbox #105): how many are in a group, the one rule of every Khandaq client (docs/MEMBERS.md; its cases,
/// tools/members/member_vectors.json, are read by GroupMemberVectorsTests). A group has no server, so a device knows the
/// peers in it now and the keys it saw before, and no more: one public group read 128 members on an iPhone, 194 on
/// Windows and 225 on Android. The members this device knows and saw within 30 days are counted; the others stand at
/// the end of the list, under "Not seen for a long time".
struct AirGroupMemberCounts {
    /// A member seen within 30 days is counted, the last millisecond included.
    static let recentSeconds: TimeInterval = 30 * 86_400

    let reach: AirGroupReach
    /// You, the members toxcore lists and those seen within 30 days, in the order of the list.
    let current: [AirGroupMember]
    /// The other members this device knows, in the order of the list.
    let old: [AirGroupMember]
    /// KHANDAQ (GRP-11, docs/MEMBERS.md v2, "Automated test clients"): the test clients among the members, listed or
    /// kept: in no part of the list and in no number, but an author, a mention typed by hand and their own page still
    /// find them.
    var testClients: [AirGroupMember] = []

    /// Both parts of the list, one after the other.
    var members: [AirGroupMember] {
        return current + old
    }

    /// Every member this device knows of the group, the test clients too: to find an author, a mention or a page by.
    var everyone: [AirGroupMember] {
        return members + testClients
    }

    /// KHANDAQ (GRP-11, docs/MEMBERS.md v2): the keys of the test clients among the members: not you, not a member the
    /// group exchange links to a contact (`contacts`), whose name is one of an automated test client (AirAutomatedClient):
    /// the name toxcore lists them by, else the one kept. Upper case.
    static func testClientKeys(you: String, live: [AirGroupMember], known: [AirGroupMember],
                               contacts: Set<String>) -> Set<String> {
        let youKey = you.uppercased()
        let linked = Set(contacts.map { $0.uppercased() })
        var names: [String: String] = [:]
        for member in known where !member.publicKey.isEmpty {
            names[member.publicKey.uppercased()] = member.cleanName ?? member.name
        }
        for member in live where !member.publicKey.isEmpty {
            names[member.publicKey.uppercased()] = member.cleanName ?? member.name
        }
        return Set(names.filter { key, name in key != youKey && !linked.contains(key) && AirAutomatedClient.isName(name) }.keys)
    }

    /// What heads the list: in a public group how many rows it has, you and the old ones among them; in an invite-only
    /// one the heading it has (nil).
    var seenHeadingCount: Int? {
        return reach.isPublic ? current.count + old.count : nil
    }

    /// Seen within 30 days, or in the future (a clock moved back). With no date it is not.
    static func isRecent(lastSeen: TimeInterval, now: TimeInterval) -> Bool {
        return lastSeen > 0 && now - lastSeen <= recentSeconds
    }

    /// - Parameters:
    ///   - isPublic: the group is not known to be invite-only.
    ///   - you: your row; nil while toxcore has no key of yours in the group: one member still, but no row.
    ///   - live: the peers toxcore lists, those gone or yours from before among them; you may be too.
    ///   - known: the keys this device keeps, each with when it last saw that member online.
    ///   - gone: the keys of the members that left or were removed and are not back.
    ///   - ownPrevious: the keys you had in the group before this one.
    ///   - peerCount: toxcore's count of the peers, you included.
    ///   - ownNode: our own node; while it is not online nobody is online in the group, you neither (NET-01).
    ///   - contacts: the keys of the members the group exchange links to a contact: never test clients (GRP-11).
    static func make(isPublic: Bool,
                     connected groupConnected: Bool,
                     now: TimeInterval,
                     you: AirGroupMember?,
                     live: [AirGroupMember],
                     known: [AirGroupMember],
                     gone: Set<String> = [],
                     ownPrevious: Set<String> = [],
                     peerCount: Int,
                     ownNode: AirNetworkState = .direct,
                     contacts: Set<String> = []) -> AirGroupMemberCounts {
        // KHANDAQ (UX-1, NET-01): toxcore counts a group connected, and its members online, for a while after the network
        // goes; with our own node not online none of that is known.
        let connected = groupConnected && ownNode.isOnline
        let youKey = you?.publicKey.uppercased() ?? ""
        var leftOut = Set(ownPrevious.map { $0.uppercased() })
        if !youKey.isEmpty {
            leftOut.remove(youKey)
        }
        leftOut.formUnion(gone.map { $0.uppercased() })
        // KHANDAQ (GRP-11, docs/MEMBERS.md v2): a test client is left out as a gone key is.
        let testKeys = testClientKeys(you: youKey, live: live, known: known, contacts: contacts)
        leftOut.formUnion(testKeys)
        var testRows: [String: AirGroupMember] = [:]
        for member in known + live where testKeys.contains(member.publicKey.uppercased()) {
            // The row toxcore lists wins over the one kept.
            testRows[member.publicKey.uppercased()] = member.with(isOnline: connected && member.isOnline && member.isListed,
                                                                  lastSeen: member.lastSeen)
        }
        var kept: [String: AirGroupMember] = [:]
        for member in known where kept[member.publicKey.uppercased()] == nil {
            kept[member.publicKey.uppercased()] = member
        }

        var taken = Set<String>()
        var current: [AirGroupMember] = []
        if let you = you {
            taken.insert(youKey.isEmpty ? you.identity : youKey)
            // Out of the group your own row says "offline", never when this device last saw you.
            current.append(you.with(isOnline: connected, lastSeen: 0))
        }
        var listedLeftOut = 0
        var listed = 0
        var online = 0
        for member in live {
            let key = member.publicKey.uppercased()
            if !key.isEmpty && leftOut.contains(key) {
                listedLeftOut += 1
                continue
            }
            guard taken.insert(key.isEmpty ? member.identity : key).inserted else {
                continue
            }
            listed += 1
            let memberOnline = connected && member.isOnline
            online += memberOnline ? 1 : 0
            let lastSeen = max(member.lastSeen, kept[key]?.lastSeen ?? 0)
            current.append(member.with(isOnline: memberOnline, lastSeen: lastSeen))
        }
        var recent = 0
        var old: [AirGroupMember] = []
        for member in known {
            let key = member.publicKey.uppercased()
            guard !key.isEmpty, !leftOut.contains(key), taken.insert(key).inserted else {
                continue
            }
            let row = member.with(isOnline: false, lastSeen: member.lastSeen)
            if isRecent(lastSeen: member.lastSeen, now: now) {
                recent += 1
                current.append(row)
            }
            else {
                old.append(row)
            }
        }
        let reach = AirGroupReach(peerCount: peerCount - listedLeftOut,
                                  knownMembers: 1 + listed + recent,
                                  online: online,
                                  connected: connected,
                                  isPublic: isPublic,
                                  hasOld: !old.isEmpty,
                                  ownNode: ownNode)
        return AirGroupMemberCounts(reach: reach,
                                    current: AirGroupRoster.sorted(current),
                                    old: AirGroupRoster.sorted(old),
                                    testClients: testRows.keys.sorted().compactMap { testRows[$0] })
    }
}

/// Whether you may write in the group now. Observers never may; the founder can also leave the
/// writing to the moderators or to themselves alone (the voice state).
enum AirGroupComposeRight: Equatable {
    case write
    case observer
    case moderatorsOnly
    case founderOnly

    static func make(selfRole: OCTToxGroupRole, voiceState: OCTToxGroupVoiceState) -> AirGroupComposeRight {
        if selfRole == .observer {
            return .observer
        }
        switch voiceState {
            case .all:
                return .write
            case .moderator:
                return selfRole == .founder || selfRole == .moderator ? .write : .moderatorsOnly
            case .founder:
                return selfRole == .founder ? .write : .founderOnly
        }
    }

    /// The line in place of the field: "Read only. You are an observer: a moderator can let you write".
    var readOnlyText: String? {
        switch self {
            case .write:
                return nil
            case .observer:
                return String(localized: "air_group_read_only_observer")
            case .moderatorsOnly:
                return String(localized: "air_group_read_only_moderators")
            case .founderOnly:
                return String(localized: "air_group_read_only_founder")
        }
    }

    /// The button under it: whom to write to, in the private messages of the group. None for an
    /// observer: toxcore refuses an observer's private messages too (gc_send_private_message returns -5
    /// while your role is observer), so `privateRefusalText` stands in its place.
    var askTitle: String? {
        switch self {
            case .write, .observer:
                return nil
            case .moderatorsOnly:
                return String(localized: "air_group_ask_moderator")
            case .founderOnly:
                return String(localized: "air_group_ask_founder")
        }
    }

    /// Whether your private messages in this group can leave: everyone's but an observer's. Where only
    /// the moderators or the founder write, a member still writes privately; that is how they ask.
    var canWritePrivately: Bool {
        return self != .observer
    }

    /// Why nothing can be written, not even privately: in place of the button under the bar, and under
    /// the field of a member's private messages. Nil while your private messages can leave.
    var privateRefusalText: String? {
        return canWritePrivately ? nil : String(localized: "air_group_observer_no_private")
    }
}

/// What the founder or a moderator can do to one member, in the order of the sheet.
enum AirGroupMemberAction: Equatable {
    case makeModerator
    case makeUser
    case makeObserver
    case kick

    var role: OCTToxGroupRole? {
        switch self {
            case .makeModerator:
                return .moderator
            case .makeUser:
                return .user
            case .makeObserver:
                return .observer
            case .kick:
                return nil
        }
    }

    /// The actions on `target` that `actor` may take, by the rules above.
    static func available(on target: OCTToxGroupRole, by actor: OCTToxGroupRole) -> [AirGroupMemberAction] {
        var actions: [AirGroupMemberAction] = []
        for action in [AirGroupMemberAction.makeModerator, .makeUser, .makeObserver] {
            if let role = action.role, AirGroupRoles.canSet(role, on: target, by: actor) {
                actions.append(action)
            }
        }
        if AirGroupRoles.canKick(target, by: actor) {
            actions.append(.kick)
        }
        return actions
    }

    /// The verb on the sheet and on the confirmation button.
    var title: String {
        switch self {
            case .makeModerator:
                return String(localized: "air_group_make_moderator")
            case .makeUser:
                return String(localized: "air_group_make_user")
            case .makeObserver:
                return String(localized: "air_group_make_observer")
            case .kick:
                return String(localized: "air_group_kick")
        }
    }

    /// The question and its consequence, in one sentence each.
    func confirmation(name: String) -> (title: String, message: String) {
        switch self {
            case .makeModerator:
                return (String(localized: "air_group_make_moderator_title_format", NameDisplay.isolate(name)),
                        String(localized: "air_group_make_moderator_message"))
            case .makeUser:
                return (String(localized: "air_group_make_user_title_format", NameDisplay.isolate(name)),
                        String(localized: "air_group_make_user_message"))
            case .makeObserver:
                return (String(localized: "air_group_make_observer_title_format", NameDisplay.isolate(name)),
                        String(localized: "air_group_make_observer_message"))
            case .kick:
                return (String(localized: "air_group_kick_title_format", NameDisplay.isolate(name)),
                        String(localized: "air_group_kick_message"))
        }
    }

    /// What the toast says once it is done: "Amina is a moderator now".
    func doneText(name: String) -> String {
        switch self {
            case .makeModerator:
                return String(localized: "air_group_now_moderator_format", NameDisplay.isolate(name))
            case .makeUser:
                return String(localized: "air_group_now_user_format", NameDisplay.isolate(name))
            case .makeObserver:
                return String(localized: "air_group_now_observer_format", NameDisplay.isolate(name))
            case .kick:
                return String(localized: "air_group_kicked_format", NameDisplay.isolate(name))
        }
    }
}

/// A contact on the invitation lists of "New group" and the group dossier.
struct AirInviteCandidate: Equatable {
    let friendNumber: Int32
    let publicKey: String
    let name: String
    /// Online as the list says it (AirReach.isOnline): nobody is while our own node is not. KHANDAQ (PRS-02): nor
    /// somebody whose presence shows approximately (`approximate`).
    let isOnline: Bool
    /// Already in this group: shown, but not offered again.
    let isMember: Bool
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): the words of 12.7 of a contact whose presence shows
    /// approximately (OnlineSeenNow.words); nil while it shows exactly. No dot then, and nothing said of what the
    /// invitation waits for.
    var approximate: OnlineSeenWords? = nil

    func with(isOnline: Bool) -> AirInviteCandidate {
        return with(isOnline: isOnline, approximate: approximate)
    }

    func with(isOnline: Bool, approximate: OnlineSeenWords?) -> AirInviteCandidate {
        return AirInviteCandidate(friendNumber: friendNumber, publicKey: publicKey, name: name,
                                  isOnline: isOnline && approximate == nil, isMember: isMember, approximate: approximate)
    }

    /// Any contact with a friend number who is not a member yet. tox_group_invite_friend goes over the
    /// friend connection, so the invitation of a contact offline now waits on this device and goes once
    /// they are online (KHANDAQ 0.2.60, AirOutgoingInviteSender; before, only those online could be chosen).
    var canInvite: Bool {
        return !isMember && friendNumber >= 0
    }
}

/// KHANDAQ (0.2.60): what became of one invitation to a group, by toxcore's answer.
enum AirInviteOutcome: Equatable {
    case sent
    /// The contact is offline or the group is disconnected: it may go once both are up.
    case later
    /// The group or the contact is gone, or toxcore refused it otherwise.
    case refused

    init(error: Error?) {
        guard let error = error as NSError? else {
            self = .sent
            return
        }
        guard error.domain == kOCTToxErrorDomain, let code = OCTToxErrorGroupInviteFriend(rawValue: error.code) else {
            self = .refused
            return
        }
        switch code {
            case .inviteFail, .failSend, .disconnected:
                // The packet goes over the link with the contact: offline, it did not go.
                self = .later
            default:
                self = .refused
        }
    }
}

/// KHANDAQ (0.2.60): how a round of invitations went.
struct AirInviteTally: Equatable {
    /// Sent now.
    var sent = 0
    /// Kept on this device until the contact is online (or the group connected again).
    var later = 0
    /// The group or the contact is gone, or toxcore refused it otherwise.
    var refused = 0
    /// The error of the first refusal, for the one alert of the round.
    var firstRefusal: NSError?

    /// The toast after inviting: a line for the invitations sent and one for those that wait; nil for neither.
    var toastText: String? {
        var lines: [String] = []
        if sent > 0 {
            lines.append(String(localized: "air_invite_sent", sent))
        }
        if later > 0 {
            lines.append(String(localized: "air_invite_later", later))
        }
        return lines.isEmpty ? nil : lines.joined(separator: "\n")
    }
}

enum AirInviteList {
    /// The candidates whose name contains the query, every one for none, in the order given.
    static func matching(_ candidates: [AirInviteCandidate], query: String) -> [AirInviteCandidate] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? candidates : candidates.filter {
            $0.name.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive]) != nil
        }
    }

    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): a list to choose from keeps its order while it is open: the
    /// contacts of `standing`, the list as it stands, keep their places, and those new in it come after them.
    static func arranged(_ candidates: [AirInviteCandidate], keeping standing: [AirInviteCandidate]) -> [AirInviteCandidate] {
        let places = Dictionary(standing.enumerated().map { ($0.element.publicKey, $0.offset) },
                                uniquingKeysWith: { first, _ in first })
        let stood = candidates.filter { places[$0.publicKey] != nil }
            .sorted { (places[$0.publicKey] ?? 0) < (places[$1.publicKey] ?? 0) }
        return stood + arranged(candidates.filter { places[$0.publicKey] == nil }, query: "")
    }

    /// Online first, then by name; a search keeps names containing the query.
    static func arranged(_ candidates: [AirInviteCandidate], query: String) -> [AirInviteCandidate] {
        return matching(candidates, query: query).sorted { left, right in
            if left.canInvite != right.canInvite {
                return left.canInvite
            }
            if left.isOnline != right.isOnline {
                return left.isOnline
            }
            let order = left.name.localizedStandardCompare(right.name)
            if order != .orderedSame {
                return order == .orderedAscending
            }
            return left.publicKey < right.publicKey
        }
    }

    /// The quiet line of a contact already in the group, or offline, whose invitation then waits for them. KHANDAQ
    /// (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): of a contact whose presence shows approximately, its words
    /// alone.
    static func note(for candidate: AirInviteCandidate) -> String? {
        if candidate.isMember {
            return String(localized: "air_invite_already_member")
        }
        if let words = candidate.approximate {
            return words.text
        }
        if !candidate.isOnline && candidate.canInvite {
            return String(localized: "air_invite_when_online")
        }
        return nil
    }

    /// What VoiceOver hears after the name: the line under it, and "online" where that line says something else of a
    /// contact with the online dot (a member of the group).
    static func spokenNote(for candidate: AirInviteCandidate, join: SpokenJoin = .current) -> String? {
        let words = [note(for: candidate), candidate.isOnline ? String(localized: "air_reach_live") : nil].compactMap { $0 }
        return words.isEmpty ? nil : words.joined(separator: join.parts)
    }
}

/// The privacy chosen for a new group, with the consequence said in one sentence.
enum AirGroupPrivacy: Equatable {
    case inviteOnly
    case openById

    var title: String {
        switch self {
            case .inviteOnly:
                return String(localized: "air_group_privacy_invite_only")
            case .openById:
                return String(localized: "air_group_privacy_open")
        }
    }

    var consequence: String {
        switch self {
            case .inviteOnly:
                return String(localized: "air_group_privacy_invite_only_note")
            case .openById:
                return String(localized: "air_group_privacy_open_note")
        }
    }

    init(state: OCTToxGroupPrivacyState) {
        self = state == .private ? .inviteOnly : .openById
    }
}

/// The name field of "New group": NGC takes at most 48 bytes of a name.
enum AirGroupName {
    static let maxBytes = 48

    /// One line: a pasted line break or a run of spaces becomes one space, and the ends are trimmed.
    static func clean(_ text: String) -> String {
        return text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// nil while the name fits; otherwise the bytes over the limit.
    static func overflow(_ text: String) -> Int? {
        let bytes = clean(text).utf8.count
        return bytes > maxBytes ? bytes - maxBytes : nil
    }
}

/// The room of one message of a group. NGC carries at most 1372 bytes in one group message
/// (TOX_GROUP_MAX_MESSAGE_LENGTH) and toxcore refuses a longer one instead of cutting it. KHANDAQ (task 50,
/// docs/LONG-TEXTS.md 7.1 and 7.7): a text of the field goes in parts of it (AirTextLimit.groupMessages), and the
/// counter of the field counts characters, as the one of a chat with a person does.
enum AirGroupComposeLimit {
    static let bytes = 1372
    /// KHANDAQ (30.11.2026): a private message to one member has a byte less, 1371: the receivers released so far
    /// refuse one of 1372 bytes and the link with the member stalls (kOCTToxGroupMaxPrivateMessageLength says why).
    static let privateBytes = Int(kOCTToxGroupMaxPrivateMessageLength)

    static func remaining(forBytes count: Int) -> Int? {
        let left = bytes - count
        return Double(left) < Double(bytes) * 0.1 ? left : nil
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): whether `head`, what opens a text before its words (the header of a
    /// reply and the block of the members it mentions), leaves the first part room for words: it stays whole in the
    /// first part while it holds fewer bytes than one message of the group. Send leaves out a block of mentions with
    /// which it would not, as it would be cut through and show as markup; the handles in the words still name the
    /// members (AirGroupModel.headFits on Android).
    static func headFits(_ head: String) -> Bool {
        return head.utf8.count < bytes
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3, docs/LONG-TEXTS.md 7.1): what one message of
    /// the group holds after the block that opens it: 1372 bytes, and 1348 in `topic`, whose block opens every part
    /// (nil: General). AirGroupModel.roomAfter on Android.
    static func room(inTopic topic: String?) -> Int {
        return bytes - ForumTopicWriting.block(of: topic).utf8.count
    }

    /// As headFits, in the room a part has in `topic` (nil: General): a head that leaves no room for words there leaves
    /// its block of mentions out.
    static func headFits(_ head: String, topic: String?) -> Bool {
        return head.utf8.count < room(inTopic: topic)
    }
}

/// How a group conversation labels its entries.
enum AirGroupTranscript {
    /// The author over a run: the name, and the role for a founder or a moderator ("Amina, moderator").
    static func authorLabel(name: String, role: OCTToxGroupRole?) -> String {
        guard let role = role, role == .founder || role == .moderator else {
            return name
        }
        return String(localized: "air_group_author_role_format", NameDisplay.isolate(name), AirGroupRoles.name(role))
    }

    /// Whether the entries of a block name you. KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): your
    /// key in this group with a handle of yours (handlesOfOurs), in any case of its letters: your key with the handle of
    /// another names nobody, nor does an entry without a key. KHANDAQ (GRP-08): or one of `earlierKeys`, the keys you had
    /// in the group before a rejoin, by itself whatever its handle, as the chat list counts it (GRP-15). While the group
    /// gives you no key (a group you left), by the handle the sender typed: your name or its first word, as before.
    static func mentionsMe(_ mentions: [GroupMentionHelper.MentionEntry], selfKey: String?, selfName: String?,
                           earlierKeys: [String] = []) -> Bool {
        let key = (selfKey ?? "").uppercased()
        guard !key.isEmpty else {
            let name = (selfName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let handles = name.isEmpty ? [] : [name, AirTranscript.shortName(name)]
            return mentions.contains { mention in
                handles.contains { mention.handle.compare($0, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame }
            }
        }
        let earlier = Set(earlierKeys.map { $0.uppercased() })
        let ours = handlesOfOurs(selfKey: key, selfName: selfName)
        return mentions.contains { mention in
            let pubkey = mention.pubkey.uppercased()
            return earlier.contains(pubkey) || (pubkey == key && ours.contains(KhandaqNames.foldedCase(mention.handle)))
        }
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): whether a text of another member names you: by
    /// its block, as mentionsMe says; or, while the group gives you a key, by a whole "@" token of its own words that is
    /// a handle of yours and that no entry of the block gives to another key. A text with no "@" and no block names
    /// nobody, and is read no further.
    static func mentionsMe(inText text: String, selfKey: String?, selfName: String?, earlierKeys: [String] = []) -> Bool {
        guard mayMention(text) else {
            return false
        }
        return mentionsMe(GroupMentionHelper.parse(text), selfKey: selfKey, selfName: selfName, earlierKeys: earlierKeys)
    }

    /// The same for a text as GroupMentionHelper.parse reads it: its own words are what follows the block of a topic,
    /// the head and the quote of a reply and the block; a forward has none (ForwardHeaders.parseLine), its words were
    /// written for another chat.
    static func mentionsMe(_ parsed: GroupMentionHelper.ParsedGroupText, selfKey: String?, selfName: String?,
                           earlierKeys: [String] = []) -> Bool {
        if mentionsMe(parsed.mentions, selfKey: selfKey, selfName: selfName, earlierKeys: earlierKeys) {
            return true
        }
        let key = (selfKey ?? "").uppercased()
        let words = parsed.bodyText
        guard !key.isEmpty, words.contains("@"), ForwardHeaders.parseLine(words) == nil else {
            return false
        }
        let ours = handlesOfOurs(selfKey: key, selfName: selfName)
        let taken = Set(parsed.mentions.filter { $0.pubkey.uppercased() != key }.map { KhandaqNames.foldedCase($0.handle) })
        return GroupMentionHelper.tokens(in: words).contains { token in
            let folded = KhandaqNames.foldedCase(token)
            return ours.contains(folded) && !taken.contains(folded)
        }
    }

    /// Whether `text` may mention anyone: it has an "@" or the block of a mention.
    static func mayMention(_ text: String) -> Bool {
        return text.contains("@") || text.contains(GroupMentionHelper.mentionBlockPrefix)
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): your handles in the group, case folded
    /// (KhandaqNames.foldedCase): the handle of your name there (docs/NAMES.md §4), alone or with "_" and the first 4 or
    /// 8 hex of your key, as a device that lists another member of your name gives it to you.
    static func handlesOfOurs(selfKey: String, selfName: String?) -> Set<String> {
        let key = selfKey.uppercased()
        let clean = NameDisplay.clean(NameDisplay.withoutKeySuffix(selfName ?? ""))
        let base = KhandaqNames.mentionHandle(cleanName: clean, publicKey: key)
        return Set([base, base + "_" + String(key.prefix(4)), base + "_" + String(key.prefix(8))].map(KhandaqNames.foldedCase))
    }

    /// The mark of our own group message: waiting on this device while the group is not connected,
    /// one check once it left, two once a member's device confirmed it.
    ///
    /// KHANDAQ (29.11.2026): only a confirmation turns it two: a member's receipt for a text to the group (0x04 of the
    /// history sync, by the group's message ID), counted on the row. The mark went by isDelivered too, which objcTox
    /// sets on every text of ours the moment it leaves this device: every text and every private message showed two
    /// checks at once, those kept before as well. Android draws its marks by the same receipts. A private message to
    /// one member is never confirmed (toxcore gives it no ID and no client answers one), so it keeps one check, as in
    /// the conversation with the member (GroupPeerPrivateController).
    static func status(pending: Bool, confirmations: Int32) -> AirEntryStatus {
        if pending {
            return .transit
        }
        return confirmations > 0 ? .delivered : .sent
    }

    /// The mark of our own text `message`, in the group's feed and in front of the group's row in the chat list.
    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, Not sent): a row of a caption of ours that did not go with its
    /// file (BeginCaptionRows.didNotGo) takes the mark of a message that failed while the switch of the fields
    /// (`captionFieldsOn`) is on, as on Android.
    static func status(ofOwnText message: OCTMessageAbstract,
                       captionFieldsOn: Bool = LargeFileRules.groupCaptionFieldsSend) -> AirEntryStatus {
        if captionFieldsOn, BeginCaptionRows.didNotGo(message) {
            return .failed
        }
        return status(pending: message.groupPendingSend, confirmations: message.messageText?.groupSyncConfirmations ?? 0)
    }

    /// The key the entry kept of its author when it came: a text from the group's history on its text, a file
    /// on its file, a live text or a private message on the entry itself. Never the key of whoever has the
    /// author's number now: toxcore gives a freed number to the next member who comes. Empty for an entry that
    /// kept none. It is what the entry claims; GroupReport.authorKey(of:authorVerified:) says when a report may
    /// name it.
    static func authorKey(of message: OCTMessageAbstract) -> String {
        if let key = message.messageText?.groupSenderPubkey, !key.isEmpty {
            return key
        }
        if let key = message.messageFile?.groupSenderPubkey, !key.isEmpty {
            return key
        }
        // On an incoming entry it is the other member's key: the author's.
        if !message.isOutgoing(), let key = message.groupPrivatePeerPubkey, !key.isEmpty {
            return key
        }
        return ""
    }

    /// The name the entry kept of its author when it came, cleaned (docs/NAMES.md §5); nil when it kept none, or
    /// nothing of it is left.
    static func authorName(of message: OCTMessageAbstract) -> String? {
        for raw in [message.messageText?.groupPeerName, message.messageFile?.groupPeerName] {
            let name = NameDisplay.memberCleanName(raw)
            if !name.isEmpty {
                return name
            }
        }
        return nil
    }

    /// KHANDAQ (0.2.63): what the tone of an entry's author goes by: the key of its author the entry kept
    /// (authorKey(of:)), the key the member's tile goes by too (AirGroupMember.toneKey), so a member reads as one
    /// member wherever their words came from; the name only for an entry that kept no key. It went by the key a
    /// text relayed from the history keeps, and so by the name for a live entry, which keeps its author's key
    /// elsewhere: in QA-Live of 0.2.63 a member's live texts and the text the history brought of them came in two
    /// tones, and only the second in the tone of their tile.
    static func toneKey(of message: OCTMessageAbstract, name: String) -> String {
        let key = authorKey(of: message).uppercased()
        return key.isEmpty ? name : key
    }

    /// The author an entry's run goes by, which decides where a name is written over the entries: the key it kept,
    /// as for its tone, so two members of one name are two runs. An entry the history brought is a run apart from
    /// live ones, and one not attributed to its key (isGroupMessageAttributable) apart again, so it keeps the
    /// header that says what is known of its author. An entry that kept no key goes by its name.
    static func runAuthor(of message: OCTMessageAbstract, attributed: Bool, name: @autoclosure () -> String) -> String {
        let key = authorKey(of: message).uppercased()
        if key.isEmpty {
            return name()
        }
        if !message.groupHistorySync {
            return key
        }
        return (attributed ? "history:" : "unattributed:") + key
    }

    /// KHANDAQ (#42): the name of an entry's author: the name the entry kept when it came (resolved then by the
    /// author's key), else the name of the member listed now with the key it kept (with its peer number, for an entry
    /// that kept no key), else the label of the key, "Member #A1B2C3" (docs/NAMES.md §5.2), or of the peer number;
    /// nil for an entry with neither a name, a key nor a peer number. Every name is cleaned (§5). The live lookup is
    /// the last resort: after a restart the members are not there yet, and toxcore gives a freed number to the next
    /// member who comes. The conversation (ChatGroupController.peerName) and the long-press preview of the list
    /// (inbox #24) name authors by it.
    static func peerName(of message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups) -> String? {
        let key = authorKey(of: message)
        let peerId = message.groupSenderPeerId
        // KHANDAQ (names, docs/NAMES.md §9, finding X-4): an entry the history brought kept the name its packet gave,
        // which the member who served it may have written: the members list's name of its key goes first. Rows stored
        // before objcTox froze them under that name are named so as well.
        if message.groupHistorySync, key.count == 64, let listed = listedName(key: key, peerId: peerId, in: chat, groups: groups) {
            return listed
        }
        if let stored = authorName(of: message) {
            return stored
        }

        // The member who has the key the entry kept, never whoever has its peer number now; by the number only for an
        // entry that kept no key.
        guard peerId > 0 || key.count == 64 else {
            return nil
        }
        if let listed = listedName(key: key, peerId: peerId, in: chat, groups: groups) {
            return listed
        }

        return NameDisplay.member(raw: nil, publicKey: key, peerId: peerId > 0 ? UInt32(bitPattern: peerId) : nil)
    }

    /// The cleaned name of the member listed now with `key` (with `peerId` when `key` is empty); nil when none is, or
    /// they have no name.
    private static func listedName(key: String, peerId: Int32, in chat: OCTChat, groups: OCTSubmanagerGroups) -> String? {
        guard let peers = groups.peers(for: chat) else {
            return nil
        }
        for i in 0..<peers.count {
            guard let peer = peers[UInt(i)] as? OCTGroupPeer else {
                continue
            }

            let same = key.isEmpty
                ? peer.peerId == peerId
                : (peer.peerPublicKeyHex ?? "").caseInsensitiveCompare(key) == .orderedSame
            if same {
                let name = NameDisplay.memberCleanName(peer.peerName)
                if !name.isEmpty {
                    return name
                }
            }
        }
        return nil
    }

    /// KHANDAQ (inbox #65, review): whether what is made of an entry names nobody where it would name a person: a
    /// relayed entry of a group whose author nobody confirmed (isGroupMessageAttributable), which the conversation
    /// shows as "Author not confirmed". A relayed entry whose chat is not found is taken as one: nothing confirms it.
    static func withholdsAuthor(of message: OCTMessageAbstract, in chat: OCTChat?,
                                groups: OCTSubmanagerGroups) -> Bool {
        guard message.groupHistorySync else {
            return false
        }
        guard let chat = chat else {
            return true
        }
        return !groups.isGroupMessageAttributable(message, in: chat)
    }

    /// KHANDAQ (01.12.2026, one rule of the three clients): who wrote an entry of a group, as a caption goes with its
    /// file and an item with its album: ourselves, or the member by the key the entry kept, never by a number, which
    /// toxcore gives to the next member who comes. Nil when nobody confirmed the author (`withheld`: withholdsAuthor),
    /// or the history brought it without a key: the history is what any member may send, with a name and a time of their
    /// choice. Live entries that kept no key go by the number they came from, with each other alone.
    static func confirmedAuthor(of message: OCTMessageAbstract, withheld: (OCTMessageAbstract) -> Bool) -> String? {
        if message.isOutgoing() {
            return "self"
        }
        guard !withheld(message) else {
            return nil
        }
        let key = authorKey(of: message).uppercased()
        guard key.isEmpty else {
            return key
        }
        return message.groupHistorySync ? nil : "peer:\(message.groupSenderPeerId)"
    }

    /// The run an entry belongs to (runAuthor): yours, or its author's, by the key it kept. A private message, one whose
    /// author nobody confirmed and a large emoji each stand alone (AirRunKey.standsAlone); a system line belongs to no run.
    static func runKey(of message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups) -> AirRunKey? {
        guard !message.groupSystemMessage else {
            return nil
        }
        let author: String
        var standsAlone = message.groupPrivateMessage || AirLargeEmoji.stands(in: message)
        if message.isOutgoing() {
            author = ""
        }
        else {
            // KHANDAQ (0.2.63): by the key the entry kept, as its tone (runAuthor).
            let attributed = !message.groupHistorySync || groups.isGroupMessageAttributable(message, in: chat)
            standsAlone = standsAlone || !attributed
            author = runAuthor(of: message,
                               attributed: attributed,
                               name: peerName(of: message, in: chat, groups: groups) ?? "peer\(message.groupSenderPeerId)")
        }
        return AirRunKey(author: author, date: message.date(), standsAlone: standsAlone)
    }

    /// KHANDAQ (0.2.63): what the label over an entry takes from the members (authorRole, authorLabel): who the
    /// founders and moderators are, by number, key and name, in no order, and not who is online. The rows drawn
    /// before it changed carry a role that is no longer their author's, or none at all when they were drawn before
    /// the group had its members: in QA-Live of 0.2.63 a chat opened while the group connected kept the founder's
    /// entries without "founder". The label names no other role, so a member without one coming or going, which a
    /// large group sees all the time, changes nothing over the entries.
    static func authorFacts(of members: [AirGroupMember]) -> [String] {
        return members
            .filter { $0.role == .founder || $0.role == .moderator }
            .map { "\($0.peerId)\u{1F}\($0.publicKey.uppercased())\u{1F}\($0.name)\u{1F}\($0.role.rawValue)" }
            .sorted()
    }

    /// KHANDAQ (0.2.58): the member who wrote an entry, among the members the group has now
    /// (AirGroupMembers.load), for the tap on the name over it; nil when the author is not in the group now.
    ///
    /// An entry that kept its author's key (authorKey(of:)) is the member with that key and nobody else,
    /// whatever peer number they have now. An older entry that kept none is the member with its peer number,
    /// but only while that member has the name the entry kept (authorName(of:)), if it kept one: toxcore gives
    /// a freed number to the next member who comes, and the sheet that opens can remove a member.
    static func author(key: String, peerId: Int32, name: String?, among members: [AirGroupMember]) -> AirGroupMember? {
        let wanted = key.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        if !wanted.isEmpty {
            return members.first { !$0.publicKey.isEmpty && $0.publicKey.uppercased() == wanted }
        }
        // Without a number nothing names the author: toxcore numbers only incoming entries.
        guard peerId != 0 else {
            return nil
        }
        let number = UInt32(bitPattern: peerId)
        // A member toxcore does not list now has no number (inbox #50): none of them is the author of a number.
        guard let member = members.first(where: { $0.isListed && $0.peerId == number }) else {
            return nil
        }
        let kept = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        // KHANDAQ (names, docs/NAMES.md §5.5): the member's own cleaned name, not the one told apart by " #A1B2C3".
        let listed = (member.cleanName ?? member.name).trimmingCharacters(in: .whitespacesAndNewlines)
        return kept.isEmpty || kept == listed ? member : nil
    }

    /// KHANDAQ (0.2.63): the role named over an entry ("Amina, moderator") is the role of the member who
    /// wrote it, found as author(key:peerId:name:among:) finds them; nil when the group does not have them now.
    /// The peer number the entry kept alone named whoever toxcore gave that number to since: QA-Live of 0.2.63
    /// showed an entry of a member as "founder" once the founder had come back with the member's old number.
    static func authorRole(key: String, peerId: Int32, name: String?, among members: [AirGroupMember]) -> OCTToxGroupRole? {
        return author(key: key, peerId: peerId, name: name, among: members)?.role
    }
}

/// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md section 3): the members of groups whose messages this device
/// hides ("Hide their messages" in the member's menu, AirLocalStore.hiddenMemberKeys). Their rows stay stored: the log,
/// the row of the group, its counts, the notifications and the marks leave them out, and "Show their messages" brings
/// every one back, read.
enum AirHiddenMembers {
    /// The keys hidden now; tests put their own.
    static var keys: () -> [String] = {
        return AirLocalStore.shared.hiddenMemberKeys
    }

    /// When a key was last shown again; tests put their own.
    static var shownAgainAt: (String) -> TimeInterval? = { key in
        return AirLocalStore.shared.hiddenShownAt(memberKey: key)
    }

    /// KHANDAQ (task 48, C4): every key shown again and when, as shownAgainAt answers for each; tests put their own.
    static var shownAgain: () -> [String: TimeInterval] = {
        return AirLocalStore.shared.shownAgainMembers
    }

    /// Whether `message` counts for nothing because of a hide (3.3 rule 2, 3.4): it is a hidden member's, or one they
    /// sent before they were last shown again, which the hide marked read or which came read.
    static func countsForNothing(_ message: OCTMessageAbstract, keys: [String] = keys()) -> Bool {
        guard !message.isInvalidated, !message.isOutgoing() else {
            return false
        }
        let author = AirGroupTranscript.authorKey(of: message)
        guard !author.isEmpty else {
            return false
        }
        if isHidden(author, keys: keys) {
            return true
        }
        guard let shown = shownAgainAt(author) else {
            return false
        }
        return message.dateInterval <= shown
    }

    /// Whether the member with `key` (any case) is hidden here.
    static func isHidden(_ key: String, keys: [String] = keys()) -> Bool {
        return !key.isEmpty && keys.contains { $0.caseInsensitiveCompare(key) == .orderedSame }
    }

    /// Whether `message` is a row of a member hidden here: theirs to the group, or theirs to us privately. Ours never
    /// is, nor a row without a key.
    static func hides(_ message: OCTMessageAbstract, keys: [String] = keys()) -> Bool {
        guard !keys.isEmpty, !message.isInvalidated, !message.isOutgoing() else {
            return false
        }
        return isHidden(AirGroupTranscript.authorKey(of: message), keys: keys)
    }

    /// The rows of a group that `keys` leave: none of a hidden member's text or file, nor their private message to us.
    /// Nil when nobody is hidden. Where objcTox keeps the author's key (AirGroupTranscript.authorKey): a text the
    /// history brought on its text (upper case), a file on its file (lower case), a live text and a private message
    /// on the row's groupPrivatePeerPubkey, which on a row of someone else names its author; matched in any case. Our
    /// own rows (no sender's number, no history) keep there the member they went to, and stay.
    static func shownPredicate(keys: [String] = keys()) -> NSPredicate? {
        guard !keys.isEmpty else {
            return nil
        }
        let theirs = keys.map { key in
            NSPredicate(format: "messageText.groupSenderPubkey ==[c] %@ OR messageFile.groupSenderPubkey ==[c] %@"
                        + " OR ((groupSenderPeerId != 0 OR groupHistorySync == YES) AND groupPrivatePeerPubkey ==[c] %@)",
                        key, key, key)
        }
        return NSCompoundPredicate(notPredicateWithSubpredicate: NSCompoundPredicate(orPredicateWithSubpredicates: theirs))
    }

    /// KHANDAQ (task 48, C4): of the rows that came after `lastRead`, those countsForNothing may say count for nothing:
    /// a row that keeps the key of a member hidden now, or of one shown again after `lastRead` and dated until then, on
    /// any of the keys authorKey reads, in any case. countsForNothing says it of none of the others. Nil when there are
    /// none such: the unread count reads only these rows into objects (ChatListContent.unreadCount).
    static func judgedPredicate(after lastRead: TimeInterval, keys: [String] = keys(),
                                shownAgain: [String: TimeInterval] = shownAgain()) -> NSPredicate? {
        func keeping(_ key: String) -> NSPredicate {
            return NSPredicate(format: "messageText.groupSenderPubkey ==[c] %@"
                               + " OR messageFile.groupSenderPubkey ==[c] %@ OR groupPrivatePeerPubkey ==[c] %@",
                               key, key, key)
        }
        var judged = keys.filter { !$0.isEmpty }.map(keeping)
        for (key, at) in shownAgain where !key.isEmpty && at > lastRead {
            judged.append(NSCompoundPredicate(andPredicateWithSubpredicates: [
                keeping(key), NSPredicate(format: "dateInterval <= %@", NSNumber(value: at)),
            ]))
        }
        return judged.isEmpty ? nil : NSCompoundPredicate(orPredicateWithSubpredicates: judged)
    }

    /// KHANDAQ (3.3 rule 2, 3.4): the private messages of the members with `keys`, in each group where this device knows
    /// them, read at `now`, so that a hide leaves none of theirs unread and a show brings none back unread.
    static func markPrivateRead(of keys: [String], at now: Date, objects: OCTSubmanagerObjects, groups: OCTSubmanagerGroups) {
        guard !keys.isEmpty else {
            return
        }
        let theirs = NSCompoundPredicate(orPredicateWithSubpredicates: keys.map {
            NSPredicate(format: "peerPublicKeyHex ==[c] %@", $0)
        })
        guard let peers = objects.objects(for: .groupPeer, predicate: theirs) else {
            return
        }
        var rows: [(chatId: String, peerId: UInt32)] = []
        for index in 0..<peers.count {
            guard let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated else {
                continue
            }
            rows.append((peer.chatUniqueIdentifier, UInt32(bitPattern: peer.peerId)))
        }
        for row in rows {
            guard let chat = objects.object(withUniqueIdentifier: row.chatId, for: .chat) as? OCTChat, !chat.isInvalidated,
                  chat.isGroup else {
                continue
            }
            groups.setPrivateLastReadDateInterval(now.timeIntervalSince1970, peerId: row.peerId, for: chat)
        }
    }

    /// The private messages of its members a group holds unread (OCTSubmanagerGroups.totalUnreadPrivateMessageCount),
    /// without those of the members hidden here, which count for nothing (3.3 rule 2).
    static func privateUnread(in chat: OCTChat, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects?,
                              keys: [String] = keys()) -> Int {
        let total = Int(groups.totalUnreadPrivateMessageCount(for: chat))
        guard total > 0, !keys.isEmpty, let objects = objects else {
            return total
        }
        let theirs = NSCompoundPredicate(orPredicateWithSubpredicates: keys.map {
            NSPredicate(format: "peerPublicKeyHex ==[c] %@", $0)
        })
        let inChat = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        guard let peers = objects.objects(for: .groupPeer,
                                          predicate: NSCompoundPredicate(andPredicateWithSubpredicates: [inChat, theirs])) else {
            return total
        }
        var hidden = 0
        for index in 0..<peers.count {
            if let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated {
                hidden += Int(groups.unreadPrivateMessageCount(forPeerId: UInt32(bitPattern: peer.peerId), in: chat))
            }
        }
        return max(0, total - hidden)
    }

    /// `base` with the rows of hidden members left out, or `base` itself when nobody is hidden.
    static func shown(_ base: NSPredicate, keys: [String] = keys()) -> NSPredicate {
        guard let shown = shownPredicate(keys: keys) else {
            return base
        }
        return NSCompoundPredicate(andPredicateWithSubpredicates: [base, shown])
    }
}

/// A group key as people pass it around (E15): 64 hex characters, bare, after "khandaq:group:" (the QR
/// code of the dossier) or in a khandaq://group/ link, with spaces and line breaks anywhere; since task 46 in a
/// group's link of today too (https://khandaq.org/g#..., khandaq://g/...).
enum AirGroupKey {
    static let length = 64
    private static let prefixes = ["KHANDAQ:GROUP:", "KHANDAQ://GROUP/"]
    private static let nfkcTransform = StringTransform(rawValue: "NFKC")

    /// The characters after a known prefix, upper case, without the spacing; and whether a prefix was there.
    /// KHANDAQ (GRP-30): the compatibility forms of letters and digits become the ordinary ones by NFKC, as Android
    /// (AirGroupKeyVerdict.clean) and the desktop (Air::GroupKeyText) read them: full width (a Chinese or Japanese
    /// keyboard), circled, superscript, of mathematics; it read full width alone. NFKC by ICU's transform, as
    /// KhandaqNames takes it, Foundation's only if that fails; upper case after it, as the small letters of modifiers
    /// become a to f there.
    static func clean(_ raw: String) -> (text: String, prefixed: Bool) {
        let ordinary = raw.applyingTransform(nfkcTransform, reverse: false)
            ?? (raw as NSString).precomposedStringWithCompatibilityMapping
        var text = ordinary.uppercased().components(separatedBy: .whitespacesAndNewlines).joined()
        for prefix in prefixes where text.hasPrefix(prefix) {
            text = String(text.dropFirst(prefix.count))
            return (text, true)
        }
        return (text, false)
    }

    /// Only 0-9 and A-F: toxcore reads the key byte by byte.
    static func isHex(_ text: String) -> Bool {
        return text.allSatisfy { $0.isASCII && $0.isHexDigit }
    }

    /// A whole key in the command line, only when it says it is a group's: 64 bare characters may also
    /// be the start of a person's ID, and the line offers both then (ChatListController).
    static func command(_ raw: String) -> String? {
        let cleaned = clean(raw)
        guard cleaned.prefixed, cleaned.text.count == length, isHex(cleaned.text) else {
            return linked(raw)
        }
        return cleaned.text
    }

    /// KHANDAQ (task 46): the key of the group whose link of today, its web or app form, `KhandaqLink.find` finds in
    /// `raw` (docs/LINKS.md section 6); nil for a person's link, a legacy one (read above, as always), one damaged or too
    /// new, or none.
    static func linked(_ raw: String) -> String? {
        guard case .link(let target) = KhandaqLink.find(raw), target.kind == "g",
              target.form == .web || target.form == .scheme else {
            return nil
        }
        return target.ident
    }
}

/// What the key field of "Join a group" holds: nothing yet, the start of a key, a person's ID, something
/// that is not a key, a group already on this device, or a key to join with.
enum AirGroupKeyVerdict: Equatable {
    case empty
    /// Hex characters so far, fewer than a key has.
    case partial(Int)
    case personId
    case notKey
    case member(String)
    case ok(String)

    static func of(_ raw: String, isMember: (String) -> Bool) -> AirGroupKeyVerdict {
        let text = AirGroupKey.clean(raw).text
        guard !text.isEmpty else {
            return .empty
        }
        guard AirGroupKey.isHex(text) else {
            // KHANDAQ (task 46): a link of today pasted whole (docs/LINKS.md section 6): a group's reads as its key, a
            // person's says it is a person's.
            if let key = AirGroupKey.linked(raw) {
                return isMember(key) ? .member(key) : .ok(key)
            }
            if case .link(let target) = KhandaqLink.find(raw), target.kind == "u" {
                return .personId
            }
            return .notKey
        }
        if text.count == AirToxId.length {
            return .personId
        }
        if text.count < AirGroupKey.length {
            return .partial(text.count)
        }
        guard text.count == AirGroupKey.length else {
            return .notKey
        }
        return isMember(text) ? .member(text) : .ok(text)
    }

    var key: String? {
        if case .ok(let key) = self {
            return key
        }
        return nil
    }

    /// The line under the field; nil keeps the hint.
    var note: String? {
        switch self {
            case .empty, .ok:
                return nil
            case .partial(let typed):
                return String(localized: "air_join_key_partial_format", typed)
            case .personId:
                return String(localized: "air_join_key_person")
            case .notKey:
                return String(localized: "air_join_key_not_key")
            case .member:
                return String(localized: "air_join_key_member")
        }
    }
}

/// The words of a join that toxcore refused at once. A wrong password or a full group shows only
/// later, when the group answers (ActiveSessionCoordinator).
enum AirGroupJoinError {
    static func text(for error: NSError?) -> String {
        switch error.flatMap({ OCTToxErrorGroupJoin(rawValue: $0.code) }) {
            case .some(.badChatId):
                return String(localized: "air_join_key_not_key")
            case .some(.password):
                return String(localized: "group_password_too_long")
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): a group kept with the line of a ban, joined by its
            // link or its ID: that line.
            case .some(.banned):
                return String(localized: "air_group_moderation_banned")
            default:
                return String(localized: "group_join_failed")
        }
    }

    /// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 40): the line of a ban, said by a toast, for an invitation that
    /// objcTox refused because the group banned us here; nil for any other refusal, told as before.
    static func invitationBanned(_ error: NSError?) -> String? {
        guard case .some(.banned) = error.flatMap({ OCTToxErrorGroupInviteAccept(rawValue: $0.code) }) else {
            return nil
        }
        return String(localized: "air_group_moderation_banned")
    }
}

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): what a group that we left says in place of its field and
/// in its dossier: "You were removed from this group." or "You were banned from this group." once toxcore removed us
/// or a ban of our key took us out, by the line objcTox keeps with the group; "You left this group." for one that we
/// left ourselves (docs/GROUP-SETTINGS.md section 8, rule 2). As Android's GroupModeration.leftWords.
enum AirGroupLeftLine {
    static func text(line: String?) -> String {
        if line == kOCTGroupModerationLineBanned {
            return String(localized: "air_group_moderation_banned")
        }
        if line == kOCTGroupModerationLineRemoved {
            return String(localized: "air_group_moderation_removed")
        }
        return String(localized: "air_group_left_bar")
    }

    static func text(for chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) -> String {
        return text(line: chat.isInvalidated ? nil : submanagerGroups.groupModerationLine(in: chat))
    }
}
