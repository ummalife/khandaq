// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import ObjectiveC
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.3): a text of ours to a group, as the groups submanager of
 objcTox sends it (sendText(to:messages:writtenMs:...)), with a profile of the test's own (GroupTestBed) and a stand-in
 for Tox. A message of one part goes as a text of its own; one of more goes as its map, signed with our signing key of
 the group, right before its first part, then its other parts, and the 02 51 of each after the last; each part a row of
 its own, dated as 7.1 dates it. A message whose first part waits waits whole and goes from the queue as its map and its
 parts, cut by the app's hook or, without a good one, after the last whole character that fits; the rest of one whose
 later part waits waits as its parts and goes before the texts after it. A refusal stops the text. The push wake goes
 once a message, with its first part. A message whose map went is one whole of ours from then on (7.9): while its rest
 waits its rows are bound by its first and show as its parts, read by their dates, and once its rest went it is one
 message, the reactions of its later parts on its first.
 */
final class GroupTextWholesTests: XCTestCase {
    private static let firstKey = String(repeating: "A1A1", count: 16)
    private static let secondKey = String(repeating: "B2B2", count: 16)
    private static let thirdKey = String(repeating: "C3C3", count: 16)

    private var beds: [GroupTestBed] = []
    /// The submanagers and their data sources, which they hold weakly.
    private var kept: [AnyObject] = []
    private var wakes: WakeRecorder?

    override func tearDown() {
        wakes?.remove()
        wakes = nil
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - A text that goes

    /// m01 of the vectors, written by us: the map right before the first part, then the other parts, then the 02 51 of
    /// each. The map names the bytes of each part and the SHA-256 of the whole, and our signing key of the group signs
    /// it after the group's chat id and our key in the group. Each part is a row of its own with the id toxcore gave
    /// it, part k dated k ms after the text; one wake, with the first part.
    func testAMessageOfPartsGoesAsItsMapRightBeforeItsFirstPartThenItsParts() throws {
        let world = try start()
        let t = Self.nowMs() + 3_000
        let sent = send([["Peace be ", "upon you ", "all"]], at: t, in: world)
        XCTAssertNil(sent.refusedAt, "the text was refused")
        waitForWire(3, of: "02 51", on: world.tox)

        XCTAssertEqual(world.tox.wire, ["02 6E", "text Peace be ", "text upon you ", "text all",
                                        "02 51", "02 51", "02 51"])
        let rows = try XCTUnwrap(sent.rows, "no rows came back")
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, ["Peace be ", "upon you ", "all"])
        XCTAssertEqual(rows.map { Self.ms($0.dateInterval) }, [t, t + 1, t + 2])
        XCTAssertEqual(rows.map { UInt32(bitPattern: $0.messageText?.messageId ?? 0) }, world.tox.ids)
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [false, false, false])

