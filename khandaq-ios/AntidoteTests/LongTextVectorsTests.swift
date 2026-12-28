// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, docs/LONG-TEXTS.md): what objcTox makes of a long text between two people, against the cases the
 clients share, read from the repository (tools/long-texts/long_text_vectors.json), never from a copy: how a text goes
 by what the friend's keepalive (185) said, what a keepalive says, the chunks of a long text (182) a sender writes and a
 receiver takes or drops, and the edits of version 1 and 2 (186) a sender writes and a receiver takes. And what the app
 makes of one (AirTextLimit): where it cuts a text into messages, and what the counter under the field says. KHANDAQ
 (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.2): and where it cuts a text to a group into messages and their parts.
 */
final class LongTextVectorsTests: XCTestCase {
    func testTheNumbersAreThoseOfTheClient() throws {
        let vectors = try LongTextVectors.load()
        let person = try LongTextVectors.object(vectors["person"])
        XCTAssertEqual(try LongTextVectors.int(person["messageBytes"]), Int(kOCTFriendKeepaliveMessageBytes))
        XCTAssertEqual(try LongTextVectors.int(person["graceMs"]), Int(kOCTFriendKeepaliveGraceMs))
        XCTAssertEqual(try LongTextVectors.int(person["keepaliveMs"]), Int(kOCTFriendKeepaliveIntervalMs))
        XCTAssertEqual(try LongTextVectors.int(person["chunkSend"]), Int(kOCTMessageChunkSendBytes))
        XCTAssertEqual(try LongTextVectors.int(person["chunkPayloadMax"]), Int(kOCTMessageChunkBytesMax))
        XCTAssertEqual(try LongTextVectors.int(person["chunkCountMax"]), Int(kOCTMessageChunkCountMax))
        XCTAssertEqual(try LongTextVectors.int(person["chunkedBytesMax"]), Int(kOCTMessageChunkPayloadBytesMax))
        XCTAssertEqual(try LongTextVectors.int(person["assembliesPerFriend"]), Int(kOCTMessageChunkAssembliesPerFriend))
        XCTAssertEqual(try LongTextVectors.int(person["assembliesAll"]), Int(kOCTMessageChunkAssembliesAll))
        XCTAssertEqual(try LongTextVectors.int(person["assemblyBytesAll"]), Int(kOCTMessageChunkHeldBytesMax))
        XCTAssertEqual(try LongTextVectors.int(person["assemblyIdleMs"]), Int(kOCTMessageChunkAssemblyIdleMs))
        // A chunk's header and its most fill a custom packet of toxcore, 1373 bytes.
        XCTAssertEqual(Int(kOCTMessageChunkHeaderBytes + kOCTMessageChunkBytesMax), 1373)

        let edit = try LongTextVectors.object(vectors["edit"])
        XCTAssertEqual(try LongTextVectors.int(edit["v1Bytes"]), Int(kOCTFriendEditV1Bytes))
        XCTAssertEqual(try LongTextVectors.int(edit["v2Slice"]), Int(kOCTFriendEditSliceBytes))
        XCTAssertEqual(try LongTextVectors.int(edit["v2CountMax"]), Int(kOCTFriendEditCountMax))
        XCTAssertEqual(try LongTextVectors.int(edit["assembliesPerFriend"]), Int(kOCTFriendEditAssembliesPerFriend))
        XCTAssertEqual(try LongTextVectors.int(edit["assembliesAll"]), Int(kOCTFriendEditAssembliesAll))
        XCTAssertEqual(try LongTextVectors.int(edit["assemblyIdleMs"]), Int(kOCTFriendEditAssemblyIdleMs))
        XCTAssertEqual(Int(kOCTFriendEditTextBytesMax), Int(kOCTFriendEditSliceBytes * kOCTFriendEditCountMax))
        XCTAssertEqual(Int(kOCTFriendEditV2HeaderBytes + kOCTFriendEditSliceBytes), 1373)
    }

    func testTheCutAndTheCounterAreThoseOfTheClient() throws {
        let vectors = try LongTextVectors.load()
        XCTAssertEqual(try LongTextVectors.int(vectors["limit"]), AirTextLimit.units)
        let left = try LongTextVectors.int(vectors["counterLeft"])
        let roomy = String(repeating: "x", count: AirTextLimit.units - left - 1)
        XCTAssertNil(AirTextLimit.counter(of: roomy, edit: false), "the counter shows before \(left) are left")
        XCTAssertEqual(AirTextLimit.counter(of: roomy + "x", edit: false), .left(left))
        // Each kind of unit a cut looks for is the reference's, and no other unit of the plane is.
        let kinds: [(String, (UInt16) -> Bool)] = [("lineBreaks", AirTextLimit.isLineBreak), ("spaces", AirTextLimit.isSpace),
                                                   ("stops", AirTextLimit.isStop), ("fullStops", AirTextLimit.isFullStop),
                                                   ("closers", AirTextLimit.isCloser)]
        for (kind, holds) in kinds {
            let units = Set(try LongTextVectors.strings(vectors[kind]).map { try XCTUnwrap(UInt16($0, radix: 16), kind) })
            XCTAssertFalse(units.isEmpty, kind)
            let held = (0 ... 0xFFFF).filter { holds(UInt16($0)) }.map { UInt16($0) }
            XCTAssertEqual(Set(held), units, kind)
        }
    }

    func testEveryTextIsCutWhereTheReferenceCutsIt() throws {
        let cases = try LongTextVectors.cases("cuts")
        XCTAssertEqual(cases.count, 40)
        for c in cases {
            let head = c["head"] as? String ?? ""
            let got = AirTextLimit.ranges(of: head + (try LongTextVectors.textOf(c)), headUnits: head.utf16.count,
                                          limit: try LongTextVectors.int(c["limit"]))
            let expected = try XCTUnwrap(c["ranges"] as? [[Int]], LongTextVectors.name(c))
            XCTAssertEqual(got.map { [$0.lowerBound, $0.upperBound] }, expected, LongTextVectors.name(c))
        }
    }

