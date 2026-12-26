// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the receiver of the maps (02 6E) and texts of a group,
 OCTGroupWholeReceiver, where the runs of the reference (LongTextVectorsTests, wholeRuns) do not reach, as Android's
 GroupWholeReceiverTest: the 64 maps of a group, the first pushed out by the next of any member; the end of a map at its
 60th second to the millisecond, by the text that comes then and by the timer; one member whatever the case of its key;
 and what the notice of a whole gives the app: its rows as the app named them, its words with the block of its first
 part, and its map as it came. Then what the receive path asks of it: every map ended when the client stops (ends:), and
 when the first map that waits ends, for the timer (firstEnd); the check of a map's signature by its author's key
 (OCTGroupWholeMap admits:); and two of iOS: a whole's words are its bytes as they came, and parts that put together are
 no UTF-8 make none. No key is known to the receivers here, so every map of a good form is taken unchecked (7.3); its
 signature is none.
 */
final class GroupWholeReceiverTests: XCTestCase {
    private static let group = String(repeating: "6e", count: 32)
    /// The block of a topic (docs/DESIGN-group-topics.md 12.2) and its line feed.
    private static let block = "[KQ|t|91afa260d5159acd]\n"

    /// A group keeps 64 maps that wait: 8 of each of 8 members here, the first of them holding its first part. The map
    /// of a ninth member pushes that one out, as it comes, and its part notifies then, a message of its own.
    func testTheMapAfterSixtyFourOfAGroupPushesOutItsFirst() throws {
        let receiver = makeReceiver()
        XCTAssertEqual(said(try map(receiver, member(1), at: 0, "a1", "z")), "[]")
        XCTAssertEqual(said(receiver.text(bytes("a1"), row: "100", from: member(1), at: 1)), "[]",
                       "taken, its notification held")
        var at: Int64 = 2
        for m in 1 ... 8 {
            for k in (m == 1 ? 1 : 0) ..< 8 {
                XCTAssertEqual(said(try map(receiver, member(m), at: at, "m\(m)k\(k)", "z")), "[]",
                               "map \(k) of member \(m)")
                at += 1
            }
        }
        XCTAssertEqual(said(try map(receiver, member(9), at: at, "n9", "z")), "[65 [100]]")
        XCTAssertEqual(said(receiver.text(bytes("z"), row: "101", from: member(1), at: 66)), "[66 [101]]",
                       "the map pushed out takes no more")
    }

    /// A map waits 60 s from when it came: a text that comes at its 60th second to the millisecond finds it ended, its
    /// part notified then and the text a message of its own; a millisecond before, the text is its last part.
    func testAMapEndsAtItsSixtiethSecondToTheMillisecond() throws {
        let late = makeReceiver()
        try map(late, member(1), at: 0, "ab", "cd")
        XCTAssertEqual(said(late.text(bytes("ab"), row: "1", from: member(1), at: 1)), "[]")
        XCTAssertEqual(said(late.text(bytes("cd"), row: "2", from: member(1), at: 60_000)), "[60000 [1], 60000 [2]]")

        let inTime = makeReceiver()
        try map(inTime, member(1), at: 0, "ab", "cd")
        XCTAssertEqual(said(inTime.text(bytes("ab"), row: "1", from: member(1), at: 1)), "[]")
        XCTAssertEqual(said(inTime.text(bytes("cd"), row: "2", from: member(1), at: 59_999)), "[59999 [1, 2] abcd]")
    }

