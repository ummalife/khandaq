// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// The Air screen (design/redesign/02-plan.md, screens 1 and 2) as plain values. Nothing here touches
// Realm or a view; UIKit is imported only for IndexPath rows and sections. AirListDataSource turns
// chats, friends and requests into these values, and AirListBuilder decides the sections, their order,
// filtering, empty states and every count on the screen, so the rules can be tested on their own and
// no two numbers come from different places.

/// The filter pills. `all` is the resting state: tapping the active pill again returns to it.
enum AirFilter: Int {
    case all
    case requests
    case transit
    case favorites
    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md): the people online now, by their real presence; no
    /// groups. Appended after the cases that were, so their raw values stay (section 1).
    case online

    /// The pills, in the order they stand on screen. KHANDAQ (0.2.65, tester feedback): everything has a pill
    /// of its own, first; without it the list a swipe or a second tap led to was a folder nobody could see.
    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 1): All, Online, In transit, Requests,
    /// Favorites.
    static let pills: [AirFilter] = [.all, .online, .transit, .requests, .favorites]

    /// Order for the sideways swipe on the list: the pills from left to right.
    static let swipeOrder: [AirFilter] = pills

    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 1): a filter by the name it is kept by; a
    /// name this version does not know (a later version's, or none) is All.
    init(name: String) {
        self = AirFilter.pills.first { $0.accessibilityName == name } ?? .all
    }

    /// The filter a tap on `tapped` shows while `self` shows: the pill shown again goes back to All.
    func afterTap(on tapped: AirFilter) -> AirFilter {
        return tapped == self ? .all : tapped
    }

    /// Kept for the life of the process: a theme or language rebuild keeps the filter, a cold start
    /// always opens on everything.
    static var current: AirFilter = .all

    /// Stable name for accessibility identifiers, which the UI tests use.
    var accessibilityName: String {
        switch self {
            case .all:
                return "all"
            case .requests:
                return "requests"
            case .transit:
                return "transit"
            case .favorites:
                return "favorites"
            case .online:
                return "online"
        }
    }
}

/// Our own node, for the quiet line under the name in the "you" block.
enum AirNetworkState: Equatable {
    /// Online, UDP: peers are reached directly.
    case direct
    /// Online through a TCP relay.
    case relay
    /// The device has a network, Tox is not connected yet.
    case connecting
    /// KHANDAQ (RU wave 1, C5): the device has a network, and for 3 minutes nothing got through it
    /// (RestrictedNetworkMode): a whitelist or a shutdown of mobile internet, usually. Tox keeps trying, slowly.
    case restricted
    /// No network at all: whatever is sent waits on this device.
    case offline

    /// `restricted`: the restricted-network mode is on; it turns connecting into restricted. KHANDAQ (iOS return to the
    /// network, docs/NETWORK.md rule 69): `checkingAfterReturn`: back on the screen, nobody was heard from yet
    /// (ReturnCheck): online as toxcore says reads connecting.
    init(connection: OCTToxConnectionStatus, networkReachable: Bool, restricted: Bool = false,
         checkingAfterReturn: Bool = false) {
        switch connection {
            case .UDP:
                self = checkingAfterReturn ? .connecting : .direct
            case .TCP:
                self = checkingAfterReturn ? .connecting : .relay
            case .none:
                if !networkReachable {
                    self = .offline
                }
                else {
                    self = restricted ? .restricted : .connecting
                }
        }
    }

    /// KHANDAQ (UX-1, NET-01): our own node is online, directly or through a relay: toxcore says so
    /// (tox_self_get_connection_status), which a network of only the local peers satisfies too. Off, connecting and a
    /// restricted network are not: nothing leaves this device then, and nothing of the others' presence is known.
    var isOnline: Bool {
        return self == .direct || self == .relay
    }
}

/// Our own node as every screen tells it (redesign stage 3, E4): the session keeps it current, and the
/// line under the name, the Network screen and the hint under the message field read it.
enum AirSelfNetwork {
    static let didChange = Notification.Name("KhandaqAirSelfNetworkDidChange")

    private(set) static var state: AirNetworkState = .connecting

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): `contactsChanged`: what reads connecting of the
    /// contacts after a return changed (ReturnCheck); it is announced with our node as it was, and the screens read
    /// their rows again.
    static func update(_ newState: AirNetworkState, contactsChanged: Bool = false) {
        guard newState != state || contactsChanged else {
            return
        }
        state = newState
        NotificationCenter.default.post(name: didChange, object: nil)
    }
}

/// KHANDAQ (PRS-03, O5, the owner's task 36; docs/DESIGN-online-badge.md section 4): as our own node comes online,
/// toxcore reports the contacts one after another, and each came and went as a dot of its own while the list moved.
/// The list keeps showing our node as it was until those reports settle: no change of presence for `quiet` seconds,
/// and at most `longest` seconds after our node came online. Then the dots of that moment come together. Times are
/// the system's uptime.
struct AirPresenceSettling: Equatable {
    static let quiet: TimeInterval = 1.5
    static let longest: TimeInterval = 6

    /// Our own node as the list shows it until `ends`: as it was before it came online.
    let shown: AirNetworkState
    let began: TimeInterval
    private(set) var ends: TimeInterval

    /// Our node came online at `now`; `before` is what the list showed of it.
    init(shown before: AirNetworkState, at now: TimeInterval) {
        shown = before
        began = now
        ends = now + AirPresenceSettling.quiet
    }

    /// A contact or a member came or went at `now`: the reports go on, and so does the hold, never past `longest`.
    mutating func presenceChanged(at now: TimeInterval) {
        ends = min(max(ends, now + AirPresenceSettling.quiet), began + AirPresenceSettling.longest)
    }

