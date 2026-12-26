// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4, 7.6 rule 5, 7.6a and 7.9): the wholes of a group as the groups
 submanager of objcTox makes them, with a profile of the test's own (GroupTestBed) and a stand-in for Tox (MembersTox)
 that names the members of the reference, Amina, Yusuf and Karim (its A, B and C, with their keys), and an observer,
 Teacher. Toxcore hands it the maps (02 6E), the texts, the edits (0x41) and the deletes (0x42) of the members; the
 test reads the rows of the profile and the notices of the wholes the submanager posts on its manager's center.

 A whole is bound as its last part comes, in a write of its own after the row's: each row its first and its place, the
 first the words and the map. It is notified once, and the texts its map took hold their notification until then. The
 runs of the reference play through it as through its receiver (wholeRuns), with the checks of a copy of the live path:
 two parts with the same words are both kept (j12), a copy by its id is dropped (j13), and an edit of a part makes the
 parts messages of their own again (j16), in one write with the edit. A text a map took that its author deleted makes
 no whole and tells of nothing, and the other texts the map took are told of each alone (j25, j26). A part edited while
 its map waits makes no whole, one edited to the same words does (7.6a). The rows of a whole are read by its first
 alone, wherever they were stored: a whole whose later parts were stored before its first, as the history serves the
 newest first, is unbound whole.
 */
final class GroupWholeLiveTests: XCTestCase {
    /// Teacher, an observer of the group.
    private static let teacherPeer: UInt32 = 15
    private static let teacherKey = String(repeating: "E5F6", count: 16)

    /// The beds, the stand-ins for Tox, the data sources (the submanager holds its own weakly) and the submanagers.
    private var kept: [AnyObject] = []
    private var beds: [GroupTestBed] = []
    private var writes: RealmWrites?

    override func tearDown() {
        writes?.remove()
        writes = nil
        kept = []
        for bed in beds {
            bed.remove()
        }
        beds = []
        super.tearDown()
    }

    // MARK: - A whole

    /// A map of Amina and its three parts: each part a map took holds its notification; the last one binds the three
    /// rows in a write of its own after the row's, each its first and its place from 1, the first the words of the
    /// whole and its map, the parts their own words, and they are notified once as one whole, none held after.
    func testAWholeIsBoundInAWriteOfItsOwnAndNotifiedOnce() throws {
        let world = try make()
        try world.learn("A")
        let map = try world.map(["Peace be ", "upon you ", "all"], by: "A")
        world.deliver(map, from: "A")
        try world.text("Peace be ", id: 1, from: "A")
        let first = try XCTUnwrap(world.row(id: 1, by: "A"), "the first part is not in the chat")
        XCTAssertTrue(world.api.groupWholeHolds(first), "a part a map took does not hold its notification")
        try world.text("upon you ", id: 2, from: "A")
        let second = try XCTUnwrap(world.row(id: 2, by: "A"))
        XCTAssertTrue(world.api.groupWholeHolds(second))
        XCTAssertEqual(world.said(), [], "a part was told of before its whole")
        XCTAssertNil(first.groupWholeFirst, "a part was bound before its whole was made")

        let writes = try counting()
        try world.text("all", id: 3, from: "A")
        XCTAssertEqual(writes.count, 2, "the last part and its whole did not go in in a write each")
        let third = try XCTUnwrap(world.row(id: 3, by: "A"))
        XCTAssertEqual(world.said(), ["whole [1, 2, 3]"])
        for (place, row) in [first, second, third].enumerated() {
            XCTAssertEqual(row.groupWholeFirst, first.uniqueIdentifier, "part \(place + 1) is not of the whole")
            XCTAssertEqual(row.groupWholeIndex, place + 1)
            XCTAssertFalse(world.api.groupWholeHolds(row), "part \(place + 1) is held after its whole")
        }
        XCTAssertEqual(first.messageText?.groupWholeWords, "Peace be upon you all")
        XCTAssertEqual(first.messageText?.groupWholeMap, map, "the whole does not keep its map as it came")
        XCTAssertEqual(first.messageText?.text, "Peace be ", "the first part's own words changed")
        XCTAssertNil(second.messageText?.groupWholeWords, "a part after the first keeps the words of the whole")
        XCTAssertNil(third.messageText?.groupWholeMap, "a part after the first keeps the map")
        XCTAssertEqual(third.messageText?.text, "all")
    }

