// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (links, task 11): what the app does with a link (docs/LINKS.md §7), as the reference `route` decides it:
/// keep it until the profile is open, say why it cannot be opened, or show a card. A link never does anything by
/// itself; every action of a card waits for a tap.
///
/// Each kind is one table here (relation → card); a new kind is one more table, its fields in KhandaqLink and its
/// card in the session.
enum KhandaqLinkRoute {
    enum AppState: String {
        /// First launch: no profile yet.
        case noProfile = "no_profile"
        /// Sign-in, password, PIN or Touch ID / Face ID in front of the profile.
        case locked
        case ready
    }

    /// What the profile knows of the target, the first that holds (self is decided here, from the key).
    enum Relation: String {
        case selfLink = "self"
        case blocked
        case friend
        case requestSent = "request_sent"
        case requestReceived = "request_received"
        case member
        case none
    }

    enum CardState: String {
        case selfLink = "self"
        case blocked
        case contact
        case requestSent = "request_sent"
        case requestReceived = "request_received"
        case notContact = "not_contact"
        case member
        case notMember = "not_member"
    }

    enum Action: String {
        case unblock
        case openChat = "open_chat"
        case acceptRequest = "accept_request"
        case addContact = "add_contact"
        case openGroup = "open_group"
        case joinGroup = "join_group"
    }

    /// Where the name on the card comes from.
    enum NameSource: String {
        case own
        case link
        case local
    }

    struct Card: Equatable {
        /// "contact" or "group".
        let kind: String
        let state: CardState
        let actions: [Action]
        let nameFrom: NameSource
    }

    enum Decision: Equatable {
        case ignore
        case storePending(String)
        /// The detail of a damaged link goes to the log, never to the screen.
        case showError(KhandaqLink.Message, KhandaqLink.Refusal, KhandaqLink.Damage?)
        case showCard(Card, KhandaqLink.Target)
        /// KHANDAQ (task 16, stage 5): a look of kind `a`, for the import preview of Appearance; never applied by
        /// itself.
        case showAppearance(KQLook)
    }

    private struct Table {
        let card: String
        let rows: [Relation: (CardState, [Action], NameSource)]
        let fallback: Relation
    }

    /// The handlers of the kinds, by letter.
    private static let tables: [String: Table] = [
        "u": Table(card: "contact", rows: [
            .selfLink: (.selfLink, [], .own),
            .blocked: (.blocked, [.unblock], .link),
            .friend: (.contact, [.openChat], .local),
            .requestSent: (.requestSent, [.openChat], .local),
            .requestReceived: (.requestReceived, [.acceptRequest], .link),
            .none: (.notContact, [.addContact], .link),
        ], fallback: .none),
        "g": Table(card: "group", rows: [
            .member: (.member, [.openGroup], .local),
            .none: (.notMember, [.joinGroup], .link),
        ], fallback: .none),
    ]

    /// `relation` is asked only when the app is ready and the link parsed.
    static func route(_ text: String,
                      app: AppState,
                      selfPublicKey: String,
                      relation: (KhandaqLink.Target) -> Relation) -> Decision {
        let parsed = KhandaqLink.parse(text)
        let ready = app == .ready
        switch parsed {
            case .refused(let refusal, let damage):
                guard let message = refusal.message else {
                    return .ignore
                }
                guard ready else {
                    // Ours but refused: kept, so the person hears why once the profile is open. Anything else is not
                    // ours and has nothing to say later. A look (kind `a`) waits this way too.
                    return refusal.isOurs ? .storePending(trimmed(text)) : .ignore
                }
                if refusal == .unsupportedKind, let look = appearance(text) {
                    return look
                }
                return .showError(message, refusal, damage)
            case .link(let target):
                guard ready else {
                    return .storePending(target.canonical)
                }
                return .showCard(card(for: target, selfPublicKey: selfPublicKey, relation: relation(target)), target)
        }
    }