    func holds(at now: TimeInterval) -> Bool {
        return now < ends
    }

    /// Our node as the list shows it at `now`: as it was while the hold lasts, then as it is.
    func ownNode(_ actual: AirNetworkState, at now: TimeInterval) -> AirNetworkState {
        return holds(at: now) && actual.isOnline ? shown : actual
    }
}

// MARK: - The band of no network

/// What the band under the header of the chat list and of a conversation says (KHANDAQ 0.2.57,
/// SPEC-network part 2).
enum AirNetworkNoticePhase: Equatable {
    /// Nothing: there is a network, or it went less than 3 s ago.
    case hidden
    /// "No network": the system has said for 3 s in a row that the device has no usable network.
    case offline
    /// "Connecting": the network is back and our node is not online yet.
    case connecting
    /// "Back online": our node is online again. For 1.5 s, then the band goes.
    case backOnline
}

/// Runs the work of the notice later: on the main queue in the app, on a clock of their own in the tests.
protocol AirNoticeScheduling: AnyObject {
    /// Runs `work` after `delay` seconds, unless the returned timer is cancelled first.
    func schedule(after delay: TimeInterval, _ work: @escaping () -> Void) -> AirNoticeTimer
}

/// A piece of work an AirNoticeScheduling holds until it runs or is cancelled.
final class AirNoticeTimer {
    private var cancelWork: (() -> Void)?

    init(cancel: @escaping () -> Void) {
        cancelWork = cancel
    }

    func cancel() {
        cancelWork?()
        cancelWork = nil
    }
}

/// The work of the notice on the main queue, where the session feeds it.
final class AirMainQueueNoticeScheduler: AirNoticeScheduling {
    func schedule(after delay: TimeInterval, _ work: @escaping () -> Void) -> AirNoticeTimer {
        let item = DispatchWorkItem(block: work)
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: item)
        return AirNoticeTimer {
            item.cancel()
        }
    }
}

/// When the band of no network shows and what it says. The session tells it whether the system reports
/// a usable network and whether our node is online; the time does the rest:
/// - no network for 3 s in a row: "No network", for as long as there is none. A shorter drop, such as
///   a handover from Wi-Fi to mobile data, shows nothing;
/// - the network back: "Connecting" until our node is online, then "Back online" for 1.5 s, then the
///   band goes. Our node still not online 30 s after the network came back: the band goes anyway, and
///   the line under the name and the hint under the field keep saying the state;
/// - the network gone again while the band is up: "No network" once it has been gone for 3 s;
/// - our node connecting while there is a network is not this notice: the line under the name says it.
/// The desktop (Air::NoNetworkNotice) and Android (NoNetworkNotice) follow the same rule.
final class AirNetworkNotice {
    static let offlineDelay: TimeInterval = 3
    static let backOnlineTime: TimeInterval = 1.5
    static let connectingCap: TimeInterval = 30

    /// Posted on the main queue whenever `phase` changes.
    static let didChange = Notification.Name("KhandaqAirNetworkNoticeDidChange")

    /// The band of every screen, fed by the session (ActiveSessionCoordinator).
    static let shared = AirNetworkNotice(scheduler: AirMainQueueNoticeScheduler()) { _, _ in
        NotificationCenter.default.post(name: AirNetworkNotice.didChange, object: nil)
    }

    private(set) var phase: AirNetworkNoticePhase = .hidden

    private let scheduler: AirNoticeScheduling
    private let onChange: (_ previous: AirNetworkNoticePhase, _ current: AirNetworkNoticePhase) -> Void
    private var networkAvailable = true
    private var nodeOnline = false
    private var lossTimer: AirNoticeTimer?
    private var phaseTimer: AirNoticeTimer?
    /// How many times the band has come, and the last of them a screen reader heard (takeAnnouncement).
    private var appearances = 0
    private var announcedAppearance = 0

    #if DEBUG
    /// QA only (khandaq://qa/net_notice): the band takes our node for offline, so "Connecting" stays.
    var qaHoldsNodeOffline = false {
        didSet {
            follow(nodeOnline: reportedNodeOnline && !qaHoldsNodeOffline)
        }
    }
    private var reportedNodeOnline = false
    #endif

    /// `onChange` hears every change of `phase`: the phase before it and the phase now.
    init(scheduler: AirNoticeScheduling,
         onChange: @escaping (_ previous: AirNetworkNoticePhase, _ current: AirNetworkNoticePhase) -> Void = { _, _ in }) {
        self.scheduler = scheduler
        self.onChange = onChange
    }

    /// Whether the system reports a usable network now.
    func networkChanged(available: Bool) {
        guard available != networkAvailable else {
            return
        }
        networkAvailable = available
        if available {
            lossTimer?.cancel()
            lossTimer = nil
            if phase == .offline {
                enter(nodeOnline ? .backOnline : .connecting)
            }
        }
        else if phase != .offline {
            lossTimer = scheduler.schedule(after: AirNetworkNotice.offlineDelay) { [weak self] in
                self?.networkStayedAway()
            }
        }
    }

    /// Whether our node is online now.
    func nodeChanged(online: Bool) {
        #if DEBUG
        reportedNodeOnline = online
        follow(nodeOnline: online && !qaHoldsNodeOffline)
        #else
        follow(nodeOnline: online)
        #endif
    }

    /// Whether a screen reader is to hear the title now: once each time the band comes, for the first
    /// screen with the band on it that asks.
    func takeAnnouncement() -> Bool {
        guard phase != .hidden, announcedAppearance != appearances else {
            return false
        }
        announcedAppearance = appearances
        return true
    }

