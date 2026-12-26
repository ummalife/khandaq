// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the live path of the wholes of a group (OCTGroupWholeReceive),
 between the callbacks of toxcore and the receiver of each group, as Android's GroupWholeReceiveTest holds its twin. The
 app around it is the test's own (WholeApp): a clock and a timer turned by hand, the rows it keeps, the keys it learned,
 and what it is asked to bind and to notify, in order. A whole binds its rows and notifies once; a text a map gives back
 notifies then, but for the one the receive path has in hand; a row gone notifies nothing, and a whole that does not
 bind gives its texts back. One timer ends the maps at their 60 s, the end of the session all of them.

 And what the live path asks of the receiver beyond -4: whether a text would be taken now (takes), which the receive
 path asks before its checks of a copy by the words alone, and the words of texts as they are now (words(ofTexts:)),
 which the profile holds against a notice's before it binds (7.6a).
 */
final class GroupWholeReceiveTests: XCTestCase {
    /// The chat id of the group, in small letters, as the live path keys its groups, and another group's.
    private static let group = String(repeating: "6e", count: 32)
    private static let otherGroup = String(repeating: "6f", count: 32)
    /// The keys of the members, in capitals as the app keeps keys.
    private static let amina = String(repeating: "A1", count: 32)
    private static let yusuf = String(repeating: "C3", count: 32)
    /// The block of a topic (docs/DESIGN-group-topics.md 12.2) and its line feed.
    private static let block = "[KQ|t|91afa260d5159acd]\n"

    // MARK: - A whole

    /// The parts of a whole, each held as it comes: the last binds the rows, in the order of the parts, as one whole of
    /// their author with its words and its map, and they notify once, the row in hand among them; none is held after.
    func testAWholeBindsItsRowsAndNotifiesOnceAsItsLastPartComes() throws {
        let (app, receive) = make()
        let packet = try map(["Peace be ", "upon you ", "all"])
        receive.map(packet, groupId: Self.group, from: Self.amina)
        receive.text("Peace be ", row: "r1", groupId: Self.group, from: Self.amina)
        XCTAssertTrue(receive.holds("r1"), "a part a map took does not hold its notification")
        receive.text("upon you ", row: "r2", groupId: Self.group, from: Self.amina)
        XCTAssertTrue(receive.holds("r2"))
        XCTAssertEqual(app.said, [], "a part told of before its whole")

        receive.text("all", row: "r3", groupId: Self.group, from: Self.amina)
        XCTAssertEqual(app.said, ["bind [r1, r2, r3] by Amina: Peace be upon you all", "whole [r1, r2, r3]"])
        XCTAssertEqual(app.bound?.map, packet, "the whole is not bound with its map as it came")
        XCTAssertEqual(app.bound?.groupId, Self.group)
        for row in ["r1", "r2", "r3"] {
            XCTAssertFalse(receive.holds(row), "\(row) is held after its whole")
        }
    }

    /// A group is its chat id whatever the case of its letters, and a member their key: the map and the texts reach
    /// the same receiver.
    func testAGroupIsItsChatIdAndAMemberTheirKeyWhateverTheCaseOfTheirLetters() throws {
        let (app, receive) = make()
        receive.map(try map(["ab", "cd"]), groupId: Self.group.uppercased(), from: Self.amina.lowercased())
        receive.text("ab", row: "r1", groupId: Self.group, from: Self.amina)
        receive.text("cd", row: "r2", groupId: Self.group.uppercased(), from: Self.amina.lowercased())
        XCTAssertEqual(app.said, ["bind [r1, r2] by Amina: abcd", "whole [r1, r2]"])
    }

    // MARK: - Texts of their own

    /// While no map of the group waits a text is the receive path's to notify, and nothing holds it; so is a text of
    /// another member while a map of Amina waits, given back at once.
    func testATextNoMapTakesIsTheReceivePathsToNotify() throws {
        let (app, receive) = make()
        receive.text("Salam", row: "r1", groupId: Self.group, from: Self.amina)
        XCTAssertFalse(receive.holds("r1"))
        receive.map(try map(["ab", "cd"]), groupId: Self.group, from: Self.amina)
        receive.text("ab", row: "r2", groupId: Self.group, from: Self.yusuf)
        XCTAssertFalse(receive.holds("r2"), "a text of another member is held")
        XCTAssertEqual(app.said, [], "a text the receive path has in hand is told of twice")
        receive.text("ab", row: "r3", groupId: Self.group, from: Self.amina)
        XCTAssertTrue(receive.holds("r3"), "the map of Amina waits no more")
    }

