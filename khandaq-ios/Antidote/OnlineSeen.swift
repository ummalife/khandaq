// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md sections 6 and 12; on Android OnlineSeenBy): who sees that we are
/// online, a setting of the profile, and the two packets that ask for it. Tox shows our connection to every contact and
/// to every member of our groups whatever a setting says, so this one asks the other Khandaq apps not to show it: My
/// contacts asks the members of groups, Nobody asks contacts and members, Everyone asks nobody.
///
///     to a contact   A3 | 4B 51 ("KQ") | 01 | flags              5 bytes, the friend custom lossless packet 163
///     to a group     66 77 88 11 34 35 | 01 | 72 | flags         9 bytes, an NGC custom packet, lossless
///
/// Bit 0 of the flags: do not show that I am online. The other bits go as 0 and are ignored as they come. Another
/// length, mark, version or id is dropped (section 12.3). Tested with tools/presence/presence_vectors.json.
enum OnlineSeenBy: String {
    case everyone
    /// My contacts: the members of groups are asked.
    case contacts
    case nobody

    /// The id of the packet to a contact.
    static let contactPacketId: UInt8 = 163
    /// The id of the packet to a group, after the header and the version of the NGC custom packets.
    static let memberPacketId: UInt8 = 0x72
    /// The key of the setting in the section "profile" of a backup (docs/PROFILE-BACKUP.md 4.3).
    static let backupKey = "onlineSeenBy"

    private static let doNotShow: UInt8 = 0x01
    private static let contactHeader: [UInt8] = [contactPacketId, 0x4B, 0x51, 0x01]
    private static let memberHeader: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, memberPacketId]

    /// The setting kept as `value`; Everyone for anything else, text or not.
    static func of(_ value: Any?) -> OnlineSeenBy {
        guard let text = value as? String, let setting = OnlineSeenBy(rawValue: text) else {
            return .everyone
        }
        return setting
    }

    /// Whether contacts are asked not to show that we are online.
    var asksContacts: Bool {
        return self == .nobody
    }

    /// Whether the members of groups are.
    var asksMembers: Bool {
        return self != .everyone
    }

    // MARK: What goes

    /// The packet to a contact under this setting.
    var contactPacket: Data {
        return OnlineSeenBy.packet(OnlineSeenBy.contactHeader, asks: asksContacts)
    }

    /// The packet to a member, or to a whole group, under this setting.
    var memberPacket: Data {
        return OnlineSeenBy.packet(OnlineSeenBy.memberHeader, asks: asksMembers)
    }

    private static func packet(_ header: [UInt8], asks: Bool) -> Data {
        return Data(header + [asks ? doNotShow : 0])
    }

    // MARK: What comes

    /// Whether the contact who sent this packet asks not to be shown online; nil for a packet that is dropped.
    static func readContact(_ data: Data) -> Bool? {
        return read(contactHeader, data)
    }

    /// The same of a member of a group.
    static func readMember(_ data: Data) -> Bool? {
        return read(memberHeader, data)
    }

    private static func read(_ header: [UInt8], _ data: Data) -> Bool? {
        let bytes = [UInt8](data)
        guard bytes.count == header.count + 1, Array(bytes[0..<header.count]) == header else {
            return nil
        }
        return bytes[header.count] & doNotShow != 0
    }
}

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.7): what shows in place of "online" and of any time of somebody
/// whose presence is approximate: up to 3 days, 7 days and 30 days ago, then longer or never. The last millisecond of
/// each belongs to it; a date in the future (a clock moved back) is recent.
enum OnlineSeenWords: String {
    case recently
    case week
    case month
    case long

    static let recentlyMs: Int64 = 3 * 86_400_000
    static let weekMs: Int64 = 7 * 86_400_000
    static let monthMs: Int64 = 30 * 86_400_000

    /// The words of somebody online now, or last seen `seenMsAgo` milliseconds ago (nil: no date).
    static func of(online: Bool, seenMsAgo: Int64?) -> OnlineSeenWords {
        if online {
            return .recently
        }
        guard let ago = seenMsAgo else {
            return .long
        }
        if ago <= recentlyMs {
            return .recently
        }
        if ago <= weekMs {
            return .week
        }
        return ago <= monthMs ? .month : .long
    }

    /// The same of somebody seen `secondsAgo` seconds ago as AirReach has it; nil for no date.
    static func of(online: Bool, secondsAgo: TimeInterval?) -> OnlineSeenWords {
        return of(online: online, seenMsAgo: secondsAgo.map { Int64(($0 * 1000).rounded()) })
    }

    /// The key of its words in Localizable.strings.
    var key: String {
        switch self {
            case .recently:
                return "air_seen_recently"
            case .week:
                return "air_seen_week"
            case .month:
                return "air_seen_month"
            case .long:
                return "air_seen_long_ago"
        }
    }

    var text: String {
        return String(localized: key)
    }
}

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6; on Android AirPresence): whose presence is approximate, and what
/// that changes of what shows. Approximate changes what is shown and nothing of the connection: sending, the tray of
/// messages in transit, files, calls and invitations go by the link as toxcore has it.
enum OnlineSeenRules {
    /// Rule 1: a contact is approximate when they ask, when we ask contacts (Nobody: it is mutual), or while all this
    /// device has of them is a time from before the profile was restored or imported (`dateFromFile`, 12.9 rule 3).
    static func contactApproximate(setting: OnlineSeenBy, asks: Bool, dateFromFile: Bool = false) -> Bool {
        return asks || setting.asksContacts || dateFromFile
    }