        let map = try XCTUnwrap(OCTGroupWholeMap.read(try XCTUnwrap(world.tox.maps.first, "no map went")),
                                "the map does not read")
        XCTAssertEqual(map.lengths.map { $0.intValue }, [9, 9, 3])
        XCTAssertEqual(map.sha, Data(SHA256.hash(data: Data("Peace be upon you all".utf8))))
        let groupId = Self.bytes(try world.bed.tox.groupChatIdHex(forGroupNumber: world.bed.group))
        let selfKey = Self.bytes(try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group))
        let ownKey = try ownSigningKey(in: world.bed)
        let signed = Data("KQ-WHOLE-1".utf8) + groupId + selfKey + map.signedBytes
        XCTAssertTrue(ownKey.isValidSignature(map.signature, for: signed), "our signing key does not sign the map")
        XCTAssertTrue(OCTGroupWholeMap.verifies(map, groupId: groupId, authorKey: selfKey,
                                                signingKey: ownKey.rawRepresentation))

        let signatures = world.tox.signatures.compactMap { OCTGroupLiveSignature.read($0) }
        XCTAssertEqual(signatures.map { $0.messageId }, world.tox.ids)
        XCTAssertEqual(signatures.map { $0.timestamp }, rows.map { UInt64($0.dateInterval) })
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["went \(world.tox.ids.first ?? 0) Peace be "])
    }

    /// A message of one part goes as a text of its own, with no map, dated as the text.
    func testAMessageOfOnePartGoesAsATextOfItsOwnDatedAsTheText() throws {
        let world = try start()
        let t = Self.nowMs() + 3_000
        let sent = send([["Salam"]], at: t, in: world)
        waitForWire(1, of: "02 51", on: world.tox)

        XCTAssertEqual(world.tox.wire, ["text Salam", "02 51"])
        let rows = try XCTUnwrap(sent.rows, "no rows came back")
        XCTAssertEqual(rows.map { Self.ms($0.dateInterval) }, [t])
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["went \(world.tox.ids.first ?? 0) Salam"])
    }

    /// A part longer than one message of the group is refused before anything of the text goes, at 0.
    func testAPartLongerThanAMessageOfTheGroupIsRefusedBeforeAnythingGoes() throws {
        let world = try start()
        let sent = send([["Salam", String(repeating: "x", count: 1373)]], at: Self.nowMs(), in: world)

        XCTAssertEqual(sent.refusedAt, 0)
        XCTAssertEqual(sent.error?.code, OCTToxErrorGroupSendMessage.tooLong.rawValue)
        XCTAssertEqual(world.tox.wire, [])
        XCTAssertEqual(try rows(in: world).count, 0, "a row was written for a text that was refused")
    }

    /// A part refused stops the text: the parts before it went and stay messages of their own, and nothing of the text
    /// from it on is kept, the messages after it neither.
    func testAPartRefusedStopsTheTextAndThePartsBeforeItStay() throws {
        let world = try start()
        world.tox.refuse("upon you ", with: .permissions)
        let t = Self.nowMs() + 3_000
        let sent = send([["Peace be ", "upon you ", "all"], ["More"]], at: t, in: world)

        XCTAssertEqual(sent.refusedAt, 1)
        XCTAssertEqual(sent.error?.code, OCTToxErrorGroupSendMessage.permissions.rawValue)
        waitForWire(1, of: "02 51", on: world.tox)
        XCTAssertEqual(world.tox.wire, ["02 6E", "text Peace be ", "02 51"])
        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, ["Peace be "])
        XCTAssertEqual(stored.map { Self.ms($0.dateInterval) }, [t])
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["went \(world.tox.ids.first ?? 0) Peace be "])
    }

    /// KHANDAQ (GRP-16, docs/LONG-TEXTS.md 7.1, docs/DESIGN-group-topics.md 12.2 rule 2): a message of a topic, each of
    /// its parts opening with the block of the topic, goes as the map of its parts without the block: its lengths are
    /// those of the words of each part, and its hash that of the words put together. Each part goes, is signed and is
    /// written with its block, and the wake goes once, with the first part.
    func testAMessageOfATopicGoesAsTheMapOfItsPartsWithoutTheirBlock() throws {
        let world = try start()
        let parts = ["Peace be ", "upon you ", "all"].map { "[KQ|t|91afa260d5159acd]\n" + $0 }
        let sent = send([parts], at: Self.nowMs() + 3_000, in: world)
        XCTAssertNil(sent.refusedAt, "the text was refused")
        waitForWire(3, of: "02 51", on: world.tox)

        XCTAssertEqual(world.tox.wire, ["02 6E"] + parts.map { "text " + $0 } + ["02 51", "02 51", "02 51"])
        XCTAssertEqual(try XCTUnwrap(sent.rows, "no rows came back").map { $0.messageText?.text ?? "" }, parts)
        let map = try XCTUnwrap(OCTGroupWholeMap.read(try XCTUnwrap(world.tox.maps.first, "no map went")),
                                "the map does not read")
        XCTAssertEqual(map.lengths.map { $0.intValue }, [9, 9, 3])
        XCTAssertEqual(map.sha, Data(SHA256.hash(data: Data("Peace be upon you all".utf8))))
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["went \(world.tox.ids.first ?? 0) " + parts[0]])
    }

    // MARK: - What waits

    /// While its first part waits, a message waits whole: one row of all its words, dated as the message, which wakes
    /// the members away with its first part; the message after it waits whole too and wakes nobody. Nothing goes, no
    /// map either. Once the group takes texts, a message that fits one message of the group goes as a text of its own.
    func testAFirstPartThatWaitsHoldsItsMessageWholeAndSendsNoMap() throws {
        let world = try start(memberThere: false)
        let t = Self.nowMs() + 3_000
        let sent = send([["Peace be ", "upon you ", "all"], ["And more"]], at: t, in: world)

        XCTAssertNil(sent.refusedAt, "the text was refused")
        XCTAssertEqual(world.tox.wire, [], "something went while the group took nothing")
        let rows = try XCTUnwrap(sent.rows, "no rows came back")
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, ["Peace be upon you all", "And more"])
        XCTAssertEqual(rows.map { Self.ms($0.dateInterval) }, [t, t + 16])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [true, true])
        settle(0.2)
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["waits Peace be "])

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.wire, ["text Peace be upon you all", "02 51", "text And more", "02 51"])
        XCTAssertEqual(world.tox.maps.count, 0)
    }

    /// A whole that waited goes from the queue cut as the app cuts it (partsOfGroupText): its map, then its parts, then
    /// the 02 69 and 02 51 of each, part k with the time it was written, its row's and k ms after. Its row is the first
    /// part, and each part after it a row of its own, dated so. Nobody is woken again.
    func testAWholeThatWaitedGoesFromTheQueueAsItsMapAndItsParts() throws {
        let world = try start(memberThere: false)
        let words = String(repeating: "a", count: 1000) + String(repeating: "b", count: 1000)
        let first = String(words.prefix(700))
        let second = String(words.dropFirst(700))
        _ = send([[String(words.prefix(1000)), String(words.dropFirst(1000))]], at: Self.nowMs(), in: world)
        let waited = try textRow(words, in: world.bed)
        XCTAssertTrue(waited.groupPendingSend, "the text does not wait for the group")
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        waited.dateInterval -= 180
        waited.sortTimestamp = waited.dateInterval
        try realm.commitWriteTransaction()
        let written = Self.ms(waited.dateInterval)
        var asked: [String] = []
        let api = world.api
        api.partsOfGroupText = { text in
            asked.append(text)
            return [String(text.prefix(700)), String(text.dropFirst(700))]
        }

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))

        XCTAssertEqual(asked, [words], "the app was not asked how the whole goes")
        XCTAssertEqual(world.tox.wire, ["02 6E", "text \(first)", "text \(second)", "02 69", "02 51", "02 69", "02 51"])
        let map = try XCTUnwrap(OCTGroupWholeMap.read(try XCTUnwrap(world.tox.maps.first, "no map went")))
        XCTAssertEqual(map.lengths.map { $0.intValue }, [700, 1300])
        let times = world.tox.writtenTimes.compactMap { OCTGroupWrittenTime.read($0) }
        XCTAssertEqual(times.map { $0.messageId }, world.tox.ids)
        XCTAssertEqual(times.map { $0.writtenMs }, [written, written + 1])
        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, [first, second])
        XCTAssertEqual(stored.map { Self.ms($0.dateInterval) }, [written, written + 1])
        XCTAssertEqual(stored.map { $0.groupPendingSend }, [false, false])
        XCTAssertEqual(stored.map { UInt32(bitPattern: $0.messageText?.messageId ?? 0) }, world.tox.ids)
        settle(0.2)
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["waits \(String(words.prefix(1000)))"],
                       "a whole that waited woke the members again")
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, docs/LONG-TEXTS.md 7.1): a text of a topic whose first
    /// part waits waits whole in one row, the block of the topic once and its words after it, as the app puts the
    /// parts of a message together (textOfGroupParts). It goes from the queue in the parts the app cuts
    /// (partsOfGroupText), each opening with the block, right after the map of the parts without it, and each part is
    /// a row of its own, with its block.
    func testATextOfATopicThatWaitedHoldsItsBlockOnceAndGoesInPartsThatOpenWithIt() throws {
        let world = try start(memberThere: false)
        let api = world.api
        api.partsOfGroupText = { AirTextLimit.groupParts(ofWaiting: $0) }
        api.textOfGroupParts = { ForumTopicWriting.words(ofParts: $0) }
        let block = "[KQ|t|91afa260d5159acd]\n"
        let words = String(repeating: "a", count: 1000) + String(repeating: "b", count: 1000)
        let first = String(words.prefix(1348))
        let second = String(words.dropFirst(1348))
        let sent = send([[block + first, block + second]], at: Self.nowMs(), in: world)

        XCTAssertNil(sent.refusedAt, "the text was refused")
        XCTAssertEqual(world.tox.wire, [], "something went while the group took nothing")
        XCTAssertEqual(try XCTUnwrap(sent.rows, "no rows came back").map { $0.messageText?.text ?? "" },
                       [block + words], "the row of the text does not hold the block once, then its words")

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))

        XCTAssertEqual(world.tox.wire, ["02 6E", "text \(block + first)", "text \(block + second)", "02 51", "02 51"],
                       "a text that waited under 10 s goes with no time of its writing")
        let map = try XCTUnwrap(OCTGroupWholeMap.read(try XCTUnwrap(world.tox.maps.first, "no map went")),
                                "the map does not read")
        XCTAssertEqual(map.lengths.map { $0.intValue }, [1348, 652])
        XCTAssertEqual(map.sha, Data(SHA256.hash(data: Data(words.utf8))))
        XCTAssertEqual(try rows(in: world).map { $0.messageText?.text ?? "" }, [block + first, block + second])
    }

    /// A text changed in place while it waits goes as any whole that waited: with no good cut from the app (parts that
    /// are not its words), after the last whole character that fits each part, its bytes as the map names them. The
    /// next text goes right after it.
    func testATextChangedInPlaceGoesAsAWholeCutAfterTheLastCharacterThatFits() throws {
        let world = try start(memberThere: false)
        let t = Self.nowMs() + 3_000
        let waiting = try XCTUnwrap(send([["Salam"]], at: t, in: world).rows?.first, "no row came back")
        let changed = String(repeating: "\u{0416}", count: 1000)
        let api = world.api
        api.partsOfGroupText = { _ in ["Not the words"] }
        XCTAssertTrue(api.changeQueuedGroupMessage(waiting, toText: changed))

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        let first = String(repeating: "\u{0416}", count: 686)
        let second = String(repeating: "\u{0416}", count: 314)
        XCTAssertEqual(world.tox.wire, ["02 6E", "text \(first)", "text \(second)", "02 51", "02 51"])
        let map = try XCTUnwrap(OCTGroupWholeMap.read(try XCTUnwrap(world.tox.maps.first, "no map went")))
        XCTAssertEqual(map.lengths.map { $0.intValue }, [1372, 628])

        _ = send([["Next"]], at: t + 16, in: world)
        waitForWire(3, of: "02 51", on: world.tox)
        XCTAssertEqual(Array(world.tox.wire.suffix(2)), ["text Next", "02 51"])
    }

    /// When a part after the first waits, the parts from it on wait, each a row of its own dated as it would have gone;
    /// a text written after them waits behind them, and once the group takes texts they go first, with no map and no
    /// wake.
    func testTheRestOfAWholeWaitsAsItsPartsAndGoesBeforeALaterText() throws {
        let world = try start()
        world.tox.refuse("upon you ", with: .failSend)
        let t = Self.nowMs() + 3_000
        let sent = send([["Peace be ", "upon you ", "all"]], at: t, in: world)

        XCTAssertNil(sent.refusedAt, "the text was refused")
        waitForWire(1, of: "02 51", on: world.tox)
        XCTAssertEqual(world.tox.wire, ["02 6E", "text Peace be ", "02 51"])
        let rows = try XCTUnwrap(sent.rows, "no rows came back")
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, ["Peace be ", "upon you ", "all"])
        XCTAssertEqual(rows.map { Self.ms($0.dateInterval) }, [t, t + 1, t + 2])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [false, true, true])

        let later = send([["After it 6"]], at: t + 16, in: world)
        XCTAssertEqual(later.rows?.first?.groupPendingSend, true, "a text went before the rest of a whole")
        XCTAssertEqual(world.tox.wire.count, 3, "something went before the rest of the whole")

        world.tox.take("upon you ")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(Array(world.tox.wire.dropFirst(3)), ["text upon you ", "02 51", "text all", "02 51",
                                                            "text After it 6", "02 51"])
        XCTAssertEqual(world.tox.maps.count, 1, "the rest of a whole went with a map")
        settle(0.2)
        XCTAssertEqual(try XCTUnwrap(wakes).calls, ["went \(world.tox.ids.first ?? 0) Peace be ", "waits After it 6"])
    }

    /// The rest of a whole that waited, which toxcore refuses as the queue sends it, waits as its parts and holds no
    /// text back: the next text goes.
    func testARefusedRestOfAWholeThatWaitedLeavesItsRowsAndHoldsNobody() throws {
        let world = try start(memberThere: false)
        let parts = [String(repeating: "a", count: 700), String(repeating: "b", count: 700),
                     String(repeating: "c", count: 700)]
        let t = Self.nowMs() + 3_000
        _ = send([parts], at: t, in: world)
        let api = world.api
        api.partsOfGroupText = { _ in parts }
        world.tox.refuse(parts[1], with: .permissions)
        world.tox.refuse(parts[2], with: .permissions)

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.wire, ["02 6E", "text \(parts[0])", "02 51"])
        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, parts)
        XCTAssertEqual(stored.map { Self.ms($0.dateInterval) }, [t, t + 1, t + 2])
        XCTAssertEqual(stored.map { $0.groupPendingSend }, [false, true, true])

        _ = send([["After it 8"]], at: t + 16, in: world)
        waitForWire(2, of: "02 51", on: world.tox)
        XCTAssertEqual(Array(world.tox.wire.dropFirst(3)), ["text After it 8", "02 51"])
        XCTAssertEqual(world.tox.maps.count, 1)
    }

    // MARK: - One block of the tox queue

    /// The map of a message and all of its parts go in one block of the tox queue, so that no other text of ours can go
    /// among them (7.1): a message handed over, and a whole that waited and goes from the queue.
    func testTheMapAndThePartsOfAMessageGoInOneBlockOfTheToxQueue() throws {
        let world = try start()
        _ = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)
        world.tox.memberThere = false
        let words = String(repeating: "a", count: 1000) + String(repeating: "b", count: 1000)
        _ = send([[String(words.prefix(1000)), String(words.dropFirst(1000))]], at: Self.nowMs() + 3_016, in: world)
        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))

        let wire = world.tox.wire
        let maps = wire.indices.filter { wire[$0] == "02 6E" }
        XCTAssertEqual(maps.count, 2, "\(wire.map { String($0.prefix(12)) })")
        for (map, parts) in zip(maps, [3, 2]) {
            let message = map ..< min(wire.count, map + 1 + parts)
            XCTAssertEqual(wire[message].filter { $0.hasPrefix("text ") }.count, parts,
                           "the parts of the message do not follow its map")
            XCTAssertTrue(world.tox.blocks.contains { $0.lowerBound <= map && message.upperBound <= $0.upperBound },
                          "the map at \(map) and its parts went in more than one block: \(world.tox.blocks)")
        }
    }

    /// A first part toxcore did not take for the moment is tried again after a reconnect, and its map goes again, right
    /// before it, in the block of the tox queue its parts go in: nothing of ours goes between a map and its parts
    /// (7.1). The map of the try toxcore refused stays with no part, which a receiver passes over (7.4).
    func testAFirstPartTriedAgainGoesRightAfterAMapInItsBlock() throws {
        let world = try start()
        world.tox.refuseOnce("Peace be ", with: .failSend)
        let sent = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)

        XCTAssertNil(sent.refusedAt, "the text was refused")
        let wire = world.tox.wire
        let first = try XCTUnwrap(wire.firstIndex(of: "text Peace be "), "the first part never went: \(wire)")
        XCTAssertEqual(Array(wire[..<first]), ["02 6E", "02 6E"], "the part tried again went with no map of its own")
        XCTAssertEqual(Array(wire[first ..< min(wire.count, first + 3)]),
                       ["text Peace be ", "text upon you ", "text all"])
        XCTAssertTrue(world.tox.blocks.contains { $0.lowerBound <= first - 1 && first + 3 <= $0.upperBound },
                      "the map at \(first - 1) and its parts went in more than one block: \(world.tox.blocks)")
    }

    // MARK: - A caption

    /// A caption is never a whole (7.1). One of ours that waits for its group takes no change in place longer than one
    /// message of the group, and one that waits so long all the same goes as one message, never after a map.
    func testACaptionThatWaitsIsNeverAWhole() throws {
        let world = try start(memberThere: false)
        let api = world.api
        let held = try XCTUnwrap(api.addHeldGroupCaption(withParts: ["Our trip"], to: world.bed.chat),
                                 "the caption was not written")
        api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat)
        let caption = try textRow("Our trip", in: world.bed)
        XCTAssertTrue(caption.isCaption, "the caption's row is not marked so")
        XCTAssertTrue(caption.groupPendingSend, "the caption does not wait for the group")

        let one = String(repeating: "a", count: Int(kOCTToxGroupMaxMessageLength))
        XCTAssertFalse(api.changeQueuedGroupMessage(caption, toText: one + "a"), "a caption took the words of a whole")
        XCTAssertEqual(caption.messageText?.text, "Our trip")
        XCTAssertTrue(api.changeQueuedGroupMessage(caption, toText: one), "a caption of one message was not changed")

        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        caption.messageText?.text = String(repeating: "b", count: 2_000)
        try realm.commitWriteTransaction()
        world.tox.memberThere = true
        _ = world.groups.flushPendingGroupMessages(for: world.bed.chat)
        XCTAssertFalse(world.tox.wire.contains("02 6E"), "a caption went as a whole: \(world.tox.wire)")
        XCTAssertFalse(world.tox.wire.contains { $0.hasPrefix("text b") }, "a part of a caption went")
    }

    // MARK: - A whole of ours (7.9, I-A3.1)

    /// A message of ours whose map went is one whole from then on: each part bears the row of its first
    /// (groupWholeFirst) and the place of its part from 1 (groupWholeIndex), and the first keeps the words of the whole
    /// and its map as it went. The log shows it as one message, its first with the whole's words, and no row of it has
    /// an Edit (7.6 rule 1). A message of one part is a text of its own, of no whole.
    func testAWholeOfOursThatWentIsOneWholeFromThenOn() throws {
        let world = try start()
        let sent = send([["Peace be ", "upon you ", "all"], ["More"]], at: Self.nowMs() + 3_000, in: world)
        XCTAssertNil(sent.refusedAt, "the text was refused")
        waitForWire(4, of: "02 51", on: world.tox)

        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, ["Peace be ", "upon you ", "all", "More"])
        let first = try XCTUnwrap(stored.first?.uniqueIdentifier)
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, [first, first, first, ""])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [1, 2, 3, 0])
        XCTAssertEqual(stored.first?.messageText?.groupWholeWords, "Peace be upon you all")
        XCTAssertEqual(stored.first?.messageText?.groupWholeMap, world.tox.maps.first)
        XCTAssertEqual(try shown(in: world), ["Peace be upon you all", "More"])
        XCTAssertEqual(stored.map { ChatMessageEditRules.canEditGroupMessage($0) }, [false, false, false, true])
    }

    /// A part refused as the text is handed over stops it, and the parts of its message that went are messages of
    /// their own, of no whole, as before.
    func testThePartsThatWentOfAMessageRefusedAtALaterPartAreOfNoWhole() throws {
        let world = try start()
        world.tox.refuse("all", with: .permissions)
        let sent = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)
        XCTAssertEqual(sent.refusedAt, 2)
        waitForWire(2, of: "02 51", on: world.tox)

        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, ["Peace be ", "upon you "])
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, ["", ""])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [0, 0])
        XCTAssertNil(stored.first?.messageText?.groupWholeMap)
    }

    /// While the rest of a whole of ours waits, its rows are bound by its first alone (7.1): no Edit on any of them,
    /// and the log shows the whole as its parts, places 0 and no words written yet. Once its rest went, it is one
    /// message: its places from 1 and the first the whole's words.
    func testAWholeOfOursWhoseRestWaitsShowsAsItsPartsUntilItsRestWent() throws {
        let world = try start()
        world.tox.refuse("upon you ", with: .failSend)
        let sent = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)
        XCTAssertNil(sent.refusedAt, "the text was refused")
        waitForWire(1, of: "02 51", on: world.tox)

        var stored = try rows(in: world)
        let first = try XCTUnwrap(stored.first?.uniqueIdentifier)
        XCTAssertEqual(stored.map { $0.groupPendingSend }, [false, true, true])
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, [first, first, first])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [0, 0, 0])
        XCTAssertNil(stored.first?.messageText?.groupWholeWords)
        XCTAssertEqual(stored.first?.messageText?.groupWholeMap, world.tox.maps.first)
        XCTAssertEqual(try shown(in: world), ["Peace be ", "upon you ", "all"])
        XCTAssertEqual(stored.map { ChatMessageEditRules.canEditGroupMessage($0) }, [false, false, false])

        world.tox.take("upon you ")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.groupPendingSend }, [false, false, false])
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, [first, first, first])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [1, 2, 3])
        XCTAssertEqual(stored.first?.messageText?.groupWholeWords, "Peace be upon you all")
        XCTAssertEqual(try shown(in: world), ["Peace be upon you all"])
    }

    /// A whole that waited is one whole as it goes from the queue, its map before its parts: the row it waited in is
    /// its first part, and each part after it bears it.
    func testAWholeThatWaitedIsOneWholeAsItGoesFromTheQueue() throws {
        let world = try start(memberThere: false)
        let parts = [String(repeating: "a", count: 700), String(repeating: "b", count: 700)]
        _ = send([parts], at: Self.nowMs() + 3_000, in: world)
        let waited = try textRow(parts.joined(), in: world.bed)
        let api = world.api
        api.partsOfGroupText = { _ in parts }

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        let stored = try rows(in: world)
        XCTAssertEqual(stored.map { $0.messageText?.text ?? "" }, parts)
        XCTAssertEqual(stored.first?.uniqueIdentifier, waited.uniqueIdentifier, "the row it waited in is not its first")
        let first = try XCTUnwrap(waited.uniqueIdentifier)
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, [first, first])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [1, 2])
        XCTAssertEqual(stored.first?.messageText?.groupWholeWords, parts.joined())
        XCTAssertEqual(stored.first?.messageText?.groupWholeMap, world.tox.maps.first)
        XCTAssertEqual(try shown(in: world), [parts.joined()])
    }

    /// The rest of a whole that waited, which toxcore refuses as the queue sends it, waits as the rest of its whole
    /// (7.1): its rows stay bound by its first, none with an Edit, and the log shows them as its parts.
    func testARefusedRestOfAWholeThatWaitedStaysBoundAndShowsAsItsParts() throws {
        let world = try start(memberThere: false)
        let parts = [String(repeating: "a", count: 700), String(repeating: "b", count: 700),
                     String(repeating: "c", count: 700)]
        _ = send([parts], at: Self.nowMs() + 3_000, in: world)
        let api = world.api
        api.partsOfGroupText = { _ in parts }
        world.tox.refuse(parts[1], with: .permissions)
        world.tox.refuse(parts[2], with: .permissions)

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        let stored = try rows(in: world)
        let first = try XCTUnwrap(stored.first?.uniqueIdentifier)
        XCTAssertEqual(stored.map { $0.groupPendingSend }, [false, true, true])
        XCTAssertEqual(stored.map { $0.groupWholeFirst ?? "" }, [first, first, first])
        XCTAssertEqual(stored.map { $0.groupWholeIndex }, [0, 0, 0])
        XCTAssertEqual(try shown(in: world), parts)
        XCTAssertEqual(stored.map { ChatMessageEditRules.canEditGroupMessage($0) }, [false, false, false])
    }

    /// A reaction a member gave a later part of a whole of ours while its rest waited stands on that part, where the
    /// log shows it; once the rest went, it stands on the whole at its first (7.6 rule 4), as when a whole of a member
    /// is bound, and the mark of the list of chats moves with it.
    func testAReactionOnALaterPartStandsOnTheWholeOnceItsRestWent() throws {
        let world = try start()
        world.tox.refuse("all", with: .failSend)
        _ = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)
        waitForWire(2, of: "02 51", on: world.tox)
        let ids = world.tox.ids
        let named = try XCTUnwrap(ids.count == 2 ? ids[1] : nil, "not two parts went: \(ids)")
        try react(on: named, emoji: "\u{1F44D}", from: 9, in: world)
        let first = try XCTUnwrap(try rows(in: world).first, "no first part")
        let second = try XCTUnwrap(try rows(in: world).dropFirst().first, "no second part")
        XCTAssertEqual(emoji(of: Self.firstKey, on: second), "\u{1F44D}", "the reaction is not on the part it named")
        XCTAssertEqual(try marks(in: world), [second.uniqueIdentifier ?? ""])

        world.tox.take("all")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(try rows(in: world).map { $0.groupWholeIndex }, [1, 2, 3])
        XCTAssertEqual(emoji(of: Self.firstKey, on: first), "\u{1F44D}", "the reaction is not on the whole")
        XCTAssertNil(second.reactionsJSON, "the later part kept a reaction")
        XCTAssertEqual(try marks(in: world), [first.uniqueIdentifier ?? ""])
    }

    /// KHANDAQ (MSG-46 iOS, as Android takes a copy of a reaction, #2381): a member's reaction on a later part of a
    /// whole of ours that waited, the same as theirs on its first, is no new one once the rest went
    /// (docs/DESIGN-chatlist-badges.md 2.1 rule 1): it stands on the whole once, and the list of chats marks it no
    /// more, though the mark of the first was seen.
    func testTheSameReactionOnALaterPartIsMarkedNoMoreOnceItsRestWent() throws {
        let world = try start()
        world.tox.refuse("all", with: .failSend)
        _ = send([["Peace be ", "upon you ", "all"]], at: Self.nowMs() + 3_000, in: world)
        waitForWire(2, of: "02 51", on: world.tox)
        let ids = world.tox.ids
        guard ids.count == 2 else {
            XCTFail("not two parts went: \(ids)")
            return
        }
        try react(on: ids[0], emoji: "\u{1F44D}", from: 9, in: world)
        try react(on: ids[1], emoji: "\u{1F44D}", from: 9, in: world)
        let first = try XCTUnwrap(try rows(in: world).first, "no first part")
        let second = try XCTUnwrap(try rows(in: world).dropFirst().first, "no second part")
        let firstId = try XCTUnwrap(first.uniqueIdentifier, "the first part has no id")
        XCTAssertEqual(Set(try marks(in: world)), [firstId, second.uniqueIdentifier ?? ""])
        // The first part's mark seen, as the screen of the chat takes it: its OCTChatBadge deleted.
        let badgeClass: AnyClass = try GroupTestBed.appClass("OCTChatBadge", as: AnyClass.self)
        let kind = NSNumber(value: OCTChatBadgeKind.reaction.rawValue)
        let predicate = NSPredicate(format: "messageUniqueIdentifier == %@ AND kind == %@", firstId, kind)
        let seen = try XCTUnwrap(world.bed.realmManager.objects(with: badgeClass, predicate: predicate))
        guard seen.count == 1 else {
            XCTFail("the first part has \(seen.count) marks")
            return
        }
        world.bed.realmManager.delete(unsafeBitCast(seen.object(at: 0) as AnyObject, to: OCTChatBadge.self))
        XCTAssertEqual(try marks(in: world), [second.uniqueIdentifier ?? ""], "the first part's mark was not seen")

        world.tox.take("all")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(try rows(in: world).map { $0.groupWholeIndex }, [1, 2, 3])
        XCTAssertEqual(emoji(of: Self.firstKey, on: first), "\u{1F44D}", "the reaction is not on the whole")
        XCTAssertNil(second.reactionsJSON, "the later part kept a reaction")
        XCTAssertEqual(try marks(in: world), [], "the same reaction was marked again")
    }

    /// The rows of a whole of ours whose rest waits, places 0, are read in the order of their parts, by their dates,
    /// in whatever order they were stored.
    func testTheRowsOfAWholeWhoseRestWaitsAreReadInTheOrderOfTheirParts() throws {
        let world = try start()
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let t = Date().timeIntervalSince1970
        let made: [OCTMessageAbstract] = (0 ..< 8).map { k in
            let text = textClass.init()
            text.text = "part \(k + 1)"
            let row = messageClass.init()
            row.uniqueIdentifier = UUID().uuidString
            row.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
            row.dateInterval = t + Double(k) / 1000
            row.sortTimestamp = row.dateInterval
            row.groupPendingSend = k > 0
            row.messageText = text
            return row
        }
        for row in made.reversed() {
            row.groupWholeFirst = made[0].uniqueIdentifier
            world.bed.realmManager.add(row)
        }

        let read = world.bed.realmManager.groupWholeRows(ofFirst: try XCTUnwrap(made[0].uniqueIdentifier),
                                                         in: world.bed.chat)
        XCTAssertEqual(Self.objects(read).map { $0.messageText?.text ?? "" }, (1 ... 8).map { "part \($0)" })
    }

    // MARK: - Helpers

    private struct World {
        let bed: GroupTestBed
        let tox: WholeTox
        let groups: OCTSubmanagerGroupsImpl

        var api: OCTSubmanagerGroups {
            // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
            return groups as AnyObject as! OCTSubmanagerGroups
        }
    }

    /// The words of the texts of the bed's group as the log shows them, by their date: a whole at its first part with
    /// the whole's words, its other parts nowhere (GroupWholeShown).
    private func shown(in world: World) throws -> [String] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let texts = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO",
                                world.bed.chat.uniqueIdentifier)
        let found = try XCTUnwrap(world.bed.realmManager.objects(with: messageClass,
                                                                 predicate: GroupWholeShown.shown(texts)))
        let sorted = found.sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0 ..< sorted.count).map {
            let row = unsafeBitCast(sorted.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
            return GroupWholeShown.words(of: row) ?? ""
        }
    }

    /// A 0x43 of the member of `peerId` with `emoji` on our text of `messageId`, as toxcore hands it over: the anchor
    /// type 1, the id in 4 bytes and zeros to 32, our key in the group, the time, the action and the emoji.
    private func react(on messageId: UInt32, emoji: String, from peerId: UInt32, in world: World) throws {
        let ours = Self.bytes(try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group))
        let emojiBytes = Array(emoji.utf8)
        var packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x43, 0x01]
        packet += Self.bigEndian(messageId)
        packet += [UInt8](repeating: 0, count: 28)
        packet += [UInt8](ours)
        packet += Self.bigEndian(UInt32(Date().timeIntervalSince1970))
        packet += [1, UInt8(emojiBytes.count)]
        packet += emojiBytes
        XCTAssertTrue(world.groups.handleIncomingGroupReactionPacket(withGroupNumber: world.bed.group, peerId: peerId,
                                                                     data: Data(packet)))
    }

    /// The emoji `actor` holds on the row now, nil for none.
    private func emoji(of actor: String, on row: OCTMessageAbstract) -> String? {
        guard let data = row.reactionsJSON?.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return nil
        }
        let holds: ([String: Any]) -> Bool = { entry in
            (entry["p"] as? [String] ?? []).contains { $0.caseInsensitiveCompare(actor) == .orderedSame }
        }
        return entries.first(where: holds)?["e"] as? String
    }

    /// The rows the marks of reactions in the list of chats name, in the bed's group (OCTChatBadge).
    private func marks(in world: World) throws -> [String] {
        let badgeClass: AnyClass = try GroupTestBed.appClass("OCTChatBadge", as: AnyClass.self)
        let kind = NSNumber(value: OCTChatBadgeKind.reaction.rawValue)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND kind == %@",
                                    world.bed.chat.uniqueIdentifier, kind)
        let found = try XCTUnwrap(world.bed.realmManager.objects(with: badgeClass, predicate: predicate))
        return (0 ..< found.count).map {
            unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTChatBadge.self).messageUniqueIdentifier
        }
    }

    /// What came back of a text handed over: its rows, or the part refused and why.
    private struct Sent {
        var rows: [OCTMessageAbstract]?
        var refusedAt: Int?
        var error: NSError?
    }

    private func start(memberThere: Bool = true) throws -> World {
        let bed = try GroupTestBed(peerName: "This phone", privacy: .public)
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: [
                                     MembersTox.Peer(peerId: 9, key: Self.firstKey, name: "First", role: .user,
                                                     online: true),
                                     MembersTox.Peer(peerId: 11, key: Self.secondKey, name: "Second", role: .user,
                                                     online: true),
                                     MembersTox.Peer(peerId: 7, key: Self.thirdKey, name: "Third", role: .user,
                                                     online: true),
                                 ])
        let tox = WholeTox(members: members)
        tox.memberThere = memberThere
        let source = WholeSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        wakes?.remove()
        wakes = try WakeRecorder()
        return World(bed: bed, tox: tox, groups: groups)
    }

    /// Hands `messages` over as one text written at `writtenMs`; objcTox answers before it returns.
    private func send(_ messages: [[String]], at writtenMs: Int64, in world: World) -> Sent {
        var sent = Sent()
        world.api.sendText(to: world.bed.chat, messages: messages, writtenMs: writtenMs, successBlock: { rows in
            sent.rows = Self.objects(rows)
        }, failureBlock: { refusedAt, error in
            sent.refusedAt = Int(refusedAt)
            sent.error = error as NSError?
        })
        return sent
    }

    /// Our own signing key in the bed's group, which the submanager minted into the profile (OCTNgcHskStore).
    private func ownSigningKey(in bed: GroupTestBed) throws -> Curve25519.Signing.PublicKey {
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let owner = String(bed.tox.userAddress.prefix(64)).lowercased()
        let realmManager = bed.realmManager
        let store = try GroupTestBed.appClass("OCTNgcHskStore", as: OCTNgcHskStore.Type.self)
        var pub: NSData?
        var sec: NSData?
        XCTAssertTrue(store.ensureKeypair(groupId: groupId, ownerToxPub: owner,
                                          get: { realmManager.ngcValue(forKey: $0) },
                                          set: { realmManager.setNgcValue($1, forKey: $0) },
                                          pub: &pub, sec: &sec), "the profile has no signing key of ours")
        return try Curve25519.Signing.PublicKey(rawRepresentation: try XCTUnwrap(pub, "no signing key of ours") as Data)
    }

    private func waitForWire(_ count: Int, of entry: String, on tox: WholeTox) {
        let deadline = Date().addingTimeInterval(10)
        while tox.wire.filter({ $0 == entry }).count < count, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 60)
    }

    /// The row of `text` in the bed's group, once it is there.
    private func textRow(_ text: String, in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@",
                                    bed.chat.uniqueIdentifier, text)
        let found = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
        guard found.count > 0 else {
            return try XCTUnwrap(nil as OCTMessageAbstract?, "no row of \(text.prefix(40))")
        }
        // The row is of the app's class: the test sees it through its own.
        return unsafeBitCast(found.object(at: found.count - 1) as AnyObject, to: OCTMessageAbstract.self)
    }

    /// The texts of the bed's group in the profile, by their date, system lines left out.
    private func rows(in world: World) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let results = try XCTUnwrap(world.bed.realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO", world.bed.chat.uniqueIdentifier)))
        let sorted = results.sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0 ..< sorted.count).map {
            unsafeBitCast(sorted.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
        }
    }

    /// An array objcTox hands over, read through NSArray: its objects are of the app's copy of their class, which a
    /// Swift array of the test's copy does not take (GroupLiveSignatureTests).
    private static func objects(_ array: [OCTMessageAbstract]) -> [OCTMessageAbstract] {
        let raw = array as NSArray
        return (0 ..< raw.count).map { unsafeBitCast(raw.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private static func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private static func nowMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000)
    }

    /// A row's date in whole ms, as it was written.
    private static func ms(_ dateInterval: TimeInterval) -> Int64 {
        return Int64((dateInterval * 1000).rounded())
    }

    private static func bytes(_ hex: String) -> Data {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex, let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) {
            bytes.append(UInt8(hex[index ..< next], radix: 16) ?? 0)
            index = next
        }
        return Data(bytes)
    }
}

