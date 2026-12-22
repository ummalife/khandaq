// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md section 11): the rules of a group's hidden member list (OCTGroupHiddenList)
 against every case of the shared vectors, read where the repository keeps them (tools/groups/hidden_list_vectors.json),
 never from a copy: the constants, the packet byte by byte and what is read from it, the packets dropped by their bytes,
 the state a member holds after a state packet and the line it adds, the time a setter writes, what goes to a peer that
 joins, when a setter's changes go to the group, and what a member's screens show. As Android's
 GroupHiddenListVectorsTest.
 */
final class GroupHiddenListVectorTests: XCTestCase {
    /// "unknown" (toxcore does not know the role yet) and "left" (no group) are none of the four: -1.
    private static let roles: [String: OCTToxGroupRole] = ["founder": .founder, "moderator": .moderator, "user": .user,
                                                            "observer": .observer]

    // MARK: - The numbers

    func testTheConstantsAreTheContracts() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["rule"] as? String, "docs/GROUP-HIDDEN-LIST.md")
        let c = try XCTUnwrap(vectors["constants"] as? [String: Any])
        let packet = OCTGroupHiddenList.statePacket(flags: 0, setAt: 1, hidden: 0)
        XCTAssertEqual(OCTNewMemberHistory.upperHex(packet.prefix(6)), c["magic"] as? String)
        XCTAssertEqual(Int(packet[6]), int(c["version"]))
        let ids = try XCTUnwrap(c["packets"] as? [String: Any])
        XCTAssertEqual(int(ids["state"]), Int(kOCTGroupHiddenListPacketState))
        XCTAssertEqual(Int(packet[7]), Int(kOCTGroupHiddenListPacketState))
        XCTAssertEqual(int(c["stateSize"]), Int(kOCTGroupHiddenListStateLength))
        XCTAssertEqual(packet.count, Int(kOCTGroupHiddenListStateLength))
        XCTAssertEqual(int(c["flagChange"]), Int(kOCTGroupHiddenListFlagChange))
        XCTAssertEqual(uint(c["clockSlackSeconds"]), kOCTGroupHiddenListClockSlackSeconds)
        XCTAssertEqual(Double(int(c["joinDelaySeconds"])), kOCTGroupHiddenListJoinDelaySeconds)
        XCTAssertEqual(Double(int(c["joinJitterSeconds"])), kOCTGroupHiddenListJoinJitterSeconds)
        XCTAssertEqual(Double(int(c["changeSeconds"])), kOCTGroupHiddenListChangeSeconds)
        // One Community: the runtime leaves out the chat id the history for new members knows, which is the app's.
        XCTAssertEqual(c["communityChatId"] as? String, kOCTNewMemberHistoryCommunityChatIdHex)
        // The second send of rule 14: 5 s at the least, 11 at the most, whatever the draw.
        XCTAssertEqual(OCTGroupHiddenList.secondSendMs(drawMs: -3), 5_000)
        XCTAssertEqual(OCTGroupHiddenList.secondSendMs(drawMs: 3_250), 8_250)
        XCTAssertEqual(OCTGroupHiddenList.secondSendMs(drawMs: 40_000), 11_000)
    }

    // MARK: - The packet

    func testEachPacketIsBuiltByteByByteAndReadBack() throws {
        let cases = try part("packets")
        XCTAssertGreaterThanOrEqual(cases.count, 4)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let fields = try XCTUnwrap(c["fields"] as? [String: Any], id)
            let built = OCTGroupHiddenList.statePacket(flags: UInt8(int(fields["flags"])), setAt: uint(fields["setAt"]),
                                                       hidden: UInt8(int(fields["hidden"])))
            XCTAssertEqual(OCTNewMemberHistory.upperHex(built), c["hex"] as? String, id)
            XCTAssertTrue(OCTGroupHiddenList.isHiddenListPacket(built), id)
            let read = OCTGroupHiddenList.readState(built)
            let expect = try XCTUnwrap(c["read"] as? [String: Any], id)
            let state = try XCTUnwrap(read.state, id)
            XCTAssertNil(read.reason, id)
            XCTAssertEqual(read.change, bool(expect["change"]), id)
            XCTAssertEqual(state.setAt, uint(expect["setAt"]), id)
            XCTAssertEqual(state.hidden, int(expect["hidden"]) == 1, id)
            // The packet a setter sends is the same bytes.
            XCTAssertEqual(OCTGroupHiddenList.statePacket(change: read.change, state: state), built, id)
        }
    }

    func testAPacketIsReadOrDroppedByItsBytes() throws {
        let cases = try part("reads")
        XCTAssertGreaterThanOrEqual(cases.count, 14)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let read = OCTGroupHiddenList.readState(try hex(c["hex"]))
            if let expect = c["read"] as? [String: Any] {
                let state = try XCTUnwrap(read.state, id)
                XCTAssertNil(read.reason, id)
                XCTAssertEqual(read.change, bool(expect["change"]), id)
                XCTAssertEqual(state.setAt, uint(expect["setAt"]), id)
                XCTAssertEqual(state.hidden, int(expect["hidden"]) == 1, id)
            } else {
                XCTAssertNil(read.state, id)
                XCTAssertEqual(read.reason, c["reason"] as? String, id)
            }
        }
    }

    // MARK: - The state

    func testAStateIsTakenFromAFounderOrAModeratorWhenItIsNewer() throws {
        let cases = try part("state")
        XCTAssertGreaterThanOrEqual(cases.count, 20)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let out = OCTGroupHiddenList.takeState(held: state(c["held"]), packet: try hex(c["hex"]),
                                                   senderRole: role(c["role"]), community: bool(c["community"]),
                                                   now: uint(c["now"]))
            XCTAssertEqual(out.outcome, expect["outcome"] as? String, id)
            XCTAssertEqual(out.reason, expect["reason"] as? String, id)
            XCTAssertEqual(out.held, state(expect["held"]), id)
            XCTAssertEqual(out.line, expect["line"] as? String, id)
            XCTAssertEqual(out.taken, out.outcome == "newer", id)
        }
    }

    func testASetterWritesATimeAfterTheOneItHolds() throws {
        let cases = try part("setAt")
        XCTAssertGreaterThanOrEqual(cases.count, 4)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let held = c["heldSetAt"] is NSNumber ? OCTGroupHiddenListState(setAt: uint(c["heldSetAt"]), hidden: true) : nil
            XCTAssertEqual(OCTGroupHiddenList.setAt(held: held, now: uint(c["now"])), uint(c["expect"]), id)
        }
    }

    // MARK: - What travels

    func testAFounderOrAModeratorThatHoldsAStateSendsItToAPeerThatJoins() throws {
        let cases = try part("join")
        XCTAssertGreaterThanOrEqual(cases.count, 7)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let sends = OCTGroupHiddenList.sendsAtJoin(community: bool(c["community"]), ourRole: role(c["ourRole"]),
                                                       held: state(c["held"]))
            XCTAssertEqual(sends ? "nowAndLater" : "nothing", c["expect"] as? String, id)
        }
    }

    func testASettersChangesGoAtMostOnceIn30SecondsTheLastOneAlone() throws {
        let now = uint(try XCTUnwrap(try Self.vectors()["constants"] as? [String: Any])["now"])
        let cases = try part("changes")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            var held: OCTGroupHiddenListState? = c["heldSetAt"] is NSNumber
                ? OCTGroupHiddenListState(setAt: uint(c["heldSetAt"]), hidden: false) : nil
            let pace = OCTGroupHiddenListChangePace()
            var sends: [String] = []
            for one in try XCTUnwrap(c["changes"] as? [[NSNumber]], id) {
                let offset = one[0].int64Value
                let hidden = one[1].intValue == 1
                // What waited goes first, at the end of its 30 s, before a change made after that end.
                let due = pace.dueAtMs()
                if let waited = pace.takeDue(atMs: offset * 1000) {
                    sends.append("\(due / 1000) \(waited.setAt) \(waited.hidden)")
                }
                let changed = OCTGroupHiddenListState(setAt: OCTGroupHiddenList.setAt(held: held, now: now + UInt64(offset)),
                                                      hidden: hidden)
                held = changed
                if pace.change(atMs: offset * 1000, state: changed) {
                    sends.append("\(offset) \(changed.setAt) \(changed.hidden)")
                }
            }
            let due = pace.dueAtMs()
            if let last = pace.takeDue(atMs: Int64.max) {
                sends.append("\(due / 1000) \(last.setAt) \(last.hidden)")
            }
            XCTAssertEqual(pace.dueAtMs(), -1, id)
            let expect = try XCTUnwrap(c["expect"] as? [[String: Any]], id).map {
                "\(int($0["at"])) \(uint($0["setAt"])) \(int($0["hidden"]) == 1)"
            }
            XCTAssertEqual(sends, expect, id)
        }
    }

    // MARK: - What is shown

    func testAnOrdinaryMemberSeesTheFounderTheModeratorsAndThemselves() throws {
        let cases = try part("view")
        XCTAssertGreaterThanOrEqual(cases.count, 15)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let rows = try XCTUnwrap(c["rows"] as? [[String: Any]], id).map {
                OCTGroupHiddenListRow(key: $0["key"] as? String ?? "", role: role($0["role"]),
                                      old: $0["part"] as? String == "old")
            }
            let view = OCTGroupHiddenList.view(community: bool(c["community"]), ourRole: role(c["ourRole"]),
                                               held: state(c["held"]), connected: bool(c["connected"]),
                                               you: c["you"] as? String ?? "", rows: rows,
                                               authors: c["authors"] as? [String] ?? [])
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            XCTAssertEqual(view.hidden, bool(expect["hidden"]), id)
            XCTAssertEqual(view.list, expect["list"] as? [String], id)
            XCTAssertEqual(view.oldHeading, bool(expect["oldHeading"]), id)
            XCTAssertEqual(view.othersLine, bool(expect["othersLine"]), id)
            XCTAssertEqual(view.mentions, expect["mentions"] as? [String], id)
            XCTAssertEqual(view.contactsOffer, expect["contactsOffer"] as? [String], id)
            XCTAssertEqual(view.peerLines, bool(expect["peerLines"]), id)
            XCTAssertEqual(view.roleLines, expect["roleLines"] as? [String], id)
            XCTAssertEqual(view.ownLines, bool(expect["ownLines"]), id)
            XCTAssertEqual(view.namedAuthors, expect["namedAuthors"] as? [String], id)
            if let control = expect["control"] as? [String: Any] {
                XCTAssertTrue(view.controlOffered, id)
                XCTAssertEqual(view.controlOn, bool(control["on"]), id)
                XCTAssertEqual(view.controlEnabled, bool(control["enabled"]), id)
            } else {
                XCTAssertFalse(view.controlOffered, id)
            }
            XCTAssertFalse(view.list.isEmpty, id)
        }
    }

    // MARK: - Reading the vectors

    private func part(_ name: String) throws -> [[String: Any]] {
        return try XCTUnwrap(try Self.vectors()[name] as? [[String: Any]], name)
    }

    private func hex(_ value: Any?) throws -> Data {
        let text = value as? String ?? ""
        if text.isEmpty {
            return Data()
        }
        return try XCTUnwrap(OCTNewMemberHistory.data(hex: text), "\(text.prefix(16)) is not hex")
    }

    private func state(_ value: Any?) -> OCTGroupHiddenListState? {
        guard let held = value as? [String: Any] else {
            return nil
        }
        return OCTGroupHiddenListState(setAt: uint(held["setAt"]), hidden: int(held["hidden"]) == 1)
    }

    private func role(_ value: Any?) -> Int {
        guard let name = value as? String, let role = Self.roles[name] else {
            return -1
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
        return try AppearanceCascadeTests.json("tools/groups/hidden_list_vectors.json")
    }
}