    /// The timer the app sets for each map: a map ends at its 60th second, and its parts notify at that time, also
    /// when the timer comes later; the maps end in the order they came, and an ended map takes no text after.
    func testTheTimerEndsEachMapAtItsSixtiethSecondInTheOrderTheyCame() throws {
        let receiver = makeReceiver()
        try map(receiver, member(1), at: 0, "ab", "cd")
        XCTAssertEqual(said(receiver.text(bytes("ab"), row: "1", from: member(1), at: 5)), "[]")
        try map(receiver, member(2), at: 30_000, "efg", "h")
        XCTAssertEqual(said(receiver.text(bytes("efg"), row: "2", from: member(2), at: 30_001)), "[]")
        XCTAssertEqual(said(receiver.tick(59_999)), "[]")
        XCTAssertEqual(said(receiver.tick(60_000)), "[60000 [1]]")
        XCTAssertEqual(said(receiver.tick(60_001)), "[]")
        XCTAssertEqual(said(receiver.tick(120_000)), "[90000 [2]]")
        XCTAssertEqual(said(receiver.text(bytes("cd"), row: "3", from: member(1), at: 120_001)), "[120001 [3]]")

        let both = makeReceiver()
        try map(both, member(2), at: 0, "ab", "cd")
        try map(both, member(1), at: 10, "efg", "h")
        _ = both.text(bytes("efg"), row: "1", from: member(1), at: 11)
        _ = both.text(bytes("ab"), row: "2", from: member(2), at: 12)
        XCTAssertEqual(said(both.tick(100_000)), "[60000 [2], 60010 [1]]")
    }

    /// A member is its key, whatever the case of its letters: the app has it in capitals, toxcore in small ones.
    func testAMemberIsItsKeyWhateverTheCaseOfItsLetters() throws {
        let receiver = makeReceiver()
        let upper = member(10)
        let lower = upper.lowercased()
        try map(receiver, lower, at: 0, "ab", "cd")
        XCTAssertEqual(said(receiver.text(bytes("ab"), row: "7", from: upper, at: 1)), "[]")
        XCTAssertEqual(said(receiver.text(bytes("cd"), row: "9", from: lower, at: 2)), "[2 [7, 9] abcd]")
    }

    /// The notice of a whole: its rows as the app named them, in the order of its parts; its words, the block of its
    /// first part and its parts put together without theirs; and its map, the bytes the app gave as the map. A text of
    /// its own has a notice of its row alone, with no words and no map.
    func testAWholeGivesItsRowsItsWordsAndItsMapAsItCame() throws {
        let receiver = makeReceiver()
        // Cyrillic, two bytes a letter: each part ends between two letters.
        let one = "\u{041C}\u{0438}\u{0440} "
        let two = "\u{0432}\u{0430}\u{043C}"
        let three = " \u{0432}\u{0441}\u{0435}\u{043C}"
        let packet = try self.packet([bytes(one), bytes(two), bytes(three)])
        XCTAssertEqual(said(receiver.map(packet, from: member(1), at: 0)), "[]")
        XCTAssertEqual(said(receiver.text(bytes(Self.block + one), row: "205", from: member(1), at: 1)), "[]")
        XCTAssertEqual(said(receiver.text(bytes(Self.block + two), row: "101", from: member(1), at: 2)), "[]")
        let whole = GroupWholeNotices.read(receiver.text(bytes(Self.block + three), row: "999", from: member(1), at: 3))
        XCTAssertEqual(whole.count, 1)
        XCTAssertEqual(whole.first?.at, 3)
        XCTAssertEqual(whole.first?.rows, ["205", "101", "999"])
        XCTAssertEqual(whole.first?.words, Self.block + one + two + three)
        XCTAssertEqual(whole.first?.map, packet)

        let own = GroupWholeNotices.read(receiver.text(bytes("ok"), row: "1000", from: member(1), at: 4))
        XCTAssertEqual(own.count, 1)
        XCTAssertEqual(own.first?.at, 4)
        XCTAssertEqual(own.first?.rows, ["1000"])
        XCTAssertNil(own.first?.words)
        XCTAssertNil(own.first?.map)
    }