    /// The runs of the reference (wholeRuns) played through the submanager as toxcore hands it each map, text, edit and
    /// delete in its order, the maps signed again for the group of the test by the key the reference signed them with,
    /// the keys of the members each run knows learned in the profile. What the log shows is read off the rows: each
    /// whole at its first part with its words, every other row with its own, a row deleted not at all; what is
    /// notified, off the notices of the wholes and the rows the receive path notifies itself, those no map holds as
    /// they come. The runs whose maps end at their 60 s (j06, j21) are the receiver's with a clock of its own
    /// (GroupWholeReceiveTests); those of a delete of a part of a whole and of the history (j15, h01 to h08) are for
    /// the levels that take those. Every run is played before the test says anything.
    func testTheRunsOfTheReferencePlayThroughTheSubmanager() throws {
        let cases = try LongTextVectors.cases("wholeRuns")
        let notHere = ["j06", "j15", "j21", "h01", "h02", "h03", "h04", "h05", "h06", "h07", "h08"]
        var notPlayed: [String] = []
        var differ: [String] = []
        var how = ""
        for c in cases {
            let name = try LongTextVectors.string(c["name"])
            guard !notHere.contains(name) else {
                notPlayed.append(name)
                continue
            }
            let world = try make()
            for label in try LongTextVectors.strings(c["known"]) {
                try world.learn(label)
            }
            var shownRows: [(label: String, row: String)] = []
            var notified: [String] = []
            for event in try XCTUnwrap(c["events"] as? [[String: Any]], LongTextVectors.name(c)) {
                let at = try LongTextVectors.int(event["at"])
                let label = try LongTextVectors.string(event["from"])
                let before = world.notices.count
                var inHand: OCTMessageAbstract?
                switch try LongTextVectors.string(event["kind"]) {
                    case "map":
                        world.deliver(try world.resigned(try LongTextVectors.data(event["packet"]), by: label),
                                      from: label)
                    case "text":
                        let id = try XCTUnwrap(UInt32(try LongTextVectors.string(event["id"]), radix: 16))
                        let known = Set(shownRows.map { $0.row })
                        try world.text(try LongTextVectors.string(event["words"]), id: id, from: label)
                        if let row = try world.row(id: id, by: label), let unique = row.uniqueIdentifier,
                           !known.contains(unique) {
                            shownRows.append((label: label, row: unique))
                            inHand = row
                        }
                    case "edit":
                        let id = try XCTUnwrap(UInt32(try LongTextVectors.string(event["id"]), radix: 16))
                        world.edit(id, to: try LongTextVectors.string(event["words"]), from: label)
                    case "delete":
                        let id = try XCTUnwrap(UInt32(try LongTextVectors.string(event["id"]), radix: 16))
                        world.delete(id, from: label)
                    default:
                        XCTFail("\(LongTextVectors.name(c)): an event of a later level")
                }
                let said = world.notices[before...]
                for notice in said {
                    notified.append("\(at) \(WholeRunList.of(try notice.rows.map { try world.idText(of: $0) }))")
                }
                if let row = inHand, let unique = row.uniqueIdentifier, !world.api.groupWholeHolds(row),
                   !said.contains(where: { $0.rows.contains(unique) }) {
                    notified.append("\(at) \(WholeRunList.of([try world.idText(of: unique)]))")
                }
            }
            let shown = try world.shown(shownRows)
            var wantShown: [String] = []
            for item in try XCTUnwrap(c["shown"] as? [[String: Any]], LongTextVectors.name(c)) {
                wantShown.append("\(try LongTextVectors.string(item["from"])) "
                                 + "\(WholeRunList.of(try LongTextVectors.strings(item["ids"]))) "
                                 + (try LongTextVectors.string(item["words"])))
            }
            var wantNotified: [String] = []
            for item in try XCTUnwrap(c["notified"] as? [[String: Any]], LongTextVectors.name(c)) {
                wantNotified.append("\(try LongTextVectors.int(item["at"])) "
                                    + WholeRunList.of(try LongTextVectors.strings(item["ids"])))
            }
            if shown != wantShown || notified != wantNotified {
                differ.append(name)
                how += "\n\(LongTextVectors.name(c))\n  shown expected \(wantShown)\n  but was        \(shown)"
                    + "\n  notified expected \(wantNotified)\n  but was           \(notified)"
            }
            world.close()
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(cases.count - notPlayed.count) runs differ: "
                      + differ.joined(separator: " ") + how)
        XCTAssertEqual(notPlayed, notHere, "the runs not played here")
    }

    // MARK: - An edit

