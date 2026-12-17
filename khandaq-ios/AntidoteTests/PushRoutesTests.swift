// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

private let repository = URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
private let day: Int64 = 24 * 60 * 60 * 1000
private let routeOne = "0123456789abcdef0123456789abcdef"
private let routeTwo = "fedcba9876543210fedcba9876543210"

/// The app's copies of objcTox's classes: this bundle links one of its own, whose state the app never reads and whose
/// objects this bundle's Swift does not take for the app's (GroupTestBed). KhandaqPushRoutes runs against the app's.
private func appClass<T>(_ name: String, _ type: T.Type) -> T {
    guard let found = NSClassFromString(name) else {
        fatalError("no class \(name)")
    }
    return unsafeBitCast(found, to: type)
}

private let routesClass = appClass("OCTPushRoutes", OCTPushRoutes.Type.self)
private let givingClass = appClass("OCTRouteGiving", OCTRouteGiving.Type.self)
private let keeperClass = appClass("OCTRouteKeeper", OCTRouteKeeper.Type.self)
private let previewClass = appClass("OCTPushPreview", OCTPushPreview.Type.self)
private let defaultsClass = appClass("OCTProfileDefaults", OCTProfileDefaults.Type.self)

private func source(_ path: String) throws -> String {
    return try String(contentsOf: repository.appendingPathComponent(path), encoding: .utf8)
}

private func bytes(_ hex: String) -> Data {
    var out = Data()
    var index = hex.startIndex
    while index < hex.endIndex {
        let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) ?? hex.endIndex
        out.append(UInt8(hex[index..<next], radix: 16) ?? 0)
        index = next
    }
    return out
}

private func giveName(_ what: OCTRouteGive) -> String {
    switch what {
    case .route:
        return "route"
    case .token:
        return "token"
    case .none:
        return "none"
    case .keep:
        return "keep"
    @unknown default:
        return "?"
    }
}

private func flag(_ object: [String: Any], _ key: String, _ otherwise: Bool = false) -> Bool {
    return object[key] as? Bool ?? otherwise
}

private func ms(_ value: Any?) -> Int64 {
    return (value as? NSNumber)?.int64Value ?? -1
}

/// The events of a vector by their time, in the order they are written within one time.
private func byTime(_ events: [[String: Any]]) -> [[String: Any]] {
    return events.enumerated().sorted { ms($0.element["t"]) != ms($1.element["t"])
        ? ms($0.element["t"]) < ms($1.element["t"]) : $0.offset < $1.offset }.map { $0.element }
}

/**
 KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1, section 6): the vectors of route addresses of tools/wake/wake_vectors.json, read
 from the checkout the tests were built from, against objcTox's OCTPushRoutes, OCTRouteGiving and OCTRouteKeeper, as
 Android's PushRoutesVectorsTest runs them. Each family counts its cases, so a vector the client skips is a failure.
 */