    /// A text of Amina that is not the next part ends her map that took one: the text it took notifies then, as it
    /// would have when it came; the text in hand, a message of its own, is the receive path's.
    func testATextAMapGivesBackNotifiesThenButTheOneInHand() throws {
        let (app, receive) = make()
        receive.map(try map(["abc", "de"]), groupId: Self.group, from: Self.amina)
        receive.text("abc", row: "r1", groupId: Self.group, from: Self.amina)
        receive.text("xyz", row: "r2", groupId: Self.group, from: Self.amina)
        XCTAssertEqual(app.said, ["own [r1]"])
        XCTAssertFalse(receive.holds("r1"))
        XCTAssertFalse(receive.holds("r2"))
    }

    /// A whole the profile does not bind (a row gone, edited while its map waited, or not of its author) is none: its
    /// texts notify each as a message of its own, the one in hand excepted; one gone notifies nothing.
    func testAWholeThatDoesNotBindGivesItsTextsBackAndARowGoneNotifiesNothing() throws {
        let (app, receive) = make()
        app.refuses = true
        receive.map(try map(["ab", "cd", "ef"]), groupId: Self.group, from: Self.amina)
        receive.text("ab", row: "r1", groupId: Self.group, from: Self.amina)
        receive.text("cd", row: "r2", groupId: Self.group, from: Self.amina)
        app.gone.insert("r2")
        receive.text("ef", row: "r3", groupId: Self.group, from: Self.amina)
        XCTAssertEqual(app.said, ["bind [r1, r2, r3] by Amina: abcdef", "own [r1]"])
        XCTAssertFalse(receive.holds("r1"))
        XCTAssertFalse(receive.holds("r2"))
    }

    // MARK: - The timer and the end of the session

    /// One timer at a time, set for the first map to end: at its 60 s the texts it took notify, and the timer is set
    /// again for the next map, and for none once no map waits. A row deleted meanwhile notifies nothing.
    func testOneTimerEndsEachMapAtItsSixtySeconds() throws {
        let (app, receive) = make()
        receive.map(try map(["ab", "cd"]), groupId: Self.group, from: Self.amina)
        app.now = 10
        receive.map(try map(["efg", "h"]), groupId: Self.group, from: Self.yusuf)
        XCTAssertEqual(app.timers.map { $0.due }, [60_000], "one timer, for the first map to end")
        app.now = 20
        receive.text("ab", row: "r1", groupId: Self.group, from: Self.amina)
        receive.text("efg", row: "r2", groupId: Self.group, from: Self.yusuf)
        app.gone.insert("r2")

        app.turn(to: 60_000)
        XCTAssertEqual(app.said, ["own [r1]"], "the map of Amina did not end at its 60 s")
        XCTAssertTrue(receive.holds("r2"), "the map of Yusuf ended before its 60 s")
        XCTAssertEqual(app.timers.map { $0.due }, [60_010], "the timer is not set for the next map")

        app.turn(to: 60_010)
        XCTAssertEqual(app.said, ["own [r1]"], "a row gone was told of")
        XCTAssertFalse(receive.holds("r2"))
        XCTAssertEqual(app.timers.count, 0, "a timer is set while no map waits")
    }

    /// The session ends: every map ends now, of every group, the texts each took notifying now; none waits after it,
    /// and a pass of the timer then finds nothing.
    func testTheEndOfTheSessionEndsEveryMapOfEveryGroup() throws {
        let (app, receive) = make()
        receive.map(try map(["ab", "cd"]), groupId: Self.otherGroup, from: Self.amina)
        receive.map(try map(["ab", "cd"]), groupId: Self.group, from: Self.amina)
        receive.text("ab", row: "r1", groupId: Self.otherGroup, from: Self.amina)
        receive.text("ab", row: "r2", groupId: Self.group, from: Self.amina)
        app.now = 5

        receive.ends()
        XCTAssertEqual(app.said, ["own [r2]", "own [r1]"], "the maps did not end, each group in the order of its id")
        XCTAssertFalse(receive.holds("r1"))
        XCTAssertFalse(receive.holds("r2"))
        XCTAssertFalse(receive.takes("cd", groupId: Self.group, from: Self.amina), "a map waits after the end")
        receive.text("cd", row: "r3", groupId: Self.group, from: Self.amina)
        XCTAssertFalse(receive.holds("r3"))
        app.turn(to: 60_000)
        XCTAssertEqual(app.said, ["own [r2]", "own [r1]"])
    }

