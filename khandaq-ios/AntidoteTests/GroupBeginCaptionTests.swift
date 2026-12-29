// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the caption a member's BEGIN carries in its fields, and the tail of the
 record of the file, as the groups submanager of objcTox takes it, with a profile of the test's own (GroupTestBed) and
 a stand-in for Tox that keeps every packet it is handed. Its messages are texts of the file's author right after the
 row of the file, at its time plus 1 + j ms, once a row of a file: from the file's author, or from another member only
 in the tail whose hash the row keeps; after the poster of a tail of v1, after a tail of kind 00 and after a BEGIN of
 v2, with the row of a BEGIN that the transfer makes after it. A caption that says nothing writes nothing. Its rows
 take the proof of the row of their file; one another member brought names the author only by the author's signature
 over its tail or by the author's own BEGIN of that tail. A mention of us in them is a mark of the chat list. They are
 never served, never in the outbox and never asked for by their id; they go with their file, and a reaction to one
 goes to the file, the row of their own file when two rows have one id. The members' signing keys are CryptoKit's,
 made for one run.
 */
final class GroupBeginCaptionTests: XCTestCase {
    // Keys in the group, 64 hex digits each (named so that a scan for secrets does not take them for one).
    private static let authorKey = String(repeating: "A17A", count: 16)
    private static let otherKey = String(repeating: "B2B2", count: 16)
    private static let authorPeer: UInt32 = 9
    private static let otherPeer: UInt32 = 11
    /// The bytes of a chunk of a file of v1 (OCTNgcGroupFileTransfer).
    private static let chunkPayload = 37000 - 48
    /// A file in chunks: two whole chunks and a part.
    private static let chunked = 2 * chunkPayload + 77
    private static let caption = ["The sea this morning", "Look"]

    /// The history-signing key of the author, made for this run and never written anywhere.
    private let authorSigner = Curve25519.Signing.PrivateKey()

    private var beds: [GroupTestBed] = []
    /// The submanagers and their data sources, which they hold weakly.
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - A caption in a BEGIN