    func testEveryCounterSaysWhatTheReferenceSays() throws {
        let cases = try LongTextVectors.cases("counter")
        XCTAssertEqual(cases.count, 14)
        for c in cases {
            let head = c["head"] as? String ?? ""
            let said = AirTextLimit.counter(of: head + (try LongTextVectors.textOf(c)), headUnits: head.utf16.count,
                                            edit: try LongTextVectors.bool(c["edit"]))
            let expected: AirTextLimit.Counter?
            switch c["shows"] as? String {
                case "left"?:
                    expected = .left(try LongTextVectors.int(c["n"]))
                case "messages"?:
                    expected = .messages(try LongTextVectors.int(c["n"]))
                case "over"?:
                    expected = .over(try LongTextVectors.int(c["n"]))
                default:
                    XCTAssertTrue(c["shows"] is NSNull, LongTextVectors.name(c))
                    expected = nil
            }
            XCTAssertEqual(said, expected, LongTextVectors.name(c))
        }
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.2): the room of a part of a group and the floor of its
    /// cut are the client's.
    func testTheNumbersOfAGroupAreThoseOfTheClient() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        XCTAssertEqual(try LongTextVectors.int(group["partBytes"]), Int(kOCTToxGroupMaxMessageLength))
        XCTAssertEqual(try LongTextVectors.int(group["partBytes"]), AirGroupComposeLimit.bytes)
        XCTAssertEqual(try LongTextVectors.int(group["partFloor"]), AirTextLimit.groupPartFloor)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1 and 7.2): every text to a group goes as the messages the
    /// reference cuts it into, each in the parts it cuts, in bytes of the message's UTF-8; in a topic a part holds the
    /// bytes of its block less, the room the field passes there (AirGroupComposeLimit.room(inTopic:), GRP-16). It fails
    /// once, with every case it differs on and both cuts.
    func testEveryGroupTextIsCutWhereTheReferenceCutsIt() throws {
        let room = try LongTextVectors.int(try LongTextVectors.object(try LongTextVectors.load()["group"])["partBytes"])
        XCTAssertEqual(room, AirGroupComposeLimit.room(inTopic: nil))
        let cases = try LongTextVectors.cases("groupTexts")
        XCTAssertEqual(cases.count, 23)
        var differ: [String] = []
        for c in cases {
            let head = c["head"] as? String ?? ""
            let text = head + (try LongTextVectors.textOf(c))
            // The block of a topic opens every part (docs/DESIGN-group-topics.md 12.2): "[KQ|t|", its id and "]\n".
            let partRoom = AirGroupComposeLimit.room(inTopic: c["topic"] as? String)
            let got = Self.groupCut(of: text, AirTextLimit.groupMessages(of: text, headUnits: head.utf16.count,
                                                                         room: partRoom))
            var expected: [String] = []
            for message in try XCTUnwrap(c["messages"] as? [[String: Any]], LongTextVectors.name(c)) {
                let range = try XCTUnwrap(message["range"] as? [Int], LongTextVectors.name(c))
                let parts = try XCTUnwrap(message["parts"] as? [[Int]], LongTextVectors.name(c))
                expected.append("\(range) \(parts)")
            }
            if got != expected {
                differ.append("\(LongTextVectors.name(c)): \(got), the reference \(expected)")
            }
        }
        XCTAssertTrue(differ.isEmpty,
                      "\(differ.count) of \(cases.count) cut otherwise:\n" + differ.joined(separator: "\n"))
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the numbers of a map are the client's: the id of its packet,
    /// the parts it names, the bytes of a part and of a whole, and its length, 106 bytes and two a part.
    func testTheNumbersOfAMapAreThoseOfTheClient() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        XCTAssertEqual(Int(kOCTGroupWholeMapPacketId), 0x6E)
        XCTAssertEqual(try LongTextVectors.int(group["mapCountMin"]), Int(kOCTGroupWholeMapCountMin))
        XCTAssertEqual(try LongTextVectors.int(group["mapCountMax"]), Int(kOCTGroupWholeMapCountMax))
        XCTAssertEqual(try LongTextVectors.int(group["partBytes"]), Int(kOCTGroupWholeMapPartBytesMax))
        XCTAssertEqual(try LongTextVectors.int(group["wholeBytesMax"]), Int(kOCTGroupWholeMapWholeBytesMax))
        XCTAssertEqual(Int(OCTGroupWholeMap.length(count: 2)), 110)
        XCTAssertEqual(Int(OCTGroupWholeMap.length(count: 16)), 138)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3): the map a sender writes for the parts of a whole, byte for
    /// byte the reference's: what its author signs after the group and its key (OCTGroupWholeMap.signedBytes), the
    /// pre-image of the signature (preimage) and the packet (packet), signed with the author's seed of the reference.
    /// Ed25519 signs the same bytes with the same seed the same way, so a packet signed here is the reference's. Every
    /// case is written before the test says anything: a failure names every case that differs, not the first alone.
    func testASenderWritesTheMapsOfTheReference() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        let groupId = try LongTextVectors.data(group["groupId"])
        let members = try LongTextVectors.object(group["members"])
        let cases = try LongTextVectors.cases("mapWrites")
        XCTAssertEqual(cases.count, 3)
        var differ: [String] = []
        for c in cases {
            let member = try LongTextVectors.object(members[try LongTextVectors.string(c["author"])])
            let author = try LongTextVectors.data(member["key"])
            // libsodium's secret key of Ed25519: the seed, then its public half.
            let secret = try LongTextVectors.data(member["seed"]) + (try LongTextVectors.data(member["hsk"]))
            var parts: [Data] = []
            for piece in try XCTUnwrap(c["parts"] as? [[Any]], LongTextVectors.name(c)) {
                let words = String(repeating: try LongTextVectors.string(piece.first),
                                   count: try LongTextVectors.int(piece.last))
                parts.append(Data(words.utf8))
            }
            let signed = OCTGroupWholeMap.signedBytes(of: parts)
            let preimage = signed.flatMap {
                OCTGroupWholeMap.preimage(groupId: groupId, authorKey: author, signedBytes: $0)
            }
            let signature = preimage.flatMap { OCTNgcHistSigSign($0, secret) }
            var packet: Data?
            if let signed = signed, let signature = signature {
                packet = OCTGroupWholeMap.packet(signedBytes: signed, signature: signature)
            }
            let expected = try LongTextVectors.string(c["packet"])
            var wrong: [String] = []
            if preimage.map(LongTextVectors.hex) != (try LongTextVectors.string(c["preimage"])) {
                wrong.append("pre-image \(preimage.map(LongTextVectors.hex) ?? "none")")
            }
            if packet.map(LongTextVectors.hex) != expected {
                wrong.append("packet \(packet.map(LongTextVectors.hex) ?? "none")")
            }
            if Int(OCTGroupWholeMap.length(count: .init(parts.count))) != expected.utf8.count / 2 {
                wrong.append("length \(OCTGroupWholeMap.length(count: .init(parts.count)))")
            }
            if !wrong.isEmpty {
                differ.append("\(LongTextVectors.name(c)):\n  " + wrong.joined(separator: "\n  "))
            }
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(cases.count) differ:\n" + differ.joined(separator: "\n"))
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.3 and 7.4 rules 1 and 2): what a receiver reads of a packet
    /// 02 6E, as the reference reads it: one of a bad form reads as none (OCTGroupWholeMap.read), one of a good form
    /// gives the bytes of the parts and the SHA-256 of the whole, and its signature verifies, or not, with the key
    /// member A announced in the group (verifies). Version 1 is no map at all (isWholeMap). Every case is read before
    /// the test says anything.
    func testAReceiverReadsTheMapsAsTheReferenceDoes() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        let groupId = try LongTextVectors.data(group["groupId"])
        let a = try LongTextVectors.object(try LongTextVectors.object(group["members"])["A"])
        let author = try LongTextVectors.data(a["key"])
        let signingKey = try LongTextVectors.data(a["hsk"])
        let cases = try LongTextVectors.cases("mapReads")
        XCTAssertEqual(cases.count, 15)
        var differ: [String] = []
        var maps = 0
        var read = 0
        var verified = 0
        for c in cases {
            let packet = try LongTextVectors.data(c["packet"])
            let map = OCTGroupWholeMap.isWholeMap(packet)
            let got = OCTGroupWholeMap.read(packet)
            let verifies = got.map { OCTGroupWholeMap.verifies($0, groupId: groupId, authorKey: author,
                                                               signingKey: signingKey) } ?? false
            maps += map ? 1 : 0
            read += got == nil ? 0 : 1
            verified += verifies ? 1 : 0
            let said = got.map {
                "\($0.lengths.map { $0.intValue }) \(LongTextVectors.hex($0.sha)) \(verifies)"
            } ?? "none"
            var want = "none"
            if let reads = c["reads"] as? [String: Any] {
                let lengths = try XCTUnwrap(reads["lengths"] as? [Int], LongTextVectors.name(c))
                let sha = try LongTextVectors.string(reads["sha"])
                want = "\(lengths) \(sha) \(try LongTextVectors.bool(c["verifies"]))"
            }
            if said != want || map == (c["why"] as? String == "version 1") {
                differ.append("\(LongTextVectors.name(c)): \(said)\(map ? "" : " (no map)"), the reference \(want)")
            }
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(cases.count) differ:\n" + differ.joined(separator: "\n"))
        XCTAssertEqual(maps, 14, "all but version 1")
        XCTAssertEqual(read, 4, "a map, a signature that does not verify, another member's, the most bytes")
        XCTAssertEqual(verified, 1, "the map alone")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): the numbers of a receiver are the client's: the maps of one
    /// member and of a group that wait at most, and how long each waits.
    func testTheNumbersOfAReceiverAreThoseOfTheClient() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        XCTAssertEqual(try LongTextVectors.int(group["mapsPerMember"]), Int(kOCTGroupWholeReceiverMapsPerMember))
        XCTAssertEqual(try LongTextVectors.int(group["mapsPerGroup"]), Int(kOCTGroupWholeReceiverMapsPerGroup))
        XCTAssertEqual(try LongTextVectors.int(group["mapWaitMs"]), Int(kOCTGroupWholeReceiverMapWaitMs))
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of a whole as a member serves it with the history,
    /// the private 02 6E, byte for byte the reference's (relayedWrites): the author's map as it came, the author's key
    /// and the message id of each part (OCTGroupWholeRelayed.packet). With an id short, an id or a key of another
    /// form, or a map that is none, there is none.
    func testAServerWritesTheMapsOfTheHistoryOfTheReference() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        let members = try LongTextVectors.object(group["members"])
        let cases = try LongTextVectors.cases("relayedWrites")
        XCTAssertEqual(cases.count, 1)
        let c = try XCTUnwrap(cases.first)
        let map = try LongTextVectors.data(c["map"])
        let member = try LongTextVectors.object(members[try LongTextVectors.string(c["author"])])
        let author = try LongTextVectors.string(member["key"])
        let ids = try LongTextVectors.strings(c["ids"])
        let got = OCTGroupWholeRelayed.packet(map: map, author: author, ids: ids).map(LongTextVectors.hex) ?? "none"
        XCTAssertEqual(got, try LongTextVectors.string(c["packet"]), LongTextVectors.name(c))
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map, author: author, ids: Array(ids.prefix(2))), "an id short")
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map, author: author, ids: [ids[0], ids[1], "0000003"]),
                     "an id of 7 digits")
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map, author: author, ids: [ids[0], ids[1], "0000000g"]),
                     "an id that is no hex")
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map, author: author, ids: [ids[0], ids[1], "000003"]),
                     "an id of 3 bytes")
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map, author: String(author.dropFirst(2)), ids: ids),
                     "a key short")
        XCTAssertNil(OCTGroupWholeRelayed.packet(map: map.dropLast(), author: author, ids: ids), "a map that is none")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): what a member reads of a map of the history (relayedReads),
    /// as the reference reads it (OCTGroupWholeRelayed.read): the author's map read as on the group (7.3, rule 1),
    /// then the author's key and one id for each part, no fewer and no more. Every case is read before the test says
    /// anything.
    func testAMemberReadsTheMapsOfTheHistoryAsTheReferenceDoes() throws {
        let cases = try LongTextVectors.cases("relayedReads")
        XCTAssertEqual(cases.count, 5)
        var differ: [String] = []
        var read = 0
        for c in cases {
            let packet = try LongTextVectors.data(c["packet"])
            var said = "none"
            if let got = OCTGroupWholeRelayed.read(packet) {
                read += 1
                let lengths = got.says.lengths.map { $0.intValue }
                let size = Int(OCTGroupWholeMap.length(count: UInt(lengths.count)))
                said = "\(lengths) \(got.author) \(got.ids)"
                    + (got.map == packet.prefix(size) ? "" : " (another map)")
            }
            var want = "none"
            if let reads = c["reads"] as? [String: Any] {
                let lengths = try XCTUnwrap(reads["lengths"] as? [Int], LongTextVectors.name(c))
                want = "\(lengths) \(try LongTextVectors.string(reads["author"])) "
                    + "\(try LongTextVectors.strings(reads["ids"]))"
            }
            if said != want {
                differ.append("\(LongTextVectors.name(c)): \(said), the reference \(want)")
            }
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(cases.count) differ:\n" + differ.joined(separator: "\n"))
        XCTAssertEqual(read, 1, "the map, its author's key and an id for each part")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): what a member shows of a run of maps (02 6E) and texts of a
    /// group, and what it notifies, as the reference's receiver does (wholeRuns). OCTGroupWholeReceiver takes each map
    /// and each text of a run in its order and at its time, with the keys of the members the case knows in the group,
    /// and the test keeps the rows as the receive path keeps them on Android: a copy of a text here, its id and its
    /// words, is dropped before the receiver as the dedup of the live path drops it (j13); every other text is a row in
    /// the order it came; the rows of a whole are one message where its first stands. A map of the history (7.5) goes
    /// to OCTGroupWholeRelayed, which looks for its texts among the rows of the run, and a row of the history is a row
    /// as the receive path keeps it, a copy of one here the one here, and then goes to OCTGroupWholeRelayed, which
    /// notifies nothing; the receiver ends its maps past their 60 s first, as the reference does at each event. The
    /// signed copy of a row of the history (02 02) is no row and makes no map look: GroupWholeLiveTests plays it
    /// through the submanager. The runs of a delete or an edit (j15, j16, j25, j26) play through the paths of a delete
    /// and an edit (GroupWholeLiveTests). Every run is played before the test says anything.
    func testAReceiverShowsAndNotifiesTheRunsOfTheReference() throws {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        let groupId = try LongTextVectors.string(group["groupId"])
        let members = try LongTextVectors.object(group["members"])
        let cases = try LongTextVectors.cases("wholeRuns")
        XCTAssertEqual(cases.count, 35)
        let later = ["j15", "j16", "j25", "j26"]
        var notPlayed: [String] = []
        var differ: [String] = []
        var how = ""
        for c in cases {
            let name = try LongTextVectors.string(c["name"])
            guard !later.contains(name) else {
                notPlayed.append(name)
                continue
            }
            var keys: [String: Data] = [:]
            for label in try LongTextVectors.strings(c["known"]) {
                let member = try LongTextVectors.object(members[label])
                let key = try LongTextVectors.string(member["key"]).uppercased()
                keys[key] = try LongTextVectors.data(member["hsk"])
            }
            let known = keys
            let receiver = OCTGroupWholeReceiver(groupId: groupId, signingKey: { known[$0.uppercased()] })
            let run = WholeRun(receiver: receiver, groupId: groupId, members: members, known: known)
            for event in try XCTUnwrap(c["events"] as? [[String: Any]], LongTextVectors.name(c)) {
                try run.play(event)
            }
            var wantShown: [String] = []
            for shown in try XCTUnwrap(c["shown"] as? [[String: Any]], LongTextVectors.name(c)) {
                let from = try LongTextVectors.string(shown["from"])
                let ids = try LongTextVectors.strings(shown["ids"])
                let words = try LongTextVectors.string(shown["words"])
                wantShown.append("\(from) \(WholeRun.list(ids)) \(words)")
            }
            var wantNotified: [String] = []
            for notified in try XCTUnwrap(c["notified"] as? [[String: Any]], LongTextVectors.name(c)) {
                let at = try LongTextVectors.int(notified["at"])
                let ids = try LongTextVectors.strings(notified["ids"])
                wantNotified.append("\(at) \(WholeRun.list(ids))")
            }
            let shown = run.shown()
            if shown != wantShown || run.notified != wantNotified {
                differ.append(name)
                how += "\n\(LongTextVectors.name(c))\n  shown expected \(wantShown)\n  but was        \(shown)"
                    + "\n  notified expected \(wantNotified)\n  but was           \(run.notified)"
            }
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) of \(cases.count - notPlayed.count) runs differ: "
                      + differ.joined(separator: " ") + how)
        XCTAssertEqual(notPlayed, later, "the runs of a delete and an edit play through their paths")
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): what opens a text of ours to a group before its words is its
    /// head (AirTextLimit.groupHead): the header of a reply and the block of the members it mentions, else the header
    /// lines of a forward; and a text that waited whole goes in the parts of one message the reference cuts
    /// (groupParts(ofWaiting:)), that head whole in the first. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2
    /// rules 2 and 3): a text of a topic waits with its block, and each of its parts opens with the block, the parts
    /// cut from the words after it. It fails once, with every case it differs on.
    func testATextThatWaitedGoesInThePartsTheReferenceCuts() throws {
        let cases = try LongTextVectors.cases("groupTexts")
        XCTAssertEqual(cases.count, 23)
        var differ: [String] = []
        var waited = 0
        for c in cases {
            let head = c["head"] as? String ?? ""
            let text = head + (try LongTextVectors.textOf(c))
            if AirTextLimit.groupHead(of: text) != head.utf16.count {
                differ.append("\(LongTextVectors.name(c)): a head of \(AirTextLimit.groupHead(of: text)) units, the "
                              + "reference \(head.utf16.count)")
            }
            let messages = try XCTUnwrap(c["messages"] as? [[String: Any]], LongTextVectors.name(c))
            guard messages.count == 1 else {
                // A text that waits whole is one message: each message of a text waits as its own.
                continue
            }
            waited += 1
            let block = (c["topic"] as? String).map { "[KQ|t|\($0)]\n" } ?? ""
            var at = 0
            var got: [[Int]] = []
            for part in AirTextLimit.groupParts(ofWaiting: block + text) {
                guard part.hasPrefix(block) else {
                    differ.append("\(LongTextVectors.name(c)): a part does not open with the block of its topic")
                    break
                }
                let bytes = part.utf8.count - block.utf8.count
                got.append([at, at + bytes])
                at += bytes
            }
            let expected = try XCTUnwrap(messages.first?["parts"] as? [[Int]], LongTextVectors.name(c))
            if got != expected || at != text.utf8.count {
                differ.append("\(LongTextVectors.name(c)): \(got), the reference \(expected)")
            }
        }
        let header = "\u{21AA} Forwarded from Amina\n"
        let forward = header + String(repeating: "word ", count: 300)
        if AirTextLimit.groupHead(of: forward) != header.utf16.count {
            differ.append("a forward: a head of \(AirTextLimit.groupHead(of: forward)) units, its header lines "
                          + "\(header.utf16.count)")
        }
        XCTAssertEqual(waited, 22)
        XCTAssertTrue(differ.isEmpty, "\(differ.count) differ:\n" + differ.joined(separator: "\n"))
    }

    func testEveryMessageGoesAsTheReferenceSays() throws {
        let cases = try LongTextVectors.cases("goes")
        XCTAssertEqual(cases.count, 12)
        for c in cases {
            let goes = OCTFriendKeepalive.goes(bytes: UInt(try LongTextVectors.int(c["bytes"])),
                                               online: try LongTextVectors.bool(c["online"]),
                                               onlineMs: Int64(try LongTextVectors.int(c["onlineMs"])),
                                               live: LongTextVectors.said(c["live"]),
                                               remembered: LongTextVectors.said(c["remembered"]))
            XCTAssertEqual(Self.word(goes), c["goes"] as? String, LongTextVectors.name(c))
        }
    }

    func testEveryKeepaliveSaysWhatTheReferenceReads() throws {
        let cases = try LongTextVectors.cases("keepalive")
        XCTAssertEqual(cases.count, 6)
        for c in cases {
            let packet = try LongTextVectors.data(c["hex"])
            XCTAssertEqual(OCTFriendKeepalive.saysReassembles(packet), try LongTextVectors.bool(c["reassembles"]),
                           LongTextVectors.name(c))
        }
        XCTAssertEqual(LongTextVectors.hex(OCTFriendKeepalive.packet()), "B901", "ours says that we put chunks together")
    }

    func testASenderWritesTheChunksOfTheReference() throws {
        let cases = try LongTextVectors.cases("chunkWrites")
        XCTAssertEqual(cases.count, 2)
        for c in cases {
            let packets = try XCTUnwrap(OCTMessageChunks.packets(hash: try LongTextVectors.data(c["hash"]),
                                                                 sent: UInt32(try LongTextVectors.int(c["sent"])),
                                                                 text: try LongTextVectors.string(c["text"]),
                                                                 chunkBytes: UInt(try LongTextVectors.int(c["chunk"]))),
                                        LongTextVectors.name(c))
            XCTAssertEqual(packets.map(LongTextVectors.hex), try LongTextVectors.strings(c["packets"]),
                           LongTextVectors.name(c))
        }
    }

    func testAReceiverTakesTheTextsOfTheReference() throws {
        let cases = try LongTextVectors.cases("chunkReads")
        XCTAssertEqual(cases.count, 6)
        for c in cases {
            var expected: [String] = []
            for text in try XCTUnwrap(c["texts"] as? [[String: Any]], LongTextVectors.name(c)) {
                let hash = try LongTextVectors.string(text["hash"])
                let sent = try LongTextVectors.int(text["sent"])
                let words = try LongTextVectors.string(text["text"])
                expected.append("\(hash) \(sent) \(words)")
            }
            XCTAssertEqual(try Self.take(try LongTextVectors.strings(c["packets"])), expected, LongTextVectors.name(c))
        }
    }

    func testAReceiverTakesNothingOfWhatTheReferenceDrops() throws {
        let cases = try LongTextVectors.cases("chunkDrops")
        XCTAssertEqual(cases.count, 9)
        for c in cases {
            XCTAssertEqual(try Self.take(try LongTextVectors.strings(c["packets"])), [], LongTextVectors.name(c))
        }
    }

    func testASenderWritesTheEditsOfTheReference() throws {
        let cases = try LongTextVectors.cases("editWrites")
        XCTAssertEqual(cases.count, 7)
        for c in cases {
            let name = LongTextVectors.name(c)
            let text = try LongTextVectors.textOf(c)
            let packets = OCTEditSlices.packets(hash: try LongTextVectors.data(c["hash"]),
                                                editTime: UInt32(try LongTextVectors.int(c["editTime"])), text: text)
            if c["version"] is NSNull {
                XCTAssertNil(packets, name)
                XCTAssertEqual(try LongTextVectors.int(c["packets"]), 0, name)
                continue
            }
            let written = try XCTUnwrap(packets, name)
            let utf8 = Array(text.utf8)
            var expected: [String] = []
            for slice in try XCTUnwrap(c["slices"] as? [[String: Any]], name) {
                let head = try LongTextVectors.string(slice["head"])
                let from = try LongTextVectors.int(slice["from"])
                let bytes = try LongTextVectors.int(slice["bytes"])
                expected.append(head + LongTextVectors.hex(Data(utf8[from ..< from + bytes])))
            }
            XCTAssertEqual(written.count, try LongTextVectors.int(c["packets"]), name)
            let version = try LongTextVectors.int(c["version"])
            for packet in written {
                XCTAssertEqual(Int(packet[packet.startIndex + 3]), version, name)
            }
            XCTAssertEqual(written.map(LongTextVectors.hex), expected, name)
        }
    }

    func testAReceiverTakesTheEditsOfTheReference() throws {
        let cases = try LongTextVectors.cases("editReads")
        XCTAssertEqual(cases.count, 12)
        for c in cases {
            let slices = OCTEditSliceAssembler()
            var taken: [String] = []
            for packet in try LongTextVectors.strings(c["packets"]) {
                if let edit = slices.take(packet: try LongTextVectors.data(packet), friendNumber: 5, atMs: 0) {
                    taken.append("\(edit.version) \(edit.msgv3HashHex) \(edit.editTime) \(edit.text)")
                }
            }
            var expected: [String] = []
            for edit in try XCTUnwrap(c["edits"] as? [[String: Any]], LongTextVectors.name(c)) {
                let version = try LongTextVectors.int(edit["version"])
                let hash = try LongTextVectors.string(edit["hash"])
                let editTime = try LongTextVectors.int(edit["editTime"])
                let words = try LongTextVectors.string(edit["text"])
                expected.append("\(version) \(hash) \(editTime) \(words)")
            }
            XCTAssertEqual(taken, expected, LongTextVectors.name(c))
        }
    }

    // MARK: - Helpers

    /// A cut of `text` to a group as the vectors write one: the range of each message in units of the text, then its
    /// parts in bytes of the message's UTF-8, as toxcore gets them.
    private static func groupCut(of text: String, _ messages: [AirTextLimit.GroupCut]) -> [String] {
        let whole = text as NSString
        return messages.map { message in
            func byte(_ unit: Int) -> Int {
                let length = unit - message.range.lowerBound
                return whole.substring(with: NSRange(location: message.range.lowerBound, length: length))
                    .lengthOfBytes(using: .utf8)
            }
            let parts = message.parts.map { [byte($0.lowerBound), byte($0.upperBound)] }
            return "\([message.range.lowerBound, message.range.upperBound]) \(parts)"
        }
    }

    /// What a receiver takes of `packets`, fed in their order from one friend: "HASH sent text" each.
    private static func take(_ packets: [String]) throws -> [String] {
        let chunks = OCTMessageChunkAssembler()
        var taken: [String] = []
        for packet in packets {
            if let text = chunks.take(packet: try LongTextVectors.data(packet), friendNumber: 5, atMs: 0) {
                taken.append("\(text.msgv3HashHex) \(text.sent) \(text.text)")
            }
        }
        return taken
    }

    private static func word(_ goes: OCTLongTextGoes) -> String {
        switch goes {
        case .one:
            return "one"
        case .chunks:
            return "chunks"
        case .waits:
            return "waits"
        case .parts:
            return "parts"
        @unknown default:
            return "unknown"
        }
    }
}

