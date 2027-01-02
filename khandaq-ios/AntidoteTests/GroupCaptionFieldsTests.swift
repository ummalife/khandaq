// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the caption of a group file of ours in the fields of its BEGIN, where
/// rule 7 decides for the file as its first BEGIN goes, as iOS writes it behind its switch (OCTGroupCaptionFields): the
/// way taken once a file by the groups submanager on the main thread, asked from the queue that sends; the bytes kept
/// for every BEGIN of the file after it; the marks of the rows and of the file; where the transfer takes the way; and
/// what goes as before. The profiles are of the tests' own; the pace of a transfer never waits.
final class GroupCaptionFieldsTests: XCTestCase {
    private var folder: URL!
    private var beds: [CaptionFieldsBed] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("caption-fields-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        OCTBeginTail.forgetAll()
    }

    override func tearDown() {
        beds = []
        OCTBeginTail.forgetAll()
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - The way, the marks and the bytes kept

    /// Under rule 7 the first BEGIN of a photo carries its caption after its poster, and the way is written with it:
    /// the bytes kept, each row of the caption with the mark of its file and nothing to send, the hash of the bytes on
    /// the file's row; the hold of the rows for the offer goes, so they wake nobody of their own.
    func testUnderRule7APhotoCarriesItsCaptionInItsFirstBeginAndItsMarksAreWrittenWithIt() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2041.jpg", shade: 0.2)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.heldCaption(CaptionValues.caption, of: file)
        XCTAssertEqual(rows.map { bed.groups.isGroupMessageHeld($0) }, [true, true])
        let plain = try CaptionValues.plainBegin(path: path)

        let begin = try XCTUnwrap(bed.begin(plain, path: path), "no BEGIN goes")
        let pictureTail = try XCTUnwrap(OCTBeginTail.tail(path: path, name: "IMG_2041.jpg",
                                                          fileId: CaptionValues.id(CaptionValues.fileHex)))
        XCTAssertEqual(begin, plain.prefix(315) + pictureTail + CaptionValues.field(CaptionValues.caption))
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], CaptionValues.caption)
        XCTAssertEqual(OCTBeginTail.tail(begin: begin)?.kind, .photo, "the photo is no longer drawn as one")

        let kept = begin.subdata(in: min(315, begin.count) ..< begin.count)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .fields)
        XCTAssertEqual(file.messageFile?.beginCaptionTail, GroupFileVectors.sha256(kept))
        XCTAssertEqual(bed.kept(of: file), kept.base64EncodedString())
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [file.uniqueIdentifier, file.uniqueIdentifier])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [false, false], "a row of the caption waits to go")
        XCTAssertEqual(rows.map { bed.groups.isGroupMessageHeld($0) }, [false, false],
                       "a row of the caption is still held for the offer")
        XCTAssertEqual(bed.realmManager.pendingGroupMessages(for: bed.chat).count, 0, "a row of the caption waits")
    }

    /// Every BEGIN after the first carries the bytes kept from it, by their hash: after a restart, with the tails this
    /// run made forgotten and another picture at the file's path, the BEGIN as the transfer makes it again goes with
    /// the same bytes.
    func testEveryBeginAfterTheFirstCarriesTheSameBytesAfterARestartAndAnotherPictureToo() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2042.jpg", shade: 0.3)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        _ = try bed.caption(CaptionValues.caption, of: file)
        let plain = try CaptionValues.plainBegin(path: path)
        let first = try XCTUnwrap(bed.begin(plain, path: path), "no first BEGIN goes")
        XCTAssertEqual(OCTBeginCaption.caption(begin: first)?.texts ?? [], CaptionValues.caption)
        XCTAssertEqual(bed.begin(plain, path: path), first, "a BEGIN after the first goes with other bytes")

        OCTBeginTail.forgetAll()
        _ = try photo(named: "IMG_2042.jpg", shade: 0.8)
        let otherTail = try XCTUnwrap(OCTBeginTail.tail(path: path, name: "IMG_2042.jpg",
                                                        fileId: CaptionValues.id(CaptionValues.fileHex)))
        XCTAssertNotEqual(otherTail, plain.subdata(in: 315 ..< plain.count), "the other picture made the same tail")
        let again = plain.prefix(315) + otherTail
        XCTAssertEqual(bed.begin(again, path: path), first, "a BEGIN made again goes with other bytes")
        let restarted = try bed.restarted()
        beds.append(restarted)
        XCTAssertEqual(restarted.begin(again, path: path), first, "a BEGIN after a restart goes with other bytes")
    }

    /// A BEGIN after the first goes only with the bytes kept when their hash is the one the file's row keeps: none goes
    /// without them, with other bytes, or with what is not Base64; the bytes given back, it goes with them again.
    func testABeginGoesOnlyWithItsKeptBytesAndNoneGoesWithoutThemOrWithOthers() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2043.jpg", shade: 0.4)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        _ = try bed.caption(CaptionValues.caption, of: file)
        let plain = try CaptionValues.plainBegin(path: path)
        let first = try XCTUnwrap(bed.begin(plain, path: path), "no first BEGIN goes")
        let kept = try XCTUnwrap(bed.kept(of: file), "no bytes kept")

        let key = OCTGroupCaptionFields.keptKey(fileRowIdentifier: file.uniqueIdentifier)
        XCTAssertEqual(key, "kqfcap:" + file.uniqueIdentifier)
        bed.realmManager.removeNgcValue(forKey: key)
        XCTAssertNil(bed.begin(plain, path: path), "a BEGIN went without the bytes kept")
        XCTAssertTrue(bed.realmManager.setNgcValue(Data(repeating: 0x5A, count: 40).base64EncodedString(), forKey: key))
        XCTAssertNil(bed.begin(plain, path: path), "a BEGIN went with other bytes")
        XCTAssertTrue(bed.realmManager.setNgcValue("not base64 at all", forKey: key))
        XCTAssertNil(bed.begin(plain, path: path), "a BEGIN went with what is not Base64")
        XCTAssertTrue(bed.realmManager.setNgcValue(kept, forKey: key))
        XCTAssertEqual(bed.begin(plain, path: path), first)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .fields, "the way changed")
    }

    /// A file with no picture, as a voice note, carries its caption in a tail of kind 00 after the 315 bytes of its
    /// BEGIN: no sides, no length, no poster.
    func testAFileWithoutAPictureCarriesItsCaptionInATailOfKind00() throws {
        let bed = try start()
        let path = try written(named: "talk.m4a", count: CaptionValues.size)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        _ = try bed.caption(["The notes of today"], of: file)
        let plain = try CaptionValues.plainBegin(path: path)
        XCTAssertEqual(plain.count, 315, "a voice note has a tail of its own")

        let begin = try XCTUnwrap(bed.begin(plain, path: path), "no BEGIN goes")
        XCTAssertEqual(begin, plain + CaptionValues.kind00Header + CaptionValues.field(["The notes of today"]))
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], ["The notes of today"])
        XCTAssertNil(OCTBeginTail.tail(begin: begin), "a tail of kind 00 says something of the file")
    }

    /// A BEGIN of v2 carries its caption right after its 355 bytes, within the 37,000 of a packet of a file; the bytes
    /// kept are those after its 355.
    func testABeginOfV2CarriesItsCaptionAfterIts355BytesWithin37000() throws {
        let bed = try start()
        let path = try written(named: "course.mp4", count: 1_000)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        _ = try bed.caption(CaptionValues.caption, of: file)
        let plain = OCTLargeFileRules.beginV2(msgId: CaptionValues.id(CaptionValues.fileHex), name: "course.mp4",
                                              size: UInt64(LargeFileRules.v1GroupCapBytes) + 1,
                                              fileSha256: Data(repeating: 0x07, count: 32),
                                              noticeHash: Data(repeating: 0x08, count: 8), flags: 0)
        XCTAssertEqual(plain.count, Int(kOCTLargeFileBeginV2Length))

        let begin = try XCTUnwrap(bed.begin(plain, path: path), "no BEGIN of v2 goes")
        let field = CaptionValues.field(CaptionValues.caption)
        XCTAssertEqual(begin, plain + field)
        XCTAssertLessThanOrEqual(begin.count, Int(kOCTBeginV2MostBytes))
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], CaptionValues.caption)
        XCTAssertEqual(bed.kept(of: file), field.base64EncodedString())
        XCTAssertEqual(file.messageFile?.beginCaptionTail, GroupFileVectors.sha256(field))
    }

    /// The poster gives way to the caption: written again within what the field leaves, or left out, and the tail
    /// stays within 12,303 bytes; the caption is never cut.
    func testThePosterGivesWayToTheCaptionAndTheTailStaysWithin12303Bytes() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2044.jpg", shade: 0.5)
        let full = try XCTUnwrap(OCTBeginTail.tail(path: path, name: "IMG_2044.jpg",
                                                   fileId: CaptionValues.id(CaptionValues.fileHex)))
        let poster = full.count - 15
        XCTAssertGreaterThan(poster, 3, "the photo of the test has no poster")
        // A caption whose field leaves the poster a byte less than it takes.
        let words = CaptionValues.words(fieldLength: 12_288 - max(0, poster - 1))
        let field = CaptionValues.field(words)
        let room = 12_288 - field.count
        XCTAssertGreaterThanOrEqual(room, 0, "the caption of the test has no room")
        XCTAssertLessThan(room, poster, "the caption of the test leaves the poster its room")

        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        _ = try bed.caption(words, of: file)
        let begin = try XCTUnwrap(bed.begin(try CaptionValues.plainBegin(path: path), path: path), "no BEGIN goes")
        XCTAssertLessThanOrEqual(begin.count - 315, Int(kOCTBeginTailMostBytes))
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], words, "the caption was cut")
        let tail = try XCTUnwrap(OCTBeginTail.read(begin: begin), "the tail of the photo says nothing")
        XCTAssertEqual(tail.kind, .photo)
        XCTAssertLessThanOrEqual(tail.poster?.count ?? 0, room)
        XCTAssertEqual(begin.suffix(field.count), field)
    }

    /// Where rule 7 does not decide for the file as its first BEGIN goes, its caption goes as texts, as before: the
    /// BEGIN goes as it was made, the rows wait to go, and the file keeps that way for every BEGIN after it.
    func testWhereRule7DoesNotDecideItsCaptionGoesAsTextsAndItsFileKeepsThatWay() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2045.jpg", shade: 0.6)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.caption(CaptionValues.caption, of: file)
        let plain = try CaptionValues.plainBegin(path: path)

        XCTAssertEqual(bed.begin(plain, path: path, alone: false), plain)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts)
        XCTAssertEqual(file.messageFile?.beginCaptionTail, Data())
        XCTAssertNil(bed.kept(of: file))
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [nil, nil])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [true, true])
        XCTAssertEqual(bed.begin(plain, path: path, alone: true), plain, "a BEGIN after the first took fields")
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts, "the way changed")
    }

    /// A caption of which a row went as a text before the first BEGIN takes no fields: it goes as texts.
    func testACaptionThatWentAsTextsBeforeTheFirstBeginTakesNoFields() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2046.jpg", shade: 0.7)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.caption(CaptionValues.caption, of: file, wentFirst: true)
        let plain = try CaptionValues.plainBegin(path: path)

        XCTAssertEqual(bed.begin(plain, path: path), plain)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts)
        XCTAssertEqual(file.messageFile?.beginCaptionTail, Data())
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [nil, nil])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [false, true])
    }

    /// An album carries its caption in the fields of its last item, under which its rows stand; its other items carry
    /// none, and keep the way of texts.
    func testAnAlbumCarriesItsCaptionInTheFieldsOfItsLastItemAndTheOthersNone() throws {
        let bed = try start()
        let first = CaptionValues.fileDate()
        var items: [(file: OCTMessageAbstract, path: String, hex: String)] = []
        for index in 0 ..< 3 {
            let path = try photo(named: "IMG_205\(index).jpg", shade: 0.2 + 0.2 * Double(index))
            let hex = String(format: "%02x", 0x60 + index) + String(repeating: "5d", count: 31)
            items.append((try bed.ownFile(path: path, hex: hex, date: first + Double(index) * 0.010), path, hex))
        }
        let last = try XCTUnwrap(items.last)
        let rows = try bed.caption(CaptionValues.caption, of: last.file)

        for item in items {
            let plain = try CaptionValues.plainBegin(path: item.path, hex: item.hex)
            let begin = try XCTUnwrap(bed.begin(plain, hex: item.hex, path: item.path), "no BEGIN of an item goes")
            if item.hex == last.hex {
                XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], CaptionValues.caption)
                XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: item.file), .fields)
            }
            else {
                XCTAssertEqual(begin, plain, "an item before the last carries fields")
                XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: item.file), .texts)
            }
        }
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [last.file.uniqueIdentifier, last.file.uniqueIdentifier])
    }

    /// A caption with no room in the fields, as one that came to be so between Send and the first BEGIN, never goes:
    /// its rows keep the mark of their file and wait for nothing, the file's row keeps the way of texts with no bytes,
    /// and the file goes without them.
    func testACaptionWithNoRoomInTheFieldsNeverGoesAndItsFileGoesWithoutThem() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2047.jpg", shade: 0.3)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.caption((1 ... 15).map { "Line \($0)" }, of: file)
        let plain = try CaptionValues.plainBegin(path: path)

        XCTAssertEqual(bed.begin(plain, path: path), plain)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts)
        XCTAssertEqual(file.messageFile?.beginCaptionTail, Data())
        XCTAssertNil(bed.kept(of: file))
        XCTAssertEqual(Set(rows.map { $0.beginCaptionOf ?? "" }), [file.uniqueIdentifier])
        XCTAssertEqual(Set(rows.map { $0.groupPendingSend }), [false], "a row of a caption that did not go waits")
        XCTAssertEqual(bed.realmManager.pendingGroupMessages(for: bed.chat).count, 0)
    }

    /// Under rule 7 a caption written after the first BEGIN of its file went, as the app writes one once its file
    /// settled, does not go (Android's GroupCaptionFields.wentWithout): its rows keep the mark of their file, wait for
    /// nothing and are held for no offer, the file keeps its way, and a BEGIN after it goes as it was made.
    func testUnderRule7ACaptionWrittenAfterItsFilesFirstBeginDoesNotGo() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2050.jpg", shade: 0.15)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let plain = try CaptionValues.plainBegin(path: path)
        XCTAssertEqual(bed.begin(plain, path: path), plain, "the first BEGIN, with no caption yet, went otherwise")
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts)
        // Its first BEGIN went to members alone: rule 7 decided for its send, as its offer keeps it.
        bed.groups.keepRule7Decision(true, ofOwnGroupFile: CaptionValues.fileHex)

        XCTAssertTrue(bed.api.sendGroupCaptionUnderRule7(withParts: CaptionValues.caption,
                                                         ofFileWithMsgIdHex: CaptionValues.fileHex,
                                                         to: bed.chat, wakeAway: false),
                      "the caption went as one rule 7 does not decide for")
        let rows = try bed.ownTexts()
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, CaptionValues.caption, "the caption has other rows")
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [file.uniqueIdentifier, file.uniqueIdentifier],
                       "a row of the caption has not the mark of its file")
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [false, false], "a row of the caption waits to go")
        XCTAssertEqual(rows.map { bed.groups.isGroupMessageHeld($0) }, [false, false],
                       "a row of the caption is held for the offer")
        XCTAssertEqual(bed.realmManager.pendingGroupMessages(for: bed.chat).count, 0, "a row of the caption waits")
        XCTAssertEqual(file.messageFile?.beginCaptionTail, Data(), "the way of the file changed")
        XCTAssertEqual(bed.begin(plain, path: path), plain, "a BEGIN after it took the caption")
    }

    /// The rows of a caption in the fields, and those of one with no room in them, which did not go, are nothing of
    /// ours to go for a push wake while their group is connected (BackgroundActivity.outgoingPending): each is marked
    /// delivered with the way of its file, as a text of ours to the group is once it went.
    func testTheRowsOfACaptionInTheFieldsOrThatDidNotGoAreNothingOfOursToGoForAPushWake() throws {
        let bed = try start()
        bed.connectGroup()
        let manager = CaptionPowerManager(realm: bed.realmManager.realm, groups: bed.api)
        let notes = try written(named: "notes.m4a", count: CaptionValues.size)
        let fields = try bed.ownFile(path: notes, hex: CaptionValues.fileHex)
        let inFields = try bed.caption(["The notes of today"], of: fields)
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager), "a caption that waits is nothing of ours to go")

        XCTAssertNotNil(bed.begin(try CaptionValues.plainBegin(path: notes), path: notes), "no BEGIN goes")
        XCTAssertEqual(inFields.map { $0.beginCaptionOf }, [fields.uniqueIdentifier],
                       "the row of the caption has not the mark of its file")
        guard inFields.allSatisfy({ $0.beginCaptionOf == fields.uniqueIdentifier && !$0.groupPendingSend }) else {
            return
        }
        XCTAssertEqual(inFields.map { $0.messageText?.isDelivered }, [true], "the row in the fields is not delivered")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager),
                       "the row of a caption in the fields is something of ours to go")

        // Fourteen messages of 1,372 bytes: no room in the fields of v1 by their bytes, whatever their count.
        let talk = try written(named: "talk.m4a", count: CaptionValues.size)
        let hex = String(repeating: "6e", count: 32)
        let noRoom = try bed.ownFile(path: talk, hex: hex, date: CaptionValues.fileDate() + 10)
        let words = (0 ..< 14).map {
            String(repeating: String(Character(UnicodeScalar(UInt8(0x61 + $0)))), count: 1_372)
        }
        let didNotGo = try bed.caption(words, of: noRoom)
        XCTAssertTrue(BackgroundActivity.outgoingPending(manager), "a caption that waits is nothing of ours to go")
        let plain = try CaptionValues.plainBegin(path: talk, hex: hex)
        XCTAssertEqual(bed.begin(plain, hex: hex, path: talk), plain, "the file did not go without its caption")
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: noRoom), .texts)
        XCTAssertEqual(Set(didNotGo.map { $0.beginCaptionOf ?? "" }), [noRoom.uniqueIdentifier],
                       "a row of the caption with no room has not the mark of its file")
        XCTAssertEqual(Set(didNotGo.map { $0.messageText?.isDelivered ?? false }), [true],
                       "a row of the caption that did not go is not delivered")
        XCTAssertFalse(BackgroundActivity.outgoingPending(manager),
                       "the row of a caption that did not go is something of ours to go")
    }

    /// The rows of a caption that open each with the block of its topic go in the fields as they are.
    func testACaptionWithTheBlockOfItsTopicGoesInTheFieldsAsItsRowsAre() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2048.jpg", shade: 0.9)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let parts = ForumTopicWriting.open(["The first lesson", "Bring the book"], in: "91afa260d5159acd")
        XCTAssertEqual(parts.map { $0.utf8.count }, [40, 38], "the parts opened with no block")
        _ = try bed.caption(parts, of: file)
        let plain = try CaptionValues.plainBegin(path: path)

        let begin = try XCTUnwrap(bed.begin(plain, path: path), "no BEGIN goes")
        XCTAssertEqual(begin.suffix(CaptionValues.field(parts).count), CaptionValues.field(parts))
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], parts)
    }

    /// A file of ours from before this device first ran with the switch on goes as before: its caption as texts, the
    /// way of texts on its row.
    func testAFileFromBeforeTheSwitchGoesAsBefore() throws {
        let bed = try start()
        let path = try photo(named: "IMG_2049.jpg", shade: 0.4)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.caption(CaptionValues.caption, of: file)
        XCTAssertTrue(bed.realmManager.setNgcValue("\(Int64(file.dateInterval) + 60)", forKey: "kqfcap_since"))
        let plain = try CaptionValues.plainBegin(path: path)

        XCTAssertEqual(bed.begin(plain, path: path), plain)
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .texts)
        XCTAssertEqual(file.messageFile?.beginCaptionTail, Data())
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [true, true])
    }

    /// The queue that sends looks for the answer of the main thread 120 times 25 ms apart at most, and never waits on
    /// the main thread: a main thread busy past that sends no BEGIN, and its answer after it writes nothing; asked on
    /// the main thread, no BEGIN goes, at once; the next BEGIN takes the way.
    func testAWayTheMainThreadDoesNotAnswerInTimeSendsNoBeginAndTheNextBeginTakesItAgain() throws {
        XCTAssertEqual(kOCTGroupCaptionFieldsWayTries, 120)
        XCTAssertEqual(kOCTGroupCaptionFieldsWayPauseMs, 25)
        let bed = try start()
        let path = try photo(named: "IMG_2061.jpg", shade: 0.5)
        let file = try bed.ownFile(path: path, hex: CaptionValues.fileHex)
        let rows = try bed.caption(CaptionValues.caption, of: file)
        let plain = try CaptionValues.plainBegin(path: path)

        // The main thread held until the queue gives up.
        let answered = DispatchSemaphore(value: 0)
        let made = CaptionBox()
        let groups = bed.groups
        let started = Date()
        DispatchQueue.global(qos: .userInitiated).async {
            made.set(groups.ownCaptionBegin(groupNumber: 0, msgIdHex: CaptionValues.fileHex, begin: plain,
                                            filePath: path, alone: true))
            answered.signal()
        }
        XCTAssertEqual(answered.wait(timeout: .now() + 30), .success, "the wait for the main thread did not end")
        XCTAssertGreaterThanOrEqual(Date().timeIntervalSince(started), 2.9, "the queue did not wait 120 times 25 ms")
        XCTAssertNil(made.get(), "a BEGIN went without its way")
        _ = GroupFileTransferBed.within(seconds: 0.5) { false }
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .notTaken, "a way was written after its wait ended")
        XCTAssertEqual(rows.map { $0.beginCaptionOf }, [nil, nil])
        XCTAssertEqual(rows.map { $0.groupPendingSend }, [true, true])

        let onMain = Date()
        XCTAssertNil(groups.ownCaptionBegin(groupNumber: 0, msgIdHex: CaptionValues.fileHex, begin: plain,
                                            filePath: path, alone: true), "a BEGIN went from the main thread")
        XCTAssertLessThan(Date().timeIntervalSince(onMain), 0.5, "the main thread waited")
        XCTAssertEqual(OCTGroupCaptionFields.way(fileRow: file), .notTaken)

        let begin = try XCTUnwrap(bed.begin(plain, path: path), "the next BEGIN took no way")
        XCTAssertEqual(OCTBeginCaption.caption(begin: begin)?.texts ?? [], CaptionValues.caption)
    }

    // MARK: - The bytes kept go with the row

    /// The bytes kept for a file of ours go with its row whichever way the row goes: by itself, and with the other rows
    /// of a clear of its chat; those of another row stay until then.
    func testTheKeptBytesOfAFileGoWithItsRowWhicheverWayTheRowGoes() throws {
        let bed = try start()
        let files = try (0 ..< 3).map { index -> OCTMessageAbstract in
            let hex = String(format: "%02x", 0x70 + index) + String(repeating: "5d", count: 31)
            return try bed.ownFile(path: "/nowhere/IMG_\(index).jpg", hex: hex,
                                   date: CaptionValues.fileDate() + Double(index) * 0.010)
        }
        let keys = files.map { "kqfcap:" + $0.uniqueIdentifier }
        for file in files {
            try bed.keep(Data(repeating: 0x33, count: 64), for: file)
        }
        XCTAssertEqual(bed.keptKeys(), Set(keys))

        bed.realmManager.removeMessages([files[0]])
        XCTAssertEqual(bed.keptKeys(), Set(keys.dropFirst()), "the bytes kept of a row deleted stayed, or others went")
        bed.realmManager.removeAllMessages(in: bed.chat, removeChat: false)
        XCTAssertEqual(bed.keptKeys(), [], "the bytes kept of the rows of a clear stayed")
    }

    /// At a start the bytes kept of rows that went without them are swept, 1,000 at a time at most; those of a file of
    /// ours that is there stay, and so do the other rows of the profile.
    func testAtStartTheKeptBytesOfRowsGoneAreSweptAtMost1000AtATime() throws {
        XCTAssertEqual(kOCTGroupCaptionFieldsSweptMost, 1000)
        let bed = try start()
        let file = try bed.ownFile(path: "/nowhere/IMG_1.jpg", hex: CaptionValues.fileHex)
        try bed.keep(Data(repeating: 0x44, count: 32), for: file)
        var values = [String: String]()
        for index in 0 ..< 1003 {
            values["kqfcap:gone-\(index)"] = "AAAA"
        }
        values["kqgroupfile_private_rule_since"] = "1"
        XCTAssertTrue(bed.realmManager.applyNgcValues(values, removingKeys: []))
        let since = bed.realmManager.ngcValue(forKey: "kqfcap_since")
        XCTAssertNotNil(since)

        XCTAssertEqual(bed.realmManager.sweepOwnCaptionKept(), 1000)
        XCTAssertEqual(bed.keptKeys().count, 4)
        XCTAssertEqual(bed.realmManager.sweepOwnCaptionKept(), 3)
        XCTAssertEqual(bed.keptKeys(), ["kqfcap:" + file.uniqueIdentifier])
        XCTAssertEqual(bed.realmManager.sweepOwnCaptionKept(), 0)
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: "kqfcap_since"), since)
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: "kqgroupfile_private_rule_since"), "1")
    }

    /// Rows of ours of a caption that did not go, which keep the mark of their file, go with the file: at its delete
    /// and at the end its auto-delete gives it. The rows of the caption of a member's file go as before, and a text of
    /// ours after a file of ours with no way taken stays.
    func testOwnRowsThatDidNotGoGoWithTheirFileAtItsDeleteAndAtItsAutoDeleteEnd() throws {
        let bed = try start()
        let book = try GroupTestBed.appClass("OCTAutoDeleteBook", as: OCTAutoDeleteBook.Type.self)
            .init(realmManager: bed.realmManager)
        let sent = Int64(Date().timeIntervalSince1970)

        let ended = try bed.ownFile(path: "/nowhere/IMG_1.jpg", hex: CaptionValues.fileHex)
        let endedRows = try bed.caption(CaptionValues.caption, of: ended)
        try bed.markDidNotGo(endedRows, of: ended)
        book.markOurs(ended, sentSeconds: sent, period: 86_400)
        XCTAssertGreaterThan(ended.autoDeleteExpires, 0)
        XCTAssertEqual(endedRows.map { $0.autoDeleteExpires }, [ended.autoDeleteExpires, ended.autoDeleteExpires],
                       "the rows of a caption that did not go took no end of their file")

        let deleted = try bed.ownFile(path: "/nowhere/IMG_2.jpg", hex: String(repeating: "6d", count: 32),
                                      date: CaptionValues.fileDate() + 1)
        let deletedRows = try bed.caption(CaptionValues.caption, of: deleted)
        try bed.markDidNotGo(deletedRows, of: deleted)
        let waiting = try bed.ownFile(path: "/nowhere/IMG_3.jpg", hex: String(repeating: "7d", count: 32),
                                      date: CaptionValues.fileDate() + 2)
        let waitingRows = try bed.caption(["Mine alone"], of: waiting)
        bed.realmManager.removeMessages([deleted, waiting])
        XCTAssertEqual(deletedRows.map { $0.isInvalidated }, [true, true], "a row of a caption that did not go stayed")
        XCTAssertEqual(waitingRows.map { $0.isInvalidated }, [false], "a text of ours after a file went with it")

        // A member's file and the rows of the caption that came in its BEGIN: an end on its row, and its delete, as
        // before.
        let theirs = try bed.memberFile(date: CaptionValues.fileDate() + 3)
        let theirRows = try bed.memberCaption(["Their words"], of: theirs)
        book.markOurs(theirs, sentSeconds: sent, period: 86_400)
        XCTAssertEqual(theirRows.map { $0.autoDeleteExpires }, [theirs.autoDeleteExpires])
        bed.realmManager.removeMessages([theirs])
        XCTAssertEqual(theirRows.map { $0.isInvalidated }, [true])
    }

    /// Realm keeps empty data apart from nil: the way of texts on a file's row, an empty beginCaptionTail, is never
    /// read as no way taken, after a write, by a query and read back by another instance of the profile.
    func testRealmKeepsEmptyDataApartFromNil() throws {
        let bed = try start()
        let empty = try bed.ownFile(path: "/nowhere/IMG_1.jpg", hex: CaptionValues.fileHex)
        let none = try bed.ownFile(path: "/nowhere/IMG_2.jpg", hex: String(repeating: "6d", count: 32),
                                   date: CaptionValues.fileDate() + 1)
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        empty.messageFile?.beginCaptionTail = Data()
        try realm.commitWriteTransaction()

        XCTAssertEqual(empty.messageFile?.beginCaptionTail, Data(), "empty data was read as nil")
        XCTAssertNil(none.messageFile?.beginCaptionTail)
        let fileClass = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self)
        let byQuery = try XCTUnwrap(bed.realmManager.objects(with: fileClass,
                                                             predicate: NSPredicate(format: "beginCaptionTail != nil")))
        XCTAssertEqual(byQuery.count, 1, "a query told empty data from nil otherwise")

        let reopened = try bed.reopened()
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let both = NSPredicate(format: "uniqueIdentifier IN %@", [empty.uniqueIdentifier, none.uniqueIdentifier])
        let rows = try XCTUnwrap(reopened.objects(with: messageClass, predicate: both))
        var read: [String: Data?] = [:]
        for index in 0 ..< rows.count {
            let row = unsafeBitCast(rows.object(at: index) as AnyObject, to: OCTMessageAbstract.self)
            read[row.uniqueIdentifier] = row.messageFile?.beginCaptionTail
        }
        XCTAssertEqual(read.count, 2)
        XCTAssertEqual(read[empty.uniqueIdentifier] ?? nil, Data(), "empty data read back as nil")
        XCTAssertNil(read[none.uniqueIdentifier] ?? Data([1]), "nil read back as data")
    }

    // MARK: - What the transfer does

    /// With the switch off a BEGIN of ours goes as before, byte for byte: made with its 02 52 before rule 7 is weighed,
    /// alone to each member under rule 7 and to the group where it does not decide; the way is never asked.
    func testWithTheSwitchOffABeginIsAsBeforeAndTheWayIsNeverAsked() throws {
        for decides in [true, false] {
            OCTBeginTail.forgetAll()
            let send = CaptionSendBed(admitting: [CaptionSendBed.a])
            send.rule.deciding = decides
            send.transfer.captionFieldsSendOn = false
            let path = try photo(named: "IMG_2062.jpg", shade: 0.6)
            let plain = try CaptionValues.plainBegin(path: path)
            let what = decides ? "alone" : "to the group"

            let ended = send.send(path)
            XCTAssertEqual(ended?.sent, true, "the send did not go \(what)")
            XCTAssertEqual(send.wayAsked, 0, "the way was asked with the switch off \(what)")
            let went = decides ? send.alone.all.filter { $0.peer == 1 }.map { $0.packet } : send.groupPackets
            XCTAssertEqual(went.first, plain, what)
            XCTAssertEqual(went.prefix(2).map { GroupFileAloneLog.kind(of: $0) }, ["begin", "02 52"], what)
            XCTAssertEqual(send.signedOffers, [plain], "its 02 52 was made of another BEGIN \(what)")
        }
    }

    /// With the switch on, under rule 7 a file of one packet goes as its BEGIN and its one chunk to each member alone,
    /// the BEGIN as the way of its caption says, asked once, and its 02 52 is made of that BEGIN, after the way.
    func testUnderRule7OurFileOfOnePacketCarriesItsCaptionInTheBeginItGoesWith() throws {
        let send = CaptionSendBed(admitting: [CaptionSendBed.a])
        send.transfer.captionFieldsSendOn = true
        let path = try written(named: "hello.m4a", count: CaptionValues.onePacket)
        let plain = try CaptionValues.plainBegin(path: path)
        let withFields = plain + CaptionValues.kind00Header + CaptionValues.field(["Hello all"])
        send.way = { begin, alone in
            alone && begin == plain ? withFields : begin
        }

        let ended = send.send(path)
        XCTAssertEqual(ended?.sent, true, "the send did not go")
        XCTAssertEqual(send.wayAsked, 1, "the way was not asked once")
        let toA = send.alone.all.filter { $0.peer == 1 }.map { $0.packet }
        XCTAssertEqual(toA.first, withFields, "the BEGIN to the member is not the one of the way")
        XCTAssertEqual(send.alone.kinds(to: 1), ["begin", "02 52", "0"])
        XCTAssertEqual(send.alone.kinds(to: 2), [], "the file went to a member the rule does not let it go to")
        XCTAssertEqual(send.signedOffers, [withFields], "the 02 52 was not made of the BEGIN that went")
        XCTAssertEqual(send.groupPackets.count, 0, "a packet went to the group")
    }

    /// With the switch on, where rule 7 does not decide, the way is asked once a member is there, right before the
    /// BEGIN goes to the group; with no answer no BEGIN and no 02 52 goes, and the send ends so that Send again takes
    /// the way again.
    func testWithTheSwitchOnTheWayIsAskedRightBeforeTheBeginGoesAndNoneGoesWithoutIt() throws {
        let send = CaptionSendBed(admitting: [CaptionSendBed.a])
        send.rule.deciding = false
        send.transfer.captionFieldsSendOn = true
        let path = try written(named: "talk.m4a", count: CaptionValues.size)
        let plain = try CaptionValues.plainBegin(path: path)
        send.way = { _, _ in nil }

        let ended = send.send(path)
        XCTAssertEqual(ended?.sent, false, "the send went without its way")
        XCTAssertEqual(send.wayAsked, 1)
        XCTAssertEqual(send.groupPackets.count, 0, "a packet went to the group without the way")
        XCTAssertEqual(send.signedOffers.count, 0, "a 02 52 was made before the way")

        send.way = { begin, alone in
            alone ? nil : begin
        }
        let again = send.send(path)
        XCTAssertEqual(again?.sent, true, "the send again did not go")
        XCTAssertEqual(send.wayAsked, 1)
        XCTAssertEqual(send.groupPackets.first, plain)
        XCTAssertEqual(send.signedOffers, [plain])
    }

    /// Where the way is taken, as the transfer reads: in each place a BEGIN of ours goes, by the send to the group once
    /// a member is there, alone to each member and whole to one that asks, right before it goes and with its 02 52
    /// made after it; never as the BEGIN is made; with the switch off, the 02 52 made before rule 7 is weighed and a
    /// member waited for, as before.
    func testTheWayIsTakenWhereEveryBeginOfOursIsMadeAsTheFirstGoesToAMember() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let source = try String(contentsOf: root.appendingPathComponent(
            "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupFileTransfer.m"), encoding: .utf8)
        let chunked = try XCTUnwrap(CaptionValues.body(of: "- (BOOL)sendChunkedFileAtPath:(NSString *)filePath",
                                                       in: source))
        CaptionValues.assertInOrder(chunked, [
            "NSData *signature = self.captionFieldsSendOn ? nil : [self signatureOfSentContext:sentContext",
            "const BOOL beginsAlone = [self ownSendGoesAlone:targets groupNumber:groupNumber msgIdHex:msgIdHex];",
            "if (! beginsAlone && ! [self awaitMemberOfGroupNumber:groupNumber msgIdHex:msgIdHex error:&noMember]) {",
            "[self takeCaptionWayOfContext:sentContext msgIdHex:msgIdHex alone:NO]",
            "beginPacket = sentContext.beginPacket;",
            "signature = [self signatureOfSentContext:sentContext msgIdHex:msgIdHex];",
            "if (! beginsAlone && ! [self sendPacedPacket:beginPacket groupNumber:groupNumber chatIdHex:chatIdHex",
        ])
        let alone = try XCTUnwrap(CaptionValues.body(of: "- (BOOL)sendOwnBeginOfContext:(OCTNgcSentChunkedFile *)",
                                                     in: source))
        CaptionValues.assertInOrder(alone, [
            "[self takeCaptionWayOfContext:context msgIdHex:msgIdHex alone:YES]",
            "signature = [self signatureOfSentContext:context msgIdHex:msgIdHex];",
            "if (! [self sendPacedPacket:context.beginPacket",
        ])
        let whole = try XCTUnwrap(CaptionValues.body(of: "- (void)sendWholeFileOfContext:(OCTNgcSentChunkedFile *)",
                                                     in: source))
        CaptionValues.assertInOrder(whole, [
            "[self takeCaptionWayOfContext:context msgIdHex:msgIdHex alone:",
            "[self signatureOfSentContext:context msgIdHex:msgIdHex]",
            "[self sendPacedPacket:context.beginPacket",
        ])
        let made = try XCTUnwrap(CaptionValues.body(of: "- (OCTNgcSentChunkedFile *)sentContextOfFileAtPath:",
                                                    in: source))
        XCTAssertFalse(made.contains("takeCaptionWay"), "the way is taken as the BEGIN is made")
        XCTAssertEqual(source.components(separatedBy: "[self takeCaptionWayOfContext:").count - 1, 3,
                       "the way is taken in another place too")
    }

    /// The bytes kept are in no backup of a profile (PROFILE-BACKUP.md): it reads the chats and the messages of the
    /// objects, never the rows of keys of the profile or the bytes kept. KHANDAQ (GRP-37 level 2): the way of a caption
    /// and the mark of its rows, which the rows keep, go in it as captionWay and captionOf (4.7).
    func testTheKeptBytesAreInNoBackup() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let app = root.appendingPathComponent("Antidote")
        let names = try FileManager.default.contentsOfDirectory(atPath: app.path)
            .filter { $0.hasPrefix("ProfileBackup") && $0.hasSuffix(".swift") }.sorted()
        XCTAssertGreaterThanOrEqual(names.count, 7)
        for name in names {
            let text = try String(contentsOf: app.appendingPathComponent(name), encoding: .utf8)
            for word in ["OCTNgcKeyValue", "ngcValue", "kqfcap", "OCTGroupCaptionFields"] {
                XCTAssertFalse(text.contains(word), "\(name) names \(word)")
            }
        }
        let gather = try String(contentsOf: app.appendingPathComponent("ProfileBackupGather.swift"), encoding: .utf8)
        XCTAssertTrue(gather.contains("objects.chats()"))
        XCTAssertTrue(gather.contains("manager.objects.messages(predicate: predicate)"))
    }

    // MARK: - With the switch off, and a file a restore wrote

    /// KHANDAQ (GRP-37 level 2): with the switch off, every BEGIN of our file goes as the transfer made it, whatever way
    /// its row keeps: the way of texts, the fields with their bytes, the fields of a file from before the switch or of a
    /// later one without their bytes, the fields with other bytes, no way taken. Nothing of the profile changes, and the
    /// time this device first ran with the switch on is not written.
    func testWithTheSwitchOffEveryBeginGoesAsItCameWhateverWayItsFileKeeps() throws {
        let bed = try start()
        let hash = Data(repeating: 0x3C, count: 32)
        var files: [(what: String, file: OCTMessageAbstract, path: String, hex: String)] = []
        func ownFile(_ what: String, date: TimeInterval = CaptionValues.fileDate()) throws -> OCTMessageAbstract {
            let index = files.count
            let path = try written(named: "notes-\(index).m4a", count: CaptionValues.onePacket)
            let hex = String(format: "%02x", 0x70 + index) + String(repeating: "6e", count: 31)
            let file = try bed.ownFile(path: path, hex: hex, date: date)
            files.append((what, file, path, hex))
            return file
        }
        let texts = try ownFile("the way of texts")
        try bed.markDidNotGo(try bed.caption(CaptionValues.caption, of: texts), of: texts)
        try bed.keep(Data(repeating: 0x41, count: 40), for: try ownFile("the fields with their bytes"))
        try way(hash, of: try ownFile("the fields of a file from before, no bytes", date: CaptionValues.fileDate() - 86_400),
                in: bed)
        try way(hash, of: try ownFile("the fields of a later file, no bytes"), in: bed)
        let other = try ownFile("the fields with other bytes")
        try bed.keep(Data(repeating: 0x42, count: 40), for: other)
        XCTAssertTrue(bed.realmManager.setNgcValue(Data(repeating: 0x5A, count: 40).base64EncodedString(),
                                                   forKey: "kqfcap:" + other.uniqueIdentifier))
        let waiting = try bed.caption(CaptionValues.caption, of: try ownFile("no way taken"))

        bed.api.groupCaptionFieldsSend = false
        bed.realmManager.removeNgcValue(forKey: "kqfcap_since")
        let ways = files.map { $0.file.messageFile?.beginCaptionTail }
        let keys = bed.keptKeys()
        for one in files {
            let plain = try CaptionValues.plainBegin(path: one.path, hex: one.hex)
            XCTAssertEqual(bed.begin(plain, hex: one.hex, path: one.path), plain, "\(one.what): the BEGIN changed")
        }
        XCTAssertEqual(files.map { $0.file.messageFile?.beginCaptionTail }, ways, "a way changed")
        XCTAssertEqual(bed.keptKeys(), keys, "the bytes kept changed")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqfcap_since"), "the time of the switch was written")
        XCTAssertEqual(waiting.map { $0.groupPendingSend }, [true, true], "a row of the caption no longer waits")
        XCTAssertEqual(waiting.map { $0.beginCaptionOf }, [nil, nil], "a row of the caption took a mark")
    }

    /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, One way a file): a file of ours a restore wrote, with the hash
    /// of the way of its caption and none of its bytes (they are in no backup), keeps no id of the group's file: no BEGIN
    /// of ours is of its row. A BEGIN asked by its id goes as the transfer made it, with the switch on or off, and the
    /// time this device first ran with the switch on is not written by it: the switch keeps that time as it goes on.
    func testABeginByTheIdOfARestoredFileOfOursGoesAsItCameWithTheSwitchOnOrOff() throws {
        let bed = try start()
        let hex = String(repeating: "7a", count: 32)
        let hash = Data(repeating: 0x3C, count: 32)
        let path = try written(named: "restored.m4a", count: CaptionValues.onePacket)
        var fileLine = ProfileBackupRow(content: .file(name: "restored.m4a", size: Int64(CaptionValues.onePacket),
                                                       id: hex.uppercased(), sha256: nil, reply: nil),
                                        timeMs: Int64(CaptionValues.fileDate()) * 1000, ours: true)
        fileLine.state = "delivered"
        var captionLine = ProfileBackupRow(content: .text("At the river", action: false), timeMs: fileLine.timeMs + 1, ours: true)
        captionLine.state = "delivered"
        let file = ProfileBackupRestore.messageObject(of: fileLine, chat: bed.chat, kind: .group, friend: nil,
                                                      keyOfHash: { _ in nil })
        let caption = ProfileBackupRestore.messageObject(of: captionLine, chat: bed.chat, kind: .group, friend: nil,
                                                         keyOfHash: { _ in nil })
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        realm.add(file)
        realm.add(caption)
        file.messageFile?.beginCaptionTail = hash
        caption.beginCaptionOf = file.uniqueIdentifier
        try realm.commitWriteTransaction()
        XCTAssertNil(file.messageFile?.groupMsgIdHashHex, "a restore wrote the id of the group's file")

        let plain = try CaptionValues.plainBegin(path: path, hex: hex)
        for on in [true, false] {
            bed.api.groupCaptionFieldsSend = on
            bed.realmManager.removeNgcValue(forKey: "kqfcap_since")
            XCTAssertEqual(bed.begin(plain, hex: hex, path: path), plain, "switch on \(on): the BEGIN changed")
            XCTAssertEqual(bed.begin(plain, hex: hex.uppercased(), path: path), plain,
                           "switch on \(on): the BEGIN by the id in upper case changed")
            XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqfcap_since"),
                         "switch on \(on): the time of the switch was written")
        }
        XCTAssertEqual(file.messageFile?.beginCaptionTail, hash, "the way changed")
        XCTAssertEqual(caption.beginCaptionOf, file.uniqueIdentifier)
        XCTAssertTrue(bed.keptKeys().isEmpty, "bytes were kept")
    }

    // MARK: - Helpers

    /// The way `tail` on the row of our file `file`, with no bytes kept for it.
    private func way(_ tail: Data, of file: OCTMessageAbstract, in bed: CaptionFieldsBed) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        file.messageFile?.beginCaptionTail = tail
        try realm.commitWriteTransaction()
    }

    private func start() throws -> CaptionFieldsBed {
        let bed = try CaptionFieldsBed(file: folder.appendingPathComponent("profile-\(UUID().uuidString).realm"))
        beds.append(bed)
        return bed
    }

    /// A photo at `name` in the folder of the test: a picture of 1200 by 1600 of its own `shade`, its fine lines making
    /// it many packets long, as a photo of a camera is.
    private func photo(named name: String, shade: Double) throws -> String {
        let size = CGSize(width: 1200, height: 1600)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            for band in 0 ..< 16 {
                let part = CGFloat(band) / 16
                UIColor(hue: CGFloat(shade), saturation: 0.6, brightness: 0.3 + 0.6 * part, alpha: 1).setFill()
                context.fill(CGRect(x: 0, y: size.height * part, width: size.width, height: size.height / 16))
                UIColor(hue: CGFloat(1 - shade), saturation: 0.8, brightness: 0.9 - 0.5 * part, alpha: 1).setFill()
                context.fill(CGRect(x: size.width * part, y: size.height * part, width: 90, height: 90))
            }
            UIColor(white: 1, alpha: 0.35).setFill()
            for row in stride(from: 0, to: Int(size.height), by: 2) {
                context.fill(CGRect(x: 0, y: CGFloat(row), width: size.width, height: 1))
            }
        }
        let path = folder.appendingPathComponent(name).path
        try XCTUnwrap(UIImageJPEGRepresentation(image, 0.9)).write(to: URL(fileURLWithPath: path))
        return path
    }

    /// A file of `count` bytes at `name` in the folder of the test.
    private func written(named name: String, count: Int) throws -> String {
        let path = folder.appendingPathComponent(name).path
        try GroupFileTransferBed.content(count: count, multiplier: 29, offset: 5).write(to: URL(fileURLWithPath: path))
        return path
    }
}

