// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 16): the rules of a group's moderation (OCTGroupModeration) against
 every case of tools/groups/group_moderation_vectors.json that is an app's, read where the repository keeps it, never
 from a copy: the constants, the packets byte by byte and what is read from them, the entries taken and held, the time a
 writer sets, the digest, the limits, what a purge, a ban and a deletion keep out, the joins, the asks, the answers and
 their rates, a banned peer that joins, our own device removed or banned, the sheet, the member menu, the ban list, its
 order and the founder's items. The founder's questions to its admins and its answers to why 07 are the founder's alone
 (rules 47 and 53): the app checks only the bytes of the why 07 that it sends and of the why 08 that it reads. As
 Android's GroupModerationVectorsTest.
 */
final class GroupModerationVectorTests: XCTestCase {
    /// The families the app runs, and the founder's. A family of neither fails the test, so that none is skipped.
    private static let run: Set<String> = ["constants", "packets", "reads", "take", "merge", "writeAt", "digest", "limits",
                                           "purge", "history", "join", "ask", "answer", "rate", "banJoin", "self",
                                           "sheet", "menu", "banList", "bans", "word"]
    private static let founders: Set<String> = ["questions", "roleAsk"]
    /// "unknown" (toxcore does not know the role yet) and "left" (no group) are none of the four.
    private static let roles: [String: OCTToxGroupRole] = ["founder": .founder, "moderator": .moderator, "user": .user,
                                                            "observer": .observer]
    private static let kinds: [String: OCTGroupModerationKind] = ["ban": .ban, "unban": .unban, "purge": .purge,
                                                                   "deletion": .deletion]

    // MARK: - The file

