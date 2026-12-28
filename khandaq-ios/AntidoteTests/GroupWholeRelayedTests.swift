// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the maps of the wholes a member serves with the history
 (OCTGroupWholeRelayed), with an app of the test's own: its clock, the keys it knows and its rows, as the groups
 submanager gives them (GroupWholeLiveTests plays them through it). A map is kept, 64 for a group and each for 60 s,
 until a text of its author is here under each of its ids, whatever the order they come in and whatever comes between.
 It looks for them when it comes and when a row of the history of its author under one of its ids comes, never when a
 live text comes. Then it is done: the texts are a whole when each is free, they open with one block or with none, and
 their lengths and the SHA-256 of them put together are the map's. A map whose author's key is not known here, or
 whose signature does not verify, is dropped. The keys are those of the reference's members
 (tools/long-texts/long_text_vectors.json): A and B are members, C serves the history.
 */
final class GroupWholeRelayedTests: XCTestCase {
    /// The blocks of two topics (docs/DESIGN-group-topics.md 12.2), each with its line feed.
    private static let block = "[KQ|t|91afa260d5159acd]\n"
    private static let otherBlock = "[KQ|t|5d9a2b7c41e08f36]\n"
    private static let otherGroup = String(repeating: "7a", count: 32)

    private var app: RelayedApp!
    private var book: OCTGroupWholeRelayed!
    private var group = ""
    private var members: [String: RelayedMember] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        let reference = try LongTextVectors.object(try LongTextVectors.load()["group"])
        group = try LongTextVectors.string(reference["groupId"]).lowercased()
        for (label, value) in try LongTextVectors.object(reference["members"]) {
            let member = try LongTextVectors.object(value)
            members[label] = RelayedMember(key: try LongTextVectors.string(member["key"]).uppercased(),
                                           seed: try LongTextVectors.data(member["seed"]),
                                           hsk: try LongTextVectors.data(member["hsk"]))
        }
        app = RelayedApp()
        for member in members.values {
            app.known[member.key] = member.hsk
        }
        book = OCTGroupWholeRelayed(platform: app)
    }

    override func tearDown() {
        book = nil
        app = nil
        super.tearDown()
    }

    // MARK: - A whole

    /// A map of the history makes one whole of the texts of its author under its ids, in the order of its ids,
    /// whatever the order they come in, with a text of another member under one of its ids between, whatever the case
    /// of the group's id: the whole's words, and its author's map as it came, without the key and the ids.
    func testAMapOfTheHistoryMakesOneWholeOfItsTextsInTheOrderOfItsIdsWhateverTheOrderTheyCome() throws {
        let map = try self.map(["Peace be ", "upon you ", "all"], by: "A")
        try relay(map, by: "A", ids: [0x11, 0x12, 0x13], in: group.uppercased())
        let third = try history("all", id: 0x13, by: "A")
        let another = try history("upon you ", id: 0x12, by: "B")
        let first = try history("Peace be ", id: 0x11, by: "A")
        XCTAssertEqual(app.binds.count, 0, "a whole before its last part came")
        let second = try history("upon you ", id: 0x12, by: "A")
        XCTAssertEqual(app.binds.count, 1)
        let bound = try XCTUnwrap(app.binds.first)
        XCTAssertEqual(bound.rows, [first, second, third])
        XCTAssertEqual(bound.words, "Peace be upon you all")
        XCTAssertEqual(bound.map, map, "not the author's map as it came")
        XCTAssertEqual(bound.author, try key("A"))
        XCTAssertEqual(bound.group, group)
        XCTAssertNil(app.first[another], "a text of another member was bound")
    }

    /// Texts that came live with no map are one whole once a map of the history of them comes: it looks for its texts
    /// as it comes. Parts that open with the block of one topic are a whole in that topic, its words the block and the
    /// parts put together without theirs; parts that open with the blocks of two topics, or with a block and with
    /// none, are none.
    func testTextsThatCameLiveAreOneWholeWhenAMapOfTheHistoryComesInTheTopicTheyOpenWith() throws {
        let rows = try [Self.block + "Peace be ", Self.block + "upon you ", Self.block + "all"].enumerated().map {
            try live($0.element, id: UInt32($0.offset + 1), by: "A")
        }
        try relay(try map(["Peace be ", "upon you ", "all"], by: "A"), by: "A", ids: [1, 2, 3])
        XCTAssertEqual(app.binds.map { $0.rows }, [rows])
        XCTAssertEqual(app.binds.first?.words, Self.block + "Peace be upon you all")

        let abcd = try map(["ab", "cd"], by: "A")
        let other = [try live(Self.block + "ab", id: 4, by: "A"), try live(Self.otherBlock + "cd", id: 5, by: "A")]
        try relay(abcd, by: "A", ids: [4, 5])
        let none = [try live(Self.block + "ab", id: 6, by: "A"), try live("cd", id: 7, by: "A")]
        try relay(abcd, by: "A", ids: [6, 7])
        XCTAssertEqual(app.binds.count, 1, "parts of two topics or of a topic and none were bound")
        XCTAssertTrue((other + none).allSatisfy { app.first[$0] == nil })
    }

    /// A map of the history looks for its texts when it comes and when a row of the history of its author under one
    /// of its ids comes, whatever the case of the key and the id it says. A live text that comes after the map does
    /// not make it look, nor does a row of the history of another member under one of its ids, or of its author under
    /// another id.
    func testARowOfTheHistoryMakesAMapLookForItsTextsALiveTextDoesNot() throws {
        try relay(try map(["Peace be ", "upon you ", "all"], by: "A"), by: "A", ids: [0x1A, 0x1B, 0x1C])
        let rows = [try live("Peace be ", id: 0x1A, by: "A"), try live("upon you ", id: 0x1B, by: "A"),
                    try live("all", id: 0x1C, by: "A")]
        _ = try history("x", id: 0x1A, by: "B")
        _ = try history("y", id: 0x1D, by: "A")
        XCTAssertEqual(app.binds.count, 0, "a live text or another row of the history made the map look")
        book.history(author: try key("A").lowercased(), messageId: "0000001A", groupId: group.uppercased())
        XCTAssertEqual(app.binds.map { $0.rows }, [rows])
    }

    /// A group keeps 64 maps of the history, a new one pushing out the one that came first; a map of another group is
    /// that group's, and kept on.
    func testAGroupKeeps64MapsOfTheHistoryANewOnePushingOutTheOneThatCameFirst() throws {
        try relay(try map(["ab", "cd"], by: "A", in: Self.otherGroup), by: "A", ids: [0x7001, 0x7002],
                  in: Self.otherGroup)
        let map = try self.map(["ab", "cd"], by: "A")
        for k in UInt32(0) ... 64 {
            try relay(map, by: "A", ids: [0x100 + 2 * k, 0x101 + 2 * k])
        }
        let gone = [try history("ab", id: 0x100, by: "A"), try history("cd", id: 0x101, by: "A")]
        XCTAssertEqual(app.binds.count, 0, "the map that came first was kept")
        let second = [try history("ab", id: 0x102, by: "A"), try history("cd", id: 0x103, by: "A")]
        let last = [try history("ab", id: 0x180, by: "A"), try history("cd", id: 0x181, by: "A")]
        let other = [try history("ab", id: 0x7001, by: "A", in: Self.otherGroup),
                     try history("cd", id: 0x7002, by: "A", in: Self.otherGroup)]
        XCTAssertEqual(app.binds.map { $0.rows }, [second, last, other])
        XCTAssertTrue(gone.allSatisfy { app.first[$0] == nil })
    }

    /// A map of the history waits 60 s from when it came: a text under its last id after 59 999 ms makes the whole,
    /// one after 60 000 ms none.
    func testAMapOfTheHistoryWaits60SecondsForItsTexts() throws {
        let start = app.now
        try relay(try map(["ab", "cd"], by: "A"), by: "A", ids: [1, 2])
        try relay(try map(["ef", "gh"], by: "A"), by: "A", ids: [3, 4])
        app.now = start + 1
        let first = try history("ab", id: 1, by: "A")
        let third = try history("ef", id: 3, by: "A")
        app.now = start + Int64(kOCTGroupWholeReceiverMapWaitMs) - 1
        let second = try history("cd", id: 2, by: "A")
        XCTAssertEqual(app.binds.map { $0.rows }, [[first, second]])
        app.now = start + Int64(kOCTGroupWholeReceiverMapWaitMs)
        let fourth = try history("gh", id: 4, by: "A")
        XCTAssertEqual(app.binds.count, 1, "a map past its 60 s made a whole")
        XCTAssertNil(app.first[third])
        XCTAssertNil(app.first[fourth])
    }

    // MARK: - No whole

    /// A text a map of the group that waits took (7.4) is no part of a whole of the history: the map of the history
    /// that finds it is done, and makes no whole when that text is free again.
    func testATextAMapOfTheGroupThatWaitsTookIsNoPartAndTheMapOfTheHistoryIsDone() throws {
        let first = try live("Peace be ", id: 1, by: "A")
        app.held.insert(first)
        try relay(try map(["Peace be ", "upon you ", "all"], by: "A"), by: "A", ids: [1, 2, 3])
        _ = try history("upon you ", id: 2, by: "A")
        _ = try history("all", id: 3, by: "A")
        XCTAssertEqual(app.binds.count, 0, "a text a map of the group took was bound")
        app.held.remove(first)
        book.history(author: try key("A"), messageId: "00000001", groupId: group)
        XCTAssertEqual(app.binds.count, 0, "the map of the history waited on after it found its texts")
    }

    /// Texts whose lengths are not the map's make no whole though put together they are its words, nor texts of its
    /// lengths whose SHA-256 put together is not its; texts of a whole already make no other.
    func testTextsCutElsewhereOfOtherWordsOrOfAWholeAlreadyMakeNoWhole() throws {
        let map = try self.map(["Peace be ", "upon you ", "all"], by: "A")
        try relay(map, by: "A", ids: [1, 2, 3])
        _ = try history("Peace be u", id: 1, by: "A")
        _ = try history("pon you ", id: 2, by: "A")
        _ = try history("all", id: 3, by: "A")
        try relay(map, by: "A", ids: [4, 5, 6])
        _ = try history("Peace be ", id: 4, by: "A")
        _ = try history("upon You ", id: 5, by: "A")
        _ = try history("all", id: 6, by: "A")
        XCTAssertEqual(app.binds.count, 0, "texts cut elsewhere or of other words were bound")

        let ab = try live("ab", id: 7, by: "A")
        let cd = try live("cd", id: 8, by: "A")
        app.first[ab] = ab
        app.first[cd] = ab
        _ = try live("ef", id: 9, by: "A")
        try relay(try self.map(["cd", "ef"], by: "A"), by: "A", ids: [8, 9])
        XCTAssertEqual(app.binds.count, 0, "a part of a whole was bound in another")
    }

    /// A map is dropped when the key its author announced is not known here, when its signature is another key's, and
    /// when it is signed for another group: who served it says nothing of who wrote it. A packet that is no map of the
    /// history is dropped too.
    func testAMapOfTheHistoryIsDroppedUnlessItsAuthorsKnownKeyVerifiesIt() throws {
        let rows = [try live("ab", id: 1, by: "A"), try live("cd", id: 2, by: "A")]
        app.known[try key("A")] = nil
        try relay(try map(["ab", "cd"], by: "A"), by: "A", ids: [1, 2])
        app.known[try key("A")] = try XCTUnwrap(members["A"]).hsk
        book.history(author: try key("A"), messageId: "00000002", groupId: group)
        XCTAssertEqual(app.binds.count, 0, "a map of an author whose key is not known here was kept")

        try relay(try map(["ab", "cd"], by: "B", as: try key("A")), by: "A", ids: [1, 2])
        try relay(try map(["ab", "cd"], by: "A", in: Self.otherGroup), by: "A", ids: [1, 2])
        let packet = try XCTUnwrap(OCTGroupWholeRelayed.packet(map: try map(["ab", "cd"], by: "A"),
                                                               author: try key("A"), ids: ["00000001", "00000002"]))
        book.relayed(packet.dropLast(), groupId: group)
        XCTAssertEqual(app.binds.count, 0, "a map no known key of its author verifies was kept")

        book.relayed(packet, groupId: group)
        XCTAssertEqual(app.binds.map { $0.rows }, [rows])
    }

    /// A row of the history, as its packet (01 02) says it: its author's key at 12 and its message id at 8, which a
    /// map names in small letters. A packet too short for both says nothing, and so does a packet of another kind.
    func testARowOfTheHistoryIsReadAtTheOffsetsOfItsPacket() throws {
        try relay(try map(["ab", "cd"], by: "A"), by: "A", ids: [0x0A0B_0C0D, 0x0E0F_1011])
        let rows = [try live("ab", id: 0x0A0B_0C0D, by: "A"), try live("cd", id: 0x0E0F_1011, by: "A")]
        let packet = try row("cd", id: 0x0E0F_1011, by: "A")
        XCTAssertTrue(OCTGroupWholeRelayed.isHistoryRow(packet))
        book.historyRow(packet.prefix(8 + 4 + 32 - 1), groupId: group)
        var file = packet
        file[7] = 0x03
        XCTAssertFalse(OCTGroupWholeRelayed.isHistoryRow(file))
        book.historyRow(file, groupId: group)
        XCTAssertEqual(app.binds.count, 0, "a packet too short or of another kind made the map look")
        book.historyRow(packet, groupId: group)
        XCTAssertEqual(app.binds.map { $0.rows }, [rows])
    }

    /// The end of the session drops every map: a row of the history after it makes none look.
    func testTheEndOfTheSessionDropsEveryMap() throws {
        try relay(try map(["ab", "cd"], by: "A"), by: "A", ids: [1, 2])
        _ = try history("ab", id: 1, by: "A")
        book.ends()
        _ = try history("cd", id: 2, by: "A")
        XCTAssertEqual(app.binds.count, 0, "a map was kept after the end of the session")
    }

    // MARK: - The bed

    private func key(_ label: String) throws -> String {
        return try XCTUnwrap(members[label], "no member \(label)").key
    }

    /// The map of these parts by `label` to the group (`group`, the reference's by default), signed with their key;
    /// `author`, the key it names as its author when another than theirs.
    private func map(_ parts: [String], by label: String, as author: String? = nil,
                     in group: String? = nil) throws -> Data {
        let member = try XCTUnwrap(members[label], "no member \(label)")
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: parts.map { Data($0.utf8) }), "parts no map names")
        let groupId = try LongTextVectors.data(group ?? self.group)
        let authorKey = try LongTextVectors.data(author ?? member.key)
        let preimage = try XCTUnwrap(OCTGroupWholeMap.preimage(groupId: groupId, authorKey: authorKey,
                                                               signedBytes: signed))
        let signature = try Curve25519.Signing.PrivateKey(rawRepresentation: member.seed).signature(for: preimage)
        return try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed, signature: signature))
    }

    /// The map of the history of `map` by `label` under these ids, as a member serves it to the group.
    private func relay(_ map: Data, by label: String, ids: [UInt32], in group: String? = nil) throws {
        let packet = try XCTUnwrap(OCTGroupWholeRelayed.packet(map: map, author: try key(label),
                                                               ids: ids.map { String(format: "%08x", $0) }))
        book.relayed(packet, groupId: group ?? self.group)
    }

    /// A text of `label` that came live: a row here, and nothing for the maps of the history.
    private func live(_ words: String, id: UInt32, by label: String, in group: String? = nil) throws -> String {
        return app.add(words, id: String(format: "%08x", id), author: try key(label), group: group ?? self.group)
    }

    /// A row of the history of `label`: stored, then handed to the maps of the history as the receive path hands it.
    private func history(_ words: String, id: UInt32, by label: String, in group: String? = nil) throws -> String {
        let row = try live(words, id: id, by: label, in: group)
        book.historyRow(try self.row(words, id: id, by: label), groupId: group ?? self.group)
        return row
    }

    /// The packet 01 02 of a row of the history: the id at 8, the author's key at 12, the time, the name, the words.
    private func row(_ words: String, id: UInt32, by label: String) throws -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += [UInt8(id >> 24 & 0xFF), UInt8(id >> 16 & 0xFF), UInt8(id >> 8 & 0xFF), UInt8(id & 0xFF)]
        bytes += [UInt8](try LongTextVectors.data(try key(label)))
        bytes += [0x6A, 0x00, 0x00, 0x00]
        bytes += [UInt8](repeating: 0, count: 25)
        bytes += Array(words.utf8)
        return Data(bytes)
    }
}

