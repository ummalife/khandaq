// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 5): the record of a member's file (02 53) as the
 groups submanager of objcTox takes it, with a profile of the test's own (GroupTestBed) and a stand-in for Tox. A record
 is the row of its file before its bytes: dated by the time it says, the author's when the author's signature proves it
 or the author served it, nobody's else; one whose signature does not verify is dropped, and so is one outside the time
 of the history or of no file of v1. A file whose id is here gets no second row, and a record that proves its author
 names the row nobody named. The bytes of a 01 03 fill the row, a signed row only with the signed bytes; the author's own
 bytes and BEGIN name a row nobody named, a fetch of ours names none. A file in chunks asks for its bytes by itself, four
 rows of a chat at a time. A row that keeps its author's signature asks its sources one at a time, each alone, never the
 whole group (rule 6): the member whose record said it holds the file first, then the author; bytes that are not the
 signed ones go, and the member that sent them is not asked again; with no source in the group the row waits, and a
 source that comes asks again. A record of a new member's session is read and waits for a tap, at most 64 a session,
 and the preview of the session fills its row. The members' signing keys are CryptoKit's, made for one run.
 The row of a signed record keeps its tail and is drawn with it when the run keeps none; one whose record withheld its
 tail keeps the tail of a BEGIN with the signed hash. A record that proves nothing gives its row the hash of the tail it
 says and the tail it brings, the record's word and no proof: the row is drawn only with a tail of that hash, a BEGIN
 with that hash from any member gives it the tail, its author's own BEGIN gives it the tail that BEGIN says (never a
 01 11), and the row is no source of its file, no holder serves it and no record goes of it, after a restart too.
 KHANDAQ (GRP-28, 28.12.2026): in a private group, a record is a row only from the member its long catch-up asked while
 that is open (docs/NETWORK.md rule 74), and only signed and verified.
 */
final class GroupFileRecordClientTests: XCTestCase {
    // Keys in the group, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private static let authorKey = String(repeating: "A17A", count: 16)
    private static let otherKey = String(repeating: "B2B2", count: 16)
    private static let relayKey = String(repeating: "C3C3", count: 16)
    /// An author not in the group, whose signing key this device never learned.
    private static let writerKey = String(repeating: "D4D4", count: 16)
    /// A member blocked here: an observer, as the group's moderators make one (isBlockedGroupPeerWithRole:).
    private static let observerKey = String(repeating: "E5E5", count: 16)
    private static let authorPeer: UInt32 = 9
    private static let otherPeer: UInt32 = 11
    private static let observerPeer: UInt32 = 13
    /// A moderator of the group, whose entries this device takes (docs/GROUP-MODERATION.md rule 14).
    private static let moderatorKey = String(repeating: "F6F6", count: 16)
    private static let moderatorPeer: UInt32 = 15
    /// The member that serves the history.
    private static let relayPeer: UInt32 = 7
    /// The bytes of a chunk of a file of v1 (OCTNgcGroupFileTransfer).
    private static let chunkPayload = 37000 - 48
    /// A file in chunks: two whole chunks and a part.
    private static let chunked = 2 * chunkPayload + 77

    /// The history-signing keys of the author and of another member, made for this run and never written anywhere.
    private let authorSigner = Curve25519.Signing.PrivateKey()
    private let otherSigner = Curve25519.Signing.PrivateKey()

    private var beds: [GroupTestBed] = []
    /// The submanagers, their data sources (which they hold weakly) and the windows of the sessions (held weakly too).
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - A record and its row

