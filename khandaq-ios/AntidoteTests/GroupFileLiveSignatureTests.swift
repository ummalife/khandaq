// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import UIKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rules 2 to 4 and 7): the signature of a file of the
 group right after its offer (02 52), as the groups submanager of objcTox sends it and takes it, with a profile of the
 test's own (GroupTestBed) and a stand-in for Tox that keeps every packet it is handed. A file of ours goes with its
 02 52 right after its 01 11 or each BEGIN, to the group or to the member alone that asked for the whole file: our
 signature over what that offer says, its time and the hash of the whole file. Our row keeps what it signed. A member's
 02 52 is kept with the row of its file only from the peer its offer came from, with the key this device learned live
 for it, when it verifies over what that offer said and the bytes of a 01 11 have its hash: before the row of the file
 or after it, by either path. The bytes of a file in chunks with another hash drop it, and a file gone says nothing of
 it. A member's file this device holds goes to a member that asks this device alone for it (02 54) as its author's BEGIN
 and chunks, while rule 7 lets it. What the rows keep goes on in the records (02 53) of the serves of the history: the
 130 minutes, the long part of a long catch-up after them, and a new member's session, a member's file this device holds
 saying so. The members' signing keys are CryptoKit's, made for one run. KHANDAQ (GRP-28, 28.12.2026): the long
 catch-up of a private group (docs/NETWORK.md rule 74) sends the signed record of each of its files alone, in its place,
 up to now, under a cap of its own; there a file written after this device first ran with the condition of rule 7 goes,
 from a holder or from its author, only to a member this device first saw there before the file and does not hold
 banned, unless it holds the group's history for new members Visible. A file of ours of v2, which no one signs, goes
 so by the time its row shows. KHANDAQ (GRP-28, docs/POWER.md, 29.12.2026): there, a file of ours that waits for a
 member it goes to, and a caption kept for the offer of its file, are no work for a push wake or for the pace of the
 loop (BackgroundActivity) once a check of the queue of the group found them so; a member's join makes such a file
 work again until the next flush of that group, as a start of the app does until a flush finds it so. KHANDAQ (GRP-28,
 rule 7, 29.12.2026): the caption of such a file whose rows its send did not write goes only as its rows, under that
 file, or not at all; what holds a caption for the offer of its file, and whom its wake is for, follow what rule 7
 decided for the send of that file in the run; a text of ours right under a file is a row of its caption only when it
 is flagged as one. KHANDAQ (GRP-28, rule 7, 29.12.2026): a file that goes to the one member that asked for it, a file
 of ours whole or the chunks it asked for, or a member's file this device holds, goes no further to that member from
 the next packet once rule 7 no longer lets it go there: a ban of that member, our removal of it, or its group read as
 private where that member was never seen, in the middle of the send, after a start of the app too.
 */
final class GroupFileLiveSignatureTests: XCTestCase {
    // Keys in the group, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private static let authorKey = String(repeating: "A17A", count: 16)
    private static let otherKey = String(repeating: "B2B2", count: 16)
    /// A member whose signing key this device never learned.
    private static let writerKey = String(repeating: "D4D4", count: 16)
    private static let authorPeer: UInt32 = 9
    private static let otherPeer: UInt32 = 11
    private static let writerPeer: UInt32 = 13
    /// A moderator of the group, whose entries its moderation takes (GRP-33).
    private static let moderatorKey = String(repeating: "E5E5", count: 16)
    private static let moderatorPeer: UInt32 = 15
    /// A member this device first saw in a private group after a file there (GRP-28, 28.12.2026).
    private static let lateKey = String(repeating: "C3C3", count: 16)
    private static let latePeer: UInt32 = 17
    /// A member a moderator banned in a private group.
    private static let bannedKey = String(repeating: "F6F6", count: 16)
    private static let bannedPeer: UInt32 = 19
    /// The founder of a group, whose word on the group's history for new members this device takes (02 66).
    private static let founderKey = String(repeating: "9A9A", count: 16)
    private static let founderPeer: UInt32 = 21
    /// Where this device keeps the time it first ran with the condition of rule 7 in a private group, in Unix seconds.
    private static let privateRuleKey = "kqgroupfile_private_rule_since"
    private static let groupsSource =
        "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    /// The bytes of a chunk of a file of v1 (OCTNgcGroupFileTransfer).
    private static let chunkPayload = 37000 - 48
    /// A file in chunks: two whole chunks and a part.
    private static let chunked = 2 * chunkPayload + 77
    /// A file of ours in ten chunks, and what of it goes to a member alone (GRP-28, rule 7).
    private static let tenChunks = 9 * chunkPayload + 500
    private static let tenChunksAlone = ["01 12", "02 52"] + Array(repeating: "01 13", count: 10)
    /// What of a file of ours of one packet goes to a member alone (GRP-28, rule 7, 29.12.2026).
    private static let onePacketAlone = ["01 12", "02 52", "01 13"]

    /// The history-signing keys of the members, made for this run and never written anywhere.
    private let authorSigner = Curve25519.Signing.PrivateKey()
    private let otherSigner = Curve25519.Signing.PrivateKey()
    private let writerSigner = Curve25519.Signing.PrivateKey()

    private var beds: [GroupTestBed] = []
    /// The submanagers and their data sources, which they hold weakly.
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - A file of ours (rule 2)

    /// A file of ours in one packet goes with its 02 52 right after its 01 11, to the group: our signature over what the
    /// 01 11 says, the time it says and the hash of its bytes. Our row keeps what it signed.
    func testOurFileInOnePacketGoesWithItsSignatureRightAfterIt() throws {
        let world = try start()
        let bytes = Self.bytes(1_000, seed: 0x31)
        world.api.sendFile(atPath: try Self.ourFile("note.bin", bytes: bytes, in: world.bed), to: world.bed.chat,
                           moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        let packets = world.tox.toGroup(ofFile: fileId)
        XCTAssertEqual(Self.kinds(packets), ["01 11", "02 52"], "the 02 52 did not go right after the 01 11")
        XCTAssertTrue(world.tox.toMembers(ofFile: fileId).isEmpty, "a packet of the file went to a member alone")
        guard packets.count == 2 else {
            return
        }
        let offer = try XCTUnwrap(OCTGroupFileSignature.offer(of: packets[0]))
        let sent = try XCTUnwrap(OCTGroupFileSignature.read(packets[1]))
        XCTAssertEqual(sent.fileId, fileId)
        XCTAssertEqual(sent.timestamp, offer.created, "the 02 52 does not say the time of its 01 11")
        XCTAssertEqual(sent.fileSha256, GroupFileVectors.sha256(bytes), "the 02 52 does not say the hash of the bytes")
        try assertOurs(sent, over: offer, in: world.bed)
        try assertKept(sent, tail: Data(), on: row, what: "our row")
    }

    /// A file of ours in chunks goes with its 02 52 right after its BEGIN, before its chunks: our signature over what the
    /// BEGIN says, its tail among it, the time it says and the hash of the whole file. Our row keeps what it signed, the
    /// tail with it.
    func testOurFileInChunksGoesWithItsSignatureRightAfterItsBegin() throws {
        let world = try start()
        let bytes = Self.photo(count: 100_000, seed: 0x32)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: bytes, in: world.bed), to: world.bed.chat,
                           moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        let packets = world.tox.toGroup(ofFile: fileId)
        XCTAssertEqual(Self.kinds(packets), ["01 12", "02 52", "01 13", "01 13", "01 13"],
                       "the 02 52 did not go right after the BEGIN, before the chunks")
        guard packets.count == 5 else {
            return
        }
        let offer = try XCTUnwrap(OCTGroupFileSignature.offer(of: packets[0]))
        XCTAssertFalse(offer.tail.isEmpty, "the BEGIN of the photo carries no tail")
        XCTAssertEqual(offer.size, UInt64(bytes.count))
        XCTAssertEqual(offer.name, Data("photo.jpg".utf8))
        let sent = try XCTUnwrap(OCTGroupFileSignature.read(packets[1]))
        XCTAssertEqual(sent.timestamp, offer.created, "the 02 52 does not say the time of its BEGIN")
        XCTAssertEqual(sent.fileSha256, GroupFileVectors.sha256(bytes), "the 02 52 does not say the hash of the file")
        try assertOurs(sent, over: offer, in: world.bed)
        try assertKept(sent, tail: offer.tail, on: row, what: "our row")
    }