    private func follow(nodeOnline online: Bool) {
        guard online != nodeOnline else {
            return
        }
        nodeOnline = online
        if online && phase == .connecting {
            enter(.backOnline)
        }
    }

    private func networkStayedAway() {
        lossTimer = nil
        if !networkAvailable {
            enter(.offline)
        }
    }

    private func enter(_ next: AirNetworkNoticePhase) {
        phaseTimer?.cancel()
        phaseTimer = nil
        switch next {
            case .backOnline:
                phaseTimer = scheduler.schedule(after: AirNetworkNotice.backOnlineTime) { [weak self] in
                    self?.enter(.hidden)
                }
            case .connecting:
                phaseTimer = scheduler.schedule(after: AirNetworkNotice.connectingCap) { [weak self] in
                    self?.enter(.hidden)
                }
            case .hidden, .offline:
                break
        }
        guard next != phase else {
            return
        }
        let previous = phase
        phase = next
        if previous == .hidden {
            appearances += 1
        }
        onChange(previous, next)
    }
}

/// How the person or group behind a row can be reached right now.
enum AirReach: Equatable {
    /// Online, the link goes straight to their device.
    case direct
    /// Online through a TCP relay.
    case relay
    /// Not online; seconds since they were last seen.
    case away(secondsAgo: TimeInterval)
    /// Added by our request and never online since: it has not been answered yet.
    case pending
    /// Not linked yet, but active within the last day while our own node has only just come online:
    /// their link is most likely still being set up (KHANDAQ #178), so the row says so instead of a
    /// stale "last seen". KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): or linked as toxcore says,
    /// while nothing of them was heard since a return to the screen (ReturnCheck).
    case connecting
    /// A group and how many of its members are online; zero when nobody is or it is not connected.
    case group(online: Int)
    /// Saved messages: never sent anywhere.
    case local
    /// KHANDAQ (UX-1, NET-01): our own node is not online (head-and-field, "Our own node is off or connecting"): nothing
    /// of the person's or the group's presence is known until it is back. The header says the state of our node in the
    /// words of the Network screen; a row of the list says nothing of presence.
    case ownNode(AirNetworkState)
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): a person whose presence shows approximately: they asked not to
    /// be shown online, or we ask the same of them (it is mutual). Inside is the reach as toxcore has it, which sending,
    /// the tray and the marks go by (`isLive`); what shows is no dot and the words of 12.7 (`approximateWords`), in place
    /// of "online", "connecting" and any time last seen. Made by `shownAs(approximately:)` only.
    indirect case approximate(AirReach)

    /// A message sent now would arrive now.
    var isLive: Bool {
        switch self {
            case .direct, .relay:
                return true
            case .group(let online):
                return online > 0
            case .approximate(let reach):
                return reach.isLive
            case .away, .pending, .connecting, .local, .ownNode:
                return false
        }
    }

    /// KHANDAQ (PRS-02): shown as online, with the dot and the word "online": linked now, and nothing asks to show it
    /// approximately. The filter Online and the order of a list to choose from go by it too.
    var showsOnline: Bool {
        if case .approximate = self {
            return false
        }
        return isLive
    }

    /// KHANDAQ (PRS-02): the reach as toxcore has it, however it shows.
    var connection: AirReach {
        if case .approximate(let reach) = self {
            return reach
        }
        return self
    }

    /// KHANDAQ (PRS-02): whether it shows approximately.
    var isApproximate: Bool {
        if case .approximate = self {
            return true
        }
        return false
    }

    /// KHANDAQ (PRS-02, 12.6): the same reach, shown `approximately` or exactly. A request not answered yet keeps its
    /// words (rule 7); a group, Saved Messages and our own node not online say nothing of a person: they stay as they
    /// are.
    func shownAs(approximately: Bool) -> AirReach {
        let reach = connection
        switch reach {
            case .direct, .relay, .away, .connecting:
                return approximately ? .approximate(reach) : reach
            case .pending, .group, .local, .ownNode, .approximate:
                return reach
        }
    }

    /// KHANDAQ (PRS-02, 12.7): the words in place of the person's presence while it shows approximately; nil while it
    /// is exact. Somebody linked or still connecting was here within the day.
    var approximateWords: OnlineSeenWords? {
        guard case .approximate(let reach) = self else {
            return nil
        }
        if case .away(let secondsAgo) = reach {
            return OnlineSeenWords.of(online: false, secondsAgo: secondsAgo)
        }
        return OnlineSeenWords.of(online: true, secondsAgo: nil)
    }

    /// KHANDAQ (UX-1, NET-01): the reach as this device knows it while our own node is `ownNode`: itself while our node
    /// is online; otherwise presence is not known (`ownNode`), whatever toxcore still counts. toxcore keeps a link, and
    /// the members of a group, for a while after the network goes. Saved Messages and a request not answered yet are not
    /// presence and stay.
    func known(ownNode: AirNetworkState) -> AirReach {
        guard !ownNode.isOnline else {
            return self
        }
        switch self {
            case .local, .pending:
                return self
            default:
                return .ownNode(ownNode)
        }
    }

    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3; on Android AirPresence): whether a contact is online as a
    /// list of people says it, with the dot on the tile and in words: the link to them is up, straight or through a
    /// relay, and our own node is online. The rows of the chat list say the same by `friend` and `known`. KHANDAQ (iOS
    /// return to the network, docs/NETWORK.md rule 69): not while nothing of them was heard since a return to the
    /// screen (`checkingAfterReturn`, ReturnCheck).
    static func isOnline(connection: OCTToxConnectionStatus, ownNode: AirNetworkState = AirSelfNetwork.state,
                         checkingAfterReturn: Bool = false) -> Bool {
        return connection != .none && ownNode.isOnline && !checkingAfterReturn
    }

    /// `selfLinkSettling`: our own node came online less than a minute ago
    /// (SelfConnectionTracker.friendLinksMayStillBeConnecting). `askedAt`: for a contact made by
    /// accepting their request, when it came (AirLocalStore.askedAt); nil for a contact made by our own
    /// request. KHANDAQ (PRS-02): `approximate`: what shows of their presence is approximate (OnlineSeenNow.contact).
    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): `checkingAfterReturn`: nothing of them was heard
    /// since a return to the screen (ReturnCheck): linked as toxcore says, they read connecting.
    static func friend(connection: OCTToxConnectionStatus,
                       lastSeenOnlineInterval: TimeInterval,
                       now: TimeInterval,
                       selfLinkSettling: Bool = false,
                       askedAt: Date? = nil,
                       approximate: Bool = false,
                       checkingAfterReturn: Bool = false) -> AirReach {
        return link(connection: connection, lastSeenOnlineInterval: lastSeenOnlineInterval, now: now,
                    selfLinkSettling: selfLinkSettling, askedAt: askedAt, checkingAfterReturn: checkingAfterReturn)
            .shownAs(approximately: approximate)
    }

    /// KHANDAQ (PRS-02): the contact's reach as toxcore has it, however it shows (`friend`).
    private static func link(connection: OCTToxConnectionStatus,
                             lastSeenOnlineInterval: TimeInterval,
                             now: TimeInterval,
                             selfLinkSettling: Bool,
                             askedAt: Date?,
                             checkingAfterReturn: Bool) -> AirReach {
        switch connection {
            case .UDP:
                return checkingAfterReturn ? .connecting : .direct
            case .TCP:
                return checkingAfterReturn ? .connecting : .relay
            case .none:
                // KHANDAQ (QA 2026-11-14, F2): toxcore has no last-online time for anyone who has not
                // connected since being added, also when they asked us and we accepted, and that read as
                // our own request waiting for a reply. They were online when their request came, which
                // stands for the time they were last seen until toxcore has one.
                let lastSeen = lastSeenOnlineInterval > 0 ? lastSeenOnlineInterval : (askedAt?.timeIntervalSince1970 ?? 0)
                guard lastSeen > 0 else {
                    return .pending
                }
                let secondsAgo = max(0, now - lastSeen)
                if selfLinkSettling && secondsAgo < 86400 {
                    return .connecting
                }
                return .away(secondsAgo: secondsAgo)
        }
    }

    /// How many of a person's undelivered messages wait in transit: all of them while the person is
    /// away, none while they are online, when the conversation shows the same messages as leaving or
    /// sent (AirEntryStatus.ofOutgoingText).
    func messagesInTransit(undelivered: Int) -> Int {
        return isLive ? 0 : undelivered
    }
}