    // MARK: - What the receive path asks

    /// takes: whether a text of a member would be taken now as the next part of a map of theirs that waits, by its
    /// length and its block; not another member's, not one past its 60 s; and nothing changes for asking.
    func testATextIsTakenOnlyAsTheNextPartOfAMapOfItsAuthorThatWaits() throws {
        let (app, receive) = make()
        XCTAssertFalse(receive.takes("abc", groupId: Self.group, from: Self.amina), "no map waits")
        receive.map(try map(["abc", "de"]), groupId: Self.group, from: Self.amina)
        XCTAssertTrue(receive.takes("abc", groupId: Self.group, from: Self.amina))
        XCTAssertTrue(receive.takes("xyz", groupId: Self.group, from: Self.amina), "taken by its length")
        XCTAssertFalse(receive.takes("de", groupId: Self.group, from: Self.amina), "not the next part")
        XCTAssertFalse(receive.takes("abc", groupId: Self.group, from: Self.yusuf), "another member's")
        XCTAssertFalse(receive.takes("abc", groupId: Self.otherGroup, from: Self.amina), "another group's")
        XCTAssertEqual(app.said, [])
        receive.text("abc", row: "r1", groupId: Self.group, from: Self.amina)
        XCTAssertTrue(receive.takes("de", groupId: Self.group, from: Self.amina))
        XCTAssertFalse(receive.takes(Self.block + "de", groupId: Self.group, from: Self.amina),
                       "a part after the first that opens with a block the first did not")
        app.now = 59_999
        XCTAssertTrue(receive.takes("de", groupId: Self.group, from: Self.amina))
        app.now = 60_000
        XCTAssertFalse(receive.takes("de", groupId: Self.group, from: Self.amina), "a map past its 60 s")
        XCTAssertTrue(receive.holds("r1"), "asking ended the map")
        XCTAssertEqual(app.said, [], "asking told of something")
    }

    /// A map of a member whose signing key the app knows is taken only signed by it, for this group: the key is asked
    /// of the app for the member as toxcore named them and the group.
    func testAMapIsTakenOnlySignedByTheKeyTheAppKnows() throws {
        let (app, receive) = make()
        let signer = Curve25519.Signing.PrivateKey()
        app.keys[Self.amina] = signer.publicKey.rawRepresentation
        receive.map(try map(["ab", "cd"]), groupId: Self.group, from: Self.amina)
        XCTAssertEqual(app.asked, ["\(Self.amina) \(Self.group)"])
        XCTAssertFalse(receive.takes("ab", groupId: Self.group, from: Self.amina), "a map not signed was taken")

        receive.map(try map(["ab", "cd"], signer: signer, author: Self.amina), groupId: Self.group, from: Self.amina)
        receive.text("ab", row: "r1", groupId: Self.group, from: Self.amina)
        receive.text("cd", row: "r2", groupId: Self.group, from: Self.amina)
        XCTAssertEqual(app.said, ["bind [r1, r2] by Amina: abcd", "whole [r1, r2]"])
    }

    /// words(ofTexts:): the block of a topic the first text opens with, when it does, and the texts put together
    /// without theirs; none when a text after the first does not open with that block, or with none as the first did,
    /// and none of no text. A zero width no-break space that opens them stays.
    func testTheWordsOfTextsAreTheBlockOfTheFirstAndTheirPartsPutTogether() {
        XCTAssertEqual(OCTGroupWholeReceiver.words(ofTexts: [bytes("Peace be "), bytes("upon you "), bytes("all")]),
                       "Peace be upon you all")
        XCTAssertEqual(OCTGroupWholeReceiver.words(ofTexts: [bytes(Self.block + "ab"), bytes(Self.block + "cd")]),
                       Self.block + "abcd")
        XCTAssertNil(OCTGroupWholeReceiver.words(ofTexts: [bytes(Self.block + "ab"), bytes("cd")]))
        XCTAssertNil(OCTGroupWholeReceiver.words(ofTexts: [bytes("ab"), bytes(Self.block + "cd")]))
        XCTAssertNil(OCTGroupWholeReceiver.words(ofTexts: []))
        XCTAssertNil(OCTGroupWholeReceiver.words(ofTexts: [Data([0xFF]), bytes("A")]), "no UTF-8")
        XCTAssertEqual(OCTGroupWholeReceiver.words(ofTexts: [bytes("\u{FEFF}ab"), bytes("cd")]).map { Array($0.utf8) },
                       Array("\u{FEFF}abcd".utf8))
    }