final class PushRoutesVectorsTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let data = try Data(contentsOf: repository.appendingPathComponent("tools/wake/wake_vectors.json"))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testTheConstantsAreTheContracts() throws {
        let all = try vectors()
        XCTAssertEqual(ms(all["abilityWaitMs"]), routesClass.abilityWaitMs)
        XCTAssertEqual(ms(all["routeRefreshDays"]) * day, routesClass.routeRefreshMs)
        XCTAssertEqual(routesClass.abilityPacket.map { String(format: "%02X", $0) }.joined(), "BE040101")
        XCTAssertEqual(routesClass.readAbility(routesClass.abilityPacket), true)
    }

    func testEveryRouteAbility() throws {
        let cases = try XCTUnwrap(try vectors()["routeAbility"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let packet = try XCTUnwrap(item["packet"] as? String)
            XCTAssertEqual(routesClass.readAbility(bytes(packet))?.boolValue, item["wakesRoute"] as? Bool, packet)
            checked += 1
        }
        XCTAssertEqual(checked, 11, "every routeAbility of the vectors")
    }

    func testEveryAddressChoice() throws {
        let cases = try XCTUnwrap(try vectors()["addressChoice"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let got = routesClass.addressChoice(inSecond: item["space"] as? String == "second",
                                                  off: flag(item, "off"),
                                                  wakesRoute: flag(item, "wakesRoute"),
                                                  routeHeld: flag(item, "routeHeld"),
                                                  routeFailed: flag(item, "routeFailed"))
            XCTAssertEqual(giveName(got), item["gives"] as? String, "\(item)")
            checked += 1
        }
        XCTAssertEqual(checked, 24, "every addressChoice of the vectors")
    }

    /// run_giving of the reference: what packet 181 each friend got, as "ms friend kind".
    private func runGiving(_ vector: [String: Any]) throws -> [String] {
        let start = try XCTUnwrap(vector["start"] as? [String: Any])
        var wakes = Set<String>()
        for (key, state) in start["friends"] as? [String: [String: Any]] ?? [:] where flag(state, "wakesRoute") {
            wakes.insert(key)
        }
        var sent: [String] = []
        var now: Int64 = 0
        let giving = givingClass.init(second: start["space"] as? String == "second", off: flag(start, "off"),
                                    routeHeld: flag(start, "routeHeld"), routeFailed: flag(start, "routeFailed"),
                                    wakesRoute: wakes) { friend, what in
            sent.append("\(now) \(friend) \(giveName(what))")
        }
        let events = byTime(try XCTUnwrap(vector["events"] as? [[String: Any]]))
        let endMs = ms(vector["endMs"])
        var at = 0
        while true {
            giving.endWaits(now)
            while at < events.count && ms(events[at]["t"]) == now {
                let event = events[at]
                at += 1
                if let friend = event["friend"] as? String {
                    if let online = event["online"] as? Bool {
                        if online {
                            giving.online(friend, now: now)
                        }
                        else {
                            giving.offline(friend)
                        }
                    }
                    if let packet = event["ability"] as? String, let says = routesClass.readAbility(bytes(packet)) {
                        giving.ability(says.boolValue, from: friend)
                    }
                    continue
                }
                if flag(event, "route") {
                    giving.route()
                }
                if flag(event, "token") {
                    giving.token()
                }
                if flag(event, "routeFailed") {
                    giving.routeFailed()
                }
                if let off = event["off"] as? Bool {
                    giving.off(off)
                }
            }
            var next = giving.nextEnd()
            if at < events.count {
                let t = ms(events[at]["t"])
                next = next < 0 ? t : min(next, t)
            }
            if next < 0 || next > endMs {
                break
            }
            now = next
        }
        return sent
    }

    func testEveryGiving() throws {
        let cases = try XCTUnwrap(try vectors()["giving"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let says = item["says"] as? String ?? "?"
            let sent = (item["sent"] as? [[Any]] ?? []).map { "\(ms($0[0])) \($0[1]) \($0[2])" }
            XCTAssertEqual(try runGiving(item), sent, says)
            checked += 1
        }
        XCTAssertEqual(checked, 22, "every giving of the vectors")
    }

    private final class VectorRelay: NSObject, OCTRouteRelay {
        var answers: [Int]

        init(_ answers: [Int]) {
            self.answers = answers
        }

        func askRoute(_ route: AutoreleasingUnsafeMutablePointer<NSString?>) -> Int {
            let status = answers.removeFirst()
            if (200...299).contains(status) {
                route.pointee = routeOne as NSString
            }
            return status
        }

        func refreshRoute(_ route: String) -> Int {
            XCTAssertEqual(route, routeOne)
            return answers.removeFirst()
        }

        func revokeRoute() -> Int {
            return answers.removeFirst()
        }
    }

    /// run_keeping of the reference: the calls made to the relay, as "ms kind status", then what they told.
    private func runKeeping(_ vector: [String: Any]) throws -> [String] {
        let start = try XCTUnwrap(vector["start"] as? [String: Any])
        let keeper = keeperClass.init(second: start["space"] as? String == "second")
        keeper.token = flag(start, "token", true)
        keeper.off = flag(start, "off")
        keeper.mainOff = flag(start, "mainOff")
        if start["routeAt"] != nil {
            keeper.route = routeOne
            keeper.routeAt = ms(start["routeAt"])
        }
        keeper.capability = keeper.route != nil || flag(start, "capability")
        let relay = VectorRelay((vector["answers"] as? [NSNumber] ?? []).map { $0.intValue })
        let events = byTime(try XCTUnwrap(vector["events"] as? [[String: Any]]))
        let endMs = ms(vector["endMs"])
        var out: [String] = []
        var told: [String] = []
        var now = ms(vector["startMs"])
        var at = 0
        while true {
            while at < events.count && ms(events[at]["t"]) == now {
                let event = events[at]
                at += 1
                if flag(event, "start") {
                    keeper.start(now)
                }
                if let token = event["token"] as? Bool {
                    keeper.tokenChanged(token)
                }
                if let off = event["off"] as? Bool {
                    keeper.setOffNow(off)
                }
                if let mainOff = event["mainOff"] as? Bool {
                    keeper.setMainOffNow(mainOff)
                }
            }
            for call in keeper.check(now, relay: relay) {
                out.append("\(call.at) \(call.kind) \(call.status)")
                if let what = routesClass.told(call) {
                    told.append("told \(call.at) \(what)")
                }
            }
            var next: Int64 = keeper.retryAt > now ? keeper.retryAt : -1
            if at < events.count {
                let t = ms(events[at]["t"])
                next = next < 0 ? t : min(next, t)
            }
            if next < 0 || next > endMs {
                break
            }
            now = next
        }
        return out + told
    }

    func testEveryRouteKeeping() throws {
        let cases = try XCTUnwrap(try vectors()["routeKeeping"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let says = item["says"] as? String ?? "?"
            let requests = (item["requests"] as? [[Any]] ?? []).map { "\(ms($0[0])) \($0[1]) \(ms($0[2]))" }
            let told = (item["told"] as? [[Any]] ?? []).map { "told \(ms($0[0])) \($0[1])" }
            XCTAssertEqual(try runKeeping(item), requests + told, says)
            checked += 1
        }
        XCTAssertEqual(checked, 26, "every routeKeeping of the vectors")
    }
}

/// What objcTox keeps for the profile, in memory (OCTProfileDefaults), so no test writes UserDefaults.
private final class MemoryDefaults: NSObject, OCTProfileDefaultsStore {
    var values: [String: Any] = [:]

    func object(forKey key: String) -> Any? {
        return values[key]
    }

    func setObject(_ value: Any?, forKey key: String) {
        values[key] = value
    }
}

/**
 KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P4 to P6): the route id of the main space as the app keeps it (KhandaqPushRoutes)
 and the addresses OCTPushRoutes gives with it, against a relay of the test's own: a failed request gives the token
 address and the route id replaces it, a route id read at a start is given before its refresh, neither the route id nor
 the capability is logged, Off revokes, a new token asks anew, the second space asks nothing. Nothing is written to the
 Keychain or UserDefaults.
 */
final class PushRoutesTests: XCTestCase {
    private static let friend = String(repeating: "AB", count: 32)
    private static let t0: Int64 = 1_765_700_000_000

    private final class TestRelay: NSObject, OCTRouteRelay {
        var answers: [Int] = []
        var calls: [String] = []
        var seenAtRefresh: [String] = []
        /// The route id the relay gives: one per token, as a new token gets a new one.
        var routeNow: () -> String = { routeOne }

        private func answer(_ kind: String) -> Int {
            calls.append(kind)
            return answers.isEmpty ? -1 : answers.removeFirst()
        }

        func askRoute(_ route: AutoreleasingUnsafeMutablePointer<NSString?>) -> Int {
            let status = answer("new")
            if (200...299).contains(status) {
                route.pointee = routeNow() as NSString
            }
            return status
        }

        func refreshRoute(_ route: String) -> Int {
            // What the friend would be given while the refresh waits for its answer.
            seenAtRefresh.append(DispatchQueue.main.sync {
                let what = routesClass.choice(for: PushRoutesTests.friend)
                return giveName(what) + (what == .route && routesClass.routeAddress() == nil ? ":no address" : "")
            })
            return answer("refresh")
        }

        func revokeRoute() -> Int {
            return answer("revoke")
        }
    }

    private var routes: KhandaqPushRoutes!
    private var relay: TestRelay!
    private var kept: [String: String] = [:]
    private var now = PushRoutesTests.t0
    private var token: String? = "token-one-0123456789"
    private var second = false
    private var secondOff = false
    private var given: [String] = []
    private var lines: [String] = []
    private var defaults = MemoryDefaults()
    private var wasRegistered = true
    private var wasOff = false

    override func setUp() {
        super.setUp()
        wasRegistered = previewClass.ownPushRegistered
        wasOff = previewClass.ownPushOff
        previewClass.ownPushRegistered = true
        previewClass.ownPushOff = false
        defaultsClass.spaceStore = defaults
        routesClass.forgetHeld()
        routesClass.clock = { [unowned self] in self.now }
        routesClass.sink = { [unowned self] key in
            let what = routesClass.choice(for: key)
            let missing = what == .route && routesClass.routeAddress() == nil
            self.given.append(giveName(what) + (missing ? ":no address" : ""))
        }
        relay = TestRelay()
        relay.routeNow = { [unowned self] in self.token == "token-one-0123456789" ? routeOne : routeTwo }
        routes = KhandaqPushRoutes()
        routes.relay = relay
        routes.store = KhandaqPushRoutes.Store(read: { [unowned self] in self.kept[$0] },
                                               write: { [unowned self] in self.kept[$0] = $1 },
                                               delete: { [unowned self] in self.kept[$0] = nil })
        routes.clock = { [unowned self] in self.now }
        routes.currentToken = { [unowned self] in self.token }
        routes.isSecond = { [unowned self] in self.second }
        routes.isOff = { previewClass.ownPushOff }
        routes.secondLevelOff = { [unowned self] in self.secondOff }
        routes.logLine = { [unowned self] in self.lines.append($0) }
    }

    override func tearDown() {
        settle()
        routesClass.forgetHeld()
        routesClass.sink = nil
        routesClass.clock = nil
        defaultsClass.spaceStore = nil
        previewClass.ownPushRegistered = wasRegistered
        previewClass.ownPushOff = wasOff
        previewClass.secondPushRegistered = false
        routes = nil
        super.tearDown()
    }

    /// What the keeper's queue and the main queue have queued, run.
    private func settle() {
        for _ in 0..<4 {
            let queued = expectation(description: "keeper")
            routes.afterQueued { queued.fulfill() }
            wait(for: [queued], timeout: 10)
            let main = expectation(description: "main")
            DispatchQueue.main.async { main.fulfill() }
            wait(for: [main], timeout: 10)
        }
    }

    /// A friend that said before it wakes routes comes online.
    private func friendWakingRoutesOnline() {
        defaults.values["khandaq/push-route-friends"] = [PushRoutesTests.friend]
        routesClass.friendOnline(PushRoutesTests.friend)
        settle()
    }

    func testAFailedRequestGivesTheTokenAddressAndTheRouteIdReplacesIt() {
        // While the request is under way: nothing new.
        friendWakingRoutesOnline()
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .keep)
        XCTAssertEqual(given, [])

        relay.answers = [404]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["new"])
        XCTAssertEqual(given, ["token"])
        XCTAssertNil(routesClass.routeAddress())
        var give = OCTRouteGive.none
        let tokenAddress = routesClass.ownAddress(forFriend: PushRoutesTests.friend, token: "token-one-0123456789",
                                                    give: &give)
        XCTAssertEqual(give, .token)
        let tokenStart = "https://push.khandaq.org/toxfcm/fcm.php?id=token-one-0123456789"
        XCTAssertTrue(tokenAddress?.hasPrefix(tokenStart) == true)

        // A relay without routes is asked again at the next start, and its route id replaces the token address.
        now += day
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["new", "new"])
        XCTAssertEqual(given, ["token", "route"])
        XCTAssertEqual(routesClass.routeAddress(), "https://push.khandaq.org/wake?r=" + routeOne)
        let routeAddress = routesClass.ownAddress(forFriend: PushRoutesTests.friend, token: "token-one-0123456789",
                                                    give: &give)
        XCTAssertEqual(give, .route)
        XCTAssertTrue(routeAddress?.hasPrefix("https://push.khandaq.org/wake?r=" + routeOne) == true)
        XCTAssertFalse(routeAddress?.contains("token-one") ?? true)
        XCTAssertEqual(kept[KhandaqPushRoutes.routeAccount], routeOne)
        XCTAssertEqual(kept[KhandaqPushRoutes.tokenAccount], KhandaqPushRoutes.tokenHash(token))
    }

    func testARouteIdLostGivesTheTokenAddressOnceUntilANewOneComes() {
        kept[KhandaqPushRoutes.routeAccount] = routeOne
        kept[KhandaqPushRoutes.routeAtAccount] = String(PushRoutesTests.t0 - 31 * day)
        kept[KhandaqPushRoutes.tokenAccount] = KhandaqPushRoutes.tokenHash(token)
        kept[KhandaqPushRoutes.capabilityAccount] = "capability-one"
        friendWakingRoutesOnline()

        // The route id read at the start is given before its refresh, which the relay answers 404, and the new one
        // asked for at once is refused.
        relay.answers = [404, 503]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["refresh", "new"])
        XCTAssertEqual(relay.seenAtRefresh, ["route"])
        XCTAssertEqual(given, ["route", "token"])
        XCTAssertNil(routesClass.routeAddress())
        XCTAssertNil(kept[KhandaqPushRoutes.routeAccount])

        // Refused again: nothing more goes; then given: the route address.
        now += 60_000
        relay.answers = [503]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(given, ["route", "token"])
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["refresh", "new", "new", "new"])
        XCTAssertEqual(given, ["route", "token", "route"])
    }

    func testARouteIdOfAnotherTokenIsNotUsed() {
        kept[KhandaqPushRoutes.routeAccount] = routeOne
        kept[KhandaqPushRoutes.routeAtAccount] = String(PushRoutesTests.t0 - day)
        kept[KhandaqPushRoutes.tokenAccount] = KhandaqPushRoutes.tokenHash("token-before-0123456789")
        friendWakingRoutesOnline()
        relay.answers = [503]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["new"])
        XCTAssertEqual(given, ["token"])
        XCTAssertNil(routesClass.routeAddress())
    }

    func testTheLogNamesNeitherTheRouteIdNorTheCapability() {
        kept[KhandaqPushRoutes.capabilityAccount] = "capability-one"
        relay.answers = [200, 200, 200]
        routes.started(route: .direct())
        settle()
        now += 31 * day
        routes.started(route: .direct())
        settle()
        previewClass.ownPushOff = true
        routes.levelOff()
        settle()
        XCTAssertEqual(relay.calls, ["new", "refresh", "revoke"])
        XCTAssertEqual(lines, ["Push route: relay new: 200", "Push route: relay refresh: 200",
                               "Push route: relay revoke: 200"])
        for line in lines {
            XCTAssertFalse(line.contains(routeOne), line)
            XCTAssertFalse(line.contains("capability-one"), line)
            XCTAssertFalse(line.contains(token ?? "-"), line)
        }
    }

    func testWhatTheKeeperOfTheProfileThatWasOpenTellsIsDropped() {
        friendWakingRoutesOnline()
        let closed = routesClass.generation
        routesClass.forgetHeld()
        friendWakingRoutesOnline()
        routesClass.routeHeld(routeOne, inGeneration: closed)
        routesClass.routeFailed(inGeneration: closed)
        settle()
        XCTAssertNil(routesClass.routeAddress())
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .keep)
        XCTAssertEqual(given, [])
        routesClass.routeHeld(routeOne, inGeneration: routesClass.generation)
        settle()
        XCTAssertEqual(given, ["route"])
    }

    func testOffRevokesTheRouteIdAndGivesNoAddress() {
        friendWakingRoutesOnline()
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(given, ["route"])

        relay.answers = [200]
        previewClass.ownPushOff = true
        routes.levelOff()
        settle()
        XCTAssertEqual(relay.calls, ["new", "revoke"])
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .none)
        XCTAssertNil(routesClass.routeAddress())
        XCTAssertNil(kept[KhandaqPushRoutes.routeAccount])
        XCTAssertNil(kept[KhandaqPushRoutes.revokeAccount])

        // Leaving Off asks for nothing until the new token comes, which asks for a new route id.
        previewClass.ownPushOff = false
        routes.levelOn()
        settle()
        XCTAssertEqual(relay.calls, ["new", "revoke"])
        token = "token-two-0123456789"
        relay.answers = [200]
        routes.tokenChanged()
        settle()
        XCTAssertEqual(relay.calls, ["new", "revoke", "new"])
        XCTAssertEqual(given, ["route", "route"])
    }

    func testTheSameTokenKeptAgainKeepsTheRouteIdAndGivesNothingNew() {
        friendWakingRoutesOnline()
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(given, ["route"])

        // A first start keeps the token after the route id was asked for it: no second route id, nothing new.
        routes.tokenChanged()
        settle()
        XCTAssertEqual(relay.calls, ["new"])
        XCTAssertEqual(given, ["route"])
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .route)
        XCTAssertEqual(routesClass.routeAddress(), "https://push.khandaq.org/wake?r=" + routeOne)
        XCTAssertEqual(kept[KhandaqPushRoutes.routeAccount], routeOne)
    }

    func testANewTokenAsksANewRouteIdAndGivesNothingNewMeanwhile() {
        friendWakingRoutesOnline()
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(given, ["route"])

        // The new route id comes: the token address never went.
        token = "token-two-0123456789"
        relay.answers = [200]
        routes.tokenChanged()
        settle()
        XCTAssertEqual(relay.calls, ["new", "new"])
        XCTAssertEqual(given, ["route", "route"])
        XCTAssertEqual(kept[KhandaqPushRoutes.tokenAccount], KhandaqPushRoutes.tokenHash(token))
        XCTAssertEqual(routesClass.routeAddress(), "https://push.khandaq.org/wake?r=" + routeTwo)

        // Another new token whose request is not answered: the token address of the new token goes.
        token = "token-three-0123456789"
        routes.tokenChanged()
        settle()
        XCTAssertEqual(relay.calls, ["new", "new", "new"])
        XCTAssertEqual(given, ["route", "route", "token"])
        XCTAssertNil(kept[KhandaqPushRoutes.routeAccount])
    }

    /// The second space as it opens (Spaces): registered while neither its level nor the main space's is Off (I4).
    private func openTheSecondSpace(levelOff: Bool) {
        second = true
        secondOff = levelOff
        previewClass.ownPushRegistered = false
        previewClass.secondPushRegistered = !levelOff && !previewClass.ownPushOff
    }

    func testTheSecondSpaceAtOffAsksTheRelayNothingAndGivesNothing() {
        openTheSecondSpace(levelOff: true)
        friendWakingRoutesOnline()
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, [])
        XCTAssertEqual(given, [])
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .none)
        XCTAssertEqual(kept, [:])
    }

    func testTheSecondSpaceGivesItsRouteAddressOnlyAndNeverTheToken() {
        openTheSecondSpace(levelOff: false)
        friendWakingRoutesOnline()
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["new"])
        XCTAssertEqual(given, ["route"])
        XCTAssertEqual(kept[KhandaqPushRoutes.routeAccount], routeOne)

        // A friend that says nothing, once its 10 s passed, and the same after a failed request: no token address ever.
        let other = String(repeating: "CD", count: 32)
        routesClass.friendOnline(other)
        now += routesClass.abilityWaitMs
        routesClass.endWaits()
        settle()
        XCTAssertEqual(routesClass.choice(for: other), .none)
        relay.answers = [503]
        routes.tokenChanged()
        token = "token-two-0123456789"
        routes.tokenChanged()
        settle()
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .none)
        XCTAssertEqual(given, ["route"])
    }

    func testTheSecondSpaceAtOffRevokesItsRouteIdAndOutOfOffAsksAnew() {
        openTheSecondSpace(levelOff: false)
        friendWakingRoutesOnline()
        relay.answers = [200, 200, 200]
        routes.started(route: .direct())
        settle()
        XCTAssertEqual(relay.calls, ["new"])

        secondOff = true
        routes.secondLevelChanged(.off)
        settle()
        XCTAssertFalse(previewClass.secondPushRegistered)
        XCTAssertEqual(relay.calls, ["new", "revoke"])
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .none)

        secondOff = false
        routes.secondLevelChanged(.noText)
        settle()
        XCTAssertTrue(previewClass.secondPushRegistered)
        XCTAssertEqual(relay.calls, ["new", "revoke", "new"])
        XCTAssertEqual(given, ["route", "route"])
    }

    /// ownWakeToken: the second space has the device's token while it registers push, and none at the main space's Off.
    func testTheSecondSpaceHasTheTokenOnlyWhileItRegistersPush() {
        previewClass.ownPushRegistered = false
        previewClass.secondPushRegistered = false
        XCTAssertNil(previewClass.ownWakeToken("token-one-0123456789"))
        previewClass.secondPushRegistered = true
        XCTAssertEqual(previewClass.ownWakeToken("token-one-0123456789"), "token-one-0123456789")
        previewClass.ownPushOff = true
        XCTAssertNil(previewClass.ownWakeToken("token-one-0123456789"))
    }

    func testTheMainSpaceAtOffClosesTheSecondSpace() {
        previewClass.ownPushOff = true
        openTheSecondSpace(levelOff: false)
        friendWakingRoutesOnline()
        routes.started(route: .direct())
        settle()
        XCTAssertFalse(previewClass.secondPushRegistered)
        XCTAssertEqual(relay.calls, [])
        XCTAssertEqual(routesClass.choice(for: PushRoutesTests.friend), .none)
    }

    func testAFriendWithout190Of04GetsTheTokenAddressAfterItsTenSeconds() {
        relay.answers = [200]
        routes.started(route: .direct())
        settle()
        routesClass.friendOnline(PushRoutesTests.friend)
        settle()
        XCTAssertTrue(routesClass.deferred(PushRoutesTests.friend))
        XCTAssertEqual(given, [])
        now += routesClass.abilityWaitMs
        routesClass.endWaits()
        settle()
        XCTAssertEqual(given, ["token"])

        // Its 190/04 at the next connection: the route address, and it is kept for the next start.
        routesClass.friendOffline(PushRoutesTests.friend)
        routesClass.friendOnline(PushRoutesTests.friend)
        routesClass.ability(true, fromFriend: PushRoutesTests.friend)
        settle()
        XCTAssertEqual(given, ["token", "route"])
        XCTAssertEqual(defaults.values["khandaq/push-route-friends"] as? [String], [PushRoutesTests.friend])
    }
}