/// What the tests of the caption in the fields share.
private enum CaptionValues {
    /// Our file's id in hex, as the transfer names it.
    static let fileHex = String(repeating: "5d", count: 32)
    static let caption = ["The sea this morning", "\u{41C}\u{43E}\u{440}\u{435} look"]
    /// A file of five chunks and one of one packet.
    static let size = 4 * 36_952 + 1_000
    static let onePacket = 3_000
    /// The 15 bytes of a tail of kind 00: "KQM", version 1, kind 00, no sides, no length, no poster.
    static let kind00Header = Data([0x4B, 0x51, 0x4D, 0x01, 0x00]) + Data(count: 10)

    /// The field of a caption of `texts`, as the vectors write it (BeginCaptionFieldsTests).
    static func field(_ texts: [String]) -> Data {
        return BeginCaptionFieldsTests.captionField(texts)
    }

    /// Messages of letters whose field is `fieldLength` bytes long: of 1,372 bytes, the last of what is left.
    static func words(fieldLength: Int) -> [String] {
        var left = fieldLength - 4
        var words: [String] = []
        while left > 0 {
            var length = min(1_372, left - 2)
            if left - 2 - length > 0 && left - 2 - length < 3 {
                length -= 3
            }
            length = max(1, length)
            let letter = String(Character(UnicodeScalar(UInt8(0x61 + words.count % 26))))
            words.append(String(repeating: letter, count: length))
            left -= 2 + length
        }
        return words
    }