/// The state of our own last message in a row, drawn in front of the preview.
enum AirDelivery: Equatable {
    case transit
    case sent
    case delivered
    /// KHANDAQ (0.2.57): the person has seen it (two teal checks), as the conversation shows it.
    case seen

    /// Our own last text to one person, by the conversation's rule (AirEntryStatus.ofOutgoingText):
    /// in transit while the person is away, a clock while it is leaving, then sent and delivered, and
    /// seen once the person's read receipt reached past it (AirEntryStatus.applyingSeen).
    static func ofOutgoingText(isDelivered: Bool, messageId: Int32, personOnline: Bool, seen: Bool = false) -> AirDelivery {
        let status = AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: isDelivered, messageId: messageId, personOnline: personOnline)
        switch status.applyingSeen(seen) {
            case .seen:
                return .seen
            case .delivered:
                return .delivered
            case .sent:
                return .sent
            default:
                return .transit
        }
    }
}

/// One row of the list: a conversation, or a contact who has no conversation yet.
struct AirEntry: Equatable {
    enum Kind: Equatable {
        case direct
        case group
        case saved
        /// A contact without a conversation: opening the row starts one.
        case contact
    }

    enum PreviewStyle: Equatable {
        case message
        case draft
        case typing
        /// A quiet explanation instead of a message (a request waiting for an answer, saved messages).
        case hint
    }