/**
 KHANDAQ (task 50, docs/LONG-TEXTS.md 4): objcTox's side of a long text between two people, with the bytes Android sends.
 OCTTox's receive path reads a keepalive (185) of any length, one byte too, and tells its word to the profile only when it
 is new; a keepalive is no event of the core. A text whose last chunk came is taken as a msgV3 text, with its hash and
 time, and its receipt goes; a copy that comes again is one row with its receipt again. An edit of version 2 is taken once
 its last slice came. Our keepalive goes at once over a link, then every 30 s, from the loop that runs toxcore alone.
 What a receiver holds meanwhile: four texts being put together for a friend and 24 in all, 1 MiB of one and 8 MiB of
 all, a text fed nothing for longer than 120 s dropped; two edits for a friend and 16 in all, one fed nothing
 for 60 s dropped.
 */
final class LongTextReceiveTests: XCTestCase {
    private let friendKey = String(repeating: "E7", count: 32)
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chat: OCTChat?
    private var receiver: NSObject?
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?

    override func tearDown() {
        writes?.remove()
        writes = nil
        if let queue = receiver?.value(forKey: "sendMessageQueue") as? OperationQueue {
            queue.cancelAllOperations()
            queue.isSuspended = false
        }
        receiver = nil
        kept = []
        chat = nil
        realmManager = nil
        OCTProfileDefaults.spaceStore = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    /// A keepalive of one byte says no: it is read, not dropped as a packet of one byte is. Its word goes to the profile
    /// when it is the first on the link or differs from the one before it.
    func testAKeepaliveOfAnyLengthIsReadAndOnlyANewWordIsTold() throws {
        let sink = LongTextSink()
        let tox = StandInTox(delegate: sink)
        let packets = try LongTextVectors.cases("keepalive").map { try LongTextVectors.data($0["hex"]) }
        // B901 yes, B900 no, B9 no, B90103 yes, B902 no, B9FF yes.
        XCTAssertEqual(packets.map(LongTextVectors.hex), ["B901", "B900", "B9", "B90103", "B902", "B9FF"])
        feed(tox, packets + [Data([0xB9, 0x01]), Data([0xB9])])
        XCTAssertEqual(sink.calls, ["keepalive 5 true", "keepalive 5 false", "keepalive 5 true", "keepalive 5 false",
                                    "keepalive 5 true", "keepalive 5 false"])
    }

    /// A keepalive holds no pace of toxcore in the background: a friend's every 30 s would hold it as long as they are
    /// online. What it said is kept for the link; a chunk is an event of the core as any packet of a person is.
    func testAKeepaliveIsNoEventOfTheCoreAndWhatItSaidIsKeptForTheLink() throws {
        let tox = try Self.offlineTox()
        let core = tox.iterationIntervalMs()
        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)

        feed(tox, [Data([0xB9, 0x01])])
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "a keepalive held toxcore's pace")
        XCTAssertEqual(tox.keepalive.live(friendNumber: 5)?.boolValue, true)
        feed(tox, [Data([0xB9])])
        XCTAssertEqual(tox.keepalive.live(friendNumber: 5)?.boolValue, false, "a keepalive of one byte says no")
        XCTAssertNil(tox.keepalive.live(friendNumber: 6))