    /// The BEGIN of v1 of our file `hex` at `path` as the transfer makes it: its 315 bytes, a time of 0 here, then the
    /// tail of its picture.
    static func plainBegin(path: String, hex: String = CaptionValues.fileHex) throws -> Data {
        let name = (path as NSString).lastPathComponent
        let attributes = try FileManager.default.attributesOfItem(atPath: path)
        let bytes = try XCTUnwrap(attributes[.size] as? NSNumber, "no size of \(name)").uint64Value
        var begin = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.append(id(hex))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(0))))
        var raw = Data(name.utf8.prefix(255))
        raw.append(Data(count: 255 - raw.count))
        begin.append(raw)
        begin.append(Data(GroupFileVectors.bigEndian(bytes)))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(36_952))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32((bytes + 36_951) / 36_952))))
        return begin + (OCTBeginTail.tail(path: path, name: name, fileId: id(hex)) ?? Data())
    }

    /// A time of a file row of the tests: whole seconds, 5 minutes ago.
    static func fileDate() -> TimeInterval {
        return (Date().timeIntervalSince1970 - 300).rounded(.down)
    }

    /// The bytes of an id in hex.
    static func id(_ hex: String) -> Data {
        let digits = Array(hex.utf8)
        return Data(stride(from: 0, to: digits.count - 1, by: 2).map {
            UInt8(String(decoding: digits[$0 ... $0 + 1], as: UTF8.self), radix: 16) ?? 0
        })
    }

    /// The text of `source` from `head` to the end of its body, a closing brace at the start of a line.
    static func body(of head: String, in source: String) -> String? {
        guard let start = source.range(of: head),
              let close = source.range(of: "\n}\n", range: start.upperBound ..< source.endIndex) else {
            return nil
        }
        return String(source[start.lowerBound ..< close.upperBound])
    }

    static func assertInOrder(_ text: String, _ parts: [String], file: StaticString = #filePath, line: UInt = #line) {
        var from = text.startIndex
        for part in parts {
            guard let found = text.range(of: part, range: from ..< text.endIndex) else {
                XCTFail("not found in its place: \(part)", file: file, line: line)
                return
            }
            from = found.upperBound
        }
    }
}