    /// KHANDAQ (task 16, stage 5): kind `a`, which the parser leaves at unsupported_kind (docs/LINKS.md §2.1), read
    /// by KQExchange.readLink: its look for the preview, or what LINKS §4.1 says of its refusal (a look's `damaged`
    /// as damaged, `newer` and unsupported_version as update). Nil for another kind: it stays unsupported.
    private static func appearance(_ text: String) -> Decision? {
        switch KQExchange.readLink(text) {
            case .look(let look, _):
                return .showAppearance(look)
            case .refused(let code, _):
                guard code != KhandaqLink.Refusal.unsupportedKind.rawValue, let message = KQExchange.linkMessage(code) else {
                    return nil
                }
                let refusal: KhandaqLink.Refusal = message == .update ? .unsupportedVersion : .damaged
                return .showError(message, KhandaqLink.Refusal(rawValue: code) ?? refusal, nil)
        }
    }

    static func card(for target: KhandaqLink.Target, selfPublicKey: String, relation: Relation) -> Card {
        guard let table = tables[target.kind] else {
            // Every kind the parser accepts has a table; this is only the shape of the fallback.
            return Card(kind: "contact", state: .notContact, actions: [], nameFrom: .link)
        }
        var relation = relation
        if target.kind == "u", target.publicKey == selfPublicKey.uppercased() {
            // Compared on the key, so a link of your own with an antispam since changed is still yours.
            relation = .selfLink
        }
        let row = table.rows[relation] ?? table.rows[table.fallback]!
        return Card(kind: table.card, state: row.0, actions: row.1, nameFrom: row.2)
    }

    /// The text as it is kept when it did not parse: ASCII white space off both ends.
    static func trimmed(_ text: String) -> String {
        let space: Set<UInt32> = [0x20, 0x09, 0x0A, 0x0B, 0x0C, 0x0D]
        var scalars = Array(text.unicodeScalars)
        while let last = scalars.last, space.contains(last.value) {
            scalars.removeLast()
        }
        while let first = scalars.first, space.contains(first.value) {
            scalars.removeFirst()
        }
        return String(String.UnicodeScalarView(scalars))
    }
}

/// KHANDAQ (links, task 11): the one link that waits for the profile to be open (LINKS §8): a single slot on disk, in
/// the app's own defaults (never the shared app group), so it outlives a restart on the sign-in pages. A new link
/// takes the place of the old one.
final class KhandaqPendingLinkStore {
    struct Pending: Equatable {
        let link: String
        /// Seconds since 1970.
        let storedAt: Int64
    }

    static let key = "KhandaqPendingLink"

    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    func save(_ link: String, at date: Date) {
        defaults.set(["link": link, "storedAt": NSNumber(value: Int64(date.timeIntervalSince1970))], forKey: KhandaqPendingLinkStore.key)
    }

    var pending: Pending? {
        guard let record = defaults.dictionary(forKey: KhandaqPendingLinkStore.key),
              let link = record["link"] as? String,
              let storedAt = (record["storedAt"] as? NSNumber)?.int64Value else {
            return nil
        }
        return Pending(link: link, storedAt: storedAt)
    }

    /// The pending link, and the slot is empty from now on.
    func take() -> Pending? {
        let found = pending
        clear()
        return found
    }

    func clear() {
        defaults.removeObject(forKey: KhandaqPendingLinkStore.key)
    }
}

/// The open profile, as the router needs it: who it is, what it knows of a target, and where cards show.
protocol KhandaqLinkSession: class {
    var linkOwnPublicKey: String { get }
    func linkRelation(of target: KhandaqLink.Target) -> KhandaqLinkRoute.Relation
    func showLinkCard(_ card: KhandaqLinkRoute.Card, target: KhandaqLink.Target)
    func showLinkError(_ message: KhandaqLink.Message, refusal: KhandaqLink.Refusal)
    /// KHANDAQ (task 16, stage 5): the import preview of a look of kind `a`, which writes nothing until Apply.
    func showAppearanceImport(_ look: KQLook)
}