    /// The client stops: every map ends then, as at its 60 s, the texts each took notifying then, in the order the maps
    /// came; one that took none gives nothing. No map waits after, and a text after it is a message of its own.
    func testWhenTheClientStopsEveryMapEndsAndTheTextsItTookNotifyThen() throws {
        let receiver = makeReceiver()
        try map(receiver, member(1), at: 0, "ab", "cd")
        try map(receiver, member(2), at: 10, "efg", "h")
        try map(receiver, member(1), at: 20, "ij", "kl")
        XCTAssertEqual(said(receiver.text(bytes("ab"), row: "1", from: member(1), at: 30)), "[]")
        XCTAssertEqual(said(receiver.text(bytes("efg"), row: "2", from: member(2), at: 40)), "[]")
        XCTAssertEqual(said(receiver.ends(50)), "[50 [1], 50 [2]]")
        XCTAssertEqual(receiver.firstEnd(), -1, "no map waits after")
        XCTAssertEqual(said(receiver.text(bytes("cd"), row: "3", from: member(1), at: 51)), "[51 [3]]",
                       "a text after it is a message of its own")
        XCTAssertEqual(said(receiver.ends(52)), "[]")
    }

    /// The timer of the app is set for the first map that waits to end: 60 s after the first that came, then after the
    /// next once the first made its whole, and none once no map waits.
    func testTheFirstEndIsWhenTheFirstMapThatWaitsEnds() throws {
        let receiver = makeReceiver()
        XCTAssertEqual(receiver.firstEnd(), -1, "no map")
        try map(receiver, member(1), at: 5, "ab", "cd")
        XCTAssertEqual(receiver.firstEnd(), 60_005)
        try map(receiver, member(2), at: 10, "ef", "gh")
        XCTAssertEqual(receiver.firstEnd(), 60_005, "the first that came ends first")
        XCTAssertEqual(said(receiver.text(bytes("ab"), row: "1", from: member(1), at: 11)), "[]")
        XCTAssertEqual(said(receiver.text(bytes("cd"), row: "2", from: member(1), at: 12)), "[12 [1, 2] abcd]")
        XCTAssertEqual(receiver.firstEnd(), 60_010, "a map that made its whole waits no more")
        XCTAssertEqual(said(receiver.tick(60_010)), "[]", "it took no part")
        XCTAssertEqual(receiver.firstEnd(), -1)
    }

