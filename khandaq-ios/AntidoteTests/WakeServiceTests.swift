// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (NOT-03, docs/WAKE.md section 3 and 5.9): the wakes of a profile (objcTox OCTWakeService) as the contract has
 them, over a bed of the test's own: its facts, its clock, its timers and a sender that records each request and
 answers when the test says. No request leaves: the bed's sender takes them all. The plan itself runs every schedule of
 the vectors (WakeVectorsTests); here the service around it: what it sends and when, what an answer does, what it says.
 */
final class WakeServiceTests: XCTestCase {
    static let route = "0123456789abcdef0123456789abcdef"
    static let cap = "Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0"
    static let ourKey = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"
    static let address = "https://push.khandaq.org/wake?r=\(route)&cap=\(cap)"
    static let t0: Int64 = 1_765_700_000_000

    final class Bed {
        var store: [AnyHashable: Any] = [:]
        var saves = 0
        var clock = WakeServiceTests.t0
        var facts: [String: OCTWakeFacts] = [:]
        var node = true
        var route = KhandaqRelayRoute.direct()
        var sent: [(request: URLRequest, route: KhandaqRelayRoute, answer: (Int) -> Void)] = []
        var lines: [String] = []
        var timers: [(at: Int64, block: () -> Void)] = []
        /// KHANDAQ (task 57): and the second the text was written in, which its preview says (docs/PUSH_PREVIEWS.md).
        var previews: [(key: String, text: String, hash: String?, second: Int64)] = []
        /// The call previews a wake asked for (W10): the contact and the call's event id.
        var calls: [(key: String, id: String)] = []
        /// Contacts the facts no longer hold (removed): the app's facts return nothing of them.
        var gone: Set<String> = []
        let book: OCTWakeAddressBook
        let service: OCTWakeService

        init(store: [AnyHashable: Any] = [:]) {
            self.store = store
            var load: () -> [AnyHashable: Any]? = { nil }
            var save: ([AnyHashable: Any]?) -> Void = { _ in }
            book = OCTWakeAddressBook(load: { load() }, save: { save($0) })
            service = OCTWakeService(book: book)
            load = { [unowned self] in self.store }
            save = { [unowned self] book in
                self.saves += 1
                self.store = book ?? [:]
            }
            service.facts = { [unowned self] keys in
                var out = self.facts.values.filter { !self.gone.contains($0.key) }
                for key in keys where self.facts[key] == nil && !self.gone.contains(key) {
                    out.append(WakeServiceTests.fact(key, waiting: 0))
                }
                return out
            }
            service.nodeOnline = { [unowned self] in self.node }
            service.route = { [unowned self] in self.route }
            service.ownKey = { WakeServiceTests.ourKey }
            service.previewFields = { [unowned self] key, text, hash, second in
                self.previews.append((key, text, hash, second))
                return ["preview": "c2VhbGVkLXByZXZpZXc", "pid": "0123456789abcdef"]
            }
            service.callPreviewFields = { [unowned self] key, id in
                self.calls.append((key, id))
                return ["preview": "Y2FsbA", "pid": id]
            }
            service.send = { [unowned self] request, route, answered in
                self.sent.append((request, route, answered))
            }
            service.now = { [unowned self] in self.clock }
            service.log = { [unowned self] line in self.lines.append(line) }
            service.schedule = { [unowned self] at, block in self.timers.append((at, block)) }
            service.secret = ""
        }

        /// The main queue's work: the answers and the checks they ask for.
        func settle() {
            for _ in 0..<3 {
                RunLoop.main.run(until: Date().addingTimeInterval(0.02))
            }
        }

        func check() {
            service.check()
            settle()
        }

        /// The clock to `at`, and every timer due by then fired in its order.
        func advance(to at: Int64) {
            clock = at
            while let index = timers.indices.filter({ timers[$0].at <= at }).min(by: { timers[$0].at < timers[$1].at }) {
                let timer = timers.remove(at: index)
                timer.block()
                settle()
            }
        }