    /// A record its author signed, served by another member to us alone, is the author's row of the file before its
    /// bytes: dated by the time the author signed, keeping the signature and what it covers, under the member who relayed
    /// it, verified. A file in chunks the downloads setting takes asks the author alone for its bytes at once.
    func testARecordThatProvesItsAuthorIsTheRowOfTheirFileBeforeItsBytes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let file = Self.file(0x21, name: "photo_20261222_101500.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let packet = try record(of: file, ts: ts, signer: authorSigner, in: world.bed)

        serve(packet, from: Self.relayPeer, in: world)

        let rows = try fileRows(in: world.bed)
        guard rows.count == 1 else {
            return XCTFail("\(rows.count) rows for one record")
        }
        let row = rows[0]
        let made = try XCTUnwrap(row.messageFile)
        XCTAssertEqual(row.dateInterval, TimeInterval(ts), "the row is not dated by the time its author signed")
        XCTAssertTrue(row.groupHistorySync)
        XCTAssertFalse(row.isOutgoing())
        XCTAssertEqual(row.groupRelayerPubkey, Self.relayKey)
        XCTAssertEqual(made.groupMsgIdHashHex?.uppercased(), file.idHex)
        XCTAssertEqual(made.groupSenderPubkey?.uppercased(), Self.authorKey)
        XCTAssertEqual(made.fileName, file.name)
        XCTAssertEqual(made.fileSize, OCTToxFileSize(file.bytes.count))
        XCTAssertEqual(made.fileSigTs, Int64(ts))
        XCTAssertEqual(made.fileSha256, GroupFileVectors.sha256(file.bytes))
        XCTAssertEqual(made.fileSig, OCTGroupFileRecord.read(packet)?.signature)
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail))
        XCTAssertEqual(made.fileTail, file.tail)
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat))
        XCTAssertTrue(world.api.isGroupMessageAttributable(row, in: world.bed.chat))
        XCTAssertEqual(made.fileType, .loading, "the file in chunks did not ask for its bytes")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requestedAlone.contains { $0.id == file.idHex } },
                      "no REQUEST of the file to one member")
        XCTAssertEqual(world.tox.requestedAlone.first { $0.id == file.idHex }?.peer, Self.authorPeer,
                       "the REQUEST went to another member than the author")
        XCTAssertFalse(world.tox.requested.contains(file.idHex), "the REQUEST went to the whole group")
    }

    /// A record nobody proved is a row of nobody: one nobody signed, served by another member, and one signed by an author
    /// whose signing key this device never learned. The author's own serve of a record names the author and verifies
    /// nothing.
    func testARecordNobodyProvedIsARowOfNobody() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let unsigned = Self.file(0x31, name: "unsigned.jpg", count: 4_000)
        let unknown = Self.file(0x32, name: "unknown.jpg", count: 4_000)
        let ownServe = Self.file(0x33, name: "own.jpg", count: 4_000)

        serve(try record(of: unsigned, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        serve(try record(of: unknown, author: Self.writerKey, ts: ts, signer: otherSigner, in: world.bed),
              from: Self.relayPeer, in: world)
        serve(try record(of: ownServe, ts: ts, signer: nil, in: world.bed), from: Self.authorPeer, in: world)

        let byId = try rowsById(in: world.bed)
        let nobodys = try XCTUnwrap(byId[unsigned.idHex], "no row of the record nobody signed")
        let unknowns = try XCTUnwrap(byId[unknown.idHex], "no row of the record of an author never learned")
        let authors = try XCTUnwrap(byId[ownServe.idHex], "no row of the record its author served")
        for (row, what) in [(nobodys, "nobody signed"), (unknowns, "a signing key never learned")] {
            XCTAssertNil(row.messageFile?.fileSig, what)
            XCTAssertNil(row.messageFile?.fileSha256, what)
            XCTAssertFalse(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), what)
            XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat), what)
            XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, what)
        }
        XCTAssertEqual(unknowns.messageFile?.groupSenderPubkey?.uppercased(), Self.writerKey)
        XCTAssertFalse(world.api.isGroupMessageAuthorVerified(authors, in: world.bed.chat))
        XCTAssertTrue(world.api.isGroupMessageAttributable(authors, in: world.bed.chat),
                      "the author's own serve did not name the author")
    }

    /// A record signed by somebody else than its author, whose key this device learned, is dropped, and so is one whose
    /// fields changed after its author signed them: no row. The same record as its author signed it is the author's.
    func testARecordWhoseSignatureDoesNotVerifyIsDropped() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let forged = Self.file(0x41, name: "forged.jpg", count: 4_000)
        let changed = Self.file(0x42, name: "changed.jpg", count: 4_000)

        serve(try record(of: forged, ts: ts, signer: otherSigner, in: world.bed), from: Self.relayPeer, in: world)
        var renamed = try record(of: changed, ts: ts, signer: authorSigner, in: world.bed)
        // The first byte of its name: "khanged.jpg".
        renamed[210] = UInt8(ascii: "k")
        serve(renamed, from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 0, "a record whose signature does not verify made a row")

        serve(try record(of: changed, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "the record as its author signed it made no row")
        XCTAssertEqual(row.messageFile?.groupMsgIdHashHex?.uppercased(), changed.idHex)
        XCTAssertEqual(row.messageFile?.fileName, changed.name)
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat))
    }

    /// A record of a file whose id is here makes no second row: nobody's record again, and one that proves its author but
    /// says another name or size, leave the row as it is. One that proves its author names the row of the file nobody
    /// named, which keeps the signature from then on.
    func testARecordOfAFileHereMakesNoSecondRowAndOneThatProvesItNamesIt() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x51, name: "named.jpg", count: 4_000)

        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.otherPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1, "a second row of a file here")
        let row = try XCTUnwrap(try fileRows(in: world.bed).first)
        XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat))

        let otherName = SharedFile(fileId: file.fileId, name: "other.jpg", bytes: file.bytes, tail: file.tail)
        serve(try record(of: otherName, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed, size: UInt64(file.bytes.count + 1)),
              from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1, "a second row of a file here")
        XCTAssertNil(row.messageFile?.fileSig, "a record of another name or size named the row")
        XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat))

        let proving = try record(of: file, ts: ts, signer: authorSigner, in: world.bed)
        serve(proving, from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1, "a second row of a file here")
        XCTAssertEqual(row.messageFile?.fileSig, OCTGroupFileRecord.read(proving)?.signature,
                       "the record that proves its author did not name the row")
        XCTAssertEqual(row.messageFile?.fileSigTs, Int64(ts))
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat))
        XCTAssertTrue(world.api.isGroupMessageAttributable(row, in: world.bed.chat))
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation)
    }

    // MARK: - Its tail

    /// The row of a record its author signed keeps the record's tail, and is drawn with it when this run keeps no tail
    /// of its file, as after the app starts again, after a change of space or past the 512 tails a run keeps: its kind,
    /// its sides, its length and its poster. Drawing it keeps no tail for the run.
    func testTheRowOfASignedRecordIsDrawnWithItsTailWhenThisRunKeepsNone() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let poster = try Self.poster()
        let videoTail = try XCTUnwrap(OCTBeginTail.write(kind: .video, width: 1920, height: 1080, durationMs: 15_000,
                                                         poster: poster))
        let file = Self.file(0x31, name: "lesson.mp4", count: Self.chunked, tail: videoTail)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let made = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex]?.messageFile)
        XCTAssertEqual(made.fileTail, file.tail)

        let tails = try appTails()
        tails.forgetAll()
        XCTAssertNil(tails.theirs(fileId: file.idHex))
        let tail = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: made, kept: { tails.theirs(fileId: $0) }),
                                 "the row is not drawn with the tail it keeps")
        XCTAssertEqual(tail.kind, .video)
        XCTAssertEqual(tail.width, 1920)
        XCTAssertEqual(tail.height, 1080)
        XCTAssertEqual(tail.durationMs, 15_000)
        XCTAssertEqual(tail.poster, poster)
        XCTAssertNil(tails.theirs(fileId: file.idHex), "drawing the row kept its tail for the run")
    }

    /// The row of a signed record that withheld its tail keeps none and is drawn without one, until a BEGIN of its file
    /// brings the tail with the hash its author signed, whoever sends it and whether or not the file comes: a BEGIN
    /// with another tail gives the row nothing.
    func testARowWhoseRecordWithheldItsTailKeepsTheTailOfABeginWithTheSignedHash() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let file = Self.file(0x32, name: "lesson.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed, withheld: true), from: Self.relayPeer,
              in: world)
        let made = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex]?.messageFile)
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail))
        XCTAssertNil(made.fileTail)
        XCTAssertEqual(made.fileType, .waitingConfirmation)
        let tails = try appTails()
        tails.forgetAll()
        XCTAssertNil(ChatGroupController.tailBeforeBytes(of: made, kept: { tails.theirs(fileId: $0) }),
                     "a tail the record withheld is drawn")

        // A BEGIN of the file from its author, with a tail its author did not sign.
        let other = SharedFile(fileId: file.fileId, name: file.name, bytes: file.bytes,
                               tail: GroupFileVectors.posterTail(kind: 0x02, width: 1280, height: 720, lengthMs: 9_000))
        deliver(Self.packets(of: other)[0], from: Self.authorPeer, in: world)
        settle(0.5)
        XCTAssertNil(made.fileTail, "the row kept a tail its author did not sign")

        // And one with the tail its author signed.
        deliver(Self.packets(of: file)[0], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { made.fileTail == file.tail }, "the row did not keep the signed tail")
        XCTAssertEqual(made.fileType, .waitingConfirmation, "the BEGIN fetched the file")
        tails.forgetAll()
        let tail = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: made, kept: { tails.theirs(fileId: $0) }),
                                 "the row is not drawn with the tail a BEGIN brought")
        XCTAssertEqual(tail.kind, .video)
        XCTAssertEqual(tail.width, 1920)
        XCTAssertEqual(tail.durationMs, 15_000)
    }

    /// KHANDAQ (GRP-28, rule 5): a record that proves nothing gives its row the hash of the tail it says, withheld or
    /// not: the record's word, not a proof, so the row keeps no signature and stays nobody's. The row is drawn only
    /// with a tail of that hash, never with the one the run keeps for its file's id: with none while its record
    /// withheld it, then with the tail of a BEGIN of its file with that hash, whoever sends it. A BEGIN with another
    /// tail changes nothing, before it or after it.
    func testARecordThatProvesNothingGivesItsRowTheHashOfItsTailAndOnlyThatTailIsDrawn() throws {
        let world = try start()
        downloads(false, in: world)
        let file = Self.file(0x5A, name: "clip.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        let other = SharedFile(fileId: file.fileId, name: file.name, bytes: file.bytes,
                               tail: GroupFileVectors.posterTail(kind: 0x02, width: 1280, height: 720, lengthMs: 9_000))
        let runs = try XCTUnwrap(OCTBeginTail.tail(recordFileId: file.fileId, name: Data(file.name.utf8),
                                                   tail: other.tail))
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        // Signed by nobody, its tail withheld, served by a member that is not its author.
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed, withheld: true), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        let made = try XCTUnwrap(row.messageFile)
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail), "the row keeps no hash of its tail")
        XCTAssertNil(made.fileTail)
        XCTAssertNil(made.fileSig)
        XCTAssertNil(made.fileSha256)
        XCTAssertEqual(made.fileSigTs, 0)
        XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat))
        let drawn = { ChatGroupController.tailBeforeBytes(of: made, kept: { _ in runs }) }
        XCTAssertNil(drawn(), "the row is drawn with the tail the run keeps for its file")

        // A BEGIN of its file with another tail, from a member that is not its author.
        deliver(Self.packets(of: other)[0], from: Self.otherPeer, in: world)
        settle(0.5)
        XCTAssertNil(made.fileTail, "the row kept a tail of another hash")
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail), "a BEGIN changed the hash of the row")
        XCTAssertNil(drawn())

        // A BEGIN with the tail of that hash, from that member too: kept with the row, which is drawn with it.
        deliver(Self.packets(of: file)[0], from: Self.otherPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { made.fileTail == file.tail },
                      "the row did not keep the tail of its hash")
        let tail = try XCTUnwrap(drawn(), "the row is not drawn with the tail a BEGIN brought")
        XCTAssertEqual(tail.kind, .video)
        XCTAssertEqual(tail.width, 1920)
        XCTAssertEqual(tail.durationMs, 15_000)

        // Another tail after it changes nothing.
        deliver(Self.packets(of: other)[0], from: Self.otherPeer, in: world)
        settle(0.5)
        XCTAssertEqual(made.fileTail, file.tail, "a BEGIN with another tail changed the row")
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail))
        XCTAssertEqual(drawn()?.width, 1920)
        // Nobody's still, and nothing proves it.
        XCTAssertNil(made.fileSig)
        XCTAssertNil(made.fileSha256)
        XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat))
        XCTAssertEqual(made.fileType, .waitingConfirmation, "a BEGIN fetched the file")
    }

    /// KHANDAQ (GRP-28, rule 5): the tail a record that proves nothing brings stays with its row under the hash it
    /// said: a record signed by nobody, and one signed with a key this device never learned. Each row is drawn with
    /// its tail from the first time, never with the tail the run keeps for its file's id, and after the app starts
    /// again too.
    func testTheTailARecordThatProvesNothingBroughtStaysWithItsRowAfterARestart() throws {
        var world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let photo = Self.file(0x5B, name: "c.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let video = Self.file(0x5C, name: "lesson.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        serve(try record(of: photo, author: Self.writerKey, ts: ts, signer: otherSigner, in: world.bed),
              from: Self.relayPeer, in: world)
        serve(try record(of: video, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let anotherTail = GroupFileVectors.posterTail(kind: 0x02, width: 1280, height: 720, lengthMs: 9_000)
        let runs = try XCTUnwrap(OCTBeginTail.tail(recordFileId: video.fileId, name: Data(video.name.utf8),
                                                   tail: anotherTail))

        for run in 0 ..< 2 {
            if run == 1 {
                // The app starts again: a new submanager over the profile, and no tail of the run before.
                world = try restart(world)
            }
            let byId = try rowsById(in: world.bed)
            let photoRow = try XCTUnwrap(byId[photo.idHex]?.messageFile, "no row of the record of a key never learned")
            let videoRow = try XCTUnwrap(byId[video.idHex]?.messageFile, "no row of the record nobody signed")
            for (made, file) in [(photoRow, photo), (videoRow, video)] {
                XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail), file.name)
                XCTAssertEqual(made.fileTail, file.tail, file.name)
                XCTAssertNil(made.fileSig, file.name)
            }
            let photoTail = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: photoRow, kept: { _ in runs }),
                                          "the photo is not drawn with the tail its record brought")
            XCTAssertEqual(photoTail.kind, .photo)
            XCTAssertEqual(photoTail.width, 1200)
            let videoTail = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: videoRow, kept: { _ in runs }),
                                          "the video is not drawn with the tail its record brought")
            XCTAssertEqual(videoTail.width, 1920)
            XCTAssertEqual(videoTail.durationMs, 15_000)
        }
    }

    /// KHANDAQ (GRP-28, rule 5): its author's own BEGIN names the row nobody named with the tail it says, as with the
    /// name and the size it says: the row keeps the hash of that tail, no longer the one the record of another member
    /// said, keeps the tail and is drawn with it, and a BEGIN with the record's tail from another member changes it no
    /// more. The row keeps no signature still. Its author's BEGIN of no tail leaves it the hash of none and no tail to
    /// draw; its author's 01 11 names it and leaves it the hash and the tail its record said.
    func testItsAuthorsOwnBeginGivesTheRowNobodyNamedTheTailItSaysOverTheOneItsRecordSaid() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x6A, name: "clip.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        let made = try XCTUnwrap(row.messageFile)
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(file.tail), "the row keeps no hash of its tail")
        XCTAssertEqual(made.fileTail, file.tail)
        let tails = try appTails()

        // Its author's BEGIN, with a tail of its own.
        let own = SharedFile(fileId: file.fileId, name: file.name, bytes: file.bytes,
                             tail: GroupFileVectors.posterTail(kind: 0x02, width: 640, height: 360, lengthMs: 15_000))
        deliver(Self.packets(of: own)[0], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(row, in: world.bed.chat) },
                      "the author's own BEGIN did not name the row")
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(own.tail), "the row keeps the hash its record said")
        XCTAssertEqual(made.fileTail, own.tail)
        XCTAssertNil(made.fileSig)
        XCTAssertEqual(made.fileType, .waitingConfirmation)
        tails.forgetAll()
        let drawn = try XCTUnwrap(ChatGroupController.tailBeforeBytes(of: made, kept: { tails.theirs(fileId: $0) }),
                                  "the row is not drawn with its author's tail")
        XCTAssertEqual(drawn.width, 640)
        XCTAssertEqual(drawn.height, 360)

        // The tail its record said, from another member, changes it no more.
        deliver(Self.packets(of: file)[0], from: Self.otherPeer, in: world)
        settle(0.5)
        XCTAssertEqual(made.fileTailSha256, GroupFileVectors.sha256(own.tail))
        XCTAssertEqual(made.fileTail, own.tail, "a BEGIN with the tail its record said changed the row")

        // Its author's BEGIN of no tail: the row keeps the hash of none, and is drawn with none.
        let plain = Self.file(0x6B, name: "talk.mp4", count: Self.chunked, tail: GroupFileVectors.videoTail)
        serve(try record(of: plain, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let plainRow = try XCTUnwrap(try rowsById(in: world.bed)[plain.idHex], "no row of the second record")
        let noTail = SharedFile(fileId: plain.fileId, name: plain.name, bytes: plain.bytes, tail: Data())
        deliver(Self.packets(of: noTail)[0], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(plainRow, in: world.bed.chat) },
                      "the author's own BEGIN did not name the second row")
        let plainFile = try XCTUnwrap(plainRow.messageFile)
        XCTAssertEqual(plainFile.fileTailSha256, GroupFileVectors.sha256(Data()),
                       "the row keeps the hash its record said")
        XCTAssertNil(plainFile.fileTail)
        XCTAssertNil(ChatGroupController.tailBeforeBytes(of: plainFile, kept: { tails.theirs(fileId: $0) }))

        // Its author's 01 11 names the row of a file of one packet, and leaves it what its record said of its tail.
        let small = Self.file(0x6C, name: "c.jpg", count: 900, tail: GroupFileVectors.photoTail)
        serve(try record(of: small, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let smallRow = try XCTUnwrap(try rowsById(in: world.bed)[small.idHex], "no row of the third record")
        XCTAssertEqual(smallRow.messageFile?.fileType, .waitingConfirmation)
        deliver(Self.single(of: small), from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(smallRow, in: world.bed.chat) },
                      "the author's own 01 11 did not name the third row")
        XCTAssertEqual(smallRow.messageFile?.fileTailSha256, GroupFileVectors.sha256(small.tail),
                       "a 01 11 gave the row the hash of another tail")
        XCTAssertEqual(smallRow.messageFile?.fileTail, small.tail)
    }

    /// KHANDAQ (GRP-28, rules 4, 6 and 7): the hash and the tail a row whose record proves nothing keeps serve its
    /// drawing alone. Such a row is no source of its file, no holder serves it and no record goes of it, though its
    /// record said that its sender holds the file and the file is here whole, and after the app starts again too.
    func testARowWhoseRecordProvesNothingIsNoSourceNorServedNorRecordedWhateverTailItKeeps() throws {
        var world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x7A, name: "c.jpg", count: 900, tail: GroupFileVectors.photoTail)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed, holds: true), from: Self.relayPeer, in: world)
        serve(Self.historyFilePacket(of: file, at: UInt32(ts), data: file.bytes), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .ready, "the file is not here whole")
        XCTAssertEqual(row.messageFile?.fileTailSha256, GroupFileVectors.sha256(file.tail), "the row keeps no hash")
        XCTAssertEqual(row.messageFile?.fileTail, file.tail)
        XCTAssertNil(row.messageFile?.fileSig)
        settle(0.5)
        XCTAssertTrue(world.tox.requestedOfHolders.isEmpty, "the member whose record said it holds the file was asked")
        XCTAssertTrue(world.tox.requestedAlone.isEmpty, "a member was asked alone for the file")

        for run in 0 ..< 2 {
            if run == 1 {
                // The app starts again: a new submanager over the profile, and no tail of the run before.
                world = try restart(world)
            }
            let seen = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex])
            XCTAssertFalse(try isSourced(seen, in: world), "a row whose record proved nothing is a source of its file")
            let nowMs = UInt64(Date().timeIntervalSince1970 * 1000)
            let held = try XCTUnwrap(holderFile(of: file, at: nowMs, in: world), "no file of the row for a holder")
            XCTAssertTrue(held.whole, "the file is not here whole for a holder")
            XCTAssertFalse(held.signature, "the tail the row keeps reads as its author's signature")
            XCTAssertNil(held.tail, "a holder would send the tail the row keeps")
            if run == 0 {
                let holder = unsafeBitCast(try XCTUnwrap(world.groups.value(forKey: "holderServe") as AnyObject?,
                                                         "no holder of the files of the group"),
                                           to: OCTGroupFileHolderServe.self)
                XCTAssertFalse(holder.holds(file: held, groupNumber: world.bed.group, nowMs: nowMs),
                               "a holder serves the file of the row")
            }
            XCTAssertNil(try recordFile(of: seen, in: world), "a record goes of a row of the history")
        }
    }

    // MARK: - Its bytes

    /// The bytes of a 01 03 fill the row of the record of their file, which waits for them. A row whose record its author
    /// signed takes only bytes of the signed size and hash: other bytes of its id make no row and fill nothing. The
    /// signed ones fill it, and it keeps its signature.
    func testA0103FillsTheRowOfASignedRecordOnlyWithTheSignedBytes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x61, name: "plan.pdf", count: 600)
        let packet = try record(of: file, ts: ts, signer: authorSigner, in: world.bed)
        serve(packet, from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a file of one packet does not wait for its 01 03")

        let foreign = Data(file.bytes.reversed())
        serve(Self.historyFilePacket(of: file, at: UInt32(ts), data: foreign), from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1, "other bytes of the id made a row")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "bytes that are not the signed ones filled the row")

        serve(Self.historyFilePacket(of: file, at: UInt32(ts), data: file.bytes), from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1)
        XCTAssertEqual(row.messageFile?.fileType, .ready, "the signed bytes did not fill the row")
        let path = try XCTUnwrap(row.messageFile?.filePath(), "the row names no file")
        XCTAssertEqual(FileManager.default.contents(atPath: path), file.bytes)
        XCTAssertEqual(row.messageFile?.fileSig, OCTGroupFileRecord.read(packet)?.signature)
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat))
    }

    /// The bytes of a 01 03 another member serves fill the row of a record nobody proved and leave it nobody's; the
    /// author's own 01 03 fills it and names the author.
    func testTheAuthorsOwnCopyNamesTheRowOfARecordNobodyProved() throws {
        let world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let relayed = Self.file(0x71, name: "relayed.pdf", count: 900)
        let own = Self.file(0x72, name: "own.pdf", count: 900)
        for file in [relayed, own] {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }

        serve(Self.historyFilePacket(of: relayed, at: UInt32(ts), data: relayed.bytes), from: Self.relayPeer, in: world)
        serve(Self.historyFilePacket(of: own, at: UInt32(ts), data: own.bytes), from: Self.authorPeer, in: world)

        XCTAssertEqual(try fileRows(in: world.bed).count, 2, "a 01 03 made a row of its own")
        let byId = try rowsById(in: world.bed)
        let relayedRow = try XCTUnwrap(byId[relayed.idHex])
        let ownRow = try XCTUnwrap(byId[own.idHex])
        XCTAssertEqual(relayedRow.messageFile?.fileType, .ready)
        XCTAssertEqual(ownRow.messageFile?.fileType, .ready)
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(ownRow.messageFile?.filePath())), own.bytes)
        XCTAssertFalse(world.api.isGroupMessageAttributable(relayedRow, in: world.bed.chat),
                       "the bytes another member served named the author")
        XCTAssertTrue(world.api.isGroupMessageAttributable(ownRow, in: world.bed.chat),
                      "the author's own bytes did not name the author")
        XCTAssertFalse(world.api.isGroupMessageAuthorVerified(ownRow, in: world.bed.chat))
    }

    /// The row of a record nobody proved that a tap fetches stays nobody's while its bytes do not come: the transfer a
    /// fetch opens is no one's. The author's peer answers with its BEGIN and its chunks, and the row is the author's once
    /// they are here. The author's BEGIN alone names the row of a record that waits for a tap.
    func testTheAuthorsOwnBeginNamesTheRowOfARecordNobodyProved() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let fetched = Self.file(0x81, name: "fetched.jpg", count: Self.chunked)
        let waiting = Self.file(0x82, name: "waiting.jpg", count: Self.chunked)
        for file in [fetched, waiting] {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }
        let byId = try rowsById(in: world.bed)
        let row = try XCTUnwrap(byId[fetched.idHex])
        let waits = try XCTUnwrap(byId[waiting.idHex])
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation)

        // The tap: our REQUEST, and the transfer of no peer it opens.
        try world.api.fetchGroupFile(forMessage: row)
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.contains(fetched.idHex) }, "the tap asked for nothing")
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        XCTAssertFalse(world.api.isGroupMessageAttributable(row, in: world.bed.chat), "our own fetch named the author")

        // The author's peer answers.
        for packet in Self.packets(of: fetched) {
            deliver(packet, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { row.messageFile?.fileType == .ready }, "the file did not come")
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(row.messageFile?.filePath())), fetched.bytes)
        XCTAssertTrue(world.api.isGroupMessageAttributable(row, in: world.bed.chat),
                      "the bytes from the author's peer did not name the author")

        // The author's BEGIN of the other file, which waits for a tap.
        deliver(Self.packets(of: waiting)[0], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(waits, in: world.bed.chat) },
                      "the author's own BEGIN did not name the row")
        XCTAssertEqual(waits.messageFile?.fileType, .waitingConfirmation)
        XCTAssertEqual(try fileRows(in: world.bed).count, 2)
    }

    /// A file in chunks whose record its author signed asks the author for its bytes by itself, comes from the author's
    /// peer, and is its row's file with the signature. Bytes of another hash go, as on Android (rule 6): the row keeps
    /// the signature and no file, the author is not asked for them again, and with no other source in the group the
    /// file stops. A member whose record then says it holds the file is asked alone for it (02 54), and its bytes, the
    /// signed ones, are the row's file.
    func testBytesOfAFileInChunksThatAreNotTheSignedOnesGoAndTheirSourceIsNotAskedAgain() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let good = Self.file(0x91, name: "good.jpg", count: Self.chunked)
        let wronged = Self.file(0x92, name: "wronged.jpg", count: Self.chunked)
        let packet = try record(of: wronged, ts: ts, signer: authorSigner, in: world.bed)
        serve(try record(of: good, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        serve(packet, from: Self.relayPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) {
            Set(world.tox.requestedAlone.filter { $0.peer == Self.authorPeer }.map { $0.id })
                .isSuperset(of: [good.idHex, wronged.idHex])
        }, "the files did not ask the author for their bytes")
        let byId = try rowsById(in: world.bed)
        let goodRow = try XCTUnwrap(byId[good.idHex])
        let wrongedRow = try XCTUnwrap(byId[wronged.idHex])
        let signature = try XCTUnwrap(OCTGroupFileRecord.read(packet)?.signature)
        // A file with no source left stops after 25 rounds without a chunk: 5 s.
        _ = try quickRounds(in: world)

        let twisted = SharedFile(fileId: wronged.fileId, name: wronged.name, bytes: Data(wronged.bytes.reversed()),
                                 tail: wronged.tail)
        for packet in Self.packets(of: good) + Self.packets(of: twisted) {
            deliver(packet, from: Self.authorPeer, in: world)
        }
        let askedOfTheAuthor = world.tox.requestedAlone.filter { $0.id == wronged.idHex }.count
        XCTAssertTrue(Self.within(seconds: 15) { goodRow.messageFile?.fileType == .ready }, "the signed bytes did not come")
        XCTAssertTrue(Self.within(seconds: 20) { wrongedRow.messageFile?.fileType == .canceled },
                      "a file whose bytes were not the signed ones and that has no other source did not stop")
        XCTAssertEqual(wrongedRow.messageFile?.fileSig, signature,
                       "bytes that are not the signed ones dropped the signature")
        XCTAssertEqual(wrongedRow.messageFile?.fileSha256, GroupFileVectors.sha256(wronged.bytes))
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(wrongedRow, in: world.bed.chat))
        if let path = wrongedRow.messageFile?.filePath() {
            XCTAssertFalse(FileManager.default.fileExists(atPath: path), "bytes that are not the signed ones stayed")
        }
        XCTAssertEqual(world.tox.requestedAlone.filter { $0.id == wronged.idHex }.count, askedOfTheAuthor,
                       "the member that sent bytes that are not the signed ones was asked for them again")
        XCTAssertTrue(world.tox.requestedOfHolders.isEmpty, "a member was asked that holds nothing")
        XCTAssertNotNil(goodRow.messageFile?.fileSig, "the signed bytes lost the signature")
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(goodRow, in: world.bed.chat))

        // Another member's record of the file says that member holds it: the file is asked of that member alone.
        serve(try record(of: wronged, ts: ts, signer: authorSigner, in: world.bed, holds: true), from: Self.otherPeer,
              in: world)
        XCTAssertTrue(Self.within(seconds: 10) {
            world.tox.requestedOfHolders.contains {
                $0.peer == Self.otherPeer && $0.id == wronged.idHex && $0.length == 44
            }
        }, "the member that holds the file was not asked for the whole of it")
        XCTAssertEqual(wrongedRow.messageFile?.fileType, .loading)
        for packet in Self.packets(of: wronged, created: UInt32(ts)) {
            serve(packet, from: Self.otherPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { wrongedRow.messageFile?.fileType == .ready },
                      "the bytes of the member that holds the file did not come")
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(wrongedRow.messageFile?.filePath())),
                       wronged.bytes)
        settle(0.5)
        XCTAssertEqual(wrongedRow.messageFile?.fileSig, signature, "the signed bytes lost the signature")
        XCTAssertEqual(world.tox.requestedAlone.filter { $0.id == wronged.idHex }.count, askedOfTheAuthor,
                       "the author was asked again")
        XCTAssertTrue(world.tox.requested.isEmpty, "a row that keeps its author's signature asked the whole group")
    }

    /// A record its author signed whose sender says it holds the file (bit 1) makes that member the first source of the
    /// file, before its author, who is in the group too (rule 6): the row asks that member alone for the whole file
    /// with 02 54, and the author and the group nothing. A BEGIN and chunks of the file from another member, not asked,
    /// are dropped. The BEGIN of the member asked, as the author's with the name, the size and the tail the author
    /// signed, and its chunks, to us alone, are the row's file, which keeps the author's signature.
    func testARecordWhoseSenderHoldsTheFileMakesThatMemberItsFirstSource() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let held = Self.file(0xE1, name: "held.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let packet = try record(of: held, ts: ts, signer: authorSigner, in: world.bed, holds: true)

        serve(packet, from: Self.relayPeer, in: world)

        let row = try XCTUnwrap(try rowsById(in: world.bed)[held.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the file in chunks did not ask for its bytes")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requestedOfHolders.contains { $0.id == held.idHex } },
                      "the member that holds the file was not asked for it")
        settle(0.5)
        XCTAssertEqual(world.tox.requestedOfHolders.map { $0.peer }, [Self.relayPeer],
                       "the 02 54 went to another member than the one whose record said it holds the file")
        XCTAssertEqual(world.tox.requestedOfHolders.first?.length, 44, "the 02 54 did not ask for the whole file")
        XCTAssertTrue(world.tox.requestedAlone.isEmpty, "the author was asked while the member that holds the file is")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")

        let twisted = SharedFile(fileId: held.fileId, name: held.name, bytes: Data(held.bytes.reversed()),
                                 tail: held.tail)
        for packet in Self.packets(of: twisted, created: UInt32(ts)) {
            serve(packet, from: Self.otherPeer, in: world)
        }
        for packet in Self.packets(of: held, created: UInt32(ts)) {
            serve(packet, from: Self.relayPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { row.messageFile?.fileType == .ready },
                      "the bytes of the member that holds the file did not come")
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(row.messageFile?.filePath())), held.bytes,
                       "the row's file is not the signed one")
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileSig, OCTGroupFileRecord.read(packet)?.signature,
                       "the signed bytes dropped the signature")
        XCTAssertEqual(row.messageFile?.groupSenderPubkey?.uppercased(), Self.authorKey)
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat))
        XCTAssertTrue(world.tox.requestedAlone.isEmpty, "the author was asked")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")
    }

    /// docs/GROUP-MODERATION.md rules 32 and 36: a record of a file its author wrote after their ban held here is
    /// dropped: no row, and nobody is asked for its bytes, neither the member whose record said it holds the file
    /// (02 54) nor its author nor the group, so no member that holds it sends them and no message of it shows. One its
    /// author wrote before the ban is the row whose holder is asked, as before.
    func testARecordOfAFileItsAuthorWroteAfterTheirBanMakesNoRowAndAsksNobody() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        try hold([ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.authorKey)), at: now - 900)], in: world.bed)
        let after = Self.file(0xE7, name: "after.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let before = Self.file(0xE8, name: "before.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)

        serve(try record(of: after, ts: now - 600, signer: authorSigner, in: world.bed, holds: true), from: Self.relayPeer,
              in: world)
        XCTAssertNil(try rowsById(in: world.bed)[after.idHex], "a record its author wrote after their ban made a row")
        serve(try record(of: before, ts: now - 1_200, signer: authorSigner, in: world.bed, holds: true), from: Self.relayPeer,
              in: world)
        XCTAssertNotNil(try rowsById(in: world.bed)[before.idHex], "a record written before the ban made no row (rule 32)")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requestedOfHolders.contains { $0.id == before.idHex } },
                      "the member that holds the file of before the ban was not asked for it")
        settle(0.5)

        XCTAssertFalse(world.tox.requestedOfHolders.contains { $0.id == after.idHex },
                       "the member that holds a file its author wrote after their ban was asked for it")
        XCTAssertFalse(world.tox.requestedAlone.contains { $0.id == after.idHex }, "its author was asked for it")
        XCTAssertFalse(world.tox.requested.contains(after.idHex), "the group was asked for it")
        XCTAssertNil(try rowsById(in: world.bed)[after.idHex])
    }

    /// docs/GROUP-MODERATION.md rule 36: the row of a record that came before the ban of its author, of a file the author
    /// wrote after the ban's time, stays, and takes no bytes once the ban is here: a tap asks nobody for them, neither the
    /// member whose record said it holds the file (02 54) nor its author nor the group, and what that member sends unasked
    /// fills nothing. The row of a file written before the ban's time asks that member, as before (rule 32).
    func testTheRowOfARecordThatCameBeforeItsAuthorsBanAsksNobodyForAFileWrittenAfterTheBan() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        let after = Self.file(0xE9, name: "after.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let before = Self.file(0xEA, name: "before.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        for (file, ts) in [(after, now - 600), (before, now - 1_200)] {
            serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed, holds: true), from: Self.relayPeer,
                  in: world)
        }
        let byId = try rowsById(in: world.bed)
        let afterRow = try XCTUnwrap(byId[after.idHex], "no row of a record that came before the ban")
        let beforeRow = try XCTUnwrap(byId[before.idHex])
        XCTAssertEqual(afterRow.messageFile?.fileType, .waitingConfirmation)

        try banTheAuthor(at: now - 900, in: world)
        XCTAssertFalse(afterRow.isInvalidated, "a ban took a row (rule 32)")
        try world.api.fetchGroupFile(forMessage: beforeRow)
        try world.api.fetchGroupFile(forMessage: afterRow)
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requestedOfHolders.contains { $0.id == before.idHex } },
                      "the member that holds a file written before the ban was not asked for it (rule 32)")
        settle(0.5)
        XCTAssertFalse(world.tox.requestedOfHolders.contains { $0.id == after.idHex },
                       "the member that holds a file written after the ban was asked for it")
        XCTAssertFalse(world.tox.requestedAlone.contains { $0.id == after.idHex }, "its author was asked for it")
        XCTAssertFalse(world.tox.requested.contains(after.idHex), "the group was asked for it")

        for packet in Self.packets(of: after, created: UInt32(now - 600)) {
            serve(packet, from: Self.relayPeer, in: world)
        }
        settle(1)
        XCTAssertNotEqual(afterRow.messageFile?.fileType, .ready,
                          "bytes sent unasked filled the row of a file written after the ban")
    }

    /// docs/GROUP-MODERATION.md rule 36: the member that holds a file, asked for it before the ban of its author came,
    /// fills nothing with it once the ban is here when the author wrote it after the ban's time: its BEGIN is not taken.
    /// The file of before the ban's time comes into its row from that member, as before (rule 32).
    func testAMemberAskedBeforeTheBanCameFillsNoRowOfAFileWrittenAfterTheBan() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        let after = Self.file(0xEB, name: "after.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let before = Self.file(0xEC, name: "before.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        for (file, ts) in [(after, now - 600), (before, now - 1_200)] {
            serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed, holds: true), from: Self.relayPeer,
                  in: world)
        }
        let byId = try rowsById(in: world.bed)
        let afterRow = try XCTUnwrap(byId[after.idHex], "no row of a record that came before the ban")
        let beforeRow = try XCTUnwrap(byId[before.idHex])
        XCTAssertTrue(Self.within(seconds: 10) {
            Set(world.tox.requestedOfHolders.map { $0.id }).isSuperset(of: [after.idHex, before.idHex])
        }, "the member that holds the files was not asked for them before the ban")

        try banTheAuthor(at: now - 900, in: world)
        for (file, ts) in [(after, now - 600), (before, now - 1_200)] {
            for packet in Self.packets(of: file, created: UInt32(ts)) {
                serve(packet, from: Self.relayPeer, in: world)
            }
        }
        XCTAssertTrue(Self.within(seconds: 15) { beforeRow.messageFile?.fileType == .ready },
                      "the bytes of a file written before the ban did not come (rule 32)")
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(beforeRow.messageFile?.filePath())), before.bytes)
        settle(0.5)
        XCTAssertNotEqual(afterRow.messageFile?.fileType, .ready,
                          "the bytes of the member asked before the ban filled the row of a file written after it")
    }

    /// docs/GROUP-MODERATION.md rule 36 (GRP-33): the bytes of a file of the history that the member that holds it
    /// sends, under way when a ban of its author comes to hold, stop at once when the author wrote the file after the
    /// ban's time (Android's NgcGroupFileTransfer.stopKeptOut): its row stops as on Cancel, and nothing of the file is
    /// kept. The file of before the ban's time comes into its row from that member, as before (rule 32). Before, a
    /// BEGIN taken before the ban came brought the file into its row.
    func testTheBytesOfAFileWrittenAfterTheBanStopWhenTheBanComesToHoldWhileTheyCome() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        let after = Self.file(0xED, name: "after.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let before = Self.file(0xEE, name: "before.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail)
        let files = [(after, now - 600), (before, now - 1_200)]
        for (file, ts) in files {
            serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed, holds: true), from: Self.relayPeer,
                  in: world)
        }
        let byId = try rowsById(in: world.bed)
        let afterRow = try XCTUnwrap(byId[after.idHex], "no row of a record")
        let beforeRow = try XCTUnwrap(byId[before.idHex])
        XCTAssertTrue(Self.within(seconds: 10) {
            Set(world.tox.requestedOfHolders.map { $0.id }).isSuperset(of: [after.idHex, before.idHex])
        }, "the member that holds the files was not asked for them")
        for (file, ts) in files {
            for packet in Self.packets(of: file, created: UInt32(ts)).prefix(2) {
                serve(packet, from: Self.relayPeer, in: world)
            }
        }
        try transferRan(in: world)
        settle(0)
        XCTAssertEqual(kept(of: after, in: world).count, 1, "the member that holds the file did not begin to send it")

        try banTheAuthor(at: now - 900, in: world)
        XCTAssertEqual(afterRow.messageFile?.fileType, .canceled, "the file written after the ban goes on coming")
        XCTAssertEqual(afterRow.messageFile?.pausedBy, .userCancel, "its row does not stand as stopped")
        try transferRan(in: world)
        XCTAssertEqual(kept(of: after, in: world), [], "its part stayed")
        for (file, ts) in files {
            for packet in Self.packets(of: file, created: UInt32(ts)).dropFirst(2) {
                serve(packet, from: Self.relayPeer, in: world)
            }
        }
        XCTAssertTrue(Self.within(seconds: 15) { beforeRow.messageFile?.fileType == .ready },
                      "the bytes of a file written before the ban did not come (rule 32)")
        let beforePath = try XCTUnwrap(beforeRow.messageFile?.filePath())
        XCTAssertEqual(FileManager.default.contents(atPath: beforePath), before.bytes)
        settle(0.5)
        XCTAssertEqual(afterRow.messageFile?.fileType, .canceled,
                       "the bytes that came after the ban filled the row of a file written after it")
        XCTAssertEqual(kept(of: after, in: world), [], "something of the file written after the ban is kept")
    }

    /// Rule 32 (GRP-33): a tap on a member's file whose bytes the entries keep out now asks nobody for them: not one
    /// packet of the file goes, the transfer puts nothing of it together, and its row stops at once, as on Cancel.
    /// Before, the tap asked the whole group for the file. Once the member is unbanned, a tap asks the group for it
    /// again (rule 33).
    func testATapOnAFileTheEntriesKeepOutAsksNobodyAndStopsItsRow() throws {
        let world = try start()
        downloads(false, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        let file = Self.file(0xEF, name: "live.jpg", count: Self.chunked)
        deliver(Self.packets(of: file, created: UInt32(now - 600))[0], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { (try? self.rowsById(in: world.bed))?[file.idHex] != nil },
                      "no row for the offer")
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex])
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "the file does not wait for a tap")
        try banTheAuthor(at: now - 60, in: world)
        try transferRan(in: world)
        let named = world.tox.named.filter { $0 == file.idHex }.count

        try world.api.fetchGroupFile(forMessage: row)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "the tap asked for a file the entries keep out")
        XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "its row does not stand as stopped")
        try transferRan(in: world)
        XCTAssertEqual(try filesInProgress(in: world), [], "the transfer puts the file together")
        XCTAssertEqual(world.tox.named.filter { $0 == file.idHex }.count, named, "a packet of the file went")

        try unbanTheAuthor(at: now - 30, in: world)
        try world.api.fetchGroupFile(forMessage: row)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "a tap after the unban did not ask for the file")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.contains(file.idHex) },
                      "a tap after the unban did not ask the group for the file")
    }

    /// A row that keeps its author's signature and that no member said it holds asks its author alone for its bytes,
    /// never the whole group (rule 6): a tap asks the author for the whole file, and then for the chunks it misses,
    /// whether the tap or the author's BEGIN opened its transfer. A row whose author is not in the group asks nobody.
    func testARowThatKeepsItsAuthorsSignatureAsksItsAuthorAloneAndNeverTheGroup() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        try learnSigningKey(of: Self.writerKey, signer: otherSigner.publicKey, in: world.bed)
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let fetched = Self.file(0xD1, name: "fetched.jpg", count: Self.chunked)
        let begun = Self.file(0xD2, name: "begun.jpg", count: Self.chunked)
        let away = Self.file(0xD3, name: "away.jpg", count: Self.chunked)
        for file in [fetched, begun] {
            serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        }
        serve(try record(of: away, author: Self.writerKey, ts: ts, signer: otherSigner, in: world.bed),
              from: Self.relayPeer, in: world)
        let byId = try rowsById(in: world.bed)
        let rows = try [fetched, begun, away].map { try XCTUnwrap(byId[$0.idHex], "no row of \($0.name)") }
        for row in rows {
            XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), "the row keeps no signature")
        }
        let transfer = try quickRounds(in: world)
        // Whether a REQUEST of `file` of `length` bytes went to the author alone: 44 for the whole file, 4 more a chunk.
        func askedOfTheAuthor(_ file: SharedFile, length: Int) -> Bool {
            return world.tox.requestedAlone.contains {
                $0.peer == Self.authorPeer && $0.id == file.idHex && $0.length == length
            }
        }

        // The tap asks the author for the whole file; with its BEGIN and its first chunk here, for the other two.
        try world.api.fetchGroupFile(forMessage: rows[0])
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor(fetched, length: 44) }, "the tap did not ask the author")
        let fetchedPackets = Self.packets(of: fetched)
        deliver(fetchedPackets[0], from: Self.authorPeer, in: world)
        deliver(fetchedPackets[1], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor(fetched, length: 52) },
                      "the chunks the file misses were not asked of the author")

        // A row that comes with no transfer behind it any more: the author's BEGIN opens one, and the chunks it misses
        // are asked of the author as well.
        try world.api.fetchGroupFile(forMessage: rows[1])
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor(begun, length: 44) }, "the tap did not ask the author")
        transfer.stopIncomingFile(withGroupNumber: world.bed.group, msgIdHex: begun.idHex)
        settle(0.5)
        XCTAssertEqual(rows[1].messageFile?.fileType, .loading)
        let begunPackets = Self.packets(of: begun)
        deliver(begunPackets[0], from: Self.authorPeer, in: world)
        deliver(begunPackets[1], from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor(begun, length: 52) },
                      "the chunks the file the author's BEGIN opened misses were not asked of the author")

        // The author of the last row is not in the group: its tap asks nobody, for a second of rounds.
        try world.api.fetchGroupFile(forMessage: rows[2])
        settle(1)
        XCTAssertFalse(world.tox.requestedAlone.contains { $0.id == away.idHex }, "a member was asked for that file")
        XCTAssertTrue(world.tox.requestedAlone.allSatisfy { $0.peer == Self.authorPeer },
                      "a member other than the author was asked")
        XCTAssertTrue(world.tox.requested.isEmpty, "a row that keeps its author's signature asked the whole group")
    }

    /// A row that keeps its author's signature and would ask for its bytes by itself waits, asking nobody, while no
    /// source of them is in the group (rule 6). A member that is no source of the file joining asks nothing; its author
    /// joining asks the author alone for the whole file at once.
    func testARowWithNoSourceInTheGroupAsksOnceItsSourceJoins() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let author = try XCTUnwrap(world.members.peers.first { $0.peerId == Self.authorPeer })
        let other = try XCTUnwrap(world.members.peers.first { $0.peerId == Self.otherPeer })
        world.members.peers.removeAll { $0.peerId == Self.authorPeer || $0.peerId == Self.otherPeer }
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0xE2, name: "later.jpg", count: Self.chunked)

        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), "the row keeps no signature")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row with no source in the group asked")

        world.members.peers.append(other)
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.otherPeer)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation,
                       "a member that is no source of the file made it ask")
        XCTAssertTrue(world.tox.requestedAlone.isEmpty && world.tox.requestedOfHolders.isEmpty, "a member was asked")

        world.members.peers.append(author)
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.authorPeer)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the author's join did not make the row ask for its bytes")
        XCTAssertTrue(Self.within(seconds: 10) {
            world.tox.requestedAlone.contains { $0.peer == Self.authorPeer && $0.id == file.idHex && $0.length == 44 }
        }, "the author was not asked alone for the whole file")
        XCTAssertTrue(world.tox.requestedOfHolders.isEmpty, "a member was asked that holds nothing")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")
    }

    /// A row that keeps its author's signature waits, asking nobody, while its author is a member toxcore lists
    /// again, unconfirmed, while it tries to reach them (rule 6, MED-16): such a member is no source. Once toxcore
    /// confirms the author, who joins, the author alone is asked for the whole file.
    func testARowWhoseAuthorToxcoreHasNotConfirmedAsksOnceToxcoreConfirmsThem() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let author = try XCTUnwrap(world.members.peers.first { $0.peerId == Self.authorPeer })
        world.members.peers.removeAll { $0.peerId == Self.authorPeer }
        world.tox.unconfirmed = [author]
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0xE3, name: "unconfirmed.jpg", count: Self.chunked)

        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), "the row keeps no signature")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation,
                       "a row whose author toxcore has not confirmed asked for its bytes")
        settle(0.5)
        XCTAssertTrue(world.tox.requestedAlone.isEmpty && world.tox.requestedOfHolders.isEmpty, "a member was asked")

        world.tox.unconfirmed = []
        world.members.peers.append(author)
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: Self.authorPeer)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the author's join did not make the row ask for its bytes")
        XCTAssertTrue(Self.within(seconds: 10) {
            world.tox.requestedAlone.contains { $0.peer == Self.authorPeer && $0.id == file.idHex && $0.length == 44 }
        }, "the author was not asked alone for the whole file")
        XCTAssertTrue(world.tox.requestedOfHolders.isEmpty, "a member was asked that holds nothing")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")
    }

    /// Records of files in chunks ask for their bytes by themselves four rows of a chat at a time: the fifth waits for a
    /// tap.
    func testARecordOfAFileInChunksAsksForItsBytesFourRowsAtATime() throws {
        let world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let files = (0 ..< 5).map { Self.file(0xA1 + UInt8($0), name: "file\($0).jpg", count: Self.chunked) }
        for file in files {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }

        let byId = try rowsById(in: world.bed)
        XCTAssertEqual(files.map { byId[$0.idHex]?.messageFile?.fileType },
                       [.loading, .loading, .loading, .loading, .waitingConfirmation])
        let firstFour = Set(files.prefix(4).map { $0.idHex })
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.isSuperset(of: firstFour) }, "the four asked for nothing")
        settle(0.5)
        XCTAssertEqual(world.tox.requested, firstFour, "the fifth file asked for its bytes")
    }

    // MARK: - A row kept back, and a row that asked here, across a restart (rule 5)

    /// A row that only the downloads setting keeps back as its record comes carries the mark of a row kept back and
    /// waits, asking nothing, drawn too. Once the setting takes such a file, the row drawn asks the group for its bytes,
    /// and the mark goes.
    func testARowTheDownloadsSettingKeepsBackComesByItselfOnceTheSettingTakesItAndItIsDrawn() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x11, name: "wifi.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row the downloads setting keeps back asked")
        XCTAssertTrue(keptBack(row), "a row the downloads setting keeps back has no mark of it")

        try quickDraws(in: world)
        try draw(row, in: world)
        settle(0.3)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "drawn, a row the setting keeps back asked")
        XCTAssertTrue(keptBack(row), "drawn, a row the setting keeps back lost its mark")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")

        downloads(true, in: world)
        try draw(row, in: world)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "drawn once the setting takes it, the row did not ask")
        XCTAssertFalse(keptBack(row), "a row that asks keeps the mark")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row of a member hidden here waits, asking nothing, whatever the downloads setting says, and carries the mark of
    /// a row kept back; drawn, it asks nothing. Once the member is shown again, the row drawn asks the group.
    func testARowOfAMemberHiddenHereComesByItselfOnceTheMemberIsShownAndItIsDrawn() throws {
        let world = try start()
        downloads(true, in: world)
        world.source.hidden = [Self.authorKey]
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x12, name: "hidden.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row of a member hidden here asked")
        XCTAssertTrue(keptBack(row), "a row of a member hidden here has no mark of a row kept back")

        try quickDraws(in: world)
        try draw(row, in: world)
        settle(0.3)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "drawn, a row of a member hidden here asked")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")

        world.source.hidden = []
        try draw(row, in: world)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "drawn once its member is shown, the row did not ask")
        XCTAssertFalse(keptBack(row), "a row that asks keeps the mark")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row the downloads setting kept back keeps its mark across a start of the app. Once the setting takes such a
    /// file, the join of a member who is not its author asks nothing; its author's join asks the group for its bytes.
    func testARowKeptBackComesByItselfOnceItsAuthorJoinsAfterARestartToo() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x13, name: "later.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation)
        XCTAssertTrue(keptBack(row), "a row the downloads setting keeps back has no mark of it")

        let author = try leave(Self.authorPeer, in: world)
        let again = try startAgain(world)
        downloads(true, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a start changed the row")
        XCTAssertTrue(keptBack(row), "a start took the mark")

        join(try leave(Self.otherPeer, in: again), in: again)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a member who is not its author made it ask")
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked")

        join(author, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "its author's join did not make the row ask")
        XCTAssertFalse(keptBack(row), "a row that asks keeps the mark")
        XCTAssertTrue(Self.within(seconds: 10) { again.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row that does not keep its author's signature, its author not in the group as its record comes, waits for a
    /// tap with no mark, its author hidden here too, and nothing else makes it ask: neither its author shown and joining,
    /// nor its drawing, nor a start of the app and its author's join and its drawing after it.
    func testARowWhoseAuthorIsNotInTheGroupAsItsRecordComesWaitsForATapWhateverComesLater() throws {
        let world = try start()
        downloads(true, in: world)
        let author = try leave(Self.authorPeer, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x14, name: "away.jpg", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation)
        XCTAssertFalse(keptBack(row), "a row whose author was away as its record came has the mark of a row kept back")
        world.source.hidden = [Self.authorKey]
        let hiddenFile = Self.file(0x2F, name: "away-hidden.jpg", count: Self.chunked)
        serve(try record(of: hiddenFile, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let hiddenRow = try XCTUnwrap(try rowsById(in: world.bed)[hiddenFile.idHex], "no row of the second record")
        XCTAssertEqual(hiddenRow.messageFile?.fileType, .waitingConfirmation)
        XCTAssertFalse(keptBack(hiddenRow), "a row whose author was away as its record came, hidden here, has the mark")
        let rows = [row, hiddenRow]

        world.source.hidden = []
        join(author, in: world)
        for each in rows {
            try draw(each, in: world)
        }
        settle(0.5)
        XCTAssertEqual(rows.map { $0.messageFile?.fileType }, [.waitingConfirmation, .waitingConfirmation],
                       "its author's join or its drawing made a row ask")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")

        let again = try startAgain(world)
        downloads(true, in: again)
        join(try leave(Self.authorPeer, in: again), in: again)
        for each in rows {
            try draw(each, in: again)
        }
        settle(0.5)
        XCTAssertEqual(rows.map { $0.messageFile?.fileType }, [.waitingConfirmation, .waitingConfirmation],
                       "after a start, a row asked by itself")
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked after a start")
    }

    /// A row that asked here, coming as the app closed, says so after the start, and drawn it asks the group for its
    /// bytes again by itself, the note gone.
    func testARowThatAskedHereAndWasCutOffByACloseAsksAgainByItselfWhenItIsDrawn() throws {
        let world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x15, name: "closed.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the file in chunks did not ask for its bytes")
        groupAsked(for: file, in: world)

        let again = try startAgain(world)
        downloads(true, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .canceled)
        XCTAssertNotEqual((row.messageFile?.pausedBy.rawValue ?? 0) & OCTMessageFilePausedBy.appClosed.rawValue, 0,
                          "the start did not say that the app closed on it")

        try draw(row, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "drawn, a row cut off by the close did not ask again")
        XCTAssertEqual(row.messageFile?.pausedBy, OCTMessageFilePausedBy.none, "a row that asks again keeps its note")
        XCTAssertTrue(Self.within(seconds: 10) { again.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row that asked here, coming as the app closed while its author was away, asks again by itself once its author
    /// joins, by the downloads setting: a join while the setting does not take such a file asks nothing, one after it
    /// does asks the group.
    func testARowThatAskedHereAsksAgainOnceItsAuthorJoinsAndTheDownloadsSettingTakesIt() throws {
        let world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x16, name: "back.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the file in chunks did not ask for its bytes")
        groupAsked(for: file, in: world)

        let author = try leave(Self.authorPeer, in: world)
        let again = try startAgain(world)
        downloads(false, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .canceled)

        join(author, in: again)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "a row the downloads setting does not take asked")
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked")

        downloads(true, in: again)
        join(try leave(Self.authorPeer, in: again), in: again)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "its author's join did not make the row ask again")
        XCTAssertTrue(Self.within(seconds: 10) { again.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row given up in this run, its transfer dropped, asks no more by itself in it: drawn, or its author joining,
    /// nothing is asked. After a start of the app it asks again as it is drawn.
    func testARowGivenUpInThisRunAsksNoMoreByItselfUntilTheAppStartsAgain() throws {
        let world = try start()
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x17, name: "given-up.mp4", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the file in chunks did not ask for its bytes")
        groupAsked(for: file, in: world)
        // The transfer forgets the file, and tells the submanager it gave it up, as after its minute of silence.
        let transfer = try quickRounds(in: world)
        let dropped = try XCTUnwrap(transfer.incomingDroppedBlock, "the transfer tells the submanager of no drop")
        transfer.stopIncomingFile(withGroupNumber: world.bed.group, msgIdHex: file.idHex)

        dropped(world.bed.group, Self.authorKey, file.idHex)
        XCTAssertTrue(Self.within(seconds: 5) { row.messageFile?.fileType == .canceled }, "the drop did not end the row")
        try quickDraws(in: world)
        settle(0.3)
        try draw(row, in: world)
        join(try leave(Self.authorPeer, in: world), in: world)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "a row given up in this run asked again by itself")

        let again = try startAgain(world)
        downloads(true, in: again)
        try draw(row, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "drawn after a start, a row given up before it did not ask")
        XCTAssertTrue(Self.within(seconds: 10) { again.tox.requested.contains(file.idHex) }, "the group was not asked")
    }

    /// A row that keeps its author's signature, given up in this run while its author stays in the group, asks no more
    /// by itself in it: drawn, or a member who is no source of it joining, nothing is asked. Its author joining again is
    /// a source that comes (rule 6): the row asks the author alone for the whole file again.
    func testASignedRowGivenUpInThisRunAsksAgainOnlyOnceASourceOfItComes() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x2E, name: "signed-given-up.jpg", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), "the row keeps no signature")
        XCTAssertEqual(row.messageFile?.fileType, .loading, "the file in chunks did not ask for its bytes")
        func askedOfTheAuthor() -> Int {
            return world.tox.requestedAlone.filter { $0.peer == Self.authorPeer && $0.id == file.idHex && $0.length == 44 }
                .count
        }
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor() > 0 }, "the author was not asked for the whole file")
        // The transfer forgets the file, and tells the submanager it gave it up, as after its minute of silence.
        let transfer = try quickRounds(in: world)
        let dropped = try XCTUnwrap(transfer.incomingDroppedBlock, "the transfer tells the submanager of no drop")
        transfer.stopIncomingFile(withGroupNumber: world.bed.group, msgIdHex: file.idHex)

        dropped(world.bed.group, Self.authorKey, file.idHex)
        XCTAssertTrue(Self.within(seconds: 5) { row.messageFile?.fileType == .canceled }, "the drop did not end the row")
        try quickDraws(in: world)
        settle(0.3)
        let asked = askedOfTheAuthor()
        try draw(row, in: world)
        join(try leave(Self.otherPeer, in: world), in: world)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .canceled, "a row given up in this run asked again by itself")
        XCTAssertEqual(askedOfTheAuthor(), asked, "the author was asked again")
        XCTAssertTrue(world.tox.requestedOfHolders.isEmpty, "a member was asked that holds nothing")

        join(try leave(Self.authorPeer, in: world), in: world)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "its author's join did not make the row ask again")
        XCTAssertTrue(Self.within(seconds: 10) { askedOfTheAuthor() > asked },
                      "the author was not asked alone for the whole file again")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")
    }

    /// A row the person stopped here never asks again by itself, nor one a version of the app before this one left
    /// stopped: after a start, its author's join and its drawing ask nothing, and each keeps the mark of the stop alone.
    func testARowStoppedHereNeverAsksAgainByItselfNorOneAnEarlierVersionLeftStopped() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let stoppedFile = Self.file(0x18, name: "stopped.mp4", count: Self.chunked)
        let oldFile = Self.file(0x19, name: "old-stopped.mp4", count: Self.chunked)
        serve(try record(of: stoppedFile, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let stopped = try XCTUnwrap(try rowsById(in: world.bed)[stoppedFile.idHex], "no row of the record")
        try world.api.stopGroupFile(forMessage: stopped)
        let old = try storeOldRow(of: oldFile, type: .canceled, pausedBy: .userCancel, at: ts, in: world)

        let author = try leave(Self.authorPeer, in: world)
        let again = try startAgain(world)
        downloads(true, in: again)
        join(author, in: again)
        settle(0.5)
        try draw(stopped, in: again)
        try draw(old, in: again)
        settle(0.5)
        for (row, what) in [(stopped, "the row stopped here"), (old, "the row an earlier version left stopped")] {
            XCTAssertEqual(row.messageFile?.fileType, .canceled, "\(what) asked by itself")
            XCTAssertEqual(row.messageFile?.pausedBy, .userCancel, "\(what) keeps another mark than the stop")
        }
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked")
    }

    /// Rows a version of the app before this one left cut off by a close (cancelled, the app closed on them, no mark of
    /// a row kept back) ask again by themselves once their author joins, under the count: four of five ask the group,
    /// and the fifth stays as it was, its note kept.
    func testRowsAnEarlierVersionLeftCutOffByACloseAskAgainUnderTheCountOnceTheirAuthorJoins() throws {
        let world = try start()
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let files = (0 ..< 5).map { Self.file(0x1A + UInt8($0), name: "closed\($0).jpg", count: Self.chunked) }
        let rows = try files.enumerated().map { index, file in
            try storeOldRow(of: file, type: .canceled, pausedBy: .appClosed, at: ts + UInt64(index), in: world)
        }
        let author = try leave(Self.authorPeer, in: world)
        let again = try startAgain(world)
        downloads(true, in: again)

        join(author, in: again)
        let types = rows.map { $0.messageFile?.fileType }
        XCTAssertEqual(types.filter { $0 == .loading }.count, 4, "\(types.map { $0?.rawValue ?? -1 })")
        XCTAssertEqual(types.filter { $0 == .canceled }.count, 1, "the row past the count changed")
        XCTAssertTrue(Self.within(seconds: 10) { again.tox.requested.count == 4 }, "four rows did not ask the group")
        settle(0.5)
        XCTAssertEqual(again.tox.requested.count, 4, "a row past the count asked the group")
        let past = try XCTUnwrap(rows.first { $0.messageFile?.fileType == .canceled })
        XCTAssertNotEqual((past.messageFile?.pausedBy.rawValue ?? 0) & OCTMessageFilePausedBy.appClosed.rawValue, 0,
                          "the row past the count lost its note")
    }

    /// A row that keeps its author's signature and finds no source of its bytes in the group carries the mark of a row
    /// kept back, and keeps it across a start of the app. A member whose record then says it holds the file, while the
    /// downloads setting does not take it, asks nothing; drawn once the setting takes it, the row asks that member
    /// alone for the whole file with 02 54, and the author and the group nothing.
    func testASignedRowThatWaitsForASourceAsksOnceAMemberSaysItHoldsTheFileAfterARestart() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        _ = try leave(Self.authorPeer, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x1F, name: "held-later.jpg", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertTrue(world.api.isGroupMessageAuthorVerified(row, in: world.bed.chat), "the row keeps no signature")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row with no source in the group asked")
        XCTAssertTrue(keptBack(row), "a row that waits for a source has no mark of a row kept back")

        let again = try startAgain(world)
        downloads(false, in: again)
        XCTAssertTrue(keptBack(row), "a start took the mark")
        serve(try record(of: file, ts: ts, signer: authorSigner, in: again.bed, holds: true), from: Self.otherPeer,
              in: again)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row the downloads setting does not take asked")
        XCTAssertTrue(keptBack(row), "a source that came took the mark of a row the setting keeps back")
        XCTAssertTrue(again.tox.requestedOfHolders.isEmpty, "a member was asked")

        downloads(true, in: again)
        try draw(row, in: again)
        XCTAssertTrue(Self.within(seconds: 10) {
            again.tox.requestedOfHolders.contains { $0.peer == Self.otherPeer && $0.id == file.idHex && $0.length == 44 }
        }, "the member that holds the file was not asked for the whole of it")
        XCTAssertEqual(row.messageFile?.fileType, .loading)
        XCTAssertFalse(keptBack(row), "a row that asks keeps the mark")
        XCTAssertTrue(again.tox.requestedAlone.isEmpty, "the author was asked")
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked")
    }

    /// A row that keeps its author's signature and waits for a source across a start of the app asks once its author
    /// joins: a member who is no source of it joining asks nothing; its author joining asks the author alone for the
    /// whole file.
    func testASignedRowThatWaitsForASourceAsksOnceItsAuthorJoinsAfterARestart() throws {
        let world = try start()
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        downloads(true, in: world)
        let author = try leave(Self.authorPeer, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let file = Self.file(0x20, name: "author-later.jpg", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: authorSigner, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try rowsById(in: world.bed)[file.idHex], "no row of the record")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a row with no source in the group asked")

        let again = try startAgain(world)
        downloads(true, in: again)
        join(try leave(Self.otherPeer, in: again), in: again)
        settle(0.5)
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation, "a member that is no source of the file made it ask")
        XCTAssertTrue(again.tox.requestedAlone.isEmpty && again.tox.requestedOfHolders.isEmpty, "a member was asked")

        join(author, in: again)
        XCTAssertEqual(row.messageFile?.fileType, .loading, "its author's join did not make the row ask for its bytes")
        XCTAssertTrue(Self.within(seconds: 10) {
            again.tox.requestedAlone.contains { $0.peer == Self.authorPeer && $0.id == file.idHex && $0.length == 44 }
        }, "the author was not asked alone for the whole file")
        XCTAssertTrue(again.tox.requested.isEmpty, "the group was asked")
    }

    /// The mark of a row kept back goes with an ask, a tap or one by itself, and with a stop, which leaves the mark of
    /// the stop alone. With four rows of the history of the chat coming, a row kept back that the setting takes and that
    /// is drawn is refused by the count and loses the mark: it waits for a tap from then on, and drawn again once one of
    /// the four stopped, it asks nothing. A row nothing looked at keeps its mark, and a file asked for comes whole with
    /// no mark.
    func testTheMarkGoesWithAnAskAStopAndTheCountAndAFileComesWholeWithoutIt() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let files = (0 ..< 7).map { Self.file(0x21 + UInt8($0), name: "kept\($0).jpg", count: Self.chunked) }
        for file in files {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }
        let byId = try rowsById(in: world.bed)
        let rows = try files.map { try XCTUnwrap(byId[$0.idHex], "no row of \($0.name)") }
        XCTAssertEqual(rows.filter { keptBack($0) }.count, 7, "rows the downloads setting keeps back have no mark of it")

        try world.api.fetchGroupFile(forMessage: rows[0])
        XCTAssertEqual(rows[0].messageFile?.fileType, .loading)
        XCTAssertFalse(keptBack(rows[0]), "a tap left the mark")
        try world.api.stopGroupFile(forMessage: rows[1])
        XCTAssertEqual(rows[1].messageFile?.pausedBy, .userCancel, "a stop left another mark beside its own")

        downloads(true, in: world)
        try quickDraws(in: world)
        for row in rows[2 ... 5] {
            try draw(row, in: world)
        }
        XCTAssertEqual(rows[2 ... 4].map { $0.messageFile?.fileType }, [.loading, .loading, .loading],
                       "three rows drawn did not ask with the one tapped coming")
        XCTAssertTrue(rows[2 ... 4].allSatisfy { !keptBack($0) }, "a row that asked by itself keeps the mark")
        XCTAssertEqual(rows[5].messageFile?.fileType, .waitingConfirmation, "a row past the count asked")
        XCTAssertFalse(keptBack(rows[5]), "a row the count refused keeps the mark of a row kept back")
        XCTAssertTrue(keptBack(rows[6]), "a row nothing looked at lost its mark")

        try world.api.stopGroupFile(forMessage: rows[2])
        settle(0.3)
        try draw(rows[5], in: world)
        settle(0.3)
        XCTAssertEqual(rows[5].messageFile?.fileType, .waitingConfirmation, "a row the count refused asked by itself")

        for packet in Self.packets(of: files[3]) {
            deliver(packet, from: Self.authorPeer, in: world)
        }
        XCTAssertTrue(Self.within(seconds: 15) { rows[3].messageFile?.fileType == .ready }, "the file did not come")
        XCTAssertEqual(rows[3].messageFile?.pausedBy, OCTMessageFilePausedBy.none, "a file here whole keeps a mark")

        // Whole by any way, a row kept back loses the mark too: here, a file of its author's that came under its id.
        let kept = files[6]
        XCTAssertTrue(world.bed.realmManager.markGroupIncomingFileReady(
            in: world.bed.chat, msgIdHash: kept.idHex, peerId: Self.authorPeer, senderPubkey: Self.authorKey,
            fileName: kept.name, filePath: world.bed.directory.appendingPathComponent(kept.name).path,
            fileSize: UInt64(kept.bytes.count)), "the file did not come into its row")
        XCTAssertEqual(rows[6].messageFile?.fileType, .ready, "the row of the file that came is not whole")
        XCTAssertFalse(keptBack(rows[6]), "a row kept back that is here whole keeps the mark")
    }

    /// A row drawn is looked at again only 15 seconds later: drawn again at once, once the downloads setting takes such
    /// a file, it asks nothing. One drawn while its author is away is looked at as soon as it is drawn with its author
    /// back, and asks; the first, drawn after its 15 seconds, asks too.
    func testARowDrawnIsLookedAtAgain15SecondsLaterAndOneWhoseAuthorWasAwayAtOnce() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let againFile = Self.file(0x28, name: "again.jpg", count: Self.chunked)
        let awayFile = Self.file(0x29, name: "author-away.jpg", count: Self.chunked)
        for file in [againFile, awayFile] {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }
        let byId = try rowsById(in: world.bed)
        let again = try XCTUnwrap(byId[againFile.idHex])
        let away = try XCTUnwrap(byId[awayFile.idHex])
        XCTAssertTrue(keptBack(again) && keptBack(away), "rows the downloads setting keeps back have no mark of it")

        try draw(again, in: world)
        downloads(true, in: world)
        try draw(again, in: world)
        settle(0.5)
        XCTAssertEqual(again.messageFile?.fileType, .waitingConfirmation, "a row drawn again at once was looked at again")
        XCTAssertTrue(world.tox.requested.isEmpty, "the group was asked")

        let author = try leave(Self.authorPeer, in: world)
        try draw(away, in: world)
        world.members.peers.append(author)
        try draw(away, in: world)
        XCTAssertEqual(away.messageFile?.fileType, .loading, "drawn with its author back, the row did not ask")

        try quickDraws(in: world)
        settle(0.3)
        try draw(again, in: world)
        XCTAssertEqual(again.messageFile?.fileType, .loading, "drawn after its pause, the row did not ask")
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.isSuperset(of: [againFile.idHex, awayFile.idHex]) },
                      "the group was not asked")
    }

    // MARK: - A new member's session

    /// A record from the server of a new member's open session, of any age within it, is a row of the session: read at
    /// once, it waits for a tap. The session takes 64 records; the one past them is dropped, and so is one of the same
    /// age from another member.
    func testARecordOfANewMembersSessionIsReadWaitsForATapAndTheSessionTakes64() throws {
        let world = try start()
        downloads(true, in: world)
        let window = try openSession(in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 5 * 3_600
        let files = (0 ..< 65).map { Self.file(UInt8($0), name: "old\($0).jpg", count: 40_000) }
        for file in files {
            serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        }
        serve(try record(of: Self.file(0xF0, name: "late.jpg", count: 40_000), ts: ts, signer: nil, in: world.bed),
              from: Self.otherPeer, in: world)
        settle(0.5)

        let rows = try fileRows(in: world.bed)
        XCTAssertEqual(rows.count, 64, "the session took \(rows.count) records")
        XCTAssertNil(try rowsById(in: world.bed)[files[64].idHex], "the session took a record past its 64")
        XCTAssertTrue(rows.allSatisfy { $0.messageFile?.fileType == .waitingConfirmation },
                      "a record of the session asked for its bytes by itself")
        XCTAssertTrue(world.tox.requested.isEmpty)
        XCTAssertTrue(rows.allSatisfy { $0.dateInterval == TimeInterval(ts) })
        XCTAssertGreaterThanOrEqual(world.bed.chat.lastReadDateInterval, TimeInterval(ts), "the rows of the session are not read")
        XCTAssertEqual(window.session.got, 0, "a record counted as a row of the session")
    }

    /// The preview a new member's session brings of a file whose record its server served gives the row of that record
    /// its picture, counted by the session; a preview from another member fills nothing.
    func testAPreviewOfANewMembersSessionFillsTheRowOfItsRecord() throws {
        let world = try start()
        downloads(true, in: world)
        let window = try openSession(in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 5 * 3_600
        let file = Self.file(0xC1, name: "big.jpg", count: Self.chunked)
        serve(try record(of: file, ts: ts, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        let row = try XCTUnwrap(try fileRows(in: world.bed).first, "no row of the record")
        let jpeg = Data([0xFF, 0xD8, 0xFF, 0xE0] + [UInt8](repeating: 0x01, count: 100) + [0xFF, 0xD9])
        let histSync: OCTNgcGroupHistSync = try XCTUnwrap(world.groups.histSync)
        func preview(from peer: UInt32) -> OCTMessageAbstract? {
            return histSync.storeNewMemberFile(withGroupNumber: world.bed.group, peerId: peer,
                                               senderPubkeyHex: Self.authorKey, timestamp: ts, peerName: "Author",
                                               fileName: file.name, msgIdHashHex: file.idHex, fileData: jpeg,
                                               preview: true)
        }

        XCTAssertNil(preview(from: Self.otherPeer), "a preview from another member filled the row")
        XCTAssertEqual(row.messageFile?.fileType, .waitingConfirmation)
        let filled = try XCTUnwrap(preview(from: Self.relayPeer), "the preview of the session filled nothing")
        XCTAssertEqual(filled.uniqueIdentifier, row.uniqueIdentifier)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1)
        XCTAssertEqual(row.messageFile?.fileType, .ready)
        XCTAssertEqual(row.messageFile?.fileSize, OCTToxFileSize(jpeg.count))
        XCTAssertEqual(FileManager.default.contents(atPath: try XCTUnwrap(row.messageFile?.filePath())), jpeg)
        XCTAssertEqual(window.session.got, 1)
        XCTAssertEqual(window.session.bytes, UInt64(jpeg.count))
    }

    // MARK: - What is dropped

    /// A record is dropped as a row of the history is: older than 200 minutes, more than 5 ahead, in a group that is not
    /// public; and so is one of no file of v1 (no byte, over 200 MiB), one of a file of ours and one of a member blocked
    /// here. One within them is a row.
    func testARecordOutsideTheTimeOfTheHistoryOrOfNoFileOfV1IsDropped() throws {
        let world = try start()
        downloads(false, in: world)
        let now = UInt64(Date().timeIntervalSince1970)
        let file = Self.file(0xB1, name: "kept.jpg", count: 4_000)
        let ownKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group).uppercased()
        let dropped: [(String, Data)] = [
            ("201 minutes old", try record(of: file, ts: now - 201 * 60, signer: nil, in: world.bed)),
            ("6 minutes ahead", try record(of: file, ts: now + 6 * 60, signer: nil, in: world.bed)),
            ("no byte", try record(of: file, ts: now - 600, signer: nil, in: world.bed, size: 0)),
            ("over 200 MiB", try record(of: file, ts: now - 600, signer: nil, in: world.bed, size: 209_715_201)),
            ("a file of ours", try record(of: file, author: ownKey, ts: now - 600, signer: nil, in: world.bed)),
            ("a member blocked here",
             try record(of: file, author: Self.observerKey, ts: now - 600, signer: nil, in: world.bed)),
        ]
        for (what, packet) in dropped {
            serve(packet, from: Self.relayPeer, in: world)
            XCTAssertEqual(try fileRows(in: world.bed).count, 0, what)
        }
        serve(try record(of: file, ts: now - 199 * 60, signer: nil, in: world.bed), from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 1, "a record within the time of the history made no row")

        let closed = try start(privacy: .private)
        downloads(false, in: closed)
        serve(try record(of: file, ts: now - 600, signer: nil, in: closed.bed), from: Self.relayPeer, in: closed)
        XCTAssertEqual(try fileRows(in: closed.bed).count, 0, "a record in a group that is not public made a row")
    }

    /// docs/NETWORK.md C6 rule 38: a record older than 200 minutes makes the row of its file back to a day and 5
    /// minutes when its author's signature verifies with the key this device learned; unsigned, signed by an author
    /// whose key it never learned, or past the day, it makes none.
    func testARecordOlderThan200MinutesMakesItsRowOnlyWhenItsSignatureVerifies() throws {
        let world = try start()
        downloads(false, in: world)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let now = UInt64(Date().timeIntervalSince1970)
        let dropped: [(String, Data)] = [
            ("unsigned, 5 hours old", try record(of: Self.file(0xC1, name: "c6-1.jpg", count: 3_000),
                                                 ts: now - 5 * 3600, signer: nil, in: world.bed)),
            ("signed by an author whose key was never learned",
             try record(of: Self.file(0xC2, name: "c6-2.jpg", count: 3_000), author: Self.writerKey,
                        ts: now - 5 * 3600, signer: otherSigner, in: world.bed)),
            ("signed, a day and 6 minutes old", try record(of: Self.file(0xC3, name: "c6-3.jpg", count: 3_000),
                                                           ts: now - 24 * 3600 - 6 * 60, signer: authorSigner,
                                                           in: world.bed)),
        ]
        for (what, packet) in dropped {
            serve(packet, from: Self.relayPeer, in: world)
            XCTAssertEqual(try fileRows(in: world.bed).count, 0, what)
        }

        let proved = Self.file(0xC4, name: "c6-4.jpg", count: 3_000)
        serve(try record(of: proved, ts: now - 23 * 3600, signer: authorSigner, in: world.bed), from: Self.relayPeer,
              in: world)
        let rows = try rowsById(in: world.bed)
        XCTAssertEqual(rows.count, 1)
        let row = try XCTUnwrap(rows[proved.idHex], "a record of 23 hours its author's signature proves made no row")
        XCTAssertEqual(row.dateInterval, TimeInterval(now - 23 * 3600))
        XCTAssertEqual(row.messageFile?.fileSigTs, Int64(now - 23 * 3600))
    }

    /// docs/NETWORK.md C6 rule 35: a record older than 130 minutes whose signature verifies, from the member the
    /// catch-up asked, is its answer; one within the 130 minutes, an unsigned one, or one another member served is not.
    func testARecordOlderThan130MinutesThatVerifiesFromTheMemberAskedAnswersTheCatchUp() throws {
        let world = try start()
        downloads(false, in: world)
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
        let files = (0xD1 ... 0xD4).map { Self.file(UInt8($0), name: "c6-answer-\($0).jpg", count: 3_000) }
        func packet(_ index: Int, ago: UInt64, signed: Bool = true) throws -> Data {
            return try record(of: files[index], ts: now - ago, signer: signed ? authorSigner : nil, in: world.bed)
        }
        serve(try packet(0, ago: 2 * 3600), from: Self.relayPeer, in: world)
        serve(try packet(1, ago: 3 * 3600, signed: false), from: Self.relayPeer, in: world)
        serve(try packet(2, ago: 3 * 3600), from: Self.otherPeer, in: world)
        XCTAssertEqual(phone.ended, [])
        serve(try packet(3, ago: 140 * 60), from: Self.relayPeer, in: world)
        XCTAssertEqual(phone.ended, ["answered"])
        let stored = Set(try rowsById(in: world.bed).keys)
        XCTAssertTrue(stored.isSuperset(of: [files[0].idHex, files[2].idHex, files[3].idHex]),
                      "a record that is signed made no row")
    }

    /// docs/NETWORK.md rule 74 and DESIGN-ngc-signed-history-sync.md section 12 rule 5 (GRP-28, 28.12.2026): in a
    /// private group, a record its author's signature proves, from the member the long catch-up asked while that is
    /// open, from its since on, is the row of its file, whatever its age, one of the 130 minutes too, and the first
    /// ends the catch-up. An unsigned one, one another member served, one from before since and one that comes 61 s
    /// after the last row from that member make none.
    func testARecordInAPrivateGroupIsARowOnlyFromTheMemberTheCatchUpAskedWhileItIsOpen() throws {
        let world = try start(privacy: .private)
        downloads(false, in: world)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        world.groups.setupHistSyncIfNeeded()
        let phone = CatchUpPhone(now: Date().timeIntervalSince1970, groupNumber: world.bed.group)
        phone.isPublic = false
        phone.isPrivate = true
        phone.newest = phone.now - 6 * 3600
        phone.online = [Self.relayKey]
        phone.known = [Self.relayKey]
        try XCTUnwrap(world.groups.histSync).catchUp = phone.client
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, Self.relayKey.lowercased())
        let since = try XCTUnwrap(phone.asked.first?.since, "the catch-up asked nobody")

        let now = UInt64(Date().timeIntervalSince1970)
        let files = (0xE1 ... 0xE6).map { Self.file(UInt8($0), name: "private-\($0).jpg", count: 3_000) }
        func packet(_ index: Int, ts: UInt64, signed: Bool = true) throws -> Data {
            return try record(of: files[index], ts: ts, signer: signed ? authorSigner : nil, in: world.bed)
        }
        serve(try packet(0, ts: now - 3 * 3600, signed: false), from: Self.relayPeer, in: world)
        serve(try packet(1, ts: now - 3 * 3600), from: Self.otherPeer, in: world)
        serve(try packet(2, ts: since - 1), from: Self.relayPeer, in: world)
        XCTAssertEqual(try fileRows(in: world.bed).count, 0, "a record no row of the catch-up made a row")
        XCTAssertEqual(phone.ended, [])

        serve(try packet(3, ts: now - 3 * 3600), from: Self.relayPeer, in: world)
        XCTAssertEqual(phone.ended, ["answered"], "the first record from the member asked did not end the catch-up")
        serve(try packet(4, ts: now - 600), from: Self.relayPeer, in: world)
        phone.run(until: phone.now + 61)
        serve(try packet(5, ts: now - 2 * 3600), from: Self.relayPeer, in: world)

        let rows = try rowsById(in: world.bed)
        XCTAssertEqual(Set(rows.keys), [files[3].idHex, files[4].idHex])
        let row = try XCTUnwrap(rows[files[3].idHex], "the record from the member asked made no row")
        XCTAssertEqual(row.dateInterval, TimeInterval(now - 3 * 3600))
        XCTAssertEqual(row.messageFile?.fileSigTs, Int64(now - 3 * 3600))
    }

    // MARK: - Helpers

    /// The groups submanager of a profile of the test's own, over a stand-in for Tox that lists the author, another
    /// member and the relay, in a public group (the history is for public groups only).
    private struct World {
        let bed: GroupTestBed
        /// The peers listed in the group, which a test changes.
        let members: MembersTox
        let tox: RecordTox
        let groups: OCTSubmanagerGroupsImpl
        /// What the submanager asks its manager for, the members hidden here among it, which a test changes.
        let source: RecordSource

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

    private func start(privacy: OCTToxGroupPrivacyState = .public) throws -> World {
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
                                     MembersTox.Peer(peerId: Self.observerPeer, key: Self.observerKey, name: "Observer",
                                                     role: .observer, online: true),
                                 ])
        let tox = RecordTox(members: members, real: bed.tox)
        let source = RecordSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        return World(bed: bed, members: members, tox: tox, groups: groups, source: source)
    }

    /// The app starts again on the profile of `world`: a new submanager over the same profile and members, with a new
    /// stand-in for Tox, and none of the tails the run kept (OCTBeginTail). The members hidden here stay hidden. The
    /// submanager before it stays, unused.
    private func restart(_ world: World) throws -> World {
        let tox = RecordTox(members: world.members, real: world.bed.tox)
        let source = RecordSource(tox: tox, realmManager: world.bed.realmManager, folder: world.bed.directory.path)
        source.hidden = world.source.hidden
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        try appTails().forgetAll()
        return World(bed: world.bed, members: world.members, tox: tox, groups: groups, source: source)
    }

    /// The app starts again on the profile of `world` (restart), and the start does with the rows of its files what the
    /// submanager of files does at a start (OCTSubmanagerFilesImpl): a member's row that waits for a tap still waits,
    /// and one under way is cancelled, saying that the app closed on it.
    private func startAgain(_ world: World) throws -> World {
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: OCTSubmanagerFilesImpl.Type.self)
        let realm: RLMRealm = world.bed.realmManager.realm
        realm.beginWriteTransaction()
        for row in try fileRows(in: world.bed) {
            guard let file = row.messageFile, [.waitingConfirmation, .loading, .paused].contains(file.fileType),
                  !files.keepsWaitingAfterAStart(file) else {
                continue
            }
            file.pausedBy = files.pausedByAfterAStart(file)
            file.fileType = .canceled
        }
        try realm.commitWriteTransaction()
        return try restart(world)
    }

    /// The group of `world` was asked for the bytes of `file`, and the main queue ran the BEGIN the transfer gave it as
    /// it opened the file for that ask, which writes the row. In the app it comes at once, long before the app closes
    /// on the file or the transfer gives it up, as a test does next: run after them, it would make the row come again.
    private func groupAsked(for file: SharedFile, in world: World) {
        XCTAssertTrue(Self.within(seconds: 10) { world.tox.requested.contains(file.idHex) },
                      "the group was not asked for the file at first")
        // The transfer gives the main queue the BEGIN before the ask goes out: this turn of it comes after the BEGIN.
        settle(0.3)
    }

    /// Whether `row` carries the mark of a row kept back (OCTMessageFilePausedByKeptBack, 1 << 5), read by its value:
    /// the first commit of the tests has no name for it.
    private func keptBack(_ row: OCTMessageAbstract) -> Bool {
        return (row.messageFile?.pausedBy.rawValue ?? 0) & Self.keptBackMark != 0
    }

    private static let keptBackMark = 1 << 5

    private typealias RowDrawn = @convention(c) (AnyObject, Selector, AnyObject) -> Void

    /// The screen of the chat draws `row` (ChatGroupController, prepareGroupFileCell), told the submanager of `world` as
    /// the app tells it, through the runtime: the protocol of the first commit of the tests has no -groupFileRowDrawn:.
    /// The submanager looks at the row on a later turn of the main queue, out of the drawing of the screen: this waits
    /// for the turn after it.
    private func draw(_ row: OCTMessageAbstract, in world: World) throws {
        let selector = NSSelectorFromString("groupFileRowDrawn:")
        let method = try XCTUnwrap(class_getInstanceMethod(object_getClass(world.groups), selector),
                                   "the submanager has no -groupFileRowDrawn:")
        unsafeBitCast(method_getImplementation(method), to: RowDrawn.self)(world.groups, selector, row)
        let looked = expectation(description: "the row drawn was looked at")
        DispatchQueue.main.async {
            looked.fulfill()
        }
        wait(for: [looked], timeout: 10)
    }

    /// A row drawn is looked at again 200 ms later, not 15 s, in the submanager of `world`. Its setter is asked for
    /// first: a key the submanager has not would raise, as in the first commit of the tests.
    private func quickDraws(in world: World) throws {
        _ = try XCTUnwrap(world.groups.responds(to: NSSelectorFromString("setGroupFileRowDrawnPauseMs:")) ? true : nil,
                          "the submanager has no pause between the looks at a row drawn")
        world.groups.setValue(NSNumber(value: 200), forKey: "groupFileRowDrawnPauseMs")
    }

    /// The member of `peerId` leaves the group: toxcore lists them no more, and nothing is told. Their peer, which a
    /// join gives back.
    private func leave(_ peerId: UInt32, in world: World) throws -> MembersTox.Peer {
        let peer = try XCTUnwrap(world.members.peers.first { $0.peerId == peerId }, "no member \(peerId)")
        world.members.peers.removeAll { $0.peerId == peerId }
        return peer
    }

    /// `peer` joins the group: toxcore lists them, and tells the submanager of `world` so.
    private func join(_ peer: MembersTox.Peer, in world: World) {
        world.members.peers.append(peer)
        world.groups.tox(world.tox, groupPeerJoinWithGroupNumber: world.bed.group, peerId: peer.peerId)
    }

    /// The row of the history of `file` by the author at `at`, as a version of the app before this one left it: of the
    /// type `type`, with `pausedBy` and no mark of a row kept back, which no version kept then.
    private func storeOldRow(of file: SharedFile, type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy, at: UInt64,
                             in world: World) throws -> OCTMessageAbstract {
        let row = try XCTUnwrap(world.groups.addSyncedGroupFile(in: world.bed.chat, fileName: file.name, filePath: "",
                                                                fileSize: UInt64(file.bytes.count), fileUTI: nil,
                                                                peerId: Self.authorPeer, peerName: "Author",
                                                                senderPubkeyHex: Self.authorKey,
                                                                msgIdHashHex: file.idHex,
                                                                dateInterval: TimeInterval(at)),
                                "no row of \(file.name)")
        let realm: RLMRealm = world.bed.realmManager.realm
        realm.beginWriteTransaction()
        row.messageFile?.fileType = type
        row.messageFile?.pausedBy = pausedBy
        try realm.commitWriteTransaction()
        return row
    }

    private typealias RowCheck = @convention(c) (AnyObject, Selector, AnyObject?) -> Bool
    private typealias RowRecordFile = @convention(c) (AnyObject, Selector, AnyObject, UInt32, AnyObject?, AnyObject?,
                                                      AnyObject?, AnyObject?) -> AnyObject?

    /// Whether the submanager of `world` takes `row` for one whose bytes come from its sources (rule 6), asked through
    /// the runtime: -isSourcedGroupFileRow: is its own.
    private func isSourced(_ row: OCTMessageAbstract, in world: World) throws -> Bool {
        let selector = NSSelectorFromString("isSourcedGroupFileRow:")
        let method = try XCTUnwrap(class_getInstanceMethod(object_getClass(world.groups), selector),
                                   "the submanager has no -isSourcedGroupFileRow:")
        return unsafeBitCast(method_getImplementation(method), to: RowCheck.self)(world.groups, selector, row)
    }

    /// The file of `row` as a serve of the history would give it a record (rule 4), nil for none, asked through the
    /// runtime as above.
    private func recordFile(of row: OCTMessageAbstract, in world: World) throws -> AnyObject? {
        world.groups.setupHistSyncIfNeeded()
        let histSync = try XCTUnwrap(world.groups.histSync, "no history sync")
        let selector = NSSelectorFromString("recordFileOfMessage:groupNumber:selfKey:histSync:autoDelete:servedChat:")
        let method = try XCTUnwrap(class_getInstanceMethod(object_getClass(world.groups), selector),
                                   "the submanager has no -recordFileOfMessage:...")
        return unsafeBitCast(method_getImplementation(method), to: RowRecordFile.self)(world.groups, selector, row,
                                                                                         world.bed.group, nil, histSync,
                                                                                         nil, nil)
    }

    /// The file with the id of `file` as a member that holds it reads it to answer a 02 54 (rule 7). The submanager is
    /// of the app's copy of objcTox: asked through the runtime, not cast.
    private func holderFile(of file: SharedFile, at nowMs: UInt64, in world: World) -> OCTGroupFileHolderFile? {
        let device = unsafeBitCast(world.groups as AnyObject, to: OCTGroupFileHolderDevice.self)
        return device.holderFile(groupNumber: world.bed.group, fileIdHex: file.idHex, nowMs: nowMs)
    }

    /// The downloads setting as the app hands it to objcTox: whether a member's file comes by itself now.
    private func downloads(_ comes: Bool, in world: World) {
        let api = world.api
        api.groupFileComesByItself = { _, _, _ in comes }
    }

    /// The transfer of the files of the world (OCTNgcGroupFileTransfer), with rounds of 200 ms: a file asks for the chunks
    /// it misses after two rounds without one. Made by the first packet the world got.
    private func quickRounds(in world: World) throws -> OCTNgcGroupFileTransfer {
        let object = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let transfer = unsafeBitCast(object as AnyObject, to: OCTNgcGroupFileTransfer.self)
        transfer.nackIntervalMs = 200
        return transfer
    }

    /// The history sync of the world asks a session of the test's own, whose server is the relay, open for a week.
    private func openSession(in world: World) throws -> RecordSessionWindow {
        let now = UInt64(Date().timeIntervalSince1970)
        let window = RecordSessionWindow(session: OCTNewMemberHistorySession(serverKey: Self.relayKey, since: now - 604_800),
                                         serverPeer: Self.relayPeer,
                                         server: Self.relayKey,
                                         groups: world.groups)
        // The sync keeps its window weakly: the test keeps it.
        kept.append(window)
        world.groups.setupHistSyncIfNeeded()
        try XCTUnwrap(world.groups.histSync).sessionWindow = window
        return window
    }

    /// The tails the app's copy of objcTox keeps in this run (OCTBeginTail), which the app's code reads: the copy of
    /// this bundle keeps a store of its own.
    private func appTails() throws -> OCTBeginTail.Type {
        return try GroupTestBed.appClass("OCTBeginTail", as: OCTBeginTail.Type.self)
    }

    /// A poster as objcTox makes one from a frame of one colour: a JPEG that is drawn.
    private static func poster() throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 320, height: 180), format: format).image { context in
            UIColor(red: 0.18, green: 0.52, blue: 0.67, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 320, height: 180))
        }
        return try XCTUnwrap(OCTBeginTail.poster(of: try XCTUnwrap(frame.cgImage)))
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

    /// These entries of the group's moderation held for the bed's group, as after a start of the app: in the row of the
    /// profile the moderation reads them from, written before it first does.
    private func hold(_ entries: [OCTGroupModerationEntry], in bed: GroupTestBed) throws {
        let chatId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group).uppercased()
        let value = entries.reduce(Data()) { $0 + $1.bytes }.base64EncodedString()
        XCTAssertTrue(bed.realmManager.setNgcValue(value, forKey: ModerationClasses.runtime.rowPrefix() + chatId))
    }

    /// A moderator's ban of the author at `at`, sent to the group as it comes when the moderator bans them, taken here
    /// at once (docs/GROUP-MODERATION.md rules 14 and 32).
    private func banTheAuthor(at: UInt64, in world: World) throws {
        world.members.peers.append(MembersTox.Peer(peerId: Self.moderatorPeer, key: Self.moderatorKey, name: "Moderator",
                                                   role: .moderator, online: true))
        let ban = ModerationClasses.entry.ban(key: Data(Self.hexBytes(Self.authorKey)), at: at)
        deliver(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [ban]),
                from: Self.moderatorPeer, in: world)
        XCTAssertTrue(world.groups.groupModerations.isBanned(key: Self.authorKey,
                                                             chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                      "the ban was not taken")
    }

    /// The moderator's unban of the author at `at`, sent to the group as it comes, taken here at once (rule 33).
    private func unbanTheAuthor(at: UInt64, in world: World) throws {
        let unban = ModerationClasses.entry.unban(key: Data(Self.hexBytes(Self.authorKey)), at: at)
        deliver(ModerationClasses.rules.entriesPacket(flags: kOCTGroupModerationFlagChange, entries: [unban]),
                from: Self.moderatorPeer, in: world)
        XCTAssertFalse(world.groups.groupModerations.isBanned(key: Self.authorKey,
                                                              chatId: try XCTUnwrap(world.bed.chat.groupChatIdHex)),
                       "the unban was not taken")
    }

    /// Waits until what went to the queue of the transfer of `world` ran (sendQueue): the packets of a file, a fetch
    /// and a stop.
    private func transferRan(in world: World) throws {
        let transfer = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        let queue = try XCTUnwrap(transfer.value(forKey: "sendQueue") as? DispatchQueue, "no queue of the transfer")
        queue.sync {}
    }

    /// The files the transfer of `world` puts together now and their parts (incomingFilePathsInProgress).
    private func filesInProgress(in world: World) throws -> Set<String> {
        let transfer = try XCTUnwrap(world.groups.value(forKey: "fileTransfer") as? NSObject, "no transfer")
        return try XCTUnwrap(transfer.value(forKey: "incomingFilePathsInProgress") as? Set<String>,
                             "no files of the transfer")
    }

    /// What the folder of `world` keeps of `file`: each copy of its bytes and its hidden part, by their paths in it.
    /// The profile's own files are not read: its Realm, and the pipe Realm keeps beside it, which a read would wait on.
    private func kept(of file: SharedFile, in world: World) -> [String] {
        let root = world.bed.directory.path
        let part = "." + file.idHex.lowercased() + ".part"
        let names = FileManager.default.enumerator(atPath: root)?.allObjects as? [String] ?? []
        return names.filter { name in
            guard !name.hasPrefix("profile.realm") else {
                return false
            }
            let path = (root as NSString).appendingPathComponent(name)
            let type = (try? FileManager.default.attributesOfItem(atPath: path))?[.type] as? FileAttributeType
            return (name as NSString).lastPathComponent == part
                || (type == .typeRegular && FileManager.default.contents(atPath: path) == file.bytes)
        }.sorted()
    }

    /// The record (02 53) of `file` by `author` at `ts`: signed by `signer` over the pre-image of rule 1 in the bed's
    /// group, or by nobody; saying `size` in place of the size of its bytes; saying that its sender holds the file
    /// (bit 1) when `holds`; with the hash of the file's tail and not the tail (bit 2) when `withheld`.
    private func record(of file: SharedFile, author: String = GroupFileRecordClientTests.authorKey, ts: UInt64,
                        signer: Curve25519.Signing.PrivateKey?, in bed: GroupTestBed, size: UInt64? = nil,
                        holds: Bool = false, withheld: Bool = false) throws -> Data {
        let authorKey = Data(Self.hexBytes(author))
        let said = size ?? UInt64(file.bytes.count)
        let hash = GroupFileVectors.sha256(file.bytes)
        var signature: Data?
        if let signer = signer {
            let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
            let preimage = try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: groupId, authorKey: authorKey,
                                                                        fileId: file.fileId, timestamp: ts, size: said,
                                                                        fileSha256: hash, name: Data(file.name.utf8),
                                                                        tail: file.tail))
            signature = try signer.signature(for: preimage)
        }
        var flags = (signature == nil ? 0 : kOCTGroupFileRecordFlagSigned) | (holds ? kOCTGroupFileRecordFlagHolds : 0)
        if withheld {
            flags |= kOCTGroupFileRecordFlagWithheld
        }
        return try XCTUnwrap(OCTGroupFileRecord.packet(fileId: file.fileId, authorKey: authorKey, timestamp: ts,
                                                       authorName: Data("Author".utf8), flags: flags,
                                                       size: said, fileSha256: signature == nil ? nil : hash,
                                                       signature: signature, name: Data(file.name.utf8),
                                                       tailSha256: GroupFileVectors.sha256(file.tail),
                                                       tail: withheld ? Data() : file.tail))
    }

    /// A packet of the history from `peer` to us alone, as toxcore hands it to the submanager.
    private func serve(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// A packet of `peer` to the group, as toxcore hands it to the submanager.
    private func deliver(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 60)
    }

    /// The rows of files of the group of `bed`, of the app's copy of the class (OwnCaptionOrderTests says why).
    private func fileRows(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile != nil", bed.chat.uniqueIdentifier)
        let files = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate))
        return (0 ..< files.count).map { unsafeBitCast(files.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The same by the id of their file, upper case.
    private func rowsById(in bed: GroupTestBed) throws -> [String: OCTMessageAbstract] {
        var byId: [String: OCTMessageAbstract] = [:]
        for row in try fileRows(in: bed) {
            if let id = row.messageFile?.groupMsgIdHashHex?.uppercased() {
                byId[id] = row
            }
        }
        return byId
    }

    /// A file of `count` bytes whose id starts with `tag`.
    private static func file(_ tag: UInt8, name: String, count: Int, tail: Data = Data()) -> SharedFile {
        var id: [UInt8] = [tag]
        id += (1 ... 31).map { UInt8(truncatingIfNeeded: $0 * 7 + Int(tag)) }
        let bytes = Data((0 ..< count).map { UInt8(truncatingIfNeeded: ($0 * 31 + Int(tag)) % 251) })
        return SharedFile(fileId: Data(id), name: name, bytes: bytes, tail: tail)
    }

    /// A file of the history sync (01 03): magic, layer 1, type 3, the file's id, the author's key, the time, the
    /// author's name in 25 bytes, the file's name in 255, the file.
    private static func historyFilePacket(of file: SharedFile, at time: UInt32, data: Data) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x03]
        bytes += [UInt8](file.fileId)
        bytes += hexBytes(authorKey)
        bytes += GroupFileVectors.bigEndian(time)
        let name = Array("Author".utf8)
        bytes += name + [UInt8](repeating: 0, count: 25 - name.count)
        let fileName = Array(file.name.utf8.prefix(255))
        bytes += fileName + [UInt8](repeating: 0, count: 255 - fileName.count)
        bytes += [UInt8](data)
        return Data(bytes)
    }

    /// The packets the author's peer sends of `file` (OCTNgcGroupFileTransfer), and a member that holds it as its
    /// author would: its BEGIN (01 12), which says `created`, of 315 bytes and its tail, then its chunks (01 13), each
    /// with the id of the file.
    private static func packets(of file: SharedFile, created: UInt32 = 0) -> [Data] {
        func head(_ type: UInt8) -> Data {
            var head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type])
            head.append(file.fileId)
            return head
        }
        var nameField = Data(file.name.utf8.prefix(254))
        nameField.append(Data(count: 255 - nameField.count))
        let count = (file.bytes.count + chunkPayload - 1) / chunkPayload
        var begin = head(0x12)
        begin.append(Data(GroupFileVectors.bigEndian(created)))
        begin.append(nameField)
        begin.append(Data(GroupFileVectors.bigEndian(UInt64(file.bytes.count))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(chunkPayload))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(count))))
        begin.append(file.tail)
        var packets = [begin]
        for index in 0 ..< count {
            let part = file.bytes.subdata(in: index * chunkPayload ..< min(file.bytes.count, (index + 1) * chunkPayload))
            var chunk = head(0x13)
            chunk.append(Data(GroupFileVectors.bigEndian(UInt32(index))))
            chunk.append(Data(GroupFileVectors.bigEndian(UInt32(part.count))))
            chunk.append(part)
            packets.append(chunk)
        }
        return packets
    }

    /// The file of one packet (01 11) the author's peer sends of `file`, which says `created`: its id, the name field
    /// and its bytes.
    private static func single(of file: SharedFile, created: UInt32 = 0) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x11])
        packet.append(file.fileId)
        packet.append(Data(GroupFileVectors.bigEndian(created)))
        var nameField = Data(file.name.utf8.prefix(254))
        nameField.append(Data(count: 255 - nameField.count))
        packet.append(nameField)
        packet.append(file.bytes)
        return packet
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

