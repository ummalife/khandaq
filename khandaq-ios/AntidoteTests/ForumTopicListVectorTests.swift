// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 and rule 9 of 12.3): OCTForumTopicListRules against
/// tools/topics/topic_vectors.json, the vectors its reference writes: whether an event is taken ("take"), the parts of
/// a topic merged in either order ("merge"), the at of a writer ("writeAt"), the "digest" in any order of its records,
/// the limit of 100 ("limits") and a record that does not read for the reason of the reference ("reads"); and each
/// record of the vectors written again byte for byte, as the profile keeps them, and none read from bytes that do not
/// hold it whole. The packets of 02 71 and what they take come with that packet. The constants are the vectors' own.
final class ForumTopicListVectorTests: XCTestCase {
    private static var loaded: [String: Any]?

    // MARK: - The vectors' own words

    private func vectors() throws -> [String: Any] {
        if let loaded = Self.loaded {
            return loaded
        }
        let read = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        Self.loaded = read
        return read
    }

    private func constants() throws -> [String: Any] {
        return try XCTUnwrap(try vectors()["constants"] as? [String: Any])
    }

    private func family(_ name: String) throws -> [[String: Any]] {
        let cases = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(cases.isEmpty, "\(name) has cases")
        return cases
    }

    /// A string of the vectors; nil for null and for no key.
    private func string(_ object: [String: Any], _ key: String) -> String? {
        return object[key] as? String
    }

    /// A u64 of the vectors; nil for null and for no key.
    private func u64(_ value: Any?) -> UInt64? {
        return (value as? NSNumber)?.uint64Value
    }