        /// The oldest request in flight answers `status`.
        func answer(_ status: Int) {
            let request = sent.removeFirst()
            request.answer(status)
            settle()
        }

        var bodies: [String] {
            return sent.map { String(decoding: $0.request.httpBody ?? Data(), as: UTF8.self) }
        }
    }

    static func fact(_ key: String, waiting: Int64, online: Bool = false, address: String? = WakeServiceTests.address,
                     text: String? = "hello", hash: String? = nil, second: Int64 = 0) -> OCTWakeFacts {
        let fact = OCTWakeFacts()
        fact.key = key
        fact.waitingSince = waiting
        fact.online = online
        fact.address = address
        fact.waitingText = waiting > 0 ? text : nil
        fact.waitingHash = hash
        fact.waitingSecond = waiting > 0 ? second : 0
        return fact
    }

    func testATextThatWaitsWakesAtOnceByTheContract() throws {
        let bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0, second: WakeServiceTests.t0 / 1000 - 5)
        bed.check()
        XCTAssertEqual(bed.sent.count, 1)
        let request = try XCTUnwrap(bed.sent.first?.request)
        XCTAssertEqual(request.url?.absoluteString, "https://push.khandaq.org/wake")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(bed.bodies.first,
                       "{\"r\":\"\(WakeServiceTests.route)\",\"sender\":\"\(WakeServiceTests.ourKey)\",\"cap\":\"\(WakeServiceTests.cap)\","
                       + "\"preview\":\"c2VhbGVkLXByZXZpZXc\",\"pid\":\"0123456789abcdef\"}")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json; charset=utf-8")
        XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"),
                       "Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Accept-Language"), "*")
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"), "no secret, no signature")
        XCTAssertEqual(request.timeoutInterval, 10)
        XCTAssertEqual(bed.previews.first?.text, "hello")
        // KHANDAQ (task 57): its preview says the second the text was written in, not when the wake went.
        XCTAssertEqual(bed.previews.first?.second, WakeServiceTests.t0 / 1000 - 5)
        bed.answer(200)
        XCTAssertEqual(bed.lines, ["Wake: went, 200"])
        // The next slot is 45 s after the text, not 21 s after the wake.
        bed.advance(to: WakeServiceTests.t0 + 44_999)
        XCTAssertEqual(bed.sent.count, 0)
        bed.advance(to: WakeServiceTests.t0 + 45_000)
        XCTAssertEqual(bed.sent.count, 1)
    }

    func testWithTheSecretAWakeIsSignedAsTheVectorsHaveIt() throws {
        let bed = Bed()
        bed.service.secret = "khandaq wake test secret"
        bed.clock = 1_765_700_000_000
        bed.service.previewFields = { _, _, _, _ in nil }
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: bed.clock)
        bed.check()
        let request = try XCTUnwrap(bed.sent.first?.request)
        // tools/wake/wake_vectors.json, "a route with its capability".
        let address = try XCTUnwrap(OCTWakeRules.address(fromText: WakeServiceTests.address, refusal: nil))
        let signature = OCTWakeRules.signature(withSecret: "khandaq wake test secret", address: address,
                                               sender: WakeServiceTests.ourKey, timestamp: 1_765_700_000)
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer " + signature)
        XCTAssertEqual(request.value(forHTTPHeaderField: "X-Khandaq-Ts"), "1765700000")
        XCTAssertEqual(bed.bodies.first,
                       "{\"r\":\"\(WakeServiceTests.route)\",\"sender\":\"\(WakeServiceTests.ourKey)\",\"cap\":\"\(WakeServiceTests.cap)\"}")
    }

    /// W8: at most two wakes in flight for the profile, and one started a second.
    func testAtMostTwoInFlightAndOneStartASecond() {
        let bed = Bed()
        for key in ["A", "B", "C"] {
            bed.facts[key] = WakeServiceTests.fact(key, waiting: WakeServiceTests.t0)
        }
        bed.check()
        XCTAssertEqual(bed.sent.count, 1)
        bed.advance(to: WakeServiceTests.t0 + 999)
        XCTAssertEqual(bed.sent.count, 1, "a second start within the second")
        bed.advance(to: WakeServiceTests.t0 + 1_000)
        XCTAssertEqual(bed.sent.count, 2)
        bed.advance(to: WakeServiceTests.t0 + 5_000)
        XCTAssertEqual(bed.sent.count, 2, "a third while two are in flight")
        bed.answer(200)
        bed.advance(to: WakeServiceTests.t0 + 5_000)
        XCTAssertEqual(bed.sent.count, 2, "one answered, one more in flight: the third goes now")
        XCTAssertEqual(bed.bodies.count, 2)
    }

    /// docs/NETWORK.md rule 49: a held network wakes nobody, says so once, and no wake can go.
    func testAHeldNetworkWakesNobody() {
        let bed = Bed()
        bed.route = .held()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.check()
        bed.check()
        bed.service.startCall(forKey: "A")
        bed.settle()
        bed.service.wakeOnceKey("A", address: WakeServiceTests.address, previewFields: nil)
        XCTAssertTrue(bed.sent.isEmpty)
        XCTAssertEqual(bed.lines, ["Wake: none, the network is held"])
        XCTAssertFalse(bed.service.canWakeKey("A", address: WakeServiceTests.address))
        XCTAssertTrue(bed.service.hasAddress(forKey: "A", address: WakeServiceTests.address),
                      "their notifications are as they are")
    }

    /// The route the wakes go by is the profile's, each time.
    func testTheWakesGoByTheRouteOfTheProfile() {
        let bed = Bed()
        bed.route = .proxy(type: .socks5, host: "127.0.0.1", port: 9050)
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.check()
        XCTAssertEqual(bed.sent.first?.route.kind, .proxy)
        XCTAssertEqual(bed.sent.first?.route.proxyPort, 9050)
    }

    /// W7 with the words of 5.9: 404 makes the address dead in the book; 401 holds every wake of the profile; 429 holds
    /// the address, and so does no answer (1 min, doubling); no line names a contact, an address or our key.
    func testTheAnswers() {
        let bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.facts["B"] = WakeServiceTests.fact("B", waiting: WakeServiceTests.t0)
        bed.check()
        bed.answer(404)
        XCTAssertFalse(bed.service.canWakeKey("A", address: WakeServiceTests.address))
        XCTAssertEqual((bed.store["A"] as? [NSNumber])?.last, 1, "dead in the book")
        bed.advance(to: WakeServiceTests.t0 + 1_000)
        XCTAssertEqual(bed.sent.count, 1, "B")
        bed.answer(401)
        bed.facts["C"] = WakeServiceTests.fact("C", waiting: WakeServiceTests.t0 + 2_000)
        bed.advance(to: WakeServiceTests.t0 + 59_999)
        XCTAssertTrue(bed.sent.isEmpty, "the profile waits a minute after 401")
        bed.advance(to: WakeServiceTests.t0 + 61_000)
        XCTAssertEqual(bed.sent.count, 1)
        bed.answer(429)
        bed.advance(to: WakeServiceTests.t0 + 62_000)
        XCTAssertEqual(bed.sent.count, 1, "the other contact goes, 429 held only its address")
        bed.answer(-1)
        XCTAssertEqual(bed.lines, ["Wake: the relay does not know an address, 404",
                                   "Wake: the relay refused our signature, 401",
                                   "Wake: the relay asks to wait, 429",
                                   "Wake: no answer"])
        for line in bed.lines {
            for secret in [WakeServiceTests.route, WakeServiceTests.cap, WakeServiceTests.ourKey] where line.contains(secret) {
                XCTFail("\(line) names \(secret)")
            }
        }
    }

    /// Wait and call wakes as a text does, without a preview; its end ends it (W6).
    func testWaitAndCallWakesAndItsEndEndsIt() {
        let bed = Bed()
        bed.service.startCall(forKey: "A")
        bed.settle()
        XCTAssertEqual(bed.sent.count, 1)
        // W10: its wakes carry the call, one event id for the whole wait.
        XCTAssertEqual(bed.calls.count, 1)
        let id = bed.calls[0].id
        XCTAssertNotNil(id.range(of: "^[0-9a-f]{32}$", options: .regularExpression), id)
        XCTAssertTrue(bed.bodies[0].hasSuffix(",\"preview\":\"Y2FsbA\",\"pid\":\"\(id)\"}"), bed.bodies[0])
        bed.answer(200)
        bed.advance(to: WakeServiceTests.t0 + 46_000)
        XCTAssertEqual(bed.sent.count, 1, "its 45 s slot")
        XCTAssertEqual(bed.calls.last?.id, id)
        bed.answer(200)
        bed.service.stopCall(forKey: "A")
        bed.settle()
        bed.advance(to: WakeServiceTests.t0 + 3_600_000)
        XCTAssertTrue(bed.sent.isEmpty, "a wake after the wait ended")
        // A new wait is a new call.
        bed.service.startCall(forKey: "A")
        bed.settle()
        XCTAssertEqual(bed.sent.count, 1)
        XCTAssertNotEqual(bed.calls.last?.id, id)
    }

    /// W10: a newer text's wake shows the text, not the call.
    func testANewerTextShowsItselfAndAnOlderOneTheCall() {
        let bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0 - 60_000)
        bed.service.startCall(forKey: "A")
        bed.settle()
        XCTAssertEqual(bed.sent.count, 1)
        XCTAssertEqual(bed.calls.count, 1, "the call began after the text")
        XCTAssertTrue(bed.previews.isEmpty)
        bed.answer(200)
        // A text 30 s later: its slots start again; W5 uses the first, the 45 s one shows it.
        bed.advance(to: WakeServiceTests.t0 + 30_000)
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0 + 30_000)
        bed.service.poke()
        bed.settle()
        bed.advance(to: WakeServiceTests.t0 + 76_000)
        XCTAssertEqual(bed.sent.count, 1)
        XCTAssertEqual(bed.previews.count, 1, "the newer text")
        XCTAssertEqual(bed.calls.count, 1)
    }

    /// W10: a call's wake goes though they are online: the service holds it by W3, W7 and W8 only.
    func testACallsWakeGoesThoughTheyAreOnline() {
        let bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: 0, online: true)
        let fields = ["preview": "Y2FsbA", "pid": "fedcba9876543210fedcba9876543210"]
        bed.service.wakeOnceKey("A", address: WakeServiceTests.address, previewFields: fields)
        XCTAssertEqual(bed.sent.count, 1)
        XCTAssertTrue(bed.bodies[0].hasSuffix(",\"preview\":\"Y2FsbA\",\"pid\":\"fedcba9876543210fedcba9876543210\"}"))
    }

    /// A contact removed while Wait and call waited for them: the wait's wakes end with them (the chat that would have
    /// ended the wait is gone with them, so nothing else ends it).
    func testWaitAndCallForAContactWhoIsGoneEnds() {
        let bed = Bed()
        bed.service.startCall(forKey: "A")
        bed.settle()
        XCTAssertEqual(bed.sent.count, 1)
        bed.answer(200)
        bed.gone = ["A"]
        bed.advance(to: WakeServiceTests.t0 + 6 * 3_600_000)
        XCTAssertTrue(bed.sent.isEmpty, "a wake of a contact who is gone")
        XCTAssertEqual((bed.service.value(forKey: "calls") as? NSDictionary)?.count, 0, "the wait ended")
    }

    /// A file, a reaction, a group: one wake each, outside the plan, with its preview; none while one is in flight or the
    /// address is dead, and none for an address outside the contract.
    func testAWakeOutsideThePlanGoesOnce() {
        let bed = Bed()
        let fields = ["preview": "ZmlsZQ", "pid": "abcdef0123456789"]
        bed.service.wakeOnceKey("A", address: WakeServiceTests.address, previewFields: fields)
        XCTAssertEqual(bed.sent.count, 1)
        XCTAssertTrue(bed.bodies[0].hasSuffix(",\"preview\":\"ZmlsZQ\",\"pid\":\"abcdef0123456789\"}"), bed.bodies[0])
        bed.clock += 2_000
        bed.service.wakeOnceKey("A", address: WakeServiceTests.address, previewFields: fields)
        XCTAssertEqual(bed.sent.count, 1, "one in flight")
        bed.answer(410)
        bed.clock += 2_000
        bed.service.wakeOnceKey("A", address: WakeServiceTests.address, previewFields: fields)
        XCTAssertTrue(bed.sent.isEmpty, "a dead address")
        bed.service.wakeOnceKey("B", address: "https://tox.zoff.xyz/toxfcm/fcm.php?id=fT3x9aQ_Rk-2:APA91bH", previewFields: nil)
        XCTAssertTrue(bed.sent.isEmpty, "a relay of others")
        bed.node = false
        bed.service.wakeOnceKey("C", address: WakeServiceTests.address, previewFields: nil)
        XCTAssertTrue(bed.sent.isEmpty, "our node offline (W2)")
    }

    /// W3: an address outside the contract wakes nobody, and none can go to it.
    func testAnAddressOutsideTheContractIsNeverWoken() {
        let bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0,
                                               address: "https://tox.zoff.xyz/toxfcm/fcm.php?id=fT3x9aQ_Rk-2:APA91bH")
        bed.check()
        XCTAssertTrue(bed.sent.isEmpty)
        XCTAssertFalse(bed.service.canWakeKey("A", address: bed.facts["A"]?.address))
        XCTAssertFalse(bed.service.hasAddress(forKey: "A", address: bed.facts["A"]?.address))
    }

    /// W2 and W6: our node offline wakes nobody; a contact online is not woken.
    func testOurNodeOfflineOrTheContactOnlineWakesNobody() {
        let bed = Bed()
        bed.node = false
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.check()
        XCTAssertTrue(bed.sent.isEmpty)
        bed.node = true
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0, online: true)
        bed.check()
        XCTAssertTrue(bed.sent.isEmpty)
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.check()
        XCTAssertEqual(bed.sent.count, 1)
    }

    /// Section 2: the book keeps a dead address across a start and a new packet 181 makes it live again; the same packet
    /// again within a day writes nothing; 180 days after it came an address wakes nobody.
    func testTheBookOfAddresses() {
        var bed = Bed()
        bed.facts["A"] = WakeServiceTests.fact("A", waiting: WakeServiceTests.t0)
        bed.check()
        bed.answer(404)
        bed = Bed(store: bed.store)
        XCTAssertFalse(bed.service.canWakeKey("A", address: WakeServiceTests.address), "dead after a start")
        bed.book.addressCame(forKey: "A", changed: false, at: WakeServiceTests.t0 + 1_000)
        XCTAssertTrue(bed.service.canWakeKey("A", address: WakeServiceTests.address), "a new packet 181")
        let saves = bed.saves
        bed.book.addressCame(forKey: "A", changed: false, at: WakeServiceTests.t0 + 3_600_000)
        XCTAssertEqual(bed.saves, saves, "the same address again within the day writes nothing")
        bed.book.addressCame(forKey: "A", changed: true, at: WakeServiceTests.t0 + 3_600_000)
        XCTAssertEqual(bed.saves, saves + 1, "a new address is written")
        bed.clock = WakeServiceTests.t0 + 3_600_000 + 180 * 86_400_000
        XCTAssertFalse(bed.service.canWakeKey("A", address: WakeServiceTests.address), "180 days")
        bed.book.forgetKey("A")
        XCTAssertNil(bed.store["A"])
    }
}