    /// The chat's unique identifier, or the friend's public key for a contact without a chat.
    let id: String
    let kind: Kind
    let title: String
    let reach: AirReach
    let preview: String
    let previewStyle: PreviewStyle
    let lastDelivery: AirDelivery?
    let timeText: String
    /// When the conversation last moved (lastActivityDateInterval); zero for a contact without one.
    let activity: TimeInterval
    let transitCount: Int
    let unreadCount: Int
    let isFavorite: Bool
    let avatarData: Data?
    /// AirTone index for the initials, from the friend's public key or the group's chat id.
    let tone: Int
    /// KHANDAQ (0.2.57): Khandaq Community, which stands above the other conversations.
    var isPinned = false
    /// KHANDAQ (wave 1, 30.11.2026): the place among the pinned at the top of the list (ChatPinsStore): 0 for Saved
    /// Messages, then the chats the person pinned, the one pinned last first; nil when not pinned. Khandaq Community,
    /// pinned by the app (isPinned), has none and stands last of them.
    var pinOrder: Int?
    /// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md): the marks of the chat from ChatBadgeBook's summary: its new
    /// reactions to our messages (the disc shows the newest emoji) and its unread mentions of us (the `@`), with the
    /// first message of each kind in the log, where the chat opens when nothing is unread (§4).
    var reactionCount = 0
    var reactionEmoji: String?
    var reactionTarget: String?
    var mentionCount = 0
    var mentionTarget: String?
    /// KHANDAQ (redesign v2, C02, docs/DESIGN-chatlist-badges.md §3): the chat's notifications are muted now
    /// (muted_until, docs/SOUNDS.md rule 11): the row shows the bell off after its preview. Not a flag: it changes none
    /// of them. Saved Messages, a contact without a chat and a request are never muted.
    var isMuted = false
    /// KHANDAQ (redesign v2, C02; on Android Entry.previewAuthor): who wrote a group's last message, when it is a
    /// member's message and not ours: the row puts the name, strong, before a middle dot and the preview. Empty
    /// otherwise.
    var previewAuthor = ""
    /// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 43): the glyph of the tile of a row of the list of
    /// topics, General's `#` or a topic's emoji or first letter, in `tone` on the sunken ground; nil for any other row.
    var topicGlyph: String?
    /// KHANDAQ (GRP-16 stage 3, rule 43): the topic of the row is closed: a lock after its preview, and so it is said.
    var isClosedTopic = false
    /// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): the glyph the preview opens with, after the member and the
    /// dot: of a photo, a video, a voice message or an album; nil for any other preview.
    var previewGlyph: ChatListMedia.Glyph?
    /// KHANDAQ (inbox #256, rule 12): what the message is ("Photo", "Album: 5 photos") when the preview is the words of
    /// its caption: said before them, as a label; nil otherwise.
    var previewKind: String?

    /// KHANDAQ (0.2.60): Khandaq Community, the one group pinned, whose tile is the logo of the app.
    var isCommunity: Bool {
        return kind == .group && isPinned
    }

    /// KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark of our last message the row shows and VoiceOver says:
    /// before the words of a message only. A line that shows a draft or typing has none, as on the desktop: nothing of
    /// a draft went anywhere, and typing is theirs; a hint has no message.
    var shownDelivery: AirDelivery? {
        return previewStyle == .message ? lastDelivery : nil
    }

    /// KHANDAQ (PRS-03, O5, the owner's task 36; docs/DESIGN-online-badge.md section 4): the section of the row,
    /// whatever anybody's presence and our own node: the pinned, Saved Messages once unpinned, and every other row in
    /// Chats, by its last activity. Until 22.12.2026 the rows stood in Online now and Offline while our node was online,
    /// and a phone coming online moved them between the two one by one. Who is online shows by the dot and the filter
    /// Online, whose rows stand in Online now (`underOnline`).
    func section(underOnline: Bool = false) -> AirSectionKind {
        if isPinned || pinOrder != nil {
            return .pinned
        }
        if kind == .saved {
            return .saved
        }
        return underOnline ? .live : .chats
    }
}

/// What a card above the sections asks for.
enum AirRequestKind: Equatable {
    /// Someone asks to become a contact; only their key is known.
    case contact
    /// A contact invites you to a group (E12). Joining goes through them, so it works only while
    /// they are online.
    case group(name: String, inviter: String, inviterOnline: Bool)
    /// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): a member of a group asks to become a contact
    /// ("Add to contacts" on you there): their name in the group and the group's name.
    case member(name: String, group: String)
}

/// An incoming friend request or group invitation, drawn as a card above the sections.
struct AirRequest: Equatable {
    let id: String
    /// The person asking, or for an invitation the contact who sent it.
    let publicKey: String
    let message: String
    let timeText: String
    let date: TimeInterval
    let kind: AirRequestKind

    init(id: String, publicKey: String, message: String, timeText: String, date: TimeInterval, kind: AirRequestKind = .contact) {
        self.id = id
        self.publicKey = publicKey
        self.message = message
        self.timeText = timeText
        self.date = date
        self.kind = kind
    }
}

/// A message that matched the command line, listed under the rows while searching.
struct AirMessageHit: Equatable {
    let id: String
    let chatId: String
    let title: String
    let snippet: String
    let timeText: String
    /// KHANDAQ (redesign v2, C02; on Android MessageHit.author, 6415e2188): who wrote it in a group, before the words
    /// and the dot between them (ForwardHeaders.dot); "" for our own messages and in a person's chat, where the title
    /// says who.
    var author = ""
}

enum AirSectionKind: Equatable {
    case requests
    /// KHANDAQ (0.2.57, owner 2026-11-16): Khandaq Community, at the top of the conversations wherever it is
    /// in the list (the filter or the query keeps it) and online or not. KHANDAQ (wave 1, 30.11.2026): with Saved
    /// Messages above it and the chats the person pinned between them, at the top of the list, above the requests.
    case pinned
    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 2): the rows under the filter Online.
    case live
    /// KHANDAQ (PRS-03, O5): every conversation not pinned, whatever anybody's presence (docs/DESIGN-online-badge.md
    /// section 4). Until 22.12.2026 only while our own node was not online, in place of Online now and Offline.
    case chats
    /// Saved Messages, once the person unpinned it.
    case saved
    case messages

    /// Request cards carry their own label, and the pinned rows stand alone; every other section has a
    /// heading with its count.
    var hasHeading: Bool {
        return self != .requests && self != .pinned
    }

    /// The order sections stand in, top to bottom.
    static let order: [AirSectionKind] = [.pinned, .requests, .live, .chats, .saved, .messages]
}

enum AirItem: Equatable {
    case request(AirRequest)
    case entry(AirEntry)
    case message(AirMessageHit)

    /// Identity for animated updates: a person keeps the same id when their row changes section.
    var id: String {
        switch self {
            case .request(let request):
                return "request:" + request.id
            case .entry(let entry):
                return "entry:" + entry.id
            case .message(let hit):
                return "message:" + hit.id
        }
    }
}