/// KHANDAQ (SEC-05, R2): where the route addresses are wired, read from the sources the tests were built from.
final class PushRoutesWiringTests: XCTestCase {
    private let objcTox = "khandaq-ios/local_pod_repo/objcTox/Classes/"

    func testA190Of04IsReadBeforeTheOtherPackets190() throws {
        let tox = try source(objcTox + "Private/Wrapper/OCTTox.m")
        let ability = try XCTUnwrap(tox.range(of: "[OCTPushRoutes readAbility:packet]"))
        let previewKey = try XCTUnwrap(tox.range(of: "[OCTPushPreview peerKeyFromPacket:packet]"))
        XCTAssertLessThan(ability.lowerBound, previewKey.lowerBound)
        let delegateCall = "[tox.delegate tox:tox friendWakesRoute:wakesRoute.boolValue friendNumber:friendNumber]"
        XCTAssertTrue(tox.contains(delegateCall))
    }

    func testEveryLinkThatComesUpSends190Of04AndGivesItsAddressByP5() throws {
        let friends = try source(objcTox + "Private/Manager/Submanagers/OCTSubmanagerFriendsImpl.m")
        XCTAssertEqual(friends.components(separatedBy: "OCTFriendCameOnline(tox, ").count - 1, 4)
        XCTAssertEqual(friends.components(separatedBy: "OCTSendPushURLToFriend(").count - 1, 3,
                       "its definition, the sink of OCTPushRoutes and a link that changed without going")
        let cameOnline = try XCTUnwrap(friends.range(of: "static void OCTFriendCameOnline("))
        let tail = friends[cameOnline.lowerBound...]
        let packet = try XCTUnwrap(tail.range(of: "bytes:[OCTPushRoutes abilityPacket]"))
        let online = try XCTUnwrap(tail.range(of: "[OCTPushRoutes friendOnline:publicKey]"))
        XCTAssertLessThan(packet.lowerBound, online.lowerBound)
        XCTAssertEqual(friends.components(separatedBy: "[OCTPushRoutes friendOffline:").count - 1, 2)
        XCTAssertTrue(friends.contains("[OCTPushRoutes forgetFriend:friend.publicKey];"))
        XCTAssertTrue(friends.contains("[OCTPushRoutes ability:wakesRoute fromFriend:publicKey];"))
        XCTAssertTrue(friends.contains("[OCTPushRoutes ownAddressForFriend:friendPublicKey token:token give:&give]"))
        let chats = try source(objcTox + "Private/Manager/Submanagers/OCTSubmanagerChatsImpl.m")
        XCTAssertTrue(chats.contains("if ([OCTPushRoutes deferred:friend.publicKey]) {"))
        XCTAssertTrue(chats.contains("[OCTPushRoutes ownAddressForFriend:friend.publicKey token:token give:&give]"))
    }