    private func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }

    private func hex(_ data: Data?) -> String? {
        return data.map { $0.map { String(format: "%02X", $0) }.joined() }
    }

    /// A role as the vectors name it, as toxcore gives it; one not known (not online, or left) is none, -1.
    private func role(_ name: String?) -> Int {
        switch name {
        case "founder":
            return OCTToxGroupRole.founder.rawValue
        case "moderator":
            return OCTToxGroupRole.moderator.rawValue
        case "user":
            return OCTToxGroupRole.user.rawValue
        case "observer":
            return OCTToxGroupRole.observer.rawValue
        default:
            return -1
        }
    }

    /// A record of the vectors as the rules read it: its id and its topic, the whole of its bytes taken.
    private func record(_ hex: String, _ name: String, file: StaticString = #filePath,
                        line: UInt = #line) throws -> (id: String, topic: OCTForumTopicHeld) {
        let read = OCTForumTopicListRules.readRecord(bytes(hex), from: 0)
        XCTAssertNil(read.reason, name, file: file, line: line)
        XCTAssertEqual(read.length, UInt(hex.count / 2), name, file: file, line: line)
        return (try XCTUnwrap(read.topicId, name, file: file, line: line),
                try XCTUnwrap(read.topic, name, file: file, line: line))
    }

    /// What `held` holds, as the digest takes it.
    private func topics(_ held: NSMutableDictionary, _ name: String) throws -> [String: OCTForumTopicHeld] {
        return try XCTUnwrap(held as? [String: OCTForumTopicHeld], name)
    }

    /// The id of topic `index` of a fill, as the reference's filled() makes it: the two bytes of the index four times.
    static func fillId(_ index: Int) -> String {
        return String(repeating: String(format: "%04x", index), count: 4)
    }

    /// The parts of a topic as the vectors write them: opened [at, key], named [at, icon, title hex], state [at, open].
    private func sameParts(_ topic: OCTForumTopicHeld, _ expect: [String: Any], _ name: String) {
        if let opened = expect["opened"] as? [Any], opened.count == 2 {
            XCTAssertEqual(topic.openedAt, u64(opened[0]), name)
            XCTAssertEqual(hex(topic.opener), (opened[1] as? String)?.uppercased(), name)
        }
        else {
            XCTAssertFalse(topic.opened, name)
            XCTAssertEqual(topic.opener, Data(count: Int(kOCTForumTopicKeyBytes)), name)
        }
        if let named = expect["named"] as? [Any], named.count == 3 {
            XCTAssertEqual(topic.namedAt, u64(named[0]), name)
            // The icon and the title by their bytes, every code point as it is.
            XCTAssertEqual(hex(topic.icon), hex(Data(((named[1] as? String) ?? "?").utf8)), name)
            XCTAssertEqual(hex(topic.title), named[2] as? String, name)
            XCTAssertEqual(hex(Data(topic.iconText.utf8)), hex(topic.icon), name)
            XCTAssertEqual(hex(topic.titleText.map { Data($0.utf8) }), hex(topic.title), name)
        }
        else {
            XCTAssertFalse(topic.named, name)
            XCTAssertNil(topic.titleText, name)
            XCTAssertEqual(topic.iconText, "", name)
        }
        if let state = expect["state"] as? [Any], state.count == 2 {
            XCTAssertEqual(topic.stateAt, u64(state[0]), name)
            XCTAssertEqual(topic.closed, (state[1] as? String) == "closed", name)
        }
        else {
            XCTAssertFalse(topic.stated, name)
            XCTAssertFalse(topic.closed, name)
        }
    }

    // MARK: - The tests

    func testTheConstantsAreThoseOfTheVectors() throws {
        let constants = try self.constants()
        XCTAssertEqual(Int(kOCTForumTopicLimitTopics), constants["limitTopics"] as? Int)
        XCTAssertEqual(kOCTForumTopicClockSlackSeconds, u64(constants["clockSlackSeconds"]))
        XCTAssertEqual(kOCTForumTopicDigestLabel, constants["digestLabel"] as? String)
        // A topic of 02 71 is its record after the head of the packet (8 bytes), its kind and its flags.
        XCTAssertEqual(Int(kOCTForumTopicRecordFixedSize) + 10, constants["topicFixedSize"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicKeyBytes) * 2, string(constants, "fillOpener")?.count)
        XCTAssertEqual(hex(OCTForumTopicListRules.digest([:])), string(constants, "emptyDigest"))
    }

    /// Every event of "take", in the order of the checks of rule 9: each comes to the outcome and the reason of the
    /// reference, a role not known (-1) to no manager's.
    func testAnEventIsTakenAsTheReferenceTakesIt() throws {
        var events = 0
        for one in try family("take") where string(one, "what") == "event" {
            let id = try XCTUnwrap(string(one, "id"))
            let read = OCTForumTopicRules.readEvent(try XCTUnwrap(string(one, "text"), id))
            let taking = OCTForumTopicListRules.takeEvent(read,
                                                          privateMessage: try XCTUnwrap(one["private"] as? Bool, id),
                                                          edit: try XCTUnwrap(one["edit"] as? Bool, id),
                                                          history: string(one, "way") == "history",
                                                          authorNamed: try XCTUnwrap(one["confirmed"] as? Bool, id),
                                                          role: role(string(one, "role")),
                                                          now: try XCTUnwrap(u64(one["now"]), id))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertEqual(taking.outcome, string(expect, "outcome"), id)
            XCTAssertEqual(taking.reason, string(expect, "reason"), id)
            XCTAssertEqual(taking.taken, string(expect, "outcome") == kOCTForumTopicOutcomeTaken, id)
            events += 1
        }
        XCTAssertGreaterThan(events, 0, "no event in take")
    }

    /// Each order of "merge" offered into nothing held: the outcome of each offer, one topic held, its record and its
    /// parts are the reference's; and the parts merged alone come to the same topic.
    func testThePartsMergeAsTheReferenceMergesThemInEitherOrder() throws {
        for one in try family("merge") {
            let id = try XCTUnwrap(string(one, "id"))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let orders = try XCTUnwrap(one["orders"] as? [[String]], id)
            let outcomes = try XCTUnwrap(expect["outcomes"] as? [[String]], id)
            XCTAssertEqual(orders.count, outcomes.count, id)
            for (index, order) in orders.enumerated() where index < outcomes.count {
                let name = "\(id) order \(index)"
                let held = NSMutableDictionary()
                var came: [String] = []
                var topicId = ""
                var merged: OCTForumTopicHeld?
                for record in order {
                    let read = try self.record(record, name)
                    topicId = read.id
                    came.append(OCTForumTopicListRules.offer(held, topicId: read.id, came: read.topic).outcome)
                    merged = OCTForumTopicListRules.merge(merged, came: read.topic)
                }
                XCTAssertEqual(came, outcomes[index], name)
                XCTAssertEqual(held.count, 1, name)
                let kept = try XCTUnwrap(held[topicId] as? OCTForumTopicHeld, name)
                XCTAssertEqual(hex(OCTForumTopicListRules.record(of: kept, topicId: topicId)), string(expect, "held"),
                               name)
                XCTAssertEqual(merged, kept, name)
                sameParts(kept, try XCTUnwrap(expect["topic"] as? [String: Any], name), name)
            }
        }
    }

    /// Rule 20: now for new and with nothing held, else after the part the event sets, as the reference sets it.
    func testTheWriterSetsAtAsTheReferenceDoes() throws {
        for one in try family("writeAt") {
            let id = try XCTUnwrap(string(one, "id"))
            let namedAt = u64(one["namedAt"]) ?? 0
            let stateAt = u64(one["stateAt"]) ?? 0
            let held = (namedAt == 0 && stateAt == 0) ? nil
                : OCTForumTopicHeld(openedAt: 0, opener: nil, namedAt: namedAt, icon: Data(), title: Data("T".utf8),
                                    stateAt: stateAt, closed: false)
            XCTAssertEqual(OCTForumTopicListRules.writeAt(op: try XCTUnwrap(string(one, "op"), id), held: held,
                                                          now: try XCTUnwrap(u64(one["now"]), id)),
                           u64(one["expect"]), id)
        }
    }

    /// Rule 25: the count, the preimage and the digest of the records held, whatever the order they came in.
    func testTheDigestIsTheReferencesInAnyOrderOfTheRecords() throws {
        for one in try family("digest") {
            let id = try XCTUnwrap(string(one, "id"))
            let held = NSMutableDictionary()
            for record in try XCTUnwrap(one["records"] as? [String], id) {
                let read = try self.record(record, id)
                held[read.id] = read.topic
            }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertEqual(held.count, expect["count"] as? Int, id)
            XCTAssertEqual(hex(OCTForumTopicListRules.preimage(try topics(held, id))), string(expect, "preimage"), id)
            XCTAssertEqual(hex(OCTForumTopicListRules.digest(try topics(held, id))), string(expect, "digest"), id)
        }
    }

    /// Rule 19: a fill of the reference and the topics held, then each offer: its outcome and the topic that went, the
    /// count and the digest after them are the reference's.
    func testAHundredTopicsAreHeldAtMostAndTheOneThatGoesIsTheReferences() throws {
        let opener = bytes(try XCTUnwrap(string(try constants(), "fillOpener")))
        for one in try family("limits") {
            let id = try XCTUnwrap(string(one, "id"))
            let held = NSMutableDictionary()
            if let fill = one["fill"] as? [String: Any] {
                let count = try XCTUnwrap(fill["count"] as? Int, id)
                let from = try XCTUnwrap(u64(fill["openedFrom"]), id)
                for index in stride(from: 1, through: count, by: 1) {
                    let at = from + UInt64(index)
                    held[Self.fillId(index)] = OCTForumTopicHeld(openedAt: at, opener: opener, namedAt: at, icon: Data(),
                                                                 title: Data("T\(index)".utf8), stateAt: at,
                                                                 closed: false)
                }
            }
            for record in try XCTUnwrap(one["held"] as? [String], id) {
                let read = try self.record(record, id)
                held[read.id] = read.topic
            }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let steps = try XCTUnwrap(expect["steps"] as? [[String: Any]], id)
            let offers = try XCTUnwrap(one["offers"] as? [String], id)
            XCTAssertEqual(steps.count, offers.count, id)
            for (index, record) in offers.enumerated() where index < steps.count {
                let read = try self.record(record, id)
                let offer = OCTForumTopicListRules.offer(held, topicId: read.id, came: read.topic)
                XCTAssertEqual(offer.outcome, string(steps[index], "outcome"), "\(id) #\(index)")
                XCTAssertEqual(offer.gone, string(steps[index], "gone")?.lowercased(), "\(id) #\(index)")
            }
            XCTAssertEqual(held.count, expect["count"] as? Int, id)
            XCTAssertEqual(hex(OCTForumTopicListRules.digest(try topics(held, id))), string(expect, "digest"), id)
        }
    }

    /// Rule 24: every record of "reads" that does not read for what it holds (the cases "record-..."), a topic of 02 71
    /// whose record starts after the head, the kind and the flags, does not for the reason of the reference.
    func testARecordThatDoesNotReadIsDroppedForTheReasonOfTheReference() throws {
        var records = 0
        for one in try family("reads") {
            let id = try XCTUnwrap(string(one, "id"))
            guard id.hasPrefix("record-") else {
                continue
            }
            let packet = bytes(try XCTUnwrap(string(one, "hex"), id))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let read = OCTForumTopicListRules.readRecord(packet, from: 10)
            XCTAssertEqual(read.reason, string(expect, "reason"), id)
            XCTAssertNil(read.topic, id)
            XCTAssertNil(read.topicId, id)
            XCTAssertEqual(read.length, UInt(packet.count - 10), id)
            records += 1
        }
        XCTAssertGreaterThan(records, 0, "no record in reads")
    }

    /// The records as the profile keeps them (OCTForumTopicBook): each of the vectors read and written again byte for
    /// byte, one after another read one by one; bytes cut short of a record, or a start past them, read as none.
    func testARecordIsWrittenAgainAsItWasAndBytesCutShortReadAsNone() throws {
        var hexes = Set<String>()
        for one in try family("digest") {
            hexes.formUnion(one["records"] as? [String] ?? [])
        }
        for one in try family("merge") {
            for order in one["orders"] as? [[String]] ?? [] {
                hexes.formUnion(order)
            }
        }
        for one in try family("limits") {
            hexes.formUnion(one["held"] as? [String] ?? [])
            hexes.formUnion(one["offers"] as? [String] ?? [])
        }
        XCTAssertFalse(hexes.isEmpty)
        for record in hexes.sorted() {
            let name = String(record.prefix(16))
            let read = try self.record(record, name)
            XCTAssertEqual(hex(OCTForumTopicListRules.record(of: read.topic, topicId: read.id)), record, name)

            let data = bytes(record)
            let fixed = Int(kOCTForumTopicRecordFixedSize)
            for cut in Set([1, 2, data.count - fixed + 1, data.count]) where cut > 0 && cut <= data.count {
                let short = OCTForumTopicListRules.readRecord(data.prefix(data.count - cut), from: 0)
                XCTAssertEqual(short.reason, "length", "\(name) cut by \(cut)")
                XCTAssertNil(short.topic, "\(name) cut by \(cut)")
                XCTAssertEqual(short.length, 0, "\(name) cut by \(cut)")
            }
            let two = data + data
            let second = OCTForumTopicListRules.readRecord(two, from: UInt(data.count))
            XCTAssertNil(second.reason, name)
            XCTAssertEqual(second.topicId, read.id, name)
            XCTAssertEqual(second.topic, read.topic, name)
            XCTAssertEqual(second.length, UInt(data.count), name)
            XCTAssertEqual(OCTForumTopicListRules.readRecord(two, from: UInt(two.count + 1)).reason, "length", name)
        }

        // An id that is no topic id, in capitals or all zero, has no record.
        let topic = try self.record(try XCTUnwrap(hexes.sorted().first), "first").topic
        XCTAssertNil(OCTForumTopicListRules.record(of: topic, topicId: "91AFA260D5159ACD"))
        XCTAssertNil(OCTForumTopicListRules.record(of: topic, topicId: "0000000000000000"))
    }
}