    /// The author's BEGIN of v1 of a photo in chunks, with its poster and a caption of two messages after it, makes the
    /// row of the file (it waits for a tap) and a text of the author for each message right after it: at its time plus
    /// 1 and 2 ms, with no id of its own, the mark of its file on each and the hash of the tail they came in on the
    /// file. The rows name their author as the file does, and the one that mentions us is a mark of the chat list.
    func testTheCaptionOfAMembersBeginIsTheirTextsRightAfterTheFile() throws {
        ChatBadgeBook.installRules()
        let world = try start()
        downloads(false, in: world)
        let selfKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group).uppercased()
        let mention = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: selfKey, handle: "Karim")])
            + "@Karim look"
        let tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField([Self.caption[0], mention])
        let shared = Self.file(0x21, name: "IMG_2041.jpg", count: Self.chunked, tail: tail)

        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)

        let row = try XCTUnwrap(rowOf(shared, in: world), "the BEGIN made no row")
        let rows = try captionRows(of: shared, in: world)
        XCTAssertEqual(rows.map { $0.messageText?.text }, [Self.caption[0], mention])
        XCTAssertEqual(row.messageFile?.beginCaptionTail, GroupFileVectors.sha256(tail))
        XCTAssertNil(row.beginCaptionOf)
        for (index, caption) in rows.enumerated() {
            let what = "message \(index + 1)"
            XCTAssertEqual(caption.beginCaptionOf, row.uniqueIdentifier, what)
            let after = Double(index + 1) / 1000
            XCTAssertEqual(caption.dateInterval, row.dateInterval + after, accuracy: 0.000_01, what)
            XCTAssertEqual(caption.sortTimestamp, row.sortTimestamp + after, accuracy: 0.000_01, what)
            XCTAssertEqual(caption.messageText?.messageId, 0, what)
            XCTAssertFalse(caption.isOutgoing(), what)
            XCTAssertFalse(caption.groupHistorySync, what)
            XCTAssertFalse(caption.groupPrivateMessage, what)
            XCTAssertFalse(caption.groupPendingSend, what)
            XCTAssertEqual(caption.groupSenderPeerId, row.groupSenderPeerId, what)
            XCTAssertEqual(caption.groupPrivatePeerPubkey?.uppercased(), Self.authorKey, what)
            XCTAssertTrue(world.api.isGroupMessageAttributable(caption, in: world.bed.chat), what)
            XCTAssertTrue(BeginCaptionRows.isRow(caption), what)
            XCTAssertEqual(BeginCaptionRows.file(of: caption)?.uniqueIdentifier, row.uniqueIdentifier, what)
        }
        XCTAssertTrue(BeginCaptionRows.tookCaption(row))
        XCTAssertEqual(BeginCaptionRows.rows(of: row).map { $0.uniqueIdentifier }, rows.map { $0.uniqueIdentifier })
        let plain = try XCTUnwrap(rows.first, "no row of the caption")
        let mentioning = try XCTUnwrap(rows.dropFirst().first, "no second row of the caption")
        XCTAssertEqual(try badges(of: mentioning, in: world.bed), 1, "the mention of us is no mark of the chat list")
        XCTAssertEqual(try badges(of: plain, in: world.bed), 0)
    }

    /// The row of a BEGIN the downloads setting takes is made after the BEGIN went to the transfer, as its offer
    /// comes or once the transfer took it: it takes the caption that waited for it as it is made, and the BEGIN the
    /// transfer takes after it writes nothing more.
    func testTheRowMadeAfterItsBeginTakesTheCaptionThatWaited() throws {
        let world = try start()
        downloads(true, in: world)
        let shared = Self.file(0x22, name: "IMG_2042.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))

        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)
        // The transfer took it once its row has the path the bytes come to.
        XCTAssertTrue(Self.within(seconds: 10) {
            !(self.rowOf(shared, in: world)?.messageFile?.internalFilePath ?? "").isEmpty
        }, "the BEGIN made no row the transfer took")
        XCTAssertEqual(rowsOf(shared, in: world).count, 1)
        XCTAssertEqual(rowOf(shared, in: world)?.messageFile?.fileType, .loading)
        XCTAssertEqual(try captionRows(of: shared, in: world).map { $0.messageText?.text }, Self.caption)
    }

    /// A tail of kind 00, of a file with no picture, carries the text sent with it after its header; a BEGIN of v2,
    /// after its 355 bytes, the hash being that of every byte after them.
    func testATailOfKind00AndABeginOfV2CarryTheirCaptions() throws {
        let world = try start()
        downloads(false, in: world)
        var none = Data("KQM".utf8)
        none.append(contentsOf: [0x01, kOCTBeginTailKindNone])
        none.append(Data(count: 10))
        let document = Self.file(0x23, name: "notes.pdf", count: Self.chunked,
                                 tail: none + BeginCaptionFieldsTests.captionField(["The lesson at nine"]))
        deliver(Self.begin(of: document), from: Self.authorPeer, in: world)
        XCTAssertNotNil(rowOf(document, in: world), "the BEGIN of kind 00 made no row")
        XCTAssertEqual(try captionRows(of: document, in: world).map { $0.messageText?.text }, ["The lesson at nine"])

        let fileId = Data(repeating: 0x24, count: 32)
        let size = UInt64(LargeFileRules.v1GroupCapBytes) + 1
        var beginV2 = OCTLargeFileRules.beginV2(msgId: fileId, name: "course.mp4", size: size,
                                                fileSha256: Data(repeating: 0x07, count: 32),
                                                noticeHash: Data(repeating: 0x08, count: 8), flags: 0)
        XCTAssertEqual(beginV2.count, Int(kOCTLargeFileBeginV2Length))
        beginV2.append(BeginCaptionFieldsTests.captionField(["The whole course"]))
        let course = SharedFile(fileId: fileId, name: "course.mp4", bytes: Data(), tail: Data())
        deliver(beginV2, from: Self.authorPeer, in: world)
        let row = try XCTUnwrap(rowOf(course, in: world), "the BEGIN of v2 made no row")
        XCTAssertEqual(try captionRows(of: course, in: world).map { $0.messageText?.text }, ["The whole course"])
        XCTAssertEqual(row.messageFile?.beginCaptionTail,
                       GroupFileVectors.sha256(beginV2.subdata(in: Int(kOCTLargeFileBeginV2Length) ..< beginV2.count)))
    }

    /// A file takes a caption once: the author's BEGIN of it again, with another caption, writes nothing more. A
    /// caption that says nothing (15 messages) writes nothing and leaves the file free to take the next one.
    func testAFileTakesACaptionOnceAndOneThatSaysNothingWritesNothing() throws {
        let world = try start()
        downloads(false, in: world)
        let shared = Self.file(0x25, name: "IMG_2043.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)
        var again = shared
        again.tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(["Another caption"])
        deliver(Self.begin(of: again), from: Self.authorPeer, in: world)
        XCTAssertEqual(try captionRows(of: shared, in: world).map { $0.messageText?.text }, Self.caption)
        XCTAssertEqual(rowOf(shared, in: world)?.messageFile?.beginCaptionTail, GroupFileVectors.sha256(shared.tail))

        let fifteen = Array(repeating: "x", count: 15)
        var silent = Self.file(0x26, name: "IMG_2044.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(fifteen))
        deliver(Self.begin(of: silent), from: Self.authorPeer, in: world)
        XCTAssertNotNil(rowOf(silent, in: world), "the BEGIN made no row")
        XCTAssertEqual(try captionRows(of: silent, in: world).count, 0, "a caption of 15 messages wrote rows")
        XCTAssertNil(rowOf(silent, in: world)?.messageFile?.beginCaptionTail)
        silent.tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(["Fourteen at most"])
        deliver(Self.begin(of: silent), from: Self.authorPeer, in: world)
        XCTAssertEqual(try captionRows(of: silent, in: world).map { $0.messageText?.text }, ["Fourteen at most"])
    }

    /// The row of the history of the author's file, whose record withheld its tail, takes a caption from another
    /// member's BEGIN of the file only in the tail the author signed: a BEGIN of other words writes nothing on it, the
    /// one of the signed tail writes the caption under that member, and its rows name their author as the file does.
    func testAnotherMembersBeginWritesTheCaptionOnlyInTheTailTheAuthorSigned() throws {
        let world = try start()
        downloads(false, in: world)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let shared = Self.file(0x28, name: "IMG_2046.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        serve(try record(of: shared, ts: ts, signer: authorSigner, in: world.bed, withheld: true), from: Self.otherPeer,
              in: world)
        let row = try XCTUnwrap(historyRowOf(shared, in: world), "the record made no row")
        XCTAssertEqual(row.messageFile?.fileTailSha256, GroupFileVectors.sha256(shared.tail))
        XCTAssertEqual(try historyCaptionRows(of: shared, in: world).count, 0, "a withheld tail brought a caption")

        var other = shared
        other.tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(["Other words"])
        deliver(Self.begin(of: other), from: Self.otherPeer, in: world)
        XCTAssertNil(row.messageFile?.beginCaptionTail, "a BEGIN of another tail wrote a caption on the author's file")
        XCTAssertEqual(try historyCaptionRows(of: shared, in: world).count, 0)

        deliver(Self.begin(of: shared), from: Self.otherPeer, in: world)
        let rows = try historyCaptionRows(of: shared, in: world)
        XCTAssertEqual(rows.map { $0.messageText?.text }, Self.caption)
        XCTAssertEqual(row.messageFile?.beginCaptionTail, GroupFileVectors.sha256(shared.tail))
        for caption in rows {
            XCTAssertEqual(caption.messageText?.groupSenderPubkey?.uppercased(), Self.authorKey)
            XCTAssertEqual(caption.groupRelayerPubkey?.uppercased(), Self.otherKey)
            XCTAssertTrue(world.api.isGroupMessageAttributable(caption, in: world.bed.chat),
                          "a row of a caption in the signed tail names nobody")
        }
    }

    /// Two rows of one id, the author's and the one another member's BEGIN with the id of the author's file made, each
    /// take the caption of their own BEGIN: the rows of each name their own file, a reaction to one goes to its own
    /// file, and a file deleted here takes its own caption alone.
    func testTwoRowsOfOneIdTakeACaptionEach() throws {
        let world = try start()
        downloads(false, in: world)
        let shared = Self.file(0x29, name: "IMG_2047.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        var claimed = shared
        claimed.tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(["Not the same file"])
        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)
        deliver(Self.begin(of: claimed), from: Self.otherPeer, in: world)

        let rows = rowsOf(shared, in: world)
        XCTAssertEqual(rows.count, 2, "the BEGIN of another member with the id of the file made no row of its own")
        let authors = try XCTUnwrap(rows.first { $0.messageFile?.groupSenderPubkey?.uppercased() == Self.authorKey })
        let others = try XCTUnwrap(rows.first { $0.messageFile?.groupSenderPubkey?.uppercased() == Self.otherKey })
        let authorsCaption = try captionRows(of: authors, in: world)
        let othersCaption = try captionRows(of: others, in: world)
        XCTAssertEqual(authorsCaption.map { $0.messageText?.text }, Self.caption)
        XCTAssertEqual(othersCaption.map { $0.messageText?.text }, ["Not the same file"])
        for caption in authorsCaption {
            XCTAssertEqual(BeginCaptionRows.file(of: caption)?.uniqueIdentifier, authors.uniqueIdentifier)
        }
        let othersFirst = try XCTUnwrap(othersCaption.first, "the other row of the id took no caption")
        XCTAssertEqual(BeginCaptionRows.file(of: othersFirst)?.uniqueIdentifier, others.uniqueIdentifier)
        XCTAssertEqual(BeginCaptionRows.rows(of: others).map { $0.uniqueIdentifier },
                       othersCaption.map { $0.uniqueIdentifier })

        let thumbsUp = "\u{1F44D}"
        world.api.toggleReaction(onGroupMessage: othersFirst, emoji: thumbsUp, in: world.bed.chat)
        XCTAssertTrue(others.reactionsJSON?.contains(thumbsUp) == true, "the reaction went to no file")
        XCTAssertFalse(authors.reactionsJSON?.contains(thumbsUp) == true,
                       "the reaction went to the other row of the id")

        world.api.removeGroupMessages([others], in: world.bed.chat)
        XCTAssertEqual(rowsOf(shared, in: world).count, 1)
        XCTAssertTrue(othersCaption.allSatisfy { $0.isInvalidated }, "the rows of the caption outlived their file")
        XCTAssertEqual(try captionRows(of: authors, in: world).map { $0.messageText?.text }, Self.caption,
                       "the other row of the id took the author's caption with it")
    }

    /// A caption another member brought in the tail of a record nobody proved names the author only when the author's
    /// own BEGIN carries that tail. The author's 01 11, which names the row of its file and says nothing of a tail,
    /// leaves the caption nobody's; the author's BEGIN of the same tail names it, relayed by the author now; one of
    /// another caption names the file alone. Either writes no caption.
    func testACaptionAnotherMemberBroughtNamesTheAuthorOnlyByTheAuthorsOwnTail() throws {
        let world = try start()
        downloads(false, in: world)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let claim = BeginCaptionFieldsTests.captionField(["Not the author's words"])

        let small = Self.file(0x51, name: "IMG_2071.jpg", count: 900, tail: GroupFileVectors.photoTail + claim)
        serve(try record(of: small, ts: ts, signer: nil, in: world.bed), from: Self.otherPeer, in: world)
        let smallRow = try XCTUnwrap(rowOf(small, in: world), "the record made no row")
        let smallCaption = try XCTUnwrap(try captionRows(of: smallRow, in: world).first,
                                         "the record brought no caption")
        deliver(Self.single(of: small), from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(smallRow, in: world.bed.chat) },
                      "the author's own 01 11 did not name the row")
        XCTAssertEqual(smallRow.messageFile?.fileTailSha256, GroupFileVectors.sha256(small.tail))
        XCTAssertFalse(world.api.isGroupMessageAttributable(smallCaption, in: world.bed.chat),
                       "the author's 01 11 named a caption another member brought")

        let same = Self.file(0x52, name: "IMG_2072.jpg", count: Self.chunked,
                             tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        serve(try record(of: same, ts: ts, signer: nil, in: world.bed), from: Self.otherPeer, in: world)
        let sameRow = try XCTUnwrap(rowOf(same, in: world), "the record made no row")
        let sameCaption = try captionRows(of: sameRow, in: world)
        XCTAssertEqual(sameCaption.map { $0.messageText?.text }, Self.caption)
        XCTAssertFalse(sameCaption.contains { world.api.isGroupMessageAttributable($0, in: world.bed.chat) })
        deliver(Self.begin(of: same), from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(sameRow, in: world.bed.chat) },
                      "the author's own BEGIN did not name the row")
        for caption in sameCaption {
            XCTAssertTrue(world.api.isGroupMessageAttributable(caption, in: world.bed.chat),
                          "the author's own BEGIN of the same tail did not name the caption")
            XCTAssertEqual(caption.groupRelayerPubkey?.uppercased(), Self.authorKey)
        }
        XCTAssertEqual(try captionRows(of: sameRow, in: world).count, 2, "the author's BEGIN wrote the caption again")

        let other = Self.file(0x53, name: "IMG_2073.jpg", count: Self.chunked, tail: GroupFileVectors.photoTail + claim)
        serve(try record(of: other, ts: ts, signer: nil, in: world.bed), from: Self.otherPeer, in: world)
        let otherRow = try XCTUnwrap(rowOf(other, in: world), "the record made no row")
        let otherCaption = try XCTUnwrap(try captionRows(of: otherRow, in: world).first,
                                         "the record brought no caption")
        var own = other
        own.tail = GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption)
        deliver(Self.begin(of: own), from: Self.authorPeer, in: world)
        XCTAssertTrue(Self.within(seconds: 5) { world.api.isGroupMessageAttributable(otherRow, in: world.bed.chat) },
                      "the author's own BEGIN did not name the row")
        XCTAssertFalse(world.api.isGroupMessageAttributable(otherCaption, in: world.bed.chat),
                       "the author's BEGIN of another caption named the one another member brought")
        XCTAssertEqual(otherCaption.groupRelayerPubkey?.uppercased(), Self.otherKey)
        XCTAssertEqual(try captionRows(of: otherRow, in: world).count, 1, "the author's BEGIN wrote a second caption")
    }

    // MARK: - A caption in the tail of a record

    /// A record its author signed, served by another member, brings the caption in its tail: rows of the history of the
    /// author, under the member who relayed them, that name their author as the row of the file does, the tail being
    /// the one the author signed. A record nobody signed brings them too, and they name nobody, as its file; a record
    /// that withholds its tail brings none.
    func testARecordBringsTheCaptionOfItsTailAndItsRowsTakeTheProofOfTheFile() throws {
        let world = try start()
        downloads(false, in: world)
        try learnSigningKey(of: Self.authorKey, signer: authorSigner.publicKey, in: world.bed)
        let ts = UInt64(Date().timeIntervalSince1970) - 600
        let signed = Self.file(0x31, name: "IMG_2051.jpg", count: 4_000,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        serve(try record(of: signed, ts: ts, signer: authorSigner, in: world.bed), from: Self.otherPeer, in: world)

        let row = try XCTUnwrap(rowOf(signed, in: world), "the record made no row")
        XCTAssertTrue(world.api.isGroupMessageAttributable(row, in: world.bed.chat))
        let rows = try captionRows(of: signed, in: world)
        XCTAssertEqual(rows.map { $0.messageText?.text }, Self.caption)
        for caption in rows {
            XCTAssertTrue(caption.groupHistorySync)
            XCTAssertEqual(caption.messageText?.groupSenderPubkey?.uppercased(), Self.authorKey)
            XCTAssertEqual(caption.groupRelayerPubkey?.uppercased(), Self.otherKey)
            XCTAssertTrue(world.api.isGroupMessageAttributable(caption, in: world.bed.chat),
                          "a row of the caption of a file its author signed names nobody")
        }

        let unsigned = Self.file(0x32, name: "IMG_2052.jpg", count: 4_000,
                                 tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        serve(try record(of: unsigned, ts: ts, signer: nil, in: world.bed), from: Self.otherPeer, in: world)
        let nobodys = try XCTUnwrap(rowOf(unsigned, in: world), "the record made no row")
        XCTAssertFalse(world.api.isGroupMessageAttributable(nobodys, in: world.bed.chat))
        let unproved = try captionRows(of: unsigned, in: world)
        XCTAssertEqual(unproved.count, 2)
        for caption in unproved {
            XCTAssertFalse(world.api.isGroupMessageAttributable(caption, in: world.bed.chat),
                           "a row of the caption of a file nobody proved names its author")
        }

        let withheld = Self.file(0x33, name: "IMG_2053.jpg", count: 4_000,
                                 tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        let withholding = try record(of: withheld, ts: ts, signer: authorSigner, in: world.bed, withheld: true)
        serve(withholding, from: Self.otherPeer, in: world)
        XCTAssertNotNil(rowOf(withheld, in: world), "the record made no row")
        XCTAssertEqual(try captionRows(of: withheld, in: world).count, 0,
                       "a record that withholds its tail brought a caption")
    }

    // MARK: - The rows of a caption

    /// The rows of a caption are never served: not in the 130 minutes, not in a long part (that of a private group,
    /// which reads up to now), not to a new member, not asked for by their id; and never in the outbox of the group,
    /// even marked as waiting there. A member's text beside them is.
    func testTheRowsOfACaptionAreNeverServedNorSent() throws {
        let world = try start()
        downloads(false, in: world)
        let shared = Self.file(0x41, name: "IMG_2061.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)
        let rows = try captionRows(of: shared, in: world)
        XCTAssertEqual(rows.count, 2)
        let text = try memberText("Salam", in: world.bed)
        let realmManager = world.bed.realmManager
        let captionIds = Set(rows.compactMap { $0.uniqueIdentifier })

        // Read as the NSArray they come in: the rows are of the app's copy of the class (OwnCaptionOrderTests).
        let history = realmManager.groupMessagesForHistorySync(in: world.bed.chat) as NSArray
        let served = history.compactMap { ($0 as AnyObject).value(forKey: "uniqueIdentifier") as? String }
        XCTAssertTrue(served.contains(text.uniqueIdentifier ?? "-"), "the 130 minutes do not serve a member's text")
        XCTAssertTrue(captionIds.isDisjoint(with: served), "the 130 minutes serve a row of a caption")
        var packed: [String] = []
        _ = realmManager.groupHistorySyncPackets(forGroupNumber: world.bed.group) { message in
            packed.append(message?.uniqueIdentifier ?? "")
            return Data([0x01])
        }
        XCTAssertTrue(packed.contains(text.uniqueIdentifier ?? "-"))
        XCTAssertTrue(captionIds.isDisjoint(with: packed), "the packets of the 130 minutes serve a row of a caption")
        var newMember: [String] = []
        _ = realmManager.groupNewMemberHistoryRows(forGroupNumber: world.bed.group, since: 0) { message in
            newMember.append(message.uniqueIdentifier ?? "")
            return nil
        }
        XCTAssertTrue(newMember.contains(text.uniqueIdentifier ?? "-"))
        XCTAssertTrue(captionIds.isDisjoint(with: newMember), "a new member's session serves a row of a caption")
        // Asked by a third member, first seen here an hour ago (docs/NETWORK.md rule 74).
        let now = Date().timeIntervalSince1970
        let part = OCTNgcHistoryLongPart(privateAskerPubHex: String(repeating: "C3C3", count: 16), since: 0, now: now,
                                         firstSeen: now - 3_600)
        var walked: [String] = []
        _ = realmManager.groupHistoryLongPart(groupNumber: world.bed.group, part: part) { message in
            walked.append(message.uniqueIdentifier ?? "")
            return true
        }
        XCTAssertTrue(walked.contains(text.uniqueIdentifier ?? "-"), "the long part reads no text of a member")
        XCTAssertTrue(captionIds.isDisjoint(with: walked), "the long part reads a row of a caption")
        let packets: (OCTMessageAbstract) -> [Data] = { _ in [Data([0x01])] }
        XCTAssertFalse(realmManager.historyPackets(ofMessage: text.uniqueIdentifier ?? "", packets: packets).isEmpty)
        for caption in rows {
            let byId = realmManager.historyPackets(ofMessage: caption.uniqueIdentifier ?? "", packets: packets)
            XCTAssertTrue(byId.isEmpty, "a row of a caption is served by its id")
        }

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows + [text] {
            row.groupPendingSend = true
        }
        try realm.commitWriteTransaction()
        let pending = realmManager.pendingGroupMessages(for: world.bed.chat)
        let waiting = (0 ..< pending.count).compactMap {
            (pending.object(at: $0) as AnyObject).value(forKey: "uniqueIdentifier") as? String
        }
        XCTAssertEqual(waiting, [text.uniqueIdentifier ?? "-"], "the outbox holds a row of a caption")
    }

    /// The file deleted here takes the rows of its caption with it; a row of a caption deleted alone leaves its file
    /// and the other rows.
    func testTheRowsOfACaptionGoWithTheirFile() throws {
        let world = try start()
        downloads(false, in: world)
        let first = Self.file(0x42, name: "IMG_2062.jpg", count: Self.chunked,
                              tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        let second = Self.file(0x43, name: "IMG_2063.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        deliver(Self.begin(of: first), from: Self.authorPeer, in: world)
        deliver(Self.begin(of: second), from: Self.authorPeer, in: world)
        XCTAssertEqual(try captionRows(of: first, in: world).count, 2)
        XCTAssertEqual(try captionRows(of: second, in: world).count, 2)

        world.api.removeGroupMessages([try XCTUnwrap(rowOf(first, in: world))], in: world.bed.chat)
        XCTAssertNil(rowOf(first, in: world))
        XCTAssertEqual(try captionRows(of: first, in: world).count, 0, "the rows of the caption outlived their file")

        let alone = try XCTUnwrap(try captionRows(of: second, in: world).first, "the second file took no caption")
        world.api.removeGroupMessages([alone], in: world.bed.chat)
        XCTAssertNotNil(rowOf(second, in: world), "a row of the caption took its file")
        XCTAssertEqual(try captionRows(of: second, in: world).map { $0.messageText?.text }, [Self.caption[1]])
    }

    /// A reaction to a row of a caption is one to its file: the file keeps it, the row none.
    func testAReactionToARowOfACaptionGoesToItsFile() throws {
        let world = try start()
        downloads(false, in: world)
        let shared = Self.file(0x44, name: "IMG_2064.jpg", count: Self.chunked,
                               tail: GroupFileVectors.photoTail + BeginCaptionFieldsTests.captionField(Self.caption))
        deliver(Self.begin(of: shared), from: Self.authorPeer, in: world)
        let row = try XCTUnwrap(rowOf(shared, in: world))
        let caption = try XCTUnwrap(try captionRows(of: shared, in: world).first, "the file took no caption")
        let thumbsUp = "\u{1F44D}"

        world.api.toggleReaction(onGroupMessage: caption, emoji: thumbsUp, in: world.bed.chat)

        XCTAssertTrue(row.reactionsJSON?.contains(thumbsUp) == true, "the file took no reaction")
        XCTAssertFalse(caption.reactionsJSON?.contains(thumbsUp) == true, "the row of the caption took the reaction")
    }

    // MARK: - The world

    private struct World {
        let bed: GroupTestBed
        let tox: CaptionTox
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
        var tail: Data

        /// Upper case, as a row keeps it.
        var idHex: String {
            return fileId.map { String(format: "%02X", $0) }.joined()
        }
    }

    private func start() throws -> World {
        let bed = try GroupTestBed(peerName: "This phone", privacy: .public)
        beds.append(bed)
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: [
                                     MembersTox.Peer(peerId: Self.authorPeer, key: Self.authorKey, name: "Author",
                                                     role: .user, online: true),
                                     MembersTox.Peer(peerId: Self.otherPeer, key: Self.otherKey, name: "Other",
                                                     role: .user, online: true),
                                 ])
        let tox = CaptionTox(members: members)
        let source = CaptionSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept.append(source)
        kept.append(groups)
        return World(bed: bed, tox: tox, groups: groups)
    }

    /// The downloads setting as the app hands it to objcTox: whether a member's file comes by itself now.
    private func downloads(_ comes: Bool, in world: World) {
        let api = world.api
        api.groupFileComesByItself = { _, _, _ in comes }
    }

    private func learnSigningKey(of key: String, signer: Curve25519.Signing.PublicKey, in bed: GroupTestBed) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let now = UInt64(Date().timeIntervalSince1970 * 1000)
        let record = recordClass.init(hskPub: signer.rawRepresentation, firstSeenMs: now - 60_000,
                                      lastSeenMs: now - 1_000)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let rowKey = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: key))
        let value = try XCTUnwrap(directoryClass.encodeRecord(record))
        XCTAssertTrue(bed.realmManager.setNgcValue(value, forKey: rowKey))
    }

    /// The record (02 53) of `shared` by the author at `ts`: signed by `signer`, or by nobody, with its tail or
    /// withholding it.
    private func record(of shared: SharedFile, ts: UInt64, signer: Curve25519.Signing.PrivateKey?, in bed: GroupTestBed,
                        withheld: Bool = false) throws -> Data {
        let authorKey = Data(Self.hexBytes(Self.authorKey))
        let hash = GroupFileVectors.sha256(shared.bytes)
        var signature: Data?
        if let signer = signer {
            let groupId = Data(Self.hexBytes(try bed.tox.groupChatIdHex(forGroupNumber: bed.group)))
            let preimage = try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: groupId, authorKey: authorKey,
                                                                        fileId: shared.fileId, timestamp: ts,
                                                                        size: UInt64(shared.bytes.count),
                                                                        fileSha256: hash, name: Data(shared.name.utf8),
                                                                        tail: shared.tail))
            signature = try signer.signature(for: preimage)
        }
        var flags = signature == nil ? 0 : kOCTGroupFileRecordFlagSigned
        if withheld {
            flags |= kOCTGroupFileRecordFlagWithheld
        }
        return try XCTUnwrap(OCTGroupFileRecord.packet(fileId: shared.fileId, authorKey: authorKey, timestamp: ts,
                                                       authorName: Data("Author".utf8), flags: flags,
                                                       size: UInt64(shared.bytes.count),
                                                       fileSha256: signature == nil ? nil : hash,
                                                       signature: signature, name: Data(shared.name.utf8),
                                                       tailSha256: GroupFileVectors.sha256(shared.tail),
                                                       tail: withheld ? Data() : shared.tail))
    }

    /// A member's live text in the bed's group, as objcTox keeps one, a minute ago.
    private func memberText(_ words: String, in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = 0x0BAD_F00D
        text.groupPeerName = "Other"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = Date().timeIntervalSince1970 - 60
        message.sortTimestamp = message.dateInterval
        message.groupSyncDedupTimestamp = message.dateInterval
        message.groupSenderPeerId = Int32(Self.otherPeer)
        message.groupPrivatePeerPubkey = Self.otherKey.lowercased()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.messageText = text
        bed.realmManager.add(message)
        return message
    }

    /// A packet of `peer` to the group, as toxcore hands it to the submanager.
    private func deliver(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPacketWithGroupNumber: world.bed.group, peerId: peer, data: packet)
    }

    /// A packet of `peer` to us alone, as toxcore hands it to the submanager.
    private func serve(_ packet: Data, from peer: UInt32, in world: World) {
        world.groups.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: world.bed.group, peerId: peer,
                         data: packet)
    }

    /// The first row of `shared` in the group of `world`; nil for none.
    private func rowOf(_ shared: SharedFile, in world: World) -> OCTMessageAbstract? {
        return rowsOf(shared, in: world).first
    }

    /// The rows of `shared` in the group of `world`, by their time, of the app's copy of the class
    /// (OwnCaptionOrderTests says why).
    private func rowsOf(_ shared: SharedFile, in world: World) -> [OCTMessageAbstract] {
        guard let messageClass = try? GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self) else {
            return []
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageFile.groupMsgIdHashHex ==[c] %@",
                                    world.bed.chat.uniqueIdentifier, shared.idHex)
        guard let rows = world.bed.realmManager.objects(with: messageClass, predicate: predicate)?
            .sortedResults(usingKeyPath: "dateInterval", ascending: true) else {
            return []
        }
        return (0 ..< rows.count).map { unsafeBitCast(rows.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The row of the history of `shared` in the group of `world`; nil for none.
    private func historyRowOf(_ shared: SharedFile, in world: World) -> OCTMessageAbstract? {
        return rowsOf(shared, in: world).first { $0.groupHistorySync }
    }

    /// The rows of the caption the first row of `shared` took, in the order of their time; none with no row.
    private func captionRows(of shared: SharedFile, in world: World) throws -> [OCTMessageAbstract] {
        guard let row = rowOf(shared, in: world) else {
            return []
        }
        return try captionRows(of: row, in: world)
    }

    /// The rows of the caption the row of the history of `shared` took, in the order of their time; none with no row.
    private func historyCaptionRows(of shared: SharedFile, in world: World) throws -> [OCTMessageAbstract] {
        guard let row = historyRowOf(shared, in: world) else {
            return []
        }
        return try captionRows(of: row, in: world)
    }

    /// The rows of the caption the row of a file `row` took, in the order of their time.
    private func captionRows(of row: OCTMessageAbstract, in world: World) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "beginCaptionOf == %@", row.uniqueIdentifier ?? "-")
        let rows = try XCTUnwrap(world.bed.realmManager.objects(with: messageClass, predicate: predicate))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0 ..< rows.count).map { unsafeBitCast(rows.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The marks of the chat list on `message` (OCTChatBadge).
    private func badges(of message: OCTMessageAbstract, in bed: GroupTestBed) throws -> Int {
        let badgeClass: AnyClass = try GroupTestBed.appClass("OCTChatBadge", as: AnyClass.self)
        let predicate = NSPredicate(format: "messageUniqueIdentifier == %@", message.uniqueIdentifier ?? "-")
        return Int(try XCTUnwrap(bed.realmManager.objects(with: badgeClass, predicate: predicate)).count)
    }

    /// A member's file of `count` bytes whose id starts with `tag`.
    private static func file(_ tag: UInt8, name: String, count: Int, tail: Data) -> SharedFile {
        var id: [UInt8] = [tag]
        id += (1 ... 31).map { UInt8(truncatingIfNeeded: $0 * 7 + Int(tag)) }
        let bytes = Data((0 ..< count).map { UInt8(truncatingIfNeeded: ($0 * 31 + Int(tag)) % 251) })
        return SharedFile(fileId: Data(id), name: name, bytes: bytes, tail: tail)
    }

    /// The BEGIN of v1 (01 12) the author's peer sends of `shared`, half a minute ago, with its tail after its first
    /// 315 bytes.
    private static func begin(of shared: SharedFile) -> Data {
        var begin = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.append(shared.fileId)
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(Date().timeIntervalSince1970) - 30)))
        var name = Data(shared.name.utf8.prefix(254))
        name.append(Data(count: 255 - name.count))
        begin.append(name)
        begin.append(Data(GroupFileVectors.bigEndian(UInt64(shared.bytes.count))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(chunkPayload))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32((shared.bytes.count + chunkPayload - 1) / chunkPayload))))
        begin.append(shared.tail)
        return begin
    }

    /// The file `shared` in one packet (01 11) of the author's peer, half a minute ago: its id, the name field and its
    /// bytes.
    private static func single(of shared: SharedFile) -> Data {
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x11])
        packet.append(shared.fileId)
        packet.append(Data(GroupFileVectors.bigEndian(UInt32(Date().timeIntervalSince1970) - 30)))
        var name = Data(shared.name.utf8.prefix(254))
        name.append(Data(count: 255 - name.count))
        packet.append(name)
        packet.append(shared.bytes)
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

/// Stands in for OCTTox: the members (MembersTox), a group that is connected, and every custom packet handed to
/// toxcore, to the group or to one member alone, kept in order. Sent from the transfer's queues: locked.
private final class CaptionTox: NSObject {
    let members: MembersTox
    private let lock = NSLock()
    private var sentToGroup: [Data] = []
    private var sentToMembers: [(peer: UInt32, data: Data)] = []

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

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool,
                               error: NSErrorPointer) -> Bool {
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
        lock.unlock()
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, and a folder of the test's own for the files of the group (OCTFileStorageProtocol).
private final class CaptionSource: NSObject {
    private let tox: CaptionTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: CaptionTox, realmManager: OCTRealmManager, folder: String) {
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
