// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 46 and 47): what is read in the places of a group with topics,
/// by the floor (the chat's lastReadDateInterval) and the marks of the places read past it.
final class ForumTopicReadsTests: XCTestCase {
    /// A row of the group: its place (nil: General) and its date.
    private struct Row {
        let topic: String?
        let date: TimeInterval
    }

    private let lessons = "0123456789abcdef"
    private let questions = "fedcba9876543210"

    /// The oldest row still unread in any place, for the reads given: what the screen asks the database.
    private func oldestUnread(_ rows: [Row]) -> (ForumTopicReads) -> TimeInterval? {
        return { reads in
            rows.filter { reads.isUnread(topic: $0.topic, date: $0.date) }.map { $0.date }.min()
        }
    }

    /// The unread count of the group as ChatListContent reads it: the rows past the floor that no mark has read.
    private func groupCount(_ rows: [Row], _ reads: ForumTopicReads) -> Int {
        let readByMarks = reads.readByMarks
        return rows.filter { row in
            guard row.date > reads.floor else {
                return false
            }
            var object: [String: Any] = ["dateInterval": NSNumber(value: row.date)]
            if let topic = row.topic {
                object["forumTopic"] = topic
            }
            return !(readByMarks?.evaluate(with: object as NSDictionary) ?? false)
        }.count
    }

    /// The unread counts of the places, as the list of topics shows them, summed.
    private func placesSum(_ rows: [Row], _ reads: ForumTopicReads) -> Int {
        let places = Set(rows.map { ForumTopicReads.key(of: $0.topic) })
        return places.reduce(0) { sum, place in
            let topic: String? = place.isEmpty ? nil : place
            return sum + rows.filter { ForumTopicReads.key(of: $0.topic) == place
                && reads.isUnread(topic: topic, date: $0.date) }.count
        }
    }

    func testAPlaceReadsItsOwnRowsAndAnotherPlaceStaysUnread() {
        let rows = [Row(topic: nil, date: 110), Row(topic: lessons, date: 120)]
        var reads = ForumTopicReads(floor: 100)

        reads.read(topic: lessons, at: 200, oldestUnread: oldestUnread(rows))

        XCTAssertFalse(reads.isUnread(topic: lessons, date: 120))
        XCTAssertTrue(reads.isUnread(topic: nil, date: 110))
        XCTAssertFalse(reads.isUnread(topic: questions, date: 105))
    }

    func testTheFloorRisesToJustBeforeTheOldestRowStillUnread() {
        let rows = [Row(topic: nil, date: 110), Row(topic: lessons, date: 120), Row(topic: questions, date: 130)]
        var reads = ForumTopicReads(floor: 100)

        reads.read(topic: lessons, at: 200, oldestUnread: oldestUnread(rows))

        XCTAssertEqual(reads.floor, TimeInterval(110).nextDown)
        XCTAssertEqual(reads.marks, [lessons: 200])
        XCTAssertTrue(reads.isUnread(topic: nil, date: 110))
    }

    func testReadingTheLastUnreadPlaceLiftsTheFloorToNowAndTheMarksGo() {
        let rows = [Row(topic: nil, date: 110), Row(topic: lessons, date: 120)]
        var reads = ForumTopicReads(floor: 100)

        reads.read(topic: lessons, at: 200, oldestUnread: oldestUnread(rows))
        reads.read(topic: nil, at: 250, oldestUnread: oldestUnread(rows))

        XCTAssertEqual(reads.floor, 250)
        XCTAssertEqual(reads.marks, [:])
        XCTAssertNil(reads.readByMarks)
    }

    func testTheFeedReadsEveryPlace() {
        var reads = ForumTopicReads(floor: 100, marks: [lessons: 200])

        reads.readAll(at: 300)

        XCTAssertEqual(reads.floor, 300)
        XCTAssertEqual(reads.marks, [:])
        XCTAssertFalse(reads.isUnread(topic: questions, date: 290))
        XCTAssertFalse(reads.isUnread(topic: nil, date: 290))
    }

    func testMarksAtOrBelowTheFloorAreNotKept() {
        let reads = ForumTopicReads(floor: 100, marks: [lessons: 90, questions: 150, "": 100])

        XCTAssertEqual(reads.marks, [questions: 150])
    }