extension KhandaqLinkSession {
    /// A session that shows no preview leaves the look where it is.
    func showAppearanceImport(_ look: KQLook) {
    }
}

/// KHANDAQ (links, task 11): the one router of the app. Every way a link comes in hands it the raw text: a Universal
/// Link, the khandaq: and tox: schemes on a cold or a warm start (SceneDelegate, through AppCoordinator), and the
/// invitation pasted on the last page of first launch. While the profile is not open, or something covers it, the
/// link waits in the pending store and is delivered once, when it is.
final class KhandaqLinkRouter {
    static let shared = KhandaqLinkRouter(store: KhandaqPendingLinkStore())

    let store: KhandaqPendingLinkStore
    /// AppCoordinator says whether the profile is open with nothing over it.
    var appState: () -> KhandaqLinkRoute.AppState = { .noProfile }
    /// The open profile; nil while none is.
    var session: () -> KhandaqLinkSession? = { nil }
    var now: () -> Date = { Date() }

    init(store: KhandaqPendingLinkStore) {
        self.store = store
    }

    /// Whether `url` is for the router: https (only our host parses), khandaq: and tox:. A file, and the platform
    /// routes khandaq://share (the share extension) and khandaq://qa/... (QA builds), go their own way.
    static func claims(_ url: URL) -> Bool {
        switch url.scheme?.lowercased() {
            case "https"?, KhandaqLink.legacyScheme?:
                return true
            case KhandaqLink.appScheme?:
                let host = url.host?.lowercased()
                return host != "share" && host != "qa"
            default:
                return false
        }
    }

    /// The address of a Universal Link among the activities a scene is given.
    static func webpageURL<S: Sequence>(in activities: S) -> URL? where S.Element == NSUserActivity {
        return activities.first { $0.activityType == NSUserActivityTypeBrowsingWeb && $0.webpageURL != nil }?.webpageURL
    }

    func receive(_ text: String) {
        let state = currentState()
        let session = state == .ready ? self.session() : nil
        let decision = KhandaqLinkRoute.route(text,
                                              app: state,
                                              selfPublicKey: session?.linkOwnPublicKey ?? "",
                                              relation: { session?.linkRelation(of: $0) ?? .none })
        perform(decision, session: session)
    }

    /// Hands the waiting link to the open profile, once: the slot is emptied before the card opens. A link older
    /// than the TTL, or from a clock that went back, is dropped.
    func deliverPending() {
        guard currentState() == .ready, let session = session(), let pending = store.take() else {
            return
        }
        guard KhandaqLink.pendingIsDue(storedAt: pending.storedAt, now: Int64(now().timeIntervalSince1970)) else {
            log("Khandaq link: a pending link expired")
            return
        }
        let decision = KhandaqLinkRoute.route(pending.link,
                                              app: .ready,
                                              selfPublicKey: session.linkOwnPublicKey,
                                              relation: { session.linkRelation(of: $0) })
        perform(decision, session: session)
    }

    /// Ready only with a profile to show the card in.
    private func currentState() -> KhandaqLinkRoute.AppState {
        let state = appState()
        if state == .ready, session() == nil {
            return .locked
        }
        return state
    }

    private func perform(_ decision: KhandaqLinkRoute.Decision, session: KhandaqLinkSession?) {
        switch decision {
            case .ignore:
                break
            case .storePending(let link):
                store.save(link, at: now())
            case .showError(let message, let refusal, let damage):
                // The codes only: the link itself is written nowhere.
                log("Khandaq link refused: \(refusal.rawValue) \(damage?.rawValue ?? "")")
                session?.showLinkError(message, refusal: refusal)
            case .showCard(let card, let target):
                session?.showLinkCard(card, target: target)
            case .showAppearance(let look):
                // Nothing of the look is logged.
                session?.showAppearanceImport(look)
        }
    }
}