/// A value one queue sets and another reads.
private final class CaptionBox {
    private let lock = NSLock()
    private var value: Data?

    func set(_ data: Data?) {
        lock.lock()
        value = data
        lock.unlock()
    }

    func get() -> Data? {
        lock.lock()
        defer {
            lock.unlock()
        }
        return value
    }
}

/// A profile of the test's own with a group's chat at number 0 and the groups submanager over it, its switch on, which
/// asks its manager only for the profile: our files and the rows of their captions as the app writes them, and the way
/// of a caption as the transfer asks it, from a queue of its own while the main thread runs.
private final class CaptionFieldsBed {
    let realmManager: OCTRealmManager
    let chat: OCTChat
    let groups: OCTSubmanagerGroupsImpl
    private let source: CaptionFieldsSource
    private let file: URL

    init(file: URL) throws {
        self.file = file
        realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: file, encryptionKey: nil))
        chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 0,
                                                               chatIdHex: String(repeating: "E7", count: 32),
                                                               groupName: "Caption", privacyState: .private))
        source = CaptionFieldsSource(realmManager: realmManager)
        groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        // This device first ran with the switch on a minute before every file of the tests, once a profile.
        if realmManager.ngcValue(forKey: "kqfcap_since") == nil {
            XCTAssertTrue(realmManager.setNgcValue("\(Int64(CaptionValues.fileDate()) - 60)", forKey: "kqfcap_since"))
        }
        api.groupCaptionFieldsSend = true
    }

    /// The groups submanager as the app sees it.
    var api: OCTSubmanagerGroups {
        return groups as AnyObject as! OCTSubmanagerGroups
    }

    /// The group reads as connected to what asks it (isGroupConnectedForChat:), as for a push wake.
    func connectGroup() {
        source.tox = CaptionFieldsTox()
    }

    /// The group reads to what asks it as `tox` answers, as rule 7 reads its privacy (OCTCaptionRoomTests).
    func readGroup(from tox: NSObject) {
        source.tox = tox
    }

    /// Our texts in the chat, in the order of their times.
    func ownTexts() throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil"
                                        + " AND messageText != nil", chat.uniqueIdentifier)
        let texts = try XCTUnwrap(realmManager.objects(with: messageClass, predicate: predicate))
        return (0 ..< texts.count)
            .map { unsafeBitCast(texts.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
            .sorted { $0.dateInterval < $1.dateInterval }
    }

    /// The same profile as the app opens it again: a groups submanager of its own over a new one of its file.
    func restarted() throws -> CaptionFieldsBed {
        return try CaptionFieldsBed(file: file)
    }

    /// Another instance of the profile on its file, as at a start of the app.
    func reopened() throws -> OCTRealmManager {
        return try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: file, encryptionKey: nil))
    }

    /// Our file at `path` with the id `hex`, dated `date`, as the row of its send is written.
    func ownFile(path: String, hex: String, date: TimeInterval = CaptionValues.fileDate()) throws
        -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = (path as NSString).lastPathComponent
        file.internalFilePath = path
        file.fileType = .loading
        file.groupMsgIdHashHex = hex
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageFile = file
        try add([message])
        return message
    }

    /// A member's file, as the row of its BEGIN is written.
    func memberFile(date: TimeInterval) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "IMG_7001.jpg"
        file.fileType = .waitingConfirmation
        file.groupMsgIdHashHex = String(repeating: "C4", count: 32)
        file.groupSenderPubkey = String(repeating: "A17A", count: 16)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 9
        message.messageFile = file
        try add([message])
        return message
    }

    /// The rows of the caption that came in the fields of a BEGIN of the member's file `file`, as the profile writes
    /// them.
    func memberCaption(_ texts: [String], of file: OCTMessageAbstract) throws -> [OCTMessageAbstract] {
        let written = realmManager.addBeginCaption(texts: texts, ofFileRow: file, in: chat,
                                                   tailSha256: Data(repeating: 0x5A, count: 32),
                                                   authorKeyHex: String(repeating: "A17A", count: 16),
                                                   relayerKeyHex: nil) as NSArray
        XCTAssertEqual(written.count, texts.count, "the rows of the member's caption were not written")
        // Rows of the app's copy of the class, read as the NSArray they come in.
        return written.map { unsafeBitCast($0 as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The rows of our caption `texts` under `file`, 1 + j ms after it, the first a caption, as a send writes them:
    /// each waits to go; with `wentFirst` the first went as a text already.
    func caption(_ texts: [String], of file: OCTMessageAbstract, wentFirst: Bool = false) throws
        -> [OCTMessageAbstract] {
        let fileMs = Int64((file.dateInterval * 1000).rounded())
        var rows: [OCTMessageAbstract] = []
        for (index, words) in texts.enumerated() {
            let went = wentFirst && index == 0
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = words
            text.isDelivered = went
            text.messageId = went ? 41 : 0
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.uniqueIdentifier = UUID().uuidString
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = TimeInterval(fileMs + 1 + Int64(index)) / 1000
            message.sortTimestamp = message.dateInterval
            message.isCaption = index == 0
            message.groupPendingSend = !went
            message.messageText = text
            rows.append(message)
        }
        try add(rows)
        return rows
    }

    /// The same written by the groups submanager, as the app writes the caption of the last file of a Send: held for
    /// the offer of that file.
    func heldCaption(_ texts: [String], of file: OCTMessageAbstract) throws -> [OCTMessageAbstract] {
        groups.setValue(NSNumber(value: Int64((file.dateInterval * 1000).rounded())), forKey: "heldGroupCaptionFileMs")
        let identifiers = api.addHeldGroupCaption(withParts: texts, to: chat) ?? []
        groups.setValue(nil, forKey: "heldGroupCaptionFileMs")
        XCTAssertEqual(identifiers.count, texts.count, "the rows of the caption were not written")
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        return identifiers.compactMap { identifier -> OCTMessageAbstract? in
            let byIdentifier = NSPredicate(format: "uniqueIdentifier == %@", identifier)
            guard let found = realmManager.objects(with: messageClass, predicate: byIdentifier), found.count == 1 else {
                return nil
            }
            return unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
        }
    }

    /// The bytes `kept` for the BEGINs of our file `file`, kept with the way of the fields on its row, as a way writes
    /// them.
    func keep(_ kept: Data, for file: OCTMessageAbstract) throws {
        XCTAssertTrue(realmManager.setNgcValue(kept.base64EncodedString(), forKey: "kqfcap:" + file.uniqueIdentifier))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        file.messageFile?.beginCaptionTail = GroupFileVectors.sha256(kept)
        try realm.commitWriteTransaction()
    }

    /// `rows` of the caption of our file `file` with the marks of a caption that did not go, as a way writes them.
    func markDidNotGo(_ rows: [OCTMessageAbstract], of file: OCTMessageAbstract) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            row.beginCaptionOf = file.uniqueIdentifier
            row.groupPendingSend = false
        }
        file.messageFile?.beginCaptionTail = Data()
        try realm.commitWriteTransaction()
    }

    /// The bytes kept for our file `file`, in Base64, as the profile keeps them.
    func kept(of file: OCTMessageAbstract) -> String? {
        return realmManager.ngcValue(forKey: "kqfcap:" + file.uniqueIdentifier)
    }

    /// The keys of every bytes kept.
    func keptKeys() -> Set<String> {
        return Set(realmManager.ngcValues(withKeyPrefix: "kqfcap:").keys)
    }

    /// What the groups submanager sends as the BEGIN `begin` of our file `hex` at `path`, asked as the transfer asks
    /// it, on a queue of its own while the main thread runs; nil for none.
    func begin(_ begin: Data, hex: String = CaptionValues.fileHex, path: String, alone: Bool = true) -> Data? {
        let made = CaptionBox()
        let done = DispatchSemaphore(value: 0)
        let groups = self.groups
        DispatchQueue.global(qos: .userInitiated).async {
            made.set(groups.ownCaptionBegin(groupNumber: 0, msgIdHex: hex, begin: begin, filePath: path, alone: alone))
            done.signal()
        }
        let ended = GroupFileTransferBed.within(seconds: 30) {
            done.wait(timeout: .now()) == .success
        }
        XCTAssertTrue(ended, "the way was not taken in 30 s")
        return made.get()
    }

    private func add(_ rows: [OCTMessageAbstract]) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            realm.add(row)
        }
        try realm.commitWriteTransaction()
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the profile, and the stand-in for Tox
/// once the group is connected.
private final class CaptionFieldsSource: NSObject {
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()
    var tox: NSObject?