    /// Rule 2: a member is approximate when they ask or when we ask members. Where a contact of ours stands behind the
    /// member, the contact is heard first: while the link with that contact is up the contact alone decides by rule 1;
    /// while it is not, the member is approximate when either of the two asks, or we do. `contactAsks` and
    /// `contactOnline` are nil for a member with no contact behind them.
    static func memberApproximate(setting: OnlineSeenBy, asks: Bool, contactAsks: Bool?, contactOnline: Bool?) -> Bool {
        if let contactAsks = contactAsks {
            if contactOnline == true {
                return contactApproximate(setting: setting, asks: contactAsks)
            }
            return asks || contactAsks || setting.asksMembers
        }
        return asks || setting.asksMembers
    }

    /// Rule 4: "online in «Book club»" (inbox #81), said of a contact who is away, only when neither the contact nor
    /// the member who stands for them in that group is approximate.
    static func named(setting: OnlineSeenBy, contactAsks: Bool, memberAsks: Bool) -> Bool {
        return !contactAsks && !memberAsks && setting == .everyone
    }

    /// Rule 8: before an act somebody approximate reads as somebody online, only without that word; once the person
    /// acted, the truth is said as ever.
    static func offeredAsOnline(online: Bool, approximate: Bool) -> Bool {
        return online || approximate
    }

    /// 12.8: the chat list says why its filter Online is empty.
    enum EmptyOnline: String {
        /// Nobody is online.
        case noOnline
        /// We ask everybody (Nobody), so we do not see who is online either; with a button to the setting.
        case presenceHidden
        /// Our own node is not online, so nobody's presence is known.
        case presenceUnknown
        /// A search found nothing, as with every filter.
        case noMatch
    }

    static func emptyOnline(setting: OnlineSeenBy, ownNodeOnline: Bool, searching: Bool) -> EmptyOnline {
        if searching {
            return .noMatch
        }
        if setting == .nobody {
            return .presenceHidden
        }
        return ownNodeOnline ? .noOnline : .presenceUnknown
    }
}

/// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6 and 12.9): what the profile open now chose in Settings > Privacy >
/// Who sees that I'm online, and when it was last restored or imported, for every screen that shows somebody's presence.
/// The session sets it as it starts (ActiveSessionCoordinator) and Settings at each change of the choice
/// (SettingsTabCoordinator); before the first profile opens it is Everyone, never restored. A change is posted
/// (`didChange`): the screens open read their rows again.
enum OnlineSeenNow {
    static let didChange = Notification.Name("KhandaqOnlineSeenDidChange")

    private(set) static var setting: OnlineSeenBy = .everyone
    /// In seconds since 1970; 0 when never.
    private(set) static var restoredAt: TimeInterval = 0

    static func update(setting: OnlineSeenBy, restoredAt: TimeInterval) {
        guard setting != self.setting || restoredAt != self.restoredAt else {
            return
        }
        self.setting = setting
        self.restoredAt = restoredAt
        NotificationCenter.default.post(name: didChange, object: nil)
    }

    /// What `user`, the profile open now, keeps: read from its database as the session starts, before anybody said
    /// anything again, and at each change of the choice.
    static func update(from user: OCTSubmanagerUser) {
        update(setting: OnlineSeenBy.of(user.onlineSeenBy), restoredAt: user.onlineSeenRestoredAt)
    }

    /// Rule 1 of 12.6 for this contact now: they ask, we ask contacts, or all this device has of them is a time from
    /// before the profile was restored or imported, read from the Tox save (12.9, rule 3). A contact linked now is past
    /// that: what they ask comes with the link.
    static func contact(_ friend: OCTFriend) -> Bool {
        guard !friend.isInvalidated else {
            return false
        }
        let seen = friend.lastSeenOnlineInterval
        let dateFromFile = restoredAt > 0 && friend.connectionStatus == .none && seen > 0 && seen < restoredAt
        return OnlineSeenRules.contactApproximate(setting: setting, asks: friend.hidesOnline, dateFromFile: dateFromFile)
    }

    /// The words of 12.7 of this contact while their presence shows approximately and our own node is online; nil while
    /// it shows exactly, while nothing of it is known, and for a request not answered yet (12.6, rule 7).
    static func words(of friend: OCTFriend,
                      ownNode: AirNetworkState = AirSelfNetwork.state,
                      now: TimeInterval = Date().timeIntervalSince1970) -> OnlineSeenWords? {
        guard ownNode.isOnline, contact(friend) else {
            return nil
        }
        return AirReach.friend(connection: friend.connectionStatus,
                               lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                               now: now,
                               selfLinkSettling: SelfConnectionTracker.friendLinksMayStillBeConnecting,
                               askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                               approximate: true).approximateWords
    }

    /// Rule 2 of 12.6 for a member, by what objcTox read of the group (OCTSubmanagerGroups.onlineSeenOfMembers); nil
    /// for a member who does not ask and has no contact of ours behind them. Never for your own row: nobody asks it.
    static func member(_ facts: OCTOnlineSeenMember?) -> Bool {
        return OnlineSeenRules.memberApproximate(setting: setting,
                                                 asks: facts?.asks ?? false,
                                                 contactAsks: facts?.contactAsks?.boolValue,
                                                 contactOnline: facts?.contactAsks == nil ? nil : facts?.contactOnline)
    }
}