/// A member of the reference: their key in the group in capitals, the seed of their signing key and that key.
private struct RelayedMember {
    let key: String
    let seed: Data
    let hsk: Data
}

/// The app of the maps of the history: a clock of its own, the keys it knows, and rows of texts, each its group, its
/// author, its id and its words, in the order they came; the wholes bound of them.
private final class RelayedApp: NSObject, OCTGroupWholeRelayedPlatform {
    struct Text {
        let group: String
        let author: String
        let id: String
        let words: String
    }

    var now: Int64 = 5_000_000
    var known: [String: Data] = [:]
    /// The rows taken by a map of the group that waits.
    var held: Set<String> = []
    /// The first row of the whole of each row of one.
    var first: [String: String] = [:]
    private(set) var binds: [(rows: [String], group: String, author: String, words: String, map: Data)] = []
    private var order: [String] = []
    private var texts: [String: Text] = [:]

    func add(_ words: String, id: String, author: String, group: String) -> String {
        let row = "row \(order.count + 1)"
        order.append(row)
        texts[row] = Text(group: group.lowercased(), author: author.uppercased(), id: id.lowercased(), words: words)
        return row
    }

    func wholeNowMs() -> Int64 {
        return now
    }

    func wholeSigningKey(member: String, groupId: String) -> Data? {
        return known[member.uppercased()]
    }

    func wholeText(author: String, messageId: String, groupId: String) -> OCTGroupWholeRelayedRow? {
        for row in order {
            guard let text = texts[row], text.group == groupId.lowercased(), text.author == author.uppercased(),
                  text.id == messageId.lowercased() else {
                continue
            }
            return OCTGroupWholeRelayedRow(row: row, words: Data(text.words.utf8),
                                           free: first[row] == nil && !held.contains(row))
        }
        return nil
    }

    func wholeBind(rows: [String], groupId: String, author: String, words: String, map: Data) -> Bool {
        binds.append((rows: rows, group: groupId, author: author, words: words, map: map))
        for row in rows {
            first[row] = rows.first
        }
        return true
    }
}