/// Stands in for OCTTox: the members (MembersTox), a group that is connected and reaches somebody while the members
/// are there, and what goes to it: the texts toxcore takes, with the ids it gives them, and the packets 02 6E, 02 69,
/// 02 51, 02 68 and 01 41, the first three kept for the test to read. A text of words the test names is refused with
/// the code it names, and one longer than a message of the group as toxcore refuses it; a reconnect changes nothing.
/// The blocks of the tox queue run on the real Tox, and where each began and ended on the wire is kept (`blocks`).
/// Read from the tox queue: locked.
private final class WholeTox: NSObject {
    let members: MembersTox
    private let lock = NSLock()
    private var there = true
    private var sent: [String] = []
    private var given: [UInt32] = []
    private var mapPackets: [Data] = []
    private var signed: [Data] = []
    private var written: [Data] = []
    private var refusals: [String: Int] = [:]
    private var refusedOnce: [String: Int] = [:]
    private var lastId: UInt32 = 0x0E6E_0000
    private var spans: [Range<Int>] = []

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    var memberThere: Bool {
        get { return locked { there } }
        set { locked { there = newValue } }
    }

    var wire: [String] {
        return locked { sent }
    }

    /// The ids toxcore gave the texts it took, in their order.
    var ids: [UInt32] {
        return locked { given }
    }

