// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-27, DESIGN-ngc-signed-history-sync.md section 11): another member's text with its author's signature. The
 packet 02 51 against the vectors of ngc_histsync_vectors.py, and the signatures that wait for their texts and the ones
 kept that wait for their write (OCTGroupLiveSignature); then the groups submanager of objcTox with a profile of the
 test's own (GroupTestBed) and a stand-in for Tox. A text of ours goes with its signature, and so do a text that waited
 and an edit. A member's signature is kept with the text that member sent live, only when it verifies over its words
 with the key this device learned for that member; it is written in one write a window (main, 23.12.2026), at once as
 the app leaves, and an edit of the words drops it. A serve sends it as the author's 02 02 before the row, and a member
 who knows the author's key takes the row as the author's. A row of the history keeps the member who relayed it, and a
 profile of schema 54 opens with neither. The members' signing keys are CryptoKit's, made for one run.
 */
final class GroupLiveSignatureTests: XCTestCase {
    // Keys in the group, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private static let authorKey = String(repeating: "A17A", count: 16)
    private static let otherKey = String(repeating: "B2B2", count: 16)
    private static let relayKey = String(repeating: "C3C3", count: 16)
    /// An author whose signing key this device never learned.
    private static let writerKey = String(repeating: "D4D4", count: 16)
    private static let authorPeer: UInt32 = 9
    private static let otherPeer: UInt32 = 11
    /// The member that serves the history.
    private static let relayPeer: UInt32 = 7
    /// A peer toxcore does not list: it has no key.
    private static let unknownPeer: UInt32 = 13
    /// A moderator of the group, whose entries its moderation takes (GRP-33).
    private static let moderatorKey = String(repeating: "E5E5", count: 16)
    private static let moderatorPeer: UInt32 = 15
    /// The signature of the packet vectors: the bytes 0x40 to 0x7F.
    private static let pattern = Data((0x40 ..< 0x80).map { UInt8($0) })
    /// Posted once a verdict is stored (OCTNgcSignedHistory.h): the chat draws its rows again.
    private static let verdictStored = Notification.Name("kOCTNgcSignedHistoryVerdictStoredNotification")

    /// The history-signing keys of the author and of another member, made for this run and never written anywhere.
    private let authorSigner = Curve25519.Signing.PrivateKey()
    private let otherSigner = Curve25519.Signing.PrivateKey()

    private var beds: [GroupTestBed] = []
    /// The submanagers, their data sources (which they hold weakly) and a second profile.
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?

