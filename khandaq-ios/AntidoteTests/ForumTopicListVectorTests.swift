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
/// hold it whole. The packet 02 71 (12.6): each of "packets" read and written again, each of "reads" dropped for the
/// reason of the reference, and what "take" takes of them; how the list travels (12.7): what a manager sends at a join
/// ("join"), whom a joiner asks ("ask"), an answer ("answer") and its pace ("rate"); and the push preview (12.10): the
/// fields of a wake of ours and what the receiver titles it ("push"). The constants are the vectors' own.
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

    /// What `held` holds, as the digest takes it: each entry as it comes, its topic read through the declared interface,
    /// as ForumTopicHeldTests.held reads the topics of the app's copy of objcTox. The typed cast of the dictionary gave
    /// nil on the simulator: while it does, the log says once what it refused, the classes of a key and of a topic held
    /// and the bundles that hold them, and those of OCTForumTopicHeld here and of the class the runtime gives for its
    /// name. An entry whose key is no string, or whose topic is no OCTForumTopicHeld by the name of its class, fails the
    /// test with the same words.
    private func topics(_ held: NSMutableDictionary, _ name: String, file: StaticString = #filePath,
                        line: UInt = #line) throws -> [String: OCTForumTopicHeld] {
        if let typed = held as? [String: OCTForumTopicHeld] {
            return typed
        }
        var out: [String: OCTForumTopicHeld] = [:]
        for (key, value) in held {
            let topic = value as AnyObject
            let topicClass: AnyClass = type(of: topic)
            let keyClass: AnyClass = type(of: key as AnyObject)
            let byName: String = NSClassFromString(NSStringFromClass(OCTForumTopicHeld.self))
                .map { Self.classAndBundle($0) } ?? "none"
            let sameClass = ObjectIdentifier(topicClass) == ObjectIdentifier(OCTForumTopicHeld.self)
            let parts: [String] = [
                "the key is \(Self.classAndBundle(keyClass))",
                "the topic is \(Self.classAndBundle(topicClass))",
                "OCTForumTopicHeld here is \(Self.classAndBundle(OCTForumTopicHeld.self))",
                "the same class: \(sameClass)",
                "by its name the runtime gives \(byName)",
            ]
            let seen = parts.joined(separator: ", ")
            if !Self.saidRefused {
                Self.saidRefused = true
                print("GRP16 ios topics held: the typed cast refused them: \(seen)")
            }
            guard let id = key as? String,
                  NSStringFromClass(topicClass) == NSStringFromClass(OCTForumTopicHeld.self) else {
                XCTFail("\(name): an entry the topics cannot take: \(seen)", file: file, line: line)
                continue
            }
            out[id] = unsafeBitCast(topic, to: OCTForumTopicHeld.self)
        }
        return out
    }

    /// Whether the log said what the typed cast of the topics refused, which it says once.
    private static var saidRefused = false

    /// A class and the last part of the path of the bundle that holds its code.
    private static func classAndBundle(_ someClass: AnyClass) -> String {
        return "\(NSStringFromClass(someClass)) of \(Bundle(for: someClass).bundleURL.lastPathComponent)"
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

    // MARK: - The packet 02 71 (12.6)

    /// The kind of a case of "packets" as the vectors name it.
    private func kind(_ name: String?) -> UInt8? {
        switch name {
        case "state":
            return kOCTForumTopicKindState
        case "ask":
            return kOCTForumTopicKindAsk
        case "topic":
            return kOCTForumTopicKindTopic
        default:
            return nil
        }
    }

    /// The byte `index` of `data`; nil past its end.
    private func byte(_ data: Data, _ index: Int) -> UInt8? {
        let all = [UInt8](data)
        return index < all.count ? all[index] : nil
    }

    func testThePacketConstantsAreThoseOfTheVectors() throws {
        let constants = try self.constants()
        let kinds = try XCTUnwrap(constants["kinds"] as? [String: Int])
        XCTAssertEqual(Int(kOCTForumTopicPacketVersion), constants["version"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicPacketId), constants["packet"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicKindState), kinds["state"])
        XCTAssertEqual(Int(kOCTForumTopicKindAsk), kinds["ask"])
        XCTAssertEqual(Int(kOCTForumTopicKindTopic), kinds["topic"])
        XCTAssertEqual(Int(kOCTForumTopicStateSize), constants["stateSize"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicTopicFixedSize), constants["topicFixedSize"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicOffsetIconLength), constants["offsetIconLength"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicFlagLast), constants["flagLast"] as? Int)
        XCTAssertEqual(Int(kOCTForumTopicDigestBytes), (string(constants, "emptyDigest")?.count ?? 0) / 2)
        XCTAssertEqual(kOCTForumTopicJoinDelaySeconds, u64(constants["joinDelaySeconds"]))
        XCTAssertEqual(kOCTForumTopicJoinJitterSeconds, u64(constants["joinJitterSeconds"]))
        XCTAssertEqual(kOCTForumTopicAskWaitSeconds, u64(constants["askWaitSeconds"]))
        XCTAssertEqual(Int(kOCTForumTopicAsksPerJoin), constants["asksPerJoin"] as? Int)
        XCTAssertEqual(kOCTForumTopicAnswerPeerSeconds, u64(constants["answerPeerSeconds"]))
        XCTAssertEqual(Int(kOCTForumTopicAnswersPerMinute), constants["answersPerMinute"] as? Int)

        // The head: the magic, the version and the id, 8 bytes, which is all isPacket looks at.
        let magic = try XCTUnwrap(string(constants, "magic"))
        let head = magic + String(format: "%02X%02X", kOCTForumTopicPacketVersion, kOCTForumTopicPacketId)
        XCTAssertEqual(head.count / 2, Int(kOCTForumTopicPacketHead))
        let emptyDigest = try XCTUnwrap(string(constants, "emptyDigest"))
        let state = OCTForumTopicListRules.statePacket(kind: kOCTForumTopicKindState, count: 0, digest: bytes(emptyDigest))
        XCTAssertEqual(hex(state), head + "01" + "0000" + emptyDigest)
        XCTAssertEqual(state.count, Int(kOCTForumTopicStateSize))
        XCTAssertTrue(OCTForumTopicListRules.isPacket(state))
        XCTAssertTrue(OCTForumTopicListRules.isPacket(bytes(head)), "a head alone is a 02 71, which reads as none")
        XCTAssertFalse(OCTForumTopicListRules.isPacket(bytes(String(head.dropLast(2)))), "7 bytes")
        XCTAssertFalse(OCTForumTopicListRules.isPacket(bytes(magic + "0171")), "the version is 2")
        XCTAssertFalse(OCTForumTopicListRules.isPacket(bytes(magic + "026A" + "0000")), "a photo")
        XCTAssertFalse(OCTForumTopicListRules.isPacket(nil))
        XCTAssertFalse(OCTForumTopicListRules.isPacket(Data()))
    }

    /// Rules 22 and 23: each of "packets" reads as the reference reads it, a state and an ask with their count and
    /// digest, a topic with its id, its parts and bit 0 of its flags; and each is written again byte for byte, a topic
    /// with bit 0 alone of its flags.
    func testEachPacketReadsAsTheReferenceReadsItAndIsWrittenAgain() throws {
        for one in try family("packets") {
            let id = try XCTUnwrap(string(one, "id"))
            let packetHex = try XCTUnwrap(string(one, "hex"), id)
            let data = bytes(packetHex)
            XCTAssertEqual(data.count, one["length"] as? Int, id)
            XCTAssertTrue(OCTForumTopicListRules.isPacket(data), id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let read = OCTForumTopicListRules.readPacket(data)
            XCTAssertNil(read.reason, id)
            XCTAssertEqual(read.kind, try XCTUnwrap(kind(string(expect, "kind")), id), id)
            if string(expect, "kind") == "topic" {
                XCTAssertEqual(read.last, expect["last"] as? Bool, id)
                XCTAssertEqual(read.topicId, string(expect, "id"), id)
                XCTAssertEqual(read.count, 0, id)
                XCTAssertNil(read.digest, id)
                let topic = try XCTUnwrap(read.topic, id)
                sameParts(topic, try XCTUnwrap(expect["topic"] as? [String: Any], id), id)
                var again = [UInt8](data)
                again[9] = read.last ? kOCTForumTopicFlagLast : 0
                let written = OCTForumTopicListRules.topicPacket(last: read.last, topicId: try XCTUnwrap(read.topicId, id),
                                                                 topic: topic)
                XCTAssertEqual(hex(written), hex(Data(again)), id)
            }
            else {
                XCTAssertEqual(Int(read.count), expect["count"] as? Int, id)
                XCTAssertEqual(hex(read.digest), string(expect, "digest"), id)
                XCTAssertFalse(read.last, id)
                XCTAssertNil(read.topicId, id)
                XCTAssertNil(read.topic, id)
                let written = OCTForumTopicListRules.statePacket(kind: read.kind, count: read.count,
                                                                 digest: try XCTUnwrap(read.digest, id))
                XCTAssertEqual(hex(written), packetHex, id)
            }
        }

        // A topic of an id that is no topic id is written as none.
        let whole = try XCTUnwrap(try family("packets").first { string($0, "id") == "topic-whole" })
        let topic = try XCTUnwrap(OCTForumTopicListRules.readPacket(bytes(try XCTUnwrap(string(whole, "hex")))).topic)
        XCTAssertNil(OCTForumTopicListRules.topicPacket(last: true, topicId: "91AFA260D5159ACD", topic: topic))
        XCTAssertNil(OCTForumTopicListRules.topicPacket(last: true, topicId: "0000000000000000", topic: topic))
    }

    /// Rule 24: each of "reads" is dropped for the reason of the reference, in the order of its checks, and reads as
    /// nothing; each is a 02 71 by its head but the one of version 1.
    func testAPacketThatDoesNotReadIsDroppedForTheReasonOfTheReference() throws {
        for one in try family("reads") {
            let id = try XCTUnwrap(string(one, "id"))
            let data = bytes(try XCTUnwrap(string(one, "hex"), id))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertTrue(expect["read"] is NSNull, id)
            let read = OCTForumTopicListRules.readPacket(data)
            XCTAssertEqual(read.reason, string(expect, "reason"), id)
            XCTAssertEqual(read.kind, 0, id)
            XCTAssertEqual(read.count, 0, id)
            XCTAssertNil(read.digest, id)
            XCTAssertFalse(read.last, id)
            XCTAssertNil(read.topicId, id)
            XCTAssertNil(read.topic, id)
            XCTAssertEqual(OCTForumTopicListRules.isPacket(data), string(expect, "reason") != "notThisPacket", id)
        }
        XCTAssertEqual(OCTForumTopicListRules.readPacket(nil).reason, "notThisPacket")
        XCTAssertEqual(OCTForumTopicListRules.readPacket(Data()).reason, "notThisPacket")
    }

    /// Rule 26: each packet of "take" comes to the outcome and the reason of the reference, by the sender's role as
    /// toxcore gives it now (one not known yet, -1, is no manager's) and the times of a topic against now + 300.
    func testAPacketIsTakenAsTheReferenceTakesIt() throws {
        var packets = 0
        for one in try family("take") where string(one, "what") == "packet" {
            let id = try XCTUnwrap(string(one, "id"))
            let read = OCTForumTopicListRules.readPacket(bytes(try XCTUnwrap(string(one, "hex"), id)))
            let taking = OCTForumTopicListRules.takePacket(read, role: role(string(one, "role")),
                                                           now: try XCTUnwrap(u64(one["now"]), id))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertEqual(taking.outcome, string(expect, "outcome"), id)
            XCTAssertEqual(taking.reason, string(expect, "reason"), id)
            XCTAssertEqual(taking.taken, string(expect, "outcome") == kOCTForumTopicOutcomeTaken, id)
            packets += 1
        }
        XCTAssertGreaterThan(packets, 0, "no packet in take")
    }

    // MARK: - How the list travels (12.7)

    /// Rule 29: what a manager sends to a peer that joins or a member made member, as "join" has it (our role "left" is
    /// none, -1), and whether it sends at all; rule 41: the founder of Khandaq Community sends nothing, a moderator of it
    /// as anywhere; and the wait, 5 s and a jitter of 0 to 6 s.
    func testWhatAManagerSendsAtAJoinIsTheReferences() throws {
        for one in try family("join") {
            let id = try XCTUnwrap(string(one, "id"))
            let ourRole = role(string(one, "ourRole"))
            let held = UInt(try XCTUnwrap(one["held"] as? Int, id))
            let expect = try XCTUnwrap(string(one, "expect"), id)
            XCTAssertEqual(OCTForumTopicListRules.atJoin(ourRole: ourRole, held: held,
                                                         peerRole: role(string(one, "peerRole")), community: false),
                           expect, id)
            XCTAssertEqual(OCTForumTopicListRules.sends(ourRole: ourRole, held: held, community: false),
                           expect != kOCTForumTopicJoinNothing, id)
        }

        let founder = OCTToxGroupRole.founder.rawValue
        let moderator = OCTToxGroupRole.moderator.rawValue
        let user = OCTToxGroupRole.user.rawValue
        let observer = OCTToxGroupRole.observer.rawValue
        XCTAssertEqual(OCTForumTopicListRules.atJoin(ourRole: founder, held: 3, peerRole: user, community: true),
                       kOCTForumTopicJoinNothing)
        XCTAssertEqual(OCTForumTopicListRules.atJoin(ourRole: founder, held: 3, peerRole: observer, community: true),
                       kOCTForumTopicJoinNothing)
        XCTAssertEqual(OCTForumTopicListRules.atJoin(ourRole: moderator, held: 3, peerRole: user, community: true),
                       kOCTForumTopicJoinState)
        XCTAssertEqual(OCTForumTopicListRules.atJoin(ourRole: moderator, held: 3, peerRole: observer, community: true),
                       kOCTForumTopicJoinList)
        XCTAssertFalse(OCTForumTopicListRules.sends(ourRole: founder, held: 3, community: true))
        XCTAssertTrue(OCTForumTopicListRules.sends(ourRole: moderator, held: 3, community: true))
        XCTAssertTrue(OCTForumTopicListRules.sends(ourRole: founder, held: 1, community: false))
        XCTAssertFalse(OCTForumTopicListRules.sends(ourRole: observer, held: 3, community: false))

        let constants = try self.constants()
        let delay = Int64(try XCTUnwrap(u64(constants["joinDelaySeconds"]))) * 1000
        let jitter = Int64(try XCTUnwrap(u64(constants["joinJitterSeconds"]))) * 1000
        XCTAssertEqual(OCTForumTopicListRules.joinDelayMs(jitterMs: 0), delay)
        XCTAssertEqual(OCTForumTopicListRules.joinDelayMs(jitterMs: 3000), delay + 3000)
        XCTAssertEqual(OCTForumTopicListRules.joinDelayMs(jitterMs: jitter), delay + jitter)
        XCTAssertEqual(OCTForumTopicListRules.joinDelayMs(jitterMs: jitter + 1), delay + jitter, "at most 6 s")
        XCTAssertEqual(OCTForumTopicListRules.joinDelayMs(jitterMs: -1), delay, "at least 0")
    }

    /// Rule 30: the states of "ask" from the managers in their order, each against what this device holds then; while
    /// an ask waits, each ask settles with what its manager's answer made of what this device holds ("after"), or with
    /// nothing changed when it was not answered: whom it asks, in order, is the reference's.
    func testTheAsksOfAJoinAreTheReferences() throws {
        for one in try family("ask") {
            let id = try XCTUnwrap(string(one, "id"))
            var ours = try XCTUnwrap(string(one, "ours"), id)
            let after = try XCTUnwrap(one["after"] as? [String: String], id)
            let asking = OCTForumTopicAsking()
            var asked: [String] = []
            for state in try XCTUnwrap(one["states"] as? [[String]], id) where state.count == 3 {
                if let who = asking.state(from: state[0], role: role(state[1]), theirs: state[2], ours: ours) {
                    asked.append(who)
                }
            }
            var turns = 0
            while let waiting = asking.asked, turns < 10 {
                ours = after[waiting] ?? ours
                if let who = asking.settled(ours) {
                    asked.append(who)
                }
                turns += 1
            }
            XCTAssertEqual(asked, try XCTUnwrap(one["expect"] as? [String], id), id)
            XCTAssertNil(asking.asked, id)
        }

        // The key of a state: its count and its digest, lowercase.
        let digest = bytes(try XCTUnwrap(string(try constants(), "emptyDigest")))
        XCTAssertEqual(OCTForumTopicListRules.stateKey(count: 0, digest: digest), "0:" + (hex(digest) ?? "").lowercased())
        XCTAssertNotEqual(OCTForumTopicListRules.stateKey(count: 1, digest: digest),
                          OCTForumTopicListRules.stateKey(count: 0, digest: digest))
    }

    /// Rule 31: an answer is every topic held, one to a packet, in ascending order of their ids, the last with bit 0, as
    /// "answer" has it; a hundred go as a hundred packets.
    func testAnAnswerIsEveryTopicHeldInTheOrderOfTheReference() throws {
        let opener = bytes(try XCTUnwrap(string(try constants(), "fillOpener")))
        for one in try family("answer") {
            let id = try XCTUnwrap(string(one, "id"))
            var held: [String: OCTForumTopicHeld] = [:]
            for record in one["held"] as? [String] ?? [] {
                let read = try self.record(record, id)
                held[read.id] = read.topic
            }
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
            let packets = OCTForumTopicListRules.answer(held)
            if let list = one["expect"] as? [String] {
                XCTAssertEqual(packets.compactMap { hex($0) }, list, id)
                continue
            }
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertEqual(packets.count, expect["packets"] as? Int, id)
            XCTAssertEqual(packets.suffix(2).map { Int(byte($0, 9) ?? 0xFF) }, expect["lastFlags"] as? [Int], id)
            let ids = packets.map { OCTForumTopicListRules.readPacket($0).topicId ?? "" }
            XCTAssertEqual(ids, ids.sorted(), id)
            XCTAssertEqual(Set(ids), Set(held.keys), id)
        }
    }

    /// Rule 31: the asks a manager answers, as "rate" paces them: one of a peer in any 60 s, 10 of the group in any 60 s,
    /// none of a count and a digest of its own, and only an ask answered counts; none from a member, none from a manager
    /// that holds none, none from the founder of Khandaq Community (rule 41).
    func testTheAnswersArePacedAsTheReferencePacesThem() throws {
        for one in try family("rate") {
            let id = try XCTUnwrap(string(one, "id"))
            let ourRole = role(string(one, "ourRole"))
            let pace = OCTForumTopicAnswerPace()
            var answered: [Bool] = []
            for ask in try XCTUnwrap(one["asks"] as? [[Any]], id) where ask.count == 3 {
                answered.append(OCTForumTopicListRules.answersAsk(ourRole: ourRole, held: 3, community: false,
                                                                  same: try XCTUnwrap(ask[2] as? Bool, id), pace: pace,
                                                                  peer: try XCTUnwrap(ask[0] as? String, id),
                                                                  now: try XCTUnwrap(u64(ask[1]), id)))
            }
            XCTAssertEqual(answered, try XCTUnwrap(one["expect"] as? [Bool], id), id)
        }

        let moderator = OCTToxGroupRole.moderator.rawValue
        XCTAssertFalse(OCTForumTopicListRules.answersAsk(ourRole: moderator, held: 0, community: false, same: false,
                                                         pace: OCTForumTopicAnswerPace(), peer: "a", now: 0))
        XCTAssertFalse(OCTForumTopicListRules.answersAsk(ourRole: OCTToxGroupRole.founder.rawValue, held: 3,
                                                         community: true, same: false, pace: OCTForumTopicAnswerPace(),
                                                         peer: "a", now: 0))
        XCTAssertTrue(OCTForumTopicListRules.answersAsk(ourRole: moderator, held: 3, community: true, same: false,
                                                        pace: OCTForumTopicAnswerPace(), peer: "a", now: 0))
    }

    // MARK: - The push preview (12.10)

    /// The fields of the JSON of a preview.
    private func object(_ plaintext: Data?, _ name: String) throws -> [String: Any] {
        let data = try XCTUnwrap(plaintext, name)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any], name)
    }

    /// What went of `fields` over 900 bytes, as the vectors say it: a field dropped whole, or cut to so many
    /// characters.
    private func done(from fields: [String: Any], to left: [String: Any]) -> [String] {
        var done: [String] = []
        for name in ["tt", "fc", "ac"] where fields[name] != nil && left[name] == nil {
            done.append("\(name) dropped")
        }
        for name in ["b", "g"] {
            guard let whole = fields[name] as? String, (left[name] as? String) != whole else {
                continue
            }
            done.append((left[name] as? String).map { "\(name) cut to \($0.count)" } ?? "\(name) dropped")
        }
        return done
    }

    /// Rules 37 to 39, the sender's half: each "push" case of a message of ours, its fields as the wake of a group puts
    /// them, `tid` and `tt` of the topic it stands in with the title held there (none for General); its JSON, what goes
    /// over 900 bytes, what is left and its bytes; and what the push extension reads of it, are the reference's.
    func testTheWakeOfAMessageOfOursSaysItsTopicAsTheReferenceDoes() throws {
        let gid = try XCTUnwrap(string(try constants(), "gid"))
        var sent = 0
        for one in try family("push") {
            guard let message = one["message"] as? [String: Any] else {
                continue
            }
            let id = try XCTUnwrap(string(one, "id"))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let fields = try XCTUnwrap(expect["fields"] as? [String: Any], id)

            // What the chats give a wake of ours (its kind, our name and its time), and a forwarded file's line.
            let kindName = try XCTUnwrap(message["k"], id)
            let senderName = try XCTUnwrap(message["n"], id)
            let sentAt = try XCTUnwrap(fields["ts"], id)
            let own = NSMutableDictionary(dictionary: ["k": kindName, "n": senderName, "ts": sentAt])
            for field in ["fn", "fc"] {
                if let value = message[field] {
                    own[field] = value
                }
            }
            let standsIn = try XCTUnwrap(string(message, "standsIn"), id)
            OCTPushPreview.addForumTopicWakeFields(own, topicId: standsIn == "general" ? nil : standsIn,
                                                   title: string(message, "titleHeld"))
            let wake = try XCTUnwrap(OCTPushPreview.groupWakeFields(withFields: try XCTUnwrap(own as? [String: Any], id),
                                                                    body: string(message, "words"),
                                                                    groupName: string(message, "g"), chatIdHex: gid,
                                                                    eventKey: string(message, "h"),
                                                                    senderPeerKeyHex: nil), id)
            var whole = wake
            whole["v"] = 1
            XCTAssertEqual(NSDictionary(dictionary: whole), NSDictionary(dictionary: fields), id)

            let plaintext = OCTPushPreview.plaintext(withFields: wake)
            let left = try object(plaintext, id)
            let leftExpected = try XCTUnwrap(expect["left"] as? [String: Any], id)
            XCTAssertEqual(NSDictionary(dictionary: left), NSDictionary(dictionary: leftExpected), id)
            XCTAssertEqual(plaintext?.count, expect["leftBytes"] as? Int, id)
            let doneExpected = try XCTUnwrap(expect["done"] as? [String], id)
            XCTAssertEqual(done(from: fields, to: left), doneExpected, id)
            if doneExpected.isEmpty {
                XCTAssertEqual(plaintext?.count, expect["bytes"] as? Int, id)
            }
            else {
                XCTAssertGreaterThan(try XCTUnwrap(expect["bytes"] as? Int, id), PushPreviewCrypto.maxPlaintextBytes, id)
            }

            let preview = try XCTUnwrap(PushPreviewCrypto.decode(try XCTUnwrap(plaintext, id)), id)
            XCTAssertEqual(preview.topicId, left["tid"] as? String, id)
            XCTAssertEqual(preview.topicTitle, left["tt"] as? String, id)
            sent += 1
        }
        XCTAssertGreaterThan(sent, 0, "no message in push")
    }

    /// Rule 40, the receiver's half: each "push" case of fields titles the topic as the reference does: the title held
    /// here, else `tt`, else Unnamed topic; none without `tid`.
    func testTheReceiverTitlesTheTopicAsTheReferenceDoes() throws {
        let constants = try self.constants()
        let gid = try XCTUnwrap(string(constants, "gid"))
        let unnamed = try XCTUnwrap((constants["unnamed"] as? [String: String])?["en"])
        var received = 0
        for one in try family("push") {
            guard let fields = one["fields"] as? [String: Any] else {
                continue
            }
            let id = try XCTUnwrap(string(one, "id"))
            var object: [String: Any] = ["v": 1, "k": "text", "b": "Salam", "gid": gid, "ts": 1_763_571_600]
            object.merge(fields) { _, came in came }
            let preview = try XCTUnwrap(PushPreviewCrypto.decode(try JSONSerialization.data(withJSONObject: object)), id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            XCTAssertEqual(preview.shownTopic(heldHere: string(one, "heldHere"), unnamed: unnamed),
                           string(expect, "topicTitle"), id)
            XCTAssertEqual(preview.topicId, fields["tid"] as? String, id)
            received += 1
        }
        XCTAssertGreaterThan(received, 0, "no fields in push")
    }

    /// What the receiver reads of `tid` and `tt` past the vectors: a `tid` that is no topic id is General's, as is one
    /// outside a group or in a call; `tt` goes with `tid` alone, cleaned as a group's name and cut to 48 characters, and
    /// a title with nothing left is none.
    func testTheReceiverReadsATopicOnlyAsATopicIdOfAGroup() throws {
        let gid = try XCTUnwrap(string(try constants(), "gid"))
        func read(_ fields: [String: Any], kind: String = "text", group: Bool = true) throws -> PushPreview {
            var object: [String: Any] = ["v": 1, "k": kind, "n": "Omar", "ts": 1_763_571_600]
            if group {
                object["gid"] = gid
            }
            object.merge(fields) { _, came in came }
            return try XCTUnwrap(PushPreviewCrypto.decode(try JSONSerialization.data(withJSONObject: object)))
        }
        let lessons = ForumTopicBed.lessons
        for bad in ["91AFA260D5159ACD", "0000000000000000", String(lessons.dropLast()), lessons + "0", " " + lessons] {
            let preview = try read(["tid": bad, "tt": "Lessons"])
            XCTAssertNil(preview.topicId, bad)
            XCTAssertNil(preview.topicTitle, bad)
            XCTAssertNil(preview.shownTopic(heldHere: "Lessons", unnamed: "Unnamed topic"), bad)
        }
        XCTAssertNil(try read(["tid": 12345]).topicId, "not a string")
        XCTAssertNil(try read(["tid": lessons, "tt": "Lessons"], group: false).topicId, "a person's chat")
        XCTAssertNil(try read(["tid": lessons, "tt": "Lessons"], kind: "call").topicId, "a call")
        XCTAssertNil(try read(["tt": "Lessons"]).topicTitle, "tt without tid")

        let blank = try read(["tid": lessons, "tt": " \n "])
        XCTAssertEqual(blank.topicId, lessons)
        XCTAssertNil(blank.topicTitle)
        XCTAssertEqual(blank.shownTopic(heldHere: nil, unnamed: "Unnamed topic"), "Unnamed topic")
        XCTAssertEqual(blank.shownTopic(heldHere: "Lessons", unnamed: "Unnamed topic"), "Lessons")

        let long = try read(["tid": lessons, "tt": String(repeating: "Q", count: 60)])
        XCTAssertEqual(long.topicId, lessons)
        XCTAssertEqual(long.topicTitle, String(repeating: "Q", count: 48))
    }

    /// What the sender puts past the vectors: nothing for General or an id that is no topic id, `tid` alone for a topic
    /// whose title it does not hold; and a preview loses a `tid` that is no topic id and a `tt` without `tid`.
    func testTheSenderPutsATopicOnlyForATopicId() throws {
        func fields(_ topicId: String?, _ title: String?) -> NSDictionary {
            let fields = NSMutableDictionary(dictionary: ["k": "text", "n": "Amina"])
            OCTPushPreview.addForumTopicWakeFields(fields, topicId: topicId, title: title)
            return fields
        }
        let lessons = ForumTopicBed.lessons
        let none = NSDictionary(dictionary: ["k": "text", "n": "Amina"])
        XCTAssertEqual(fields(nil, "Lessons"), none, "General")
        XCTAssertEqual(fields("91AFA260D5159ACD", "Lessons"), none, "capitals")
        XCTAssertEqual(fields("0000000000000000", "Lessons"), none, "zero")
        XCTAssertEqual(fields(lessons, nil), NSDictionary(dictionary: ["k": "text", "n": "Amina", "tid": lessons]))
        XCTAssertEqual(fields(lessons, ""), NSDictionary(dictionary: ["k": "text", "n": "Amina", "tid": lessons]))
        XCTAssertEqual(fields(lessons, "Lessons"),
                       NSDictionary(dictionary: ["k": "text", "n": "Amina", "tid": lessons, "tt": "Lessons"]))

        for (extra, name) in [(["tid": "91AFA260D5159ACD", "tt": "Lessons"], "capitals"),
                              (["tid": "0000000000000000", "tt": "Lessons"], "zero"),
                              (["tt": "Lessons"], "no tid")] {
            var all: [String: Any] = ["k": "text", "b": "Salam", "n": "Bilal", "ts": 1_763_571_600]
            extra.forEach { all[$0.key] = $0.value }
            let left = try object(OCTPushPreview.plaintext(withFields: all), name)
            XCTAssertNil(left["tid"], name)
            XCTAssertNil(left["tt"], name)
            XCTAssertEqual(left["b"] as? String, "Salam", name)
        }
        let numbered: [String: Any] = ["k": "text", "b": "Salam", "ts": 1_763_571_600, "tid": 12345]
        XCTAssertNil(try object(OCTPushPreview.plaintext(withFields: numbered), "a number")["tid"])
    }
}