        tox.keepalive.friendNumber(5, linkUp: false, atMs: OCTFriendKeepalive.nowMs())
        XCTAssertNil(tox.keepalive.live(friendNumber: 5), "what a keepalive said goes with the link")

        feed(tox, try chunks(of: "Salam", hash: 1))
        XCTAssertEqual(tox.iterationIntervalMs(), core, "a chunk is an event of the core")
    }

    /// The last chunk of a text: its words, hash and time go on as a msgV3 text of the friend, then its receipt.
    /// A chunk's acknowledgement (183) is read by nobody.
    func testATextPutTogetherGoesOnAsAMsgV3TextWithItsReceipt() throws {
        let sink = LongTextSink()
        let tox = StandInTox(delegate: sink)
        let text = Self.longText
        let hash = Self.hash(7)
        let packets = try chunks(of: text, hash: 7)
        XCTAssertEqual(packets.count, 3)

        feed(tox, Array(packets.reversed().dropLast()))
        XCTAssertEqual(sink.calls, [], "a text with its first chunk missing")
        feed(tox, [packets[0], Data([0xB7]) + packets[0].subdata(in: 1 ..< 13)])
        XCTAssertEqual(sink.calls, ["capability 5 true", "message 5 \(hash) 1798106400 \(text)",
                                    "receipt 5 _ \(hash) 1798106400"])
    }

    /// An edit of version 2, its slices in any order: one edit, once the last came.
    func testAnEditOfVersionTwoIsTakenOnceItsLastSliceCame() throws {
        let sink = LongTextSink()
        let tox = StandInTox(delegate: sink)
        let text = String(repeating: "一", count: 4096)
        let packets = try XCTUnwrap(OCTEditSlices.packets(hash: try LongTextVectors.data(Self.hash(9)), editTime: 1_798_110_000,
                                                          text: text))
        XCTAssertEqual(packets.count, 10)
        feed(tox, Array(packets.reversed()))
        XCTAssertEqual(sink.calls, ["edit \(Self.hash(9)) 1798110000 5 \(text)"])
    }

    /// The same text taken twice, as its sender sends it again until the receipt comes: one row of the text in one write,
    /// and its receipt goes each time, through the receipt's own path (the one that writes nothing).
    func testATextPutTogetherTwiceIsOneRowAndItsReceiptGoesEachTime() throws {
        try makeProfile()
        let receiver = try XCTUnwrap(self.receiver)
        let queue = try XCTUnwrap(receiver.value(forKey: "sendMessageQueue") as? OperationQueue)
        queue.isSuspended = true
        let tox = StandInTox(delegate: receiver)
        let packets = try chunks(of: Self.longText, hash: 11)
        let writes = try XCTUnwrap(RealmWrites(), "no write transaction to count")
        self.writes = writes

        feed(tox, packets)
        feed(tox, packets)

        XCTAssertEqual(writes.count, 1, "the text put together was written more than once")
        let rows = try texts()
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows.first?.messageText?.text, Self.longText)
        XCTAssertEqual(rows.first?.messageText?.msgv3HashHex, Self.hash(11))
        XCTAssertEqual(queue.operationCount, 2, "a receipt for each time the text came")
    }

    /// What a keepalive said is kept with the profile by the friend's key, written when it is new.
    func testWhatAKeepaliveSaidIsRememberedByTheKeyOfTheFriend() throws {
        let store = LongTextDefaults()
        OCTProfileDefaults.spaceStore = store
        let chats = OCTSubmanagerChatsImpl()
        let dataSource = KeepaliveDataSource(tox: KeepaliveTox(friendKey: friendKey.lowercased()))
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [chats, dataSource]

        XCTAssertNil(OCTFriendKeepalive.remembered(publicKey: friendKey))
        chats.tox(nil, friendKeepaliveSaysReassembles: true, friendNumber: 5)
        XCTAssertEqual(OCTFriendKeepalive.remembered(publicKey: friendKey)?.boolValue, true)
        XCTAssertEqual(OCTFriendKeepalive.remembered(publicKey: friendKey.lowercased())?.boolValue, true)
        XCTAssertEqual(store.writes, 1)

        chats.tox(nil, friendKeepaliveSaysReassembles: true, friendNumber: 5)
        XCTAssertEqual(store.writes, 1, "the same word again wrote")
        chats.tox(nil, friendKeepaliveSaysReassembles: false, friendNumber: 5)
        XCTAssertEqual(OCTFriendKeepalive.remembered(publicKey: friendKey)?.boolValue, false)
        XCTAssertEqual(store.writes, 2)

        chats.tox(nil, friendKeepaliveSaysReassembles: true, friendNumber: 6)
        XCTAssertEqual(store.writes, 2, "a friend number with no key")
    }

    /// Ours goes at once over a link that came up, then every 30 s, to friends over a link alone: 120 an hour and one more
    /// for each time the link came up. A link up for 10 s with no keepalive of theirs is told once.
    func testOurKeepaliveGoesAtOnceThenEveryThirtySecondsOverALinkAlone() {
        let keepalive = OCTFriendKeepalive()
        let friends: [NSNumber] = [5, 6]
        keepalive.friendNumber(5, linkUp: true, atMs: 0)

        var sent = 0
        var told: [Int64] = []
        var ms: Int64 = 0
        while ms < 3_600_000 {
            let tick = keepalive.tick(atMs: ms, friendNumbers: friends, linked: [5])
            XCTAssertFalse(tick.sendTo.contains(6), "a friend with no link")
            if tick.sendTo.contains(5) {
                sent += 1
                keepalive.sent(friendNumber: 5, atMs: ms)
            }
            if tick.graceOver.contains(5) {
                told.append(ms)
            }
            ms += 1_000
        }
        XCTAssertEqual(sent, 120, "an hour")
        XCTAssertEqual(told, [10_000], "the grace is told once a link")

        keepalive.friendNumber(5, linkUp: false, atMs: ms)
        keepalive.friendNumber(5, linkUp: true, atMs: ms + 500)
        XCTAssertEqual(keepalive.tick(atMs: ms + 500, friendNumbers: friends, linked: [5]).sendTo, [5],
                       "at once on a link that came up again")
        XCTAssertTrue(keepalive.friendNumber(5, saidReassembles: true))
        XCTAssertEqual(keepalive.tick(atMs: ms + 20_000, friendNumbers: friends, linked: [5]).graceOver, [],
                       "a friend whose keepalive came")
        XCTAssertEqual(keepalive.tick(atMs: ms + 20_000, friendNumbers: [6], linked: [6]).sendTo, [6])
        XCTAssertNil(keepalive.live(friendNumber: 5), "a friend no longer among the friends")
    }

    /// Ours goes from the timer of the loop, after its tox_iterate and in the same block, not in a block inside it, and
    /// from nothing else: only while toxcore runs. What else the loop does between the two does not matter here.
    func testOurKeepaliveGoesFromTheLoopOfToxcoreAndFromNothingElse() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent("local_pod_repo/objcTox/Classes/Private/Wrapper/OCTTox.m")
        let source = try String(contentsOf: url, encoding: .utf8)
        let timer = try XCTUnwrap(source.range(of: "\n        dispatch_source_set_event_handler(self.timer, ^{\n"),
                                  "the timer of the loop")
        let end = try XCTUnwrap(source.range(of: "\n        });\n", range: timer.upperBound..<source.endIndex),
                                "the end of its block")
        // The lines of the timer's block at its own depth; those of a block inside it are further in.
        let lines = source[timer.upperBound..<end.lowerBound].components(separatedBy: "\n")
        let iterate = "            tox_iterate(strongSelf.tox, (__bridge void *)self);"
        let ours = "            [strongSelf passKeepalives];"
        let iterated = try XCTUnwrap(lines.firstIndex(of: iterate), "tox_iterate in the block of the timer")
        let sent = try XCTUnwrap(lines.firstIndex(of: ours), "ours in the block of the timer, not in a block inside it")
        XCTAssertLessThan(iterated, sent, "ours goes after tox_iterate")
        XCTAssertEqual(source.components(separatedBy: " passKeepalives]").count, 2, "called once")
    }

    // MARK: - What a receiver holds (docs/LONG-TEXTS.md 4.3 and 6.2, rule 3)

    /// A friend has four texts put together at once: a fifth pushes out theirs fed longest ago, whose last chunk then
    /// makes nothing whole. Another friend's text, fed earlier still, stays.
    func testAFriendHasFourTextsPutTogetherAtOnceAndAFifthPushesOutTheOneFedLongestAgo() {
        let chunks = OCTMessageChunkAssembler()
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 9, index: 0, of: 2), friendNumber: 6, atMs: 0))
        for id in 1 ... 5 {
            XCTAssertNil(chunks.take(packet: Self.chunk(id: UInt8(id), index: 0, of: 2), friendNumber: 5, atMs: Int64(id)))
        }
        XCTAssertEqual(chunks.count, kOCTMessageChunkAssembliesPerFriend + 1)

        for id in 2 ... 5 {
            XCTAssertNotNil(chunks.take(packet: Self.chunk(id: UInt8(id), index: 1, of: 2), friendNumber: 5, atMs: 10),
                            "text \(id)")
        }
        XCTAssertNotNil(chunks.take(packet: Self.chunk(id: 9, index: 1, of: 2), friendNumber: 6, atMs: 10),
                        "the text of another friend went")
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 1, of: 2), friendNumber: 5, atMs: 10),
                     "the text fed longest ago was kept")
    }

    /// Twenty-four texts in all: a new one pushes out the one fed longest ago of its own friend first, else anyone's.
    func testTwentyFourTextsArePutTogetherInAllAndANewOnePushesOutTheOneFedLongestAgo() {
        let chunks = OCTMessageChunkAssembler()
        var ms: Int64 = 0
        for friend in UInt32(1) ... 6 {
            for id in UInt8(1) ... 4 {
                ms += 1
                XCTAssertNil(chunks.take(packet: Self.chunk(id: id, index: 0, of: 2), friendNumber: friend, atMs: ms))
            }
        }
        XCTAssertEqual(chunks.count, kOCTMessageChunkAssembliesAll)

        // A friend with none: anyone's fed longest ago goes, friend 1's first text.
        ms += 1
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 0, of: 2), friendNumber: 7, atMs: ms))
        XCTAssertEqual(chunks.count, kOCTMessageChunkAssembliesAll)
        // Friend 2 with three of theirs: their own fed longest ago goes, not friend 1's second, fed earlier.
        XCTAssertNotNil(chunks.take(packet: Self.chunk(id: 4, index: 1, of: 2), friendNumber: 2, atMs: ms))
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 2, index: 0, of: 2), friendNumber: 7, atMs: ms))
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 5, index: 0, of: 2), friendNumber: 2, atMs: ms))
        XCTAssertEqual(chunks.count, kOCTMessageChunkAssembliesAll)

        XCTAssertNotNil(chunks.take(packet: Self.chunk(id: 2, index: 1, of: 2), friendNumber: 1, atMs: ms),
                        "friend 1's second text went for friend 2's")
        XCTAssertNotNil(chunks.take(packet: Self.chunk(id: 2, index: 1, of: 2), friendNumber: 2, atMs: ms))
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 1, of: 2), friendNumber: 2, atMs: ms),
                     "friend 2's text fed longest ago was kept")
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 1, of: 2), friendNumber: 1, atMs: ms),
                     "the text fed longest ago of all was kept")
    }

    /// A text over 1 MiB is dropped whole, with its bytes; one of 1 MiB is whole.
    func testATextOverAMebibyteIsDroppedWhole() {
        let chunks = OCTMessageChunkAssembler()
        let most = Int(kOCTMessageChunkBytesMax)
        let full = Int(kOCTMessageChunkPayloadBytesMax) / most
        for index in 0 ..< full {
            XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: index, of: full + 1, bytes: most), friendNumber: 5,
                                     atMs: 0))
        }
        XCTAssertEqual(Int(chunks.heldBytes), full * most)
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: full, of: full + 1, bytes: most), friendNumber: 5, atMs: 0))
        XCTAssertEqual(chunks.count, 0, "a text over 1 MiB was kept")
        XCTAssertEqual(chunks.heldBytes, 0)

        for index in 0 ..< full {
            XCTAssertNil(chunks.take(packet: Self.chunk(id: 2, index: index, of: full + 1, bytes: most), friendNumber: 5,
                                     atMs: 0))
        }
        let rest = Int(kOCTMessageChunkPayloadBytesMax) - full * most
        let whole = chunks.take(packet: Self.chunk(id: 2, index: full, of: full + 1, bytes: rest), friendNumber: 5, atMs: 0)
        XCTAssertEqual(whole?.text.utf8.count, Int(kOCTMessageChunkPayloadBytesMax), "a text of 1 MiB was dropped")
        XCTAssertEqual(chunks.heldBytes, 0)
    }

    /// The texts put together hold 8 MiB in all: one that would take them past it is dropped whole, and a chunk that
    /// fits within them is kept.
    func testTheTextsPutTogetherHoldEightMebibytesInAll() {
        let chunks = OCTMessageChunkAssembler()
        let most = Int(kOCTMessageChunkBytesMax)
        let full = Int(kOCTMessageChunkPayloadBytesMax) / most
        for text in 0 ..< 8 {
            for index in 0 ..< full {
                _ = chunks.take(packet: Self.chunk(id: UInt8(text + 1), index: index, of: full + 1, bytes: most),
                                friendNumber: UInt32(1 + text / 4), atMs: 0)
            }
        }
        XCTAssertEqual(chunks.count, 8)
        let held = 8 * full * most
        XCTAssertEqual(Int(chunks.heldBytes), held)
        let room = Int(kOCTMessageChunkHeldBytesMax) - held

        XCTAssertNil(chunks.take(packet: Self.chunk(id: 9, index: 0, of: 2, bytes: room + 1), friendNumber: 3, atMs: 0))
        XCTAssertEqual(chunks.count, 8, "a text past the bytes of all was kept")
        XCTAssertEqual(Int(chunks.heldBytes), held)
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 9, index: 0, of: 2, bytes: room), friendNumber: 3, atMs: 0))
        XCTAssertEqual(chunks.count, 9)
        XCTAssertEqual(chunks.heldBytes, kOCTMessageChunkHeldBytesMax)
    }

    /// A text fed nothing for longer than 120 s is dropped; one fed 120 s ago stays.
    func testATextFedNothingForLongerThanTwoMinutesIsDropped() {
        let chunks = OCTMessageChunkAssembler()
        let idle = kOCTMessageChunkAssemblyIdleMs
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 0, of: 2), friendNumber: 5, atMs: 0))
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 2, index: 0, of: 2), friendNumber: 5, atMs: idle))
        XCTAssertEqual(chunks.count, 2, "a text fed 120 s ago went")

        XCTAssertNil(chunks.take(packet: Self.chunk(id: 3, index: 0, of: 2), friendNumber: 6, atMs: idle + 1))
        XCTAssertEqual(chunks.count, 2, "a text fed nothing for longer than 120 s was kept")
        XCTAssertNil(chunks.take(packet: Self.chunk(id: 1, index: 1, of: 2), friendNumber: 5, atMs: idle + 1))
        XCTAssertNotNil(chunks.take(packet: Self.chunk(id: 2, index: 1, of: 2), friendNumber: 5, atMs: 2 * idle))
    }

    /// Edits of version 2: two put together at once for a friend and sixteen in all, a new one pushing out the one fed
    /// longest ago; one fed nothing for 60 s is dropped.
    func testEditsArePutTogetherTwoForAFriendSixteenInAllForAMinute() throws {
        let slices = OCTEditSliceAssembler()
        var ms: Int64 = 0
        for friend in UInt32(1) ... 8 {
            for time in UInt32(1) ... 2 {
                ms += 1
                XCTAssertNil(slices.take(packet: try Self.slice(0, editTime: time), friendNumber: friend, atMs: ms))
            }
        }
        XCTAssertEqual(slices.count, kOCTFriendEditAssembliesAll)
        ms += 1
        XCTAssertNil(slices.take(packet: try Self.slice(0, editTime: 1), friendNumber: 9, atMs: ms))
        XCTAssertEqual(slices.count, kOCTFriendEditAssembliesAll)
        XCTAssertNotNil(slices.take(packet: try Self.slice(1, editTime: 2), friendNumber: 1, atMs: ms))
        XCTAssertNil(slices.take(packet: try Self.slice(1, editTime: 1), friendNumber: 1, atMs: ms),
                     "the edit fed longest ago of all was kept")

        // Three edits of one friend, with room for more in all: the third pushes out their first.
        let theirs = OCTEditSliceAssembler()
        for time in UInt32(1) ... 3 {
            XCTAssertNil(theirs.take(packet: try Self.slice(0, editTime: time), friendNumber: 5, atMs: Int64(time)))
        }
        XCTAssertEqual(theirs.count, kOCTFriendEditAssembliesPerFriend)
        XCTAssertNotNil(theirs.take(packet: try Self.slice(1, editTime: 2), friendNumber: 5, atMs: 4))
        XCTAssertNotNil(theirs.take(packet: try Self.slice(1, editTime: 3), friendNumber: 5, atMs: 4))
        XCTAssertNil(theirs.take(packet: try Self.slice(1, editTime: 1), friendNumber: 5, atMs: 4),
                     "a friend's edit fed longest ago was kept")

        let idle = kOCTFriendEditAssemblyIdleMs
        let later = OCTEditSliceAssembler()
        XCTAssertNil(later.take(packet: try Self.slice(0, editTime: 1), friendNumber: 5, atMs: 0))
        XCTAssertNil(later.take(packet: try Self.slice(0, editTime: 2), friendNumber: 6, atMs: idle - 1))
        XCTAssertEqual(later.count, 2, "an edit fed less than 60 s ago went")
        XCTAssertNil(later.take(packet: try Self.slice(0, editTime: 3), friendNumber: 7, atMs: idle))
        XCTAssertEqual(later.count, 2, "an edit fed nothing for 60 s was kept")
        XCTAssertNil(later.take(packet: try Self.slice(1, editTime: 1), friendNumber: 5, atMs: idle))
        XCTAssertNotNil(later.take(packet: try Self.slice(1, editTime: 2), friendNumber: 6, atMs: idle))
    }

    // MARK: - Helpers

    /// A chunk by hand: [182][message id: `id` and seven zeros][index u16][count u16], then `bytes` bytes of "a".
    private static func chunk(id: UInt8, index: Int, of count: Int, bytes: Int = 100) -> Data {
        var packet = Data([kOCTMessageChunkPacketId, id, 0, 0, 0, 0, 0, 0, 0])
        packet.append(contentsOf: [UInt8(index >> 8), UInt8(index & 0xFF), UInt8(count >> 8), UInt8(count & 0xFF)])
        packet.append(Data(repeating: 0x61, count: bytes))
        return packet
    }

    /// Slice `index` of the two of an edit of version 2 at `editTime`: 1400 bytes of words.
    private static func slice(_ index: Int, editTime: UInt32) throws -> Data {
        let packets = try XCTUnwrap(OCTEditSlices.packets(hash: Data(repeating: 0xAB, count: 32), editTime: editTime,
                                                          text: String(repeating: "a", count: 1400)))
        XCTAssertEqual(packets.count, 2)
        return packets[index]
    }

    /// Three chunks: 2964 characters and the prefix of the payload, in chunks of 1024 bytes.
    private static let longText = String(repeating: "Peace be upon you and the mercy of God. ", count: 74) + "Amen"

    private static func hash(_ index: Int) -> String {
        return String(format: "%064X", index)
    }

    private func chunks(of text: String, hash index: Int) throws -> [Data] {
        return try XCTUnwrap(OCTMessageChunks.packets(hash: try LongTextVectors.data(Self.hash(index)), sent: 1_798_106_400,
                                                      text: text, chunkBytes: kOCTMessageChunkSendBytes))
    }

    /// Hands `packets` from friend 5 to OCTTox's receive path, then waits for what it handed on to the main queue.
    private func feed(_ tox: AnyObject, _ packets: [Data]) {
        let userData = Unmanaged.passUnretained(tox).toOpaque()
        for packet in packets {
            [UInt8](packet).withUnsafeBufferPointer { bytes in
                friendLosslessPacketCallback(nil, 5, bytes.baseAddress, bytes.count, userData)
            }
        }
        let flushed = expectation(description: "the main queue ran what the receive path handed it")
        DispatchQueue.main.async {
            flushed.fulfill()
        }
        wait(for: [flushed], timeout: 5)
    }

    private static func offlineTox() throws -> OCTTox {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        return try OCTTox(options: options, savedData: nil)
    }

    /// A profile of the test's own with friend 5, made from the app's classes, and the app's submanager of chats.
    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("long-texts-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.realmManager = realmManager

        let tox = KeepaliveTox(friendKey: friendKey)
        let dataSource = KeepaliveDataSource(tox: tox, realmManager: realmManager, friend: friend)
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource]
        self.receiver = chats
    }

    /// The texts of the chat.
    private func texts() throws -> [OCTMessageAbstract] {
        let chat = try XCTUnwrap(self.chat)
        let found = try XCTUnwrap(try XCTUnwrap(realmManager).objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil", chat.uniqueIdentifier)))
        return (0 ..< found.count).map { unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }
}

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4 and 7.5): a run of wholeRuns as the receive path plays it: its
/// rows, each named by its number from 1, and what was notified, each its time and the ids of its rows. A map of the
/// history goes to OCTGroupWholeRelayed, which looks for its texts among the rows of the run (the platform it is): the
/// first text of an author under an id, free when it is of no whole and no map of the receiver holds it.
private final class WholeRun: NSObject, OCTGroupWholeRelayedPlatform {
    private let receiver: OCTGroupWholeReceiver
    private let groupId: String
    private let members: [String: Any]
    /// The history-signing key of each member the run knows, by their key in the group in capitals.
    private let known: [String: Data]
    /// The maps of the history, made with the first event of the history.
    private var relayed: OCTGroupWholeRelayed?
    /// The time of the event played.
    private var now: Int64 = 0
    /// Each row: its author's label, its id and its words, in the order they came.
    private var rows: [(from: String, id: String, words: String)] = []
    /// The rows and the words of each whole, by its first row.
    private var wholes: [String: (rows: [String], words: String)] = [:]
    /// The first row of the whole of each row of one.
    private var firstOf: [String: String] = [:]
    /// The rows a map of the receiver took, their notifications held until a notice names them.
    private var held: Set<String> = []
    private(set) var notified: [String] = []

