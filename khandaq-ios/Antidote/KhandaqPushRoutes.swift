// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Firebase
import Foundation

/**
 KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P5, P6; docs/PUSH_RELAY.md "Route ids"): the route id of the main space.
 objcTox's OCTRouteKeeper says when it is asked for, refreshed and revoked; this runs it on a queue of its own against
 the relay, by the way of the profile's core, and tells OCTPushRoutes what it got, which gives the route address to the
 friends that wake routes (P4). A route id read at a start is told before the calls of that start, which may wait.

 What it keeps (the route capability, the route id, when it was made, the hash of the token it names and a revoke still
 due) is in the Keychain, this device only, as the capabilities of KhandaqPush are: no backup carries it, and a route
 id is used only for the token it was made for. Neither the route capability nor the route id is ever logged. The second
 space (I4) keeps its own in its sealed store (KhandaqPush.secret*), never in the Keychain, and registers push while
 neither its level nor the main space's is Off (OCTPushPreview.secondPushRegistered).
 */
final class KhandaqPushRoutes {
    static let shared = KhandaqPushRoutes()

    static let capabilityAccount = "khandaq_pushroute_cap"
    static let routeAccount = "khandaq_pushroute_id"
    static let routeAtAccount = "khandaq_pushroute_at"
    static let tokenAccount = "khandaq_pushroute_token"
    static let revokeAccount = "khandaq_pushroute_revoke"

    /// Where what the keeper holds is kept; a test's own in its place.
    struct Store {
        var read: (String) -> String?
        var write: (String, String) -> Void
        var delete: (String) -> Void

        /// The Keychain in the main space, the second space's sealed store in it.
        static let secrets = Store(read: { KhandaqPush.secretRead($0) },
                                   write: { _ = KhandaqPush.secretWrite($0, $1) },
                                   delete: { KhandaqPush.secretDelete($0) })
    }

    /// Only this queue touches the keeper; its calls may wait 30 s for a challenge.
    private let queue = DispatchQueue(label: "org.khandaq.push-route")
    /// The keeper of the profile open now and the generation of OCTPushRoutes it tells (queue only).
    private var keeper: OCTRouteKeeper?
    private var keeperGeneration: UInt = 0
    /// The route id OCTPushRoutes was last told of (queue only).
    private var givenRoute: String?
    /// The hash of the token the keeper holds (queue only).
    private var keeperTokenHash = ""
    /// The way of the profile's core, set at each start (queue only).
    private var relayRoute = KhandaqRelayRoute.held()