    func testEveryFamilyOfTheFileIsRunOrIsTheFounders() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["rule"] as? String, "docs/GROUP-MODERATION.md")
        for name in vectors.keys where name != "rule" {
            XCTAssertTrue(Self.run.contains(name) || Self.founders.contains(name), "\(name) is run here or is the founder's")
        }
        for name in Self.run {
            XCTAssertNotNil(vectors[name], name)
        }
    }

    // MARK: - The numbers

    func testTheConstantsAreTheContracts() throws {
        let c = try XCTUnwrap(try Self.vectors()["constants"] as? [String: Any])
        let state = ModerationClasses.rules.statePacket(kind: OCTGroupModerationStateKind.state.rawValue, count: 0,
                                                        digest: ModerationClasses.rules.digest([]))
        XCTAssertEqual(state.count, int(c["stateSize"]))
        XCTAssertEqual(OCTNewMemberHistory.upperHex(state.prefix(6)), c["magic"] as? String)
        let entries = ModerationClasses.rules.entriesPacket(flags: 0, entries: [])
        XCTAssertEqual(entries.count, int(c["headSize"]))
        XCTAssertEqual(OCTNewMemberHistory.upperHex(entries.prefix(6)), c["magic"] as? String)
        XCTAssertEqual(int(c["version"]), Int(kOCTGroupModerationVersion))
        if state.count > 7 && entries.count > 7 {
            XCTAssertEqual(Int(state[6]), Int(kOCTGroupModerationVersion))
            XCTAssertEqual(Int(entries[6]), Int(kOCTGroupModerationVersion))
            XCTAssertEqual(Int(state[7]), Int(kOCTGroupModerationPacketState))
            XCTAssertEqual(Int(entries[7]), Int(kOCTGroupModerationPacketEntries))
        }
        let ids = try XCTUnwrap(c["packets"] as? [String: Any])
        XCTAssertEqual(int(ids["entries"]), Int(kOCTGroupModerationPacketEntries))
        XCTAssertEqual(int(ids["state"]), Int(kOCTGroupModerationPacketState))
        XCTAssertEqual(int(c["headSize"]), Int(kOCTGroupModerationEntriesHeadLength))
        XCTAssertEqual(int(c["entrySize"]), Int(kOCTGroupModerationEntryLength))
        XCTAssertEqual(int(c["entriesPerPacket"]), Int(kOCTGroupModerationEntriesPerPacket))
        XCTAssertEqual(int(c["stateSize"]), Int(kOCTGroupModerationStateLength))
        XCTAssertEqual(int(c["flagChange"]), Int(kOCTGroupModerationFlagChange))
        XCTAssertEqual(int(c["flagLast"]), Int(kOCTGroupModerationFlagLast))
        let kinds = try XCTUnwrap(c["kinds"] as? [String: Any])
        XCTAssertEqual(int(kinds["ban"]), OCTGroupModerationKind.ban.rawValue)
        XCTAssertEqual(int(kinds["unban"]), OCTGroupModerationKind.unban.rawValue)
        XCTAssertEqual(int(kinds["purge"]), OCTGroupModerationKind.purge.rawValue)
        XCTAssertEqual(int(kinds["deletion"]), OCTGroupModerationKind.deletion.rawValue)
        let anchors = try XCTUnwrap(c["anchorKinds"] as? [String: Any])
        XCTAssertEqual(int(anchors["none"]), OCTGroupModerationAnchorKind.none.rawValue)
        XCTAssertEqual(int(anchors["text"]), OCTGroupModerationAnchorKind.text.rawValue)
        XCTAssertEqual(int(anchors["file"]), OCTGroupModerationAnchorKind.file.rawValue)
        let states = try XCTUnwrap(c["stateKinds"] as? [String: Any])
        XCTAssertEqual(int(states["state"]), OCTGroupModerationStateKind.state.rawValue)
        XCTAssertEqual(int(states["ask"]), OCTGroupModerationStateKind.ask.rawValue)
        XCTAssertEqual(c["digestLabel"] as? String, kOCTGroupModerationDigestLabel)
        XCTAssertEqual(c["emptyDigest"] as? String, OCTNewMemberHistory.upperHex(ModerationClasses.rules.digest([])))
        XCTAssertEqual(uint(c["clockSlackSeconds"]), kOCTGroupModerationClockSlackSeconds)
        XCTAssertEqual(int(c["limitRegisters"]), Int(kOCTGroupModerationLimitRegisters))
        XCTAssertEqual(int(c["limitDeletions"]), Int(kOCTGroupModerationLimitDeletions))
        XCTAssertEqual(Double(int(c["joinDelaySeconds"])), kOCTGroupModerationJoinDelaySeconds)
        XCTAssertEqual(Double(int(c["joinJitterSeconds"])), kOCTGroupModerationJoinJitterSeconds)
        XCTAssertEqual(Double(int(c["askWaitSeconds"])), kOCTGroupModerationAskWaitSeconds)
        XCTAssertEqual(int(c["asksPerJoin"]), Int(kOCTGroupModerationAsksPerJoin))
        XCTAssertEqual(Double(int(c["answerPeerSeconds"])), kOCTGroupModerationAnswerPeerSeconds)
        XCTAssertEqual(int(c["answersPerMinute"]), Int(kOCTGroupModerationAnswersPerMinute))
        XCTAssertEqual(int(c["founderAnswersPerMinute"]), Int(kOCTGroupModerationFounderAnswersPerMinute))
        XCTAssertEqual(Double(int(c["founderRemoveSeconds"])), kOCTGroupModerationFounderRemoveSeconds)
        XCTAssertEqual(Double(int(c["removeDelaySeconds"])), kOCTGroupModerationRemoveDelaySeconds)
        XCTAssertEqual(Double(int(c["removeJitterSeconds"])), kOCTGroupModerationRemoveJitterSeconds)
        XCTAssertEqual(OCTNewMemberHistory.upperHex(ModerationClasses.rules.proofPrefix), c["proofPrefix"] as? String)
        // Packet 162, the one the invitations and member proof use.
        XCTAssertEqual(ModerationClasses.rules.proofPrefix.first, kOCTGroupInviteMemberPacketId)
        let whys = try XCTUnwrap(c["whys"] as? [String: Any])
        XCTAssertEqual(int(whys["word"]), OCTGroupModerationWhy.word.rawValue)
        XCTAssertEqual(int(whys["roleAsk"]), OCTGroupModerationWhy.roleAsk.rawValue)
        XCTAssertEqual(int(whys["result"]), OCTGroupModerationWhy.result.rawValue)
        let sizes = try XCTUnwrap(c["whySizes"] as? [String: Any])
        XCTAssertEqual(int(sizes["word"]), Int(kOCTGroupModerationWordLength))
        XCTAssertEqual(int(sizes["roleAsk"]), Int(kOCTGroupModerationRoleAskLength))
        XCTAssertEqual(int(sizes["result"]), Int(kOCTGroupModerationResultLength))
        XCTAssertEqual(Double(int(c["wordCheckSeconds"])), kOCTGroupModerationWordCheckSeconds)
        XCTAssertEqual(Double(int(c["roleAnswerSeconds"])), kOCTGroupModerationRoleAnswerSeconds)
        let roles = try XCTUnwrap(c["toxRoles"] as? [String: Any])
        for (name, role) in Self.roles {
            XCTAssertEqual(int(roles[name]), role.rawValue, name)
        }
        XCTAssertEqual(roles.count, Self.roles.count)
        let results = try XCTUnwrap(c["results"] as? [String: String])
        let names = ModerationClasses.rules.resultNames
        XCTAssertEqual(names.count, results.count)
        for (value, name) in names.enumerated() {
            XCTAssertEqual(results[String(format: "%02d", value)], name, "\(value)")
        }
        XCTAssertEqual(names.count, OCTGroupModerationResult.tooMany.rawValue + 1)
        if names.count > OCTGroupModerationResult.tooMany.rawValue {
            XCTAssertEqual(names[OCTGroupModerationResult.notInGroup.rawValue], "notInGroup")
            XCTAssertEqual(names[OCTGroupModerationResult.refused.rawValue], "refused")
            XCTAssertEqual(names[OCTGroupModerationResult.tooMany.rawValue], "tooMany")
        }
        // The state of rule 24 goes 5 s at the least after a join, 11 at the most, whatever the draw.
        XCTAssertEqual(ModerationClasses.rules.stateDelayMs(drawMs: -3), 5_000)
        XCTAssertEqual(ModerationClasses.rules.stateDelayMs(drawMs: 3_250), 8_250)
        XCTAssertEqual(ModerationClasses.rules.stateDelayMs(drawMs: 40_000), 11_000)
    }

    // MARK: - The packets

    func testEachPacketIsBuiltByteByByteAndReadBack() throws {
        let cases = try part("packets")
        XCTAssertGreaterThanOrEqual(cases.count, 14)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let f = try XCTUnwrap(c["fields"] as? [String: Any], id)
            let expect = try XCTUnwrap(c["read"] as? [String: Any], id)
            let built: Data
            if id.hasPrefix("entries-") {
                let entries = try strings(f["entries"]).map { try entry($0) }
                built = ModerationClasses.rules.entriesPacket(flags: UInt8(int(f["flags"])), entries: entries)
                XCTAssertTrue(ModerationClasses.rules.isModerationPacket(built), id)
                try assertEntries(id, expect, ModerationClasses.rules.readEntries(built))
            } else if id.hasPrefix("state-") || id.hasPrefix("ask-") {
                built = ModerationClasses.rules.statePacket(kind: int(f["kind"]), count: int(f["count"]), digest: try hex(f["digest"]))
                XCTAssertTrue(ModerationClasses.rules.isModerationPacket(built), id)
                assertState(id, expect, ModerationClasses.rules.readState(built))
            } else if id.hasPrefix("word-") {
                built = ModerationClasses.rules.wordPacket(chatId: try hex(f["chatId"]), admin: UInt8(int(f["admin"])))
                XCTAssertTrue(ModerationClasses.rules.isFounderPacket(built), id)
                try assertProof(id, expect, ModerationClasses.rules.readProof(built))
            } else if id.hasPrefix("role-ask-") {
                built = ModerationClasses.rules.roleAskPacket(chatId: try hex(f["chatId"]), member: try hex(f["member"]),
                                                              role: UInt8(int(f["role"])), nonce: UInt32(uint(f["nonce"])))
                XCTAssertTrue(ModerationClasses.rules.isFounderPacket(built), id)
                try assertProof(id, expect, ModerationClasses.rules.readProof(built))
            } else if id.hasPrefix("result-") {
                built = ModerationClasses.rules.resultPacket(nonce: UInt32(uint(f["nonce"])), result: UInt8(int(f["result"])))
                XCTAssertTrue(ModerationClasses.rules.isFounderPacket(built), id)
                try assertProof(id, expect, ModerationClasses.rules.readProof(built))
            } else {
                XCTFail("\(id): no such packet")
                continue
            }
            XCTAssertEqual(built.count, int(c["size"]), id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(built), c["hex"] as? String, id)
        }
    }

    func testAPacketIsReadDroppedOrItsEntriesPassedOverByTheirBytes() throws {
        let cases = try part("reads")
        XCTAssertGreaterThanOrEqual(cases.count, 37)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let data = try hex(c["hex"])
            let expect = c["read"] as? [String: Any]
            let reason = c["reason"] as? String
            if id.hasPrefix("entries-") || id.hasPrefix("entry-") {
                let read = ModerationClasses.rules.readEntries(data)
                if let expect = expect {
                    try assertEntries(id, expect, read)
                } else {
                    XCTAssertTrue(read.dropped, id)
                    XCTAssertEqual(read.reason, reason, id)
                    XCTAssertTrue(read.entries.isEmpty, id)
                }
            } else if id.hasPrefix("state-") {
                let read = ModerationClasses.rules.readState(data)
                if let expect = expect {
                    assertState(id, expect, read)
                } else {
                    XCTAssertTrue(read.dropped, id)
                    XCTAssertEqual(read.reason, reason, id)
                    XCTAssertNil(read.digest, id)
                }
            } else {
                let read = ModerationClasses.rules.readProof(data)
                if let expect = expect {
                    try assertProof(id, expect, read)
                } else {
                    XCTAssertTrue(read.dropped, id)
                    XCTAssertEqual(read.reason, reason, id)
                }
            }
            if expect != nil {
                XCTAssertNil(reason, id)
            }
        }
    }

    // MARK: - The entries

    func testAnEntryIsTakenAsRule14SaysInItsOrder() throws {
        let cases = try part("take")
        XCTAssertGreaterThanOrEqual(cases.count, 24)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let store = try self.store(c["held"])
            let before = store.count
            let raw = try hex(c["hex"])
            let out = ModerationClasses.rules.take(senderRole: role(c["senderRole"]), senderKey: c["senderKey"] as? String,
                                                   targetRole: role(c["targetRole"]), data: raw, offset: 0, now: uint(c["now"]),
                                                   store: store)
            XCTAssertEqual(out.outcome, expect["outcome"] as? String, id)
            XCTAssertEqual(out.reason, expect["reason"] as? String, id)
            XCTAssertEqual(out.gone?.hex, expect["gone"] as? String, id)
            XCTAssertEqual(out.taken, out.outcome == kOCTGroupModerationTaken, id)
            if out.taken {
                let taken = try XCTUnwrap(out.entry, id)
                XCTAssertEqual(taken.hex, OCTNewMemberHistory.upperHex(raw), id)
                XCTAssertTrue(store.entries.contains(taken), id)
            } else {
                XCTAssertEqual(store.count, before, id)
            }
        }
    }

    func testEntriesInAnyOrderComeToTheSameHeld() throws {
        let cases = try part("merge")
        XCTAssertGreaterThanOrEqual(cases.count, 7)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let orders = try XCTUnwrap(c["orders"] as? [[String]], id)
            let outcomes = try XCTUnwrap(expect["outcomes"] as? [[String]], id)
            XCTAssertEqual(orders.count, outcomes.count, id)
            for (o, order) in orders.enumerated() where o < outcomes.count {
                let store = ModerationClasses.store.init()
                var got: [String] = []
                for raw in order {
                    got.append(store.offer(try entry(raw)).outcome)
                }
                XCTAssertEqual(got, outcomes[o], "\(id) order \(o)")
                XCTAssertEqual(store.entries.map { $0.hex }, try strings(expect["held"]), "\(id) order \(o)")
                XCTAssertEqual(store.count, int(expect["count"]), "\(id) order \(o)")
                XCTAssertEqual(OCTNewMemberHistory.upperHex(store.digest), expect["digest"] as? String, "\(id) order \(o)")
            }
        }
    }

    func testAWriterSetsAtAfterWhatItHoldsForTheKey() throws {
        let cases = try part("writeAt")
        XCTAssertGreaterThanOrEqual(cases.count, 6)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let kind = try XCTUnwrap(Self.kinds[c["kind"] as? String ?? ""], id)
            let heldAt: UInt64 = c["heldAt"] is NSNumber ? uint(c["heldAt"]) : 0
            XCTAssertEqual(ModerationClasses.rules.writeAt(kind: kind, heldAt: heldAt, now: uint(c["now"])), uint(c["expect"]), id)
        }
    }

    func testTheDigestAndTheCountOfWhatIsHeld() throws {
        let cases = try part("digest")
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let store = try self.store(c["entries"])
            XCTAssertEqual(store.count, int(expect["count"]), id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(store.digest), expect["digest"] as? String, id)
            var preimage = OCTNewMemberHistory.upperHex(kOCTGroupModerationDigestLabel.data(using: .ascii))
            for one in store.entries {
                preimage += one.hex
            }
            XCTAssertEqual(preimage, expect["preimage"] as? String, id)
            XCTAssertEqual(ModerationClasses.rules.digest(store.entries.reversed()), store.digest, id)
        }
    }

    func testPastTheLimitsTheOldestGoesAndOfOneSecondTheGreaterBytes() throws {
        let cases = try part("limits")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let store = ModerationClasses.store.init()
            for spec in try XCTUnwrap(c["fill"] as? [[String: Any]], id) {
                let kind = try XCTUnwrap(OCTGroupModerationKind(rawValue: int(spec["kind"])), id)
                for index in stride(from: 1, through: int(spec["count"]), by: 1) {
                    let at = uint(spec["atFrom"]) &+ uint(spec["atStep"]) &* UInt64(index)
                    let one = kind == .deletion
                        ? ModerationClasses.entry.deletionOfText(key: fillKey(index), at: at, textId: UInt32(index))
                        : ModerationClasses.entry.init(kind: kind, key: fillKey(index), at: at, anchorKind: .none,
                                                       anchor: Data(count: Int(kOCTGroupModerationKeyLength)))
                    XCTAssertTrue(store.offer(one).taken, "\(id) fill \(index)")
                }
            }
            let comes = try strings(c["comes"])
            let steps = try XCTUnwrap(expect["steps"] as? [[String: Any]], id)
            XCTAssertEqual(steps.count, comes.count, id)
            for (i, raw) in comes.enumerated() where i < steps.count {
                let offer = store.offer(try entry(raw))
                XCTAssertEqual(offer.outcome, steps[i]["outcome"] as? String, "\(id) step \(i)")
                XCTAssertEqual(offer.gone?.hex, steps[i]["gone"] as? String, "\(id) step \(i)")
            }
            XCTAssertEqual(store.count, int(expect["count"]), id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(store.digest), expect["digest"] as? String, id)
        }
    }

    // MARK: - What the entries keep out

    func testAPurgeTakesEveryMessageHeldAtTheMomentAndUpToItsTimeLate() throws {
        let cases = try part("purge")
        XCTAssertGreaterThanOrEqual(cases.count, 4)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            var taken: [Int] = []
            for m in try XCTUnwrap(c["messages"] as? [[String: Any]], id) {
                if ModerationClasses.rules.purgeTakes(key: c["key"] as? String ?? "", at: uint(c["at"]), moment: bool(c["moment"]),
                                                      author: m["author"] as? String ?? "", time: uint(m["time"])) {
                    taken.append(int(m["id"]))
                }
            }
            XCTAssertEqual(taken, try XCTUnwrap(c["expect"] as? [Int], id), id)
        }
    }

    func testWhatADeletionAPurgeOrABanKeepsOutLiveByHistoryAndFromAServe() throws {
        let cases = try part("history")
        XCTAssertGreaterThanOrEqual(cases.count, 28)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let m = try XCTUnwrap(c["message"] as? [String: Any], id)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let anchorKind = try XCTUnwrap(OCTGroupModerationAnchorKind(rawValue: int(m["anchorKind"])), id)
            var anchor: Data?
            if m["anchor"] is String {
                anchor = try hex(m["anchor"])
            }
            let held = try store(c["held"])
            let admit = ModerationClasses.rules.admits(store: held, author: m["author"] as? String ?? "",
                                                       anchorKind: anchorKind, anchor: anchor, way: m["way"] as? String ?? "",
                                                       what: m["what"] as? String ?? kOCTGroupModerationWhatMessage,
                                                       time: uint(m["time"]), now: uint(c["now"]))
            XCTAssertEqual(admit.admitted, bool(expect["admitted"]), id)
            XCTAssertEqual(admit.reason, expect["reason"] as? String, id)
        }
    }

    // MARK: - How the entries travel

    func testAManagerThatHoldsAnEntrySendsTheStateToAPeerThatJoins() throws {
        let cases = try part("join")
        XCTAssertGreaterThanOrEqual(cases.count, 7)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            XCTAssertEqual(ModerationClasses.rules.sendsState(ourRole: role(c["ourRole"]), held: int(c["held"]),
                                                              peerRole: role(c["peerRole"])),
                           c["expect"] as? String == "state", id)
        }
    }

    func testAJoinerAsksOneManagerAtATimeAndThreeAtMost() throws {
        let cases = try part("ask")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let asks = ModerationClasses.asks.init()
            asks.joined()
            for state in try XCTUnwrap(c["states"] as? [[String]], id) where state.count == 3 {
                asks.stateCame(peer: state[0], role: role(state[1]), state: state[2])
            }
            let after = c["after"] as? [String: String] ?? [:]
            var current = c["ours"] as? String ?? ""
            var asked: [String] = []
            while let peer = asks.next(current: current) {
                asked.append(peer)
                XCTAssertEqual(asks.waiting, peer, id)
                // One at a time: nothing else while the answer waits.
                XCTAssertNil(asks.next(current: "anything else"), id)
                if let theirs = after[peer] {
                    current = theirs
                }
                asks.ended(peer: peer)
                if asked.count > Int(kOCTGroupModerationAsksPerJoin) {
                    XCTFail("\(id): more asks than one join allows")
                    break
                }
            }
            XCTAssertNil(asks.waiting, id)
            XCTAssertEqual(asked, try strings(c["expect"]), id)
        }
    }

    func testAnAnswerIsEveryEntryHeldInOrder18ToAPacketTheLastWithBit1() throws {
        let cases = try part("answer")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            var held: [OCTGroupModerationEntry] = []
            if c["entries"] != nil {
                held = try strings(c["entries"]).map { try entry($0) }
            } else {
                for index in stride(from: 1, through: int(c["held"]), by: 1) {
                    held.append(ModerationClasses.entry.ban(key: fillKey(index), at: 1_766_361_600 - UInt64(index)))
                }
            }
            XCTAssertEqual(held.count, int(c["held"]), id)
            let packets = ModerationClasses.rules.answerPackets(held)
            // In the order of the bytes, whatever order the entries are given in.
            XCTAssertEqual(ModerationClasses.rules.answerPackets(held.reversed()), packets, id)
            let expect = try XCTUnwrap(c["expect"] as? [[String: Any]], id)
            XCTAssertEqual(packets.count, expect.count, id)
            let hexes = c["hex"] as? [String]
            var sent: [OCTGroupModerationEntry] = []
            for (i, packet) in packets.enumerated() where i < expect.count {
                let read = ModerationClasses.rules.readEntries(packet)
                XCTAssertFalse(read.dropped, "\(id) #\(i)")
                XCTAssertEqual(read.entries.count, int(expect[i]["n"]), "\(id) #\(i)")
                XCTAssertEqual(packet.count > 8 ? Int(packet[8]) : -1, int(expect[i]["flags"]), "\(id) #\(i)")
                sent += read.entries.compactMap { $0.entry }
                if let hexes = hexes, i < hexes.count {
                    XCTAssertEqual(OCTNewMemberHistory.upperHex(packet), hexes[i], "\(id) #\(i)")
                }
            }
            XCTAssertEqual(sent, held.sorted { $0.compare($1) == .orderedAscending }, id)
        }
    }

    func testAsksAreAnsweredWithinTheirRatesAndOnlyAnAnsweredAskCounts() throws {
        let cases = try part("rate")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let pace = ModerationClasses.answerPace.init(communityFounder: bool(c["communityFounder"]))
            var got: [Bool] = []
            for ask in try XCTUnwrap(c["asks"] as? [[Any]], id) where ask.count == 3 {
                got.append(pace.answer(ourRole: role(c["ourRole"]), peer: ask[0] as? String ?? "",
                                       nowMs: Int64(int(ask[1])) * 1000, same: bool(ask[2])))
            }
            XCTAssertEqual(got, try XCTUnwrap(c["expect"] as? [Bool], id), id)
        }
    }

    func testAManagerSendsABannedPeerItsBanAndRemovesIt() throws {
        let cases = try part("banJoin")
        XCTAssertGreaterThanOrEqual(cases.count, 7)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let out = ModerationClasses.rules.banJoin(ourRole: role(c["ourRole"]), banned: bool(c["banned"]),
                                                      peerRole: role(c["peerRole"]))
            guard let x = c["expect"] as? [String: Any] else {
                XCTAssertNil(out, id)
                continue
            }
            let join = try XCTUnwrap(out, id)
            XCTAssertEqual(join.sends, try strings(x["send"]), id)
            let remove = try XCTUnwrap(x["remove"] as? [String: Any], id)
            XCTAssertEqual(join.afterSeconds, Int64(int(remove["after"])), id)
            XCTAssertEqual(join.jitterSeconds, Int64(int(remove["jitter"])), id)
            XCTAssertEqual(join.removeDelayMs(drawMs: -1), join.afterSeconds * 1000, id)
            XCTAssertEqual(join.removeDelayMs(drawMs: 99_000), (join.afterSeconds + join.jitterSeconds) * 1000, id)
        }
    }

    // MARK: - Our own device

    func testOurDeviceRemovedOrBannedLeavesAndStaysOut() throws {
        let cases = try part("self")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let out = ModerationClasses.rules.selfOutcome(ourKey: bool(c["ourKey"]), kick: c["event"] as? String == "kick",
                                                          senderRole: role(c["senderRole"]), ourRole: role(c["ourRole"]),
                                                          deleted: bool(c["deleted"]))
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            XCTAssertEqual(out.leave, bool(expect["leave"]), id)
            XCTAssertEqual(out.line, expect["line"] as? String, id)
            XCTAssertEqual(out.joinAgain, expect["joinAgain"] as? String, id)
            XCTAssertEqual(out.byItself?.boolValue, (expect["byItself"] as? NSNumber)?.boolValue, id)
            XCTAssertEqual(ModerationClasses.rules.refusesJoin(line: out.line), out.line == kOCTGroupModerationLineBanned, id)
        }
    }

    // MARK: - The screens

    func testTheSheetItsBoxesAndWhatContinueMakes() throws {
        let cases = try part("sheet")
        XCTAssertGreaterThanOrEqual(cases.count, 17)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            var messages: [OCTGroupModerationSheetMessage] = []
            for m in try XCTUnwrap(c["messages"] as? [[String: Any]], id) {
                if m["author"] as? String == "us" {
                    messages.append(ModerationClasses.sheetMessage.ours(named: bool(m["named"])))
                } else {
                    messages.append(ModerationClasses.sheetMessage.init(author: m["author"] as? String, role: role(m["role"]),
                                                                        listed: bool(m["listed"]), named: bool(m["named"]),
                                                                        isPrivate: bool(m["private"])))
                }
            }
            let sheet = ModerationClasses.rules.sheet(connected: bool(c["connected"]), ourRole: role(c["ourRole"]),
                                                      messages: messages)
            if let question = c["expect"] as? String {
                XCTAssertEqual(question, "question", id)
                XCTAssertNil(sheet, id)
                continue
            }
            let x = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let shown = try XCTUnwrap(sheet, id)
            XCTAssertEqual(shown.several, x["title"] as? String == "several", id)
            XCTAssertEqual(shown.boxes, try strings(x["boxes"]), id)
            XCTAssertEqual(shown.deletions, int(x["deletions"]), id)
            XCTAssertEqual(shown.own, int(x["own"]), id)
            XCTAssertEqual(shown.authors, try strings(x["authors"]), id)
        }
    }

    func testTheMemberMenuOffersBanOrUnban() throws {
        let cases = try part("menu")
        XCTAssertGreaterThanOrEqual(cases.count, 12)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            XCTAssertEqual(ModerationClasses.rules.menu(isSelf: bool(c["self"]), banned: bool(c["banned"]),
                                                        connected: bool(c["connected"]), keyKnown: bool(c["keyKnown"]),
                                                        ourRole: role(c["ourRole"]), targetRole: role(c["targetRole"])),
                           c["expect"] as? String, id)
        }
    }

    func testTheRowBannedForAManagerWhileOneIsBanned() throws {
        let cases = try part("banList")
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            XCTAssertEqual(ModerationClasses.rules.banListRow(ourRole: role(c["ourRole"]), banned: int(c["banned"])),
                           c["expect"] is NSNumber ? int(c["expect"]) : 0, id)
        }
    }

    func testTheBanListShowsTheNewestBanFirstAndOfOneSecondTheSmallerKeyFirst() throws {
        let cases = try part("bans")
        XCTAssertGreaterThanOrEqual(cases.count, 2)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            XCTAssertEqual(try store(c["held"]).bans.map { $0.keyHex }, try strings(c["expect"]), id)
        }
    }

    func testTheFoundersItemsWhileItsWordStandsAndWasChecked() throws {
        let cases = try part("word")
        XCTAssertGreaterThanOrEqual(cases.count, 12)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            XCTAssertEqual(ModerationClasses.rules.founderItem(admin: int(c["admin"]) == 1, checked: c["proof"] as? String == "yes",
                                                               ourRole: role(c["ourRole"]), isSelf: bool(c["self"]),
                                                               listed: bool(c["listed"]), targetRole: role(c["targetRole"])),
                           c["expect"] as? String, id)
        }
    }

    // MARK: - What is read back

    private func assertEntries(_ id: String, _ expect: [String: Any], _ read: OCTGroupModerationEntriesRead) throws {
        XCTAssertFalse(read.dropped, id)
        XCTAssertNil(read.reason, id)
        XCTAssertEqual(read.change, bool(expect["change"]), id)
        XCTAssertEqual(read.last, bool(expect["last"]), id)
        let entries = try XCTUnwrap(expect["entries"] as? [[String: Any]], id)
        let reads = Self.elements(of: read.entries)
        XCTAssertEqual(reads.count, entries.count, id)
        for (i, one) in entries.enumerated() where i < reads.count {
            try assertEntryRead("\(id) #\(i)", one, reads[i])
        }
    }

    /// The elements of an array that comes from Objective-C, taken from the NSArray that holds them. In the app's host
    /// Swift's subscript checked each read of a packet against the other copy of its class and stopped the run ("Expected
    /// OCTGroupModerationEntryRead but found OCTGroupModerationEntryRead", 25.12.2026; ModerationClasses); an array made
    /// here is not checked again.
    private static func elements<T: AnyObject>(of array: [T]) -> [T] {
        let raw = array as NSArray
        return (0 ..< raw.count).map { unsafeBitCast(raw.object(at: $0) as AnyObject, to: T.self) }
    }

    private func assertEntryRead(_ id: String, _ expect: [String: Any], _ read: OCTGroupModerationEntryRead) throws {
        if let passedOver = expect["passedOver"] as? String {
            XCTAssertNil(read.entry, id)
            XCTAssertEqual(read.reason, passedOver, id)
            return
        }
        let e = try XCTUnwrap(read.entry, id)
        XCTAssertNil(read.reason, id)
        XCTAssertEqual(e.kind, try XCTUnwrap(Self.kinds[expect["kind"] as? String ?? ""], id), id)
        XCTAssertEqual(e.keyHex, expect["key"] as? String, id)
        XCTAssertEqual(e.at, uint(expect["at"]), id)
        XCTAssertEqual(e.anchorKind.rawValue, int(expect["anchorKind"]), id)
        XCTAssertEqual(e.anchorHex, expect["anchor"] as? String, id)
        XCTAssertEqual(e.bytes.count, Int(kOCTGroupModerationEntryLength), id)
    }

    private func assertState(_ id: String, _ expect: [String: Any], _ read: OCTGroupModerationStateRead) {
        XCTAssertFalse(read.dropped, id)
        XCTAssertNil(read.reason, id)
        let kind = expect["kind"] as? String == "state" ? OCTGroupModerationStateKind.state : OCTGroupModerationStateKind.ask
        XCTAssertEqual(read.kind, kind.rawValue, id)
        XCTAssertEqual(read.count, int(expect["count"]), id)
        XCTAssertEqual(OCTNewMemberHistory.upperHex(read.digest), expect["digest"] as? String, id)
    }

    private func assertProof(_ id: String, _ expect: [String: Any], _ read: OCTGroupModerationProofRead) throws {
        XCTAssertFalse(read.dropped, id)
        XCTAssertNil(read.reason, id)
        switch expect["why"] as? String ?? "" {
        case "word":
            XCTAssertEqual(read.why, OCTGroupModerationWhy.word.rawValue, id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(read.chatId), expect["chatId"] as? String, id)
            XCTAssertEqual(read.admin, int(expect["admin"]), id)
        case "roleAsk":
            XCTAssertEqual(read.why, OCTGroupModerationWhy.roleAsk.rawValue, id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(read.chatId), expect["chatId"] as? String, id)
            XCTAssertEqual(OCTNewMemberHistory.upperHex(read.member), expect["member"] as? String, id)
            XCTAssertEqual(read.role, int(expect["role"]), id)
            XCTAssertEqual(UInt64(read.nonce), uint(expect["nonce"]), id)
        case "result":
            XCTAssertEqual(read.why, OCTGroupModerationWhy.result.rawValue, id)
            XCTAssertEqual(UInt64(read.nonce), uint(expect["nonce"]), id)
            XCTAssertEqual(read.value, int(expect["value"]), id)
            XCTAssertEqual(read.result, expect["result"] as? String, id)
        default:
            XCTFail("\(id): no such why")
        }
    }

    // MARK: - Reading the vectors

    private func part(_ name: String) throws -> [[String: Any]] {
        let cases = try XCTUnwrap(try Self.vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(cases.isEmpty, "\(name) has cases")
        return cases
    }

    private func hex(_ value: Any?) throws -> Data {
        let text = value as? String ?? ""
        if text.isEmpty {
            return Data()
        }
        return try XCTUnwrap(OCTNewMemberHistory.data(hex: text), "\(text.prefix(16)) is not hex")
    }

    private func entry(_ raw: String) throws -> OCTGroupModerationEntry {
        let read = ModerationClasses.rules.readEntry(try hex(raw), offset: 0)
        return try XCTUnwrap(read.entry, "\(raw.prefix(16)) is not an entry: \(read.reason ?? "")")
    }

    /// A store that holds these entries, each taken.
    private func store(_ held: Any?) throws -> OCTGroupModerationStore {
        let store = ModerationClasses.store.init()
        guard let held = held, !(held is NSNull) else {
            return store
        }
        for raw in try strings(held) {
            XCTAssertTrue(store.offer(try entry(raw)).taken, raw)
        }
        return store
    }

    /// The key of entry `index` of a fill: the two bytes of the index, big-endian, sixteen times.
    private func fillKey(_ index: Int) -> Data {
        var key = Data(count: Int(kOCTGroupModerationKeyLength))
        for i in stride(from: 0, to: key.count, by: 2) {
            key[i] = UInt8((index >> 8) & 0xFF)
            key[i + 1] = UInt8(index & 0xFF)
        }
        return key
    }

    private func strings(_ value: Any?) throws -> [String] {
        return try XCTUnwrap(value as? [String], "not a list of strings")
    }

    private func role(_ value: Any?) -> Int {
        guard let name = value as? String, let role = Self.roles[name] else {
            return kOCTGroupModerationRoleNone
        }
        return role.rawValue
    }

    /// A number of the vectors as JSON gives it, the top bit of a u64 too (2^64 - 1 does not fit an Int64).
    private func uint(_ value: Any?) -> UInt64 {
        guard let number = value as? NSNumber else {
            return 0
        }
        return UInt64(number.stringValue) ?? number.uint64Value
    }

    private func int(_ value: Any?) -> Int {
        return (value as? NSNumber)?.intValue ?? 0
    }

    private func bool(_ value: Any?) -> Bool {
        return (value as? NSNumber)?.boolValue ?? false
    }

    private static func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/groups/group_moderation_vectors.json")
    }
}
