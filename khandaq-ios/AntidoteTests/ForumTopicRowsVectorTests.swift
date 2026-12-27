// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 35): the order of the list of a group's topics (ForumTopicRows)
/// against the "rows" vectors of tools/topics/topic_vectors.json, one test a case: General first, then the topics held
/// by their latest message here, else by when they were opened, else last; then the ids of messages that no topic held
/// names, by their latest message; of two at one time the smaller id; 100 rows of topics at most, the topics held of a
/// "fill" made as the reference makes them.
final class ForumTopicRowsVectorTests: XCTestCase {
    private static var cases: [String: [String: Any]]?

    private func vector(_ id: String) throws -> [String: Any] {
        if Self.cases == nil {
            let read = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
            let rows = try XCTUnwrap(read["rows"] as? [[String: Any]], "rows")
            var cases: [String: [String: Any]] = [:]
            for row in rows {
                let id = try XCTUnwrap(row["id"] as? String)
                cases[id] = row
            }
            Self.cases = cases
        }
        return try XCTUnwrap(Self.cases?[id], id)
    }

    /// The id of the topic `index` of a fill, as the reference writes it: the two bytes of the index, big-endian, four
    /// times.
    private func fillId(_ index: Int) -> String {
        return String(repeating: String(format: "%04x", index), count: 4)
    }

    private func run(_ id: String, file: StaticString = #filePath, line: UInt = #line) throws {
        let vector = try self.vector(id)
        var held: [String: UInt64] = [:]
        if let fill = vector["fill"] as? [String: Any] {
            let count = try XCTUnwrap((fill["count"] as? NSNumber)?.intValue)
            let from = try XCTUnwrap((fill["openedFrom"] as? NSNumber)?.uint64Value)
            for index in 1...count {
                held[fillId(index)] = from + UInt64(index)
            }
        }
        for item in vector["held"] as? [[String: Any]] ?? [] {
            // An opening not known (null) is 0, as a topic held keeps it.
            let topic = try XCTUnwrap(item["id"] as? String)
            held[topic] = (item["openedAt"] as? NSNumber)?.uint64Value ?? 0
        }
        var latest: [String: Int64] = [:]
        for message in try XCTUnwrap(vector["messages"] as? [[Any]]) {
            let topic = try XCTUnwrap(message.first as? String)
            let ms = try XCTUnwrap((message.last as? NSNumber)?.int64Value)
            if topic != "general" {
                latest[topic] = max(latest[topic] ?? 0, ms)
            }
        }
        let rows = ["general"] + ForumTopicRows.order(held: held, latest: latest)
        if let expect = vector["expect"] as? [String] {
            XCTAssertEqual(rows, expect, id, file: file, line: line)
        }
        else {
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], id)
            XCTAssertEqual(rows.count, (expect["count"] as? NSNumber)?.intValue, id, file: file, line: line)
            XCTAssertEqual(Array(rows.suffix(3)), try XCTUnwrap(expect["last"] as? [String]), id, file: file, line: line)
        }
    }

    func testTheVectorsHoldNineCases() throws {
        _ = try vector("general-only")
        XCTAssertEqual(Self.cases?.count, 9)
    }

    func testGeneralAlone() throws {
        try run("general-only")
    }

    func testTopicsHeldByTheirLatestMessage() throws {
        try run("held-by-latest")
    }

    func testATopicHeldWithNoMessageGoesByItsOpening() throws {
        try run("held-with-no-message-by-its-opening")
    }

    func testTwoTopicsHeldAtOneTimeTheSmallerIdFirst() throws {
        try run("held-at-one-time-smaller-id")
    }

    func testATopicHeldWithNoTimeAtAllIsLast() throws {
        try run("held-with-no-time-at-all")
    }

    func testIdsNotHeldComeAfterTheTopicsHeld() throws {
        try run("not-held-after-held")
    }

    func testIdsNotHeldByTheirLatestMessageThenTheSmallerId() throws {
        try run("not-held-by-latest-then-id")
    }

    func testIdsNotHeldFillTheRoomTheTopicsHeldLeave() throws {
        try run("room-for-two-of-five")
    }

    func testNoRoomForIdsNotHeldBesideAHundredTopicsHeld() throws {
        try run("no-room-with-a-hundred")
    }
}