    var relay: OCTRouteRelay
    var store = Store.secrets
    var clock: () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }
    /// The token our URLs may carry now: nil in the second space and at Off.
    var currentToken: () -> String? = { OCTPushPreview.ownWakeToken(Messaging.messaging().fcmToken) }
    var isSecond: () -> Bool = { !OCTPushPreview.ownPushRegistered }
    var isOff: () -> Bool = { OCTPushPreview.ownPushOff }
    /// The second space's own level is Off (the main space's level is isOff).
    var secondLevelOff: () -> Bool = { UserDefaultsManager().notificationLevel == .off }
    /// The kind and status of each call, and nothing else.
    var logLine: (String) -> Void = { log($0) }

    init() {
        relay = LiveRelay()
        (relay as? LiveRelay)?.owner = self
    }

    // MARK: - What calls in (any queue)

    /// A start of the profile (KhandaqPushManager.bind): the waits begin anew, an old route id is refreshed, a missing
    /// one asked for. The token may have come since the keeper was read.
    func started(route: KhandaqRelayRoute) {
        onKeeper { [weak self] kept in
            guard let self = self else {
                return
            }
            self.relayRoute = route
            let token = self.currentToken()
            if kept.token != (token != nil) {
                self.keeperTokenHash = KhandaqPushRoutes.tokenHash(token)
                kept.tokenChanged(token != nil)
            }
            kept.start(self.clock())
        }
    }

    /// A token was kept (KhandaqPushManager.applyNotificationTokenAuto). Another than the keeper holds: every friend
    /// online gets what P4 gives now, and the route id of the old token is dropped for a new one. The same one again (a
    /// first start keeps the token the route id was just asked for) changes nothing, so no route id is left behind.
    func tokenChanged() {
        onKeeper { [weak self] kept in
            guard let self = self else {
                return
            }
            let token = self.currentToken()
            if kept.token && KhandaqPushRoutes.tokenHash(token) == self.keeperTokenHash {
                return
            }
            self.keeperTokenHash = KhandaqPushRoutes.tokenHash(token)
            self.givenRoute = nil
            let generation = self.keeperGeneration
            DispatchQueue.main.async {
                if OCTPushRoutes.generation == generation {
                    OCTPushRoutes.tokenChanged()
                }
            }
            kept.tokenChanged(token != nil)
        }
    }

    /// The main space's level turned Off (on the main queue): no address goes, and the route id is revoked.
    func levelOff() {
        OCTPushRoutes.levelOff(true)
        onKeeper { kept in
            kept.tokenChanged(false)
            kept.setOffNow(true)
        }
    }

    /// The main space's level left Off (on the main queue): a revoke still due is dropped; the new token comes by
    /// itself.
    func levelOn() {
        OCTPushRoutes.levelOff(false)
        onKeeper { kept in
            kept.setOffNow(false)
        }
    }

    /// Another space opens (SpaceSingletons): the next use reads the profile open then.
    func forget() {
        queue.async { [weak self] in
            self?.keeper = nil
            self?.givenRoute = nil
        }
    }

    /// The second space's own level was set (UserDefaultsManager.notificationLevel, in the second space): at Off no
    /// address goes and its route id is revoked; out of Off it registers push again, with a new route id (I4).
    func secondLevelChanged(_ level: NotifyLevel) {
        let registers = level != .off && !OCTPushPreview.ownPushOff
        OCTPushPreview.secondPushRegistered = registers
        if registers {
            levelOn()
            tokenChanged()
        }
        else {
            levelOff()
        }
    }

    /// For tests: `block` once the keeper's queue has run what was queued before.
    func afterQueued(_ block: @escaping () -> Void) {
        queue.async(execute: block)
    }

    // MARK: - The keeper

    private func keeperNow() -> OCTRouteKeeper {
        if let kept = keeper {
            return kept
        }
        let second = isSecond()
        let kept = OCTRouteKeeper(second: second)
        // KHANDAQ (R2 I4): the second space's own level, and the main space's, which closes it too (P6).
        kept.off = second ? secondLevelOff() : isOff()
        kept.mainOff = second && isOff()
        let token = currentToken()
        kept.token = token != nil
        if let token = token, let route = store.read(KhandaqPushRoutes.routeAccount),
           KhandaqPush.routeId(in: KhandaqPush.routeURLPrefix + route) == route,
           store.read(KhandaqPushRoutes.tokenAccount) == KhandaqPushRoutes.tokenHash(token) {
            kept.route = route
            kept.routeAt = Int64(store.read(KhandaqPushRoutes.routeAtAccount) ?? "") ?? -1
        }
        let capability = store.read(KhandaqPushRoutes.capabilityAccount)
        kept.capability = capability?.isEmpty == false
        kept.revokeDue = kept.capability && store.read(KhandaqPushRoutes.revokeAccount) == "1"
        keeper = kept
        keeperGeneration = OCTPushRoutes.generation
        keeperTokenHash = KhandaqPushRoutes.tokenHash(token)
        givenRoute = nil
        return kept
    }

    /// On the keeper's queue: what changed first, then the calls of P6 due now. A route id they bring goes to the
    /// friends that wake routes, unless the token changed while they ran (its change is queued and asks again); a
    /// request that brought none gives them the token address (P4).
    private func onKeeper(_ change: @escaping (OCTRouteKeeper) -> Void) {
        queue.async { [weak self] in
            guard let self = self else {
                return
            }
            let kept = self.keeperNow()
            let generation = self.keeperGeneration
            let token = self.currentToken()
            change(kept)
            if kept.held(), let route = kept.route, route != self.givenRoute {
                // A route id read from the Keychain or kept: told before the calls, which may wait.
                self.givenRoute = route
                OCTPushRoutes.routeHeld(route, inGeneration: generation)
            }
            let calls = kept.check(self.clock(), relay: self.relay)
            self.save(kept, token: token)
            for call in calls {
                // The kind of the call and its status only: never the route id nor the route capability.
                self.logLine("Push route: relay \(call.kind): \(call.status)")
            }
            let told = calls.compactMap { OCTPushRoutes.told($0) }.last
            let sameToken = KhandaqPushRoutes.tokenHash(token) == KhandaqPushRoutes.tokenHash(self.currentToken())
            if kept.held(), let route = kept.route {
                if sameToken && route != self.givenRoute {
                    self.givenRoute = route
                    OCTPushRoutes.routeHeld(route, inGeneration: generation)
                }
            }
            else {
                self.givenRoute = nil
                if sameToken && told != nil {
                    OCTPushRoutes.routeFailed(inGeneration: generation)
                }
            }
            let now = self.clock()
            if kept.retryAt > now {
                self.queue.asyncAfter(deadline: .now() + .milliseconds(Int(kept.retryAt - now))) { [weak self] in
                    if let self = self, self.keeper === kept {
                        self.onKeeper { _ in }
                    }
                }
            }
        }
    }

    /// What the keeper holds, in the store; the route id with the hash of the token it names.
    private func save(_ kept: OCTRouteKeeper, token: String?) {
        if let route = kept.route {
            write(KhandaqPushRoutes.routeAccount, route)
            write(KhandaqPushRoutes.routeAtAccount, String(kept.routeAt))
            write(KhandaqPushRoutes.tokenAccount, KhandaqPushRoutes.tokenHash(token))
        }
        else {
            for account in [KhandaqPushRoutes.routeAccount, KhandaqPushRoutes.routeAtAccount,
                            KhandaqPushRoutes.tokenAccount] where store.read(account) != nil {
                store.delete(account)
            }
        }
        if kept.revokeDue {
            write(KhandaqPushRoutes.revokeAccount, "1")
        }
        else if store.read(KhandaqPushRoutes.revokeAccount) != nil {
            store.delete(KhandaqPushRoutes.revokeAccount)
        }
    }

    private func write(_ account: String, _ value: String) {
        if store.read(account) != value {
            store.write(account, value)
        }
    }

    /// The space's route capability, made once and given to nobody.
    fileprivate func capability() -> String? {
        if let kept = store.read(KhandaqPushRoutes.capabilityAccount), !kept.isEmpty {
            return kept
        }
        guard let made = KhandaqPush.mintCapability() else {
            return nil
        }
        store.write(KhandaqPushRoutes.capabilityAccount, made)
        return store.read(KhandaqPushRoutes.capabilityAccount) == made ? made : nil
    }

    fileprivate var routeForCalls: KhandaqRelayRoute {
        relayRoute
    }

    static func tokenHash(_ token: String?) -> String {
        guard let token = token, !token.isEmpty else {
            return ""
        }
        return SHA256.hash(data: Data(token.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

/// The relay's calls of P6 (PUSH_RELAY.md "Route ids"), each waited for on the keeper's queue.
private final class LiveRelay: NSObject, OCTRouteRelay {
    weak var owner: KhandaqPushRoutes?

    /// A call's status and body, waited for at most `seconds`; -1 when none came.
    private func wait(_ seconds: Int,
                      _ call: (@escaping (Int, [String: Any]?) -> Void) -> Void) -> (Int, [String: Any]?) {
        let lock = NSLock()
        var result: (Int, [String: Any]?) = (-1, nil)
        let done = DispatchSemaphore(value: 0)
        call { status, body in
            lock.lock()
            result = (status, body)
            lock.unlock()
            done.signal()
        }
        guard done.wait(timeout: .now() + .seconds(seconds)) == .success else {
            return (-1, nil)
        }
        lock.lock()
        defer { lock.unlock() }
        return result
    }

    func askRoute(_ route: AutoreleasingUnsafeMutablePointer<NSString?>) -> Int {
        guard let owner = owner, let token = owner.currentToken(), let capability = owner.capability() else {
            return -1
        }
        let way = owner.routeForCalls
        let (status, body) = wait(60) { done in
            KhandaqPush.routeChallenge(token: token, route: way) { status, cid, nonce in
                guard status == 200 else {
                    done(status, nil)
                    return
                }
                guard let cid = cid, let nonce = nonce else {
                    done(-1, nil)
                    return
                }
                KhandaqPush.postJSONForStatus(KhandaqPush.relayBase + "/route",
                                              ["token": token, "cap": capability, "cid": cid, "nonce": nonce],
                                              route: way, completion: done)
            }
        }
        if status == 200, let made = body?["r"] as? String {
            route.pointee = made as NSString
        }
        return status
    }

    func refreshRoute(_ route: String) -> Int {
        guard let owner = owner, let token = owner.currentToken(), let capability = owner.capability() else {
            return -1
        }
        let way = owner.routeForCalls
        return wait(30) { done in
            KhandaqPush.postJSONForStatus(KhandaqPush.relayBase + "/route",
                                          ["token": token, "cap": capability, "r": route], route: way,
                                          completion: done)
        }.0
    }

    func revokeRoute() -> Int {
        guard let owner = owner else {
            return -1
        }
        guard let capability = owner.store.read(KhandaqPushRoutes.capabilityAccount), !capability.isEmpty else {
            return 200
        }
        let way = owner.routeForCalls
        return wait(30) { done in
            KhandaqPush.postJSONForStatus(KhandaqPush.relayBase + "/route/revoke", ["cap": capability], route: way,
                                          completion: done)
        }.0
    }
}