/// What the list says when it has nothing to show for the current filter or query.
enum AirEmptyState: Equatable {
    /// No contacts and no requests yet: only saved messages.
    case nothingYet
    /// The command line matched nothing.
    case noMatch
    case noRequests
    case noTransit
    /// Nothing starred: only saved messages.
    case noFavorites
    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 4): our own node is online and no person is.
    case noOnline
    /// The Online filter while our own node is not online (the state it is in): nothing of anyone's presence is known,
    /// so the list never says that nobody is online then.
    case presenceUnknown(AirNetworkState)
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): the Online filter while we ask everybody not to show that we
    /// are online (Nobody): it is mutual, so nobody's presence shows, and the list says why, with a button to the
    /// setting; while our own node is offline too, since waiting would not help.
    case presenceHidden
}

/// The numbers on the pills, counted over everything whatever the filter or the query.
struct AirCounts: Equatable {
    var requests = 0
    var transit = 0
}

struct AirSnapshot: Equatable {
    struct Section: Equatable {
        let kind: AirSectionKind
        let items: [AirItem]
    }

    let sections: [Section]
    let counts: AirCounts
    let emptyState: AirEmptyState?

    static let empty = AirSnapshot(sections: [], counts: AirCounts(), emptyState: nil)

    func item(at indexPath: IndexPath) -> AirItem? {
        guard indexPath.section >= 0, indexPath.section < sections.count else {
            return nil
        }
        let items = sections[indexPath.section].items
        guard indexPath.row >= 0, indexPath.row < items.count else {
            return nil
        }
        return items[indexPath.row]
    }

    func entry(at indexPath: IndexPath) -> AirEntry? {
        if case .entry(let entry)? = item(at: indexPath) {
            return entry
        }
        return nil
    }

    var itemCount: Int {
        return sections.reduce(0) { $0 + $1.items.count }
    }

    /// KHANDAQ (accessibility I-56, 23.12.2026): what a screen reader comes to in the list, in its order: each
    /// section's heading where it has one, then its rows.
    var stops: [AirListStop] {
        var all: [AirListStop] = []
        for (index, section) in sections.enumerated() {
            if section.kind.hasHeading {
                all.append(.heading(section: index))
            }
            for row in section.items.indices {
                all.append(.row(IndexPath(row: row, section: index)))
            }
        }
        return all
    }
}

/// KHANDAQ (accessibility I-56): one stop of a screen reader in the list (AirSnapshot.stops).
enum AirListStop: Equatable {
    case heading(section: Int)
    case row(IndexPath)
}