    init(receiver: OCTGroupWholeReceiver, groupId: String, members: [String: Any], known: [String: Data]) {
        self.receiver = receiver
        self.groupId = groupId
        self.members = members
        self.known = known
    }

    /// A list as the test writes those of the vectors: "[a, b]".
    static func list(_ items: [String]) -> String {
        return "[" + items.joined(separator: ", ") + "]"
    }

    func play(_ event: [String: Any]) throws {
        let at = Int64(try LongTextVectors.int(event["at"]))
        now = at
        let from = try LongTextVectors.string(event["from"])
        let key = try keyOf(from)
        let kind = try LongTextVectors.string(event["kind"])
        switch kind {
            case "map":
                took(receiver.map(try LongTextVectors.data(event["packet"]), from: key, at: at))
                return
            case "relayed":
                took(receiver.tick(at))
                book().relayed(try LongTextVectors.data(event["packet"]), groupId: groupId)
                return
            case "signed":
                // The signed copy of a row of the history proves who wrote it: it is no row, and no map reads it.
                return
            case "text", "history":
                break
            default:
                XCTFail("a run with a \(kind) is for a later level")
                return
        }
        let id = try LongTextVectors.string(event["id"])
        let words = try LongTextVectors.string(event["words"])
        let copy = rows.contains(where: { $0.from == from && $0.id == id && $0.words == words })
        if kind == "history" {
            took(receiver.tick(at))
            if !copy {
                rows.append((from: from, id: id, words: words))
            }
            book().history(author: key, messageId: id, groupId: groupId)
            return
        }
        if copy {
            return
        }
        rows.append((from: from, id: id, words: words))
        held.insert(String(rows.count))
        took(receiver.text(Data(words.utf8), row: String(rows.count), from: key, at: at))
    }