    init(realmManager: OCTRealmManager) {
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetTox() -> NSObject? {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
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
}

/// The stand-in for Tox that says the group is connected (isGroupConnectedForChat:), and nothing else.
private final class CaptionFieldsTox: NSObject {
    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }
}

/// A manager of the test's own for what the background reads (BackgroundActivity): the rows of a profile and a groups
/// submanager over it. Nothing else of it is asked.
private final class CaptionPowerManager: NSObject, OCTManager {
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

/// What a transfer asks for the group a number names and the key a peer id names (groupChatIdHexBlock), as Swift
/// calls it.
private typealias CaptionChatIdAt = @convention(block) (UInt32, UInt32, AutoreleasingUnsafeMutablePointer<NSString?>?)
    -> NSString?

/// A transfer of objcTox that sends files of ours to group 0 under rule 7 of a test (OwnSendTestRule), the members A
/// at peer 1 and B at peer 2 online: what it sends the group and each member alone, the offers its 02 52 is made of,
/// and the way of a caption it asks (ownCaptionWayBlock), which the test answers; its clock moves by its sleeps alone.
private final class CaptionSendBed {
    static let a = String(repeating: "A1", count: 32)
    static let b = String(repeating: "B2", count: 32)
    static let chatId = String(repeating: "E7", count: 32)
    /// The 02 52 of our file, as the app makes it: its magic, its version and id, and bytes of its own.
    static let signature = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x52]) + Data(repeating: 0x5D, count: 32)
        + Data(repeating: 0x07, count: 96)