    /// An edit of any part of a whole (7.6 rule 5), to the same words too: the rows are messages of their own again,
    /// the first without the words of the whole and its map, and the part edited, in one write; nothing is notified.
    func testAnEditOfAnyPartUnbindsTheWholeAndChangesThePartInOneWrite() throws {
        let edits: [(id: UInt32, words: String)] = [(1, "Peace to "), (2, "upon you "), (3, "everyone")]
        for edit in edits {
            let world = try make()
            try world.learn("A")
            world.deliver(try world.map(["Peace be ", "upon you ", "all"], by: "A"), from: "A")
            try world.text("Peace be ", id: 1, from: "A")
            try world.text("upon you ", id: 2, from: "A")
            try world.text("all", id: 3, from: "A")
            let rows = try [1, 2, 3].map { try XCTUnwrap(world.row(id: $0, by: "A")) }
            XCTAssertEqual(rows.map { $0.groupWholeIndex }, [1, 2, 3], "part \(edit.id): no whole to edit")
            let writes = try counting()

            world.edit(edit.id, to: edit.words, from: "A")
            XCTAssertEqual(writes.count, 1, "part \(edit.id): the whole was not unbound in the write of the edit")
            for (place, row) in rows.enumerated() {
                XCTAssertNil(row.groupWholeFirst, "part \(edit.id): part \(place + 1) is still of the whole")
                XCTAssertEqual(row.groupWholeIndex, 0, "part \(edit.id): part \(place + 1) keeps its place")
            }
            XCTAssertNil(rows[0].messageText?.groupWholeWords, "part \(edit.id): the first keeps the words")
            XCTAssertNil(rows[0].messageText?.groupWholeMap, "part \(edit.id): the first keeps the map")
            let edited = rows[Int(edit.id) - 1]
            XCTAssertEqual(edited.messageText?.text, edit.words, "part \(edit.id) was not edited")
            XCTAssertTrue(edited.edited, "part \(edit.id) is not marked edited")
            XCTAssertEqual(rows.map { $0.messageText?.text ?? "" },
                           ["Peace be ", "upon you ", "all"].enumerated().map { $0.offset + 1 == Int(edit.id)
                               ? edit.words : $0.element },
                           "part \(edit.id): another part changed")
            XCTAssertEqual(world.said(), ["whole [1, 2, 3]"], "part \(edit.id): the edit told of something")
            writes.remove()
            self.writes = nil
            world.close()
        }
    }

    /// 7.6a: a part edited while its map waits makes no whole of the texts as they came: the parts are messages of
    /// their own, those the map held notified then, the one in hand by the receive path; edited to the same words, the
    /// part makes the whole all the same.
    func testAPartEditedWhileItsMapWaitsMakesNoWholeButOneEditedToTheSameWordsDoes() throws {
        let other = try make()
        try other.learn("A")
        other.deliver(try other.map(["Peace be ", "upon you ", "all"], by: "A"), from: "A")
        try other.text("Peace be ", id: 1, from: "A")
        other.edit(1, to: "Peace to ", from: "A")
        try other.text("upon you ", id: 2, from: "A")
        try other.text("all", id: 3, from: "A")
        let rows = try [1, 2, 3].map { try XCTUnwrap(other.row(id: $0, by: "A")) }
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, [0, 0, 0], "a whole was made of words the texts no longer say")
        XCTAssertEqual(other.said(), ["own [1]", "own [2]"], "the texts the map held were not given back each")
        XCTAssertFalse(other.api.groupWholeHolds(rows[2]), "the text in hand is held")
        XCTAssertEqual(rows[0].messageText?.text, "Peace to ")
        other.close()