    func testTheFloorNeverFalls() {
        var reads = ForumTopicReads(floor: 100)

        reads.read(topic: lessons, at: 200, oldestUnread: { _ in 50 })

        XCTAssertEqual(reads.floor, 100)
        XCTAssertEqual(reads.marks, [lessons: 200])
    }

    func testAMarkReadsOnlyItsOwnPlaceInThePredicate() {
        let reads = ForumTopicReads(floor: 100, marks: [lessons: 200, "": 150])

        let predicate = reads.readByMarks
        func read(_ topic: String?, _ date: TimeInterval) -> Bool {
            var object: [String: Any] = ["dateInterval": NSNumber(value: date)]
            if let topic = topic {
                object["forumTopic"] = topic
            }
            return predicate?.evaluate(with: object as NSDictionary) ?? false
        }

        XCTAssertTrue(read(lessons, 200))
        XCTAssertFalse(read(lessons, 201))
        XCTAssertTrue(read(nil, 150))
        XCTAssertFalse(read(nil, 151))
        XCTAssertFalse(read(questions, 120))
    }

    /// Rule 46: the counts of the places add up to the count of the group's row, after each read.
    func testTheCountsOfThePlacesAddUpToTheCountOfTheGroup() {
        let rows = [
            Row(topic: nil, date: 101), Row(topic: lessons, date: 102), Row(topic: questions, date: 103),
            Row(topic: lessons, date: 104), Row(topic: nil, date: 105), Row(topic: questions, date: 106),
            Row(topic: lessons, date: 210), Row(topic: nil, date: 220), Row(topic: questions, date: 230),
        ]
        var reads = ForumTopicReads(floor: 100)
        XCTAssertEqual(groupCount(rows, reads), 9)
        XCTAssertEqual(placesSum(rows, reads), 9)

        reads.read(topic: questions, at: 200, oldestUnread: oldestUnread(Array(rows.prefix(6))))
        XCTAssertEqual(placesSum(rows, reads), groupCount(rows, reads))
        XCTAssertEqual(groupCount(rows, reads), 7)

        reads.read(topic: lessons, at: 215, oldestUnread: oldestUnread(Array(rows.prefix(7))))
        XCTAssertEqual(placesSum(rows, reads), groupCount(rows, reads))
        XCTAssertEqual(groupCount(rows, reads), 4)

        reads.read(topic: nil, at: 225, oldestUnread: oldestUnread(Array(rows.prefix(8))))
        XCTAssertEqual(placesSum(rows, reads), groupCount(rows, reads))
        XCTAssertEqual(groupCount(rows, reads), 1)

        reads.readAll(at: 300)
        XCTAssertEqual(placesSum(rows, reads), 0)
        XCTAssertEqual(groupCount(rows, reads), 0)
    }

    func testTheStoreKeepsTheMarksOfAChatAndForgetsNone() {
        let defaults = KeyValuesBed()

        ForumTopicReadStore.save([lessons: 200, "": 150], forChat: "chat-1", in: defaults)

        XCTAssertEqual(ForumTopicReadStore.marks(forChat: "chat-1", in: defaults), [lessons: 200, "": 150])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: "chat-2", in: defaults), [:])
        ForumTopicReadStore.save([:], forChat: "chat-1", in: defaults)
        XCTAssertNil(defaults.object(forKey: ForumTopicReadStore.key(forChat: "chat-1")))
    }

    func testADamagedValueGivesNoMarks() {
        let defaults = KeyValuesBed()
        defaults.set("not marks", forKey: ForumTopicReadStore.key(forChat: "chat-1"))
        defaults.set(["": "x", lessons: NSNumber(value: Double.nan)], forKey: ForumTopicReadStore.key(forChat: "chat-2"))

        XCTAssertEqual(ForumTopicReadStore.marks(forChat: "chat-1", in: defaults), [:])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: "chat-2", in: defaults), [:])
    }
}

/// The keys of a profile in memory.
private final class KeyValuesBed: ProfileKeyValues {
    private var values = [String: Any]()

    func object(forKey defaultName: String) -> Any? {
        return values[defaultName]
    }

    func set(_ value: Any?, forKey defaultName: String) {
        values[defaultName] = value
    }

    func removeObject(forKey defaultName: String) {
        values.removeValue(forKey: defaultName)
    }
}