enum AirListBuilder {
    /// `ownNode`: our own node; while it is not online the filter Online shows nobody (NET-01). It changes no section.
    /// KHANDAQ (PRS-02, 12.8): `onlineSeenBy`: who sees that we are online; under Nobody the filter Online says why it is
    /// empty. It changes no section either.
    static func build(entries: [AirEntry],
                      requests: [AirRequest],
                      messageHits: [AirMessageHit] = [],
                      filter: AirFilter,
                      query: String,
                      ownNode: AirNetworkState = .direct,
                      onlineSeenBy: OnlineSeenBy = .everyone) -> AirSnapshot {
        var counts = AirCounts()
        counts.requests = requests.count
        counts.transit = entries.reduce(0) { $0 + $1.transitCount }

        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let searching = !needle.isEmpty

        let visible = entries.filter { entry in
            guard matches(entry, filter: filter, ownNode: ownNode) else {
                return false
            }
            return !searching || entry.title.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive]) != nil
        }

        var sections: [AirSnapshot.Section] = []

        // KHANDAQ (wave 1, 30.11.2026): the pinned stand first, above the requests (ChatPinsStore).
        let underOnline = filter == .online
        let pinned = visible.filter { $0.section(underOnline: underOnline) == .pinned }.sorted(by: pinnedOrder)
        if !pinned.isEmpty {
            sections.append(AirSnapshot.Section(kind: .pinned, items: pinned.map { .entry($0) }))
        }

        if !searching && (filter == .all || filter == .requests) && !requests.isEmpty {
            let newestFirst = requests.sorted { first, second in
                if first.date != second.date {
                    return first.date > second.date
                }
                return first.id < second.id
            }
            sections.append(AirSnapshot.Section(kind: .requests, items: newestFirst.map { .request($0) }))
        }

        for kind in [AirSectionKind.live, .chats, .saved] {
            let items = visible.filter { $0.section(underOnline: underOnline) == kind }.sorted(by: rowOrder)
            if !items.isEmpty {
                sections.append(AirSnapshot.Section(kind: kind, items: items.map { .entry($0) }))
            }
        }

        if searching && !messageHits.isEmpty {
            sections.append(AirSnapshot.Section(kind: .messages, items: messageHits.map { .message($0) }))
        }

        let state = emptyState(sections: sections, entries: entries, visible: visible, requests: requests,
                               filter: filter, searching: searching, ownNode: ownNode, onlineSeenBy: onlineSeenBy)
        return AirSnapshot(sections: sections, counts: counts, emptyState: state)
    }

    /// `ownNode`: our own node; under Online nobody matches while it is not online.
    static func matches(_ entry: AirEntry, filter: AirFilter, ownNode: AirNetworkState = .direct) -> Bool {
        switch filter {
            case .all:
                return true
            case .requests:
                return entry.reach == .pending
            case .transit:
                return entry.transitCount > 0
            case .favorites:
                return entry.isFavorite || entry.kind == .saved
            case .online:
                return isOnline(entry, ownNode: ownNode)
        }
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 2): a person (a conversation with a contact
    /// or a contact without one) whose link is up, straight or through a relay, while our own node is online: the rows
    /// whose tile carries the online dot (DESIGN-online-badge.md section 3). Never a group, Khandaq Community, Saved
    /// Messages, a person still being linked, away, or who has not answered our request. KHANDAQ (PRS-02, 12.6 rule 5):
    /// nor somebody whose presence shows approximately (`.approximate`), linked or not.
    static func isOnline(_ entry: AirEntry, ownNode: AirNetworkState) -> Bool {
        guard entry.kind == .direct || entry.kind == .contact else {
            return false
        }
        switch entry.reach.known(ownNode: ownNode) {
            case .direct, .relay:
                return true
            default:
                return false
        }
    }

    /// KHANDAQ (wave 1, 30.11.2026): the pinned by their place (Saved Messages, then the one pinned last first), then
    /// Khandaq Community, which has none; rows of one place as rowOrder.
    static func pinnedOrder(_ first: AirEntry, _ second: AirEntry) -> Bool {
        let firstPlace = first.pinOrder ?? Int.max
        let secondPlace = second.pinOrder ?? Int.max
        if firstPlace != secondPlace {
            return firstPlace < secondPlace
        }
        return rowOrder(first, second)
    }

    /// Latest activity first; contacts without a conversation (no activity) last, by name.
    static func rowOrder(_ first: AirEntry, _ second: AirEntry) -> Bool {
        return rowOrder(activity: first.activity, title: first.title, id: first.id,
                        before: second.activity, title: second.title, id: second.id)
    }

    /// KHANDAQ (inbox #81): the order of rowOrder for what has no entry of its own, as the group a conversation names
    /// (AirContactInGroup): when it last moved, its title and its id.
    static func rowOrder(activity: TimeInterval, title: String, id: String,
                         before otherActivity: TimeInterval, title otherTitle: String, id otherId: String) -> Bool {
        if activity != otherActivity {
            return activity > otherActivity
        }
        let byName = title.localizedCaseInsensitiveCompare(otherTitle)
        if byName != .orderedSame {
            return byName == .orderedAscending
        }
        return id < otherId
    }

    private static func emptyState(sections: [AirSnapshot.Section],
                                   entries: [AirEntry],
                                   visible: [AirEntry],
                                   requests: [AirRequest],
                                   filter: AirFilter,
                                   searching: Bool,
                                   ownNode: AirNetworkState,
                                   onlineSeenBy: OnlineSeenBy) -> AirEmptyState? {
        if searching {
            return sections.isEmpty ? .noMatch : nil
        }

        switch filter {
            case .all:
                let hasPeople = !requests.isEmpty || entries.contains { $0.kind != .saved }
                return hasPeople ? nil : .nothingYet
            case .requests:
                return sections.isEmpty ? .noRequests : nil
            case .transit:
                return sections.isEmpty ? .noTransit : nil
            case .favorites:
                return visible.contains { $0.kind != .saved } ? nil : .noFavorites
            case .online:
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): under Nobody no row is there, and the list says
                // why (OnlineSeenRules.emptyOnline).
                switch OnlineSeenRules.emptyOnline(setting: onlineSeenBy, ownNodeOnline: ownNode.isOnline, searching: false) {
                    case .presenceHidden:
                        return .presenceHidden
                    case .presenceUnknown:
                        // KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 4): a presence not known
                        // is not written as nobody online.
                        return .presenceUnknown(ownNode)
                    case .noOnline, .noMatch:
                        return sections.isEmpty ? .noOnline : nil
                }
        }
    }
}

/// A row that changed position between two snapshots.
struct AirRowMove: Equatable {
    let from: IndexPath
    let to: IndexPath
}

/// What changed between two snapshots, in the terms UITableView's batch updates take: deletions and
/// moves' sources by old index paths, insertions and moves' destinations by new ones.
struct AirListChanges: Equatable {
    var deletedSections = IndexSet()
    var insertedSections = IndexSet()
    var deletedRows: [IndexPath] = []
    var insertedRows: [IndexPath] = []
    var movedRows: [AirRowMove] = []

    var count: Int {
        return deletedSections.count + insertedSections.count + deletedRows.count + insertedRows.count + movedRows.count
    }

    var isEmpty: Bool {
        return count == 0
    }
}

enum AirListDiff {
    /// Beyond this many operations an animation reads as noise; the caller reloads instead.
    static let maximumAnimatedChanges = 40

    /// KHANDAQ (PRS-03, the owner's task 36): whether every section and every row stands where it stood, by kind and
    /// id. What is new in the rows then (a dot, a mark, a count) is taken in place: nothing to insert, delete or move.
    static func sameRows(_ old: AirSnapshot, _ new: AirSnapshot) -> Bool {
        guard old.sections.map({ $0.kind }) == new.sections.map({ $0.kind }) else {
            return false
        }
        return zip(old.sections, new.sections).allSatisfy { pair in
            pair.0.items.map { $0.id } == pair.1.items.map { $0.id }
        }
    }