        let same = try make()
        try same.learn("A")
        same.deliver(try same.map(["Peace be ", "upon you ", "all"], by: "A"), from: "A")
        try same.text("Peace be ", id: 1, from: "A")
        same.edit(1, to: "Peace be ", from: "A")
        try same.text("upon you ", id: 2, from: "A")
        try same.text("all", id: 3, from: "A")
        let bound = try [1, 2, 3].map { try XCTUnwrap(same.row(id: $0, by: "A")) }
        XCTAssertEqual(bound.map { $0.groupWholeIndex }, [1, 2, 3],
                       "an edit to the same words kept the whole from being")
        XCTAssertTrue(bound[0].edited)
        XCTAssertEqual(same.said(), ["whole [1, 2, 3]"])
    }

    // MARK: - Where the rows of a whole are

    /// The rows of a whole are read by its first alone, in the order of their places, wherever they were stored: the
    /// later parts of a whole stored before its first, as the history serves the newest first (docs/NETWORK.md C6),
    /// come in the order of the parts, and an edit of the last unbinds all three.
    func testTheRowsOfAWholeAreReadByItsFirstWhereverTheyWereStored() throws {
        let world = try make()
        let start = Date().timeIntervalSince1970 - 600
        let third = try world.store("all", id: 3, by: "A", at: start)
        let second = try world.store("upon you ", id: 2, by: "A", at: start + 1)
        let first = try world.store("Peace be ", id: 1, by: "A", at: start + 2)
        let chat = world.bed.chat
        let ids = [first, second, third].map { $0.uniqueIdentifier ?? "" }
        XCTAssertTrue(world.bed.realmManager.bindGroupWhole(rows: ids, in: chat, author: try world.key("A"),
                                                            words: "Peace be upon you all", map: Data([0x6E])))
        let read = world.bed.realmManager.groupWholeRows(ofFirst: ids[0], in: chat).map { $0.uniqueIdentifier ?? "" }
        XCTAssertEqual(read, ids, "the rows of the whole are not read by its first in the order of their places")
        XCTAssertEqual(world.bed.realmManager.groupWholeRows(ofFirst: ids[1], in: chat).count, 0,
                       "a part after the first is read as a first")

        world.edit(3, to: "everyone", from: "A")
        for (place, row) in [first, second, third].enumerated() {
            XCTAssertNil(row.groupWholeFirst, "part \(place + 1), stored before the first, is still of the whole")
            XCTAssertEqual(row.groupWholeIndex, 0)
        }
        XCTAssertNil(first.messageText?.groupWholeWords)
        XCTAssertEqual(third.messageText?.text, "everyone")
        XCTAssertEqual(world.bed.realmManager.groupWholeRows(ofFirst: ids[0], in: chat).count, 0)
    }

    /// The mark of a mention of us on a part after the first moves to the first, its author and the moment it came
    /// with it: a whole has one mark. A first that has one of its own keeps it, and the others go.
    func testAMentionOfUsOnALaterPartMovesToTheFirst() throws {
        let world = try make()
        let realmManager = world.bed.realmManager
        let start = Date().timeIntervalSince1970 - 600
        let rows = try ["ab", "cd", "ef", "gh"].enumerated().map {
            try world.store($0.element, id: UInt32($0.offset + 1), by: "A", at: start + Double($0.offset))
        }
        realmManager.addChatBadgeMention(on: rows[1], author: try world.key("A"))
        let came = try XCTUnwrap(world.mentions(of: rows[1]).first).cameDateInterval
        realmManager.addChatBadgeMention(on: rows[2], author: try world.key("A"))
        realmManager.addChatBadgeMention(on: rows[3], author: try world.key("A"))

        XCTAssertTrue(realmManager.bindGroupWhole(rows: [rows[0], rows[1]].map { $0.uniqueIdentifier ?? "" },
                                                  in: world.bed.chat, author: try world.key("A"), words: "abcd",
                                                  map: Data([0x6E])))
        let moved = try world.mentions(of: rows[0])
        XCTAssertEqual(moved.count, 1, "the mark of the second part did not move to the first")
        XCTAssertEqual(moved.first?.actor, try world.key("A").uppercased())
        XCTAssertEqual(moved.first?.cameDateInterval, came, "the mark moved with another moment")
        XCTAssertEqual(moved.first?.chatUniqueIdentifier, world.bed.chat.uniqueIdentifier)
        XCTAssertEqual(try world.mentions(of: rows[1]).count, 0, "the second part keeps a mark")

        XCTAssertTrue(realmManager.bindGroupWhole(rows: [rows[2], rows[3]].map { $0.uniqueIdentifier ?? "" },
                                                  in: world.bed.chat, author: try world.key("A"), words: "efgh",
                                                  map: Data([0x6E])))
        XCTAssertEqual(try world.mentions(of: rows[2]).count, 1, "the first's own mark went")
        XCTAssertEqual(try world.mentions(of: rows[3]).count, 0, "a whole has two marks")
    }

    /// A whole is bound only of two rows or more, each once, each a text of its author in the chat (not a private
    /// message, not a line of the group, not ours) and a part of no whole yet, whose words as they are now are the
    /// whole's; else nothing is written. Their author's key is theirs whatever the case of its letters.
    func testAWholeIsBoundOnlyOfTextsOfItsAuthorThatMakeItsWords() throws {
        let world = try make()
        let realmManager = world.bed.realmManager
        let chat = world.bed.chat
        let amina = try world.key("A")
        let start = Date().timeIntervalSince1970 - 600
        let one = try world.store("ab", id: 1, by: "A", at: start)
        let two = try world.store("cd", id: 2, by: "A", at: start + 1)
        let yusufs = try world.store("cd", id: 3, by: "B", at: start + 2)
        let ours = try world.store("cd", id: 4, by: nil, at: start + 3)
        let privately = try world.store("cd", id: 5, by: "A", at: start + 4)
        let line = try world.store("cd", id: 6, by: "A", at: start + 5)
        try world.write {
            privately.groupPrivateMessage = true
            line.groupSystemMessage = true
        }
        let otherChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: world.bed.group + 1,
                                                                        chatIdHex: String(repeating: "7A", count: 32),
                                                                        groupName: "Other", privacyState: .private))
        let elsewhere = try world.store("cd", id: 7, by: "A", at: start + 6, in: otherChat)
        func id(_ row: OCTMessageAbstract) -> String {
            return row.uniqueIdentifier ?? ""
        }
        let refused: [(rows: [String], words: String, why: String)] = [
            ([id(one)], "ab", "one row"),
            ([id(one), id(one)], "abab", "a row twice"),
            ([id(one), "no-such-row"], "abcd", "a row that is not there"),
            ([id(one), id(yusufs)], "abcd", "a row of another member"),
            ([id(one), id(ours)], "abcd", "a row of ours"),
            ([id(one), id(privately)], "abcd", "a private message"),
            ([id(one), id(line)], "abcd", "a line of the group"),
            ([id(one), id(elsewhere)], "abcd", "a row of another chat"),
            ([id(one), id(two)], "abce", "other words than the texts say now"),
            ([id(two), id(one)], "abcd", "the parts in another order"),
        ]
        let candidates = [one, two, yusufs, ours, privately, line, elsewhere]
        for refusal in refused {
            XCTAssertFalse(realmManager.bindGroupWhole(rows: refusal.rows, in: chat, author: amina,
                                                       words: refusal.words, map: Data([0x6E])),
                           "a whole was bound of \(refusal.why)")
            XCTAssertTrue(candidates.allSatisfy { $0.groupWholeFirst == nil && $0.groupWholeIndex == 0 },
                          "a row was written for a whole of \(refusal.why)")
        }

        XCTAssertTrue(realmManager.bindGroupWhole(rows: [id(one), id(two)], in: chat, author: amina.lowercased(),
                                                  words: "abcd", map: Data([0x6E])),
                      "the author's key in small letters is not theirs")
        let three = try world.store("ef", id: 8, by: "A", at: start + 7)
        XCTAssertFalse(realmManager.bindGroupWhole(rows: [id(two), id(three)], in: chat, author: amina, words: "cdef",
                                                   map: Data([0x6E])), "a part of a whole was bound in another")
        XCTAssertEqual(two.groupWholeFirst, id(one))
        XCTAssertNil(three.groupWholeFirst)
    }

    // MARK: - What is no map of a member's

    /// Texts while no map came cost the live path nothing: none is made. A map of ours that came back and one of an
    /// observer are none: no live path is made for them. A map of Amina makes it, and her next text of the length of
    /// the map's first part is held.
    func testNoLivePathIsMadeForTextsNorForAMapOfOursOrOfAnObserver() throws {
        let world = try make()
        try world.text("Salam", id: 1, from: "A")
        XCTAssertNil(world.groups.value(forKey: "wholeReceive"), "a text with no map made the live path")
        let ourKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group)
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: 0,
                         data: try world.map(["ab", "cd"], by: "A", as: ourKey))
        XCTAssertNil(world.groups.value(forKey: "wholeReceive"), "a map of ours was taken")
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: Self.teacherPeer,
                         data: try world.map(["ab", "cd"], by: "A", as: Self.teacherKey))
        XCTAssertNil(world.groups.value(forKey: "wholeReceive"), "a map of an observer was taken")

        world.deliver(try world.map(["ab", "cd"], by: "A"), from: "A")
        XCTAssertNotNil(world.groups.value(forKey: "wholeReceive"), "a map of a member made no live path")
        try world.text("xy", id: 2, from: "A")
        XCTAssertTrue(world.api.groupWholeHolds(try XCTUnwrap(world.row(id: 2, by: "A"))))
    }

    /// The end of the session (endGroupWholeMapsNow): the text a map took is notified now as a message of its own, and
    /// no map waits after it: the next part is a message of its own too, the receive path's to notify.
    func testTheEndOfTheSessionGivesBackWhatTheMapsTook() throws {
        let world = try make()
        world.deliver(try world.map(["Peace be ", "upon you ", "all"], by: "A"), from: "A")
        try world.text("Peace be ", id: 1, from: "A")
        let first = try XCTUnwrap(world.row(id: 1, by: "A"))
        XCTAssertTrue(world.api.groupWholeHolds(first))

        world.api.endGroupWholeMapsNow()
        XCTAssertEqual(world.said(), ["own [1]"])
        XCTAssertFalse(world.api.groupWholeHolds(first))
        try world.text("upon you ", id: 2, from: "A")
        let second = try XCTUnwrap(world.row(id: 2, by: "A"))
        XCTAssertFalse(world.api.groupWholeHolds(second), "a map waits after the end of the session")
        XCTAssertNil(second.groupWholeFirst)
        XCTAssertEqual(world.said(), ["own [1]"])
    }

    /// The clock of the maps counts milliseconds, and a wait runs its block on the main thread after its delay, not
    /// before.
    func testTheClockAndTheWaitsOfTheSubmanager() throws {
        let world = try make()
        let before = world.groups.wholeNowMs()
        let settled = expectation(description: "the wait ran")
        var ranOnMain = false
        var ran = false
        world.groups.wholeAfter(ms: 100) {
            ranOnMain = Thread.isMainThread
            ran = true
            settled.fulfill()
        }
        XCTAssertFalse(ran, "the block ran before its delay")
        wait(for: [settled], timeout: 10)
        let elapsed = world.groups.wholeNowMs() - before
        XCTAssertTrue(ranOnMain, "the block did not run on the main thread")
        XCTAssertGreaterThanOrEqual(elapsed, 90, "the clock does not count milliseconds")
        XCTAssertLessThan(elapsed, 10_000)
    }

    // MARK: - The bed

    private func make() throws -> World {
        let bed = try GroupTestBed(peerName: "This phone")
        beds.append(bed)
        let members = try GroupWholeLiveTests.members()
        var peers: [MembersTox.Peer] = []
        for label in ["A", "B", "C"] {
            peers.append(MembersTox.Peer(peerId: try XCTUnwrap(WholeCast.peers[label]),
                                         key: try XCTUnwrap(members[label]).key,
                                         name: try XCTUnwrap(WholeCast.names[label]), role: .user, online: true))
        }
        peers.append(MembersTox.Peer(peerId: Self.teacherPeer, key: Self.teacherKey, name: "Teacher", role: .observer,
                                     online: true))
        let tox = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                             peers: peers)
        let source = WholeSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        let world = World(bed: bed, tox: tox, groups: groups, center: source.notificationCenter, members: members)
        kept += [tox, source, groups, world]
        return world
    }

    /// The write transactions of every profile from now on.
    private func counting() throws -> RealmWrites {
        let writes = try XCTUnwrap(RealmWrites(), "no write transaction to count")
        self.writes = writes
        return writes
    }

    /// The members of the reference by their labels: their keys in the group, the seeds of their signing keys and
    /// those keys.
    fileprivate static func members() throws -> [String: WholeMember] {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        var members: [String: WholeMember] = [:]
        for (label, value) in try LongTextVectors.object(group["members"]) {
            let member = try LongTextVectors.object(value)
            members[label] = WholeMember(key: try LongTextVectors.string(member["key"]).uppercased(),
                                         seed: try LongTextVectors.data(member["seed"]),
                                         hsk: try LongTextVectors.data(member["hsk"]))
        }
        return members
    }

    fileprivate static func groupIdOfTheReference() throws -> Data {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        return try LongTextVectors.data(group["groupId"])
    }
}