    /// A member asks for the whole of a file of ours in one packet (a REQUEST of no chunk): it goes to that member alone
    /// as a BEGIN and its chunk, and its 02 52 right after that BEGIN, over what the BEGIN says: the tail made from the
    /// photo too, which its 01 11 does not carry.
    func testAMemberThatAsksForTheWholeFileGetsItsSignatureRightAfterItsBegin() throws {
        let world = try start()
        let bytes = Self.photo(count: 20_000, seed: 0x33)
        world.api.sendFile(atPath: try Self.ourFile("small.jpg", bytes: bytes, in: world.bed), to: world.bed.chat,
                           moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)
        let toGroup = world.tox.toGroup(ofFile: fileId)
        XCTAssertEqual(Self.kinds(toGroup), ["01 11", "02 52"], "the 02 52 did not go right after the 01 11")

        var request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x14])
        request.append(fileId)
        request.append(Data(count: 4))
        world.groups.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: Self.otherPeer,
                         data: request)
        XCTAssertTrue(Self.within(seconds: 20) { world.tox.toMember(Self.otherPeer, ofFile: fileId).count >= 3 },
                      "the whole file did not go to the member that asked for it")
        let alone = world.tox.toMember(Self.otherPeer, ofFile: fileId)
        XCTAssertEqual(Self.kinds(alone), ["01 12", "02 52", "01 13"],
                       "the 02 52 did not go to the member right after the BEGIN, before the chunk")
        guard alone.count == 3, toGroup.count == 2 else {
            return
        }
        let begin = try XCTUnwrap(OCTGroupFileSignature.offer(of: alone[0]))
        XCTAssertFalse(begin.tail.isEmpty, "the BEGIN of the photo carries no tail")
        let sent = try XCTUnwrap(OCTGroupFileSignature.read(alone[1]))
        XCTAssertEqual(sent.timestamp, begin.created, "the 02 52 does not say the time of its BEGIN")
        XCTAssertEqual(sent.fileSha256, GroupFileVectors.sha256(bytes), "the 02 52 does not say the hash of the file")
        try assertOurs(sent, over: begin, in: world.bed)
        XCTAssertNotEqual(alone[1], toGroup[1], "the 02 52 of the 01 11 went with the BEGIN")
    }

    // MARK: - A member's file (rule 3)

    /// A member's 02 52 that came right after the BEGIN of its file is kept at once with the row its offer wrote
    /// (GRP-16, docs/PARITY.md): the time and the hash it says, the signature, the tail of the BEGIN and its hash. The
    /// signed bytes keep it.
    func testAMembersSignatureThatCameRightAfterTheBeginOfItsFileIsKeptWithItsRow() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let shared = Self.file(0x4A, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let created = Self.recently()
        let packets = Self.packets(of: shared, created: created)
        let signature = try signaturePacket(of: shared, created: created, signer: authorSigner, in: world.bed)

        // The row of a BEGIN is written on the main queue as its offer comes, before the transfer takes the BEGIN.
        deliver(packets[0], from: Self.authorPeer, in: world)
        let row = try XCTUnwrap(rowOf(shared, in: world), "the offer of the file wrote no row")
        deliver(signature, from: Self.authorPeer, in: world)
        XCTAssertNotNil(row.messageFile?.fileSig, "the 02 52 right after the BEGIN was not kept with its row at once")
        let sent = try XCTUnwrap(OCTGroupFileSignature.read(signature))
        try assertKept(sent, tail: shared.tail, on: row, what: "the member's row")

        for chunk in packets.dropFirst() {
            deliver(chunk, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { row.messageFile?.fileType == .ready }, "the bytes did not come")
        try waitForTheChecks(in: world, tag: 0x4B)
        XCTAssertEqual(row.messageFile?.fileSig, sent.signature, "the signed bytes dropped the signature")
    }

    /// A member's 02 52 that came once the row of its file was there is kept with it at once: a file in chunks that waits
    /// for a tap, whose row its BEGIN made, and a file in one packet that came whole.
    func testAMembersSignatureThatCameAfterTheRowOfItsFileIsKeptWithIt() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let created = Self.recently()

        downloads(false, in: world)
        let waiting = Self.file(0x4C, name: "film.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        deliver(Self.packets(of: waiting, created: created)[0], from: Self.authorPeer, in: world)
        let waits = try XCTUnwrap(rowOf(waiting, in: world), "the BEGIN of a file that waits for a tap made no row")
        XCTAssertNil(waits.messageFile?.fileSig)
        let waitingSignature = try signaturePacket(of: waiting, created: created, signer: authorSigner, in: world.bed)
        deliver(waitingSignature, from: Self.authorPeer, in: world)
        XCTAssertNotNil(waits.messageFile?.fileSig, "the 02 52 was not kept with the row of its file at once")
        try assertKept(try XCTUnwrap(OCTGroupFileSignature.read(waitingSignature)), tail: waiting.tail, on: waits,
                       what: "the row that waits for a tap")

        downloads(true, in: world)
        let voice = Self.file(0x4D, name: "voice.m4a", count: 900)
        deliver(Self.single(of: voice, created: created), from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { self.rowOf(voice, in: world)?.messageFile?.fileType == .ready },
                      "the file in one packet did not come")
        let voiceRow = try XCTUnwrap(rowOf(voice, in: world))
        XCTAssertNil(voiceRow.messageFile?.fileSig)
        let voiceSignature = try signaturePacket(of: voice, created: created, signer: authorSigner, in: world.bed)
        deliver(voiceSignature, from: Self.authorPeer, in: world)
        XCTAssertNotNil(voiceRow.messageFile?.fileSig, "the 02 52 was not kept with the row of its file at once")
        try assertKept(try XCTUnwrap(OCTGroupFileSignature.read(voiceSignature)), tail: Data(), on: voiceRow,
                       what: "the row of the file in one packet")
    }

    /// A 02 52 from another peer than the one the offer of its file came from is not kept, whoever signed it: here the
    /// other member signs the author's file as its own right after the author's BEGIN.
    func testASignatureFromAnotherPeerThanItsOffersIsNotKept() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        let shared = Self.file(0x5A, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let created = Self.recently()
        let signature = try signaturePacket(of: shared, created: created, signer: otherSigner, in: world.bed,
                                            author: Self.otherKey)

        deliver(Self.packets(of: shared, created: created)[0], from: Self.authorPeer, in: world)
        deliver(signature, from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { self.rowOf(shared, in: world) != nil }, "the BEGIN made no row")
        XCTAssertNil(rowOf(shared, in: world)?.messageFile?.fileSig, "another peer's 02 52 was kept with the author's file")
    }

    /// A 02 52 is not kept when it does not verify over what the offer of its file said with the key this device learned
    /// for its peer, when that peer's key was never learned, when it says another hash than the bytes of its 01 11, nor
    /// when it came before the offer of its file.
    func testASignatureThatDoesNotProveTheOfferOfItsFileIsNotKept() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        // Each file waits for a tap: its offer makes its row at once.
        downloads(false, in: world)
        let created = Self.recently()

        let anotherKey = Self.file(0x5B, name: "a.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let anotherKeySignature = try signaturePacket(of: anotherKey, created: created, signer: otherSigner, in: world.bed)
        let anotherTime = Self.file(0x5C, name: "b.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let anotherTimeSignature = try signaturePacket(of: anotherTime, created: created, signer: authorSigner,
                                                       in: world.bed, said: UInt64(created) + 1)
        let unlearned = Self.file(0x5D, name: "c.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let unlearnedSignature = try signaturePacket(of: unlearned, created: created, signer: writerSigner, in: world.bed,
                                                     author: Self.writerKey)
        let anotherHash = Self.file(0x5E, name: "d.m4a", count: 900)
        let anotherHashSignature = try signaturePacket(of: anotherHash, created: created, signer: authorSigner,
                                                       in: world.bed, hash: Data(repeating: 0x5A, count: 32))
        let cases: [(what: String, file: SharedFile, peer: UInt32, offer: Data, signature: Data)] = [
            ("signed with another key", anotherKey, Self.authorPeer, Self.packets(of: anotherKey, created: created)[0],
             anotherKeySignature),
            ("that says another time than it signed", anotherTime, Self.authorPeer,
             Self.packets(of: anotherTime, created: created)[0], anotherTimeSignature),
            ("of a member whose key was never learned", unlearned, Self.writerPeer,
             Self.packets(of: unlearned, created: created)[0], unlearnedSignature),
            ("that says another hash than the bytes of its 01 11", anotherHash, Self.authorPeer,
             Self.single(of: anotherHash, created: created), anotherHashSignature),
        ]
        for item in cases {
            deliver(item.offer, from: item.peer, in: world)
            let row = try XCTUnwrap(rowOf(item.file, in: world), "the offer made no row: \(item.what)")
            deliver(item.signature, from: item.peer, in: world)
            XCTAssertNil(row.messageFile?.fileSig, "a 02 52 \(item.what) was kept")
        }

        let early = Self.file(0x5F, name: "e.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        deliver(try signaturePacket(of: early, created: created, signer: authorSigner, in: world.bed), from: Self.authorPeer,
                in: world)
        deliver(Self.packets(of: early, created: created)[0], from: Self.authorPeer, in: world)
        let row = try XCTUnwrap(rowOf(early, in: world), "the BEGIN made no row")
        XCTAssertNil(row.messageFile?.fileSig, "a 02 52 that came before the offer of its file was kept")
    }

    /// The bytes of a member's file in chunks with another hash than its 02 52 said drop the signature its row kept, and
    /// the file stays as it came.
    func testBytesWithAnotherHashThanTheSignatureSaidDropIt() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let shared = Self.file(0x6A, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let other = SharedFile(fileId: shared.fileId, name: shared.name, bytes: Data(shared.bytes.reversed()),
                               tail: shared.tail)
        let created = Self.recently()
        let packets = Self.packets(of: other, created: created)

        deliver(packets[0], from: Self.authorPeer, in: world)
        deliver(try signaturePacket(of: shared, created: created, signer: authorSigner, in: world.bed), from: Self.authorPeer,
                in: world)
        XCTAssertTrue(Self.within(seconds: 10) { self.rowOf(shared, in: world)?.messageFile?.fileSig != nil },
                      "the 02 52 was not kept")
        let row = try XCTUnwrap(rowOf(shared, in: world))
        for chunk in packets.dropFirst() {
            deliver(chunk, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { row.messageFile?.fileType == .ready }, "the bytes did not come")
        XCTAssertTrue(Self.within(seconds: 15) { row.messageFile?.fileSig == nil },
                      "bytes with another hash than the signed one kept the signature")
        XCTAssertNil(row.messageFile?.fileSha256)
        XCTAssertEqual(row.messageFile?.fileSigTs, 0)
        XCTAssertNil(row.messageFile?.fileTailSha256)
        XCTAssertNil(row.messageFile?.fileTail)
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(row.messageFile?.filePath())), other.bytes,
                       "the file did not stay as it came")
    }

    /// A 02 52 that comes once the file of its row is gone from the device is kept: a file that cannot be read says
    /// nothing of the signature (a row or a file deleted ends the read of its file).
    func testASignatureThatComesOnceItsFileIsGoneIsKept() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let shared = Self.file(0x6B, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let created = Self.recently()
        for packet in Self.packets(of: shared, created: created) {
            deliver(packet, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { self.rowOf(shared, in: world)?.messageFile?.fileType == .ready },
                      "the file did not come")
        let row = try XCTUnwrap(rowOf(shared, in: world))
        try FileManager.default.removeItem(atPath: try XCTUnwrap(row.messageFile?.filePath()))

        let signature = try signaturePacket(of: shared, created: created, signer: authorSigner, in: world.bed)
        deliver(signature, from: Self.authorPeer, in: world)
        try assertKept(try XCTUnwrap(OCTGroupFileSignature.read(signature)), tail: shared.tail, on: row,
                       what: "the row whose file is gone")
        try waitForTheChecks(in: world, tag: 0x6C)
        XCTAssertNotNil(row.messageFile?.fileSig, "a file gone dropped the signature")
    }

    /// A 02 52 that comes to us alone right after a BEGIN that came so, as the answer to a REQUEST goes, is kept as well.
    func testASignatureThatCameToUsAloneIsKept() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let shared = Self.file(0x6D, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let created = Self.recently()
        let signature = try signaturePacket(of: shared, created: created, signer: authorSigner, in: world.bed)

        serve(Self.packets(of: shared, created: created)[0], from: Self.authorPeer, in: world)
        serve(signature, from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { self.rowOf(shared, in: world)?.messageFile?.fileSig != nil },
                      "the 02 52 that came to us alone was not kept")
        try assertKept(try XCTUnwrap(OCTGroupFileSignature.read(signature)), tail: shared.tail,
                       on: try XCTUnwrap(rowOf(shared, in: world)), what: "the member's row")
    }

    // MARK: - A member that holds a file (rule 7)

    /// A member's file this device holds whole, keeping its author's signature over its name and its tail, goes to a
    /// member that asks this device alone for it (02 54), once its bytes were read for the signed hash in this run: the
    /// author's BEGIN, with the author's id, the time the author signed, the name and the tail the signature covers,
    /// then its chunks, to that member alone, with no 02 52. Nothing goes while the downloads setting would not take
    /// the file by itself now, nor for a 02 54 that came to the whole group.
    func testAMembersFileThisDeviceHoldsGoesToAMemberThatAsksItAlone() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        var takes = false
        let api = world.api
        api.groupFileWouldComeByItself = { _, _, _ in takes }
        let date = (Date().timeIntervalSince1970 - 600).rounded(.down)
        let held = Self.file(0x81, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        _ = try memberRow(held.name, tag: 0x81, size: Self.chunked, onDevice: true, tail: held.tail, at: date,
                          signer: authorSigner, in: world.bed)
        let request = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: held.fileId, chunks: []))
        // Whether a packet of the file went anywhere within a second.
        func sentWithinASecond() -> Bool {
            return Self.within(seconds: 1) {
                !world.tox.toMembers(ofFile: held.fileId).isEmpty || !world.tox.toGroup(ofFile: held.fileId).isEmpty
            }
        }

        serve(request, from: Self.otherPeer, in: world)
        XCTAssertFalse(sentWithinASecond(), "a file the downloads setting would not take by itself now went")
        takes = true
        deliver(request, from: Self.otherPeer, in: world)
        XCTAssertFalse(sentWithinASecond(), "a 02 54 that came to the whole group got the file")

        serve(request, from: Self.otherPeer, in: world)
        let expected = Self.packets(of: held, created: UInt32(date) - 5)
        XCTAssertTrue(Self.within(seconds: 30) {
            world.tox.toMember(Self.otherPeer, ofFile: held.fileId).count >= expected.count
        }, "the file did not go to the member that asked for it")
        let sent = world.tox.toMember(Self.otherPeer, ofFile: held.fileId)
        XCTAssertEqual(Self.kinds(sent), ["01 12", "01 13", "01 13", "01 13"], "not a BEGIN and the chunks, nor alone")
        XCTAssertEqual(sent, expected, "the file did not go as its author's BEGIN and chunks")
        XCTAssertEqual(world.tox.toMembers(ofFile: held.fileId).count, sent.count, "the file went to another member")
        XCTAssertTrue(world.tox.toGroup(ofFile: held.fileId).isEmpty, "the file went to the group")
    }

    /// A member that asks this device alone with 02 54 for a file of ours gets it as its REQUEST of the whole file
    /// would (rule 7): the BEGIN, our 02 52 right after it, and the chunk, to that member alone.
    func testAFileOfOursThatAMemberAsksOfAHolderGoesAsItsRequestWould() throws {
        let world = try start()
        let bytes = Self.photo(count: 20_000, seed: 0x35)
        world.api.sendFile(atPath: try Self.ourFile("ours.jpg", bytes: bytes, in: world.bed), to: world.bed.chat,
                           moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        serve(try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: fileId, chunks: [])), from: Self.otherPeer,
              in: world)
        XCTAssertTrue(Self.within(seconds: 20) { world.tox.toMember(Self.otherPeer, ofFile: fileId).count >= 3 },
                      "the whole file did not go to the member that asked for it")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), ["01 12", "02 52", "01 13"],
                       "the file did not go as its REQUEST of the whole file would")
    }

    // MARK: - The records of the serves (rule 4)

    /// The serve of the 130 minutes sends the record (02 53) of each file in its place among the rows it sends: the
    /// author's film of many packets between our texts around it, signed as its row keeps the author's signature, with
    /// its tail; the author's note of one packet signed, right before its 01 03; a writer's note nobody signed with its
    /// 01 03 alone; our photo, the newest, last, signed with our key and saying this device holds it. The member the
    /// serve is for gets no record of its own file, and no member's file says this device holds it.
    func testThe130MinutesSendEachFilesRecordInItsPlace() throws {
        let served = try servedRows()
        let world = served.world
        world.groups.setupHistSyncIfNeeded()
        let historyServe = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historySyncPacketsForGroupBlock)

        let packets = historyServe(world.bed.group, Self.otherPeer).map { $0.packet }

        let names = try served.names()
        XCTAssertEqual(packets.compactMap { Self.said($0, texts: ["Before the film", "After the film"], names: names) },
                       ["01 02 Before the film", "02 53 film.mp4", "01 02 After the film", "02 53 note.txt",
                        "01 03 note.txt", "01 03 plain.txt", "02 53 photo.jpg"])
        let records = packets.compactMap { OCTGroupFileRecord.read($0) }
        let film = try XCTUnwrap(records.first { $0.name == Data("film.mp4".utf8) }, "the film has no record")
        XCTAssertEqual(film.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertEqual(film.authorKey, Data(Self.hexBytes(Self.authorKey)))
        XCTAssertEqual(film.authorName, Data("Author".utf8))
        XCTAssertEqual(film.size, 900_000)
        XCTAssertEqual(film.tail, GroupFileVectors.videoTail)
        XCTAssertTrue(try verifies(film, with: authorSigner.publicKey, in: world.bed))
        let note = try XCTUnwrap(records.first { $0.name == Data("note.txt".utf8) }, "the note has no record")
        XCTAssertEqual(note.flags, kOCTGroupFileRecordFlagSigned, "a member's file says this device holds it")
        XCTAssertEqual(note.tailSha256, GroupFileVectors.sha256(Data()))
        XCTAssertTrue(try verifies(note, with: authorSigner.publicKey, in: world.bed))
        let photo = try XCTUnwrap(records.first { $0.name == Data("photo.jpg".utf8) }, "our photo has no record")
        XCTAssertEqual(photo.flags, kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds)
        XCTAssertEqual(photo.tail, served.ours.messageFile?.fileTail)
        XCTAssertTrue(try verifies(photo, with: try ownSigningKey(in: world.bed), in: world.bed))
    }

    /// The record of a member's file that this device holds whole and would send to a member that asks it alone says so
    /// (bit 1, rules 4 and 7): the author's note here, signed, while the downloads setting would take it by itself now;
    /// not once the setting would not, and never the film this device does not hold.
    func testTheRecordOfAMembersFileThisDeviceHoldsSaysSo() throws {
        let served = try servedRows()
        let world = served.world
        world.groups.setupHistSyncIfNeeded()
        let historyServe = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historySyncPacketsForGroupBlock)
        var takes = true
        let api = world.api
        api.groupFileWouldComeByItself = { _, _, _ in takes }
        // The flags of the record of the file named `name` in the serve of the 130 minutes to the other member.
        func flags(of name: String) throws -> UInt8 {
            let records = historyServe(world.bed.group, Self.otherPeer)
                .compactMap { OCTGroupFileRecord.read($0.packet) }
            return try XCTUnwrap(records.first { $0.name == Data(name.utf8) }, "\(name) has no record").flags
        }

        XCTAssertEqual(try flags(of: "note.txt"), kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds,
                       "the record of a member's file this device holds does not say so")
        XCTAssertEqual(try flags(of: "film.mp4"), kOCTGroupFileRecordFlagSigned,
                       "the record of a member's file this device does not hold says it holds it")
        takes = false
        XCTAssertEqual(try flags(of: "note.txt"), kOCTGroupFileRecordFlagSigned,
                       "the record of a file the downloads setting would not take says this device holds it")
    }

    /// The long part of a long catch-up (docs/NETWORK.md C6 rule 36) sends the signed record of each of its files
    /// alone, in its place among its texts, newest first: the author's film with its tail, and the author's note of one
    /// packet, which this device holds, with no 01 03. None for a writer's file nobody signed, a file of the member the
    /// serve is for, or one from before this device first saw that member. When the 130 minutes go with it, they go
    /// first, and with them the record of their file nobody signed.
    func testTheLongPartSendsTheSignedRecordOfEachOfItsFilesAloneInItsPlace() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let hour: UInt64 = 3_600
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * hour), in: world.bed)
        let before = try memberRow("before.mp4", tag: 0x80, size: Self.chunked, at: TimeInterval(now - 9 * hour),
                                   signer: authorSigner, in: world.bed)
        try ourText("Five hours ago", id: 0x0A1B_2811, at: TimeInterval(now - 5 * hour), in: world.bed)
        let film = try memberRow("film.mp4", tag: 0x81, size: Self.chunked, tail: GroupFileVectors.videoTail,
                                 at: TimeInterval(now - 4 * hour - 1_800), signer: authorSigner, in: world.bed)
        try ourText("Four hours ago", id: 0x0A1B_2812, at: TimeInterval(now - 4 * hour), in: world.bed)
        let note = try memberRow("note.txt", tag: 0x82, size: 3_000, onDevice: true,
                                 at: TimeInterval(now - 3 * hour - 1_800), signer: authorSigner, in: world.bed)
        let plain = try memberRow("plain.pdf", tag: 0x83, size: Self.chunked, at: TimeInterval(now - 3 * hour - 1_200),
                                  author: Self.writerKey, peer: Self.writerPeer, peerName: "Writer", in: world.bed)
        let mine = try memberRow("mine.jpg", tag: 0x84, size: Self.chunked, at: TimeInterval(now - 3 * hour - 600),
                                 author: Self.otherKey, peer: Self.otherPeer, peerName: "Other", signer: otherSigner,
                                 in: world.bed)
        try ourText("Three hours ago", id: 0x0A1B_2813, at: TimeInterval(now - 3 * hour), in: world.bed)
        // The 130 minutes: a text of ours and a writer's file nobody signed.
        try ourText("Ten minutes ago", id: 0x0A1B_2814, at: TimeInterval(now - 600), in: world.bed)
        let fresh = try memberRow("fresh.pdf", tag: 0x85, size: Self.chunked, at: TimeInterval(now - 300),
                                  author: Self.writerKey, peer: Self.writerPeer, peerName: "Writer", in: world.bed)
        var names: [Data: String] = [:]
        for row in [before, film, note, plain, mine, fresh] {
            names[try Self.fileId(of: row)] = row.messageFile?.fileName
        }
        let texts = ["Five hours ago", "Four hours ago", "Three hours ago", "Ten minutes ago"]
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyLongPartPacketsForGroupBlock)

        let longPart = serve(world.bed.group, false, Self.otherKey, now - 24 * hour, TimeInterval(now))
            .map { $0.packet }

        XCTAssertEqual(longPart.compactMap { Self.said($0, texts: texts, names: names) },
                       ["01 02 Three hours ago", "02 53 note.txt", "01 02 Four hours ago", "02 53 film.mp4",
                        "01 02 Five hours ago"])
        let records = longPart.compactMap { OCTGroupFileRecord.read($0) }
        let filmRecord = try XCTUnwrap(records.first { $0.name == Data("film.mp4".utf8) }, "the film has no record")
        XCTAssertEqual(filmRecord.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertEqual(filmRecord.tail, GroupFileVectors.videoTail)
        XCTAssertTrue(try verifies(filmRecord, with: authorSigner.publicKey, in: world.bed))
        let noteRecord = try XCTUnwrap(records.first { $0.name == Data("note.txt".utf8) }, "the note has no record")
        XCTAssertEqual(noteRecord.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertTrue(try verifies(noteRecord, with: authorSigner.publicKey, in: world.bed))

        let whole = serve(world.bed.group, true, Self.otherKey, now - 24 * hour, TimeInterval(now)).map { $0.packet }

        XCTAssertEqual(whole.compactMap { Self.said($0, texts: texts, names: names) },
                       ["01 02 Ten minutes ago", "02 53 fresh.pdf", "01 02 Three hours ago", "02 53 note.txt",
                        "01 02 Four hours ago", "02 53 film.mp4", "01 02 Five hours ago"])
        let freshRecord = try XCTUnwrap(whole.compactMap { OCTGroupFileRecord.read($0) }
            .first { $0.name == Data("fresh.pdf".utf8) }, "the file of the 130 minutes has no record")
        XCTAssertEqual(freshRecord.flags, 0)
    }

    /// The records of the long part take the one cap of the serve with those of the 130 minutes, the newest by their
    /// time: with 63 files of the 130 minutes, a file of the long part gets the 64th, and with 64 none. It keeps its
    /// place in the cap when the long part goes alone, and the records of the 130 minutes do not go again.
    func testTheRecordsOfTheLongPartTakeOneCapWithThoseOfThe130Minutes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let older = try memberRow("older.jpg", tag: 0xC0, size: Self.chunked, at: TimeInterval(now - 3 * 3_600),
                                  signer: authorSigner, in: world.bed)
        let olderId = try Self.fileId(of: older)
        var names = [olderId: "older.jpg"]
        // A writer's files nobody signed, a second apart, within the 130 minutes.
        func addRecent(_ index: Int) throws {
            let row = try memberRow("r\(index).pdf", tag: UInt8(index), size: Self.chunked,
                                    at: TimeInterval(now - 3_600 + UInt64(index)), author: Self.writerKey,
                                    peer: Self.writerPeer, peerName: "Writer", in: world.bed)
            names[try Self.fileId(of: row)] = "r\(index).pdf"
        }
        for index in 1 ... 63 {
            try addRecent(index)
        }
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyLongPartPacketsForGroupBlock)
        func records(recent: Bool) -> [String] {
            return serve(world.bed.group, recent, Self.otherKey, now - 24 * 3_600, TimeInterval(now))
                .compactMap { Self.said($0.packet, texts: [], names: names) }
        }

        XCTAssertEqual(records(recent: true), (1 ... 63).map { "02 53 r\($0).pdf" } + ["02 53 older.jpg"])
        XCTAssertEqual(records(recent: false), ["02 53 older.jpg"], "the records of the 130 minutes went again")

        try addRecent(64)
        XCTAssertEqual(records(recent: true), (1 ... 64).map { "02 53 r\($0).pdf" },
                       "a record of the long part went past the cap")
        XCTAssertEqual(records(recent: false), [], "a record of the long part took a place of the 130 minutes")
    }

    /// The files of the long part go on once its texts are full: of eight texts of ours of 36,000 bytes, seven fit in
    /// the 512 KiB with their 02 02, and the record of the author's film, older than all of them, still goes after
    /// them.
    func testTheFilesOfTheLongPartGoOnOnceItsTextsAreFull() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let film = try memberRow("film.mp4", tag: 0xC1, size: Self.chunked, at: TimeInterval(now - 5 * 3_600),
                                 signer: authorSigner, in: world.bed)
        let heads = (0 ..< 8).map { "Long text \($0) " }
        for (index, head) in heads.enumerated() {
            try ourText(head + String(repeating: "x", count: 36_000 - head.utf8.count), id: 0x0A1B_2820 + Int32(index),
                        at: TimeInterval(now - 3 * 3_600 - 60 * UInt64(index)), in: world.bed)
        }
        let filmId = try Self.fileId(of: film)
        let names = [filmId: "film.mp4"]
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyLongPartPacketsForGroupBlock)

        let packets = serve(world.bed.group, false, Self.otherKey, now - 24 * 3_600, TimeInterval(now))
            .map { $0.packet }

        XCTAssertEqual(packets.compactMap { Self.said($0, texts: heads, names: names) },
                       heads.prefix(7).map { "01 02 " + $0 } + ["02 53 film.mp4"])
    }

    /// docs/GROUP-MODERATION.md section 6 and rule 37: a long request of the other member gets the long part a packet
    /// at a time, and a ban of the author, dated before their files and taken as its first text goes, keeps out the
    /// records of their files that are left (02 53); the texts of ours between them go, to the last.
    func testABanTakenDuringTheLongPartKeepsOutTheRecordsOfTheFilesOfItsMemberThatAreLeft() throws {
        let world = try start(privacy: .public)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let hour: UInt64 = 3_600
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * hour), in: world.bed)
        try ourText("Five hours ago", id: 0x0A1B_3411, at: TimeInterval(now - 5 * hour), in: world.bed)
        let film = try memberRow("film.mp4", tag: 0x91, size: Self.chunked, tail: GroupFileVectors.videoTail,
                                 at: TimeInterval(now - 4 * hour - 1_800), signer: authorSigner, in: world.bed)
        try ourText("Four hours ago", id: 0x0A1B_3412, at: TimeInterval(now - 4 * hour), in: world.bed)
        let note = try memberRow("note.txt", tag: 0x92, size: 3_000, onDevice: true,
                                 at: TimeInterval(now - 3 * hour - 1_800), signer: authorSigner, in: world.bed)
        try ourText("Three hours ago", id: 0x0A1B_3413, at: TimeInterval(now - 3 * hour), in: world.bed)
        let names = [try Self.fileId(of: film): "film.mp4", try Self.fileId(of: note): "note.txt"]
        let texts = ["Five hours ago", "Four hours ago", "Three hours ago"]
        func served() -> [String] {
            return world.tox.packets(to: Self.otherPeer).compactMap { Self.said($0, texts: texts, names: names) }
        }
        // A moderator's ban of the author, of 6 hours ago, taken on the main thread as the first text goes, before the
        // sync asks there of the packet that follows.
        world.tox.members.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey,
                                                       name: "Moderator", role: .moderator, online: true))
        let ban = ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [
            ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.authorKey)), at: now - 6 * hour),
        ])
        let groups = world.groups
        let group = world.bed.group
        world.tox.whenSent = { [weak tox = world.tox] packet in
            guard Self.said(packet, texts: texts, names: names) == "01 02 Three hours ago", let tox = tox else {
                return false
            }
            DispatchQueue.main.async {
                groups.tox(tox, groupCustomPacketWithGroupNumber: group, peerId: Self.moderatorPeer, data: ban)
            }
            return true
        }
        world.groups.setupHistSyncIfNeeded()

        world.groups.histSync.handleIncomingPrivatePacket(withGroupNumber: group, peerId: Self.otherPeer,
                                                         data: OCTNgcHistoryCatchUp.longRequest(since: now - 24 * hour))
        // The oldest text goes last, whatever is taken; a packet still to come would come within half a second.
        XCTAssertTrue(Self.within(seconds: 20) { served().last == "01 02 Five hours ago" }, "the long part did not end")
        _ = Self.within(seconds: 0.5) { false }

        XCTAssertTrue(world.groups.groupModerations.isBanned(key: Self.authorKey,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
        XCTAssertEqual(served(), ["01 02 Three hours ago", "01 02 Four hours ago", "01 02 Five hours ago"],
                       "the record of a file of the banned author went after the ban was taken")
    }

    /// A new member's session (docs/DESIGN-history-new-members.md rule 9): the row of each file of its window carries
    /// what a record says of the file, and the records of the session withhold every tail: the author's film signed as
    /// its row keeps it, our photo signed and held. None for the notes, which the session sends whole, or the new
    /// member's own file.
    func testANewMembersSessionGivesItsFilesRecordsThatWithholdTheirTails() throws {
        let served = try servedRows()
        let world = served.world
        world.groups.setupHistSyncIfNeeded()
        world.groups.setupNewMemberHistoryIfNeeded()
        let server = try XCTUnwrap(world.groups.memberHistoryServer)
        try XCTUnwrap(server.prepareBlock)(world.bed.group)

        // The rows as the server takes them, each of the app's copy of its class (OwnCaptionOrderTests says why): read
        // through the runtime, never as an array of this bundle's class.
        typealias Rows = @convention(block) (UInt32, UInt64) -> NSArray
        let rowsBlock = unsafeBitCast(try XCTUnwrap(server.value(forKey: "rowsBlock") as AnyObject?), to: Rows.self)
        let rows = rowsBlock(world.bed.group, served.since)
        var files: [OCTGroupFileRecordFile] = []
        for index in 0 ..< rows.count {
            let row = unsafeBitCast(rows.object(at: index) as AnyObject, to: OCTNewMemberHistoryRow.self)
            let item = unsafeBitCast(try XCTUnwrap(row.tag as AnyObject?), to: OCTNewMemberHistoryServeItem.self)
            if let file = item.recordFile {
                files.append(file)
            }
        }
        let rowsOfFiles = [served.ours, served.film, served.note, served.plain, served.mine]
        XCTAssertEqual(Set(files.map { $0.rowId }), Set(rowsOfFiles.map { $0.uniqueIdentifier }),
                       "a row of a file carries nothing a record says of it")
        let film = try XCTUnwrap(files.first { $0.rowId == served.film.uniqueIdentifier })
        XCTAssertEqual(film.fileId, try Self.fileId(of: served.film))
        XCTAssertEqual(film.authorKey, Data(Self.hexBytes(Self.authorKey)))
        XCTAssertFalse(film.ours)
        XCTAssertFalse(film.holds)
        XCTAssertEqual(film.names, [Data("film.mp4".utf8)])
        XCTAssertEqual(film.size, 900_000)
        let ours = try XCTUnwrap(files.first { $0.rowId == served.ours.uniqueIdentifier })
        XCTAssertTrue(ours.ours)
        XCTAssertTrue(ours.holds)

        let plan = try XCTUnwrap(try XCTUnwrap(server.recordsBlock)(world.bed.group, Self.otherKey, files))
        XCTAssertNil(plan.takeFile(ofRow: served.note.uniqueIdentifier), "the session sends the note whole")
        XCTAssertNil(plan.takeFile(ofRow: served.plain.uniqueIdentifier), "the session sends the writer's note whole")
        XCTAssertNil(plan.takeFile(ofRow: served.mine.uniqueIdentifier), "the new member has a record of its own file")
        let filmRecord = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(plan.takeFile(ofRow: film.rowId)?.record)))
        XCTAssertEqual(filmRecord.flags, kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagWithheld)
        XCTAssertTrue(filmRecord.tail.isEmpty)
        XCTAssertEqual(filmRecord.tailSha256, GroupFileVectors.sha256(GroupFileVectors.videoTail))
        XCTAssertTrue(try verifies(filmRecord, with: authorSigner.publicKey, in: world.bed))
        let photo = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(plan.takeFile(ofRow: ours.rowId)?.record)))
        XCTAssertEqual(photo.flags,
                       kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds | kOCTGroupFileRecordFlagWithheld)
        XCTAssertTrue(photo.tail.isEmpty)
        XCTAssertTrue(try verifies(photo, with: try ownSigningKey(in: world.bed), in: world.bed))
        XCTAssertEqual(plan.left, 0)
    }

    // MARK: - The records of the long catch-up of a private group (rule 4, GRP-28, 28.12.2026)

    /// The long catch-up of a private group (docs/NETWORK.md rule 74) sends the signed record of each of its files
    /// alone, in its place among its texts, newest first, up to now: the author's photo of five minutes ago with its
    /// tail, the author's note of one packet, which this device holds, with no 01 03, and the author's film with its
    /// tail. None for a writer's file nobody signed, a file of the member the serve is for, or one from before this
    /// device first saw that member.
    func testThePrivatePartSendsTheSignedRecordOfEachOfItsFilesAloneInItsPlaceUpToNow() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.otherKey, signer: otherSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let hour: UInt64 = 3_600
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * hour), in: world.bed)
        let before = try memberRow("before.mp4", tag: 0xA0, size: Self.chunked, at: TimeInterval(now - 9 * hour),
                                   signer: authorSigner, in: world.bed)
        try ourText("Five hours ago", id: 0x0A1B_2861, at: TimeInterval(now - 5 * hour), in: world.bed)
        let film = try memberRow("film.mp4", tag: 0xA1, size: Self.chunked, tail: GroupFileVectors.videoTail,
                                 at: TimeInterval(now - 4 * hour - 1_800), signer: authorSigner, in: world.bed)
        try ourText("Four hours ago", id: 0x0A1B_2862, at: TimeInterval(now - 4 * hour), in: world.bed)
        let note = try memberRow("note.txt", tag: 0xA2, size: 3_000, onDevice: true,
                                 at: TimeInterval(now - 3 * hour - 1_800), signer: authorSigner, in: world.bed)
        let plain = try memberRow("plain.pdf", tag: 0xA3, size: Self.chunked, at: TimeInterval(now - 3 * hour - 1_200),
                                  author: Self.writerKey, peer: Self.writerPeer, peerName: "Writer", in: world.bed)
        let mine = try memberRow("mine.jpg", tag: 0xA4, size: Self.chunked, at: TimeInterval(now - 3 * hour - 600),
                                 author: Self.otherKey, peer: Self.otherPeer, peerName: "Other", signer: otherSigner,
                                 in: world.bed)
        try ourText("Three hours ago", id: 0x0A1B_2863, at: TimeInterval(now - 3 * hour), in: world.bed)
        try ourText("Ten minutes ago", id: 0x0A1B_2864, at: TimeInterval(now - 600), in: world.bed)
        let fresh = try memberRow("fresh.jpg", tag: 0xA5, size: Self.chunked, tail: GroupFileVectors.photoTail,
                                  at: TimeInterval(now - 300), signer: authorSigner, in: world.bed)
        var names: [Data: String] = [:]
        for row in [before, film, note, plain, mine, fresh] {
            names[try Self.fileId(of: row)] = row.messageFile?.fileName
        }
        let texts = ["Five hours ago", "Four hours ago", "Three hours ago", "Ten minutes ago"]
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyPrivatePartPacketsForGroupBlock)

        let packets = serve(world.bed.group, Self.otherKey, now - 24 * hour, TimeInterval(now)).map { $0.packet }

        XCTAssertEqual(packets.compactMap { Self.said($0, texts: texts, names: names) },
                       ["02 53 fresh.jpg", "01 02 Ten minutes ago", "01 02 Three hours ago", "02 53 note.txt",
                        "01 02 Four hours ago", "02 53 film.mp4", "01 02 Five hours ago"])
        let records = packets.compactMap { OCTGroupFileRecord.read($0) }
        for (name, tail) in [("fresh.jpg", GroupFileVectors.photoTail), ("note.txt", Data()),
                             ("film.mp4", GroupFileVectors.videoTail)] {
            let record = try XCTUnwrap(records.first { $0.name == Data(name.utf8) }, "\(name) has no record")
            XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned, name)
            XCTAssertEqual(record.tail, tail, name)
            XCTAssertTrue(try verifies(record, with: authorSigner.publicKey, in: world.bed), name)
        }
    }

    /// The records of the long catch-up of a private group take a cap of their own, the newest 64 by their time, the
    /// files of the 130 minutes among them: of 65 files of the author's an hour old, signed, the oldest gets none.
    func testTheRecordsOfThePrivatePartTakeACapOfTheirOwn() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        var names: [Data: String] = [:]
        for index in 1 ... 65 {
            let row = try memberRow("p\(index).jpg", tag: UInt8(index), size: Self.chunked,
                                    at: TimeInterval(now - 3_600 - UInt64(index)), signer: authorSigner, in: world.bed)
            names[try Self.fileId(of: row)] = "p\(index).jpg"
        }
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyPrivatePartPacketsForGroupBlock)

        let records = serve(world.bed.group, Self.otherKey, now - 24 * 3_600, TimeInterval(now))
            .compactMap { Self.said($0.packet, texts: [], names: names) }

        XCTAssertEqual(records, (1 ... 64).map { "02 53 p\($0).jpg" })
    }

    /// The files of the long catch-up of a private group go on once its texts are full: of 501 texts of ours a second
    /// apart, the newest 500 go, and the record of the author's film, older than all of them, still goes after them.
    func testTheFilesOfThePrivatePartGoOnOnceItsTextsAreFull() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let film = try memberRow("film.mp4", tag: 0xA6, size: Self.chunked, at: TimeInterval(now - 4 * 3_600),
                                 signer: authorSigner, in: world.bed)
        let texts = (1 ... 501).map { String(format: "Row %03d.", $0) }
        for (index, words) in texts.enumerated() {
            try ourText(words, id: 0x0A1B_3000 + Int32(index), at: TimeInterval(now - 3 * 3_600 - UInt64(index)),
                        in: world.bed)
        }
        let names = [try Self.fileId(of: film): "film.mp4"]
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyPrivatePartPacketsForGroupBlock)

        let packets = serve(world.bed.group, Self.otherKey, now - 24 * 3_600, TimeInterval(now)).map { $0.packet }

        XCTAssertEqual(packets.compactMap { Self.said($0, texts: texts, names: names) },
                       texts.prefix(500).map { "01 02 " + $0 } + ["02 53 film.mp4"])
    }

    /// The long catch-up of a private group sends no record of a file the entries of its moderation keep out of the
    /// history (docs/GROUP-MODERATION.md rules 36 and 37), here the author's photo written after a ban of the author,
    /// nor of one whose row ends by auto-delete in 60 s or less; the author's film from before the ban and a file whose
    /// row ends later go.
    func testThePrivatePartSendsNoRecordOfAFileKeptOutOrEndingWithin60Seconds() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let hour: UInt64 = 3_600
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * hour), in: world.bed)
        let nowMs = Int64(now) * 1_000
        let rows = [
            try memberRow("film.mp4", tag: 0xA8, size: Self.chunked, at: TimeInterval(now - 4 * hour - 1_800),
                          signer: authorSigner, in: world.bed),
            try memberRow("later.pdf", tag: 0xA9, size: Self.chunked, at: TimeInterval(now - 3 * hour - 1_800),
                          signer: authorSigner, endsAtMs: nowMs + 2 * 3_600_000, in: world.bed),
            try memberRow("ending.pdf", tag: 0xAA, size: Self.chunked, at: TimeInterval(now - 3 * hour),
                          signer: authorSigner, endsAtMs: nowMs + 30_000, in: world.bed),
            try memberRow("photo.jpg", tag: 0xAB, size: Self.chunked, at: TimeInterval(now - hour),
                          signer: authorSigner, in: world.bed),
        ]
        var names: [Data: String] = [:]
        for row in rows {
            names[try Self.fileId(of: row)] = row.messageFile?.fileName
        }
        try ban(Self.authorKey, at: now - 2 * hour - 1_800, in: world)
        world.groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(world.groups.histSync).historyPrivatePartPacketsForGroupBlock)

        let records = serve(world.bed.group, Self.otherKey, now - 24 * hour, TimeInterval(now))
            .compactMap { Self.said($0.packet, texts: [], names: names) }

        XCTAssertEqual(records, ["02 53 later.pdf", "02 53 film.mp4"])
    }

    // MARK: - A file asked of a holder or of its author in a private group (rule 7, GRP-28, 28.12.2026)

    /// In a private group, a member's file written after this device first ran with the condition of rule 7 there goes
    /// to a member that asks this device alone for it (02 54) only when this device first saw that member there before
    /// the file's signed time and does not hold it banned: not to a member never seen there, one first seen after the
    /// file, or one banned there and seen again since, its first sight before the file; then to the member first seen
    /// before it, as the author's BEGIN and chunks, to it alone.
    func testAHolderInAPrivateGroupSendsAMembersFileOnlyToAMemberFirstSeenThereBeforeIt() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let api = world.api
        api.groupFileWouldComeByItself = { _, _, _ in true }
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        let date = TimeInterval(now - 600)
        let held = Self.file(0xAC, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        _ = try memberRow(held.name, tag: 0xAC, size: Self.chunked, onDevice: true, tail: held.tail, at: date,
                          signer: authorSigner, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.lateKey, peer: Self.latePeer, name: "Late", in: world)
        firstSee(Self.lateKey, at: date + 5, in: world.bed)
        join(Self.bannedKey, peer: Self.bannedPeer, name: "Banned", in: world)
        try ban(Self.bannedKey, at: now - 3_600, in: world)
        firstSee(Self.bannedKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let request = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: held.fileId, chunks: []))

        for (peer, who) in [(Self.writerPeer, "a member never seen there"),
                            (Self.latePeer, "a member first seen there after the file"),
                            (Self.bannedPeer, "a member banned there")] {
            serve(request, from: peer, in: world)
            XCTAssertFalse(Self.within(seconds: 1) { !world.tox.toMembers(ofFile: held.fileId).isEmpty },
                           "the file went to \(who)")
        }

        serve(request, from: Self.otherPeer, in: world)
        let expected = Self.packets(of: held, created: UInt32(date) - 5)
        XCTAssertTrue(Self.within(seconds: 30) {
            world.tox.toMember(Self.otherPeer, ofFile: held.fileId).count >= expected.count
        }, "the file did not go to the member first seen there before it")
        XCTAssertEqual(world.tox.toMember(Self.otherPeer, ofFile: held.fileId), expected,
                       "the file did not go as its author's BEGIN and chunks")
        XCTAssertEqual(world.tox.toMembers(ofFile: held.fileId).count, expected.count,
                       "the file went to another member")
    }

    /// In a private group, a member's file written before this device first ran with the condition of rule 7 there,
    /// or in the second it did, goes as before, to a member never seen there too; and so does a file written after it
    /// in a group whose history for new members this device holds Visible.
    func testAHolderInAPrivateGroupSendsAFileFromBeforeTheRuleOrOfAGroupHeldVisibleAsBefore() throws {
        let cases: [(what: String, ruleAgo: UInt64, visible: Bool)] = [
            ("a file written before the rule", 60, false),
            ("a file written in the second of the rule", 605, false),
            ("a file of a group held Visible", 7 * 86_400, true),
        ]
        for c in cases {
            let world = try start()
            try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
            let api = world.api
            api.groupFileWouldComeByItself = { _, _, _ in true }
            let now = UInt64(Date().timeIntervalSince1970)
            ranWithThePrivateRule(at: now - c.ruleAgo, in: world.bed)
            if c.visible {
                try holdVisible(in: world.bed)
            }
            // Signed at date - 5: 605 s ago.
            let date = TimeInterval(now - 600)
            let held = Self.file(0xAD, name: "photo.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
            _ = try memberRow(held.name, tag: 0xAD, size: Self.chunked, onDevice: true, tail: held.tail, at: date,
                              signer: authorSigner, in: world.bed)

            serve(try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: held.fileId, chunks: [])),
                  from: Self.writerPeer, in: world)
            let expected = Self.packets(of: held, created: UInt32(date) - 5)
            XCTAssertTrue(Self.within(seconds: 30) {
                world.tox.toMember(Self.writerPeer, ofFile: held.fileId).count >= expected.count
            }, "\(c.what) did not go to a member never seen there")
        }
    }

    /// In a private group, a file of ours written after this device first ran with the condition of rule 7 there goes
    /// to a member that asks for it, by a 02 54 to us alone or by its 01 14 to us or to the group, only when this
    /// device first saw that member there before the file and does not hold it banned: nothing of it goes for a member
    /// never seen there, not even the chunk it asks for; then the member first seen before it gets it as its 01 14 of
    /// the whole file asks, to it alone.
    func testInAPrivateGroupOurFileGoesOnlyToAMemberFirstSeenThereBeforeIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("ours.jpg", bytes: Self.photo(count: 20_000, seed: 0x36),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)
        let toGroup = world.tox.toGroup(ofFile: fileId).count
        // What of it went to that member alone as it was sent (GRP-28, rule 7, 29.12.2026).
        let toOther = world.tox.toMember(Self.otherPeer, ofFile: fileId).count
        let holderRequest = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: fileId, chunks: []))

        serve(holderRequest, from: Self.writerPeer, in: world)
        serve(Self.request(of: fileId, chunks: []), from: Self.writerPeer, in: world)
        deliver(Self.request(of: fileId, chunks: []), from: Self.writerPeer, in: world)
        deliver(Self.request(of: fileId, chunks: [0]), from: Self.writerPeer, in: world)
        XCTAssertFalse(Self.within(seconds: 2) {
            !world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty
                || world.tox.toGroup(ofFile: fileId).count > toGroup
        }, "our file went for a member never seen there")

        serve(holderRequest, from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 20) {
            world.tox.toMember(Self.otherPeer, ofFile: fileId).count >= toOther + 3
        }, "our file did not go to the member first seen there before it")
        XCTAssertEqual(Self.kinds(Array(world.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther))),
                       ["01 12", "02 52", "01 13"], "our file did not go as its 01 14 of the whole file asks")
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty, "our file went to another member")
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): in a private group, the chunk of our file a member first seen
    /// there before it asks for again, by its 01 14 to the group, goes to that member alone: to the group it would
    /// reach a member never seen there too. It went to the group.
    func testInAPrivateGroupTheChunkAMemberFirstSeenThereBeforeOurFileAsksForGoesToItAlone() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("ours.jpg", bytes: Self.photo(count: 20_000, seed: 0x38),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)
        let toGroup = world.tox.toGroup(ofFile: fileId).count
        // What of it went to that member alone as it was sent (GRP-28, rule 7, 29.12.2026).
        let toOther = world.tox.toMember(Self.otherPeer, ofFile: fileId).count

        deliver(Self.request(of: fileId, chunks: [0]), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 20) { world.tox.toMember(Self.otherPeer, ofFile: fileId).count > toOther },
                      "the chunk did not go to the member that asked for it")
        XCTAssertEqual(Self.kinds(Array(world.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther))),
                       ["01 13"])
        XCTAssertFalse(Self.within(seconds: 1) { world.tox.toGroup(ofFile: fileId).count > toGroup },
                       "the chunk went to the group, to a member never seen there too")
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty, "the chunk went to another member")
    }

    /// In a private group, a file of ours written before this device first ran with the condition of rule 7 there goes
    /// as before to a member never seen there that asks for it alone, and so does one written after it in a group
    /// whose history for new members this device holds Visible.
    func testInAPrivateGroupOurFileFromBeforeTheRuleOrOfAGroupHeldVisibleGoesAsBefore() throws {
        for visible in [false, true] {
            let world = try start()
            let now = UInt64(Date().timeIntervalSince1970)
            if visible {
                ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
                try holdVisible(in: world.bed)
            }
            world.api.sendFile(atPath: try Self.ourFile("ours.jpg", bytes: Self.photo(count: 20_000, seed: 0x37),
                                                        in: world.bed),
                               to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
            let row = try ourRowOnceSent(in: world)
            let fileId = try Self.fileId(of: row)
            if !visible {
                XCTAssertTrue(Self.within(seconds: 10) { row.messageFile?.fileSig != nil },
                              "our file keeps no signature")
                ranWithThePrivateRule(at: UInt64(try XCTUnwrap(row.messageFile?.fileSigTs)) + 1, in: world.bed)
            }

            serve(try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: fileId, chunks: [])), from: Self.writerPeer,
                  in: world)
            XCTAssertTrue(Self.within(seconds: 20) { world.tox.toMember(Self.writerPeer, ofFile: fileId).count >= 3 },
                          visible ? "our file of a group held Visible did not go"
                                  : "our file from before the rule did not go")
        }
    }

    /// In a private group, a file of ours of v2, which no one signs, goes by the time its row shows where a file of v1
    /// goes by its signed time: nothing of it goes for a member this device first saw there after that row, nor for a
    /// member never seen there, asked by its 02 14 of the whole file or of a chunk, to us or to the group; a member
    /// first seen there before the row that asks after them gets it.
    func testInAPrivateGroupOurFileOfV2GoesToNoMemberFirstSeenThereAfterItsRow() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.lateKey, peer: Self.latePeer, name: "Late", in: world)
        firstSee(Self.lateKey, at: TimeInterval(now - 600), in: world.bed)
        let fileId = try ourFileOfV2(at: TimeInterval(now - 3_600), in: world)
        defer {
            stopSending(fileId, in: world)
        }

        for peer in [Self.latePeer, Self.writerPeer] {
            serve(Self.request(of: fileId, chunks: [], version: 2), from: peer, in: world)
            deliver(Self.request(of: fileId, chunks: [], version: 2), from: peer, in: world)
            deliver(Self.request(of: fileId, chunks: [0], version: 2), from: peer, in: world)
        }
        serve(Self.request(of: fileId, chunks: [], version: 2), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 20) { !world.tox.toMember(Self.otherPeer, ofFile: fileId).isEmpty },
                      "our file of v2 did not go to the member first seen there before its row")
        XCTAssertTrue(world.tox.toMember(Self.latePeer, ofFile: fileId).isEmpty,
                      "our file of v2 went to a member first seen there after its row")
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty,
                      "our file of v2 went to a member never seen there")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file of v2 went to the group")
    }

    /// In a private group, a member this device first saw there before the row of a file of ours of v2 gets it as its
    /// 02 14 of the whole file asks, to it alone, its BEGIN of v2 first.
    func testInAPrivateGroupOurFileOfV2GoesToAMemberFirstSeenThereBeforeItsRow() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let fileId = try ourFileOfV2(at: TimeInterval(now - 3_600), in: world)
        defer {
            stopSending(fileId, in: world)
        }

        serve(Self.request(of: fileId, chunks: [], version: 2), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 20) { !world.tox.toMember(Self.otherPeer, ofFile: fileId).isEmpty },
                      "our file of v2 did not go to the member first seen there before its row")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)).first, "02 12",
                       "our file of v2 did not go as its 02 14 of the whole file asks")
    }

    /// A file of ours of v2 goes as before to a member first seen there after its row that asks for the whole file by
    /// its 02 14: in a private group whose history for new members this device holds Visible, in a private group
    /// where its row is from before this device first ran with the condition of rule 7, and in a public group.
    func testOurFileOfV2OfAGroupHeldVisibleOrFromBeforeTheRuleOrOfAPublicGroupGoesAsBefore() throws {
        let cases: [(what: String, privacy: OCTToxGroupPrivacyState, visible: Bool, ruleAfterRow: Bool)] = [
            ("of a private group held Visible", .private, true, false),
            ("from before the rule", .private, false, true),
            ("of a public group", .public, false, false),
        ]
        for c in cases {
            let world = try start(privacy: c.privacy)
            let now = UInt64(Date().timeIntervalSince1970)
            let rowTime = now - 3_600
            ranWithThePrivateRule(at: c.ruleAfterRow ? rowTime + 1 : now - 7 * 86_400, in: world.bed)
            if c.visible {
                try holdVisible(in: world.bed)
            }
            join(Self.lateKey, peer: Self.latePeer, name: "Late", in: world)
            firstSee(Self.lateKey, at: TimeInterval(now - 600), in: world.bed)
            let fileId = try ourFileOfV2(at: TimeInterval(rowTime), in: world)

            serve(Self.request(of: fileId, chunks: [], version: 2), from: Self.latePeer, in: world)
            XCTAssertTrue(Self.within(seconds: 20) { !world.tox.toMember(Self.latePeer, ofFile: fileId).isEmpty },
                          "our file of v2 \(c.what) did not go to a member first seen there after its row")
            stopSending(fileId, in: world)
        }
    }

    /// The time this device first ran with the condition of rule 7 in a private group is kept once: the first answer
    /// to a 02 54 there writes it when no start of the app did, the file before it goes as before, and a later answer
    /// keeps the time.
    func testTheTimeThisDeviceFirstRanWithThePrivateRuleIsKeptOnce() throws {
        let world = try start()
        XCTAssertNil(world.bed.realmManager.ngcValue(forKey: Self.privateRuleKey), "the profile kept the time before")
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let api = world.api
        api.groupFileWouldComeByItself = { _, _, _ in true }
        let date = (Date().timeIntervalSince1970 - 600).rounded(.down)
        let held = Self.file(0xAE, name: "kept.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        _ = try memberRow(held.name, tag: 0xAE, size: Self.chunked, onDevice: true, tail: held.tail, at: date,
                          signer: authorSigner, in: world.bed)
        let request = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: held.fileId, chunks: []))
        let before = UInt64(Date().timeIntervalSince1970)

        serve(request, from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.bed.realmManager.ngcValue(forKey: Self.privateRuleKey) != nil },
                      "the first answer kept no time")
        let kept = try XCTUnwrap(world.bed.realmManager.ngcValue(forKey: Self.privateRuleKey).flatMap { UInt64($0) },
                                 "the time kept is no number of seconds")
        XCTAssertTrue((before ... before + 5).contains(kept), "the time kept is not that of the first answer")
        XCTAssertTrue(Self.within(seconds: 30) { !world.tox.toMember(Self.otherPeer, ofFile: held.fileId).isEmpty },
                      "the file from before the time kept did not go as before")
        _ = Self.within(seconds: 1.1) { false }
        serve(request, from: Self.writerPeer, in: world)
        XCTAssertEqual(world.bed.realmManager.ngcValue(forKey: Self.privateRuleKey), String(kept),
                       "a later answer changed the time kept")
    }

    /// A start of the app keeps that time before any answer: the groups submanager's configure, which the worlds of
    /// these tests do not run, asks for it (privateGroupFileRuleSince writes it when none is kept).
    func testAStartOfTheAppKeepsTheTimeItFirstRanWithThePrivateRule() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groupsSource))
        XCTAssertTrue(try XCTUnwrap(methods["configure"], "no configure").contains("[self privateGroupFileRuleSince];"),
                      "a start of the app does not keep the time it first ran with the rule")
        XCTAssertNotNil(methods["privateGroupFileRuleSince"],
                        "nothing keeps the time this device first ran with the rule")
    }

    // MARK: - A file of ours in chunks under rule 7 (GRP-28, 29.12.2026)

    /// In a private group, a file of ours in chunks written after this device first ran with the condition of rule 7
    /// there goes to members alone: to each member online this device first saw there before it, its BEGIN and its
    /// 02 52 first, and nothing of it to the group or to a member never seen there.
    func testInAPrivateGroupOurFileInChunksGoesAloneToEachMemberFirstSeenThereBeforeIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 100_000, seed: 0x3A),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)),
                       ["01 12", "02 52", "01 13", "01 13", "01 13"],
                       "our file did not go alone to the member first seen there before it, its BEGIN first")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
        for peer in [Self.authorPeer, Self.writerPeer] {
            XCTAssertTrue(world.tox.toMember(peer, ofFile: fileId).isEmpty,
                          "our file went to a member never seen there")
        }
    }

    /// In a public group a file of ours in chunks goes to the group as before, though this device first ran with the
    /// condition of rule 7 before it.
    func testInAPublicGroupOurFileInChunksGoesToTheGroupAsBefore() throws {
        let world = try start(privacy: .public)
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 100_000, seed: 0x3C),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        XCTAssertEqual(Self.kinds(world.tox.toGroup(ofFile: fileId)), ["01 12", "02 52", "01 13", "01 13", "01 13"],
                       "our file did not go to the group")
        XCTAssertTrue(world.tox.toMembers(ofFile: fileId).isEmpty, "a packet of our file went to a member alone")
    }

    /// In a private group, a member banned there while a file of ours in chunks goes to it alone gets nothing more of
    /// it from the next packet, one that waited for its pace too; the other member first seen there before the file
    /// gets it whole.
    func testInAPrivateGroupAMemberBannedWhileOurFileGoesToItGetsNothingMoreOfIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        firstSee(Self.authorKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x3D)
        let before = world.tox.toMember(Self.authorPeer, ofFile: fileId).count
        XCTAssertGreaterThan(before, 0, "our file did not go to the member first seen there before it")

        try ban(Self.authorKey, at: now - 60, in: world)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        XCTAssertEqual(world.tox.toMember(Self.authorPeer, ofFile: fileId).count, before,
                       "our file went on to the member banned there")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.tenChunksAlone,
                       "our file did not go whole to the other member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, a member a moderator removes while a file of ours in chunks goes to it alone gets nothing
    /// more of it from the next packet, one that waited for its pace too; the other member first seen there before the
    /// file gets it whole.
    func testInAPrivateGroupAMemberRemovedWhileOurFileGoesToItGetsNothingMoreOfIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        firstSee(Self.authorKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x3E)
        let before = world.tox.toMember(Self.authorPeer, ofFile: fileId).count
        XCTAssertGreaterThan(before, 0, "our file did not go to the member first seen there before it")

        world.groups.tox(world.tox, groupModerationWithGroupNumber: world.bed.group, sourcePeerId: Self.moderatorPeer,
                         targetPeerId: Self.authorPeer, event: .kick)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        XCTAssertEqual(world.tox.toMember(Self.authorPeer, ofFile: fileId).count, before,
                       "our file went on to the member removed there")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.tenChunksAlone,
                       "our file did not go whole to the other member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, a member we remove while a file of ours in chunks goes to it alone gets nothing more of it
    /// from the next packet, one that waited for its pace too, though toxcore still lists it; the other member first
    /// seen there before the file gets it whole.
    func testInAPrivateGroupAMemberWeRemoveWhileOurFileGoesToItGetsNothingMoreOfIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        firstSee(Self.authorKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x45)
        let before = world.tox.toMember(Self.authorPeer, ofFile: fileId).count
        XCTAssertGreaterThan(before, 0, "our file did not go to the member first seen there before it")

        try world.api.kickPeer(withId: Self.authorPeer, in: world.bed.chat)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        XCTAssertEqual(world.tox.members.kicked, [Self.authorPeer], "the member was not removed")
        XCTAssertEqual(world.tox.toMember(Self.authorPeer, ofFile: fileId).count, before,
                       "our file went on to the member we removed")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.tenChunksAlone,
                       "our file did not go whole to the other member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, once its founder says the group's history for new members is Visible while a file of ours
    /// in chunks goes to members alone, the file goes on from the next packet alone to each member online, one never
    /// seen there with its BEGIN first, and nothing of it to the group.
    func testInAPrivateGroupOurFileGoesOnAloneToEachMemberOnlineOnceItsFounderSaysItsHistoryIsVisible() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.founderKey, peer: Self.founderPeer, name: "Founder", role: .founder, in: world)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x3F)
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty,
                      "our file went to a member never seen there")

        deliver(OCTNewMemberHistory.settingPacket(visible: true), from: Self.founderPeer, in: world)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        assertWentOnAlone(fileId, to: Self.writerPeer, in: world, what: "a member never seen there")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.tenChunksAlone,
                       "our file did not go whole to the member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group whose history for new members this device holds Visible, a file of ours in chunks goes to the
    /// group; once its founder says the history is Hidden in the middle of the send, the file goes from the next
    /// packet, one that waited for its pace too, alone to each member online first seen there before it, its BEGIN
    /// first, and to no member never seen there.
    func testInAPrivateGroupOurFileGoesAloneFromTheNextPacketOnceItsFounderSaysItsHistoryIsHidden() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        try holdVisible(in: world.bed)
        join(Self.founderKey, peer: Self.founderPeer, name: "Founder", role: .founder, in: world)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x40)
        let toGroup = world.tox.toGroup(ofFile: fileId).count
        XCTAssertGreaterThan(toGroup, 0, "our file did not go to the group of a history held Visible")

        deliver(OCTNewMemberHistory.settingPacket(visible: false), from: Self.founderPeer, in: world)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        XCTAssertEqual(world.tox.toGroup(ofFile: fileId).count, toGroup, "our file went on to the group")
        assertWentOnAlone(fileId, to: Self.otherPeer, in: world, what: "the member first seen there before it")
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty,
                      "our file went to a member never seen there")
    }

    /// In a private group we founded, once we say the group's history for new members is Visible while a file of ours
    /// in chunks goes to members alone, the file goes on from the next packet alone to each member online, one never
    /// seen there with its BEGIN first, and nothing of it to the group.
    func testInAPrivateGroupOurFileGoesOnAloneToEachMemberOnlineOnceWeSayItsHistoryIsVisible() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x41)
        XCTAssertTrue(world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty,
                      "our file went to a member never seen there")

        try world.api.setNewMemberHistoryVisible(true, in: world.bed.chat)
        pace.open()

        _ = try ourRowOnceSent(in: world)
        assertWentOnAlone(fileId, to: Self.writerPeer, in: world, what: "a member never seen there")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, a file of ours in chunks that rule 7 decides for waits in the queue of the group while no
    /// member online is one it goes to: nothing of it goes and no send of it runs, as it is sent and as the queue goes;
    /// once a member first seen there before it is online, the queue sends it to that member alone.
    func testInAPrivateGroupOurFileInChunksWaitsQueuedWhileNoMemberItGoesToIsOnline() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 100_000, seed: 0x42),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        let fileId = try Self.fileId(of: row)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")
        XCTAssertEqual(try sendsInFlight(in: world), 0, "a send of our file runs")

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(try sendsInFlight(in: world), 0, "the queue sent our file to no member it goes to")
        XCTAssertFalse(Self.within(seconds: 1) {
            !world.tox.toMembers(ofFile: fileId).isEmpty || !world.tox.toGroup(ofFile: fileId).isEmpty
        }, "a packet of our file went")
        XCTAssertTrue(row.groupPendingSend, "our file is not queued")

        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)),
                       ["01 12", "02 52", "01 13", "01 13", "01 13"],
                       "our file did not go alone to the member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a group whose shared state comes in the middle of a send of a file of ours in chunks, as right after a join,
    /// the file goes to the group until its privacy reads as private, then from the next packet alone to each member
    /// online this device first saw there before it, its BEGIN first: that member, which the send did not know at its
    /// start, is looked up as the send meets it, and the file goes to it in the same send.
    func testOurFileInChunksGoesAloneInTheSameSendOnceItsGroupReadsAsPrivate() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.unsynced = true
        let (fileId, pace) = try ourFileHeldInItsPace(in: world, seed: 0x43)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        let toGroup = world.tox.toGroup(ofFile: fileId).count
        XCTAssertGreaterThan(toGroup, 0, "our file did not go to the group before its privacy read as private")
        XCTAssertTrue(world.tox.toMembers(ofFile: fileId).isEmpty, "a packet of our file went to a member alone")

        world.tox.unsynced = false
        pace.open()

        var queued = false
        XCTAssertTrue(Self.within(seconds: 30) {
            queued = queued || row.groupPendingSend
            return row.messageFile?.fileType == .ready
        }, "the file did not go")
        XCTAssertFalse(queued, "the send ended for want of a member: the member online was not looked up")
        XCTAssertEqual(world.tox.toGroup(ofFile: fileId).count, toGroup, "our file went on to the group")
        assertWentOnAlone(fileId, to: Self.otherPeer, in: world, what: "the member first seen there before it")
        for peer in [Self.authorPeer, Self.writerPeer] {
            XCTAssertTrue(world.tox.toMember(peer, ofFile: fileId).isEmpty,
                          "our file went to a member never seen there")
        }
    }

    // MARK: - A file sent to the one member that asked for it under rule 7 (GRP-28, 29.12.2026)

    /// In a private group, our file in chunks that a member first seen there before it asks for whole, by its 01 14 to
    /// us alone, goes to it alone, its BEGIN and its 02 52 first; a ban of that member there in the middle of that send
    /// stops it at its next packet: nothing more of it goes to that member.
    func testInAPrivateGroupOurWholeFileStopsAtItsNextPacketOnceTheMemberThatAskedForItIsBanned() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.moderatorKey, peer: Self.moderatorPeer, name: "Moderator", role: .moderator, in: world)
        let (fileId, toOther) = try ourFileGoneInTenChunks(in: world, seed: 0x5A)
        let banned = between(chunks: 5, of: fileId, in: world) {
            XCTAssertNoThrow(try self.ban(Self.otherKey, at: now - 60, in: world), "the ban was not taken")
        }

        serve(Self.request(of: fileId, chunks: []), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 30) { banned.value && !self.sendsToAMember(fileId, in: world) },
                      "the send of our file to the member that asked for it did not reach its fifth chunk and end")
        XCTAssertEqual(Self.kinds(Array(world.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther))),
                       ["01 12", "02 52"] + Array(repeating: "01 13", count: 5),
                       "our file went on to the member banned there")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, the chunks of our file that a member first seen there before it asks for again, by its
    /// 01 14 to the group, go to it alone; once we remove that member in the middle of them, though toxcore still lists
    /// it, nothing more of them goes to it from the next chunk.
    func testInAPrivateGroupTheChunksOfOursAMemberAskedForStopAtTheNextOnceWeRemoveThatMember() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, toOther) = try ourFileGoneInTenChunks(in: world, seed: 0x5B)
        let removed = between(chunks: 4, of: fileId, in: world) {
            XCTAssertNoThrow(try world.api.kickPeer(withId: Self.otherPeer, in: world.bed.chat),
                             "the member was not removed")
        }

        deliver(Self.request(of: fileId, chunks: Array(0 ..< 10)), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 30) { removed.value && !self.sendsToAMember(fileId, in: world) },
                      "the chunks of our file the member asked for did not reach their fourth and end")
        XCTAssertEqual(world.tox.members.kicked, [Self.otherPeer], "the member was not removed")
        XCTAssertEqual(Self.kinds(Array(world.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther))),
                       Array(repeating: "01 13", count: 4), "our file went on to the member we removed")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a private group, a member's file this device holds goes whole, as its author's BEGIN and chunks, to a member
    /// first seen there before it that asks this device alone for it (02 54); a ban of that member there in the middle
    /// of that send stops it at its next packet: nothing more of it goes to that member.
    func testInAPrivateGroupAHolderStopsAMembersFileAtItsNextPacketOnceTheMemberThatAskedForItIsBanned() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let api = world.api
        api.groupFileWouldComeByItself = { _, _, _ in true }
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        let date = TimeInterval(now - 600)
        let held = Self.file(0xB1, name: "photo.jpg", count: Self.tenChunks, tail: GroupFileVectors.photoTail)
        _ = try memberRow(held.name, tag: 0xB1, size: Self.tenChunks, onDevice: true, tail: held.tail, at: date,
                          signer: authorSigner, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.moderatorKey, peer: Self.moderatorPeer, name: "Moderator", role: .moderator, in: world)
        let request = try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: held.fileId, chunks: []))
        let banned = between(chunks: 5, of: held.fileId, in: world) {
            XCTAssertNoThrow(try self.ban(Self.otherKey, at: now - 60, in: world), "the ban was not taken")
        }

        serve(request, from: Self.otherPeer, in: world)
        let transfer = try fileTransfer(of: world)
        XCTAssertTrue(Self.within(seconds: 30) {
            banned.value && !transfer.servesTheirFile(withMsgIdHex: held.idHex, groupNumber: world.bed.group,
                                                      toPeerId: Self.otherPeer)
        }, "the send of the file to the member that asked for it did not reach its fifth chunk and end")
        XCTAssertEqual(world.tox.toMember(Self.otherPeer, ofFile: held.fileId),
                       Array(Self.packets(of: held, created: UInt32(date) - 5).prefix(6)),
                       "the file went on to the member banned there")
    }

    /// After a start of the app, our file in chunks that a member first seen there before it asks for whole goes to it
    /// alone once the transfer found the file again; a ban of that member there in the middle of that send stops it at
    /// its next packet, as in the run that sent the file.
    func testAfterAStartOfTheAppOurWholeFileStopsAtItsNextPacketOnceTheMemberThatAskedForItIsBanned() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        join(Self.moderatorKey, peer: Self.moderatorPeer, name: "Moderator", role: .moderator, in: world)
        let (fileId, toOther) = try ourFileGoneInTenChunks(in: world, seed: 0x5C)
        let again = try restarted(world)
        let banned = between(chunks: 5, of: fileId, in: again) {
            XCTAssertNoThrow(try self.ban(Self.otherKey, at: now - 60, in: again), "the ban was not taken")
        }

        serve(Self.request(of: fileId, chunks: []), from: Self.otherPeer, in: again)
        XCTAssertTrue(Self.within(seconds: 30) { banned.value && !self.sendsToAMember(fileId, in: again) },
                      "after a start our file did not reach its fifth chunk to the member that asked for it and end")
        let kinds = Self.kinds(Array(again.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther)))
        XCTAssertEqual(kinds.first, "01 12", "after a start our file did not go to the member that asked for it")
        XCTAssertEqual(kinds.filter { $0 == "01 13" }.count, 5,
                       "after a start of the app our file went on to the member banned there")
    }

    /// The rule a send of our file to the member that asked for it goes by is among those a ban, a removal or a change
    /// of Visible reaches while the send runs, and is held no more once it ended: the rules of ended sends do not pile
    /// up.
    func testTheRuleOfASendOfOurFileToTheMemberThatAskedForItIsHeldWhileTheSendRunsAndNoLonger() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, _) = try ourFileGoneInTenChunks(in: world, seed: 0x5D)
        let before = heldSendRules(in: world)
        let during = GroupFileStopValue(-1)
        let looked = between(chunks: 5, of: fileId, in: world) {
            during.value = self.sendRules(madeSince: before, in: world)
        }

        // In a pool of its own, as a packet comes to the app in a turn of its main loop: what the request leaves to the
        // pool, the rule of its send among it, goes at the end of the pool, not at the end of the test.
        autoreleasepool {
            serve(Self.request(of: fileId, chunks: []), from: Self.otherPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 30) { looked.value && !self.sendsToAMember(fileId, in: world) },
                      "the send of our file to the member that asked for it did not reach its fifth chunk and end")
        XCTAssertGreaterThanOrEqual(during.value, 1,
                                    "our file went to the member that asked for it by no rule a ban reaches")
        XCTAssertTrue(Self.within(seconds: 5) { self.sendRules(madeSince: before, in: world) == 0 },
                      "the rule of the send of our file to the member that asked for it is held once the send ended")
    }

    /// Our file in chunks that a member first seen there before it asks for whole while its group reads as no privacy,
    /// as right after a join, goes on to that member to its last chunk once the group reads as private in the middle of
    /// that send: what rule 7 says of that member was read as the request was answered, however the group read then.
    func testOurWholeFileGoesOnToTheMemberThatAskedForItOnceItsGroupReadsAsPrivateInTheMiddleOfTheSend() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, toOther) = try ourFileGoneInTenChunks(in: world, seed: 0x5E)
        world.tox.unsynced = true
        let synced = between(chunks: 2, of: fileId, in: world) {
            world.tox.unsynced = false
        }

        serve(Self.request(of: fileId, chunks: []), from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 30) { synced.value && !self.sendsToAMember(fileId, in: world) },
                      "the send of our file to the member that asked for it did not reach its second chunk and end")
        XCTAssertEqual(Self.kinds(Array(world.tox.toMember(Self.otherPeer, ofFile: fileId).dropFirst(toOther))),
                       Self.tenChunksAlone,
                       "our file stopped going to the member first seen there before it once its group read as private")
    }

    /// Our file in chunks that a member never seen there asks for whole while its group reads as no privacy, as right
    /// after a join, goes to that member until the group reads as private in the middle of that send: from the next
    /// packet nothing more of it goes to that member, as rule 7 says of it then.
    func testOurWholeFileStopsAtItsNextPacketToAMemberNeverSeenThereOnceItsGroupReadsAsPrivate() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let (fileId, _) = try ourFileGoneInTenChunks(in: world, seed: 0x5F)
        world.tox.unsynced = true
        let synced = between(chunks: 2, of: fileId, in: world) {
            world.tox.unsynced = false
        }

        serve(Self.request(of: fileId, chunks: []), from: Self.writerPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 30) { synced.value && !self.sendsToAMember(fileId, in: world) },
                      "the send of our file to the member never seen there did not reach its second chunk and end")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.writerPeer, ofFile: fileId)),
                       ["01 12", "02 52", "01 13", "01 13"],
                       "our file went on to a member never seen there once its group read as private")
    }

    /// In a private group, a file of ours of v2 whose row is from before this device first ran with the condition of
    /// rule 7 there goes as before to a member never seen there, as its 02 14 of the whole file asks: what rule 7 says
    /// of that send goes by the time its row shows, as the request was weighed, and not by the time the file goes.
    func testInAPrivateGroupOurFileOfV2FromBeforeTheRuleGoesAsBeforeToAMemberNeverSeenThere() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        let rowTime = now - 3_600
        ranWithThePrivateRule(at: rowTime + 1, in: world.bed)
        let fileId = try ourFileOfV2(at: TimeInterval(rowTime), in: world)
        defer {
            stopSending(fileId, in: world)
        }

        serve(Self.request(of: fileId, chunks: [], version: 2), from: Self.writerPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 20) { !world.tox.toMember(Self.writerPeer, ofFile: fileId).isEmpty },
                      "our file of v2 from before the rule did not go to a member never seen there")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.writerPeer, ofFile: fileId)).first, "02 12",
                       "our file of v2 did not go as its 02 14 of the whole file asks")
    }

    // MARK: - A file of ours of one packet, its wake and its caption under rule 7 (GRP-28, 29.12.2026)

    /// In a private group, a file of ours of one packet written after this device first ran with the condition of
    /// rule 7 there goes as a file in chunks goes: alone to each member online first seen there before it, as its
    /// BEGIN, its 02 52 and its one chunk, and nothing of it to the group or to a member never seen there.
    func testInAPrivateGroupOurFileOfOnePacketGoesAloneToEachMemberFirstSeenThereBeforeIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x46),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.onePacketAlone,
                       "our file did not go alone to the member first seen there before it, as its BEGIN and chunk")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
        for peer in [Self.authorPeer, Self.writerPeer] {
            XCTAssertTrue(world.tox.toMember(peer, ofFile: fileId).isEmpty,
                          "our file went to a member never seen there")
        }
    }

    /// In a private group, a file of ours of one packet that rule 7 decides for waits in the queue of the group while
    /// no member online is one it goes to, as a file in chunks does: nothing of it goes and no send of it runs; once a
    /// member first seen there before it is online, the queue sends it to that member alone.
    func testInAPrivateGroupOurFileOfOnePacketWaitsQueuedWhileNoMemberItGoesToIsOnline() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x49),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        let fileId = try Self.fileId(of: row)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(try sendsInFlight(in: world), 0, "the queue sent our file to no member it goes to")
        XCTAssertFalse(Self.within(seconds: 1) {
            !world.tox.toMembers(ofFile: fileId).isEmpty || !world.tox.toGroup(ofFile: fileId).isEmpty
        }, "a packet of our file went")
        XCTAssertTrue(row.groupPendingSend, "our file is not queued")

        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: fileId)), Self.onePacketAlone,
                       "our file did not go alone to the member first seen there before it")
        XCTAssertTrue(world.tox.toGroup(ofFile: fileId).isEmpty, "our file went to the group")
    }

    /// In a public group a file of ours of one packet goes to the group as before, its 01 11 and its 02 52, though
    /// this device first ran with the condition of rule 7 before it.
    func testInAPublicGroupOurFileOfOnePacketGoesToTheGroupAsBefore() throws {
        let world = try start(privacy: .public)
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x4A),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)
        let fileId = try Self.fileId(of: row)

        XCTAssertEqual(Self.kinds(world.tox.toGroup(ofFile: fileId)), ["01 11", "02 52"],
                       "our file did not go to the group")
        XCTAssertTrue(world.tox.toMembers(ofFile: fileId).isEmpty, "a packet of our file went to a member alone")
    }

    /// In a private group, the wake of the away contacts that a file of ours rule 7 decides for gives, and the wake of
    /// its caption, are only for the members the file goes to (docs/PUSH_PREVIEWS.md "Who is woken", condition 5):
    /// their filter lets through the member first seen there before the file, not a member never seen there.
    func testInAPrivateGroupTheWakesOfOurFileAndOfItsCaptionAreOnlyForTheMembersItGoesTo() throws {
        let wakes = try wakesOfOurPhotoAndItsCaption(privacy: .private)

        let goesTo = [Self.otherKey: true, Self.writerKey: false, Self.authorKey: false]
        XCTAssertEqual(wakes.photo ?? [:], goesTo, "the wake of our photo is not only for the members it goes to")
        XCTAssertEqual(wakes.caption ?? [:], goesTo, "the wake of its caption is not only for the members it goes to")
    }

    /// In a public group the wakes of a file of ours and of its caption are for all the members, as before: they run
    /// under no filter, though this device first ran with the condition of rule 7 before the file.
    func testInAPublicGroupTheWakesOfOurFileAndOfItsCaptionAreForAllItsMembersAsBefore() throws {
        let wakes = try wakesOfOurPhotoAndItsCaption(privacy: .public)

        XCTAssertNil(wakes.photo, "the wake of our photo runs under a filter")
        XCTAssertNil(wakes.caption, "the wake of its caption runs under a filter")
    }

    /// The wake of the away contacts of a group leaves out the members the filter it runs under (groupWakeAdmits) does
    /// not let through, before their contacts are found.
    func testTheWakeOfAGroupLeavesOutTheMembersItsFilterDoesNotLetThrough() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groupsSource))
        let general = try XCTUnwrap(
            methods["wakeAwayContactsInGroupNumber:kind:body:extraFields:mentionedKeys:eventKeyBlock:"],
            "no wake of a group")
        try ForumTopicWiringTests.assertInOrder(general, ["NSString *ownKey = [self groupWakeMembersOfChat:chat",
                                                          "BOOL (^admits)(NSString *) = self.groupWakeAdmits;",
                                                          "[members removeObjectsAtIndexes:",
                                                          "return ! admits(key);",
                                                          "[OCTPushPreview groupWakeMembersForChatIdHex:chatIdHex",
                                                          "memberKeys:members"])
    }

    /// In a private group, the caption of a file of ours that rule 7 decides for waits in the queue of the group at
    /// each flush while the file waits there for a member it goes to, and while the send of the file starts; at the
    /// offer of the file to the member first seen there before it, the caption goes, once, before the file went whole.
    /// The wake of the caption, as it begins to wait, is only for the members the file goes to: none yet.
    func testInAPrivateGroupTheCaptionOfOurFileWaitsForTheOfferOfItsFileAndGoesAtIt() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey])
        addTeardownBlock {
            spy.remove()
        }
        let pace = try heldPace(in: world)
        world.api.sendFile(atPath: try Self.ourFile("notes.bin", bytes: Self.bytes(Self.tenChunks, seed: 0x47),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")

        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our notes"], to: world.bed.chat),
                                 "the caption was not written")
        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: true)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertFalse(Self.within(seconds: 1) { !world.tox.texts.isEmpty }, "the caption went before its file")
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "text").isEmpty }, "the caption woke nobody")
        XCTAssertEqual(spy.wakes(of: "text").first.flatMap { $0 } ?? [:], [Self.otherKey: false, Self.writerKey: false],
                       "the wake of the caption is not only for the members its file goes to")

        // The send of the file starts behind a hold of its queue, which the flush passes the caption under.
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        let starts = DispatchSemaphore(value: 0)
        try uploadQueue(in: world).async {
            _ = starts.wait(timeout: .now() + 20)
        }
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(world.tox.texts.isEmpty, "the caption went as the send of its file started, before its offer")
        starts.signal()

        XCTAssertTrue(Self.within(seconds: 10) { !world.tox.texts.isEmpty }, "the caption did not go at the offer")
        XCTAssertEqual(world.tox.texts, ["Our notes"])
        XCTAssertNotEqual(row.messageFile?.fileType, .ready, "the file went whole before its caption")
        pace.open()
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        XCTAssertEqual(world.tox.texts, ["Our notes"], "the caption went more than once")
        let alone = world.tox.toMember(Self.otherPeer, ofFile: try Self.fileId(of: row))
        XCTAssertEqual(Array(Self.kinds(alone).prefix(2)), ["01 12", "02 52"],
                       "the file did not go alone to the member first seen there before it")
    }

    /// The caption of a file of ours that went whole goes at a flush as before, though rule 7 decides for the file and
    /// its offer did not go in this run, as after a start of the app.
    func testTheCaptionOfOurFileThatWentGoesAsBefore() throws {
        let (world, _) = try ourFileAndWaitingText(fileType: .ready, privacy: .private, afterMs: 1)

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.texts, ["Our words"], "the caption of our file that went did not go")
    }

    /// In a private group, the caption of a file of ours that rule 7 decides for and that was called off waits in the
    /// queue at a flush, as after a start of the app: the file is still to go, Send again sends it. It went at once.
    func testInAPrivateGroupTheCaptionOfOurFileCalledOffWaitsForTheOfferOfItsFile() throws {
        let (world, caption) = try ourFileAndWaitingText(fileType: .canceled, privacy: .private, afterMs: 1)

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertFalse(Self.within(seconds: 1) { !world.tox.texts.isEmpty }, "the caption went before its file")
        XCTAssertTrue(caption.groupPendingSend, "the caption does not wait")
    }

    /// In a public group the caption of a file of ours called off goes at a flush as before, though this device first
    /// ran with the condition of rule 7 before the file.
    func testInAPublicGroupTheCaptionOfOurFileCalledOffGoesAsBefore() throws {
        let (world, _) = try ourFileAndWaitingText(fileType: .canceled, privacy: .public, afterMs: 1)

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.texts, ["Our words"], "the caption in a public group did not go")
    }

    /// In a private group, a text of ours that waits a tenth of a second after a file of ours rule 7 decides for,
    /// called off, is no row of its caption: it goes at a flush as before.
    func testInAPrivateGroupOurTextThatIsNoCaptionOfOurFileGoesAsBefore() throws {
        let (world, _) = try ourFileAndWaitingText(fileType: .canceled, privacy: .private, afterMs: 100)

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.texts, ["Our words"], "a text of ours that is no caption did not go")
    }

    // MARK: - What waits under rule 7, for a push wake and the pace (docs/POWER.md)

    /// In a private group, a file of ours that rule 7 decides for, which waits in the queue of the group while no
    /// member online is one it goes to, is no file transfer for the pace of the loop and nothing of ours to go for a
    /// push wake: nothing of it can go. Once a member first seen there before it is online, the queue sends it, and it
    /// is a transfer while it goes, until it went.
    func testInAPrivateGroupOurFileThatWaitsForAMemberItGoesToIsNoWorkForAWakeOrThePace() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        let manager = powerManager(of: world)
        let pace = try heldPace(in: world)
        world.api.sendFile(atPath: try Self.ourFile("notes.bin", bytes: Self.bytes(Self.tenChunks, seed: 0x50),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(row.groupPendingSend, "our file is not queued")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager), "our file that waits is a transfer")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager), "our file that waits is something of ours to go")

        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the send did not reach its pace")
        XCTAssertTrue(BackgroundActivity.fileTransferActive(manager), "our file that goes is no transfer")
        pace.open()
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager), "our file that went is a transfer")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager), "our file that went is something of ours to go")
    }

    /// In a private group, a member who joins makes our file that waits there for a member it goes to a transfer for
    /// the pace again, until the next flush of the queue of that group: with no member it goes to online still, the
    /// file waits so again; once a member first seen there before it has joined, it goes. Our file that waits so in
    /// another group stays no transfer meanwhile.
    func testAMemberWhoJoinsMakesOurFileThatWaitsInThatGroupATransferAgainUntilItsNextFlush() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        let manager = powerManager(of: world)
        // The member first seen there before the file is not among the peers until it joins: the read of the peers
        // that each join brings (-refreshPeersSoonForChat:) would have this device see it there first as it reads.
        world.tox.members.peers.removeAll { $0.peerId == Self.otherPeer }
        try heldPace(in: world).open()
        let second = try secondGroup(in: world)
        for (chat, seed) in [(world.bed.chat, UInt8(0x52)), (second, UInt8(0x53))] {
            world.api.sendFile(atPath: try Self.ourFile("notes-\(seed).bin",
                                                        bytes: Self.bytes(Self.tenChunks, seed: seed), in: world.bed),
                               to: chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        }
        XCTAssertTrue(Self.within(seconds: 10) {
            ((try? self.fileRows(in: world.bed)) ?? []).count == 1
                && ((try? self.fileRows(in: world.bed, chat: second)) ?? []).count == 1
        }, "the files have no rows")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        let elsewhere = try XCTUnwrap(try fileRows(in: world.bed, chat: second).first)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend && elsewhere.groupPendingSend },
                      "our files were not queued")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: second))
        XCTAssertTrue(row.groupPendingSend && elsewhere.groupPendingSend, "our files are not queued")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager), "our files that wait are a transfer")

        // A member this device first sees there now joins the first group.
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.writerPeer)
        XCTAssertTrue(BackgroundActivity.fileTransferActive(manager), "a member's join left our file no transfer")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(row.groupPendingSend, "our file is not queued")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager),
                       "our file that waits again, or the one in the other group, is a transfer")

        // A member first seen there before the file joins it.
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.members.peers.append(MembersTox.Peer(peerId: Self.otherPeer, key: Self.otherKey, name: "Other",
                                                       role: .user, online: true))
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.otherPeer)
        XCTAssertTrue(BackgroundActivity.fileTransferActive(manager), "a member's join left our file no transfer")
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: try Self.fileId(of: row))),
                       Self.tenChunksAlone, "our file did not go alone to the member first seen there before it")
        XCTAssertTrue(elsewhere.groupPendingSend, "our file in the other group is not queued")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager), "our file in the other group is a transfer")
    }

    /// In a private group, the caption of a file of ours that rule 7 decides for, called off, as a start of the app
    /// finds it, is something of ours to go for a push wake, as before, until a flush keeps it for the offer of its
    /// file; from then on it is not, a member's join leaving it so, until that offer goes, as the queue that sent it
    /// tells it, before the flush the offer brings.
    func testInAPrivateGroupTheCaptionAFlushKeptForTheOfferOfItsFileIsNothingToGoUntilThatOffer() throws {
        let (world, caption) = try ourFileAndWaitingText(fileType: .canceled, privacy: .private, afterMs: 1)
        let manager = powerManager(of: world)
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager), "the caption no flush kept is nothing to go")

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(caption.groupPendingSend, "the caption does not wait")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager), "the caption kept for its file is something to go")

        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.writerPeer)
        XCTAssertTrue(caption.groupPendingSend, "the caption does not wait")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager), "a member's join made the caption something to go")

        // The offer of its file goes, its row as ourFileAndWaitingText wrote it.
        _ = world.groups.perform(NSSelectorFromString("markOwnGroupFileOffered:"),
                                 with: String(repeating: "5E", count: 32))
        XCTAssertTrue(caption.groupPendingSend, "the caption does not wait")
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager),
                      "the caption of a file offered since is nothing to go")
    }

    /// In a private group, the caption of a file of ours held for the offer of its file, as an album holds it, is
    /// something of ours to go for a push wake, as before: a flush passes it by for that hold. Let go, the flush keeps
    /// it for the offer of its file under rule 7, and it is not, as the file that waits beside it is not.
    func testInAPrivateGroupTheCaptionHeldForItsFileIsSomethingToGoUntilItWaitsUnderRule7() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let manager = powerManager(of: world)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x51),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")
        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our album"], to: world.bed.chat),
                                 "the caption was not written")

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager), "the caption held for its file is nothing to go")

        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: false)
        XCTAssertTrue(world.tox.texts.isEmpty, "the caption went before its file")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager),
                       "the caption kept for its file, or the file that waits, is something to go")
    }

    /// After a start of the app, our file that waits in a private group for a member it goes to is a transfer for the
    /// pace and something of ours to go for a push wake, as before, until the first flush of the queue of that group
    /// finds it waiting so.
    func testAfterAStartOurFileThatWaitsForAMemberItGoesToIsWorkUntilAFlushFindsItSo() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("notes.bin", bytes: Self.bytes(Self.tenChunks, seed: 0x54),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our file was not queued")

        let again = try restarted(world)
        let manager = powerManager(of: again)
        XCTAssertTrue(BackgroundActivity.fileTransferActive(manager),
                      "after a start our file that waits is no transfer")
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager), "after a start our file that waits is nothing to go")

        XCTAssertTrue(again.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(row.groupPendingSend, "our file is not queued")
        XCTAssertFalse(BackgroundActivity.fileTransferActive(manager), "our file the flush found waiting is a transfer")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager),
                       "our file the flush found waiting is something of ours to go")
    }

    // MARK: - A caption whose rows its send did not write, and what rule 7 decided (29.12.2026)

    /// In a private group, the caption of a photo of ours that rule 7 decides for, whose rows its send did not write
    /// held, goes only as its rows, as the app sends it once the photo settled: written under the photo, 1 and 2 ms
    /// after it, the first flagged as the caption, they wait for its offer and wake only the members it goes to, none
    /// yet. At the offer of the photo to the member first seen there before it they go, once, in their order.
    func testInAPrivateGroupTheCaptionOfOurPhotoWhoseRowsWereNotWrittenGoesAsItsRowsAtItsOffer() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey])
        addTeardownBlock {
            spy.remove()
        }
        let photo = try ourPhotoWaiting(in: world, seed: 0x55)

        let went = world.api.sendGroupCaptionUnderRule7(withParts: ["Our photo", "and its words"],
                                                        ofFileWithMsgIdHex: try Self.idHex(of: photo),
                                                        to: world.bed.chat, wakeAway: true)
        XCTAssertTrue(went, "the caption went as before")
        let rows = try ourTextRows(in: world.bed)
        guard went, rows.count == 2 else {
            return XCTFail("the caption has \(rows.count) rows, not 2")
        }
        XCTAssertEqual(rows.map { Self.ms(of: $0) - Self.ms(of: photo) }, [1, 2],
                       "the rows of the caption are not under its photo")
        XCTAssertEqual(rows.map { $0.isCaption }, [true, false], "the first row alone is not flagged as the caption")
        XCTAssertFalse(Self.within(seconds: 1) { !world.tox.texts.isEmpty }, "the caption went before its photo")
        XCTAssertTrue(Self.within(seconds: 5) { spy.wakes(of: "text").count == 2 }, "the caption did not wake")
        XCTAssertTrue(spy.wakes(of: "text").allSatisfy { $0 == [Self.otherKey: false, Self.writerKey: false] },
                      "the wakes of the caption are not only for the members its photo goes to")

        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 30) { photo.messageFile?.fileType == .ready }, "the photo did not go")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.texts.count == 2 }, "the caption did not go at the offer")
        XCTAssertEqual(world.tox.texts, ["Our photo", "and its words"], "the caption did not go once, in its order")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: try Self.fileId(of: photo))),
                       Self.onePacketAlone, "our photo did not go alone to the member first seen there before it")
    }

    /// Two sends of ours into one private group, one after the other: the caption of the first, its rows not written
    /// held as its send went, goes under the photo of the first, 1 ms after it, though the photo of the second was
    /// handed over after it, and goes once, at the offers.
    func testTheCaptionOfTheFirstOfTwoSendsIntoOneGroupGoesUnderThePhotoOfTheFirst() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let first = try ourPhotoWaiting(in: world, seed: 0x56, name: "first.jpg")
        RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        let second = try ourPhotoWaiting(in: world, seed: 0x57, name: "second.jpg")
        XCTAssertGreaterThan(Self.ms(of: second), Self.ms(of: first) + 2, "the photos stand too close for the test")

        let went = world.api.sendGroupCaptionUnderRule7(withParts: ["The first"],
                                                        ofFileWithMsgIdHex: try Self.idHex(of: first),
                                                        to: world.bed.chat, wakeAway: false)
        XCTAssertTrue(went, "the caption went as before")
        guard went else {
            return
        }
        XCTAssertEqual(try ourTextRows(in: world.bed).map { Self.ms(of: $0) - Self.ms(of: first) }, [1],
                       "the caption is not under the photo of the first send")

        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertTrue(Self.within(seconds: 30) {
            first.messageFile?.fileType == .ready && second.messageFile?.fileType == .ready
        }, "the photos did not go")
        XCTAssertTrue(Self.within(seconds: 10) { !world.tox.texts.isEmpty }, "the caption did not go")
        XCTAssertEqual(world.tox.texts, ["The first"], "the caption did not go once")
    }

    /// In a private group, the caption of a photo of ours that rule 7 decides for, whose rows cannot be written, a part
    /// longer than a message of the group, does not go: no row of it is written, nothing goes, nobody wakes.
    func testInAPrivateGroupTheCaptionOfOurPhotoWhoseRowsCannotBeWrittenDoesNotGo() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey])
        addTeardownBlock {
            spy.remove()
        }
        let photo = try ourPhotoWaiting(in: world, seed: 0x58)
        let overAMessage = String(repeating: "a", count: 1_373)

        XCTAssertTrue(world.api.sendGroupCaptionUnderRule7(withParts: ["Our photo", overAMessage],
                                                           ofFileWithMsgIdHex: try Self.idHex(of: photo),
                                                           to: world.bed.chat, wakeAway: true),
                      "the caption went as before")
        XCTAssertEqual(try ourTextRows(in: world.bed).count, 0, "a row of the caption was written")
        XCTAssertFalse(Self.within(seconds: 1) { !world.tox.texts.isEmpty || !spy.wakes(of: "text").isEmpty },
                       "the caption went or woke")
    }

    /// The caption of a file of ours that rule 7 does not decide for goes as before, the app sending it: in a public
    /// group, and for an id that is no file of ours there, nothing is written.
    func testTheCaptionOfOurFileThatRule7DoesNotDecideForGoesAsBefore() throws {
        let world = try start(privacy: .public)
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x59),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try ourRowOnceSent(in: world)

        XCTAssertFalse(world.api.sendGroupCaptionUnderRule7(withParts: ["Our photo"],
                                                            ofFileWithMsgIdHex: try Self.idHex(of: row),
                                                            to: world.bed.chat, wakeAway: true),
                       "the caption in a public group did not go as before")
        XCTAssertFalse(world.api.sendGroupCaptionUnderRule7(withParts: ["Our photo"],
                                                            ofFileWithMsgIdHex: String(repeating: "7A", count: 32),
                                                            to: world.bed.chat, wakeAway: true),
                       "the caption of no file of ours did not go as before")
        XCTAssertEqual(try ourTextRows(in: world.bed).count, 0, "a row of the caption was written")
    }

    /// In a private group, the caption of a file of ours that rule 7 decides for is not written where a row of ours
    /// stands under the file, 1 ms after it: it does not go, and the row stays alone there.
    func testInAPrivateGroupTheCaptionOfOurFileIsNotWrittenWhereARowOfOursStandsUnderIt() throws {
        let (world, text) = try ourFileAndWaitingText(fileType: .canceled, privacy: .private, afterMs: 1)

        XCTAssertTrue(world.api.sendGroupCaptionUnderRule7(withParts: ["Our photo"],
                                                           ofFileWithMsgIdHex: String(repeating: "5E", count: 32),
                                                           to: world.bed.chat, wakeAway: false),
                      "the caption went as before")
        XCTAssertEqual(try ourTextRows(in: world.bed).map { $0.uniqueIdentifier }, [text.uniqueIdentifier],
                       "a row of the caption was written where a row of ours stands")
    }

    /// In a private group, a text of ours that waits 1 ms after a file of ours rule 7 decides for, called off, and is
    /// not flagged as the caption is no row of its caption: it goes at a flush as before.
    func testInAPrivateGroupOurTextUnderOurFileThatIsNotFlaggedAsItsCaptionGoesAsBefore() throws {
        let (world, _) = try ourFileAndWaitingText(fileType: .canceled, privacy: .private, afterMs: 1, flagged: false)

        XCTAssertTrue(world.groups.flushPendingGroupMessages(for: world.bed.chat))
        XCTAssertEqual(world.tox.texts, ["Our words"], "a text of ours not flagged as the caption did not go")
    }

    /// In a private group, the caption of a photo of ours that rule 7 decided for as its send began waits for the offer
    /// of the photo, though the group reads as no private one as the caption is let go, its shared state not synced:
    /// its wake is only for the members the photo goes to, and it goes once, at the offer of the photo, alone.
    func testTheCaptionOfOurPhotoWaitsForItsOfferAsRule7DecidedThoughThePrivacyReadsNoneAsItIsLetGo() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey])
        addTeardownBlock {
            spy.remove()
        }
        // The send of the photo starts behind a hold of its queue.
        let starts = DispatchSemaphore(value: 0)
        try uploadQueue(in: world).async {
            _ = starts.wait(timeout: .now() + 20)
        }
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x5A),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "the photo has no row")

        world.tox.unsynced = true
        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our photo"], to: world.bed.chat),
                                 "the caption was not written")
        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: true)
        XCTAssertFalse(Self.within(seconds: 1) { !world.tox.texts.isEmpty }, "the caption went before its photo")
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "text").isEmpty }, "the caption woke nobody")
        XCTAssertEqual(spy.wakes(of: "text").first.flatMap { $0 } ?? [:], [Self.otherKey: true, Self.writerKey: false],
                       "the wake of the caption is not only for the members its photo goes to")

        world.tox.unsynced = false
        starts.signal()
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the photo did not go")
        XCTAssertTrue(Self.within(seconds: 10) { !world.tox.texts.isEmpty }, "the caption did not go at the offer")
        XCTAssertEqual(world.tox.texts, ["Our photo"], "the caption did not go once")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: try Self.fileId(of: row))),
                       Self.onePacketAlone, "our photo did not go alone to the member first seen there before it")
    }

    /// In a private group, the wake of the caption of a photo of ours offered to the members it goes to alone is only
    /// for those members, as rule 7 decided for that offer, though the group read as no private one as the photo was
    /// handed over, and reads so again as the caption goes.
    func testTheWakeOfTheCaptionOfOurPhotoOfferedAloneIsForItsMembersThoughThePrivacyReadsNoneNow() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey, Self.authorKey])
        addTeardownBlock {
            spy.remove()
        }
        let starts = DispatchSemaphore(value: 0)
        try uploadQueue(in: world).async {
            _ = starts.wait(timeout: .now() + 20)
        }
        world.tox.unsynced = true
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x5B),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "the photo has no row")
        world.tox.unsynced = false
        starts.signal()
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the photo did not go")
        XCTAssertEqual(Self.kinds(world.tox.toMember(Self.otherPeer, ofFile: try Self.fileId(of: row))),
                       Self.onePacketAlone, "our photo did not go alone to the member first seen there before it")

        world.tox.unsynced = true
        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our photo"], to: world.bed.chat),
                                 "the caption was not written")
        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: true)
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "text").isEmpty }, "the caption woke nobody")
        XCTAssertEqual(world.tox.texts, ["Our photo"], "the caption did not go")
        XCTAssertEqual(spy.wakes(of: "text").first.flatMap { $0 } ?? [:],
                       [Self.otherKey: true, Self.writerKey: false, Self.authorKey: false],
                       "the wake of the caption is not only for the members its photo went to")
    }

    /// In a private group, the caption of a photo of ours that rule 7 decided for as it was handed over, whose offer
    /// then went to the group, the group reading as no private one as it went, wakes all the members, as the offer
    /// went, though the group reads as a private one again as the caption goes.
    func testTheWakeOfTheCaptionOfOurPhotoOfferedToTheGroupIsForAllThoughThePrivacyReadsPrivateNow() throws {
        let world = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey])
        addTeardownBlock {
            spy.remove()
        }
        let starts = DispatchSemaphore(value: 0)
        try uploadQueue(in: world).async {
            _ = starts.wait(timeout: .now() + 20)
        }
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 20_000, seed: 0x5C),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "the photo has no row")
        world.tox.unsynced = true
        starts.signal()
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the photo did not go")
        XCTAssertEqual(Self.kinds(world.tox.toGroup(ofFile: try Self.fileId(of: row))), ["01 11", "02 52"],
                       "our photo did not go to the group")

        world.tox.unsynced = false
        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our photo"], to: world.bed.chat),
                                 "the caption was not written")
        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: true)
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "text").isEmpty }, "the caption woke nobody")
        XCTAssertEqual(world.tox.texts, ["Our photo"], "the caption did not go")
        XCTAssertNil(spy.wakes(of: "text").first ?? nil, "the wake of the caption runs under a filter")
    }

    // MARK: - Helpers

    /// The groups submanager of a profile of the test's own, over a stand-in for Tox that lists the author, another member
    /// and a member whose key this device never learns.
    private struct World {
        let bed: GroupTestBed
        let tox: LiveFileTox
        let groups: OCTSubmanagerGroupsImpl

        var api: OCTSubmanagerGroups {
            // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
            return groups as AnyObject as! OCTSubmanagerGroups
        }
    }

    /// A member's file: its id, its name, its bytes and the tail of its BEGIN.
    private struct SharedFile {
        let fileId: Data
        let name: String
        let bytes: Data
        let tail: Data

        /// Upper case, as a row keeps it.
        var idHex: String {
            return fileId.map { String(format: "%02X", $0) }.joined()
        }
    }

    private func start(privacy: OCTToxGroupPrivacyState = .private) throws -> World {
        let bed = try GroupTestBed(peerName: "This phone", privacy: privacy)
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: [
                                     MembersTox.Peer(peerId: Self.authorPeer, key: Self.authorKey, name: "Author",
                                                     role: .user, online: true),
                                     MembersTox.Peer(peerId: Self.otherPeer, key: Self.otherKey, name: "Other",
                                                     role: .user, online: true),
                                     MembersTox.Peer(peerId: Self.writerPeer, key: Self.writerKey, name: "Writer",
                                                     role: .user, online: true),
                                 ])
        let tox = LiveFileTox(members: members)
        tox.real = bed.tox
        let source = LiveFileSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        return World(bed: bed, tox: tox, groups: groups)
    }

    /// This device first saw the member with `key` online in the bed's group at `time`, as the list of peers had it.
    private func firstSee(_ key: String, at time: TimeInterval, in bed: GroupTestBed) {
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        bed.realmManager.rememberGroupMembers([["publicKeyHex": key, "name": "Other", "role": role, "online": true]],
                                              for: bed.chat, at: time)
        XCTAssertEqual(bed.realmManager.groupMemberFirstSeen(chat: bed.chat, key: key), time,
                       "this device saw the member before the test did")
    }

    /// The downloads setting as the app hands it to objcTox: whether a member's file comes by itself now.
    private func downloads(_ comes: Bool, in world: World) {
        let api = world.api
        api.groupFileComesByItself = { _, _, _ in comes }
    }

    /// A manager of the test's own over the profile of `world` and its groups submanager, for what the background reads
    /// (BackgroundActivity).
    private func powerManager(of world: World) -> OCTManager {
        let manager = LivePowerManager(realm: world.bed.realmManager.realm, groups: world.api)
        kept.append(manager)
        return manager
    }

    /// A second private group on the bed's Tox, its chat in the profile of `world`: the stand-in for Tox lists the same
    /// members there.
    private func secondGroup(in world: World) throws -> OCTChat {
        var error: NSError?
        let group = world.bed.tox.groupNew(with: .private, groupName: "Second group", peerName: "This phone",
                                           error: &error)
        if let error = error {
            throw error
        }
        guard group != kOCTToxGroupNumberFailure else {
            throw NSError(domain: "GroupFileLiveSignatureTests", code: 2,
                          userInfo: [NSLocalizedDescriptionKey: "no second group"])
        }
        let chatIdHex = try world.bed.tox.groupChatIdHex(forGroupNumber: group).uppercased()
        return world.bed.realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                          groupName: "Second group", privacyState: .private)
    }

    /// The groups submanager of `world` made again over the same profile and stand-in for Tox, as at a start of the
    /// app: what it kept in memory is gone, the rows of the profile stay.
    private func restarted(_ world: World) throws -> World {
        let source = try XCTUnwrap(world.groups.value(forKey: "dataSource") as AnyObject?, "no data source")
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(groups)
        return World(bed: world.bed, tox: world.tox, groups: groups)
    }

    /// This device first ran with the condition of rule 7 in a private group at `time`, in Unix seconds, as the profile
    /// keeps it (GRP-28, 28.12.2026).
    private func ranWithThePrivateRule(at time: UInt64, in bed: GroupTestBed) {
        XCTAssertTrue(bed.realmManager.setNgcValue(String(time), forKey: Self.privateRuleKey))
    }

    /// This device holds the history of the bed's group for new members Visible, as the founder said
    /// (docs/DESIGN-history-new-members.md rules 3 and 4).
    private func holdVisible(in bed: GroupTestBed) throws {
        let realmManager = bed.realmManager
        let store = OCTNewMemberHistoryStore(get: { realmManager.ngcValue(forKey: $0) },
                                             set: { realmManager.setNgcValue($1, forKey: $0) },
                                             remove: { realmManager.removeNgcValue(forKey: $0) },
                                             prefix: { realmManager.ngcValues(withKeyPrefix: $0) })
        store.hold(.visible, chatId: try bed.tox.groupChatIdHex(forGroupNumber: bed.group))
    }

    /// A file of ours of v2 in the group of `world`, its row at `date`, as a send before a restart of the app left it:
    /// over 200 MiB, sparse, of zeros, here since that row, and signed by no one (an offer of v2 has no 02 52). The
    /// groups submanager sends files of v2 and words their notice for old members, as the app has it. Its id.
    private func ourFileOfV2(at date: TimeInterval, in world: World) throws -> Data {
        let api = world.api
        api.largeFileV2Send = true
        api.largeFileNoticeText = { name, _ in "\(name): update Khandaq to get this file." }
        let fileId = Data((0 ..< 32).map { UInt8(0xC0 + $0) })
        let path = world.bed.directory.appendingPathComponent("course.mp4").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil), "no file of v2 was made")
        let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
        try handle.truncate(atOffset: UInt64(LargeFileRules.v1GroupCapBytes) + 1)
        try handle.close()
        try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSince1970: date)],
                                              ofItemAtPath: path)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileType = .ready
        file.fileName = "course.mp4"
        file.fileSize = LargeFileRules.v1GroupCapBytes + 1
        file.groupMsgIdHashHex = fileId.map { String(format: "%02X", $0) }.joined()
        file.internalSetFilePath(path)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageFile = file
        world.bed.realmManager.add(message)
        return fileId
    }

    /// The sends of the file `fileId` by the transfer of `world` stop at their next packet, as a cancel of it does.
    private func stopSending(_ fileId: Data, in world: World) {
        guard let object = world.groups.value(forKey: "fileTransfer") as? NSObject else {
            return
        }
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let transfer = unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
        transfer.cancelSend(forMsgIdHex: fileId.map { String(format: "%02x", $0) }.joined())
    }

    /// The pace of the file transfer of `world` held (LivePace), the transfer set up for it: a send of ours goes as far
    /// as the credit of its pace takes it, then sleeps there until the test opens it.
    private func heldPace(in world: World) throws -> LivePace {
        _ = world.groups.perform(NSSelectorFromString("setupFileTransferIfNeeded"))
        let object = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let transfer = unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
        let pace = LivePace()
        pace.drive(transfer)
        kept.append(pace)
        return pace
    }

    /// A file of ours in ten chunks sent to the group of `world`, whose pace is held (heldPace(in:)), once its send
    /// sleeps in that pace: the id of the file and the pace, which the test opens.
    private func ourFileHeldInItsPace(in world: World, seed: UInt8) throws -> (Data, LivePace) {
        let pace = try heldPace(in: world)
        world.api.sendFile(atPath: try Self.ourFile("notes.bin", bytes: Self.bytes(Self.tenChunks, seed: seed),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        XCTAssertTrue(Self.within(seconds: 10) { pace.sleeping.value }, "the send did not reach its pace")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "the file has no row")
        return (try Self.fileId(of: row), pace)
    }

    /// A file of ours in ten chunks sent to the private group of `world`, once it went: under rule 7 to the member
    /// first seen there before it alone, whole. Its id, and how many of its packets went to that member (29.12.2026).
    private func ourFileGoneInTenChunks(in world: World, seed: UInt8) throws -> (Data, Int) {
        world.api.sendFile(atPath: try Self.ourFile("notes.bin", bytes: Self.bytes(Self.tenChunks, seed: seed),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let fileId = try Self.fileId(of: try ourRowOnceSent(in: world))
        let toOther = world.tox.toMember(Self.otherPeer, ofFile: fileId)
        XCTAssertEqual(Self.kinds(toOther), Self.tenChunksAlone,
                       "our file did not go whole to the member first seen there before it")
        return (fileId, toOther.count)
    }

    /// From now on, once `count` chunks of the file `fileId` went to members alone, the send waits on its queue while
    /// `event` runs on the main thread, as something that comes between two of its packets. Whether it ran
    /// (29.12.2026). `event` may throw (30.12.2026): a closure whose only `try` stands in the autoclosure of an
    /// assertion, as `{ XCTAssertNoThrow(try ...) }`, is inferred as throwing; an error it lets out fails the test.
    private func between(chunks count: Int, of fileId: Data, in world: World,
                         _ event: @escaping () throws -> Void) -> GroupFileStopValue<Bool> {
        let ran = GroupFileStopValue(false)
        let seen = GroupFileStopValue(0)
        world.tox.whenSent = { packet in
            let bytes = [UInt8](packet)
            guard bytes.count >= 44, bytes[7] == 0x13, Data(bytes[8 ..< 40]) == fileId else {
                return false
            }
            seen.value += 1
            guard seen.value == count else {
                return false
            }
            let done = DispatchSemaphore(value: 0)
            DispatchQueue.main.async {
                do {
                    try event()
                }
                catch {
                    XCTFail("the event between two packets threw: \(error)")
                }
                ran.value = true
                done.signal()
            }
            _ = done.wait(timeout: .now() + 10)
            return true
        }
        return ran
    }

    /// Whether a send of our file `fileId` to one member alone that its request started runs in the transfer of
    /// `world`: the whole file (wholeFileUnderWay) or the chunks it asked for (resendUnderWay), read under the lock of
    /// the file (29.12.2026).
    private func sendsToAMember(_ fileId: Data, in world: World) -> Bool {
        guard let transfer = world.groups.value(forKey: "fileTransfer") as? NSObject,
              let files = transfer.value(forKey: "sentChunkedFiles") as? NSDictionary else {
            return false
        }
        let key = fileId.map { String(format: "%02x", $0) }.joined()
        guard let file = Self.synchronized(files, { files[key] as? NSObject }) else {
            return false
        }
        return Self.synchronized(file) {
            (file.value(forKey: "wholeFileUnderWay") as? NSNumber)?.boolValue == true
                || (file.value(forKey: "resendUnderWay") as? NSNumber)?.boolValue == true
        }
    }

    /// The file transfer of `world`, set up: the app's copy of the class, which this bundle's Swift does not take for
    /// its own (29.12.2026).
    private func fileTransfer(of world: World) throws -> OCTNgcGroupFileTransfer {
        _ = world.groups.perform(NSSelectorFromString("setupFileTransferIfNeeded"))
        let object = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
    }

    /// The rules of the sends of ours that a ban, a removal or a change of Visible reaches now (ownSendRules), held
    /// weakly here (29.12.2026).
    private func heldSendRules(in world: World) -> NSHashTable<AnyObject> {
        let held = NSHashTable<AnyObject>.weakObjects()
        autoreleasepool {
            for rule in (world.groups.value(forKey: "ownSendRules") as? NSHashTable<AnyObject>)?.allObjects ?? [] {
                held.add(rule)
            }
        }
        return held
    }

    /// How many of the rules a ban, a removal or a change of Visible reaches now are not among `before` (29.12.2026).
    private func sendRules(madeSince before: NSHashTable<AnyObject>, in world: World) -> Int {
        return autoreleasepool {
            let rules = (world.groups.value(forKey: "ownSendRules") as? NSHashTable<AnyObject>)?.allObjects ?? []
            return rules.filter { !before.contains($0) }.count
        }
    }

    /// The sends of files of ours that the queue of the group runs now (groupFileSendsInFlight).
    private func sendsInFlight(in world: World) throws -> Int {
        return try XCTUnwrap(world.groups.value(forKey: "groupFileSendsInFlight") as? NSSet, "no sends in flight").count
    }

    /// The queue the file transfer of `world` sends files of ours on (uploadQueue), the transfer set up.
    private func uploadQueue(in world: World) throws -> DispatchQueue {
        _ = world.groups.perform(NSSelectorFromString("setupFileTransferIfNeeded"))
        let transfer = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "uploadQueue") as? DispatchQueue, "no upload queue")
    }

    /// A group of `privacy` where this device first ran with the condition of rule 7 a week ago, with the row of a file
    /// of ours of one packet of `fileType` from ten minutes ago and a text of ours that waits `afterMs` after it, the
    /// first row of its caption at 1: as a start of the app finds them, no offer of the file gone in its run. The texts
    /// handed to toxcore are kept (takesTexts). The world and the row of the text. KHANDAQ (29.12.2026): `flagged`,
    /// whether the text is flagged as the caption; nil, at 1 only.
    private func ourFileAndWaitingText(fileType: OCTMessageFileType, privacy: OCTToxGroupPrivacyState,
                                       afterMs: Int, flagged: Bool? = nil) throws -> (World, OCTMessageAbstract) {
        let world = try start(privacy: privacy)
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        world.tox.takesTexts = true
        let date = TimeInterval(now - 600)

        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileType = fileType
        file.isDelivered = fileType == .ready
        file.fileName = "photo.jpg"
        file.fileSize = 20_000
        file.groupMsgIdHashHex = String(repeating: "5E", count: 32)
        let fileRow = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        fileRow.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        fileRow.dateInterval = date
        fileRow.sortTimestamp = date
        fileRow.messageFile = file
        world.bed.realmManager.add(fileRow)

        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Our words"
        let textRow = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        textRow.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        textRow.dateInterval = date + TimeInterval(afterMs) / 1_000
        textRow.sortTimestamp = textRow.dateInterval
        textRow.messageText = text
        textRow.groupPendingSend = true
        textRow.isCaption = flagged ?? (afterMs == 1)
        world.bed.realmManager.add(textRow)
        return (world, textRow)
    }

    /// A photo of ours of one packet sent to the group of `world`, its row once it waits in the queue of the group:
    /// rule 7 decides for it there, and no member online is one it goes to (29.12.2026).
    private func ourPhotoWaiting(in world: World, seed: UInt8,
                                 name: String = "photo.jpg") throws -> OCTMessageAbstract {
        let before = Set(try fileRows(in: world.bed).compactMap { $0.uniqueIdentifier })
        world.api.sendFile(atPath: try Self.ourFile(name, bytes: Self.photo(count: 20_000, seed: seed), in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first { !before.contains($0.uniqueIdentifier ?? "") },
                                "the photo has no row")
        XCTAssertTrue(Self.within(seconds: 1) { row.groupPendingSend }, "our photo was not queued")
        return row
    }

    /// The rows of the texts of ours of the group of `bed`, by their time, of the app's copy of the class (29.12.2026).
    private func ourTextRows(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil"
                                        + " AND senderUniqueIdentifier == nil AND groupSystemMessage == NO",
                                    bed.chat.uniqueIdentifier)
        let texts = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
        return (0 ..< texts.count)
            .map { unsafeBitCast(texts.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
            .sorted { $0.dateInterval < $1.dateInterval }
    }

    /// What the filters of the wakes of a photo of ours sent to a group of `privacy`, and of its caption sent once the
    /// photo went whole, said of the other member, the writer and the author (LiveWakeSpy); nil for a wake under none.
    /// This device first ran with the condition of rule 7 there a week before the photo, and first saw the other member
    /// there before it, never the writer or the author.
    private func wakesOfOurPhotoAndItsCaption(privacy: OCTToxGroupPrivacyState) throws
        -> (photo: [String: Bool]?, caption: [String: Bool]?) {
        let world = try start(privacy: privacy)
        let now = UInt64(Date().timeIntervalSince1970)
        ranWithThePrivateRule(at: now - 7 * 86_400, in: world.bed)
        firstSee(Self.otherKey, at: TimeInterval(now - 8 * 3_600), in: world.bed)
        world.tox.takesTexts = true
        let spy = try LiveWakeSpy(keys: [Self.otherKey, Self.writerKey, Self.authorKey])
        addTeardownBlock {
            spy.remove()
        }

        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 100_000, seed: 0x48),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        _ = try ourRowOnceSent(in: world)
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "photo").isEmpty }, "our photo woke nobody")
        let held = try XCTUnwrap(world.api.addHeldGroupCaption(withParts: ["Our photo"], to: world.bed.chat),
                                 "the caption was not written")
        world.api.releaseHeldGroupMessages(withIdentifiers: held, in: world.bed.chat, wakeAway: true)
        XCTAssertTrue(Self.within(seconds: 5) { !spy.wakes(of: "text").isEmpty }, "the caption woke nobody")
        XCTAssertEqual(world.tox.texts, ["Our photo"], "the caption did not go")
        XCTAssertEqual(spy.wakes(of: "photo").count, 1, "our photo woke more than once")
        XCTAssertEqual(spy.wakes(of: "text").count, 1, "the caption woke more than once")
        return (spy.wakes(of: "photo").first ?? nil, spy.wakes(of: "text").first ?? nil)
    }

    /// The file `fileId` went on to the member `peer` alone to its last chunk, its BEGIN and its 02 52 first, once.
    private func assertWentOnAlone(_ fileId: Data, to peer: UInt32, in world: World, what: String,
                                   file: StaticString = #filePath, line: UInt = #line) {
        let packets = world.tox.toMember(peer, ofFile: fileId)
        let kinds = Self.kinds(packets)
        XCTAssertEqual(Array(kinds.prefix(2)), ["01 12", "02 52"], "our file did not go on to \(what), its BEGIN first",
                       file: file, line: line)
        XCTAssertEqual(kinds.filter { $0 == "01 12" }.count, 1, "our file began more than once to \(what)",
                       file: file, line: line)
        let last = packets.last.map { [UInt8]($0) } ?? []
        let lastChunk = last.count >= 44 && kinds.last == "01 13"
            ? last[40 ..< 44].reduce(UInt32(0)) { $0 << 8 | UInt32($1) } : nil
        XCTAssertEqual(lastChunk, 9, "our file did not go on to \(what) to its last chunk", file: file, line: line)
    }

    /// The member of `key` is listed in the group at `peer`, online.
    private func join(_ key: String, peer: UInt32, name: String, role: OCTToxGroupRole = .user, in world: World) {
        world.tox.members.peers.append(MembersTox.Peer(peerId: peer, key: key, name: name, role: role, online: true))
    }

    /// A moderator of the group bans the member of `key` from `at`, in Unix seconds, and this device holds the ban
    /// (docs/GROUP-MODERATION.md rule 14).
    private func ban(_ key: String, at: UInt64, in world: World) throws {
        if !world.tox.members.peers.contains(where: { $0.peerId == Self.moderatorPeer }) {
            join(Self.moderatorKey, peer: Self.moderatorPeer, name: "Moderator", role: .moderator, in: world)
        }
        let entry = ModerationClasses.entry.ban(key: Data(Self.hexBytes(key)), at: at)
        deliver(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [entry]),
                from: Self.moderatorPeer, in: world)
        XCTAssertTrue(world.groups.groupModerations.isBanned(key: key,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
    }

    /// This device saw `key` announce `signer` as its signing key in the bed's group a moment ago, as the directory of
    /// keys keeps it (OCTNgcHskDirectory).
    private func learnSigningKey(of key: String, signer: Curve25519.Signing.PublicKey, in bed: GroupTestBed) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let record = recordClass.init(hskPub: signer.rawRepresentation, firstSeenMs: now - 60_000, lastSeenMs: now - 1_000)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let rowKey = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: key))
        let value = try XCTUnwrap(directoryClass.encodeRecord(record))
        XCTAssertTrue(bed.realmManager.setNgcValue(value, forKey: rowKey))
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

    /// A 02 52 of ours: our signing key's signature over the pre-image of rule 1 of what `offer` says, with the time and
    /// the hash the packet says, and over nothing else: another time, another hash, a BEGIN without its tail.
    private func assertOurs(_ sent: OCTGroupFileSignaturePacket, over offer: OCTGroupFileOffer, in bed: GroupTestBed,
                            file: StaticString = #filePath, line: UInt = #line) throws {
        let ownKey = try ownSigningKey(in: bed)
        let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
        let selfKey = Data(Self.hexBytes(try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group)))
        func preimage(ts: UInt64? = nil, sha: Data? = nil, tail: Data? = nil) throws -> Data {
            return try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: groupId, authorKey: selfKey, fileId: offer.fileId,
                                                                timestamp: ts ?? sent.timestamp, size: offer.size,
                                                                fileSha256: sha ?? sent.fileSha256, name: offer.name,
                                                                tail: tail ?? offer.tail),
                                 file: file, line: line)
        }
        XCTAssertTrue(ownKey.isValidSignature(sent.signature, for: try preimage()),
                      "our 02 52 does not verify over what its offer says", file: file, line: line)
        XCTAssertFalse(ownKey.isValidSignature(sent.signature, for: try preimage(ts: sent.timestamp + 1)),
                       "our 02 52 verifies over another time", file: file, line: line)
        XCTAssertFalse(ownKey.isValidSignature(sent.signature, for: try preimage(sha: Data(repeating: 0x5A, count: 32))),
                       "our 02 52 verifies over another hash", file: file, line: line)
        if !offer.tail.isEmpty {
            XCTAssertFalse(ownKey.isValidSignature(sent.signature, for: try preimage(tail: Data())),
                           "our 02 52 verifies over its BEGIN without the tail", file: file, line: line)
        }
    }

    /// The row keeps what `sent` signed: the time, the hash of the file, the signature, and the tail of the offer and its
    /// hash.
    private func assertKept(_ sent: OCTGroupFileSignaturePacket, tail: Data, on row: OCTMessageAbstract, what: String,
                            file: StaticString = #filePath, line: UInt = #line) throws {
        XCTAssertTrue(Self.within(seconds: 5) { row.messageFile?.fileSig == sent.signature },
                      "\(what) does not keep the signature", file: file, line: line)
        let kept = try XCTUnwrap(row.messageFile, file: file, line: line)
        XCTAssertEqual(kept.fileSigTs, Int64(sent.timestamp), "\(what): the time", file: file, line: line)
        XCTAssertEqual(kept.fileSha256, sent.fileSha256, "\(what): the hash of the file", file: file, line: line)
        XCTAssertEqual(kept.fileTailSha256, GroupFileVectors.sha256(tail), "\(what): the hash of the tail",
                       file: file, line: line)
        XCTAssertEqual(kept.fileTail, tail.isEmpty ? nil : tail, "\(what): the tail", file: file, line: line)
    }

    /// Our row of the one file of the group of `world`, once the file went whole.
    private func ourRowOnceSent(in world: World) throws -> OCTMessageAbstract {
        XCTAssertTrue(Self.within(seconds: 10) { ((try? self.fileRows(in: world.bed)) ?? []).count == 1 },
                      "the file has no row")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertTrue(Self.within(seconds: 30) { row.messageFile?.fileType == .ready }, "the file did not go")
        return row
    }

    /// The rows of a group the serves send (rule 4): our photo, which went first and is the newest, and ten minutes
    /// before it, a second apart, two texts of ours around the author's film, the author's note, a writer's note nobody
    /// signed, and a file of the member the serves are for.
    private struct ServedRows {
        let world: World
        /// Where the window of a new member's session over them starts.
        let since: UInt64
        let ours: OCTMessageAbstract
        let film: OCTMessageAbstract
        let note: OCTMessageAbstract
        let plain: OCTMessageAbstract
        let mine: OCTMessageAbstract

        /// The name of the file of each row by its id.
        func names() throws -> [Data: String] {
            var names: [Data: String] = [:]
            for row in [ours, film, note, plain, mine] {
                names[try GroupFileLiveSignatureTests.fileId(of: row)] = row.messageFile?.fileName
            }
            return names
        }
    }

    private func servedRows() throws -> ServedRows {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        world.api.sendFile(atPath: try Self.ourFile("photo.jpg", bytes: Self.photo(count: 100_000, seed: 0x71),
                                                    in: world.bed),
                           to: world.bed.chat, moveToUploads: false, successBlock: nil, failureBlock: nil)
        let ours = try ourRowOnceSent(in: world)
        XCTAssertTrue(Self.within(seconds: 10) { ours.messageFile?.fileSig != nil }, "our photo keeps no signature")

        let base = (Date().timeIntervalSince1970 - 600).rounded(.down)
        try ourText("Before the film", id: 0x0A1B_2801, at: base + 1, in: world.bed)
        let film = try memberRow("film.mp4", tag: 0x71, size: 900_000, tail: GroupFileVectors.videoTail, at: base + 2,
                                 signer: authorSigner, in: world.bed)
        try ourText("After the film", id: 0x0A1B_2802, at: base + 3, in: world.bed)
        let note = try memberRow("note.txt", tag: 0x72, size: 3_000, onDevice: true, at: base + 4, signer: authorSigner,
                                 in: world.bed)
        let plain = try memberRow("plain.txt", tag: 0x73, size: 2_000, onDevice: true, at: base + 5,
                                  author: Self.writerKey, peer: Self.writerPeer, peerName: "Writer", in: world.bed)
        let mine = try memberRow("mine.pdf", tag: 0x74, size: Self.chunked, at: base + 6, author: Self.otherKey,
                                 peer: Self.otherPeer, peerName: "Other", in: world.bed)
        return ServedRows(world: world, since: UInt64(base) - 60, ours: ours, film: film, note: note, plain: plain,
                          mine: mine)
    }

    /// The row of a member's file that came whole at `date`, which its offer said was sent five seconds before: of
    /// `size` bytes, on the device since its row came when `onDevice`; with what the 02 52 `signer` made over what its
    /// offer said keeps on it (rule 3), when it is given; ending by auto-delete at `endsAtMs`, when it is not 0.
    private func memberRow(_ name: String, tag: UInt8, size: Int, onDevice: Bool = false, tail: Data = Data(),
                           at date: TimeInterval, author: String = GroupFileLiveSignatureTests.authorKey,
                           peer: UInt32 = GroupFileLiveSignatureTests.authorPeer, peerName: String = "Author",
                           signer: Curve25519.Signing.PrivateKey? = nil, endsAtMs: Int64 = 0,
                           in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let shared = Self.file(tag, name: name, count: size, tail: tail)
        let created = UInt64(date) - 5
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileType = .ready
        file.fileName = name
        file.fileSize = Int64(size)
        file.groupMsgIdHashHex = shared.idHex
        file.groupSenderPubkey = author
        file.groupPeerName = peerName
        if onDevice {
            let path = try Self.ourFile(name, bytes: shared.bytes, in: bed)
            try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSince1970: date)],
                                                  ofItemAtPath: path)
            file.internalSetFilePath(path)
        }
        if let signer = signer {
            let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
            let authorKey = Data(Self.hexBytes(author))
            let sha = GroupFileVectors.sha256(shared.bytes)
            let preimage = try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: groupId, authorKey: authorKey,
                                                                        fileId: shared.fileId, timestamp: created,
                                                                        size: UInt64(size), fileSha256: sha,
                                                                        name: Data(name.utf8), tail: tail))
            file.fileSigTs = Int64(created)
            file.fileSha256 = sha
            file.fileSig = try signer.signature(for: preimage)
            file.fileTailSha256 = GroupFileVectors.sha256(tail)
            file.fileTail = tail.isEmpty ? nil : tail
        }
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.groupSenderPeerId = Int32(peer)
        message.dateInterval = date
        message.sortTimestamp = date
        message.tssent = TimeInterval(created)
        message.autoDeleteExpires = endsAtMs
        message.messageFile = file
        bed.realmManager.add(message)
        return message
    }

    /// A text of ours in the bed's group, sent at `date`.
    private func ourText(_ words: String, id: Int32, at date: TimeInterval, in bed: GroupTestBed) throws {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = id
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageText = text
        bed.realmManager.add(message)
    }

    /// Whether a member that knows `key` takes the signature of `record` in the bed's group (rule 5).
    private func verifies(_ record: OCTGroupFileRecordPacket, with key: Curve25519.Signing.PublicKey,
                          in bed: GroupTestBed) throws -> Bool {
        let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
        guard let sha = record.fileSha256, let signature = record.signature,
              let preimage = OCTGroupFileSignature.preimage(groupId: groupId, authorKey: record.authorKey,
                                                            fileId: record.fileId, timestamp: record.timestamp,
                                                            size: record.size, fileSha256: sha, name: record.name,
                                                            tailSha256: record.tailSha256) else {
            return false
        }
        return key.isValidSignature(signature, for: preimage)
    }

    /// Waits until the checks of the bytes of the files that kept a signature so far have run: they run one at a time,
    /// in the order they came, and a file in chunks whose bytes are not the signed ones, checked after them, loses its
    /// signature last.
    private func waitForTheChecks(in world: World, tag: UInt8) throws {
        let shared = Self.file(tag, name: "last.bin", count: Self.chunked)
        let other = SharedFile(fileId: shared.fileId, name: shared.name, bytes: Data(shared.bytes.reversed()),
                               tail: shared.tail)
        let created = Self.recently()
        let packets = Self.packets(of: other, created: created)
        deliver(packets[0], from: Self.authorPeer, in: world)
        deliver(try signaturePacket(of: shared, created: created, signer: authorSigner, in: world.bed), from: Self.authorPeer,
                in: world)
        XCTAssertTrue(Self.within(seconds: 10) { self.rowOf(shared, in: world)?.messageFile?.fileSig != nil },
                      "the last file did not keep its 02 52")
        for chunk in packets.dropFirst() {
            deliver(chunk, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 20) {
            let file = self.rowOf(shared, in: world)?.messageFile
            return file?.fileType == .ready && file?.fileSig == nil
        }, "the checks of the bytes did not run")
    }

    /// The 02 52 of `shared` by `author`, signed by `signer` over the pre-image of rule 1 in the bed's group at `created`
    /// with what its BEGIN or its 01 11 says, the hash `hash` in place of the hash of its bytes; saying `said` in place of
    /// the time it signed.
    private func signaturePacket(of shared: SharedFile, created: UInt32, signer: Curve25519.Signing.PrivateKey,
                                 in bed: GroupTestBed, author: String = GroupFileLiveSignatureTests.authorKey,
                                 hash: Data? = nil, said: UInt64? = nil) throws -> Data {
        let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
        let sha = hash ?? GroupFileVectors.sha256(shared.bytes)
        let preimage = try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: groupId, authorKey: Data(Self.hexBytes(author)),
                                                                    fileId: shared.fileId, timestamp: UInt64(created),
                                                                    size: UInt64(shared.bytes.count), fileSha256: sha,
                                                                    name: Data(shared.name.utf8), tail: shared.tail))
        return try XCTUnwrap(OCTGroupFileSignature.packet(fileId: shared.fileId, timestamp: said ?? UInt64(created),
                                                          fileSha256: sha, signature: try signer.signature(for: preimage)))
    }

    /// A packet of `peer` to the group, as toxcore hands it to the submanager.
    private func deliver(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// A packet of `peer` to us alone, as toxcore hands it to the submanager.
    private func serve(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// The rows of files of the group of `bed`, or of `chat` in its profile, of the app's copy of the class
    /// (OwnCaptionOrderTests says why).
    private func fileRows(in bed: GroupTestBed, chat: OCTChat? = nil) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil",
                                    (chat ?? bed.chat).uniqueIdentifier)
        let files = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
        return (0 ..< files.count).map { unsafeBitCast(files.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The row of `shared` in the group of `world`; nil for none.
    private func rowOf(_ shared: SharedFile, in world: World) -> OCTMessageAbstract? {
        let rows = (try? fileRows(in: world.bed)) ?? []
        return rows.first { $0.messageFile?.groupMsgIdHashHex?.uppercased() == shared.idHex }
    }

    /// A member's file of `count` bytes whose id starts with `tag`.
    private static func file(_ tag: UInt8, name: String, count: Int, tail: Data = Data()) -> SharedFile {
        var id: [UInt8] = [tag]
        id += (1 ... 31).map { UInt8(truncatingIfNeeded: $0 * 7 + Int(tag)) }
        let bytes = Data((0 ..< count).map { UInt8(truncatingIfNeeded: ($0 * 31 + Int(tag)) % 251) })
        return SharedFile(fileId: Data(id), name: name, bytes: bytes, tail: tail)
    }

    /// The packets the author's peer sends of `shared` (OCTNgcGroupFileTransfer): its BEGIN (01 12), which says `created`,
    /// with its tail after its first 315 bytes, then its chunks (01 13), each with the id of the file.
    private static func packets(of shared: SharedFile, created: UInt32) -> [Data] {
        let count = (shared.bytes.count + chunkPayload - 1) / chunkPayload
        var begin = head(0x12, of: shared, created: created)
        begin.append(Data(GroupFileVectors.bigEndian(UInt64(shared.bytes.count))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(chunkPayload))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(count))))
        begin.append(shared.tail)
        var packets = [begin]
        for index in 0 ..< count {
            let part = shared.bytes.subdata(in: index * chunkPayload ..< min(shared.bytes.count, (index + 1) * chunkPayload))
            var chunk = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x13])
            chunk.append(shared.fileId)
            chunk.append(Data(GroupFileVectors.bigEndian(UInt32(index))))
            chunk.append(Data(GroupFileVectors.bigEndian(UInt32(part.count))))
            chunk.append(part)
            packets.append(chunk)
        }
        return packets
    }

    /// The file `shared` in one packet (01 11), which says `created`.
    private static func single(of shared: SharedFile, created: UInt32) -> Data {
        var packet = head(0x11, of: shared, created: created)
        packet.append(shared.bytes)
        return packet
    }

    /// The first 299 bytes of a 01 11 or a BEGIN of `shared`: magic, version 1, `type`, the id, `created` and the name.
    private static func head(_ type: UInt8, of shared: SharedFile, created: UInt32) -> Data {
        var head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type])
        head.append(shared.fileId)
        head.append(Data(GroupFileVectors.bigEndian(created)))
        var name = Data(shared.name.utf8.prefix(254))
        name.append(Data(count: 255 - name.count))
        head.append(name)
        return head
    }

    /// The author's REQUEST of the file `fileId` (01 14, or 02 14 of a file of v2 with `version` 2): of the whole file
    /// with no chunk, else of `chunks`.
    private static func request(of fileId: Data, chunks: [UInt32], version: UInt8 = 0x01) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, version, 0x14])
        packet.append(fileId)
        packet.append(Data(GroupFileVectors.bigEndian(UInt32(chunks.count))))
        for chunk in chunks {
            packet.append(Data(GroupFileVectors.bigEndian(chunk)))
        }
        return packet
    }

    /// A time half a minute ago, in whole seconds, as a BEGIN says it.
    private static func recently() -> UInt32 {
        return UInt32(Date().timeIntervalSince1970) - 30
    }

    /// A file of ours with `bytes`, in the bed's folder.
    private static func ourFile(_ name: String, bytes: Data, in bed: GroupTestBed) throws -> String {
        let url = bed.directory.appendingPathComponent(name)
        try bytes.write(to: url)
        return url.path
    }

    private static func bytes(_ count: Int, seed: UInt8) -> Data {
        return Data((0 ..< count).map { UInt8(truncatingIfNeeded: $0 * 13 + Int(seed)) })
    }

    /// A photo of `count` bytes: a small JPEG, which the tail of its BEGIN is made from, then bytes after its end, which a
    /// reader of the picture passes over.
    private static func photo(count: Int, seed: UInt8) -> Data {
        let size = CGSize(width: 64, height: 48)
        var jpeg = UIGraphicsImageRenderer(size: size).jpegData(withCompressionQuality: 0.9) { context in
            UIColor(red: CGFloat(seed) / 255, green: 0.5, blue: 0.3, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        jpeg.append(bytes(max(0, count - jpeg.count), seed: seed))
        return jpeg
    }

    /// The 32 bytes of the id of the file of `row`.
    private static func fileId(of row: OCTMessageAbstract) throws -> Data {
        let hex = try XCTUnwrap(row.messageFile?.groupMsgIdHashHex, "the file has no id")
        XCTAssertEqual(hex.count, 64, "the id of the file is not of 32 bytes")
        return Data(hexBytes(hex))
    }

    /// The id of the file of `row` as the row keeps it, in hex (29.12.2026).
    private static func idHex(of row: OCTMessageAbstract) throws -> String {
        return try XCTUnwrap(row.messageFile?.groupMsgIdHashHex, "the file has no id")
    }

    /// The time of `row` in ms, as the groups submanager reads it (29.12.2026).
    private static func ms(of row: OCTMessageAbstract) -> Int64 {
        return Int64((row.dateInterval * 1_000).rounded())
    }

    /// The version and the id of each packet, as "01 12".
    private static func kinds(_ packets: [Data]) -> [String] {
        return packets.map { packet in
            let bytes = [UInt8](packet)
            return bytes.count >= 8 ? String(format: "%02X %02X", bytes[6], bytes[7]) : "?"
        }
    }

    /// What a packet of a serve is, as "01 02" and which of `texts` it carries, or "01 03" or "02 53" and the name of
    /// its file by the ids of `names`; nil for any other packet.
    private static func said(_ packet: Data, texts: [String], names: [Data: String]) -> String? {
        let bytes = [UInt8](packet)
        guard bytes.count >= 40, Array(bytes[0 ..< 6]) == [0x66, 0x77, 0x88, 0x11, 0x34, 0x35] else {
            return nil
        }
        let kind = String(format: "%02X %02X", bytes[6], bytes[7])
        switch kind {
        case "01 02":
            return "01 02 " + (texts.first { packet.range(of: Data($0.utf8)) != nil } ?? "of another text")
        case "01 03", "02 53":
            return kind + " " + (names[Data(bytes[8 ..< 40])] ?? "of another file")
        default:
            return nil
        }
    }

    private static func within(seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() {
            if Date() >= deadline {
                return false
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.01))
        }
        return true
    }

    /// `body` under the lock of `object`, as objcTox's @synchronized takes it (29.12.2026).
    private static func synchronized<T>(_ object: AnyObject, _ body: () -> T) -> T {
        objc_sync_enter(object)
        defer {
            objc_sync_exit(object)
        }
        return body()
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

/// Stands in for OCTTox: the members (MembersTox), a group that is connected, and every custom packet handed to toxcore,
/// to the group or to one member alone, kept in order with its bytes; while a test asks, the texts handed to it for the
/// group too (takesTexts). Sent from the transfer's queues: locked.
private final class LiveFileTox: NSObject {
    let members: MembersTox
    private let lock = NSLock()
    private var sentToGroup: [Data] = []
    private var sentToMembers: [(peer: UInt32, data: Data)] = []
    private var onSent: ((Data) -> Bool)?
    private var notSynced = false
    private var takingTexts = false
    private let taker = LiveTextTaker()
    /// The bed's Tox, which names the group (GRP-28, rule 7).
    weak var real: OCTTox?

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        if aSelector == LiveTextTaker.sendsText && takesTexts {
            return taker
        }
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    /// The packets of the file `fileId` that went to the group, in order.
    func toGroup(ofFile fileId: Data) -> [Data] {
        lock.lock()
        defer { lock.unlock() }
        return sentToGroup.filter { Self.packet($0, isOfFile: fileId) }
    }

    /// The packets of the file `fileId` that went to the member `peer` alone, in order.
    func toMember(_ peer: UInt32, ofFile fileId: Data) -> [Data] {
        lock.lock()
        defer { lock.unlock() }
        return sentToMembers.filter { $0.peer == peer && Self.packet($0.data, isOfFile: fileId) }.map { $0.data }
    }

    /// The packets of the file `fileId` that went to any member alone.
    func toMembers(ofFile fileId: Data) -> [Data] {
        lock.lock()
        defer { lock.unlock() }
        return sentToMembers.filter { Self.packet($0.data, isOfFile: fileId) }.map { $0.data }
    }

    /// Every packet that went to the member `peer` alone, in order.
    func packets(to peer: UInt32) -> [Data] {
        lock.lock()
        defer { lock.unlock() }
        return sentToMembers.filter { $0.peer == peer }.map { $0.data }
    }

    /// Run on the queue that sends, right after each packet to a member alone is kept, until it returns true: what a
    /// test does as the packets of a serve go.
    var whenSent: ((Data) -> Bool)? {
        get {
            lock.lock()
            defer { lock.unlock() }
            return onSent
        }
        set {
            lock.lock()
            onSent = newValue
            lock.unlock()
        }
    }

    /// While true, the group has not synced its shared state, as right after a join: toxcore gives it no name, so its
    /// privacy reads as no privacy (groupSyncedOnTox). Otherwise the bed's Tox names it.
    var unsynced: Bool {
        get {
            lock.lock()
            defer { lock.unlock() }
            return notSynced
        }
        set {
            lock.lock()
            notSynced = newValue
            lock.unlock()
        }
    }

    /// While true, the texts handed to toxcore for the group are kept here (texts) and go no further, each taken with
    /// an id of its own (GRP-28, rule 7, 29.12.2026). Otherwise they go to the bed's Tox, as before.
    var takesTexts: Bool {
        get {
            lock.lock()
            defer { lock.unlock() }
            return takingTexts
        }
        set {
            lock.lock()
            takingTexts = newValue
            lock.unlock()
        }
    }

    /// The texts kept while takesTexts, in order.
    var texts: [String] {
        return taker.texts
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        if unsynced {
            return ""
        }
        guard let real = real else {
            return nil
        }
        return try? real.groupName(forGroupNumber: groupNumber)
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        lock.lock()
        sentToGroup.append(data)
        lock.unlock()
        return true
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        lock.lock()
        sentToMembers.append((peer: peerId, data: data))
        let then = onSent
        lock.unlock()
        if let then = then, then(data) {
            whenSent = nil
        }
        return true
    }

    /// Whether `data` is a packet of Khandaq that names the file `fileId` at 8, as each packet of a file and its 02 52 do.
    private static func packet(_ data: Data, isOfFile fileId: Data) -> Bool {
        let bytes = [UInt8](data)
        return bytes.count >= 40 && Array(bytes[0 ..< 6]) == [0x66, 0x77, 0x88, 0x11, 0x34, 0x35]
            && Data(bytes[8 ..< 40]) == fileId
    }
}

/// A manager of the test's own for what the background reads (BackgroundActivity): the rows of a profile and a groups
/// submanager over it (GRP-28, rule 7, 29.12.2026). Nothing else of it is asked.
private final class LivePowerManager: NSObject, OCTManager {
    let bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    let calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    let chats: OCTSubmanagerChats
    let files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    let friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    let groups: OCTSubmanagerGroups
    let objects: OCTSubmanagerObjects
    let user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(realm: RLMRealm, groups: OCTSubmanagerGroups) {
        chats = OCTSubmanagerChatsMock(realm: realm)
        objects = OCTSubmanagerObjectsMock(realm: realm)
        self.groups = groups
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {
    }

    func holdToxcorePace() {
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, and a folder of the test's own for the files of the group (OCTFileStorageProtocol).
private final class LiveFileSource: NSObject {
    private let tox: LiveFileTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: LiveFileTox, realmManager: OCTRealmManager, folder: String) {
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

/// The clock and the sleeps of the pace of the file transfer of a world, as a test runs them (heldPace(in:)): the clock
/// stands still but for the sleeps. Held, a sleep waits until open(), 20 s at most, so a send goes as far as the credit
/// of its pace takes it, then sleeps there; open, a sleep takes a tenth of its time, then moves the clock.
private final class LivePace {
    private let clock = GroupFileStopValue<UInt64>(1_000_000)
    private let opened = GroupFileStopValue(false)
    private let gate = DispatchSemaphore(value: 0)
    /// Whether a send slept in the pace while it was held.
    let sleeping = GroupFileStopValue(false)

    func drive(_ transfer: OCTNgcGroupFileTransfer) {
        let clock = self.clock
        let opened = self.opened
        let gate = self.gate
        let sleeping = self.sleeping
        transfer.nowMsBlock = { clock.value }
        transfer.sleepMsBlock = { ms in
            if opened.value {
                Thread.sleep(forTimeInterval: Double(min(ms, 1_000)) / 10_000)
            } else {
                sleeping.value = true
                _ = gate.wait(timeout: .now() + 20)
            }
            clock.value += ms
        }
    }

    func open() {
        opened.value = true
        for _ in 0 ..< 4 {
            gate.signal()
        }
    }
}

/// Takes the texts handed to toxcore for the group while a test asks (LiveFileTox.takesTexts), each with an id of its
/// own, and sends none of them (GRP-28, rule 7, 29.12.2026). Any queue: locked.
private final class LiveTextTaker: NSObject {
    static let sendsText = NSSelectorFromString("groupSendMessage:type:groupNumber:messageId:error:")
    private let lock = NSLock()
    private var taken: [String] = []

    /// The texts taken, in order.
    var texts: [String] {
        lock.lock()
        defer { lock.unlock() }
        return taken
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        lock.lock()
        taken.append(message)
        let id = 0x0E50_0000 + UInt32(taken.count)
        lock.unlock()
        messageId?.pointee = id
        return true
    }
}

/// The wakes of the away contacts of a group that the groups submanager asks for (-wakeAwayContactsInGroupNumber:kind:
/// body:extraFields:mentionedKeys:eventKeyBlock:), each by its kind with what the filter it runs under
/// (groupWakeAdmits) says of each of `keys`, nil for a wake under none: the method of the app's class answers the test
/// until remove(), and nobody is woken (GRP-28, rule 7, 29.12.2026). Locked.
private final class LiveWakeSpy {
    private let keys: [String]
    private let method: Method
    private let original: IMP
    private let lock = NSLock()
    private var heard: [(kind: String, admits: [String: Bool]?)] = []

    init(keys: [String]) throws {
        self.keys = keys
        let cls: AnyClass = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: AnyClass.self)
        method = try XCTUnwrap(class_getInstanceMethod(cls, NSSelectorFromString(
            "wakeAwayContactsInGroupNumber:kind:body:extraFields:mentionedKeys:eventKeyBlock:")), "no wake of a group")
        original = method_getImplementation(method) // before the closure below takes self
        typealias Wake = @convention(block) (AnyObject, UInt32, NSString, NSString?, NSDictionary?, NSArray?,
                                             AnyObject?) -> Void
        let wake: Wake = { [weak self] groups, _, kind, _, _, _, _ in
            self?.hear(String(kind), from: groups)
        }
        _ = method_setImplementation(method, imp_implementationWithBlock(wake))
    }

    /// What the filter of each wake of `kind` said, in order.
    func wakes(of kind: String) -> [[String: Bool]?] {
        lock.lock()
        defer { lock.unlock() }
        return heard.filter { $0.kind == kind }.map { $0.admits }
    }

    func remove() {
        method_setImplementation(method, original)
    }

    private func hear(_ kind: String, from groups: AnyObject) {
        typealias Admits = @convention(block) (NSString) -> ObjCBool
        let name = "groupWakeAdmits"
        var said: [String: Bool]?
        if let object = groups as? NSObject, object.responds(to: NSSelectorFromString(name)),
           let filter = object.value(forKey: name) {
            let admits = unsafeBitCast(filter as AnyObject, to: Admits.self)
            var each: [String: Bool] = [:]
            for key in keys {
                // As the wake has the members: their keys in lower case.
                each[key] = admits(key.lowercased() as NSString).boolValue
            }
            said = each
        }
        lock.lock()
        heard.append((kind: kind, admits: said))
        lock.unlock()
    }
}
