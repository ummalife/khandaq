// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import UIKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records (02 53) the serves of the history
 send, as Android's GroupFileRecordServer makes them. The cap of one serve, as the serve-cap cases of
 ngc_histsync_vectors.py say, which Android runs too. Which files of the 130 minutes, of the long part of a long
 catch-up after them and of a new member's session get one: signed only over the bytes their signature covers, with
 their tails or withholding them. Where the server of a new member's session (OCTNewMemberHistoryServer) sends each,
 after the end of its row. The signing keys are CryptoKit's, made for one run.
 */
final class GroupFileRecordServeTests: XCTestCase {
    private static let groupId = GroupFileVectors.groupA
    // Keys in the group (named so that gitleaks does not take them for secrets).
    private static let authorKey = Data(repeating: 0xA1, count: 32)
    private static let otherKey = Data(repeating: 0xB2, count: 32)
    private static let selfKey = Data(repeating: 0xC3, count: 32)
    /// A member whose signing key this device never learned.
    private static let writerKey = Data(repeating: 0xD4, count: 32)
    /// The member a serve is for.
    private static let askerKey = Data(repeating: 0x10, count: 32)
    private static let ts = GroupFileVectors.fileTs
    /// A file of many packets: two whole chunks of 36,952 bytes and a part.
    private static let chunked: UInt64 = 2 * 36_952 + 77
    /// The longest tail a BEGIN carries.
    private static let maxTail = 15 + 12_288
    private static let noBytes = GroupFileVectors.sha256(Data())
    /// The group and the new member of the server's serve, as hex.
    private static let chatId = String(repeating: "5A", count: 32)
    private static let askerHex = String(repeating: "10", count: 32)

    private let selfSigner = Curve25519.Signing.PrivateKey()
    private let authorSigner = Curve25519.Signing.PrivateKey()
    private let otherSigner = Curve25519.Signing.PrivateKey()
    private var nextRow = 0
    private var directory: URL?

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - The cap of one serve

    /// serve-cap-* of ngc_histsync_vectors.py: what each file of one serve gets, in the order given, and the numbers of
    /// the cap. Android runs the same cases (GroupFileRecordTest).
    func testTheCapOfAServeIsThatOfTheServeCapCases() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        XCTAssertTrue(vectors.contains("RECORDS_A_SERVE = 64"))
        XCTAssertTrue(vectors.contains("TAILS_A_SERVE = 512 * 1024"))
        XCTAssertTrue(vectors.contains("MAX_TAIL = 15 + 12_288"))
        XCTAssertEqual(Int(kOCTGroupFileRecordsAServe), 64)
        XCTAssertEqual(Int(kOCTGroupFileRecordTailsAServe), 524_288)