    /// The messages the log shows, in the order their first texts came: each its author, its ids, its words.
    func shown() -> [String] {
        var out: [String] = []
        for (index, row) in rows.enumerated() {
            let name = String(index + 1)
            if let first = firstOf[name], first != name {
                continue
            }
            if let whole = wholes[name] {
                out.append("\(row.from) \(Self.list(whole.rows.map { idOf($0) })) \(whole.words)")
            } else {
                out.append("\(row.from) \(Self.list([row.id])) \(row.words)")
            }
        }
        return out
    }

    // MARK: - OCTGroupWholeRelayedPlatform

    func wholeNowMs() -> Int64 {
        return now
    }

    func wholeSigningKey(member: String, groupId: String) -> Data? {
        XCTAssertEqual(groupId.lowercased(), self.groupId.lowercased(), "a key of another group")
        return known[member.uppercased()]
    }

    func wholeText(author: String, messageId: String, groupId: String) -> OCTGroupWholeRelayedRow? {
        XCTAssertEqual(groupId.lowercased(), self.groupId.lowercased(), "a text of another group")
        for (index, row) in rows.enumerated() where row.id == messageId {
            guard let key = try? keyOf(row.from), key.caseInsensitiveCompare(author) == .orderedSame else {
                continue
            }
            let name = String(index + 1)
            return OCTGroupWholeRelayedRow(row: name, words: Data(row.words.utf8),
                                           free: firstOf[name] == nil && !held.contains(name))
        }
        return nil
    }