    let rule: OwnSendTestRule
    let alone = GroupFileAloneLog()
    private(set) var transfer: OCTNgcGroupFileTransfer!
    private let lock = NSLock()
    private var clock: UInt64 = 1_000_000
    private var group: [Data] = []
    private var offers: [Data] = []
    private var asked = 0
    private var answer: ((Data, Bool) -> Data?)?

    init(admitting keys: Set<String>) {
        rule = OwnSendTestRule(admitting: keys)
        let alone = self.alone
        let members: [UInt32: String] = [1: CaptionSendBed.a, 2: CaptionSendBed.b]
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { [weak self] _, packet, _ in
                self?.wentToGroup(packet)
                return true
            },
            incomingFilesDirectory: { _ in NSTemporaryDirectory() },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        transfer.nowMsBlock = { [weak self] in self?.now ?? 0 }
        transfer.sleepMsBlock = { [weak self] ms in self?.slept(ms: ms) }
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            alone.add(packet, to: peer)
            return true
        }
        transfer.memberToSendToBlock = { _ in true }
        transfer.memberKeysToSendToBlock = { _ in Set(members.values) }
        transfer.ownFileSignatureBlock = { [weak self] _, _, _, offer, _ in
            self?.signed(offer)
            return CaptionSendBed.signature
        }
        let chatIdAt: CaptionChatIdAt = { group, peer, key in
            key?.pointee = members[peer].map { $0 as NSString }
            return group == 0 ? CaptionSendBed.chatId as NSString : nil
        }
        transfer.setValue(unsafeBitCast(chatIdAt, to: AnyObject.self), forKey: "groupChatIdHexBlock")
        let rule = self.rule
        transfer.ownSendRuleBlock = { _, _ in rule }
        transfer.groupReadsPrivateBlock = { _ in true }
        transfer.membersOnlineBlock = { _ in
            members.reduce(into: [NSNumber: String]()) { $0[NSNumber(value: $1.key)] = $1.value }
        }
        transfer.ownCaptionWayBlock = { [weak self] _, _, begin, _, alone in
            guard let bed = self else {
                return begin
            }
            return bed.wayOf(begin, alone: alone)
        }
        self.transfer = transfer
    }

    /// The answer of the way to the BEGIN as it was made and whether it goes alone; the BEGIN as it is for none.
    var way: ((Data, Bool) -> Data?)? {
        get {
            return locked { answer }
        }
        set {
            locked { answer = newValue }
        }
    }

    var now: UInt64 {
        return locked { clock }
    }

    /// What went to the group, in order.
    var groupPackets: [Data] {
        return locked { group }
    }

    /// The offers the 02 52 of our file was made of, in order.
    var signedOffers: [Data] {
        return locked { offers }
    }

    /// How many times the transfer asked the way.
    var wayAsked: Int {
        return locked { asked }
    }

    /// Sends the file at `path` as our file: whether it went and the error it ended with, or nil when it did not end in
    /// 30 s. What went before is forgotten first.
    func send(_ path: String) -> (sent: Bool, error: NSError?)? {
        locked {
            group = []
            offers = []
            asked = 0
        }
        alone.forget()
        var result: (sent: Bool, error: NSError?)?
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: CaptionValues.fileHex, offered: nil,
                          progress: nil) { success, error in
            result = (success, error.map { $0 as NSError })
        }
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 30) { result != nil }, "the send did not end")
        return result
    }

    private func wayOf(_ begin: Data, alone: Bool) -> Data? {
        let answer: ((Data, Bool) -> Data?)? = locked {
            asked += 1
            return self.answer
        }
        guard let given = answer else {
            return begin
        }
        return given(begin, alone)
    }

    private func wentToGroup(_ packet: Data) {
        locked { group.append(packet) }
    }

    private func signed(_ offer: Data) {
        locked { offers.append(offer) }
    }

    private func slept(ms: UInt64) {
        locked { clock += ms }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }
}