    /**
     The batch update that turns `old` into `new`, or nil when it should not be animated: too many
     changes, or a set the table could reject.

     Only rows that really changed place are moved: within a section, the rows kept in their relative
     order (one longest increasing run) stay put and the table shifts them itself, so a person who comes
     online is the one row that slides. A row cannot move out of a section that disappears or into one
     that appears in the same update, so such a row is removed and inserted instead.
     */
    static func changes(from old: AirSnapshot, to new: AirSnapshot) -> AirListChanges? {
        var changes = AirListChanges()

        let oldKinds = old.sections.map { $0.kind }
        let newKinds = new.sections.map { $0.kind }

        for (index, kind) in oldKinds.enumerated() where !newKinds.contains(kind) {
            changes.deletedSections.insert(index)
        }
        for (index, kind) in newKinds.enumerated() where !oldKinds.contains(kind) {
            changes.insertedSections.insert(index)
        }

        var oldPaths: [String: IndexPath] = [:]
        for (section, block) in old.sections.enumerated() {
            for (row, item) in block.items.enumerated() {
                oldPaths[item.id] = IndexPath(row: row, section: section)
            }
        }
        var newPaths: [String: IndexPath] = [:]
        for (section, block) in new.sections.enumerated() {
            for (row, item) in block.items.enumerated() {
                newPaths[item.id] = IndexPath(row: row, section: section)
            }
        }
        // Ids must be unique on both sides, or the paths above lost a row.
        guard oldPaths.count == old.itemCount, newPaths.count == new.itemCount else {
            return nil
        }

        for (id, from) in oldPaths where newPaths[id] == nil {
            if !changes.deletedSections.contains(from.section) {
                changes.deletedRows.append(from)
            }
        }
        for (id, to) in newPaths where oldPaths[id] == nil {
            if !changes.insertedSections.contains(to.section) {
                changes.insertedRows.append(to)
            }
        }

        // Rows on both sides: which keep their place and which move.
        for (newSection, block) in new.sections.enumerated() {
            guard !changes.insertedSections.contains(newSection) else {
                for item in block.items {
                    if let from = oldPaths[item.id], !changes.deletedSections.contains(from.section) {
                        changes.deletedRows.append(from)
                    }
                }
                continue
            }
            guard let oldSection = oldKinds.firstIndex(of: block.kind) else {
                continue
            }

            var stayed: [(row: Int, oldRow: Int)] = []
            for (row, item) in block.items.enumerated() {
                guard let from = oldPaths[item.id] else {
                    continue
                }
                let to = IndexPath(row: row, section: newSection)
                if from.section == oldSection {
                    stayed.append((row: row, oldRow: from.row))
                }
                else if changes.deletedSections.contains(from.section) {
                    changes.insertedRows.append(to)
                }
                else {
                    changes.movedRows.append(AirRowMove(from: from, to: to))
                }
            }

            let kept = longestIncreasingRun(stayed.map { $0.oldRow })
            for (position, pair) in stayed.enumerated() where !kept.contains(position) {
                changes.movedRows.append(AirRowMove(from: IndexPath(row: pair.oldRow, section: oldSection),
                                                    to: IndexPath(row: pair.row, section: newSection)))
            }
        }

        changes.deletedRows.sort()
        changes.insertedRows.sort()
        changes.movedRows.sort { $0.to < $1.to }

        guard changes.count <= maximumAnimatedChanges, isConsistent(changes, old: old, new: new) else {
            return nil
        }
        return changes
    }

    /// Positions (into `values`) of one longest strictly increasing run.
    static func longestIncreasingRun(_ values: [Int]) -> Set<Int> {
        var tails: [Int] = []
        var previous = [Int](repeating: -1, count: values.count)

        for (index, value) in values.enumerated() {
            var low = 0
            var high = tails.count
            while low < high {
                let middle = (low + high) / 2
                if values[tails[middle]] < value {
                    low = middle + 1
                }
                else {
                    high = middle
                }
            }
            if low > 0 {
                previous[index] = tails[low - 1]
            }
            if low == tails.count {
                tails.append(index)
            }
            else {
                tails[low] = index
            }
        }

        var result = Set<Int>()
        var cursor = tails.last ?? -1
        while cursor >= 0 {
            result.insert(cursor)
            cursor = previous[cursor]
        }
        return result
    }

    /// The count rule UITableView enforces, checked before handing the update over: for every section
    /// on both sides, new rows = old rows - removed - moved out + inserted + moved in.
    private static func isConsistent(_ changes: AirListChanges, old: AirSnapshot, new: AirSnapshot) -> Bool {
        for (newSection, block) in new.sections.enumerated() where !changes.insertedSections.contains(newSection) {
            guard let oldSection = old.sections.firstIndex(where: { $0.kind == block.kind }) else {
                return false
            }
            let removed = changes.deletedRows.filter { $0.section == oldSection }.count
            let movedOut = changes.movedRows.filter { $0.from.section == oldSection }.count
            let inserted = changes.insertedRows.filter { $0.section == newSection }.count
            let movedIn = changes.movedRows.filter { $0.to.section == newSection }.count
            if old.sections[oldSection].items.count - removed - movedOut + inserted + movedIn != block.items.count {
                return false
            }
        }
        return true
    }
}

/// What the command line holds: a search, a whole Tox ID that opens "new contact", or the start of one.
enum AirCommand: Equatable {
    case empty
    case query(String)
    /// 76 hex characters: "New contact" opens with them and checks them there (a typo is not repaired).
    case contactAddress(String)
    /// 12 hex characters or more with a digit among them: the row "New contact with this ID" above the list.
    case partialAddress(String)
    /// A group key that says so ("khandaq:group:" or a khandaq://group/ link): "Join a group" opens with it.
    case groupKey(String)

    static func parse(_ raw: String) -> AirCommand {
        if let key = AirGroupKey.command(raw) {
            return .groupKey(key)
        }
        if let hex = AirToxId.commandCandidate(raw), hex.contains(where: { $0.isNumber }) {
            return hex.count == AirToxId.length ? .contactAddress(hex) : .partialAddress(hex)
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? .empty : .query(trimmed)
    }
}