    var maps: [Data] {
        return locked { mapPackets }
    }

    var signatures: [Data] {
        return locked { signed }
    }

    var writtenTimes: [Data] {
        return locked { written }
    }

    /// Where on the wire each block of the tox queue began and ended, a block inside another counted in it.
    var blocks: [Range<Int>] {
        return locked { spans }
    }

    /// The block runs on the real Tox, as before; a block it runs inline, inside it, is counted in it (by the depth on
    /// this thread).
    @objc(performSyncBlockOnToxQueue:)
    func performSyncBlock(onToxQueue block: @escaping () -> Void) {
        let traced: @convention(block) () -> Void = { [weak self] in
            guard let self = self else {
                block()
                return
            }
            let key = "GroupTextWholesTests.depth"
            let depth = Thread.current.threadDictionary[key] as? Int ?? 0
            Thread.current.threadDictionary[key] = depth + 1
            let start = self.wire.count
            block()
            Thread.current.threadDictionary[key] = depth
            if depth == 0 {
                let end = self.wire.count
                self.locked { self.spans.append(start ..< end) }
            }
        }
        members.perform(NSSelectorFromString("performSyncBlockOnToxQueue:"), with: traced)
    }

    /// Texts of these words are refused with `code` until take(_:).
    func refuse(_ words: String, with code: OCTToxErrorGroupSendMessage) {
        locked { refusals[words] = code.rawValue }
    }