// MARK: - The room of a caption, as the app asks it

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): what the app asks objcTox of the room of a caption in the
/// fields of the first BEGIN of its file, as Android's GroupCaptionFields answers it: the rule of that room
/// (OCTBeginCaption captionHasRoom(messages:version:)), the one the way of a caption takes them by; whether rule 7
/// decides for a file of ours sent to a group now (ownFileSentNowDecidedByRule7(in:)), where the preview of a send
/// weighs its caption; whether new words in a row of the caption of a file of ours whose first BEGIN is still to go
/// leave the caption no room there (ownCaptionRow(_:editHasNoRoomWithText:)), which the queue of the group refuses as
/// the edit does. With the switch off none of it weighs or refuses anything. The profiles are of the tests' own, their
/// group read as private by a stand-in for Tox, the time of rule 7 an hour before the files.
final class OCTCaptionRoomTests: XCTestCase {
    /// A caption whose field is 12,288 bytes long, all a tail of v1 holds: a first row of 20 bytes, eight of 1,372 and
    /// a last of 1,268.
    private static let caption = ["The sea this morning"]
        + Array(repeating: String(repeating: "a", count: 1_372), count: 8) + [String(repeating: "b", count: 1_268)]
    /// The first row with one byte more.
    private static let firstLonger = "The sea this morning!"
    /// A file of v1, and one over 200 MiB, of v2 while v2 sending is on.
    private static let sizeV1: OCTToxFileSize = 3_600_000
    private static let sizeV2: OCTToxFileSize = 300 * 1_024 * 1_024
    /// When this device first ran with the condition of rule 7 in a private group, as the profile keeps it.
    private static let ruleKey = "kqgroupfile_private_rule_since"