    override func tearDown() {
        writes?.remove()
        writes = nil
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - The packet (rule 1) and the vectors of section 9

    /// live-signature-basic and live-signature-ts-32-bit, byte for byte, and read back: the time takes all 8 bytes.
    func testThePacketIsMadeAndReadAsTheVectorsSay() throws {
        let basic = try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: 0xDEAD_BEEF, timestamp: 1_754_870_400,
                                                               signature: Self.pattern))
        let wide = try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: 0, timestamp: 0x0000_0001_0000_0001,
                                                              signature: Self.pattern))
        let vectors = try String(contentsOf: Self.repositoryRoot.appendingPathComponent("ngc_histsync_vectors.py"),
                                 encoding: .utf8)
        let cases: [(String, Data, String)] = [
            ("live-signature-basic", basic, "1e914b038a3e3ab389dc9b02d582b7b78519a70d59ce0b91d55bfdc52bcf5bf2"),
            ("live-signature-ts-32-bit", wide, "577243e4e7081b14dc423a6f6922ab1dea368a94e3f4eec2be519adb03c6e9ae"),
        ]
        for (name, packet, digest) in cases {
            XCTAssertEqual(packet.count, Int(kOCTGroupLiveSignaturePacketLength), name)
            XCTAssertEqual(Self.sha256Hex(packet), digest, name)
            XCTAssertTrue(vectors.contains("\"\(name)\": \"\(digest)\""), "\(name) is not in ngc_histsync_vectors.py")
            XCTAssertTrue(OCTGroupLiveSignature.isLiveSignature(packet), name)
        }
        XCTAssertEqual([UInt8](basic.prefix(8)), [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x51])

        let read = try XCTUnwrap(OCTGroupLiveSignature.read(basic))
        XCTAssertEqual(read.messageId, 0xDEAD_BEEF)
        XCTAssertEqual(read.timestamp, 1_754_870_400)
        XCTAssertEqual(read.signature, Self.pattern)
        let readWide = try XCTUnwrap(OCTGroupLiveSignature.read(wide))
        XCTAssertEqual(readWide.messageId, 0)
        XCTAssertEqual(readWide.timestamp, 0x0000_0001_0000_0001)
        XCTAssertEqual(readWide.signature, Self.pattern)
    }

    /// Another length is dropped without a word, though it is a 02 51 (it goes to no other reader); another magic,
    /// version or id is no 02 51 (rule 6); a signature of another length makes no packet. The numbers of the contract.
    func testAPacketOfAnotherShapeIsDropped() throws {
        let made = try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: 0xDEAD_BEEF, timestamp: 1_754_870_400,
                                                              signature: Self.pattern))
        XCTAssertNil(OCTGroupLiveSignature.read(made.prefix(83)))
        XCTAssertNil(OCTGroupLiveSignature.read(made + Data([0])))
        XCTAssertTrue(OCTGroupLiveSignature.isLiveSignature(made.prefix(83)))
        XCTAssertTrue(OCTGroupLiveSignature.isLiveSignature(made + Data([0])))
        XCTAssertTrue(OCTGroupLiveSignature.isLiveSignature(made.prefix(8)))
        XCTAssertFalse(OCTGroupLiveSignature.isLiveSignature(made.prefix(7)))
        let changes: [(Int, UInt8)] = [(0, 0x67), (6, 0x01), (7, 0x52)]
        for (index, byte) in changes {
            var other = made
            other[index] = byte
            XCTAssertNil(OCTGroupLiveSignature.read(other), "byte \(index)")
            XCTAssertFalse(OCTGroupLiveSignature.isLiveSignature(other), "byte \(index)")
        }
        XCTAssertNil(OCTGroupLiveSignature.packet(messageId: 1, timestamp: 1, signature: Self.pattern.prefix(63)))
        XCTAssertNil(OCTGroupLiveSignature.packet(messageId: 1, timestamp: 1, signature: Self.pattern + Data([0])))

        XCTAssertEqual(kOCTGroupLiveSignaturePacketId, 0x51)
        XCTAssertEqual(kOCTGroupLiveSignatureSignatureLength, 64)
        XCTAssertEqual(kOCTGroupLiveSignatureHoldMs, 60_000)
        XCTAssertEqual(kOCTGroupLiveSignatureHeldMost, 64)
        XCTAssertEqual(kOCTGroupLiveSignatureRowsMost, 8)
        XCTAssertEqual(kOCTGroupLiveSignatureWriteWindow, 1.0)
    }

    /// The pre-image of section 4.3 that this test signs is the one of the vectors, so what the submanager verifies below
    /// is what every client signs.
    func testThePreImageTheTestSignsIsTheOneOfTheVectors() {
        let group = Data((0 ..< 32).map { UInt8($0) })
        let author = Data(repeating: 0xAA, count: 32)
        let cases: [(String, UInt64, String)] = [
            ("33599061b75b2c487120a845450367ee880c931d6c00095960f8c3828f3457ed", 1_754_870_400, "hello"),
            // utf8-multibyte: "Privet, mir" in Cyrillic and a waving hand.
            ("752e856237a501d9bb3c278d97b445b2d428375f54edf0692ffbb80818dafd49", 1_754_870_400,
             "\u{41F}\u{440}\u{438}\u{432}\u{435}\u{442}, \u{43C}\u{438}\u{440} \u{1F44B}"),
            ("b16b06ed10ce4bec25661e486350f2b8b4018014b9ddcb8cbcc35ca51779507d", 0x0000_0001_0000_0001, "x"),
        ]
        for (digest, ts, words) in cases {
            let preimage = Self.preimage(groupId: group, author: author, id: 0xDEAD_BEEF, ts: ts, words: words)
            XCTAssertEqual(preimage.count, 121)
            XCTAssertEqual(Self.sha256Hex(preimage), digest, words)
        }
    }

    // MARK: - What waits (rule 2)

    /// A signature that came before its text waits for it 60 s, at most 64 a group, the oldest going first; its text never
    /// comes: it is gone. Only its own author's text of its id in its group finds it, and it stays until taken.
    func testASignatureBeforeItsTextWaitsAMinuteAndNoMoreThanSixtyFour() {
        let waiting = OCTGroupLiveSignature()
        let at: Int64 = 1_797_262_560_000
        let group = "GROUP-A"
        let packet = OCTGroupLiveSignaturePacket(messageId: 0x0A1B_2C3D, timestamp: 1_797_262_380, signature: Self.pattern)
        waiting.hold(packet, fromKey: Self.authorKey, groupKey: group, nowMs: at)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupLiveSignatureHoldMs), 1)
        XCTAssertTrue(waiting.packets(authorKey: Self.otherKey, messageId: 0x0A1B_2C3D, groupKey: group, nowMs: at).isEmpty)
        XCTAssertTrue(waiting.packets(authorKey: Self.authorKey, messageId: 0x0A1B_2C3E, groupKey: group, nowMs: at).isEmpty)
        XCTAssertTrue(waiting.packets(authorKey: Self.authorKey, messageId: 0x0A1B_2C3D, groupKey: "GROUP-B",
                                      nowMs: at).isEmpty)
        let found = Self.objects(waiting.packets(authorKey: Self.authorKey.lowercased(), messageId: 0x0A1B_2C3D,
                                                 groupKey: group.lowercased(), nowMs: at + kOCTGroupLiveSignatureHoldMs),
                                 as: OCTGroupLiveSignaturePacket.self)
        XCTAssertEqual(found.count, 1)
        XCTAssertTrue(found.first === packet)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + 1000), 1, "a signature found went before it was taken")
        waiting.take(packet, groupKey: group.lowercased())
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + 1000), 0)

        waiting.hold(packet, fromKey: Self.authorKey, groupKey: group, nowMs: at)
        XCTAssertTrue(waiting.packets(authorKey: Self.authorKey, messageId: 0x0A1B_2C3D, groupKey: group,
                                      nowMs: at + kOCTGroupLiveSignatureHoldMs + 1).isEmpty)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupLiveSignatureHoldMs + 1), 0)

        for id in UInt32(1) ... 1000 {
            waiting.hold(OCTGroupLiveSignaturePacket(messageId: id, timestamp: 1_797_262_380, signature: Self.pattern),
                         fromKey: Self.authorKey, groupKey: group, nowMs: at)
        }
        waiting.hold(packet, fromKey: Self.authorKey, groupKey: "GROUP-B", nowMs: at)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at), kOCTGroupLiveSignatureHeldMost)
        XCTAssertEqual(waiting.held(groupKey: "GROUP-B", nowMs: at), 1, "the signatures of a group pushed out another's")
        XCTAssertTrue(waiting.packets(authorKey: Self.authorKey, messageId: 936, groupKey: group, nowMs: at).isEmpty)
        XCTAssertEqual(waiting.packets(authorKey: Self.authorKey, messageId: 937, groupKey: group, nowMs: at).count, 1)
        XCTAssertEqual(waiting.held(groupKey: group, nowMs: at + kOCTGroupLiveSignatureHoldMs + 1), 0)
    }

    /// A signature kept for a row waits for the next write, one a row (the newest takes the place of one that waits); the
    /// first that waits asks for the write, and the write takes them all.
    func testAKeptSignatureWaitsForTheWriteOneARow() {
        let store = OCTGroupLiveSignature()
        let first = OCTGroupLiveSignaturePacket(messageId: 1, timestamp: 10, signature: Self.pattern)
        let later = OCTGroupLiveSignaturePacket(messageId: 1, timestamp: 70, signature: Self.pattern)
        XCTAssertEqual(store.keptCount(), 0)
        XCTAssertTrue(store.keep(first, rowId: "row-1", words: "Salam"))
        XCTAssertFalse(store.keep(later, rowId: "row-1", words: "Salam"))
        XCTAssertEqual(store.keptCount(), 1)
        XCTAssertFalse(store.keep(first, rowId: "row-2", words: "Peace"))
        XCTAssertFalse(store.keep(first, rowId: "", words: "Nobody's"))
        XCTAssertEqual(store.keptCount(), 2)

        let taken = Self.objects(store.takeKept(), as: OCTGroupLiveSignatureKept.self).sorted { $0.rowId < $1.rowId }
        XCTAssertEqual(taken.map { $0.rowId }, ["row-1", "row-2"])
        XCTAssertEqual(taken.map { $0.words }, ["Salam", "Peace"])
        XCTAssertTrue(taken.first?.packet === later)
        XCTAssertEqual(store.keptCount(), 0)
        XCTAssertTrue(store.takeKept().isEmpty)
        XCTAssertTrue(store.keep(first, rowId: "row-3", words: "Again"), "the first after a write did not ask for one")
    }

    // MARK: - A text of ours (rule 1)

    /// A text of ours goes with its signature right after it: the id toxcore gave it, the time its row holds in whole
    /// seconds, our signing key's signature over our key in the group, that id, that time and its words.
    func testATextOfOursGoesWithItsSignatureRightAfterIt() throws {
        let world = try start()
        let words = "Signed by us 4"
        world.api.sendMessage(to: world.bed.chat, text: words, type: .normal, successBlock: nil, failureBlock: nil)
        waitForWire(1, of: "02 51", on: world.tox)
        XCTAssertEqual(world.tox.wire, ["text \(words)", "02 51"])

        let row = try textRow(words, in: world.bed)
        let sent = try XCTUnwrap(OCTGroupLiveSignature.read(try XCTUnwrap(world.tox.signatures.last)))
        XCTAssertEqual(sent.messageId, world.tox.lastMessageId)
        XCTAssertEqual(UInt32(bitPattern: row.messageText?.messageId ?? 0), sent.messageId)
        XCTAssertEqual(sent.timestamp, UInt64(row.dateInterval))
        try assertOurs(sent, words: words, in: world.bed)
    }

    /// A text of ours that waited for the group goes with the time its row holds, when it was written, and the id
    /// toxcore gave it now, right after its 02 69. Nothing goes while it waits.
    func testATextOfOursThatWaitedGoesWithTheTimeItWasWritten() throws {
        let world = try start(memberThere: false)
        let words = "Written alone 5"
        world.api.sendMessage(to: world.bed.chat, text: words, type: .normal, successBlock: nil, failureBlock: nil)
        let waited = try textRow(words, in: world.bed)
        XCTAssertTrue(waited.groupPendingSend, "the text does not wait for the group")
        XCTAssertEqual(world.tox.wire, [], "something went while the text waited")
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        waited.dateInterval -= 180
        try realm.commitWriteTransaction()
        let written = UInt64(waited.dateInterval)

        world.tox.memberThere = true
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.wire, ["text \(words)", "02 69", "02 51"])
        let sent = try XCTUnwrap(OCTGroupLiveSignature.read(try XCTUnwrap(world.tox.signatures.last)))
        XCTAssertEqual(sent.messageId, world.tox.lastMessageId)
        XCTAssertEqual(sent.timestamp, written, "the signature does not carry the time the row holds")
        try assertOurs(sent, words: words, in: world.bed)
    }

    /// After an edit of ours its signature goes again, of the new words, with the id and the time as they were. A private
    /// message of ours has no edit (docs/MESSAGE-TIME-AND-EDITS.md 3.1): asked for one, it stays as it is, and
    /// neither an edit nor a signature goes.
    func testAnEditOfOursGoesWithTheSignatureOfTheNewWords() throws {
        let world = try start()
        let words = "Edited by us 6"
        world.api.sendMessage(to: world.bed.chat, text: words, type: .normal, successBlock: nil, failureBlock: nil)
        waitForWire(1, of: "02 51", on: world.tox)
        let row = try textRow(words, in: world.bed)
        let first = try XCTUnwrap(OCTGroupLiveSignature.read(try XCTUnwrap(world.tox.signatures.last)))

        let newWords = "Edited by us, the new words 6"
        world.api.editGroupMessage(row, in: world.bed.chat, newText: newWords)
        waitForWire(2, of: "02 51", on: world.tox)
        XCTAssertEqual(world.tox.wire, ["text \(words)", "02 51", "01 41", "02 51"])
        let second = try XCTUnwrap(OCTGroupLiveSignature.read(try XCTUnwrap(world.tox.signatures.last)))
        XCTAssertEqual(second.messageId, first.messageId)
        XCTAssertEqual(second.timestamp, first.timestamp)
        try assertOurs(second, words: newWords, in: world.bed)

        let realmManager = world.bed.realmManager
        let ours = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: "Private of ours 6", type: .normal,
                                                                     chat: world.bed.chat, peerId: 0,
                                                                     peerName: "This phone",
                                                                     counterpartyId: Self.authorPeer,
                                                                     counterpartyPubkey: Self.authorKey,
                                                                     messageId: 0x0A1B_0606, isOutgoing: true))
        world.api.editGroupMessage(ours, in: world.bed.chat, newText: "Private of ours, edited 6")
        XCTAssertEqual(world.tox.signatures.count, 2, "a private message of ours went with a signature")
        XCTAssertEqual(world.tox.wire, ["text \(words)", "02 51", "01 41", "02 51"],
                       "the edit of a private message went to the group")
        XCTAssertEqual(ours.messageText?.text, "Private of ours 6")
        XCTAssertFalse(ours.edited)
    }

    // MARK: - A member's signature (rule 2)

    /// Kept only with the text that member sent live with that id, when it verifies over its words with the key this
    /// device learned for that member, and written within the window, not at once. A key never learned, other words,
    /// another time, a changed signature, another id, another member, a private message and a row of the history keep
    /// nothing. A row keeps one signature: a later one takes its place.
    func testAMembersSignatureIsKeptWithTheirLiveTextOnlyWhenItVerifies() throws {
        let world = try start()
        let words = "Signed by the author 7"
        let id: UInt32 = 0x0A1B_0007
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 30
        let good = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: words, in: world.bed)
        let goodSignature = try XCTUnwrap(OCTGroupLiveSignature.read(good)).signature

        deliver(good, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "kept with a key this device never learned")
        XCTAssertEqual(heldCount(world), 0)

        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        var changed = goodSignature
        changed[0] ^= 0x01
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: "Other words 7",
                              in: world.bed), from: Self.authorPeer, in: world)
        deliver(try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: id, timestamp: ts + 1, signature: goodSignature)),
                from: Self.authorPeer, in: world)
        deliver(try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: id, timestamp: ts, signature: changed)),
                from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "kept a signature that does not verify")
        XCTAssertEqual(heldCount(world), 0)

        // Another id: no text of the author's with it here yet, so it waits for one.
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id + 1, ts: ts, words: words, in: world.bed),
                from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0)
        XCTAssertEqual(heldCount(world), 1)

        // Another member's own signature over the author's id and words is theirs: it waits for a text of theirs.
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        deliver(try signature(by: otherSigner, author: Self.otherKey, id: id, ts: ts, words: words, in: world.bed),
                from: Self.otherPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "another member's signature was kept with the author's text")
        XCTAssertEqual(heldCount(world), 2)

        // The author's packet from a member this device took the author's key for is not the author's either.
        try learnSigningKey(of: Self.relayKey, signer: authorSigner.publicKey, in: world.bed)
        deliver(good, from: Self.relayPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "the author's signature from another member was kept")
        XCTAssertEqual(heldCount(world), 3)
        flush(world)
        XCTAssertNil(row.messageText?.authorSig)
        XCTAssertEqual(row.messageText?.authorSigTs, 0)

        deliver(good, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        XCTAssertNil(row.messageText?.authorSig, "the signature was written at once")
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        XCTAssertEqual(row.messageText?.authorSigTs, Int64(ts))
        XCTAssertEqual(row.messageText?.authorSig, goodSignature)

        let later = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts + 60, words: words, in: world.bed)
        deliver(later, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        flush(world)
        XCTAssertEqual(row.messageText?.authorSigTs, Int64(ts + 60))
        XCTAssertEqual(row.messageText?.authorSig, OCTGroupLiveSignature.read(later)?.signature)
        deliver(later, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "the signature the row holds was kept again")

        // Never with a private message of the author's, never with a row of the history (the text that came live only).
        let privately = "Private to us 7"
        let privateRow = try XCTUnwrap(world.bed.realmManager.addGroupPrivateMessage(
            withText: privately, type: .normal, chat: world.bed.chat, peerId: Self.authorPeer, peerName: "Author",
            counterpartyId: Self.authorPeer, counterpartyPubkey: Self.authorKey,
            messageId: OCTToxMessageId(id + 2), isOutgoing: false))
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id + 2, ts: ts, words: privately, in: world.bed),
                from: Self.authorPeer, in: world)
        let relayedWords = "Relayed for the author 7"
        serve(Self.historyPacket(id: id + 3, author: Self.authorKey, at: UInt32(ts), name: "Author", text: relayedWords),
              from: Self.relayPeer, in: world)
        let relayed = try storedRow(relayedWords, in: world.bed.realmManager, chat: world.bed.chat)
        XCTAssertTrue(relayed.groupHistorySync)
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id + 3, ts: ts, words: relayedWords,
                              in: world.bed), from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0)
        flush(world)
        XCTAssertNil(privateRow.messageText?.authorSig, "a private message kept a signature")
        XCTAssertNil(relayed.messageText?.authorSig, "a row of the history kept a signature")
    }

    /// Of two texts the author sent live under one id, the signature is kept with the one whose words it verifies over.
    func testOfTwoTextsUnderOneIdOnlyTheSignedWordsKeepTheSignature() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let id: UInt32 = 0x0A1B_0008
        let first = try live("The first under the id 8", id: id, from: Self.authorPeer, in: world)
        let second = try live("The second under the id 8", id: id, from: Self.authorPeer, in: world)
        let packet = try signature(by: authorSigner, author: Self.authorKey, id: id,
                                   ts: UInt64(Date().timeIntervalSince1970) - 10, words: "The first under the id 8",
                                   in: world.bed)
        deliver(packet, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        flush(world)
        XCTAssertEqual(first.messageText?.authorSig, OCTGroupLiveSignature.read(packet)?.signature)
        XCTAssertNil(second.messageText?.authorSig, "the signature was kept with other words")
    }

    /// A signature that came before its text waits for it: another member's text under its id and the author's text with
    /// other words leave it waiting; its own text takes it.
    func testASignatureThatCameBeforeItsTextIsKeptWhenItsTextComes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let words = "Its signature came first 9"
        let id: UInt32 = 0x0A1B_0009
        let packet = try signature(by: authorSigner, author: Self.authorKey, id: id,
                                   ts: UInt64(Date().timeIntervalSince1970) - 10, words: words, in: world.bed)
        deliver(packet, from: Self.authorPeer, in: world)
        XCTAssertEqual(heldCount(world), 1)
        XCTAssertEqual(keptCount(world), 0)

        let others = try live("Another member under the id 9", id: id, from: Self.otherPeer, in: world)
        let otherWords = try live("The author's other words 9", id: id, from: Self.authorPeer, in: world)
        XCTAssertEqual(heldCount(world), 1, "the signature stopped waiting for its text")
        XCTAssertEqual(keptCount(world), 0)

        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        XCTAssertEqual(heldCount(world), 0)
        XCTAssertEqual(keptCount(world), 1)
        flush(world)
        XCTAssertEqual(row.messageText?.authorSig, OCTGroupLiveSignature.read(packet)?.signature)
        XCTAssertNil(others.messageText?.authorSig)
        XCTAssertNil(otherWords.messageText?.authorSig)
    }

    /// An edit that keeps the words keeps the signature; one that changes them drops it, and the author's signature of the
    /// new words, with the id and the time as they were, is kept again. A signature kept for words that an edit changed
    /// before its write is not written.
    func testAnEditOfTheWordsDropsTheSignatureUntilTheAuthorSignsTheNewOnes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let words = "Before the edit 10"
        let id: UInt32 = 0x0A1B_0010
        let ts = UInt64(Date().timeIntervalSince1970) - 40
        let edited = UInt32(Date().timeIntervalSince1970)
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let before = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: words, in: world.bed)
        deliver(before, from: Self.authorPeer, in: world)
        flush(world)
        XCTAssertNotNil(row.messageText?.authorSig)

        edit(id, to: words, at: edited, from: Self.authorPeer, in: world)
        XCTAssertTrue(row.edited)
        XCTAssertEqual(row.messageText?.authorSig, OCTGroupLiveSignature.read(before)?.signature,
                       "an edit that kept the words dropped their signature")

        let newWords = "After the edit 10"
        edit(id, to: newWords, at: edited + 1, from: Self.authorPeer, in: world)
        XCTAssertEqual(row.messageText?.text, newWords)
        XCTAssertNil(row.messageText?.authorSig, "an edit of the words kept the signature of the words before")
        XCTAssertEqual(row.messageText?.authorSigTs, 0)
        deliver(before, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 0, "the signature of the words before was kept again")

        let after = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: newWords, in: world.bed)
        deliver(after, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        flush(world)
        XCTAssertEqual(row.messageText?.authorSig, OCTGroupLiveSignature.read(after)?.signature)
        XCTAssertEqual(row.messageText?.authorSigTs, Int64(ts))

        let third = "Edited again 10"
        edit(id, to: third, at: edited + 2, from: Self.authorPeer, in: world)
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: third, in: world.bed),
                from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        edit(id, to: "Edited a third time 10", at: edited + 3, from: Self.authorPeer, in: world)
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        XCTAssertNil(row.messageText?.authorSig, "a signature of words an edit changed before its write was written")
    }

    // MARK: - The write (main, 23.12.2026)

    /// Signatures that come one after another go into the profile in one write a window, never one write each: no more
    /// writes than the windows their time spans. The profile then holds, row by row, what verified.
    func testSignaturesOneAfterAnotherGoIntoTheProfileInAWriteAWindow() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let ts = UInt64(Date().timeIntervalSince1970) - 50
        var rows: [OCTMessageAbstract] = []
        var packets: [Data] = []
        for index in 0 ..< 24 {
            let words = "Batch \(index) of the window 11"
            let id = 0x0A1B_1100 + UInt32(index)
            rows.append(try live(words, id: id, from: Self.authorPeer, in: world))
            packets.append(try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: words,
                                         in: world.bed))
        }
        settle(2)

        let writes = try XCTUnwrap(RealmWrites(), "the writes of the profile cannot be counted")
        self.writes = writes
        let began = Date()
        for (index, packet) in packets.enumerated() {
            deliver(packet, from: Self.authorPeer, in: world)
            if index == 0 {
                XCTAssertEqual(writes.count, 0, "a signature was written at once")
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.08))
        }
        let deadline = Date().addingTimeInterval(10)
        while keptCount(world) > 0, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        let elapsed = Date().timeIntervalSince(began)
        let written = writes.count
        writes.remove()
        self.writes = nil

        XCTAssertEqual(keptCount(world), 0, "the signatures kept were not written")
        let windows = Int((elapsed / kOCTGroupLiveSignatureWriteWindow).rounded(.up))
        print("GRP-27 ios writes: signatures=\(packets.count) elapsed=\(String(format: "%.2f", elapsed))s writes=\(written)")
        XCTAssertGreaterThanOrEqual(written, 1)
        XCTAssertLessThanOrEqual(written, windows, "\(written) writes in \(elapsed) s")
        XCTAssertLessThan(written, packets.count)

        let stored = try onDisk(rows.map { $0.uniqueIdentifier }, of: world.bed.realmManager)
        XCTAssertEqual(stored.count, rows.count)
        for (index, row) in rows.enumerated() {
            let sent = try XCTUnwrap(OCTGroupLiveSignature.read(packets[index]))
            let held = try XCTUnwrap(stored[row.uniqueIdentifier], "row \(index)")
            let signed = try preimage(author: Self.authorKey, id: sent.messageId, ts: ts,
                                      words: "Batch \(index) of the window 11", in: world.bed)
            XCTAssertEqual(held.ts, Int64(ts), "row \(index)")
            XCTAssertEqual(held.signature, sent.signature, "row \(index)")
            let heldSignature = try XCTUnwrap(held.signature, "row \(index)")
            XCTAssertTrue(authorSigner.publicKey.isValidSignature(heldSignature, for: signed), "row \(index)")
        }
    }

    /// What is kept is written at once as the app leaves the screen or goes to the background.
    func testWhatIsKeptIsWrittenAtOnceAsTheAppLeaves() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let names = [Notification.Name.UIApplicationWillResignActive, Notification.Name.UIApplicationDidEnterBackground]
        for (index, name) in names.enumerated() {
            let words = "Kept as the app leaves \(index) 12"
            let id = 0x0A1B_1200 + UInt32(index)
            let row = try live(words, id: id, from: Self.authorPeer, in: world)
            let packet = try signature(by: authorSigner, author: Self.authorKey, id: id,
                                       ts: UInt64(Date().timeIntervalSince1970) - 10, words: words, in: world.bed)
            deliver(packet, from: Self.authorPeer, in: world)
            XCTAssertEqual(keptCount(world), 1, name.rawValue)
            XCTAssertNil(row.messageText?.authorSig, name.rawValue)

            NotificationCenter.default.post(name: name, object: nil)
            let leaving = keptCount(world)
            let writtenSignature = row.messageText?.authorSig
            NotificationCenter.default.post(name: .UIApplicationWillEnterForeground, object: nil)
            NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
            XCTAssertEqual(leaving, 0, "\(name.rawValue) did not write what was kept")
            XCTAssertEqual(writtenSignature, OCTGroupLiveSignature.read(packet)?.signature, name.rawValue)
        }
    }

    // MARK: - The paths

    /// Rule 2: a 02 51 goes to the group: the private path of a member takes none.
    func testASignatureOnThePrivatePathIsDropped() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let words = "Not by the private path 13"
        let id: UInt32 = 0x0A1B_0013
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let packet = try signature(by: authorSigner, author: Self.authorKey, id: id,
                                   ts: UInt64(Date().timeIntervalSince1970) - 10, words: words, in: world.bed)
        world.groups.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: Self.authorPeer,
                         data: packet)
        XCTAssertEqual(keptCount(world), 0, "a signature came by the private path")
        XCTAssertEqual(heldCount(world), 0)
        flush(world)
        XCTAssertNil(row.messageText?.authorSig)

        deliver(packet, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
    }

    /// Rule 5: a row of the history, a text or a file, keeps the key of the member whose packet stored it, in upper case;
    /// nobody's when toxcore names no key for that member. A text that came live names no relayer.
    func testARowOfTheHistoryKeepsTheMemberWhoRelayedIt() throws {
        let world = try start()
        let at = UInt32(Date().timeIntervalSince1970 - 600)
        serve(Self.historyPacket(id: 0x0A1B_1401, author: Self.writerKey, at: at, name: "Writer",
                                 text: "Relayed by a member 14"), from: Self.relayPeer, in: world)
        serve(Self.historyPacket(id: 0x0A1B_1402, author: Self.writerKey, at: at + 1, name: "Writer",
                                 text: "Relayed by a peer with no key 14"), from: Self.unknownPeer, in: world)
        serve(Self.historyFilePacket(hash: String(repeating: "F14E", count: 16), author: Self.writerKey, at: at + 2,
                                     name: "Writer", fileName: "salam-14.txt"), from: Self.relayPeer, in: world)

        let relayed = try storedRow("Relayed by a member 14", in: world.bed.realmManager, chat: world.bed.chat)
        XCTAssertTrue(relayed.groupHistorySync)
        XCTAssertEqual(relayed.groupRelayerPubkey, Self.relayKey.uppercased())
        let nobodys = try storedRow("Relayed by a peer with no key 14", in: world.bed.realmManager, chat: world.bed.chat)
        XCTAssertNil(nobodys.groupRelayerPubkey)
        let file = try XCTUnwrap(try rows(in: world.bed.realmManager, chat: world.bed.chat).first { $0.messageFile != nil },
                                 "the relayed file was not stored")
        XCTAssertEqual(file.groupRelayerPubkey, Self.relayKey.uppercased())

        let came = try live("Came live 14", id: 0x0A1B_1404, from: Self.authorPeer, in: world)
        XCTAssertFalse(came.groupHistorySync)
        XCTAssertNil(came.groupRelayerPubkey)
    }

    // MARK: - The serves (rule 3) and a member who takes them (rule 4)

    /// The serve of the 130 minutes writes what was kept first, then sends the author's signature of a member's row as
    /// the author's 02 02 right before its 01 02: the author's key, the id, the kept time and signature, the name and the
    /// words of the 01 02. A member who knows the author's key takes the row the relay serves as the author's; without
    /// the 02 02 the same relay's row names nobody.
    func testTheHistoryServesAKeptSignatureAsTheAuthorsSignedCopyBeforeTheRow() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let words = "Served with its signature 15"
        let id: UInt32 = 0x0A1B_0015
        let ts = UInt64(Date().timeIntervalSince1970) - 20
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let packet = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: words, in: world.bed)
        deliver(packet, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)
        XCTAssertNil(row.messageText?.authorSig)

        world.groups.setupHistSyncIfNeeded()
        let historyServe = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historySyncPacketsForGroupBlock)
        let packets = historyServe(world.bed.group, Self.otherPeer).map { $0.packet }
        XCTAssertEqual(keptCount(world), 0, "the serve did not write the signature kept before it")
        XCTAssertEqual(row.messageText?.authorSigTs, Int64(ts))
        XCTAssertEqual(packets.filter { Self.signedCopy($0) != nil }.count, 1)
        let copyAt = try XCTUnwrap(packets.firstIndex { Self.signedCopy($0) != nil }, "the serve sent no signed copy")
        let rowAt = try XCTUnwrap(packets.firstIndex { Self.historyRow($0)?.words == words }, "the serve sent no row")
        XCTAssertLessThan(copyAt, rowAt, "the signed copy went after its row")
        try assertSignedCopy(packets[copyAt], of: packets[rowAt], id: id, ts: ts, words: words, sent: packet,
                             in: world.bed)

        // Another member's phone, which learned the author's key, takes what the relay serves.
        let receiver = try secondDevice(of: world)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed,
                            profile: receiver.realmManager)
        receiver.groups.setupHistSyncIfNeeded()
        let groupId = try world.bed.tox.groupChatIdHex(forGroupNumber: world.bed.group)
        let redrawn = expectation(forNotification: Self.verdictStored, object: nil) { note in
            return (note.object as? String)?.caseInsensitiveCompare(groupId) == .orderedSame
        }
        for served in packets {
            receiver.groups.histSync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: Self.relayPeer,
                                                                 data: served)
        }
        wait(for: [redrawn], timeout: 5)
        let relayed = try storedRow(words, in: receiver.realmManager, chat: receiver.chat)
        XCTAssertTrue(relayed.groupHistorySync)
        XCTAssertEqual(relayed.groupRelayerPubkey, Self.relayKey.uppercased())
        XCTAssertTrue(receiver.api.isGroupMessageAttributable(relayed, in: receiver.chat),
                      "the author's signature did not name the row another member relayed")

        let bare = "Served without a signature 15"
        receiver.groups.histSync.handleIncomingPrivatePacket(
            withGroupNumber: world.bed.group, peerId: Self.relayPeer,
            data: Self.historyPacket(id: id + 1, author: Self.authorKey, at: UInt32(ts), name: "Author", text: bare))
        let unsigned = try storedRow(bare, in: receiver.realmManager, chat: receiver.chat)
        XCTAssertFalse(receiver.api.isGroupMessageAttributable(unsigned, in: receiver.chat),
                       "a row another member relayed without the author's signature named the author")
    }

    /// The serve to a new member (docs/DESIGN-history-new-members.md rule 9) writes what was kept first, and sends the
    /// author's signed copy of a member's row right before its 01 02.
    func testTheServeOfANewMemberSendsAKeptSignatureRightBeforeTheRow() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let words = "For a new member 16"
        let id: UInt32 = 0x0A1B_0016
        let ts = UInt64(Date().timeIntervalSince1970) - 20
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let packet = try signature(by: authorSigner, author: Self.authorKey, id: id, ts: ts, words: words, in: world.bed)
        deliver(packet, from: Self.authorPeer, in: world)
        XCTAssertEqual(keptCount(world), 1)

        world.groups.setupHistSyncIfNeeded()
        world.groups.setupNewMemberHistoryIfNeeded()
        let server = try XCTUnwrap(world.groups.memberHistoryServer)
        try XCTUnwrap(server.prepareBlock)(world.bed.group)
        XCTAssertEqual(keptCount(world), 0, "the serve did not write the signature kept before it")
        XCTAssertEqual(row.messageText?.authorSig, OCTGroupLiveSignature.read(packet)?.signature)

        let item = OCTNewMemberHistoryServeItem()
        item.messageId = row.uniqueIdentifier
        let packets = try XCTUnwrap(server.packetsBlock)(world.bed.group, item)
        guard packets.count == 2 else {
            return XCTFail("the serve sent \(packets.count) packets for the row, not its signed copy and the row")
        }
        XCTAssertNotNil(Self.signedCopy(packets[0]), "the signed copy did not go first")
        XCTAssertEqual(Self.historyRow(packets[1])?.words, words)
        try assertSignedCopy(packets[0], of: packets[1], id: id, ts: ts, words: words, sent: packet, in: world.bed)
    }

    // MARK: - The long catch-up (docs/NETWORK.md C6 rule 38)

    /// A row of the history older than 200 minutes is taken back to a day and 5 minutes once its author's signed copy
    /// (02 02) verified before it: not without one, not after one that does not verify or signs other words, not past
    /// the day. A row within the 200 minutes needs none, as before.
    func testARowOlderThan200MinutesIsTakenOnlyOnceItsAuthorsSignedCopyProvedIt() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let fiveHours = now - 5 * 3600
        let pastTheDay = now - 24 * 3600 - 6 * 60
        let withinTheDay = now - 24 * 3600 - 4 * 60

        func row(_ id: UInt32, at ts: UInt64, _ words: String) {
            serve(Self.historyPacket(id: id, author: Self.authorKey, at: UInt32(ts), name: "Author", text: words),
                  from: Self.relayPeer, in: world)
        }
        func copy(_ id: UInt32, at ts: UInt64, _ words: String, by signer: Curve25519.Signing.PrivateKey) throws {
            serve(try signedCopy(by: signer, author: Self.authorKey, id: id, ts: ts, words: words, in: world.bed),
                  from: Self.relayPeer, in: world)
        }

        row(0x0C6A_0001, at: fiveHours, "No copy C6 1")
        try copy(0x0C6A_0002, at: fiveHours, "Another key C6 2", by: otherSigner)
        row(0x0C6A_0002, at: fiveHours, "Another key C6 2")
        try copy(0x0C6A_0003, at: fiveHours, "Other words C6 3", by: authorSigner)
        row(0x0C6A_0003, at: fiveHours, "Its words C6 3")
        try copy(0x0C6A_0004, at: pastTheDay, "Past the day C6 4", by: authorSigner)
        row(0x0C6A_0004, at: pastTheDay, "Past the day C6 4")
        try copy(0x0C6A_0005, at: fiveHours, "Proved C6 5", by: authorSigner)
        row(0x0C6A_0005, at: fiveHours, "Proved C6 5")
        try copy(0x0C6A_0006, at: withinTheDay, "A day and 4 minutes C6 6", by: authorSigner)
        row(0x0C6A_0006, at: withinTheDay, "A day and 4 minutes C6 6")
        row(0x0C6A_0007, at: now - 199 * 60, "199 minutes C6 7")

        let stored = Set(try rows(in: world.bed.realmManager, chat: world.bed.chat).compactMap { $0.messageText?.text })
        // A set on both sides: a set's order is new in each run.
        XCTAssertEqual(Set(stored.filter { $0.contains(" C6 ") }),
                       ["Proved C6 5", "A day and 4 minutes C6 6", "199 minutes C6 7"] as Set<String>)
        let proved = try storedRow("Proved C6 5", in: world.bed.realmManager, chat: world.bed.chat)
        XCTAssertTrue(proved.groupHistorySync)
        XCTAssertEqual(proved.dateInterval, TimeInterval(fiveHours))
    }

    // MARK: - The long part of a serve (docs/NETWORK.md C6 rule 36)

    /// The long part of a serve to a member, as the groups submanager makes it of the profile: the texts after the
    /// later of since and the member's first sight, 130 minutes old or older, newest first, each right after its
    /// signed copy: ours signed by us, a member's by the signature kept with it. Never one without a signed copy, an
    /// edited one, one that ends within a minute, nor the asker's own; nothing to a member never seen.
    func testALongPartSendsTheSignedTextsOfTheDayNewestFirst() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.relayKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        // The relay asks. This device first saw it 8 hours ago.
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)

        var dated: [(row: OCTMessageAbstract, ago: UInt64)] = []
        @discardableResult
        func signed(_ words: String, id: UInt32, ago: UInt64, from peer: UInt32 = GroupLiveSignatureTests.authorPeer,
                    key: String = GroupLiveSignatureTests.authorKey, by signer: Curve25519.Signing.PrivateKey? = nil)
            throws -> OCTMessageAbstract {
            let row = try live(words, id: id, from: peer, in: world)
            deliver(try signature(by: signer ?? authorSigner, author: key, id: id, ts: now - ago, words: words,
                                  in: world.bed), from: peer, in: world)
            dated.append((row, ago))
            return row
        }
        try signed("Three hours ago 30", id: 0x0A1B_3001, ago: 3 * 3600)
        try signed("The relay's own 30", id: 0x0C3C_3002, ago: 3 * 3600 + 600, from: Self.relayPeer,
                   key: Self.relayKey, by: otherSigner)
        dated.append((try live("Unsigned 30", id: 0x0B2B_3003, from: Self.otherPeer, in: world), 3 * 3600 + 1200))
        try signed("Four hours ago 30", id: 0x0A1B_3004, ago: 4 * 3600)
        let edited = try signed("Edited 30", id: 0x0A1B_3005, ago: 4 * 3600 + 600)
        let ending = try signed("Ending within a minute 30", id: 0x0A1B_3006, ago: 4 * 3600 + 1200)
        try signed("Five hours ago 30", id: 0x0A1B_3007, ago: 5 * 3600)
        try signed("Before the first sight 30", id: 0x0A1B_3008, ago: 9 * 3600)
        try signed("Within the 130 minutes 30", id: 0x0A1B_3009, ago: 3600)
        world.api.sendMessage(to: world.bed.chat, text: "Ours 30", type: .normal, successBlock: nil, failureBlock: nil)
        waitForWire(1, of: "02 51", on: world.tox)
        dated.append((try textRow("Ours 30", in: world.bed), 6 * 3600))
        flush(world)
        XCTAssertEqual(keptCount(world), 0)

        // As if each came when it was written.
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        for (row, ago) in dated {
            row.dateInterval = TimeInterval(now - ago)
            row.sortTimestamp = TimeInterval(now - ago)
        }
        edited.edited = true
        ending.autoDeleteExpires = Int64(now + 30) * 1000
        try realm.commitWriteTransaction()

        world.groups.setupHistSyncIfNeeded()
        let longPart = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyLongPartPacketsForGroupBlock)
        let packets = longPart(world.bed.group, false, Self.relayKey, now - 24 * 3600, TimeInterval(now))
            .map { $0.packet }
        XCTAssertEqual(packets.compactMap { Self.historyRow($0)?.words },
                       ["Three hours ago 30", "Four hours ago 30", "Five hours ago 30", "Ours 30"])
        XCTAssertEqual(packets.count, 8, "a row went without its signed copy, or something else went")
        let selfKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group)
        let ownKey = try ownSigningKey(in: world.bed)
        for index in stride(from: 0, to: packets.count - 1, by: 2) {
            let copy = try XCTUnwrap(Self.signedCopy(packets[index]), "packet \(index) is no signed copy")
            let row = try XCTUnwrap(Self.historyRow(packets[index + 1]), "packet \(index + 1) is no row")
            XCTAssertEqual(copy.id, row.id)
            XCTAssertEqual(copy.author, row.author)
            XCTAssertEqual(copy.ts, UInt64(row.ts))
            XCTAssertEqual(copy.words, row.words)
            let ours = row.words == "Ours 30"
            let author = ours ? selfKey : Self.authorKey
            XCTAssertEqual(row.author, Data(Self.hexBytes(author)), row.words)
            let signed = try preimage(author: author, id: copy.id, ts: copy.ts, words: copy.words, in: world.bed)
            XCTAssertTrue(ours ? ownKey.isValidSignature(copy.signature, for: signed)
                               : authorSigner.publicKey.isValidSignature(copy.signature, for: signed),
                          "the signed copy of \(row.words) does not verify")
        }
        let times = packets.compactMap { Self.historyRow($0)?.ts }
        XCTAssertEqual(times, [3, 4, 5, 6].map { UInt32(now - $0 * 3600) })

        XCTAssertEqual(longPart(world.bed.group, false, Self.relayKey, now - 4 * 3600 - 300, TimeInterval(now))
                        .compactMap { Self.historyRow($0.packet)?.words }, ["Three hours ago 30", "Four hours ago 30"],
                       "since did not bound the long part")
        XCTAssertEqual(longPart(world.bed.group, false, Self.writerKey, now - 24 * 3600, TimeInterval(now)).count, 0,
                       "a member never seen got a long part")
    }

    /// docs/GROUP-MODERATION.md rule 37: the long part serves no text the group's moderation keeps out, one stored
    /// before its entry came too: a text its author signed after their ban, which came live before the ban did. Their
    /// text written before the ban goes, right after its signed copy.
    func testALongPartServesNoTextTheGroupsModerationKeepsOut() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        // The relay asks. This device first saw it 8 hours ago.
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)
        let texts: [(words: String, id: UInt32, ago: UInt64)] = [
            ("Before the ban 33", 0x0A1B_3301, 5 * 3600),
            ("After the ban 33", 0x0A1B_3302, 3 * 3600),
        ]
        var rows: [OCTMessageAbstract] = []
        for text in texts {
            rows.append(try live(text.words, id: text.id, from: Self.authorPeer, in: world))
            deliver(try signature(by: authorSigner, author: Self.authorKey, id: text.id, ts: now - text.ago,
                                  words: text.words, in: world.bed), from: Self.authorPeer, in: world)
        }
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        // As if each came when it was written.
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        for (row, text) in zip(rows, texts) {
            row.dateInterval = TimeInterval(now - text.ago)
            row.sortTimestamp = TimeInterval(now - text.ago)
        }
        try realm.commitWriteTransaction()

        // The author's ban, of 4 hours ago, comes now, from a moderator: it takes no row (rule 32).
        world.tox.members.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey,
                                                       name: "Moderator", role: .moderator, online: true))
        let ban = ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.authorKey)), at: now - 4 * 3600)
        deliver(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [ban]),
                from: Self.moderatorPeer, in: world)
        XCTAssertTrue(world.groups.groupModerations.isBanned(key: Self.authorKey,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
        XCTAssertFalse(rows.contains { $0.isInvalidated }, "the ban took a row")

        world.groups.setupHistSyncIfNeeded()
        let longPart = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyLongPartPacketsForGroupBlock)
        let packets = longPart(world.bed.group, false, Self.relayKey, now - 24 * 3600, TimeInterval(now))
            .map { $0.packet }
        XCTAssertEqual(packets.compactMap { Self.historyRow($0)?.words }, ["Before the ban 33"],
                       "the long part served a text its author signed after their ban")
        XCTAssertEqual(packets.count, 2, "a row went without its signed copy, or something else went")
    }

    /// A member's long request (16 bytes) gets the 130 minutes, then the long part. Within 20 s of a serve the long
    /// part goes alone, and within 30 minutes of a long part, the long part does not go again; a plain request (8
    /// bytes) gets the 130 minutes alone, as before.
    func testALongRequestGetsTheLongPartAfterThe130MinutesAndAloneWithin20Seconds() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)
        try live("Within the 130 minutes 31", id: 0x0A1B_3101, from: Self.authorPeer, in: world)
        let old = try live("Three hours ago 31", id: 0x0A1B_3102, from: Self.authorPeer, in: world)
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: 0x0A1B_3102, ts: now - 3 * 3600,
                              words: "Three hours ago 31", in: world.bed), from: Self.authorPeer, in: world)
        flush(world)
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        old.dateInterval = TimeInterval(now - 3 * 3600)
        old.sortTimestamp = TimeInterval(now - 3 * 3600)
        try realm.commitWriteTransaction()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        func ask(_ request: Data) {
            sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: Self.relayPeer, data: request)
        }
        func served() -> [String] {
            return world.tox.packets(to: Self.relayPeer).compactMap { Self.historyRow($0)?.words }
        }

        ask(Self.historyRequest(since: nil))
        waitForRows(1, to: Self.relayPeer, on: world.tox)
        settle(1)
        XCTAssertEqual(served(), ["Within the 130 minutes 31"], "a plain request got more than the 130 minutes")

        ask(Self.historyRequest(since: now - 24 * 3600))
        waitForRows(2, to: Self.relayPeer, on: world.tox)
        settle(1)
        XCTAssertEqual(served(), ["Within the 130 minutes 31", "Three hours ago 31"],
                       "within 20 s the long part did not go alone")
        let sent = world.tox.packets(to: Self.relayPeer)
        XCTAssertNotNil(Self.signedCopy(sent[sent.count - 2]), "the row of the long part went without its signed copy")

        ask(Self.historyRequest(since: now - 24 * 3600))
        settle(1.5)
        XCTAssertEqual(world.tox.packets(to: Self.relayPeer).count, sent.count,
                       "a long request within 20 s and 30 minutes got something")

        // Another member asks with the long request first: the 130 minutes, then the long part, in one serve.
        try firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3600), in: world)
        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: Self.otherPeer,
                                         data: Self.historyRequest(since: now - 24 * 3600))
        waitForRows(2, to: Self.otherPeer, on: world.tox)
        settle(1)
        XCTAssertEqual(world.tox.packets(to: Self.otherPeer).compactMap { Self.historyRow($0)?.words },
                       ["Within the 130 minutes 31", "Three hours ago 31"],
                       "a first long request did not get the 130 minutes and then the long part")
    }

    /// docs/GROUP-MODERATION.md section 6 and rule 37: a serve is made at once and goes a packet at a time, and an
    /// entry taken while it goes keeps out what is left of the rows it keeps out. A ban of the author, dated before all
    /// their rows, is taken as their first text of the 130 minutes goes: that text went, and their texts that follow do
    /// not go, in the 130 minutes or in the long part, nor their signed copies; the other member's texts go, to the
    /// last.
    func testABanTakenDuringAServeKeepsOutWhatIsLeftOfTheRowsOfItsMember() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        // The relay asks. This device first saw it 8 hours ago.
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)
        struct Text {
            let words: String
            let id: UInt32
            let author: Bool
            let ago: UInt64
        }
        // The 130 minutes, oldest first, as they go; then the long part, newest first, its rows signed.
        let recent = [Text(words: "The author's first 34", id: 0x0A1B_3401, author: true, ago: 100 * 60),
                      Text(words: "The other's first 34", id: 0x0B2B_3402, author: false, ago: 80 * 60),
                      Text(words: "The author's second 34", id: 0x0A1B_3403, author: true, ago: 60 * 60),
                      Text(words: "The other's second 34", id: 0x0B2B_3404, author: false, ago: 40 * 60)]
        let long = [Text(words: "The author's three hours 34", id: 0x0A1B_3405, author: true, ago: 3 * 3600),
                    Text(words: "The other's four hours 34", id: 0x0B2B_3406, author: false, ago: 4 * 3600),
                    Text(words: "The author's five hours 34", id: 0x0A1B_3407, author: true, ago: 5 * 3600),
                    Text(words: "The other's six hours 34", id: 0x0B2B_3408, author: false, ago: 6 * 3600)]
        var rows: [(row: OCTMessageAbstract, ago: UInt64)] = []
        for text in recent + long {
            let peer = text.author ? Self.authorPeer : Self.otherPeer
            rows.append((try live(text.words, id: text.id, from: peer, in: world), text.ago))
            if text.ago > 130 * 60 {
                deliver(try signature(by: text.author ? authorSigner : otherSigner,
                                      author: text.author ? Self.authorKey : Self.otherKey, id: text.id,
                                      ts: now - text.ago, words: text.words, in: world.bed), from: peer, in: world)
            }
        }
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        // As if each came when it was written.
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        for (row, ago) in rows {
            row.dateInterval = TimeInterval(now - ago)
            row.sortTimestamp = TimeInterval(now - ago)
        }
        try realm.commitWriteTransaction()

        // A moderator's ban of the author, of 7 hours ago, taken on the main thread as the author's first text goes,
        // before the sync asks there of the packet that follows.
        world.tox.members.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey,
                                                       name: "Moderator", role: .moderator, online: true))
        let ban = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.authorKey)), at: now - 7 * 3600),
        ])
        let groups = world.groups
        let group = world.bed.group
        world.tox.whenSent = { [weak tox = world.tox] packet in
            guard Self.historyRow(packet)?.words == recent[0].words, let tox = tox else {
                return false
            }
            DispatchQueue.main.async {
                groups.tox(tox, groupCustomPacketWithGroupNumber: group, peerId: Self.moderatorPeer, data: ban)
            }
            return true
        }

        serve(Self.historyRequest(since: now - 24 * 3600), from: Self.relayPeer, in: world)
        waitForRow(long[3].words, to: Self.relayPeer, on: world.tox)
        settle(0.5)

        XCTAssertTrue(world.groups.groupModerations.isBanned(key: Self.authorKey,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
        let sent = world.tox.packets(to: Self.relayPeer)
        XCTAssertEqual(sent.compactMap { Self.historyRow($0)?.words },
                       [recent[0], recent[1], recent[3], long[1], long[3]].map { $0.words },
                       "a text of the banned author went after the ban was taken, or another member's did not")
        XCTAssertEqual(sent.compactMap { Self.signedCopy($0)?.words }, [long[1], long[3]].map { $0.words },
                       "a signed copy of the banned author went after the ban was taken")
    }

    // MARK: - Asking for it (docs/NETWORK.md C6 rule 35)

    /// What the client of the long catch-up reads and does through the history sync of the groups submanager: the
    /// members online but us, whether this device learned a member's signing key, the newest row of the group, and the
    /// long request, which goes to the member asked alone, never to the peer number 0 toxcore gives a key it does not
    /// list.
    func testTheHistorySyncIsTheDeviceOfTheClientOfTheLongCatchUp() throws {
        let world = try start()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let group = world.bed.group
        XCTAssertNotNil(sync.catchUp, "the sync made no client")
        XCTAssertTrue(sync.catchUpIsPublic(groupNumber: group))
        XCTAssertEqual(sync.catchUpOnlineMembers(groupNumber: group), [Self.authorKey, Self.otherKey, Self.relayKey])
        XCTAssertFalse(sync.catchUpKnows(member: Self.relayKey, groupNumber: group))
        try learnSigningKey(of: Self.relayKey, signer: otherSigner.publicKey, in: world.bed)
        XCTAssertTrue(sync.catchUpKnows(member: Self.relayKey, groupNumber: group))

        XCTAssertEqual(sync.catchUpNewestRow(groupNumber: group), 0)
        let row = try live("The newest 32", id: 0x0A1B_3201, from: Self.authorPeer, in: world)
        XCTAssertEqual(sync.catchUpNewestRow(groupNumber: group), row.dateInterval)

        sync.peerIdForPublicKeyBlock = { _, key in
            key?.caseInsensitiveCompare(Self.relayKey) == .orderedSame ? Self.relayPeer : 0
        }
        let since = UInt64(Date().timeIntervalSince1970) - 5 * 3600
        sync.catchUpAsk(member: Self.relayKey, groupNumber: group, since: since)
        sync.catchUpAsk(member: Self.writerKey, groupNumber: group, since: since)
        XCTAssertEqual(world.tox.packets(to: Self.relayPeer).filter { $0.count == 16 },
                       [OCTNgcHistoryCatchUp.longRequest(since: since)])
        XCTAssertEqual(world.tox.packets(to: 0), [], "the long request to a key toxcore does not list went to peer 0")

        // A member offline is not one to ask.
        world.tox.members.peers = world.tox.members.peers.map {
            MembersTox.Peer(peerId: $0.peerId, key: $0.key, name: $0.name, role: $0.role,
                            online: $0.peerId != Self.otherPeer)
        }
        XCTAssertEqual(sync.catchUpOnlineMembers(groupNumber: group), [Self.authorKey, Self.relayKey])
    }

    /// A request for the history to a member who came makes the client look, 10 s on, whether to ask past the 130
    /// minutes: in a group whose newest row is older, it asks a member online whose key it knows.
    func testARequestForTheHistoryMakesTheClientLookWhetherToCatchUp() throws {
        let world = try start()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let phone = CatchUpPhone(now: Date().timeIntervalSince1970, groupNumber: world.bed.group)
        phone.newest = phone.now - 5 * 3600
        phone.online = [Self.relayKey]
        phone.known = [Self.relayKey]
        sync.catchUp = phone.client

        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.relayPeer)
        let plain = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01])
        let deadline = Date().addingTimeInterval(15)
        while !world.tox.packets(to: Self.relayPeer).contains(plain), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(world.tox.packets(to: Self.relayPeer).contains(plain), "no request for the history went")
        settle(0.5)
        XCTAssertEqual(phone.pairs, "")
        phone.run(until: phone.now + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.pairs, Self.relayKey.lowercased())
    }

    /// GRP-32: the client reads the newest row as a member comes, before the request for the history goes to it 1 to 7
    /// s on. A row of the 130 minutes another member serves before that request goes, or the member asked serves after
    /// it went, does not hide an absence of 5 hours from the look 10 s on.
    func testRowsOfThe130MinutesServedBeforeTheClientLooksDoNotHideTheAbsence() throws {
        let world = try start()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let now = UInt64(Date().timeIntervalSince1970)
        try newestRow("Five hours ago 32", id: 0x0C32_0001, at: now - 5 * 3600, in: world)
        let phone = catchUpPhone(of: sync, in: world)
        phone.online = [Self.relayKey]
        phone.known = [Self.relayKey]

        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.relayPeer)
        serve(Self.historyPacket(id: 0x0C32_0002, author: Self.writerKey, at: UInt32(now - 10 * 60), name: "Writer",
                                 text: "Before the request went 32"), from: Self.otherPeer, in: world)
        waitForHistoryRequest(to: Self.relayPeer, in: world)
        serve(Self.historyPacket(id: 0x0C32_0003, author: Self.writerKey, at: UInt32(now - 5 * 60), name: "Writer",
                                 text: "After the request went 32"), from: Self.relayPeer, in: world)
        XCTAssertEqual(sync.catchUpNewestRow(groupNumber: world.bed.group), TimeInterval(now - 5 * 60),
                       "the rows served are not the newest with their own time")

        phone.run(until: phone.now + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.pairs, Self.relayKey.lowercased(), "the absence of 5 hours was not asked for")
        XCTAssertEqual(phone.asked.first?.since, now - 5 * 3600 - 5 * 60)
    }

    /// A look that finds nobody to ask keeps the row it read (C6 rule 35): a member whose key it knows, coming a minute
    /// on, is asked from the absence, though the member online before served its 130 minutes in between.
    func testALookAfterOneThatFoundNobodyToAskStartsFromTheRowThatOneRead() throws {
        let world = try start()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let now = UInt64(Date().timeIntervalSince1970)
        try newestRow("Five hours ago 32b", id: 0x0C32_0011, at: now - 5 * 3600, in: world)
        let phone = catchUpPhone(of: sync, in: world)
        // As the client asks, only a member whose key it does not know is online; it serves a row 10 minutes old.
        phone.online = [Self.otherKey]
        phone.known = [Self.relayKey]
        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.otherPeer)
        waitForHistoryRequest(to: Self.otherPeer, in: world)
        serve(Self.historyPacket(id: 0x0C32_0012, author: Self.writerKey, at: UInt32(now - 10 * 60), name: "Writer",
                                 text: "Served by the one online 32b"), from: Self.otherPeer, in: world)
        phone.run(until: phone.now + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.ended, ["no one left"])

        // A minute on, a member whose key it knows comes and is asked for the history, as the sync asks a member who
        // comes.
        phone.online.append(Self.relayKey)
        phone.run(until: phone.now + 60)
        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.relayPeer)
        waitForHistoryRequest(to: Self.relayPeer, in: world)
        phone.run(until: phone.now + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.pairs, Self.relayKey.lowercased(), "the absence of 5 hours was not asked for")
        XCTAssertEqual(phone.asked.first?.since, now - 5 * 3600 - 5 * 60)
    }

    /// A row of the history older than 130 minutes whose author's signed copy verified, served by the member the
    /// catch-up asked, is its answer: not one within the 130 minutes, one no signature proves, nor one another member
    /// served.
    func testAProvedRowOlderThan130MinutesFromTheMemberAskedAnswersTheCatchUp() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        world.groups.setupHistSyncIfNeeded()
        let phone = CatchUpPhone(now: Date().timeIntervalSince1970, groupNumber: world.bed.group)
        phone.newest = phone.now - 6 * 3600
        phone.online = [Self.relayKey]
        phone.known = [Self.relayKey]
        try XCTUnwrap(world.groups.histSync).catchUp = phone.client
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, Self.relayKey.lowercased())

        let now = UInt64(Date().timeIntervalSince1970)
        func row(_ id: UInt32, ago: UInt64, _ words: String, signed: Bool = true,
                 from peer: UInt32 = GroupLiveSignatureTests.relayPeer) throws {
            if signed {
                serve(try signedCopy(by: authorSigner, author: Self.authorKey, id: id, ts: now - ago, words: words,
                                     in: world.bed), from: peer, in: world)
            }
            serve(Self.historyPacket(id: id, author: Self.authorKey, at: UInt32(now - ago), name: "Author",
                                     text: words), from: peer, in: world)
        }
        try row(0x0C6B_0001, ago: 120 * 60, "Within the 130 minutes C6 1")
        try row(0x0C6B_0002, ago: 150 * 60, "No copy C6 2", signed: false)
        try row(0x0C6B_0003, ago: 3 * 3600, "Another member served it C6 3", from: Self.otherPeer)
        XCTAssertEqual(phone.ended, [])
        try row(0x0C6B_0004, ago: 140 * 60, "Proved C6 4")
        XCTAssertEqual(phone.ended, ["answered"])
        let stored = Set(try rows(in: world.bed.realmManager, chat: world.bed.chat).compactMap { $0.messageText?.text })
        XCTAssertTrue(stored.isSuperset(of: ["Another member served it C6 3", "Proved C6 4"]))
    }

    // MARK: - A private group (docs/NETWORK.md rule 74, GRP-36)

    /// A member this device first saw in a private group 8 hours ago, asking with the long request, gets the signed
    /// texts after the later of since and that sight up to now, those of the 130 minutes too, newest first, each right
    /// after its signed copy: never one without a signed copy nor its own; and once in 30 minutes. The plain request, a
    /// member never seen there and a member banned there, seen again since its ban, get nothing.
    func testAMemberFirstSeenInAPrivateGroupGetsTheSignedTextsUpToNowByTheLongRequest() throws {
        let world = try start(privacy: .private)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.relayKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        // The relay asks. This device first saw it 8 hours ago.
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)

        var dated: [(row: OCTMessageAbstract, ago: UInt64)] = []
        func signed(_ words: String, id: UInt32, ago: UInt64, from peer: UInt32 = GroupLiveSignatureTests.authorPeer,
                    key: String = GroupLiveSignatureTests.authorKey, by signer: Curve25519.Signing.PrivateKey? = nil)
            throws {
            let row = try live(words, id: id, from: peer, in: world)
            deliver(try signature(by: signer ?? authorSigner, author: key, id: id, ts: now - ago, words: words,
                                  in: world.bed), from: peer, in: world)
            dated.append((row, ago))
        }
        try signed("Ten minutes ago 36", id: 0x0A1B_3601, ago: 600)
        try signed("Three hours ago 36", id: 0x0A1B_3602, ago: 3 * 3600)
        try signed("The relay's own 36", id: 0x0C3C_3603, ago: 3 * 3600 + 600, from: Self.relayPeer,
                   key: Self.relayKey, by: otherSigner)
        dated.append((try live("Unsigned 36", id: 0x0B2B_3604, from: Self.otherPeer, in: world), 4 * 3600))
        try signed("Five hours ago 36", id: 0x0A1B_3605, ago: 5 * 3600)
        try signed("Before the first sight 36", id: 0x0A1B_3606, ago: 9 * 3600)
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        // As if each came when it was written.
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        for (row, ago) in dated {
            row.dateInterval = TimeInterval(now - ago)
            row.sortTimestamp = TimeInterval(now - ago)
        }
        try realm.commitWriteTransaction()

        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        func ask(_ request: Data, from peer: UInt32 = GroupLiveSignatureTests.relayPeer) {
            sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: peer, data: request)
        }

        // The receipts of the texts of a member (01 04), which went to it as they came, are no answer to a request.
        ask(Self.historyRequest(since: nil))
        settle(1.5)
        XCTAssertEqual(world.tox.packetsButReceipts(to: Self.relayPeer), [],
                       "the plain request got something in a private group")

        ask(Self.historyRequest(since: now - 24 * 3600))
        waitForRows(3, to: Self.relayPeer, on: world.tox)
        settle(1)
        let sent = world.tox.packetsButReceipts(to: Self.relayPeer)
        XCTAssertEqual(sent.compactMap { Self.historyRow($0)?.words },
                       ["Ten minutes ago 36", "Three hours ago 36", "Five hours ago 36"],
                       "the long request in a private group did not get the signed texts up to now, newest first")
        XCTAssertEqual(sent.count, 6, "a row went without its signed copy, or something else went")
        for index in stride(from: 0, to: sent.count - 1, by: 2) {
            let copy = try XCTUnwrap(Self.signedCopy(sent[index]), "packet \(index) is no signed copy")
            let row = try XCTUnwrap(Self.historyRow(sent[index + 1]), "packet \(index + 1) is no row")
            XCTAssertEqual(copy.id, row.id)
            XCTAssertEqual(copy.words, row.words)
            XCTAssertEqual(copy.ts, UInt64(row.ts))
        }

        ask(Self.historyRequest(since: now - 24 * 3600))
        settle(1.5)
        XCTAssertEqual(world.tox.packetsButReceipts(to: Self.relayPeer).count, sent.count,
                       "a second long request within 30 minutes got something")

        // A member never seen there.
        ask(Self.historyRequest(since: now - 24 * 3600), from: Self.otherPeer)
        settle(1.5)
        XCTAssertEqual(world.tox.packetsButReceipts(to: Self.otherPeer), [],
                       "a member never seen in the group got something")

        // A member banned there by a moderator, seen online again since.
        world.tox.members.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey,
                                                       name: "Moderator", role: .moderator, online: true))
        try firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3600), in: world)
        let ban = ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.otherKey)), at: now - 60)
        deliver(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [ban]),
                from: Self.moderatorPeer, in: world)
        XCTAssertTrue(world.groups.groupModerations.isBanned(key: Self.otherKey,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        world.bed.realmManager.rememberGroupMembers([["publicKeyHex": Self.otherKey, "name": "Other", "role": role,
                                                      "online": true]], for: world.bed.chat, at: TimeInterval(now))
        ask(Self.historyRequest(since: now - 24 * 3600), from: Self.otherPeer)
        settle(1.5)
        XCTAssertEqual(world.tox.packetsButReceipts(to: Self.otherPeer), [],
                       "a member banned in the group got something")
    }

    /// A member who comes to a private group whose newest row is 5 hours old makes the client ask, 10 s on, the
    /// members online whose signing key it knows with the long request from that row less 5 minutes; no plain request
    /// goes. Of the rows that come it takes those of a member it asked, each after its signed copy, from since on, one
    /// of the 130 minutes too; it drops one of a member it did not ask, one without its signed copy and one before
    /// since.
    func testAMemberWhoComesToAPrivateGroupMakesTheClientAskAndTakeTheRowsOfTheMembersAsked() throws {
        let world = try start(privacy: .private)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.relayKey, signer: otherSigner.publicKey, in: world.bed)
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        findPeersOfKeysInTheList(of: world, for: sync)
        let now = UInt64(Date().timeIntervalSince1970)
        try newestRow("Five hours ago 36b", id: 0x0C36_0001, at: now - 5 * 3600, in: world)
        let long = OCTNgcHistoryCatchUp.longRequest(since: now - 5 * 3600 - 5 * 60)

        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.relayPeer)
        let deadline = Date().addingTimeInterval(kOCTNgcHistoryCatchUpStartDelay + 10)
        while !world.tox.packets(to: Self.relayPeer).contains(long), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(world.tox.packets(to: Self.relayPeer).contains(long),
                      "the member whose key is known was not asked with the long request")
        XCTAssertTrue(world.tox.packets(to: Self.authorPeer).contains(long),
                      "the other member whose key is known was not asked with the long request")
        XCTAssertEqual(world.tox.packets(to: Self.otherPeer), [], "a member whose key is not known was asked")
        let plain = Self.historyRequest(since: nil)
        for peer in [Self.authorPeer, Self.otherPeer, Self.relayPeer] {
            XCTAssertFalse(world.tox.packets(to: peer).contains(plain), "the plain request went in a private group")
        }

        func row(_ id: UInt32, ago: UInt64, _ words: String, signed: Bool = true,
                 from peer: UInt32 = GroupLiveSignatureTests.relayPeer) throws {
            if signed {
                serve(try signedCopy(by: authorSigner, author: Self.authorKey, id: id, ts: now - ago, words: words,
                                     in: world.bed), from: peer, in: world)
            }
            serve(Self.historyPacket(id: id, author: Self.authorKey, at: UInt32(now - ago), name: "Author",
                                     text: words), from: peer, in: world)
        }
        try row(0x0C36_0002, ago: 3 * 3600, "Asked and signed 36b")
        try row(0x0C36_0003, ago: 600, "Asked, of the 130 minutes 36b")
        try row(0x0C36_0004, ago: 4 * 3600, "Asked, unsigned 36b", signed: false)
        try row(0x0C36_0005, ago: 6 * 3600, "Before since 36b")
        try row(0x0C36_0006, ago: 3 * 3600 + 60, "Not asked 36b", from: Self.otherPeer)
        let stored = Set(try rows(in: world.bed.realmManager, chat: world.bed.chat).compactMap { $0.messageText?.text })
        // A set on both sides: a set's order is new in each run.
        XCTAssertEqual(Set(stored.filter { $0.hasSuffix(" 36b") }),
                       ["Five hours ago 36b", "Asked and signed 36b", "Asked, of the 130 minutes 36b"] as Set<String>)
    }

    /// A private group whose shared state has not come here (toxcore tells no name for it yet) is none whose
    /// privacy reads as private: a member this device first saw there 8 hours ago, asking with the long request,
    /// gets nothing, and a member who comes makes the client ask nobody, 12 s on. Once the state came, the same
    /// request gets the signed text.
    func testAPrivateGroupBeforeItsStateServesNothingAndAsksNobody() throws {
        let world = try start(privacy: .private)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.relayKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        try firstSee(Self.relayKey, at: TimeInterval(now - 8 * 3600), in: world)
        // A text of the author, signed, 5 hours old: the newest row of the group, and what a serve holds.
        let words = "Five hours ago 36u"
        let id: UInt32 = 0x0A1B_36A1
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        deliver(try signature(by: authorSigner, author: Self.authorKey, id: id, ts: now - 5 * 3600, words: words,
                              in: world.bed), from: Self.authorPeer, in: world)
        flush(world)
        XCTAssertEqual(keptCount(world), 0)
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        row.dateInterval = TimeInterval(now - 5 * 3600)
        row.sortTimestamp = TimeInterval(now - 5 * 3600)
        try realm.commitWriteTransaction()
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        // Else no long request could go, and nobody asked would say nothing.
        findPeersOfKeysInTheList(of: world, for: sync)
        let request = Self.historyRequest(since: now - 24 * 3600)
        func served() -> [String] {
            return world.tox.packets(to: Self.relayPeer).compactMap { Self.historyRow($0)?.words }
        }
        // The members a long request went to.
        func asked() -> [UInt32] {
            return [Self.authorPeer, Self.otherPeer, Self.relayPeer].filter { peer in
                world.tox.packets(to: peer).contains { OCTNgcHistoryCatchUp.since(ofRequest: $0, now: now) >= 0 }
            }
        }

        world.tox.stateMissing = true
        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: Self.relayPeer, data: request)
        sync.handlePeerJoined(withGroupNumber: world.bed.group, peerId: Self.otherPeer)
        // 12 s: the look of the catch-up is 10 s after the member came.
        settle(kOCTNgcHistoryCatchUpStartDelay + 2)
        XCTAssertEqual(served(), [], "the long request in a private group before its state got something")
        XCTAssertEqual(asked(), [], "a member who came to a private group before its state made the client ask")

        world.tox.stateMissing = false
        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: Self.relayPeer, data: request)
        waitForRows(1, to: Self.relayPeer, on: world.tox)
        XCTAssertEqual(served(), [words], "the long request in the private group got nothing once its state came")
    }

    // MARK: - The profile (rule 9)

    /// A profile the app before wrote (schema 54) opens at the schema of today with its rows as they were, none with a
    /// signature or a relayer; a row keeps them from then on.
    func testAProfileOfSchema54OpensWithNoSignatureAndNoRelayer() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("live-signature-54-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("schema54.realm")
        try writeSchema54Profile(at: url) { realm in
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.uniqueIdentifier = "chat-54"
            chat.isGroup = true
            realm.add(chat)
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = "Relayed before 55"
            text.messageId = 0x0A1B_0054
            text.groupSenderPubkey = Self.authorKey
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.uniqueIdentifier = "row-54"
            message.chatUniqueIdentifier = "chat-54"
            message.dateInterval = 1_766_400_000
            message.groupHistorySync = true
            message.messageText = text
            realm.add(message)
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        // 56 since a member's file keeps its author's signature its record proved (GroupFileRecordClientTests), 57
        // since a member keeps when this device first saw it online (GroupKnownMembersTests), 58 since a row of a group
        // keeps where it stands and a group with topics the times of its rows (ForumTopicStoreTests), 59 since a text
        // of a group keeps the whole it is a part of (GroupWholeLiveTests), 60 since a row of a caption that came in
        // the fields of a BEGIN keeps the row of its file and the file the hash of the tail it came in
        // (GroupBeginCaptionTests).
        // KHANDAQ (task 57): 61 since a text of a person keeps whether it stands as a row from a push (PushRowsTests).
        XCTAssertEqual(manager.realm.configuration.schemaVersion, 61)
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        let found = try XCTUnwrap(manager.objects(with: messageClass,
                                                  predicate: NSPredicate(format: "uniqueIdentifier == %@", "row-54")))
        guard found.count == 1 else {
            return XCTFail("the row of the profile of schema 54 is gone")
        }
        let row = unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
        XCTAssertEqual(row.messageText?.text, "Relayed before 55")
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertEqual(row.messageText?.authorSigTs, 0)
        XCTAssertNil(row.messageText?.authorSig)
        XCTAssertNil(row.groupRelayerPubkey)

        let realm: RLMRealm = manager.realm
        realm.beginWriteTransaction()
        row.messageText?.authorSigTs = 1_766_400_000
        row.messageText?.authorSig = Self.pattern
        row.groupRelayerPubkey = Self.relayKey
        try realm.commitWriteTransaction()
        XCTAssertEqual(row.messageText?.authorSigTs, 1_766_400_000)
        XCTAssertEqual(row.messageText?.authorSig, Self.pattern)
        XCTAssertEqual(row.groupRelayerPubkey, Self.relayKey)
    }

    // MARK: - Helpers

    /// The groups submanager of a profile of the test's own, over a stand-in for Tox that lists the author, another
    /// member and the relay, in a public group (the history sync is for public groups only), or in a private one, where
    /// the long catch-up asks, serves and takes alone (docs/NETWORK.md rule 74).
    private struct World {
        let bed: GroupTestBed
        let tox: SignatureTox
        let groups: OCTSubmanagerGroupsImpl

        var api: OCTSubmanagerGroups {
            // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
            return groups as AnyObject as! OCTSubmanagerGroups
        }
    }

    /// Another member's phone in the same group: a profile of its own and a submanager over it.
    private struct Device {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let groups: OCTSubmanagerGroupsImpl

        var api: OCTSubmanagerGroups {
            return groups as AnyObject as! OCTSubmanagerGroups
        }
    }

    private func start(memberThere: Bool = true, privacy: OCTToxGroupPrivacyState = .public) throws -> World {
        let bed = try GroupTestBed(peerName: "This phone", privacy: privacy)
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: [
                                     MembersTox.Peer(peerId: Self.authorPeer, key: Self.authorKey, name: "Author",
                                                     role: .user, online: true),
                                     MembersTox.Peer(peerId: Self.otherPeer, key: Self.otherKey, name: "Other",
                                                     role: .user, online: true),
                                     MembersTox.Peer(peerId: Self.relayPeer, key: Self.relayKey, name: "Relay",
                                                     role: .user, online: true),
                                 ])
        let tox = SignatureTox(members: members, real: bed.tox)
        tox.memberThere = memberThere
        let groups = try submanager(over: tox, realmManager: bed.realmManager, folder: bed.directory)
        return World(bed: bed, tox: tox, groups: groups)
    }

    /// The same group over the same Tox (the pre-image names the group), with a profile of its own.
    private func secondDevice(of world: World) throws -> Device {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: world.bed.directory.appendingPathComponent("receiver.realm"), encryptionKey: nil))
        kept.append(realmManager)
        let chatIdHex = try world.bed.tox.groupChatIdHex(forGroupNumber: world.bed.group).uppercased()
        let chat = realmManager.getOrCreateGroupChat(withGroupNumber: world.bed.group, chatIdHex: chatIdHex,
                                                     groupName: "Tester 21.11", privacyState: .public)
        let groups = try submanager(over: world.tox, realmManager: realmManager, folder: world.bed.directory)
        return Device(realmManager: realmManager, chat: try XCTUnwrap(chat), groups: groups)
    }

    /// A groups submanager over `tox` and a profile. Its data source is weak: the test keeps it.
    private func submanager(over tox: SignatureTox, realmManager: OCTRealmManager,
                            folder: URL) throws -> OCTSubmanagerGroupsImpl {
        let source = SignatureSource(tox: tox, realmManager: realmManager, folder: folder.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        return groups
    }

    /// This device saw `key` announce `signer` as its signing key in the bed's group a moment ago, as the directory of
    /// keys keeps it (OCTNgcHskDirectory): in the bed's profile, or in `profile`.
    private func learnSigningKey(of key: String, signer: Curve25519.Signing.PublicKey, in bed: GroupTestBed,
                                 profile: OCTRealmManager? = nil) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let record = recordClass.init(hskPub: signer.rawRepresentation, firstSeenMs: now - 60_000, lastSeenMs: now - 1_000)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let rowKey = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: key))
        let value = try XCTUnwrap(directoryClass.encodeRecord(record))
        XCTAssertTrue((profile ?? bed.realmManager).setNgcValue(value, forKey: rowKey))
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

    /// A 02 51 of ours: our signature over our key in the group, its id, its time and `words`, and over nothing else.
    private func assertOurs(_ sent: OCTGroupLiveSignaturePacket, words: String, in bed: GroupTestBed,
                            file: StaticString = #filePath, line: UInt = #line) throws {
        let ownKey = try ownSigningKey(in: bed)
        let selfKey = try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group)
        let signed = try preimage(author: selfKey, id: sent.messageId, ts: sent.timestamp, words: words, in: bed)
        let anotherTime = try preimage(author: selfKey, id: sent.messageId, ts: sent.timestamp + 1, words: words, in: bed)
        let otherWords = try preimage(author: selfKey, id: sent.messageId, ts: sent.timestamp, words: words + ".", in: bed)
        XCTAssertTrue(ownKey.isValidSignature(sent.signature, for: signed), "our signature does not verify over our words",
                      file: file, line: line)
        XCTAssertFalse(ownKey.isValidSignature(sent.signature, for: anotherTime), "our signature verifies over another time",
                       file: file, line: line)
        XCTAssertFalse(ownKey.isValidSignature(sent.signature, for: otherWords), "our signature verifies over other words",
                       file: file, line: line)
    }

    /// The author's signed copy a serve sent of the row `row`: the 02 02 of rule 3, which verifies under the author's key.
    private func assertSignedCopy(_ packet: Data, of row: Data, id: UInt32, ts: UInt64, words: String, sent: Data,
                                  in bed: GroupTestBed) throws {
        let copy = try XCTUnwrap(Self.signedCopy(packet), "no signed copy")
        let served = try XCTUnwrap(Self.historyRow(row), "no row of the history")
        XCTAssertEqual(copy.id, id)
        XCTAssertEqual(copy.author, Data(Self.hexBytes(Self.authorKey)))
        XCTAssertEqual(copy.ts, ts)
        XCTAssertEqual(copy.words, words)
        XCTAssertEqual(copy.signature, OCTGroupLiveSignature.read(sent)?.signature)
        XCTAssertEqual(served.id, id)
        XCTAssertEqual(served.author, copy.author)
        XCTAssertEqual(served.name, copy.name)
        XCTAssertEqual(served.words, copy.words)
        let signed = try preimage(author: Self.authorKey, id: copy.id, ts: copy.ts, words: copy.words, in: bed)
        XCTAssertTrue(authorSigner.publicKey.isValidSignature(copy.signature, for: signed),
                      "the signed copy does not verify under the author's key")
    }

    /// The packet 02 51 `signer` makes of the text `id` of `author` with `words`, its own row of it at `ts`.
    private func signature(by signer: Curve25519.Signing.PrivateKey, author: String, id: UInt32, ts: UInt64,
                           words: String, in bed: GroupTestBed) throws -> Data {
        let signed = try signer.signature(for: try preimage(author: author, id: id, ts: ts, words: words, in: bed))
        return try XCTUnwrap(OCTGroupLiveSignature.packet(messageId: id, timestamp: ts, signature: signed))
    }

    /// The author's signed copy (02 02) of the text `id` of `author` with `words` at `ts`, signed by `signer` over the
    /// pre-image of section 4.3: magic, 02 02, the id, the author's key, the time in 8 bytes, the name in 25, the
    /// length of the words in 4, the words and the signature (OCTNgcHistSigBuildSignedText).
    private func signedCopy(by signer: Curve25519.Signing.PrivateKey, author: String, id: UInt32, ts: UInt64,
                            words: String, in bed: GroupTestBed) throws -> Data {
        let signed = try signer.signature(for: try preimage(author: author, id: id, ts: ts, words: words, in: bed))
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x02]
        bytes += Self.bigEndian(id)
        bytes += Self.hexBytes(author)
        bytes += (0 ..< 8).map { UInt8(truncatingIfNeeded: ts >> UInt64(56 - 8 * $0)) }
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        bytes += Self.bigEndian(UInt32(words.utf8.count))
        bytes += Array(words.utf8)
        bytes += [UInt8](signed)
        return Data(bytes)
    }

    private func preimage(author: String, id: UInt32, ts: UInt64, words: String, in bed: GroupTestBed) throws -> Data {
        let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
        return Self.preimage(groupId: groupId, author: Data(Self.hexBytes(author)), id: id, ts: ts, words: words)
    }

    /// Section 4.3: "KQ-HISTSYNC-1", the group's id, the author's key in the group, the message id, the time in 8 bytes
    /// (all big-endian) and the SHA-256 of the words in UTF-8.
    private static func preimage(groupId: Data, author: Data, id: UInt32, ts: UInt64, words: String) -> Data {
        var bytes = [UInt8]("KQ-HISTSYNC-1".utf8)
        bytes += [UInt8](groupId)
        bytes += [UInt8](author)
        bytes += bigEndian(id)
        bytes += (0 ..< 8).map { UInt8(truncatingIfNeeded: ts >> UInt64(56 - 8 * $0)) }
        bytes += [UInt8](SHA256.hash(data: Data(words.utf8)))
        return Data(bytes)
    }

    /// A packet of `peer` to the group, as toxcore hands one to the submanager.
    private func deliver(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// A text of `peer` to the group, as toxcore hands one to the submanager, and its row once it is there.
    @discardableResult
    private func live(_ words: String, id: UInt32, from peer: UInt32, in world: World) throws -> OCTMessageAbstract {
        world.groups.tox(world.tox, groupMessage: words, type: .normal, groupNumber: world.bed.group, peerId: peer,
                         messageId: id)
        return try textRow(words, in: world.bed)
    }

    /// A packet of the history sync from `peer`, as the private path hands it to the sync the submanager sets up.
    private func serve(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.setupHistSyncIfNeeded()
        world.groups.histSync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// A 0x41 of the member with that peer number, as toxcore hands it to the submanager.
    private func edit(_ id: UInt32, to words: String, at time: UInt32, from peer: UInt32, in world: World) {
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41] + Self.bigEndian(id) + Self.bigEndian(time)
            + Array(words.utf8)
        XCTAssertTrue(world.groups.handleIncomingGroupEditPacket(withGroupNumber: world.bed.group, peerId: peer,
                                                                 data: Data(packet)))
    }

    /// This device first saw the member with `key` online in the bed's group at `time`, as the list of peers had it.
    private func firstSee(_ key: String, at time: TimeInterval, in world: World) throws {
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        world.bed.realmManager.rememberGroupMembers([["publicKeyHex": key, "name": "Relay", "role": role,
                                                      "online": true]], for: world.bed.chat, at: time)
        XCTAssertEqual(world.bed.realmManager.groupMemberFirstSeen(chat: world.bed.chat, key: key), time,
                       "this device saw the member before the test did")
    }

    /// A text of the author that came live, dated `time`: the newest row of the bed's group before an absence.
    private func newestRow(_ words: String, id: UInt32, at time: UInt64, in world: World) throws {
        let row = try live(words, id: id, from: Self.authorPeer, in: world)
        let realm = try XCTUnwrap(world.bed.realmManager.realm)
        realm.beginWriteTransaction()
        row.dateInterval = TimeInterval(time)
        row.sortTimestamp = TimeInterval(time)
        try realm.commitWriteTransaction()
        XCTAssertEqual(try XCTUnwrap(world.groups.histSync).catchUpNewestRow(groupNumber: world.bed.group),
                       TimeInterval(time))
    }

    /// A phone for the client of the long catch-up in the bed's history sync, reading its newest row as the sync reads
    /// it of the profile, where the rows of a serve go.
    private func catchUpPhone(of sync: OCTNgcGroupHistSync, in world: World) -> CatchUpPhone {
        let group = world.bed.group
        let phone = CatchUpPhone(now: Date().timeIntervalSince1970, groupNumber: group)
        phone.readNewest = { sync.catchUpNewestRow(groupNumber: group) }
        sync.catchUp = phone.client
        return phone
    }

    /// Waits until the request for the history (01 01) went to `peer`, as the sync's queue sends it 1 to 7 s after the
    /// member came, and lets the main queue run what was put on it meanwhile.
    private func waitForHistoryRequest(to peer: UInt32, in world: World) {
        let plain = Self.historyRequest(since: nil)
        let deadline = Date().addingTimeInterval(15)
        while !world.tox.packets(to: peer).contains(plain), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(world.tox.packets(to: peer).contains(plain), "no request for the history went")
        settle(0.5)
    }

    /// Waits until the row of the history (01 02) with `words` went to `peer`, as the sync's queue sends them one by
    /// one.
    private func waitForRow(_ words: String, to peer: UInt32, on tox: SignatureTox) {
        let deadline = Date().addingTimeInterval(20)
        while !tox.packets(to: peer).contains(where: { Self.historyRow($0)?.words == words }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// Waits until `count` rows of the history (01 02) went to `peer`, as the sync's queue sends them one by one.
    private func waitForRows(_ count: Int, to peer: UInt32, on tox: SignatureTox) {
        let deadline = Date().addingTimeInterval(10)
        while tox.packets(to: peer).compactMap({ Self.historyRow($0) }).count < count, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// The sync finds the peer of a key among the members the stand-in for Tox lists, as toxcore finds it among the
    /// peers of the group; the real Tox of the bed knows none of them. A key nobody lists is the peer 0, ours, which a
    /// long request never goes to.
    private func findPeersOfKeysInTheList(of world: World, for sync: OCTNgcGroupHistSync) {
        let members = world.tox.members
        sync.peerIdForPublicKeyBlock = { _, key in
            guard let key = key else {
                return 0
            }
            return members.peers.first { $0.key.caseInsensitiveCompare(key) == .orderedSame }?.peerId ?? 0
        }
    }

    /// What is kept goes into the profile now, as the end of its window writes it.
    private func flush(_ world: World) {
        world.groups.writeKeptLiveSignatures()
    }

    private func keptCount(_ world: World) -> Int {
        // NSUInteger of objcTox comes into Swift as UInt.
        return Int(world.groups.liveSignatures?.keptCount() ?? 0)
    }

    private func heldCount(_ world: World) -> Int {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        return Int(world.groups.liveSignatures?.held(groupKey: world.bed.chat.uniqueIdentifier, nowMs: now) ?? 0)
    }

    private func waitForWire(_ count: Int, of entry: String, on tox: SignatureTox) {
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

    /// The row of `text` in the bed's group, once it is there (the submanager writes it from its queues).
    private func textRow(_ text: String, in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@",
                                    bed.chat.uniqueIdentifier, text)
        let deadline = Date().addingTimeInterval(10)
        while true {
            let rows = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
            if rows.count > 0 {
                // The row is of the app's class: the test sees it through its own.
                return unsafeBitCast(rows.object(at: rows.count - 1) as AnyObject, to: OCTMessageAbstract.self)
            }
            guard Date() < deadline else {
                return try XCTUnwrap(nil as OCTMessageAbstract?, "no row of \(text)")
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// The messages of a group's chat in a profile, system lines left out.
    private func rows(in realmManager: OCTRealmManager, chat: OCTChat) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        let results = try XCTUnwrap(realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO", chat.uniqueIdentifier)))
        return (0 ..< results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    private func storedRow(_ words: String, in realmManager: OCTRealmManager, chat: OCTChat) throws -> OCTMessageAbstract {
        return try XCTUnwrap(try rows(in: realmManager, chat: chat).first { $0.messageText?.text == words },
                             "no row of \(words)")
    }

    /// What the profile's file holds of the rows: read by a Realm of another thread, which sees only what was committed.
    private func onDisk(_ ids: [String],
                        of realmManager: OCTRealmManager) throws -> [String: (ts: Int64, signature: Data?)] {
        let configuration = realmManager.realm.configuration
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        let predicate = NSPredicate(format: "uniqueIdentifier IN %@", ids)
        var read: [String: (ts: Int64, signature: Data?)] = [:]
        let done = DispatchSemaphore(value: 0)
        let reader = Thread {
            autoreleasepool {
                if let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"),
                                                                  with: configuration, with: nil)?.takeUnretainedValue(),
                   let found = (messageClass as AnyObject).perform(NSSelectorFromString("objectsInRealm:withPredicate:"),
                                                                   with: opened, with: predicate)?.takeUnretainedValue() {
                    let results = unsafeBitCast(found, to: RLMResults<AnyObject>.self)
                    for index in 0 ..< results.count {
                        let row = unsafeBitCast(results.object(at: index) as AnyObject, to: OCTMessageAbstract.self)
                        read[row.uniqueIdentifier] = (row.messageText?.authorSigTs ?? 0, row.messageText?.authorSig)
                    }
                }
            }
            done.signal()
        }
        reader.start()
        XCTAssertEqual(done.wait(timeout: .now() + 30), .success, "the profile was not read from another thread")
        return read
    }

    /// A profile as the app before wrote it (schema 54): today's classes without the author's signature on a text and
    /// without the relayer on a row, nor what a file keeps of its author's signature (56).
    private func writeSchema54Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let todayURL = url.deletingLastPathComponent().appendingPathComponent("today.realm")
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: todayURL, encryptionKey: nil))
        let schema = today.realm.schema.copy() as AnyObject
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let added: [(String, [String])] = [("OCTMessageText", ["authorSigTs", "authorSig"]),
                                           ("OCTMessageAbstract", ["groupRelayerPubkey"]),
                                           ("OCTMessageFile", ["fileSigTs", "fileSha256", "fileSig", "fileTailSha256",
                                                               "fileTail"])]
        for (className, names) in added {
            let objectSchema = try XCTUnwrap(objectSchemas.first {
                ($0.value(forKey: "className") as? String) == className
            })
            let properties = try XCTUnwrap(objectSchema.value(forKey: "properties") as? [AnyObject])
            let before = properties.filter { !names.contains(($0.value(forKey: "name") as? String) ?? "") }
            XCTAssertEqual(before.count, properties.count - names.count, "today's \(className) has no \(names)")
            objectSchema.setValue(before, forKey: "properties")
        }

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 54
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"),
                                                           with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 54 did not open"),
                                      to: RLMRealm.self)
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }

    /// A message of the history sync (OCTNgcGroupHistSync, type 0x02): magic, layer 1, type 2, the message id, the
    /// author's key, the time it was sent, the author's name in 25 bytes, the text.
    private static func historyPacket(id: UInt32, author: String, at time: UInt32, name: String, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// A file of the history sync (type 0x03): magic, layer 1, type 3, the file's message id hash (32 bytes), the
    /// author's key, the time it was sent, the author's name in 25 bytes, the file's name in 255, the file.
    private static func historyFilePacket(hash: String, author: String, at time: UInt32, name: String,
                                          fileName: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x03]
        bytes += hexBytes(hash)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        let fileNameBytes = Array(fileName.utf8.prefix(255))
        bytes += fileNameBytes + [UInt8](repeating: 0, count: 255 - fileNameBytes.count)
        bytes += Array("Peace be upon you".utf8)
        return Data(bytes)
    }

    /// A request for the history (01 01): the plain one, or the long one from `since` (docs/NETWORK.md C6 rule 35).
    private static func historyRequest(since: UInt64?) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01]
        if let since = since {
            bytes += (0 ..< 8).map { UInt8(truncatingIfNeeded: since >> UInt64(56 - 8 * $0)) }
        }
        return Data(bytes)
    }

    /// A row of the history as a serve sends it (01 02): its id, its author's key, its time, the name and the words.
    private static func historyRow(_ packet: Data) -> (id: UInt32, author: Data, ts: UInt32, name: String,
                                                       words: String)? {
        let bytes = [UInt8](packet)
        guard bytes.count > 73, bytes[0 ..< 8].elementsEqual([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]) else {
            return nil
        }
        return (id: number(bytes[8 ..< 12]), author: Data(bytes[12 ..< 44]), ts: number(bytes[44 ..< 48]),
                name: name(bytes[48 ..< 73]), words: String(decoding: bytes[73...], as: UTF8.self))
    }

    /// An author's signed copy as a serve sends it (02 02): magic, 02 02, the id, the author's key, the time in 8 bytes,
    /// the name in 25, the length of the words in 4, the words, the signature.
    private static func signedCopy(_ packet: Data) -> (id: UInt32, author: Data, ts: UInt64, name: String, words: String,
                                                       signature: Data)? {
        let bytes = [UInt8](packet)
        guard bytes.count >= 81 + 64, bytes[0 ..< 8].elementsEqual([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x02]) else {
            return nil
        }
        let length = Int(number(bytes[77 ..< 81]))
        guard bytes.count == 81 + length + 64 else {
            return nil
        }
        let ts = bytes[44 ..< 52].reduce(UInt64(0)) { ($0 << 8) | UInt64($1) }
        return (id: number(bytes[8 ..< 12]), author: Data(bytes[12 ..< 44]), ts: ts, name: name(bytes[52 ..< 77]),
                words: String(decoding: bytes[81 ..< 81 + length], as: UTF8.self),
                signature: Data(bytes[(81 + length)...]))
    }

    private static func number(_ bytes: ArraySlice<UInt8>) -> UInt32 {
        return bytes.reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
    }

    private static func name(_ field: ArraySlice<UInt8>) -> String {
        return String(decoding: field.prefix { $0 != 0 }, as: UTF8.self)
    }

    private static var repositoryRoot: URL {
        return URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
    }

    private static func sha256Hex(_ data: Data) -> String {
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// An array objcTox hands over, read through NSArray. Its objects can be of the app's copy of their class (objcTox
    /// is in the test bundle as well, GroupTestBed.appClass), which a Swift array of the test's copy does not take: the
    /// test stopped at its first element ("NSArray element failed to match the Swift Array Element type").
    private static func objects<T: AnyObject>(_ array: [T], as type: T.Type) -> [T] {
        let raw = array as NSArray
        return (0 ..< raw.count).map { unsafeBitCast(raw.object(at: $0) as AnyObject, to: type) }
    }

    private static func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }

    private static func hexBytes(_ hex: String) -> [UInt8] {
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex, let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) {
            bytes.append(UInt8(hex[index ..< next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }
}

/// Stands in for OCTTox: the members (MembersTox), a group that is connected and reaches somebody while the member is
/// there, and what goes to it: the texts toxcore takes, with the ids it gives them, and the packets 02 69, 01 41 and
/// 02 51, the last kept for the test to read; and the packets that go to one member, which the history's serves send.
/// The group's name is the real Tox's, or none while the test says that the group's shared state has not come.
/// Read from the tox queue and the sync's: locked.
private final class SignatureTox: NSObject {
    let members: MembersTox
    private let real: OCTTox
    private let lock = NSLock()
    private var there = true
    private var missing = false
    private var sent: [String] = []
    private var signed: [Data] = []
    private var toMembers: [(peer: UInt32, packet: Data)] = []
    private var lastId: UInt32 = 0x0BEE_0000
    private var onSent: ((Data) -> Bool)?

    init(members: MembersTox, real: OCTTox) {
        self.members = members
        self.real = real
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

    /// Whether the group's shared state has not come here yet: toxcore tells no name for the group then, which
    /// OCTSubmanagerGroupsImpl groupSyncedOnTox reads.
    var stateMissing: Bool {
        get { return locked { missing } }
        set { locked { missing = newValue } }
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return stateMissing ? "" : ((try? real.groupName(forGroupNumber: groupNumber)) ?? "")
    }

    var wire: [String] {
        return locked { sent }
    }

    var signatures: [Data] {
        return locked { signed }
    }

    var lastMessageId: UInt32 {
        return locked { lastId }
    }

    /// Run on the queue that sends, right after each packet to a member is kept, until it returns true: what a test
    /// does as the packets of a serve go.
    var whenSent: ((Data) -> Bool)? {
        get { return locked { onSent } }
        set { locked { onSent = newValue } }
    }

    /// The packets that went to the member with that peer number, in their order.
    func packets(to peer: UInt32) -> [Data] {
        return locked { toMembers.filter { $0.peer == peer }.map { $0.packet } }
    }

    /// The same but the receipts (01 04, 12 bytes) the sync sends a member 200 ms after each text of its own comes.
    func packetsButReceipts(to peer: UInt32) -> [Data] {
        let receipt: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x04]
        return packets(to: peer).filter { $0.count != 12 || [UInt8]($0.prefix(8)) != receipt }
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        let then: ((Data) -> Bool)? = locked {
            toMembers.append((peer: peerId, packet: data))
            return onSent
        }
        if let then = then, then(data) {
            locked { onSent = nil }
        }
        return true
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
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
        let id: UInt32 = locked {
            lastId += 1
            sent.append("text \(message)")
            return lastId
        }
        messageId?.pointee = id
        return true
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        let bytes = [UInt8](data)
        if OCTGroupLiveSignature.isLiveSignature(data) {
            locked {
                sent.append("02 51")
                signed.append(data)
            }
        }
        else if OCTGroupWrittenTime.isWrittenTime(data) {
            locked { sent.append("02 69") }
        }
        else if bytes.count >= 8, bytes[6] == 0x01, bytes[7] == 0x41 {
            locked { sent.append("01 41") }
        }
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, and a folder of the test's own for the files the history brings (OCTFileStorageProtocol).
private final class SignatureSource: NSObject {
    private let tox: SignatureTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: SignatureTox, realmManager: OCTRealmManager, folder: String) {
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