    // MARK: - The bed

    private func make() -> (WholeApp, OCTGroupWholeReceive) {
        let app = WholeApp()
        apps.append(app)
        return (app, OCTGroupWholeReceive(platform: app))
    }

    /// The live path holds its app weakly, as the submanager is held by its manager.
    private var apps: [WholeApp] = []

    private func bytes(_ text: String) -> Data {
        return Data(text.utf8)
    }

    /// The map of these parts: its signature none, taken unchecked while no key is known; or signed by `signer` as the
    /// map of `author` in the group of the test.
    private func map(_ parts: [String], signer: Curve25519.Signing.PrivateKey? = nil,
                     author: String = GroupWholeReceiveTests.amina) throws -> Data {
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: parts.map { bytes($0) }), "parts no map names")
        guard let signer = signer else {
            return try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed, signature: Data(count: 64)))
        }
        let preimage = try XCTUnwrap(OCTGroupWholeMap.preimage(groupId: Self.hex(Self.group),
                                                               authorKey: Self.hex(author), signedBytes: signed))
        let signature = try signer.signature(for: preimage)
        return try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed, signature: signature))
    }

    private static func hex(_ text: String) -> Data {
        var bytes: [UInt8] = []
        var index = text.startIndex
        while index < text.endIndex {
            let next = text.index(index, offsetBy: 2)
            bytes.append(UInt8(text[index ..< next], radix: 16) ?? 0)
            index = next
        }
        return Data(bytes)
    }
}

/// The app around the live path, as OCTGroupWholeReceive asks it: a clock and a timer turned by hand, the rows it
/// keeps, the keys it learned, and what it is asked to bind and to notify, in order.
private final class WholeApp: NSObject, OCTGroupWholeReceivePlatform {
    struct Bound {
        let rows: [String]
        let groupId: String
        let author: String
        let words: String
        let map: Data
    }

    var now: Int64 = 0
    /// The passes of the timer asked for and not run, each with when it is due.
    var timers: [(due: Int64, run: () -> Void)] = []
    /// The signing keys this device learned, by the member's key in capitals.
    var keys: [String: Data] = [:]
    /// The members and groups whose keys the live path asked for.
    var asked: [String] = []
    /// The rows deleted.
    var gone: Set<String> = []
    /// Whether the profile refuses to bind a whole.
    var refuses = false
    /// What it was asked, in order: a bind with its rows, its author and its words, a whole notified, a text notified.
    var said: [String] = []
    var bound: Bound?

    func wholeNowMs() -> Int64 {
        return now
    }

    func wholeAfter(ms delayMs: Int64, run block: @escaping () -> Void) {
        timers.append((due: now + delayMs, run: block))
    }

    func wholeSigningKey(member: String, groupId: String) -> Data? {
        asked.append("\(member) \(groupId)")
        return keys[member.uppercased()]
    }

    func wholeBind(rows: [String], groupId: String, author: String, words: String, map: Data) -> Bool {
        let name = author.uppercased() == String(repeating: "A1", count: 32) ? "Amina" : author
        said.append("bind [\(rows.joined(separator: ", "))] by \(name): \(words)")
        guard !refuses, !rows.contains(where: { gone.contains($0) }) else {
            return false
        }
        bound = Bound(rows: rows, groupId: groupId, author: author, words: words, map: map)
        return true
    }

    func wholeRowStored(_ row: String) -> Bool {
        return !gone.contains(row)
    }

    func wholeNotify(rows: [String], groupId: String, whole: Bool) {
        said.append((whole ? "whole" : "own") + " [\(rows.joined(separator: ", "))]")
    }

    /// The passes of the timer due by `time` run, as the main queue would run them.
    func turn(to time: Int64) {
        now = time
        let due = timers.filter { $0.due <= time }
        timers.removeAll { $0.due <= time }
        for pass in due {
            pass.run()
        }
    }
}