/// Stands in for OCTTox: the members (MembersTox), a group that is connected, a member's peer number by their key, the
/// ids of the files the requests that go to the group ask for, REQUESTs (01 14) and requests to a member that holds a
/// file (02 54), and those that go to one member alone. Sent from the transfer's queue: locked. Any other packet to one
/// member alone goes to the bed's Tox, as before.
private final class RecordTox: NSObject {
    private let members: MembersTox
    private let real: OCTTox
    private let lock = NSLock()
    private var asked: Set<String> = []
    private var askedAlone: [(peer: UInt32, id: String, length: Int)] = []
    private var askedOfHolders: [(peer: UInt32, id: String, length: Int)] = []
    private var unconfirmedPeers: [MembersTox.Peer] = []
    private var namedIds: [String] = []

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

    /// Upper case.
    var requested: Set<String> {
        lock.lock()
        defer { lock.unlock() }
        return asked
    }

    /// The REQUESTs that went to one member alone, in order: that member's peer number, the id of the file (upper case)
    /// and the length of the packet, 44 for the whole file and 4 more for each chunk it asks for.
    var requestedAlone: [(peer: UInt32, id: String, length: Int)] {
        lock.lock()
        defer { lock.unlock() }
        return askedAlone
    }

    /// The requests to a member that holds a file (02 54), each to that member alone, in order, as `requestedAlone`.
    var requestedOfHolders: [(peer: UInt32, id: String, length: Int)] {
        lock.lock()
        defer { lock.unlock() }
        return askedOfHolders
    }