    func take(_ words: String) {
        _ = locked { refusals.removeValue(forKey: words) }
    }

    /// A text of these words is refused with `code` once, and taken when it is tried again.
    func refuseOnce(_ words: String, with code: OCTToxErrorGroupSendMessage) {
        locked { refusedOnce[words] = code.rawValue }
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        return true
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    /// The group stays as it is: a text tried again after a reconnect meets the same answer.
    @objc(groupReconnectWithGroupNumber:error:)
    func groupReconnect(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Bool {
        return true
    }

    /// You, and the three members while they are there.
    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return locked { there ? 4 : 1 }
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let refusal = locked { () -> Int? in
            if let code = refusals[message] ?? refusedOnce.removeValue(forKey: message) {
                return code
            }
            let tooLong = message.utf8.count > Int(kOCTToxGroupMaxMessageLength)
            return tooLong ? OCTToxErrorGroupSendMessage.tooLong.rawValue : nil
        }
        if let refusal = refusal {
            error?.pointee = NSError(domain: kOCTToxErrorDomain, code: refusal, userInfo: nil)
            return false
        }
        let id = locked { () -> UInt32 in
            lastId += 1
            sent.append("text \(message)")
            given.append(lastId)
            return lastId
        }
        messageId?.pointee = id
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool,
                               error: NSErrorPointer) -> Bool {
        let bytes = [UInt8](data)
        guard bytes.count >= 8, bytes[0 ..< 6].elementsEqual([0x66, 0x77, 0x88, 0x11, 0x34, 0x35]) else {
            return true
        }
        locked { () -> Void in
            switch (bytes[6], bytes[7]) {
                case (0x02, 0x6E):
                    sent.append("02 6E")
                    mapPackets.append(data)
                case (0x02, 0x51):
                    sent.append("02 51")
                    signed.append(data)
                case (0x02, 0x69):
                    sent.append("02 69")
                    written.append(data)
                case (0x02, 0x68):
                    sent.append("02 68")
                case (0x01, 0x41):
                    sent.append("01 41")
                default:
                    break
            }
        }
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, and a folder of the test's own for files (OCTFileStorageProtocol).
private final class WholeSource: NSObject {
    private let tox: WholeTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: WholeTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.folder = folder
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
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

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject {
        return self
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return folder
    }

    @objc var pathForUploadedFilesDirectory: String {
        return folder
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return folder
    }
}

/// The push wakes the groups submanager asks for, in their order: "went ID WORDS" for a text toxcore took,
/// "waits WORDS" for one that waits for the group. The methods of the app's class answer the test until remove();
/// nobody is woken.
private final class WakeRecorder {
    private let lock = NSLock()
    private var said: [String] = []
    private var installed: [(method: Method, original: IMP)] = []

    init() throws {
        let cls: AnyClass = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: AnyClass.self)
        let went = try XCTUnwrap(class_getInstanceMethod(cls, NSSelectorFromString(
            "wakeAwayContactsForGroupTextWithMessageId:text:groupNumber:")), "no wake of a text that went")
        let waits = try XCTUnwrap(class_getInstanceMethod(cls, NSSelectorFromString(
            "wakeAwayContactsForWaitingGroupText:groupNumber:")), "no wake of a text that waits")
        let onWent: @convention(block) (AnyObject, UInt32, NSString?, UInt32) -> Void = { [weak self] _, id, text, _ in
            self?.note("went \(id) " + (text.map { String($0) } ?? ""))
        }
        let onWaits: @convention(block) (AnyObject, NSString?, UInt32) -> Void = { [weak self] _, text, _ in
            self?.note("waits " + (text.map { String($0) } ?? ""))
        }
        installed.append((went, method_setImplementation(went, imp_implementationWithBlock(onWent))))
        installed.append((waits, method_setImplementation(waits, imp_implementationWithBlock(onWaits))))
    }

    var calls: [String] {
        lock.lock()
        defer { lock.unlock() }
        return said
    }

    private func note(_ call: String) {
        lock.lock()
        said.append(call)
        lock.unlock()
    }

    /// Puts the methods back as they were.
    func remove() {
        for (method, original) in installed {
            method_setImplementation(method, original)
        }
        installed = []
    }
}