    func wholeBind(rows: [String], groupId: String, author: String, words: String, map: Data) -> Bool {
        XCTAssertEqual(groupId.lowercased(), self.groupId.lowercased(), "a whole of another group")
        whole(rows, words: words)
        return true
    }

    // MARK: - Private

    private func book() -> OCTGroupWholeRelayed {
        if let relayed = relayed {
            return relayed
        }
        let made = OCTGroupWholeRelayed(platform: self)
        relayed = made
        return made
    }

    private func keyOf(_ label: String) throws -> String {
        return try LongTextVectors.string(try LongTextVectors.object(members[label])["key"]).uppercased()
    }

    private func took(_ notices: [OCTGroupWholeNotice]) {
        for notice in GroupWholeNotices.read(notices) {
            notified.append("\(notice.at) \(Self.list(notice.rows.map { idOf($0) }))")
            for row in notice.rows {
                held.remove(row)
            }
            if let words = notice.words {
                whole(notice.rows, words: words)
            }
        }
    }

    private func whole(_ parts: [String], words: String) {
        guard let first = parts.first else {
            return
        }
        wholes[first] = (rows: parts, words: words)
        for row in parts {
            firstOf[row] = first
        }
    }

    /// The id of the text of a row, named by its number.
    private func idOf(_ row: String) -> String {
        guard let number = Int(row), number >= 1, number <= rows.count else {
            return "no row \(row)"
        }
        return rows[number - 1].id
    }
}

