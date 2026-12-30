// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (NOT-03, docs/WAKE.md section 6): every vector of tools/wake/wake_vectors.json, read from the checkout the tests
 were built from, against objcTox's OCTWakeRules and OCTWakePlan, as the desktop's test_airwake runs them: what is kept
 of a packet 181 or the rule that refuses it, the body and the signature of a wake byte for byte, what each answer
 means, and the wakes of each schedule. Each family counts its cases, so a vector the client skips is a failure.
 KHANDAQ (SEC-05, 30.12.2026): and "placing" against the app's WakePlacing (P9), as Android's PushRoutesVectorsTest runs
 it.
 */
final class WakeVectorsTests: XCTestCase {
    private static let repository = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

    private func vectors() throws -> [String: Any] {
        let url = WakeVectorsTests.repository.appendingPathComponent("tools/wake/wake_vectors.json")
        let data = try Data(contentsOf: url)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testTheRulesAreTheContracts() throws {
        let all = try vectors()
        XCTAssertEqual(all["contract"] as? String, "docs/WAKE.md")
        XCTAssertEqual((all["slotsMs"] as? [NSNumber])?.map { $0.int64Value }, OCTWakeRules.slotsMs.map { $0.int64Value })
        XCTAssertEqual((all["coalesceMs"] as? NSNumber)?.int64Value, OCTWakeRules.coalesceMs)
        XCTAssertEqual((all["retryMs"] as? NSNumber)?.int64Value, OCTWakeRules.retryMs)
        XCTAssertEqual((all["backoffFirstMs"] as? NSNumber)?.int64Value, OCTWakeRules.backoffFirstMs)
        XCTAssertEqual((all["backoffMaxMs"] as? NSNumber)?.int64Value, OCTWakeRules.backoffMaxMs)
        XCTAssertEqual((all["addressDays"] as? NSNumber)?.int64Value, OCTWakeRules.addressDays)
        XCTAssertEqual((all["callTtlS"] as? NSNumber)?.int64Value, OCTWakeRules.callTtlSeconds)
        XCTAssertEqual((all["maxBytes"] as? NSNumber)?.intValue, Int(OCTWakeRules.maxBytes))
        XCTAssertEqual(all["relay"] as? String, "https://push.khandaq.org")
        XCTAssertEqual(OCTWakeRules.wakeURL, "https://push.khandaq.org/wake")
        let tests = try XCTUnwrap(all["tests"] as? [String: String])
        XCTAssertEqual(tests["ios"], "khandaq-ios/AntidoteTests/WakeVectorsTests.swift", "the vectors name this test")
    }

    func testEveryAddress() throws {
        let cases = try XCTUnwrap(try vectors()["addresses"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let says = item["says"] as? String ?? "?"
            let bytes: Data
            if let hex = item["hex"] as? String {
                bytes = try XCTUnwrap(Data(hexString: hex), says)
            }
            else {
                bytes = Data(try XCTUnwrap(item["text"] as? String, says).utf8)
            }
            var refusal: NSString?
            let address = OCTWakeRules.address(fromBytes: bytes, refusal: &refusal)
            if let wanted = item["address"] as? [String: String] {
                let kept = try XCTUnwrap(address, "\(says): refused as \(refusal ?? "nothing")")
                XCTAssertEqual(kept.kind == .route ? "route" : "token", wanted["kind"], says)
                XCTAssertEqual(kept.identifier, wanted["id"], says)
                XCTAssertEqual(kept.capability, wanted["cap"], says)
                XCTAssertNil(refusal, says)
            }
            else {
                XCTAssertNil(address, says)
                XCTAssertEqual(refusal as String?, item["refused"] as? String, says)
            }
            checked += 1
        }
        XCTAssertEqual(checked, 51, "every address of the vectors")
    }

    func testEveryRequest() throws {
        let all = try vectors()
        let secret = try XCTUnwrap(all["testSecret"] as? String)
        let cases = try XCTUnwrap(all["requests"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let says = item["says"] as? String ?? "?"
            let address = try XCTUnwrap(OCTWakeRules.address(fromText: item["text"] as? String, refusal: nil), says)
            let sender = try XCTUnwrap(item["sender"] as? String, says)
            let ts = try XCTUnwrap((item["ts"] as? NSNumber)?.int64Value, says)
            // W10, section 4: a call's wake adds its preview and last its hour, as the service sends it.
            var fields: [String: String] = [:]
            if let preview = item["preview"] as? String {
                fields[kOCTPushPreviewWakeFieldPreview] = preview
            }
            if let pid = item["pid"] as? String {
                fields[kOCTPushPreviewWakeFieldPid] = pid
            }
            if let ttl = item["ttl"] as? NSNumber {
                fields[kOCTPushPreviewWakeFieldTtl] = ttl.stringValue
            }
            if fields.isEmpty {
                XCTAssertEqual(String(decoding: OCTWakeRules.body(for: address, sender: sender), as: UTF8.self),
                               item["body"] as? String, says)
            }
            let service = OCTWakeService(book: OCTWakeAddressBook(load: { nil }, save: { _ in }))
            service.ownKey = { sender }
            service.secret = ""
            let request = service.request(for: address, previewFields: fields.isEmpty ? nil : fields)
            XCTAssertEqual(String(decoding: request.httpBody ?? Data(), as: UTF8.self), item["body"] as? String, says)
            XCTAssertEqual(OCTWakeRules.preimage(for: address, sender: sender, timestamp: ts), item["preimage"] as? String, says)
            XCTAssertEqual("Bearer " + OCTWakeRules.signature(withSecret: secret, address: address, sender: sender,
                                                               timestamp: ts),
                           item["authorization"] as? String, says)
            XCTAssertEqual(item["url"] as? String, OCTWakeRules.wakeURL, says)
            checked += 1
        }
        XCTAssertEqual(checked, 6, "every request of the vectors")
    }

    func testEveryAnswer() throws {
        let cases = try XCTUnwrap(try vectors()["answers"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let status = try XCTUnwrap((item["status"] as? NSNumber)?.intValue)
            XCTAssertEqual(OCTWakeRules.name(of: OCTWakeRules.meaning(ofStatus: status)), item["means"] as? String,
                           "\(status)")
            checked += 1
        }
        XCTAssertEqual(checked, 16, "every answer of the vectors")
    }

    func testEverySchedule() throws {
        let cases = try XCTUnwrap(try vectors()["schedules"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let says = item["says"] as? String ?? "?"
            let wanted = try XCTUnwrap(item["wakes"] as? [[Any]], says).map { wake -> String in
                "\((wake[0] as? NSNumber)?.int64Value ?? -1) \(wake[1]) \(wake[2])"
            }
            XCTAssertEqual(try WakeVectorsTests.run(item), wanted, says)
            checked += 1
        }
        XCTAssertEqual(checked, 36, "every schedule of the vectors")
    }

    /// What the schedules do not reach of the waits after no answer (W7): their ceiling far out, a wake outside the plan
    /// that holds the address as 429 does, and a start that ends the count of them.
    func testTheWaitsOfNoAnswerAreTheAddresss() {
        XCTAssertEqual(OCTWakeRules.missMs(forMisses: 1), 60_000)
        XCTAssertEqual(OCTWakeRules.missMs(forMisses: 7), 64 * 60_000)
        XCTAssertEqual(OCTWakeRules.missMs(forMisses: 8), 2 * 3_600_000, "the ceiling")
        XCTAssertEqual(OCTWakeRules.missMs(forMisses: 1000), 2 * 3_600_000, "no overflow however long")

        let none = OCTWakeRules.meaning(ofStatus: -1)
        let t0: Int64 = 1_765_700_000_000
        let minute: Int64 = 60_000
        let plan = OCTWakePlan()
        plan.nodeOnline = true
        for key in ["A", "B"] {
            plan.setContact(key, addressAt: t0, dead: false)
            plan.setContact(key, waitingSince: t0)
        }
        // A wake outside the plan with no answer holds the address, as a 429 does.
        plan.beginWakeOutsideThePlan("B")
        plan.answer(none, forContact: "B", at: t0)
        XCTAssertFalse(plan.mayWakeOutsideThePlan("B", at: t0 + minute - 1))
        XCTAssertTrue(plan.mayWakeOutsideThePlan("B", at: t0 + minute))
        XCTAssertEqual(plan.nextDue(at: t0), "A", "B waits")
        plan.answer(OCTWakeRules.meaning(ofStatus: 200), forContact: "A", at: t0)
        plan.setContact("A", online: true)

        // Twice in a row: 2 min; a new message waits for it too.
        XCTAssertEqual(plan.nextDue(at: t0 + minute), "B")
        plan.answer(none, forContact: "B", at: t0 + minute)
        plan.setContact("B", waitingSince: t0 + 2 * minute)
        XCTAssertNil(plan.nextDue(at: t0 + 3 * minute - 1))
        XCTAssertEqual(plan.nextDue(at: t0 + 3 * minute), "B")
        plan.answer(none, forContact: "B", at: t0 + 3 * minute)

        // A start ends the wait and the count: the next no answer waits 1 min.
        plan.restart()
        plan.nodeOnline = true
        XCTAssertEqual(plan.nextDue(at: t0 + 4 * minute), "B")
        plan.answer(none, forContact: "B", at: t0 + 4 * minute)
        XCTAssertEqual(plan.nextCheck(after: t0 + 4 * minute)?.int64Value, t0 + 5 * minute)
    }

    /// SEC-05 (docs/WAKE.md 2.1 P9): every vector of "placing" against WakePlacing.place, the port of place_wake, as
    /// Android's PushRoutesVectorsTest.placing runs them: the levels of the two spaces, the space whose M opened the
    /// wake's preview, and what shows.
    func testPlacing() throws {
        var checked = 0
        for item in try WakeVectorsTests.placing() {
            let says = "\(item)"
            let main = try XCTUnwrap(try WakeVectorsTests.level(item["main"]), says)
            let second = try WakeVectorsTests.level(item["second"])
            let opensUnder = try WakeVectorsTests.space(item["opensUnder"])
            XCTAssertEqual(WakePlacing.place(main: main, second: second, opensUnder: opensUnder).rawValue,
                           item["shows"] as? String, says)
            checked += 1
        }
        XCTAssertEqual(checked, 60, "every placing of the vectors")
    }

    /// The vectors "placing" of the checkout the tests were built from.
    static func placing() throws -> [[String: Any]] {
        let url = WakeVectorsTests.repository.appendingPathComponent("tools/wake/wake_vectors.json")
        let data = try Data(contentsOf: url)
        let all = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(all["placing"] as? [[String: Any]], "no placing in the vectors")
    }

    /// A level of a space by its name in the vectors; nil for null, no second space. Any other value fails.
    static func level(_ value: Any?) throws -> NotifyLevel? {
        guard !(value is NSNull) else {
            return nil
        }
        let levels: [String: NotifyLevel] = ["off": .off, "no_text": .noText, "no_sender": .noSender, "normal": .normal]
        return try XCTUnwrap(levels[value as? String ?? ""], "no level \(String(describing: value))")
    }

    /// The space whose M opened a wake's preview, by its name in the vectors; nil for null. Any other value fails.
    static func space(_ value: Any?) throws -> WakePlacing.Space? {
        guard !(value is NSNull) else {
            return nil
        }
        let spaces: [String: WakePlacing.Space] = ["main": .main, "second": .second]
        return try XCTUnwrap(spaces[value as? String ?? ""], "no space \(String(describing: value))")
    }

    /// A schedule as the reference runs it (build_wake_vectors.py `run`): the events of a time before the check at that
    /// time; a check at the start, at every event and when the plan's next check falls due; every wake takes the next
    /// answer at once. The wakes as "<time> <contact> <meaning>".
    static func run(_ schedule: [String: Any]) throws -> [String] {
        let startMs = try XCTUnwrap((schedule["startMs"] as? NSNumber)?.int64Value)
        let endMs = try XCTUnwrap((schedule["endMs"] as? NSNumber)?.int64Value)
        let start = try XCTUnwrap(schedule["start"] as? [String: Any])
        let plan = OCTWakePlan()
        plan.nodeOnline = start["node"] as? Bool ?? false
        for (key, value) in try XCTUnwrap(start["contacts"] as? [String: [String: Any]]) {
            plan.setContact(key, online: value["online"] as? Bool ?? false)
            plan.setContact(key, waitingSince: (value["waiting"] as? NSNumber)?.int64Value ?? 0)
            plan.setContact(key, callSince: (value["call"] as? NSNumber)?.int64Value ?? 0)
            let hasAddress = value["address"] as? Bool ?? true
            plan.setContact(key, addressAt: hasAddress ? ((value["addressAt"] as? NSNumber)?.int64Value ?? startMs) : 0,
                            dead: value["dead"] as? Bool ?? false)
        }
        var answers = try XCTUnwrap(schedule["answers"] as? [NSNumber]).map { $0.intValue }
        // Sorted by time, those of one time in their order (Python's sort keeps it).
        let events = try XCTUnwrap(schedule["events"] as? [[String: Any]]).enumerated().sorted {
            let left = ($0.element["t"] as? NSNumber)?.int64Value ?? 0
            let right = ($1.element["t"] as? NSNumber)?.int64Value ?? 0
            return left == right ? $0.offset < $1.offset : left < right
        }.map { $0.element }
        var wakes: [String] = []
        var now = startMs
        var at = 0
        while true {
            var rings: [String] = []
            while at < events.count, (events[at]["t"] as? NSNumber)?.int64Value == now {
                apply(events[at], to: plan)
                if events[at]["ring"] as? Bool == true, let key = events[at]["contact"] as? String {
                    rings.append(key)
                }
                at += 1
            }
            while let key = plan.nextDue(at: now) {
                guard !answers.isEmpty else {
                    XCTFail("more wakes than answers")
                    return wakes
                }
                let meaning = OCTWakeRules.meaning(ofStatus: answers.removeFirst())
                wakes.append("\(now) \(key) \(OCTWakeRules.name(of: meaning))")
                plan.answer(meaning, forContact: key, at: now)
            }
            // W10: a call that started wakes once, outside the plan, after the plan's wakes of the moment, as
            // -wakeForCallInChat: does; one that cannot go then is dropped.
            for key in rings where plan.mayWakeOutsideThePlan(key, at: now) {
                guard !answers.isEmpty else {
                    XCTFail("more wakes than answers")
                    return wakes
                }
                plan.beginWakeOutsideThePlan(key)
                let meaning = OCTWakeRules.meaning(ofStatus: answers.removeFirst())
                wakes.append("\(now) \(key) \(OCTWakeRules.name(of: meaning))")
                plan.answer(meaning, forContact: key, at: now)
            }
            var next = plan.nextCheck(after: now)?.int64Value
            if at < events.count, let t = (events[at]["t"] as? NSNumber)?.int64Value {
                next = next.map { min($0, t) } ?? t
            }
            guard let due = next, due <= endMs else {
                break
            }
            now = due
        }
        return wakes
    }

    private static func apply(_ event: [String: Any], to plan: OCTWakePlan) {
        if event["restart"] != nil {
            plan.restart()
            return
        }
        if let node = event["node"] as? Bool {
            plan.nodeOnline = node
            return
        }
        guard let key = event["contact"] as? String else {
            return
        }
        if let online = event["online"] as? Bool {
            plan.setContact(key, online: online)
        }
        if let waiting = event["waiting"] as? NSNumber {
            plan.setContact(key, waitingSince: waiting.int64Value)
        }
        if let call = event["call"] as? NSNumber {
            plan.setContact(key, callSince: call.int64Value)
        }
        if let address = event["address"] as? Bool {
            if address {
                plan.setContact(key, addressCameAt: (event["t"] as? NSNumber)?.int64Value ?? 0)
            }
            else {
                plan.removeContact(key)
            }
        }
    }
}

private extension Data {
    init?(hexString: String) {
        var bytes: [UInt8] = []
        var index = hexString.startIndex
        while index < hexString.endIndex {
            let next = hexString.index(index, offsetBy: 2, limitedBy: hexString.endIndex) ?? hexString.endIndex
            guard let byte = UInt8(hexString[index..<next], radix: 16) else {
                return nil
            }
            bytes.append(byte)
            index = next
        }
        self.init(bytes)
    }
}