    /// What each packet of Khandaq's (66 77 88 11 34 35) that went, to the group or to one member, holds where a packet
    /// of a file holds the id of its file (bytes 8 to 40), upper case, in order (GRP-33).
    var named: [String] {
        lock.lock()
        defer { lock.unlock() }
        return namedIds
    }

    /// Members toxcore lists again while it tries to reach them (MED-16): their keys have peers, and its list of the
    /// members of the group (MembersTox's peers) has them not.
    var unconfirmed: [MembersTox.Peer] {
        get {
            lock.lock()
            defer { lock.unlock() }
            return unconfirmedPeers
        }
        set {
            lock.lock()
            unconfirmedPeers = newValue
            lock.unlock()
        }
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    /// 0 for a key no member has, as toxcore says; a member it has not confirmed has a peer too.
    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String?, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        guard let key = publicKeyHex else {
            return 0
        }
        return (members.peers + unconfirmed).first { $0.key.caseInsensitiveCompare(key) == .orderedSame }?.peerId ?? 0
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        note(data)
        if let request = Self.requestedFile(in: data) {
            lock.lock()
            asked.insert(request.id)
            lock.unlock()
        }
        return true
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        note(data)
        guard let request = Self.requestedFile(in: data) else {
            do {
                try real.groupSendCustomPrivatePacket(data, groupNumber: groupNumber, peerId: peerId, lossless: lossless)
                return true
            } catch let failure {
                error?.pointee = failure as NSError
                return false
            }
        }
        lock.lock()
        if request.ofHolder {
            askedOfHolders.append((peer: peerId, id: request.id, length: data.count))
        }
        else {
            askedAlone.append((peer: peerId, id: request.id, length: data.count))
        }
        lock.unlock()
        return true
    }