    private var folder: URL!
    private var beds: [CaptionFieldsBed] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("caption-room-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        beds = []
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    /// The rule of the room the app asks is the one the way of a caption takes the fields by, on every caption of
    /// tailFieldsWrite of the vectors every client runs: in v1 where its field leaves the poster 0 bytes or more, in v2
    /// wherever a field is written; none where none is, in any other version, and for no messages.
    func testTheRoomIsTheRuleTheWayTakesTheFieldsByOnEveryCaptionOfTheVectors() throws {
        let all = try Self.writeVectors()
        XCTAssertEqual(all.count, 10)
        for one in all {
            let what = one["what"] as? String ?? "?"
            let messages = (one["messageLengths"] as? [NSNumber] ?? [])
                .map { Data(repeating: 0x61, count: max(0, $0.intValue)) }
            let written = one["expectFieldsLength"] is NSNumber
            let roomInV1 = one["expectPosterRoom"] is NSNumber
            let versions: [(version: UInt8, room: Bool)] = [(kOCTLargeFileVersionV1, roomInV1),
                                                            (kOCTLargeFileVersionV2, written), (0, false), (3, false)]
            for (version, room) in versions {
                XCTAssertEqual(OCTBeginCaption.captionHasRoom(messages: messages, version: version), room,
                               "\(what) in v\(version)")
                XCTAssertEqual(OCTGroupCaptionFields.hasRoom(messages: messages, version: version), room,
                               "\(what) in v\(version), as the way weighs it")
            }
        }
        XCTAssertFalse(OCTBeginCaption.captionHasRoom(messages: nil, version: kOCTLargeFileVersionV1))
        XCTAssertFalse(OCTBeginCaption.captionHasRoom(messages: nil, version: kOCTLargeFileVersionV2))
    }

    /// Rule 7 decides for a file of ours sent now to a group whose privacy reads as private, its history for new
    /// members not Visible, after the time this device first ran with that condition, as it decides for the send of
    /// one: not in a group whose privacy reads as public, nor while that time is not kept or not before now, nor for a
    /// chat of no group, nor for a group with no number here.
    func testRule7DecidesForAFileSentNowWhereItDecidesForTheSendOfOne() throws {
        let bed = try start()
        XCTAssertTrue(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "in a private group")
        read(bed, as: .public)
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "in a public group")

        read(bed, as: .private)
        bed.realmManager.removeNgcValue(forKey: Self.ruleKey)
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "with no time of rule 7 kept")
        let later = Int64(Date().timeIntervalSince1970) + 600
        XCTAssertTrue(bed.realmManager.setNgcValue("\(later)", forKey: Self.ruleKey))
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "with the time of rule 7 after now")
        XCTAssertTrue(bed.realmManager.setNgcValue("\(Int64(CaptionValues.fileDate()) - 3_600)", forKey: Self.ruleKey))
        XCTAssertTrue(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "in a private group again")

        let person = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        bed.realmManager.add(person)
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: person), "for a chat of no group")
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        bed.chat.groupNumber = -1
        try realm.commitWriteTransaction()
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat), "for a group with no number here")
    }

    /// New words in a row of the caption of a file of ours of v1 whose first BEGIN is still to go are weighed with the
    /// words of its other rows, in the fields of a tail of v1, by their bytes: a caption of all the 12,288 bytes they
    /// hold keeps its room with the same bytes or fewer and has none with one byte more, in its first row as in its
    /// last. Nothing of the rows changes.
    func testAnEditIsWeighedWithTheOtherRowsInTheFieldsOfItsFile() throws {
        XCTAssertEqual(CaptionValues.field(Self.caption).count, 12_288)
        let bed = try start()
        let rows = try ownFile(in: bed, size: Self.sizeV1).rows
        let first = try XCTUnwrap(rows.first)
        let last = try XCTUnwrap(rows.last)

        XCTAssertTrue(bed.api.ownCaptionRow(first, editHasNoRoomWithText: Self.firstLonger), "one byte more, first row")
        XCTAssertFalse(bed.api.ownCaptionRow(first, editHasNoRoomWithText: "The sea this morning"), "the same words")
        XCTAssertFalse(bed.api.ownCaptionRow(first, editHasNoRoomWithText: "The sea this mornin"), "one byte fewer")
        XCTAssertTrue(bed.api.ownCaptionRow(last, editHasNoRoomWithText: String(repeating: "b", count: 1_269)),
                      "one byte more, last row")
        XCTAssertFalse(bed.api.ownCaptionRow(last, editHasNoRoomWithText: String(repeating: "b", count: 1_267)))
        // A letter of two bytes counts two: 1,268 bytes, then 1,269.
        let fits = String(repeating: "b", count: 1_266) + "\u{E9}"
        let over = String(repeating: "b", count: 1_267) + "\u{E9}"
        XCTAssertFalse(bed.api.ownCaptionRow(last, editHasNoRoomWithText: fits))
        XCTAssertTrue(bed.api.ownCaptionRow(last, editHasNoRoomWithText: over))
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, Self.caption, "a row changed")
    }

    /// The room an edit is weighed in is of the version the size of its file makes (OCTLargeFileRules
    /// sendVersion(size:v2SendOn:)), as its BEGIN goes: in a BEGIN of v2 one byte more has room, a row longer than a
    /// message of the group none; a file over 200 MiB with v2 sending off goes in no version, and no room is weighed.
    func testTheRoomOfAnEditIsOfTheVersionTheSizeOfItsFileMakes() throws {
        let bed = try start()
        bed.api.largeFileV2Send = true
        let (file, rows) = try ownFile(in: bed, size: Self.sizeV1)
        let first = try XCTUnwrap(rows.first)
        XCTAssertTrue(bed.api.ownCaptionRow(first, editHasNoRoomWithText: Self.firstLonger), "in v1")

        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        file.messageFile?.fileSize = Self.sizeV2
        try realm.commitWriteTransaction()
        XCTAssertFalse(bed.api.ownCaptionRow(first, editHasNoRoomWithText: Self.firstLonger), "in v2")
        let overOneMessage = String(repeating: "c", count: 1_373)
        XCTAssertTrue(bed.api.ownCaptionRow(first, editHasNoRoomWithText: overOneMessage), "over a message, in v2")
        bed.api.largeFileV2Send = false
        XCTAssertFalse(bed.api.ownCaptionRow(first, editHasNoRoomWithText: overOneMessage), "in no version")
    }

    /// An edit weighs no room where the caption takes no fields of its file: its way taken, as texts or as fields; rule
    /// 7 deciding for no such file; a file from before this device first ran with the switch on; a caption of which a
    /// row went as a text; a text of ours of its own right under the file. The same edit of a caption that takes them
    /// has none.
    func testAnEditWeighsNoRoomWhereTheCaptionTakesNoFieldsOfItsFile() throws {
        let taking = try start()
        let takingRows = try ownFile(in: taking, size: Self.sizeV1).rows
        XCTAssertTrue(taking.api.ownCaptionRow(takingRows[0], editHasNoRoomWithText: Self.firstLonger),
                      "where it takes them")

        for tail in [Data(), Data(repeating: 0x5A, count: 32)] {
            let bed = try start()
            let (file, rows) = try ownFile(in: bed, size: Self.sizeV1)
            try write(in: bed) {
                file.messageFile?.beginCaptionTail = tail
            }
            XCTAssertFalse(bed.api.ownCaptionRow(rows[0], editHasNoRoomWithText: Self.firstLonger),
                           "its way taken (\(tail.count) bytes)")
        }

        let publicGroup = try start(privacy: .public)
        let publicRows = try ownFile(in: publicGroup, size: Self.sizeV1).rows
        XCTAssertFalse(publicGroup.api.ownCaptionRow(publicRows[0], editHasNoRoomWithText: Self.firstLonger),
                       "rule 7 not deciding")

        let before = try start()
        let after = Int64(CaptionValues.fileDate()) + 60
        XCTAssertTrue(before.realmManager.setNgcValue("\(after)", forKey: "kqfcap_since"))
        let beforeRows = try ownFile(in: before, size: Self.sizeV1).rows
        XCTAssertFalse(before.api.ownCaptionRow(beforeRows[0], editHasNoRoomWithText: Self.firstLonger),
                       "a file from before the switch")

        let went = try start()
        let wentRows = try ownFile(in: went, size: Self.sizeV1, wentFirst: true).rows
        XCTAssertFalse(went.api.ownCaptionRow(wentRows[9], editHasNoRoomWithText: String(repeating: "b", count: 1_269)),
                       "a caption that goes as texts")

        let plain = try start()
        let plainRows = try ownFile(in: plain, size: Self.sizeV1).rows
        try write(in: plain) {
            plainRows[0].isCaption = false
        }
        XCTAssertFalse(plain.api.ownCaptionRow(plainRows[0], editHasNoRoomWithText: Self.firstLonger),
                       "a text of ours of its own")
    }

    /// The queue of the group refuses a change in place that leaves the caption of a file of ours no room in the fields
    /// of its first BEGIN, as the edit does, and the row keeps its words; a change within the room goes as before.
    func testTheQueueRefusesAChangeThatLeavesTheCaptionNoRoom() throws {
        let bed = try start()
        let rows = try ownFile(in: bed, size: Self.sizeV1).rows
        XCTAssertFalse(bed.api.changeQueuedGroupMessage(rows[0], toText: Self.firstLonger), "one byte more, first row")
        XCTAssertFalse(bed.api.changeQueuedGroupMessage(rows[9], toText: String(repeating: "b", count: 1_269)),
                       "one byte more, last row")
        XCTAssertEqual(rows.map { $0.messageText?.text ?? "" }, Self.caption, "the words of a row changed")

        XCTAssertTrue(bed.api.changeQueuedGroupMessage(rows[0], toText: "The sea at dawn"))
        XCTAssertEqual(rows[0].messageText?.text, "The sea at dawn")
        // The last row takes the five bytes the first left.
        XCTAssertTrue(bed.api.changeQueuedGroupMessage(rows[9], toText: String(repeating: "b", count: 1_273)))
        XCTAssertEqual(rows[9].messageText?.text?.utf8.count, 1_273)
    }

    /// With the switch off none of it weighs anything: rule 7 decides for no file sent now, new words leave a caption
    /// room whatever their bytes, and the queue changes them in place as before.
    func testWithTheSwitchOffNothingIsWeighedAndTheQueueRefusesNothing() throws {
        let bed = try start()
        bed.api.groupCaptionFieldsSend = false
        let rows = try ownFile(in: bed, size: Self.sizeV1).rows
        XCTAssertFalse(bed.api.ownFileSentNowDecidedByRule7(in: bed.chat))
        XCTAssertFalse(bed.api.ownCaptionRow(rows[0], editHasNoRoomWithText: Self.firstLonger))
        XCTAssertFalse(bed.api.ownCaptionRow(rows[9], editHasNoRoomWithText: String(repeating: "b", count: 1_300)))
        XCTAssertTrue(bed.api.changeQueuedGroupMessage(rows[0], toText: Self.firstLonger))
        XCTAssertEqual(rows[0].messageText?.text, Self.firstLonger)
    }

    // MARK: - Helpers

    /// A profile of the test's own whose group reads as `privacy`, the time of rule 7 an hour before its files.
    private func start(privacy: OCTToxGroupPrivacyState = .private) throws -> CaptionFieldsBed {
        let bed = try CaptionFieldsBed(file: folder.appendingPathComponent("profile-\(UUID().uuidString).realm"))
        beds.append(bed)
        read(bed, as: privacy)
        XCTAssertTrue(bed.realmManager.setNgcValue("\(Int64(CaptionValues.fileDate()) - 3_600)", forKey: Self.ruleKey))
        return bed
    }

    /// The group of `bed` reads as `privacy` from now on.
    private func read(_ bed: CaptionFieldsBed, as privacy: OCTToxGroupPrivacyState) {
        let tox = CaptionRoomTox()
        tox.privacy = privacy
        bed.readGroup(from: tox)
    }

    /// Our file of `size` bytes as its row is written, and the rows of its caption (`texts`, the caption of the tests
    /// for none) as a send writes them, each waiting to go; with `wentFirst` the first went as a text already.
    private func ownFile(in bed: CaptionFieldsBed, size: OCTToxFileSize, texts: [String]? = nil,
                         wentFirst: Bool = false) throws -> (file: OCTMessageAbstract, rows: [OCTMessageAbstract]) {
        let file = try bed.ownFile(path: folder.appendingPathComponent("IMG_3001.jpg").path, hex: CaptionValues.fileHex)
        try write(in: bed) {
            file.messageFile?.fileSize = size
        }
        return (file, try bed.caption(texts ?? Self.caption, of: file, wentFirst: wentFirst))
    }

    /// `change` in one write of the profile of `bed`.
    private func write(in bed: CaptionFieldsBed, _ change: () -> Void) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// tailFieldsWrite of tools/large-files/large_file_vectors.json.
    private static func writeVectors() throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(vectors["tailFieldsWrite"] as? [[String: Any]], "the vectors have no tailFieldsWrite")
    }
}

/// The stand-in for Tox that reads the privacy of the group as a test sets it, of a group whose shared state is here
/// (its name), as rule 7 reads them; nothing else.
private final class CaptionRoomTox: NSObject {
    var privacy: OCTToxGroupPrivacyState = .private

    @objc(groupPrivacyStateForGroupNumber:error:)
    func groupPrivacyState(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupPrivacyState {
        return privacy
    }

    @objc(groupNameForGroupNumber:error:)
    func groupName(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return "Caption"
    }
}