/// The members of the group the tests name: the reference's A, B and C are Amina, Yusuf and Karim, each at a peer.
private enum WholeCast {
    static let peers: [String: UInt32] = ["A": 9, "B": 11, "C": 13]
    static let names: [String: String] = ["A": "Amina", "B": "Yusuf", "C": "Karim"]
}

/// A member of the reference: their key in the group in capitals, the seed of their signing key and that key.
private struct WholeMember {
    let key: String
    let seed: Data
    let hsk: Data
}

/// A list as the test writes those of the vectors: "[a, b]".
private enum WholeRunList {
    static func of(_ items: [String]) -> String {
        return "[" + items.joined(separator: ", ") + "]"
    }
}

/// A group of the test's own and the groups submanager over it, as toxcore hands it what the members send, and the
/// notices of the wholes it posted, in order.
private final class World {
    let bed: GroupTestBed
    let tox: MembersTox
    let groups: OCTSubmanagerGroupsImpl
    private(set) var notices: [(rows: [String], whole: Bool)] = []
    private let members: [String: WholeMember]
    private let center: NotificationCenter
    private var observer: NSObjectProtocol?

    init(bed: GroupTestBed, tox: MembersTox, groups: OCTSubmanagerGroupsImpl, center: NotificationCenter,
         members: [String: WholeMember]) {
        self.bed = bed
        self.tox = tox
        self.groups = groups
        self.center = center
        self.members = members
        observer = center.addObserver(forName: .octGroupWholeNotice, object: nil, queue: nil) { [weak self] note in
            let rows = note.userInfo?[kOCTGroupWholeNoticeRowsKey] as? [String] ?? []
            let whole = (note.userInfo?[kOCTGroupWholeNoticeWholeKey] as? NSNumber)?.boolValue ?? false
            self?.notices.append((rows: rows, whole: whole))
        }
    }