        let full = Self.maxTail
        let ts = Self.ts
        var few = Self.served(1, 5_000)
        few += Self.served(1, 0, newest: ts - 60)
        few += Self.served(1, full, newest: ts - 120)
        var withheldAfter = Self.served(43, full)
        withheldAfter += Self.served(1, 1_000, newest: ts - 43 * 60)
        var longSignedOnly = Self.served(2, 5_000, signed: false)
        longSignedOnly += Self.served(1, 5_000, newest: ts - 120, long: true)
        longSignedOnly += Self.served(1, 5_000, newest: ts - 180, signed: false, long: true)
        longSignedOnly += Self.served(1, 5_000, newest: ts - 240, long: true)
        var byTime = Self.served(1, 5_000, newest: ts - 64 * 60)
        byTime += Self.served(64, 5_000)
        var cases: [(name: String, session: Bool, files: [OCTGroupFileRecordCandidate], want: [String])] = []
        cases.append(("serve-cap-few", false, few, ["tail", "bare", "tail"]))
        cases.append(("serve-cap-64-records", false, Self.served(70, 4_000), Self.times(64, "tail", then: 6, "none")))
        cases.append(("serve-cap-512-kib", false, Self.served(64, full), Self.times(42, "tail", then: 22, "withheld")))
        cases.append(("serve-cap-withheld-after", false, withheldAfter, Self.times(42, "tail", then: 2, "withheld")))
        cases.append(("serve-cap-long-signed-only", false, longSignedOnly, ["tail", "tail", "tail", "none", "tail"]))
        cases.append(("serve-cap-by-time", false, byTime, Self.times(1, "none", then: 64, "tail")))
        cases.append(("serve-cap-session", true, few, ["withheld", "bare", "withheld"]))
        cases.append(("serve-cap-session-64", true, Self.served(66, 5_000),
                      Self.times(64, "withheld", then: 2, "none")))
        for (name, session, files, want) in cases {
            XCTAssertTrue(vectors.contains("\"name\": \"\(name)\""), "\(name) is not in ngc_histsync_vectors.py")
            XCTAssertEqual(Self.outcomes(OCTGroupFileRecord.served(files, session: session)), want, name)
        }
        XCTAssertTrue(OCTGroupFileRecord.served([], session: false).isEmpty)
        XCTAssertTrue(OCTGroupFileRecord.served([], session: true).isEmpty)
    }

    // MARK: - The records of a serve

    /// The 130 minutes: a file of many packets, ours or a member's, gets a record, signed when the signature its row
    /// keeps verifies with the key of its author this device knows. Another key, or none, sends it unsigned and dated
    /// by its row, the tail its row keeps with it. A file of one packet, which goes whole too (01 03), gets a signed
    /// one or none. None for the member the serve is for, a file of v2, or one without its id, its author or a name a
    /// record can carry. As Android's
    /// the_130_minutes_send_a_record_in_each_files_place_and_only_a_signed_one_before_a_01_03.
    func testThe130MinutesGiveARecordToEachFileAndOneOfOnePacketOnlySigned() throws {
        let video = try ours("clip.mp4", size: 5_000_000, tail: GroupFileVectors.videoTail, ts: Self.ts)
        let photo = try theirsSigned("photo.jpg", size: Self.chunked, tail: GroupFileVectors.photoTail, ts: Self.ts + 1)
        let unsigned = theirs("notes.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 2)
        // The author's signature under another member's key, and under a key this device does not know.
        let wrongKey = try theirsSigned("c.jpg", author: Self.otherKey, size: Self.chunked,
                                        tail: GroupFileVectors.photoTail, ts: Self.ts + 3)
        let unknownKey = try theirsSigned("d.jpg", author: Self.writerKey, size: Self.chunked,
                                          tail: GroupFileVectors.photoTail, ts: Self.ts + 4)
        // Of one packet: the 01 03 says everything a record not signed would.
        let small = theirs("small.jpg", author: Self.otherKey, size: 20_000, ts: Self.ts + 5)
        let smallSigned = try theirsSigned("v.file.m4a", size: 30_000, tail: Data(), ts: Self.ts + 6)
        let smallOurs = try ours("tiny.png", size: 9_000, tail: Data(), ts: Self.ts + 7)
        let askers = theirs("a.jpg", author: Self.askerKey, size: Self.chunked, ts: Self.ts + 8)
        let v2 = theirs("big.mkv", author: Self.authorKey, size: 300 * 1_024 * 1_024, ts: Self.ts + 9)
        let noId = theirs("x.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 10)
        noId.fileId = Data(repeating: 0x0F, count: 31)
        let noAuthor = theirs("y.pdf", author: Data(), size: 900_000, ts: Self.ts + 11)
        let noName = theirs("z.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 12)
        noName.names = [Data(), Data(repeating: 0x61, count: 256), Data("a\u{0}b".utf8)]

        let plan = planOf([video, photo, unsigned, wrongKey, unknownKey, small, smallSigned, smallOurs, askers, v2,
                           noId, noAuthor, noName], session: false)
        XCTAssertEqual(plan.left, 7)
        for file in [small, askers, v2, noId, noAuthor, noName] {
            XCTAssertNil(file.record, file.fileName)
            XCTAssertNil(plan.takeFile(ofRow: file.rowId), file.fileName)
        }

        var record = try taken(video, from: plan)
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds)
        XCTAssertEqual(record.fileId, video.fileId)
        XCTAssertEqual(record.authorKey, Self.selfKey)
        XCTAssertEqual(record.timestamp, Self.ts)
        XCTAssertEqual(record.authorName, Data("This phone".utf8))
        XCTAssertEqual(record.size, 5_000_000)
        XCTAssertEqual(record.name, Data("clip.mp4".utf8))
        XCTAssertEqual(record.tail, GroupFileVectors.videoTail)
        XCTAssertEqual(record.tailSha256, GroupFileVectors.sha256(GroupFileVectors.videoTail))
        XCTAssertTrue(verifies(record, with: selfSigner.publicKey))
        // Once a serve.
        XCTAssertNil(plan.takeFile(ofRow: video.rowId))

        record = try taken(photo, from: plan)
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertEqual(record.authorKey, Self.authorKey)
        XCTAssertEqual(record.authorName, Data("Author".utf8))
        XCTAssertEqual(record.timestamp, Self.ts + 1)
        XCTAssertEqual(record.tail, GroupFileVectors.photoTail)
        XCTAssertTrue(verifies(record, with: authorSigner.publicKey))

        // Not signed: no hash, no signature, dated by its row.
        for file in [unsigned, wrongKey, unknownKey] {
            record = try taken(file, from: plan)
            XCTAssertEqual(record.flags, 0, file.fileName)
            XCTAssertNil(record.fileSha256, file.fileName)
            XCTAssertNil(record.signature, file.fileName)
            XCTAssertEqual(record.timestamp, file.sentTs, file.fileName)
            XCTAssertEqual(record.name, Data(file.fileName.utf8), file.fileName)
            if file === unsigned {
                XCTAssertEqual(record.tailSha256, Self.noBytes)
                XCTAssertTrue(record.tail.isEmpty)
            }
            else {
                // A signature this device cannot check goes as unsigned, but the tail its row keeps still goes with it.
                XCTAssertEqual(record.tail, GroupFileVectors.photoTail, file.fileName)
                XCTAssertEqual(record.tailSha256, GroupFileVectors.sha256(GroupFileVectors.photoTail), file.fileName)
            }
        }

        record = try taken(smallSigned, from: plan)
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertEqual(record.tailSha256, Self.noBytes)
        XCTAssertTrue(record.tail.isEmpty)
        XCTAssertTrue(verifies(record, with: authorSigner.publicKey))
        record = try taken(smallOurs, from: plan)
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds)
        XCTAssertTrue(verifies(record, with: selfSigner.publicKey))
        XCTAssertEqual(plan.left, 0)
    }

    /// A record is signed only over the name its signature covers: the name its row keeps, or for a file of ours the
    /// name of the file it went from, which its BEGIN carried; never a name a record cannot carry. A signature over
    /// other bytes than its row says sends it unsigned under its row's name; a file of one packet then gets none. As
    /// Android's a_record_goes_signed_only_over_the_bytes_that_were_signed.
    func testARecordIsSignedOnlyOverTheBytesThatWereSigned() throws {
        // Ours, whose name was taken in its folder: its BEGIN went with the name of the file it went from.
        let renamed = try ours("photo.jpg", size: Self.chunked, tail: GroupFileVectors.photoTail, ts: Self.ts,
                               signedName: "photo (1).jpg")
        renamed.names = [Data("photo.jpg".utf8), Data("photo (1).jpg".utf8)]
        // A member's name kept as it came, though it was signed with blanks around it: a record cannot say them.
        let trimmed = try theirsSigned("photo.jpg", size: Self.chunked, tail: GroupFileVectors.photoTail,
                                       ts: Self.ts + 1, signedName: " photo.jpg ")
        let trimmedSmall = try theirsSigned("s.jpg", size: 9_000, tail: Data(), ts: Self.ts + 2, signedName: " s.jpg")
        // Its signature, but another time on its row than the one signed.
        let moved = try theirsSigned("m.jpg", size: Self.chunked, tail: GroupFileVectors.photoTail, ts: Self.ts + 3)
        moved.sigTs += 1
        // Names a record cannot carry, before the one it can: empty, over 255 bytes, with a zero byte.
        let carried = theirs("ok.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 4)
        carried.names = [Data(), Data(repeating: 0x61, count: 256), Data("a\u{0}.pdf".utf8), Data("ok.pdf".utf8)]
        // All 255 bytes of the name field, with no zero after them.
        let longest = try theirsSigned(GroupFileVectors.longName, size: Self.chunked, tail: Data(), ts: Self.ts + 5)

        let plan = planOf([renamed, trimmed, trimmedSmall, moved, carried, longest], session: false)
        XCTAssertEqual(plan.left, 5)
        XCTAssertNil(plan.takeFile(ofRow: trimmedSmall.rowId))

        var record = try taken(renamed, from: plan)
        XCTAssertTrue(record.isSigned)
        XCTAssertEqual(record.name, Data("photo (1).jpg".utf8))
        XCTAssertTrue(verifies(record, with: selfSigner.publicKey))

        record = try taken(trimmed, from: plan)
        XCTAssertFalse(record.isSigned)
        XCTAssertEqual(record.name, Data("photo.jpg".utf8))
        XCTAssertEqual(record.tail, GroupFileVectors.photoTail)

        XCTAssertFalse(try taken(moved, from: plan).isSigned)

        record = try taken(carried, from: plan)
        XCTAssertEqual(record.name, Data("ok.pdf".utf8))

        record = try taken(longest, from: plan)
        XCTAssertTrue(record.isSigned)
        XCTAssertEqual(record.name, Data(GroupFileVectors.longName.utf8))
        XCTAssertEqual(record.name.count, 255)
        XCTAssertTrue(verifies(record, with: authorSigner.publicKey))
        XCTAssertEqual(plan.left, 0)
    }

    /// One serve sends the records of the newest 64 files by their time, the newest with their tails while all of them
    /// stay within 512 KiB, every older one withholding its own, oldest first. Of two files of the same time at the
    /// edge of the cap, the one given last gets it. As Android's
    /// a_serve_sends_the_newest_64_with_their_tails_within_512_KiB_and_the_one_stored_last_first.
    func testAServeSendsTheNewest64WithTheirTailsWithin512KiB() throws {
        var files: [OCTGroupFileRecordFile] = []
        for i in 0 ..< 70 {
            let tail = Data(repeating: UInt8(i), count: Self.maxTail)
            files.append(try theirsSigned("p\(i).jpg", size: Self.chunked, tail: tail, ts: Self.ts + UInt64(i)))
        }
        // Given newest first: the cap goes by time.
        let plan = planOf(files.reversed(), session: false)
        XCTAssertEqual(plan.left, 64)
        let records = try Self.objects(plan.takeFilesLeft()).map { file -> OCTGroupFileRecordPacket in
            return try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(file.record)))
        }
        // Oldest first.
        XCTAssertEqual(records.map { $0.timestamp }, (6 ..< 70).map { Self.ts + UInt64($0) })
        for record in records {
            if Self.ts + 69 - record.timestamp < 42 {
                XCTAssertFalse(record.withheld)
                XCTAssertEqual(record.tail.count, Self.maxTail)
            }
            else {
                XCTAssertTrue(record.withheld)
                XCTAssertTrue(record.tail.isEmpty)
                XCTAssertNotEqual(record.tailSha256, Self.noBytes)
            }
            XCTAssertTrue(verifies(record, with: authorSigner.publicKey))
        }
        XCTAssertEqual(records.filter { !$0.withheld }.count, 42)
        XCTAssertEqual(records.filter { $0.withheld }.count, 22)

        // Two files of the same time at the edge of the cap: the one given last gets the record.
        let first = theirs("first.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts)
        let second = theirs("second.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts)
        let newer = (1 ... 63).map {
            self.theirs("t\($0).pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + UInt64($0))
        }
        let edge = planOf([first, second] + newer, session: false)
        XCTAssertEqual(edge.left, 64)
        XCTAssertNil(edge.takeFile(ofRow: first.rowId))
        XCTAssertNotNil(edge.takeFile(ofRow: second.rowId))
    }

    /// The long part of a long catch-up (docs/NETWORK.md C6 rule 36) sends no bytes of a file: each of its files gets
    /// a signed record or none, one of one packet too, under one cap with the files of the 130 minutes before it. Taken
    /// from the plan, its records make one of their own, oldest first, and those of the 130 minutes stay. As Android's
    /// the_long_catch_up_sends_signed_records_only_under_one_cap_with_the_130_minutes.
    func testTheLongPartOfALongCatchUpSendsSignedRecordsOnlyUnderOneCapWithThe130Minutes() throws {
        let recent = (0 ..< 40).map {
            self.theirs("r\($0).pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 10_000 + UInt64($0))
        }
        var older = try (0 ..< 30).map {
            try self.theirsSigned("o\($0).jpg", size: Self.chunked, tail: Data(), ts: Self.ts + UInt64($0))
        }
        // Unsigned, and of one packet but signed: the catch-up sends no 01 03, so the record goes alone.
        let olderUnsigned = theirs("u.pdf", author: Self.otherKey, size: 900_000, ts: Self.ts + 100)
        let olderSmall = try theirsSigned("s.jpg", size: 9_000, tail: Data(), ts: Self.ts + 101)
        let olderSmallUnsigned = theirs("su.jpg", author: Self.otherKey, size: 9_000, ts: Self.ts + 102)
        older += [olderUnsigned, olderSmall, olderSmallUnsigned]
        for file in older {
            file.longCatchUp = true
        }

        // In the order their rows stand: those of the catch-up first.
        let plan = planOf(older + recent, session: false)
        // 64 in all: the 40 of the 130 minutes, then the newest 24 signed ones of the catch-up.
        XCTAssertEqual(plan.left, 64)
        XCTAssertNil(olderUnsigned.record)
        XCTAssertNil(olderSmallUnsigned.record)
        for (index, file) in older.prefix(30).enumerated() {
            XCTAssertEqual(file.record != nil, index >= 7, "older \(index)")
        }

        let long = plan.takeLongCatchUp()
        XCTAssertEqual(long.left, 24)
        XCTAssertEqual(plan.left, 40)
        let record = try taken(olderSmall, from: long)
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned)
        XCTAssertTrue(verifies(record, with: authorSigner.publicKey))
        let longFiles = Self.objects(long.takeFilesLeft())
        XCTAssertEqual(longFiles.map { $0.rowId }, older[7 ..< 30].map { $0.rowId })
        for file in longFiles {
            let read = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(file.record)), file.fileName)
            XCTAssertTrue(read.isSigned, file.fileName)
        }
        XCTAssertEqual(Self.objects(plan.takeFilesLeft()).map { $0.rowId }, recent.map { $0.rowId })
    }

    /// A new member's session (docs/DESIGN-history-new-members.md rule 9) gives a record to each file of its window it
    /// does not send whole, its tail withheld: a picture, which goes as its preview, a file over 36,701 bytes, a voice
    /// note over 1 MiB. None to a file up to 36,701 bytes, a voice note up to 1 MiB, or the new member's own. Before a
    /// row go the records of the files before it, by their time and then as given. As Android's
    /// a_session_withholds_every_tail_and_sends_records_of_what_it_does_not_send_whole_in_place.
    func testASessionWithholdsEveryTailAndGivesARecordToWhatItDoesNotSendWhole() throws {
        let picture = try theirsSigned("p.jpg", size: Self.chunked, tail: GroupFileVectors.photoTail, ts: Self.ts)
        let video = try ours("v.mp4", size: 5_000_000, tail: GroupFileVectors.videoTail, ts: Self.ts + 10)
        let whole = theirs("w.pdf", author: Self.otherKey, size: 36_701, ts: Self.ts + 20)
        let voice = theirs("a.file.m4a", author: Self.otherKey, size: 1_048_576, ts: Self.ts + 30)
        let longVoice = theirs("b.file.m4a", author: Self.otherKey, size: 1_048_577, ts: Self.ts + 40)
        let document = theirs("d.pdf", author: Self.otherKey, size: 36_702, ts: Self.ts + 50)
        let askers = theirs("mine.pdf", author: Self.askerKey, size: Self.chunked, ts: Self.ts + 60)
        let unknownKey = try theirsSigned("u.jpg", author: Self.writerKey, size: Self.chunked,
                                          tail: GroupFileVectors.photoTail, ts: Self.ts + 70)

        let plan = planOf([picture, video, whole, voice, longVoice, document, askers, unknownKey], session: true)
        XCTAssertEqual(plan.left, 5)
        for file in [whole, voice, askers] {
            XCTAssertNil(file.record, file.fileName)
        }
        XCTAssertTrue(plan.takeFiles(before: picture.place, after: picture.placeAfter).isEmpty)
        let beforeWhole = Self.objects(plan.takeFiles(before: whole.place, after: whole.placeAfter))
        XCTAssertEqual(beforeWhole.map { $0.rowId }, [picture.rowId, video.rowId])
        XCTAssertTrue(plan.takeFiles(before: whole.place, after: whole.placeAfter).isEmpty, "a record went twice")

        var record = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(picture.record)))
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagWithheld)
        XCTAssertTrue(record.tail.isEmpty)
        XCTAssertEqual(record.tailSha256, GroupFileVectors.sha256(GroupFileVectors.photoTail))
        XCTAssertTrue(verifies(record, with: authorSigner.publicKey))
        record = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(video.record)))
        XCTAssertEqual(record.flags,
                       kOCTGroupFileRecordFlagSigned | kOCTGroupFileRecordFlagHolds | kOCTGroupFileRecordFlagWithheld)
        XCTAssertTrue(verifies(record, with: selfSigner.publicKey))

        let left = Self.objects(plan.takeFilesLeft())
        XCTAssertEqual(left.map { $0.rowId }, [longVoice.rowId, document.rowId, unknownKey.rowId])
        for file in [longVoice, document] {
            record = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(file.record)), file.fileName)
            XCTAssertEqual(record.flags, 0, file.fileName)
            XCTAssertEqual(record.tailSha256, Self.noBytes, file.fileName)
        }
        // Not signed, its tail still withheld.
        record = try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(unknownKey.record)))
        XCTAssertEqual(record.flags, kOCTGroupFileRecordFlagWithheld)
        XCTAssertTrue(record.tail.isEmpty)
        XCTAssertEqual(record.tailSha256, GroupFileVectors.sha256(GroupFileVectors.photoTail))
        XCTAssertEqual(plan.left, 0)
    }

    // MARK: - The server of a new member's session

    /// The server sends each record in its file's place among the rows it sends: before the first row after it, a
    /// picture's own right before its preview (02 62), the rest before the end of the serve (02 65), each right after
    /// the end of its row (02 68). A file whose row ended since the answer gets none, and the new member's own none.
    func testTheServerOfASessionSendsEachRecordInItsPlaceAfterItsEnd() throws {
        let world = try makeServer()

        let packets = serve(world)

        XCTAssertEqual(said(packets, in: world),
                       ["answer", "text-1", "record doc.pdf", "text-2", "record pic.jpg", "preview pic.jpg", "text-3",
                        "end late.pdf", "record late.pdf", "end of the serve"])
        let end = try XCTUnwrap(OCTNewMemberHistory.readEnd(packets.last), "the serve did not end with 02 65")
        XCTAssertEqual(end.status, .complete)
        XCTAssertEqual(end.rows, 4, "a record counts as no row")
        for record in packets.compactMap({ OCTGroupFileRecord.read($0) }) {
            XCTAssertEqual(record.flags, 0, "a file with no tail and no signature gets a record of neither")
        }
    }

    /// A record toxcore refuses ten times over stops the serve (rule 23): nothing goes after it but the end, which says
    /// so.
    func testARecordToxcoreRefusesStopsTheServe() throws {
        let world = try makeServer(refusing: "doc.pdf")

        let packets = serve(world)

        XCTAssertEqual(said(packets, in: world), ["answer", "text-1", "end of the serve"])
        let end = try XCTUnwrap(OCTNewMemberHistory.readEnd(packets.last), "the serve did not end with 02 65")
        XCTAssertEqual(end.status, .stopped)
        XCTAssertEqual(end.rows, 1)
    }

    /// docs/GROUP-MODERATION.md rule 37: the server asks of each row again as it goes, on the main thread: a text in
    /// the hop of its packets, the records due before a row once for them all, with the row of a picture's preview, and
    /// the records left at the end. A ban taken during the serve stops the rows and the records of its member that
    /// follow; what went stays, and another member's rows go.
    func testABanTakenDuringAServeStopsTheRowsAndTheRecordsOfItsMemberThatFollow() throws {
        let other = Self.hex(Self.otherKey)
        let third = String(repeating: "3C", count: 32)
        let world = try makeServer(textAuthors: ["text-1": other, "text-2": third, "text-3": other])
        let moderation = ServeModeration()
        let names = world.names
        world.server.servesItemBlock = { _, item in
            moderation.ask("row \(item.messageId)")
            return !moderation.bans(item.authorKey)
        }
        world.server.servedRecordsBlock = { _, files in
            // Read through objects(_:), as the files of a plan are: a Swift array of the files the member that
            // serves them hands over stopped the host at its first file.
            let given = Self.objects(files)
            moderation.ask("records " + given.map { names[$0.fileId] ?? "of another file" }.joined(separator: " "))
            return given.filter { !moderation.bans(Self.hex($0.authorKey)) }
        }
        let send = try XCTUnwrap(world.server.sendBlock)
        world.server.sendBlock = { chatId, peer, packet in
            let sent = send(chatId, peer, packet)
            if packet == Data("text-1".utf8) {
                moderation.ban(other)
            }
            return sent
        }

        let packets = serve(world)

        XCTAssertEqual(said(packets, in: world), ["answer", "text-1", "text-2", "end of the serve"])
        XCTAssertEqual(OCTNewMemberHistory.readEnd(packets.last)?.rows, 2, "a row kept out counted")
        let asks = moderation.asks
        XCTAssertEqual(asks.filter { $0.hasPrefix("row ") }, ["row text-1", "row text-2", "row pic.jpg", "row text-3"],
                       "a row was not asked of as it went")
        let records = asks.filter { $0.hasPrefix("records ") }
        XCTAssertEqual(records.count, 3, "the records due were not asked of once for each place: \(records)")
        XCTAssertEqual(records.first, "records doc.pdf")
        XCTAssertTrue(records.dropFirst().first?.contains("pic.jpg") == true, "\(records)")
        XCTAssertTrue(records.last?.contains("late.pdf") == true, "\(records)")
        XCTAssertEqual(moderation.offMain, 0, "the server asked off the main thread")
    }

    // MARK: - Helpers

    /// What the server asked of the moderation, and the members banned while it serves: a lock of its own, its blocks
    /// run on the main thread and its sends on the queue of the serve.
    private final class ServeModeration {
        private let lock = NSLock()
        private var asked: [String] = []
        private var banned: Set<String> = []
        private var notOnMain = 0

        var asks: [String] {
            lock.lock()
            defer { lock.unlock() }
            return asked
        }

        var offMain: Int {
            lock.lock()
            defer { lock.unlock() }
            return notOnMain
        }

        func ask(_ what: String) {
            lock.lock()
            asked.append(what)
            notOnMain += Thread.isMainThread ? 0 : 1
            lock.unlock()
        }

        func ban(_ key: String) {
            lock.lock()
            banned.insert(key.uppercased())
            lock.unlock()
        }

        func bans(_ key: String) -> Bool {
            lock.lock()
            defer { lock.unlock() }
            return banned.contains(key.uppercased())
        }
    }

    /// A server and what it sent, with the names of the files by their ids and by their ends.
    private struct ServeWorld {
        let server: OCTNewMemberHistoryServer
        let sent: RecordServePackets
        let names: [Data: String]
        let ends: [Data: String]
    }

    /// A server whose profile holds a visible group of three texts, with a document and a picture between them, and
    /// after the last text a file whose row ends, one whose row ended since, and one of the new member's own; each file
    /// with what its record names, none of them signed. `refused`: the file whose record toxcore refuses;
    /// `textAuthors`: the key of the author of each text, by its words, none for the others.
    private func makeServer(refusing refused: String? = nil, textAuthors: [String: String] = [:]) throws -> ServeWorld {
        var settings: [String: String] = [:]
        let store = OCTNewMemberHistoryStore(get: { settings[$0] },
                                             set: { key, value in
                                                 settings[key] = value
                                                 return true
                                             },
                                             remove: { settings[$0] = nil },
                                             prefix: { prefix in settings.filter { $0.key.hasPrefix(prefix) } })
        let now = UInt64(Date().timeIntervalSince1970)
        store.joined(chatId: Self.chatId, at: TimeInterval(now) - 10 * 86_400, newMember: false)
        store.choose(visible: true, chatId: Self.chatId)

        var rows: [OCTNewMemberHistoryRow] = []
        var names: [Data: String] = [:]
        var ends: [Data: String] = [:]
        func addText(_ words: String, at time: UInt64) {
            let item = OCTNewMemberHistoryServeItem()
            item.messageId = words
            item.ts = time
            item.authorKey = textAuthors[words] ?? ""
            rows.append(OCTNewMemberHistoryRow(ts: time, text: true, bytes: UInt64(words.utf8.count), filename: nil,
                                               preview: -1, firstHand: true, privateRow: false, deleted: false,
                                               pending: false, hasAuthor: true, tag: item))
        }
        func addFile(_ name: String, at time: UInt64, author: Data, size: UInt64 = 900_000, preview: Int64 = -1,
                     path: String? = nil, end: Data? = nil, expiresMs: Int64 = 0) {
            let file = theirs(name, author: author, size: size, ts: time)
            file.rowId = name
            file.end = end
            file.expiresMs = expiresMs
            names[file.fileId] = name
            if let end = end {
                ends[end] = name
            }
            let item = OCTNewMemberHistoryServeItem()
            item.messageId = name
            item.ts = time
            item.authorKey = Self.hex(author)
            item.authorName = "Other"
            item.filePath = path
            item.fileName = name
            item.fileSize = size
            item.msgIdHex = Self.hex(file.fileId)
            item.recordFile = file
            rows.append(OCTNewMemberHistoryRow(ts: time, text: false, bytes: size, filename: name, preview: preview,
                                               firstHand: true, privateRow: false, deleted: false, pending: false,
                                               hasAuthor: true, tag: item))
        }
        let picturePath = try picture().path
        addText("text-1", at: now - 5 * 3_600)
        addFile("doc.pdf", at: now - 4 * 3_600, author: Self.otherKey)
        addText("text-2", at: now - 3 * 3_600)
        addFile("pic.jpg", at: now - 2 * 3_600, author: Self.otherKey, size: 50_000,
                preview: Int64(kOCTNewMemberHistoryPreviewMax), path: picturePath)
        addText("text-3", at: now - 3_600)
        addFile("late.pdf", at: now - 1_800, author: Self.otherKey, end: Data("end of late.pdf".utf8))
        addFile("gone.pdf", at: now - 1_200, author: Self.otherKey, expiresMs: Int64(now - 1) * 1_000)
        addFile("mine.pdf", at: now - 600, author: Self.askerKey)

        let server = OCTNewMemberHistoryServer(store: store)
        let sent = RecordServePackets()
        let chatId = Self.chatId
        let asker = Self.askerHex
        let byId = names
        let charged = OCTNewMemberHistoryBattery()
        charged.charging = true
        let served = rows
        server.chatIdForGroupNumberBlock = { _ in chatId }
        server.peerKeyBlock = { _, _ in asker }
        server.selfIsObserverBlock = { _ in false }
        server.batteryBlock = { charged }
        server.rowsBlock = { _, _ in served }
        server.packetsBlock = { _, item in [Data(item.messageId.utf8)] }
        server.recordsBlock = { _, peer, files in
            XCTAssertEqual(peer, asker)
            return OCTGroupFileRecordPlan.plan(files: files, groupId: Self.groupId, askerKey: Self.askerKey,
                                               session: true, signingKey: { _ in nil })
        }
        server.sendBlock = { _, _, packet in
            if let refused = refused, let record = OCTGroupFileRecord.read(packet), byId[record.fileId] == refused {
                return false
            }
            sent.add(packet)
            return true
        }
        server.presentBlock = { _, _ in true }
        server.retryDelay = 0.01
        return ServeWorld(server: server, sent: sent, names: names, ends: ends)
    }

    /// Asks the server and waits for its serve to end (02 65); every packet it sent, in order.
    private func serve(_ world: ServeWorld) -> [Data] {
        let now = UInt64(Date().timeIntervalSince1970)
        world.server.handleRequest(OCTNewMemberHistory.requestPacket(session: 0x2853, since: now - 604_800, until: 0,
                                                                     most: 500, flags: 0),
                                   groupNumber: 3, peerId: 4)
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline {
            if let last = world.sent.packets.last, OCTNewMemberHistory.readEnd(last) != nil {
                return world.sent.packets
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTFail("the serve did not end in 10 s")
        return world.sent.packets
    }

    /// What each packet of a serve is, in words.
    private func said(_ packets: [Data], in world: ServeWorld) -> [String] {
        return packets.map { packet in
            if OCTNewMemberHistory.readAnswer(packet) != nil {
                return "answer"
            }
            if let preview = OCTNewMemberHistory.readPreview(packet) {
                return "preview \(preview.filename)"
            }
            if OCTNewMemberHistory.readEnd(packet) != nil {
                return "end of the serve"
            }
            if let record = OCTGroupFileRecord.read(packet) {
                return "record \(world.names[record.fileId] ?? "of another file")"
            }
            if let name = world.ends[packet] {
                return "end \(name)"
            }
            return String(decoding: packet, as: UTF8.self)
        }
    }

    /// A small picture, in a folder of the test's own.
    private func picture() throws -> URL {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("record-serve-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        directory = folder
        let size = CGSize(width: 64, height: 48)
        let jpeg = UIGraphicsImageRenderer(size: size).jpegData(withCompressionQuality: 0.9) { context in
            UIColor(red: 0.2, green: 0.5, blue: 0.3, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        let url = folder.appendingPathComponent("pic.jpg")
        try jpeg.write(to: url)
        return url
    }

    /// The plan of the records of `files` in a serve to the member of askerKey, with the signing keys this device
    /// knows: ours, the author's, and another member's; none of the writer's.
    private func planOf(_ files: [OCTGroupFileRecordFile], session: Bool) -> OCTGroupFileRecordPlan {
        let keys = [Self.selfKey: selfSigner.publicKey.rawRepresentation,
                    Self.authorKey: authorSigner.publicKey.rawRepresentation,
                    Self.otherKey: otherSigner.publicKey.rawRepresentation]
        return OCTGroupFileRecordPlan.plan(files: files, groupId: Self.groupId, askerKey: Self.askerKey,
                                           session: session, signingKey: { keys[$0.authorKey] })
    }

    /// The record of `file`, taken from `plan`, as a reader takes it.
    private func taken(_ file: OCTGroupFileRecordFile, from plan: OCTGroupFileRecordPlan,
                       line: UInt = #line) throws -> OCTGroupFileRecordPacket {
        let taken = try XCTUnwrap(plan.takeFile(ofRow: file.rowId), "\(file.fileName) has no record", line: line)
        XCTAssertTrue(taken === file, line: line)
        return try XCTUnwrap(OCTGroupFileRecord.read(try XCTUnwrap(taken.record, line: line)),
                             "the record of \(file.fileName) does not read back", line: line)
    }

    /// The files a plan hands over, read through NSArray. objcTox is in the app and in this test bundle ("implemented
    /// in both"): the files the test makes are not of the copy of their class that a Swift array of
    /// OCTGroupFileRecordFile checks its elements by, and the test stopped at its first file ("NSArray element failed
    /// to match the Swift Array Element type"). Never cast, as GroupLiveSignatureTests reads what objcTox hands over.
    private static func objects(_ files: [OCTGroupFileRecordFile]) -> [OCTGroupFileRecordFile] {
        let raw = files as NSArray
        return (0 ..< raw.count).map {
            unsafeBitCast(raw.object(at: $0) as AnyObject, to: OCTGroupFileRecordFile.self)
        }
    }

    /// Whether a member that knows `key` takes the signature of `record` (rule 5).
    private func verifies(_ record: OCTGroupFileRecordPacket, with key: Curve25519.Signing.PublicKey) -> Bool {
        guard let sha = record.fileSha256, let signature = record.signature,
              let preimage = OCTGroupFileSignature.preimage(groupId: Self.groupId, authorKey: record.authorKey,
                                                            fileId: record.fileId, timestamp: record.timestamp,
                                                            size: record.size, fileSha256: sha, name: record.name,
                                                            tailSha256: record.tailSha256) else {
            return false
        }
        return key.isValidSignature(signature, for: preimage)
    }

    /// A file of ours as its row keeps it: signed with our key over what its BEGIN or its 01 11 said, its tail among
    /// it, on this device whole.
    private func ours(_ name: String, size: UInt64, tail: Data, ts: UInt64,
                      signedName: String? = nil) throws -> OCTGroupFileRecordFile {
        let file = row(name, author: Self.selfKey, size: size, ts: ts)
        file.ours = true
        file.holds = true
        file.authorName = Data("This phone".utf8)
        try sign(file, by: selfSigner, name: signedName ?? name, tail: tail, ts: ts)
        return file
    }

    /// A member's file whose row keeps the signature `signer` made over what its BEGIN or its 01 11 said (rule 3).
    private func theirsSigned(_ name: String, author: Data = GroupFileRecordServeTests.authorKey, size: UInt64,
                              tail: Data, ts: UInt64, signedName: String? = nil) throws -> OCTGroupFileRecordFile {
        let file = row(name, author: author, size: size, ts: ts)
        try sign(file, by: authorSigner, name: signedName ?? name, tail: tail, ts: ts)
        return file
    }

    /// A member's file whose row keeps no signature.
    private func theirs(_ name: String, author: Data, size: UInt64, ts: UInt64) -> OCTGroupFileRecordFile {
        return row(name, author: author, size: size, ts: ts)
    }

    /// A file of a row of its own, in the place of its time; the row came half a minute after its offer said it was
    /// sent.
    private func row(_ name: String, author: Data, size: UInt64, ts: UInt64) -> OCTGroupFileRecordFile {
        nextRow += 1
        let file = OCTGroupFileRecordFile()
        file.rowId = "row-\(nextRow)"
        file.place = Double(ts)
        file.placeAfter = Double(nextRow)
        var id: [UInt8] = [0xFF]
        id += (1 ... 31).map { UInt8(truncatingIfNeeded: $0 * 7 + nextRow) }
        file.fileId = Data(id)
        file.authorKey = author
        file.authorName = Data("Author".utf8)
        file.size = size
        file.fileName = name
        file.names = [Data(name.utf8)]
        file.sentTs = ts + 30
        return file
    }

    /// What a row keeps of the signature `signer` made over the pre-image of rule 1 with `name`, `tail` and `ts`.
    private func sign(_ file: OCTGroupFileRecordFile, by signer: Curve25519.Signing.PrivateKey, name: String,
                      tail: Data, ts: UInt64) throws {
        let sha = GroupFileVectors.sha256(Data("the bytes of \(file.rowId)".utf8))
        let preimage = try XCTUnwrap(OCTGroupFileSignature.preimage(groupId: Self.groupId, authorKey: file.authorKey,
                                                                    fileId: file.fileId, timestamp: ts, size: file.size,
                                                                    fileSha256: sha, name: Data(name.utf8), tail: tail))
        file.sigTs = Int64(ts)
        file.fileSha256 = sha
        file.signature = try signer.signature(for: preimage)
        file.tailSha256 = GroupFileVectors.sha256(tail)
        file.tail = tail.isEmpty ? nil : tail
    }

    /// serve-cap's served(): `count` files of a serve a minute apart, the newest first, each with a tail of `tail`
    /// bytes.
    private static func served(_ count: Int, _ tail: Int, newest: UInt64 = GroupFileVectors.fileTs, signed: Bool = true,
                               long: Bool = false) -> [OCTGroupFileRecordCandidate] {
        return (0 ..< count).map {
            OCTGroupFileRecordCandidate(timestamp: newest - 60 * UInt64($0), tailLength: UInt(tail), isSigned: signed,
                                        longCatchUp: long)
        }
    }

    /// `count` times `outcome`, then `more` times `next`, as the vectors write them.
    private static func times(_ count: Int, _ outcome: String, then more: Int, _ next: String) -> [String] {
        return Array(repeating: outcome, count: count) + Array(repeating: next, count: more)
    }

    /// What each file got, in the words of the vectors.
    private static func outcomes(_ served: [NSNumber]) -> [String] {
        let words = [OCTGroupFileRecordServed.bare.rawValue: "bare", OCTGroupFileRecordServed.tail.rawValue: "tail",
                     OCTGroupFileRecordServed.withheld.rawValue: "withheld"]
        return served.map { words[$0.intValue] ?? "none" }
    }

    private static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02X", $0) }.joined()
    }
}

/// The packets the server sent, from its queues.
private final class RecordServePackets {
    private let lock = NSLock()
    private var entries: [Data] = []

    var packets: [Data] {
        lock.lock()
        defer { lock.unlock() }
        return entries
    }

    func add(_ packet: Data) {
        lock.lock()
        entries.append(packet)
        lock.unlock()
    }
}