    private func note(_ data: Data) {
        let bytes = [UInt8](data)
        guard bytes.count >= 40, Array(bytes[0 ..< 6]) == [0x66, 0x77, 0x88, 0x11, 0x34, 0x35] else {
            return
        }
        let id = bytes[8 ..< 40].map { String(format: "%02X", $0) }.joined()
        lock.lock()
        namedIds.append(id)
        lock.unlock()
    }

    /// The id of the file a REQUEST (01 14) or a request to a member that holds it (02 54) asks for, upper case, and
    /// whether it is the latter; nil for any other packet.
    private static func requestedFile(in data: Data) -> (id: String, ofHolder: Bool)? {
        let bytes = [UInt8](data)
        guard bytes.count >= 44, (bytes[6] == 0x01 && bytes[7] == 0x14) || (bytes[6] == 0x02 && bytes[7] == 0x54) else {
            return nil
        }
        return (id: bytes[8 ..< 40].map { String(format: "%02X", $0) }.joined(), ofHolder: bytes[6] == 0x02)
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, a folder of the test's own for the files of the group (OCTFileStorageProtocol), and the members hidden
/// here (HiddenMembers).
private final class RecordSource: NSObject {
    private let tox: RecordTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()
    private let chats = HiddenMembers()

    /// The keys of the members hidden here, any case.
    var hidden: Set<String> {
        get {
            return chats.keys
        }
        set {
            chats.keys = Set(newValue.map { $0.uppercased() })
        }
    }

    init(tox: RecordTox, realmManager: OCTRealmManager, folder: String) {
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
        return chats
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

/// The chats submanager as far as the groups submanager asks it whether a member is hidden here (GRP-09,
/// OCTSubmanagerChats isGroupMemberHidden:); the submanager asks it nothing else without asking first whether it can.
private final class HiddenMembers: NSObject {
    /// Upper case.
    var keys: Set<String> = []

    @objc(isGroupMemberHidden:)
    func isGroupMemberHidden(_ key: String?) -> Bool {
        return key.map { keys.contains($0.uppercased()) } ?? false
    }
}

/// The window of a new member's session the history sync asks (OCTNgcGroupHistSyncSessionWindow): its server is
/// `serverPeer`, and its rows are read as the submanager reads them (markNewMemberHistoryRowRead).
private final class RecordSessionWindow: NSObject, OCTNgcGroupHistSyncSessionWindow {
    let session: OCTNewMemberHistorySession
    private let serverPeer: UInt32
    private let server: String
    private weak var groups: OCTSubmanagerGroupsImpl?

    init(session: OCTNewMemberHistorySession, serverPeer: UInt32, server: String, groups: OCTSubmanagerGroupsImpl) {
        self.session = session
        self.serverPeer = serverPeer
        self.server = server
        self.groups = groups
        super.init()
    }

    func sessionWindowAccept(inGroupNumber groupNumber: UInt32, peerId: UInt32, timestamp: UInt64) -> OCTNewMemberHistoryAccept {
        let key = peerId == serverPeer ? server : String(repeating: "0F", count: 32)
        return session.accept(peerKey: key, timestamp: timestamp, now: UInt64(Date().timeIntervalSince1970))
    }

    func sessionWindowFits(inGroupNumber groupNumber: UInt32, bytes: UInt64) -> Bool {
        return session.fits(bytes: bytes)
    }

    func sessionWindowStored(_ message: OCTMessageAbstract, in chat: OCTChat, groupNumber: UInt32, peerId: UInt32,
                             timestamp: UInt64, bytes: UInt64) {
        session.stored(timestamp: timestamp, bytes: bytes)
        groups?.markNewMemberHistoryRowRead(message, in: chat)
    }

    /// A record from the server counts toward its 64 (OCTNewMemberHistoryClient).
    @objc(sessionWindowTakesRecordInGroupNumber:peerId:)
    func sessionWindowTakesRecord(inGroupNumber groupNumber: UInt32, peerId: UInt32) -> Bool {
        return peerId != serverPeer || session.takesRecord()
    }
}