    func testTheAppStartsKeepsAndForgetsTheRouteId() throws {
        let manager = try source("khandaq-ios/Antidote/KhandaqPushManager.swift")
        let started = try XCTUnwrap(manager.range(of: "KhandaqPushRoutes.shared.started(route:"))
        let offGuard = try XCTUnwrap(manager.range(of: "guard !OCTPushPreview.ownPushOff else {"))
        XCTAssertLessThan(started.lowerBound, offGuard.lowerBound, "a start at Off too: a revoke still due")
        XCTAssertTrue(manager.contains("        KhandaqPushRoutes.shared.tokenChanged()\n    }"))
        XCTAssertFalse(manager.contains("broadcastOwnPushURLToConnectedFriends()"))
        XCTAssertTrue(manager.contains("KhandaqPushRoutes.shared.levelOff()"))
        XCTAssertTrue(manager.contains("KhandaqPushRoutes.shared.levelOn()"))
        let spaces = try source("khandaq-ios/Antidote/SpaceSingletons.swift")
        XCTAssertTrue(spaces.contains("OCTPushRoutes.forgetHeld()\n        KhandaqPushRoutes.shared.forget()"))
    }

    func testWhatIsKeptStaysOnThisDeviceAndOutOfTheLogs() throws {
        let routes = try source("khandaq-ios/Antidote/KhandaqPushRoutes.swift")
        XCTAssertTrue(routes.contains("static let secrets = Store(read: { KhandaqPush.secretRead($0) },"))
        XCTAssertFalse(routes.contains("UserDefaults.standard"))
        // KHANDAQ (I4): the second space's secrets are in its sealed store, the main space's in the Keychain.
        let pushSource = try source("khandaq-ios/Antidote/KhandaqPush.swift")
        let secretRead = try XCTUnwrap(pushSource.range(of: "static func secretRead("))
        let secretBody = pushSource[secretRead.lowerBound...].prefix(400)
        XCTAssertTrue(secretBody.contains("if OCTProfileDefaults.spaceStore != nil {"))
        XCTAssertTrue(secretBody.contains("OCTProfileDefaults.object(forKey: account)"))
        XCTAssertTrue(pushSource.contains("guard secretWrite(capabilityKey(forFriend: publicKey), cap),"))
        let validator = try source(objcTox + "Private/Manager/Submanagers/OCTPushUrlValidator.m")
        XCTAssertTrue(validator.contains("if (OCTProfileDefaults.spaceStore != nil) {"))
        // The app says whether the second space registers push as it opens, closes and its level changes.
        let spaces = try source("khandaq-ios/Antidote/Spaces.swift")
        let opened = "OCTPushPreview.secondPushRegistered = UserDefaultsManager().notificationLevel != .off"
        XCTAssertTrue(spaces.contains(opened))
        let closed = "OCTPushPreview.ownPushRegistered = true\n        OCTPushPreview.secondPushRegistered = false"
        XCTAssertTrue(spaces.contains(closed))
        let defaults = try source("khandaq-ios/Antidote/UserDefaultsManager.swift")
        XCTAssertTrue(defaults.contains("KhandaqPushRoutes.shared.secondLevelChanged(newValue)"))
        // Nothing of the second space for the push extension (the lead, 17.12.2026): no item with its suffix.
        let app = try FileManager.default.contentsOfDirectory(atPath: repository.appendingPathComponent(
            "khandaq-ios/Antidote").path).filter { $0.hasSuffix(".swift") }
        for file in app {
            let text = try source("khandaq-ios/Antidote/" + file)
            XCTAssertFalse(text.contains("PushSpaceKeys.suffix"), file)
            XCTAssertFalse(text.contains("\"master.2\""), file)
        }
        XCTAssertEqual(routes.components(separatedBy: "logLine(").count - 1, 1)
        XCTAssertEqual(routes.components(separatedBy: "log(").count - 1, 1, "the default of logLine only")
        let push = try source("khandaq-ios/Antidote/KhandaqPush.swift")
        let thisDeviceOnly = "add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly"
        XCTAssertTrue(push.contains(thisDeviceOnly))
        let objc = try source(objcTox + "Private/Manager/OCTPushRoutes.m")
        XCTAssertFalse(objc.contains("NSLog"))
        XCTAssertFalse(objc.contains("OCTLog"))
    }
}