    deinit {
        close()
    }

    /// The app's copy of the class conforms to the protocol, which the runtime knows by its name.
    var api: OCTSubmanagerGroups {
        return groups as AnyObject as! OCTSubmanagerGroups
    }

    /// The test is done with the group: it hears no more notices.
    func close() {
        if let observer = observer {
            center.removeObserver(observer)
        }
        observer = nil
    }

    func key(_ label: String) throws -> String {
        return try XCTUnwrap(members[label], "no member \(label)").key
    }

    func peer(_ label: String) -> UInt32 {
        return WholeCast.peers[label] ?? 0
    }

    /// The signing key of `label` learned in the profile for this group, as the announce of their key leaves it.
    func learn(_ label: String) throws {
        let member = try XCTUnwrap(members[label], "no member \(label)")
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let record = recordClass.init(hskPub: member.hsk, firstSeenMs: now - 60_000, lastSeenMs: now - 1_000)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let rowKey = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: member.key))
        XCTAssertTrue(bed.realmManager.setNgcValue(try XCTUnwrap(directoryClass.encodeRecord(record)), forKey: rowKey))
    }

    /// The map of these parts as `label` sends it to this group, signed with their key; `author`, the key it names as
    /// its author when another than theirs.
    func map(_ parts: [String], by label: String, as author: String? = nil) throws -> Data {
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: parts.map { Data($0.utf8) }), "parts no map names")
        return try sign(signed, by: label, as: author ?? key(label))
    }

    /// A map of the reference made again for this group: its signed bytes signed by the member whose key the reference
    /// signed them with, as the map of `label`; one no member's key verifies goes as it came.
    func resigned(_ packet: Data, by label: String) throws -> Data {
        guard let read = OCTGroupWholeMap.read(packet), packet.count > 72 else {
            return packet
        }
        let author = try key(label)
        let authorKey = try LongTextVectors.data(author)
        let reference = try GroupWholeLiveTests.groupIdOfTheReference()
        for (signer, member) in members.sorted(by: { $0.key < $1.key })
            where OCTGroupWholeMap.verifies(read, groupId: reference, authorKey: authorKey, signingKey: member.hsk) {
            return try sign(packet.subdata(in: 8 ..< packet.count - 64), by: signer, as: author)
        }
        return packet
    }

    private func sign(_ signedBytes: Data, by label: String, as author: String) throws -> Data {
        let member = try XCTUnwrap(members[label], "no member \(label)")
        let signer = try Curve25519.Signing.PrivateKey(rawRepresentation: member.seed)
        XCTAssertEqual(signer.publicKey.rawRepresentation, member.hsk, "the seed of \(label) is not of their key")
        let groupId = try LongTextVectors.data(try bed.tox.groupChatIdHex(forGroupNumber: bed.group))
        let authorKey = try LongTextVectors.data(author)
        let preimage = try XCTUnwrap(OCTGroupWholeMap.preimage(groupId: groupId, authorKey: authorKey,
                                                               signedBytes: signedBytes))
        return try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signedBytes,
                                                     signature: try signer.signature(for: preimage)))
    }

    /// A packet of `label` to the group, as toxcore hands it over.
    func deliver(_ packet: Data, from label: String) {
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: peer(label), data: packet)
    }

    /// A text of `label` to the group, as toxcore hands it over.
    func text(_ words: String, id: UInt32, from label: String) throws {
        groups.tox(tox, groupMessage: words, type: .normal, groupNumber: bed.group, peerId: peer(label), messageId: id)
    }

    /// An edit (0x41) of `label`'s text `id`, as toxcore hands it over, newer than any before.
    func edit(_ id: UInt32, to words: String, from label: String) {
        let time = UInt32(Date().timeIntervalSince1970) + 1
        func bigEndian(_ value: UInt32) -> [UInt8] {
            return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
        }
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41] + bigEndian(id) + bigEndian(time)
            + Array(words.utf8)
        XCTAssertTrue(groups.handleIncomingGroupEditPacket(withGroupNumber: bed.group, peerId: peer(label),
                                                           data: Data(packet)))
    }

    /// A delete for everyone (0x42) of `label`'s text `id`, as toxcore hands it over: its row goes.
    func delete(_ id: UInt32, from label: String) {
        let time = UInt32(Date().timeIntervalSince1970) + 1
        func bigEndian(_ value: UInt32) -> [UInt8] {
            return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
        }
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x42] + bigEndian(id) + bigEndian(time)
        XCTAssertTrue(groups.handleIncomingGroupDeletePacket(withGroupNumber: bed.group, peerId: peer(label),
                                                             data: Data(packet)))
    }

    /// The text `id` of `label` in the chat.
    func row(id: UInt32, by label: String, in chat: OCTChat? = nil) throws -> OCTMessageAbstract? {
        let found = try XCTUnwrap(bed.realmManager.objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.messageId == %d"
                                   + " AND groupPrivatePeerPubkey ==[c] %@",
                                   (chat ?? bed.chat).uniqueIdentifier, Int32(bitPattern: id), try key(label))))
        return found.count > 0 ? unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self) : nil
    }

    /// The id of the text of a row, as the vectors write it.
    func idText(of row: String) throws -> String {
        let message = try XCTUnwrap(bed.realmManager.objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "uniqueIdentifier == %@", row)))
        guard message.count > 0 else {
            return "no row \(row)"
        }
        let id = unsafeBitCast(message.object(at: 0) as AnyObject, to: OCTMessageAbstract.self).messageText?.messageId
        return String(format: "%08x", UInt32(bitPattern: id ?? 0))
    }

    /// The notices as the tests write them: "whole" or "own", then the ids of their texts in decimal.
    func said() -> [String] {
        return notices.map { notice in
            let ids = notice.rows.map { row -> String in
                guard let text = try? idText(of: row), let id = UInt32(text, radix: 16) else {
                    return row
                }
                return String(id)
            }
            return (notice.whole ? "whole " : "own ") + WholeRunList.of(ids)
        }
    }

    /// What the log shows of the rows, in the order they came: each whole at its first part, its ids in the order of
    /// its places and its words; every other row, its id and its own words.
    func shown(_ rows: [(label: String, row: String)]) throws -> [String] {
        var out: [String] = []
        // A row deleted is no longer there, and the log does not show it.
        var byId: [String: OCTMessageAbstract] = [:]
        for item in rows {
            let found = try XCTUnwrap(bed.realmManager.objects(
                with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
                predicate: NSPredicate(format: "uniqueIdentifier == %@", item.row)))
            if found.count > 0 {
                byId[item.row] = unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
            }
        }
        for item in rows {
            guard let message = byId[item.row] else {
                continue
            }
            guard let first = message.groupWholeFirst else {
                let words = message.messageText?.text ?? ""
                out.append("\(item.label) \(WholeRunList.of([try idText(of: item.row)])) \(words)")
                continue
            }
            guard first == item.row else {
                continue
            }
            let parts = byId.values.filter { $0.groupWholeFirst == first }
                .sorted { $0.groupWholeIndex < $1.groupWholeIndex }
            out.append("\(item.label) \(WholeRunList.of(try parts.map { try idText(of: $0.uniqueIdentifier ?? "") })) "
                       + (message.messageText?.groupWholeWords ?? ""))
        }
        return out
    }

    /// A text of `label` (nil: ours) stored as the live path stores one, dated `date`, in the bed's chat or `chat`.
    func store(_ words: String, id: UInt32, by label: String?, at date: TimeInterval,
               in chat: OCTChat? = nil) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = words
        text.messageId = Int32(bitPattern: id)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = (chat ?? bed.chat).uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        if let label = label {
            message.groupSenderPeerId = Int32(peer(label))
            message.groupPrivatePeerPubkey = try key(label).lowercased()
            text.groupPeerName = try XCTUnwrap(WholeCast.names[label])
        } else {
            text.isDelivered = true
        }
        message.messageText = text
        try write {
            bed.realmManager.realm.add(message)
        }
        return message
    }

    /// Changes in one write of the main thread.
    func write(_ change: () -> Void) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// The marks of a mention of us on `message`.
    func mentions(of message: OCTMessageAbstract) throws -> [OCTChatBadge] {
        let found = try XCTUnwrap(bed.realmManager.objects(
            with: try GroupTestBed.appClass("OCTChatBadge", as: AnyClass.self),
            predicate: NSPredicate(format: "messageUniqueIdentifier == %@ AND kind == %@", message.uniqueIdentifier,
                                   NSNumber(value: OCTChatBadgeKind.mention.rawValue))))
        return (0 ..< found.count).map { unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTChatBadge.self) }
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox and a center
/// the test hears the notices of the wholes on.
private final class WholeSource: NSObject {
    let notificationCenter = NotificationCenter()
    private let tox: MembersTox
    private let realmManager: OCTRealmManager

    init(tox: MembersTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }
}