    /// 7.3 rule 2: a map is taken unchecked while its author's history-signing key is not known here, and once it is,
    /// only when that key signed it, for this group and as this member; a key of another length signs nothing.
    func testAMapIsTakenUncheckedWhileItsAuthorsKeyIsNotKnownAndOnlySignedByItOnceItIs() throws {
        let signer = Curve25519.Signing.PrivateKey()
        let groupId = Data(repeating: 0x6E, count: 32)
        let author = Data(repeating: 0x01, count: 32)
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: [bytes("ab"), bytes("cd")]))
        let preimage = try XCTUnwrap(OCTGroupWholeMap.preimage(groupId: groupId, authorKey: author,
                                                               signedBytes: signed))
        let packet = try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed,
                                                           signature: try signer.signature(for: preimage)))
        let map = try XCTUnwrap(OCTGroupWholeMap.read(packet))
        let key = signer.publicKey.rawRepresentation
        let otherKey = Curve25519.Signing.PrivateKey().publicKey.rawRepresentation
        XCTAssertTrue(OCTGroupWholeMap.admits(map, groupId: groupId, authorKey: author, signingKey: nil),
                      "no key known: taken unchecked")
        XCTAssertTrue(OCTGroupWholeMap.admits(map, groupId: groupId, authorKey: author, signingKey: key),
                      "signed with the key known")
        XCTAssertFalse(OCTGroupWholeMap.admits(map, groupId: groupId, authorKey: author, signingKey: otherKey),
                       "another key known: dropped")
        XCTAssertFalse(OCTGroupWholeMap.admits(map, groupId: Data(repeating: 0x6F, count: 32), authorKey: author,
                                               signingKey: key), "signed for another group")
        XCTAssertFalse(OCTGroupWholeMap.admits(map, groupId: groupId, authorKey: Data(repeating: 0x02, count: 32),
                                               signingKey: key), "signed as another member")
        XCTAssertFalse(OCTGroupWholeMap.admits(map, groupId: groupId, authorKey: author, signingKey: Data(count: 31)),
                       "a key of 31 bytes")
    }

    /// The words of a whole are its bytes as they came: a zero width no-break space that opens them stays, as Android's
    /// UTF-8 keeps it; nothing reads it as the mark of an order of bytes.
    func testAWholeKeepsTheZeroWidthNoBreakSpaceItsWordsOpenWith() throws {
        let receiver = makeReceiver()
        try map(receiver, member(1), at: 0, "\u{FEFF}ab", "cd")
        XCTAssertEqual(said(receiver.text(bytes("\u{FEFF}ab"), row: "1", from: member(1), at: 1)), "[]")
        let whole = GroupWholeNotices.read(receiver.text(bytes("cd"), row: "2", from: member(1), at: 2))
        XCTAssertEqual(whole.first?.words.map { Array($0.utf8) }, Array("\u{FEFF}abcd".utf8))
    }

    /// Parts that put together are no UTF-8, which toxcore never gives as words, make no whole: each is a message of
    /// its own, notified as the last comes.
    func testPartsThatPutTogetherAreNoUTF8AreMessagesOfTheirOwn() throws {
        let receiver = makeReceiver()
        let first = Data([0xFF])
        let second = bytes("A")
        XCTAssertEqual(said(receiver.map(try packet([first, second]), from: member(1), at: 0)), "[]")
        XCTAssertEqual(said(receiver.text(first, row: "1", from: member(1), at: 1)), "[]", "taken by its length")
        XCTAssertEqual(said(receiver.text(second, row: "2", from: member(1), at: 2)), "[2 [1], 2 [2]]")
    }

    /// A receiver of the group of the test that knows no member's key.
    private func makeReceiver() -> OCTGroupWholeReceiver {
        return OCTGroupWholeReceiver(groupId: Self.group, signingKey: { _ in nil })
    }

    /// The key of member n, in capitals as the app keeps keys.
    private func member(_ n: Int) -> String {
        return String(repeating: String(format: "%02X", n), count: 32)
    }

    private func bytes(_ text: String) -> Data {
        return Data(text.utf8)
    }

    /// The map of these parts, its signature none: taken unchecked, since no key is known.
    private func packet(_ parts: [Data]) throws -> Data {
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: parts), "parts no map names")
        return try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed, signature: Data(count: 64)))
    }

    @discardableResult
    private func map(_ receiver: OCTGroupWholeReceiver, _ member: String, at: Int64,
                     _ parts: String...) throws -> [OCTGroupWholeNotice] {
        return receiver.map(try packet(parts.map { bytes($0) }), from: member, at: at)
    }

    /// The notices, each its time, its rows and the words of a whole.
    private func said(_ notices: [OCTGroupWholeNotice]) -> String {
        var each: [String] = []
        for notice in GroupWholeNotices.read(notices) {
            var line = "\(notice.at) \(WholeReceiverList.of(notice.rows))"
            if let words = notice.words {
                line += " " + words
            }
            each.append(line)
        }
        return WholeReceiverList.of(each)
    }
}

/// A list as these tests write it: "[a, b]".
private enum WholeReceiverList {
    static func of(_ items: [String]) -> String {
        return "[" + items.joined(separator: ", ") + "]"
    }
}

/// The notices of OCTGroupWholeReceiver, read through NSArray. They can be of the app's copy of OCTGroupWholeNotice
/// (objcTox is in the test bundle as well), which a Swift array of the test's copy does not take: a test read so
/// stops at its first notice ("NSArray element failed to match the Swift Array Element type"). GroupLiveSignatureTests
/// reads its arrays the same way.
enum GroupWholeNotices {
    static func read(_ notices: [OCTGroupWholeNotice]) -> [OCTGroupWholeNotice] {
        let raw = notices as NSArray
        return (0 ..< raw.count).map { unsafeBitCast(raw.object(at: $0) as AnyObject, to: OCTGroupWholeNotice.self) }
    }
}