/// Reads tools/long-texts/long_text_vectors.json of the checkout the tests were built from (GroupWholeLiveTests too).
enum LongTextVectors {
    static func load() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/long-texts/long_text_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    static func cases(_ kind: String) throws -> [[String: Any]] {
        let cases = try object(try load()["cases"])
        return try XCTUnwrap(cases[kind] as? [[String: Any]], "no cases \(kind)")
    }

    static func object(_ value: Any?) throws -> [String: Any] {
        return try XCTUnwrap(value as? [String: Any], "not an object: \(String(describing: value))")
    }

    static func int(_ value: Any?) throws -> Int {
        return try XCTUnwrap(value as? NSNumber, "not a number: \(String(describing: value))").intValue
    }

    static func bool(_ value: Any?) throws -> Bool {
        return try XCTUnwrap(value as? NSNumber, "not a boolean: \(String(describing: value))").boolValue
    }

    static func string(_ value: Any?) throws -> String {
        return try XCTUnwrap(value as? String, "not a string: \(String(describing: value))")
    }

    static func strings(_ value: Any?) throws -> [String] {
        return try XCTUnwrap(value as? [String], "not strings: \(String(describing: value))")
    }

    /// A keepalive's word in a case: true, false, or nil for none.
    static func said(_ value: Any?) -> NSNumber? {
        return (value as? NSNumber).map { NSNumber(value: $0.boolValue) }
    }

    static func name(_ c: [String: Any]) -> String {
        let name = c["name"] as? String ?? "?"
        return (c["why"] as? String).map { "\(name): \($0)" } ?? name
    }

    /// The text of a case: its text, or its pieces, each repeated its count of times.
    static func textOf(_ c: [String: Any]) throws -> String {
        if let text = c["text"] as? String {
            return text
        }
        var text = ""
        for piece in try XCTUnwrap(c["pieces"] as? [[Any]], name(c)) {
            text += String(repeating: try string(piece.first), count: try int(piece.last))
        }
        return text
    }

    static func data(_ value: Any?) throws -> Data {
        let hex = Array(try string(value).utf8)
        XCTAssertEqual(hex.count % 2, 0)
        var bytes: [UInt8] = []
        bytes.reserveCapacity(hex.count / 2)
        var index = 0
        while index + 1 < hex.count {
            bytes.append(try XCTUnwrap(UInt8(String(decoding: hex[index ..< index + 2], as: UTF8.self), radix: 16)))
            index += 2
        }
        return Data(bytes)
    }

    static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02X", $0) }.joined()
    }
}

/// Stands in for OCTTox: the 1:1 receive path reads only its delegate.
private final class StandInTox: NSObject {
    @objc var delegate: AnyObject?

    init(delegate: AnyObject) {
        self.delegate = delegate
        super.init()
    }
}

/// Records what the 1:1 receive path hands on, by the selectors of OCTToxDelegate.
private final class LongTextSink: NSObject {
    var calls: [String] = []

    @objc(tox:friendKeepaliveSaysReassembles:friendNumber:)
    func keepalive(_ tox: AnyObject, reassembles: Bool, friendNumber: Int32) {
        calls.append("keepalive \(friendNumber) \(reassembles)")
    }

    @objc(tox:friendSetMsgv3Capability:friendNumber:)
    func capability(_ tox: AnyObject, msgv3Capability: Bool, friendNumber: Int32) {
        calls.append("capability \(friendNumber) \(msgv3Capability)")
    }

    @objc(tox:friendMessage:type:friendNumber:msgv3HashHex:sendTimestamp:)
    func message(_ tox: AnyObject, message: String, type: OCTToxMessageType, friendNumber: Int32, hash: String?,
                 sendTimestamp: UInt32) {
        calls.append("message \(friendNumber) \(hash ?? "no hash") \(sendTimestamp) \(message)")
    }

    @objc(tox:sendFriendHighlevelACK:friendNumber:msgv3HashHex:sendTimestamp:)
    func receipt(_ tox: AnyObject, message: String, friendNumber: Int32, hash: String?, sendTimestamp: UInt32) {
        calls.append("receipt \(friendNumber) \(message) \(hash ?? "no hash") \(sendTimestamp)")
    }

    @objc(tox:friendMessageEditWithMsgv3Hash:newText:editTs:friendNumber:)
    func edit(_ tox: AnyObject, hash: String, newText: String, editTs: UInt32, friendNumber: Int32) {
        calls.append("edit \(hash) \(editTs) \(friendNumber) \(newText)")
    }
}

/// What objcTox keeps for the profile, in memory (OCTProfileDefaults), with its writes counted.
private final class LongTextDefaults: NSObject, OCTProfileDefaultsStore {
    var values: [String: Any] = [:]
    var writes = 0

    func object(forKey key: String) -> Any? {
        return values[key]
    }

    func setObject(_ value: Any?, forKey key: String) {
        writes += 1
        values[key] = value
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test.
private final class KeepaliveTox: NSObject {
    private let friendKey: String

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == 5 ? friendKey : nil
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager as it takes a text and a keepalive's word.
private final class KeepaliveDataSource: NSObject {
    private let tox: KeepaliveTox
    private let realmManager: OCTRealmManager?
    private let friends: KeepaliveFriends?
    private let notificationCenter = NotificationCenter()

    init(tox: KeepaliveTox, realmManager: OCTRealmManager? = nil, friend: OCTFriend? = nil) {
        self.tox = tox
        self.realmManager = realmManager
        self.friends = friend.map { KeepaliveFriends(friend: $0) }
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetFriends() -> NSObject? {
        return friends
    }

    @objc func managerGetRealmManager() -> OCTRealmManager? {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

/// Stands in for objcTox's friends submanager: a text that comes is from the friend of the test.
private final class KeepaliveFriends: NSObject {
    private let friend: OCTFriend

    init(friend: OCTFriend) {
        self.friend = friend
        super.init()
    }

    @objc(ensureFriendForFriendNumber:)
    func ensureFriend(forFriendNumber number: OCTToxFriendNumber) -> OCTFriend? {
        return number == 5 ? friend : nil
    }
}
