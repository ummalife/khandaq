// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import ImageIO
import XCTest
@testable import Antidote

/// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md): what leaves on the ways a photo or a video is sent as media, read from
/// the bytes handed to the core: a photo of the preview to a person, in an album and to a group; a video staged as it
/// is, exported, and written again when its boxes cannot be walked; a forward of a photo, a video, a circle and an album;
/// a share; a picture encoded anew; a circle. None carries the place, the device or the dates of the camera's photo or
/// video it was made from; each keeps which way up it is, goes under `photo_` or `video_` and eight hex digits, and a
/// file chosen as a file goes as it is. MED-16: a video of up to 2 GB and of any length goes, as the export of the
/// preset chosen by what each expects to write or as it is when that export would outgrow it; an export without room
/// for what it writes does not run.
final class OutgoingMediaTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var directories: [URL] = []
    private var window: UIWindow?
    /// What stood over the window of the app when the test began.
    private var shownBefore: UIViewController?

    /// The words of the camera's photo and video of the cases (tools/media-metadata): the device, the owner, the
    /// serial, the place, the dates, the comment, the editing software.
    private static let cameraWords = ["Khandaq Phone Co", "KQ-7", "Amina", "SN-20261201", "41.0082", "41,0.492N",
                                      "2026:12:01", "2026-12-01", "old harbour", "Camera 17.2", "ns.adobe.com"]

    override func setUp() {
        super.setUp()
        shownBefore = Self.topOfTheApp()
    }

    override func tearDown() {
        takeDownWhatTheTestLeftOverTheApp()
        window?.isHidden = true
        window = nil
        kept.removeAll()
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories.removeAll()
        super.tearDown()
    }

    // MARK: - Photos of the send preview

    func testAPhotoToAPersonLeavesWithoutThePlaceTheDeviceOrTheDates() throws {
        let camera = try MediaVectors.input("jpeg", "a phone's camera photo")
        XCTAssertFalse(Self.wordsIn(camera).isEmpty, "the case carries what a camera writes")
        let image = try XCTUnwrap(UIImage(data: camera))
        let (screen, files) = try personScreen()
        screen.sendConfirmedPreviewItems([.image(image, fileName: "IMG_20261201_091530.jpg")], caption: "")
        wait(until: "the photo went") { files.sent.count == 1 }

        let sent = try XCTUnwrap(files.sent.first)
        assertMedia(sent.data, named: sent.name, role: "photo", ext: "jpg")
        XCTAssertEqual(UIImage(data: sent.data)?.size, image.size, "the photo is not the way up it was")
    }

    func testTheItemsOfAnAlbumToAPersonLeaveCleanUnderNamesOfTheirOwn() throws {
        let image = try XCTUnwrap(UIImage(data: try MediaVectors.input("jpeg", "a phone's camera photo")))
        let (screen, files) = try personScreen()
        screen.sendConfirmedPreviewItems([.image(image, fileName: "IMG_1.jpg"), .image(image, fileName: "IMG_1.jpg"),
                                          .image(image, fileName: "PXL_20261201_061530123.jpg")],
                                         caption: "Trip", asAlbum: true)
        wait(until: "the album went") { files.sent.count == 3 }

        for sent in files.sent {
            assertMedia(sent.data, named: sent.name, role: "photo", ext: "jpg")
        }
        XCTAssertEqual(Set(files.sent.map { $0.name }).count, 3, "two items of the album share a name")
    }

    func testAPhotoToAGroupLeavesWithoutThePlaceTheDeviceOrTheDates() throws {
        let image = try XCTUnwrap(UIImage(data: try MediaVectors.input("jpeg", "a phone's camera photo")))
        let (screen, groups) = try groupScreen()
        screen.sendConfirmedPreviewItems([.image(image, fileName: "IMG_20261201_091530.jpg")], caption: "")
        wait(until: "the photo went") { groups.sentFilePaths.count == 1 }

        let path = try XCTUnwrap(groups.sentFilePaths.first)
        directories.append(URL(fileURLWithPath: path))
        let data = try Data(contentsOf: URL(fileURLWithPath: path))
        assertMedia(data, named: (path as NSString).lastPathComponent, role: "photo", ext: "jpg")
        XCTAssertEqual(UIImage(data: data)?.size, image.size, "the photo is not the way up it was")
    }

    // MARK: - Videos

    func testAVideoStagedAsItIsLeavesWithoutThePlaceTheDeviceOrTheDates() throws {
        let source = try phoneVideo(width: 320, height: 240)
        let before = try Data(contentsOf: source)
        XCTAssertFalse(Self.wordsIn(before).isEmpty, "the case carries what a camera writes")

        let prepared = try prepare(source)
        let data = try Data(contentsOf: prepared)
        assertMedia(data, named: prepared.lastPathComponent, role: "video", ext: "mov")
        XCTAssertEqual(data.count, before.count, "a staged video is cleaned in place: its length stays")
        assertPlays(prepared)
    }

    func testAVideoExportedLeavesWithoutThePlaceTheDeviceOrTheDates() throws {
        // Wider than 1280: the preprocessor exports it.
        let source = try phoneVideo(width: 1920, height: 1080)
        let before = try Data(contentsOf: source)

        let prepared = try prepare(source, timeout: 120)
        let data = try Data(contentsOf: prepared)
        assertMedia(data, named: prepared.lastPathComponent, role: "video", ext: "mp4")
        XCTAssertNotEqual(data.count, before.count, "the video was not exported")
        assertPlays(prepared)
    }

    func testAVideoWhoseBoxesCannotBeWalkedIsWrittenAgainAndCleaned() throws {
        let source = try phoneVideo(width: 320, height: 240)
        // Bytes after its last box that are no box: the walk cannot read the file, the system's muxer still can.
        let handle = try FileHandle(forWritingTo: source)
        try handle.seekToEnd()
        try handle.write(contentsOf: Data("junk!".utf8))
        try handle.close()
        XCTAssertThrowsError(try MediaMetadata.strip(try Data(contentsOf: source)))

        let prepared = try prepare(source, timeout: 60)
        let data = try Data(contentsOf: prepared)
        assertMedia(data, named: prepared.lastPathComponent, role: "video", ext: nil)
        assertPlays(prepared)
    }

    /// KHANDAQ (MED-26, docs/MEDIA-METADATA.md section 1): a video chosen with File for a group is a file, as to a
    /// person: Send hands the core the file the person chose, byte for byte, under its own name, without a preparation
    /// (no export that makes it smaller, no cleaning); one over the cap of a group is refused with that cap.
    func testAVideoChosenWithFileInAGroupGoesByteForByte() throws {
        // Wider than 1280 pixels: as media it would be exported smaller.
        let source = try phoneVideo(width: 1920, height: 1080)
        let before = try Data(contentsOf: source)
        let (screen, groups) = try groupScreen()
        let presenter = try XCTUnwrap(window?.rootViewController)
        let picker = UIDocumentPickerViewController(documentTypes: ["public.item"], in: .import)
        screen.documentPicker(picker, didPickDocumentsAt: [source])
        wait(until: "the question of the file") { presenter.presentedViewController is UIAlertController }
        let sheet = try XCTUnwrap(presenter.presentedViewController as? UIAlertController)
        XCTAssertEqual(sheet.title, source.lastPathComponent)
        try tap(String(localized: "air_compose_send"), on: sheet)
        XCTAssertEqual(groups.sentFilePaths, [source.path], "the file chosen was not handed to the core at once")
        XCTAssertEqual(try Data(contentsOf: source), before, "a file was changed")
        XCTAssertTrue(Self.wordsIn(before).count > 0, "the case carries what a camera writes, and it goes with it")
        presenter.dismiss(animated: false)
        wait(until: "the question went") { presenter.presentedViewController == nil }

        // Over the cap of a group (and over the 2 GB a video of the preview may weigh): refused, with the cap.
        let large = try folder().appendingPathComponent("lecture.mov")
        XCTAssertTrue(FileManager.default.createFile(atPath: large.path, contents: nil))
        let handle = try FileHandle(forWritingTo: large)
        try handle.truncate(atOffset: UInt64(AirFileLimits.groupCapBytes + 1))
        try handle.close()
        screen.documentPicker(picker, didPickDocumentsAt: [large])
        wait(until: "the question of the large file") { presenter.presentedViewController is UIAlertController }
        try tap(String(localized: "air_compose_send"), on: try XCTUnwrap(presenter.presentedViewController as? UIAlertController))
        XCTAssertEqual(groups.sentFilePaths, [source.path], "a file over the cap of a group went")
    }

    func testThePhonesVideoOfTheVectorsIsCleanedInPlaceAsTheReferenceCleansIt() throws {
        let input = try MediaVectors.input("bmff", "an MP4 from a phone, index first")
        let url = try folder().appendingPathComponent("IMG_0042.MOV")
        try input.write(to: url)
        guard case .ready(let clean) = OutgoingMedia.cleanInPlace(videoAt: url) else {
            return XCTFail("the video was not cleaned")
        }
        XCTAssertEqual(try Data(contentsOf: clean), try MediaVectors.expected("bmff", "an MP4 from a phone, index first"))
        assertName(clean.lastPathComponent, role: "video", ext: "mov")
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path), "the video stayed under its camera's name")
    }

    func testACircleIsCleanedUnderItsOwnName() throws {
        let url = try folder().appendingPathComponent("circle_77aa01b2.mp4")
        try ShotCircleClip.write(to: url, hue: 0.08, seconds: 1)
        XCTAssertFalse(MediaMetadata.isClean(try Data(contentsOf: url)), "the writer's times are no longer 0")
        XCTAssertTrue(OutgoingMedia.cleanCircle(atPath: url.path))
        XCTAssertTrue(MediaMetadata.isClean(try Data(contentsOf: url)))
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path), "the circle lost its name")
        assertPlays(url)
        let broken = try folder().appendingPathComponent("circle_00000000.mp4")
        try Data(repeating: 0x5A, count: 64).write(to: broken)
        XCTAssertFalse(OutgoingMedia.cleanCircle(atPath: broken.path), "a circle that cannot be cleaned would go")
    }

    // MARK: - Videos of up to 2 GB and of any length (MED-16, docs/LARGE-FILES.md section 2)

    /// Which preset a video is made smaller with, by what each expects to write, in the order they were asked (0: not
    /// said): the first expected within 200 MiB; else the last asked when it says nothing, of a lower quality than
    /// those over 200 MiB before it; else the one expected the smallest, the first of a tie.
    func testThePresetIsChosenByWhatEachExpectsToWrite() {
        let mib: Int64 = 1 << 20
        let cap = VideoSendPreprocessor.maxOutputBytes
        XCTAssertEqual(cap, 200 * mib)
        let vectors: [(estimates: [Int64], chosen: Int?, what: String)] = [
            ([], nil, "no preset can run"),
            ([0, 0, 0, 0], 3, "every estimate unknown: the last asked"),
            ([0], 0, "one preset, its estimate unknown"),
            ([0, 300 * mib, 150 * mib, 100 * mib], 2, "one unknown: the first known within 200 MiB"),
            ([250 * mib, 0, 230 * mib, 260 * mib], 2, "one unknown, not the last asked, the others over: the smallest"),
            ([300 * mib, 0], 1, "the last asked unknown after one over 200 MiB: the last, of a lower quality"),
            ([300 * mib, 250 * mib], 1, "every one over: the smallest"),
            ([300 * mib, 150 * mib, 100 * mib, 50 * mib], 1, "the first within 200 MiB, not the smallest"),
            ([cap, 10 * mib], 0, "200 MiB is within"),
            ([cap + 1, 10 * mib], 1, "200 MiB and a byte is over"),
            ([cap + 3, cap + 1, cap + 2, cap + 1], 1, "every one over: the smallest, the first of a tie"),
            ([-1, 0, 120 * mib], 2, "an estimate below 0 is not known"),
        ]
        for vector in vectors {
            XCTAssertEqual(VideoSendPreprocessor.chosenPreset(estimates: vector.estimates), vector.chosen, vector.what)
        }
    }

    /// A video goes as an export only when it is made smaller (over 8 MiB, over 1280 px or over 120 s) and its export
    /// is within 200 MiB or no larger than it: before the export runs by what it expects (0: not said, it is tried),
    /// after it by its file. Else it goes as it is.
    func testAVideoGoesAsAnExportOnlyWhileTheExportDoesNotOutgrowIt() {
        let mib: Int64 = 1 << 20
        let small = VideoSendPreprocessor.skipCompressBelowBytes
        let cap = VideoSendPreprocessor.maxOutputBytes
        XCTAssertEqual(small, 8 * mib)
        func goes(_ original: Int64, wide: Bool = false, seconds: Double = 30, export: Int64) -> Bool {
            return VideoSendPreprocessor.goesAsExport(originalBytes: original, exceedsTargetResolution: wide,
                                                      durationSeconds: seconds, exportBytes: export)
        }
        // Not made smaller: within 8 MiB, 1280 px and 120 s, or of a length not known.
        XCTAssertFalse(goes(small, export: 0))
        XCTAssertFalse(goes(small, seconds: 120, export: 1))
        XCTAssertFalse(goes(small, seconds: .nan, export: 0))
        XCTAssertFalse(goes(small, seconds: .infinity, export: 0))
        // Made smaller: over 8 MiB, over 1280 px, over 120 s.
        XCTAssertTrue(goes(small + 1, export: 0))
        XCTAssertTrue(goes(small, wide: true, export: 0))
        XCTAssertTrue(goes(small, seconds: 120.5, export: 0))
        XCTAssertTrue(goes(1 * mib, seconds: 660, export: 0), "a video of 11 minutes")
        // The export: one not known is tried; within 200 MiB it goes, larger than the video too; over 200 MiB while it
        // is no larger than the video.
        XCTAssertTrue(goes(2048 * mib, export: 0))
        XCTAssertTrue(goes(2048 * mib, export: -1))
        XCTAssertTrue(goes(5 * mib, wide: true, export: cap), "200 MiB, larger than the video")
        XCTAssertTrue(goes(2048 * mib, export: cap + 1))
        XCTAssertTrue(goes(cap + 1, export: cap + 1), "over 200 MiB, as large as the video")
        XCTAssertFalse(goes(cap + 1, export: cap + 2), "over 200 MiB and larger than the video")
        XCTAssertFalse(goes(5 * mib, wide: true, export: cap + 1), "over 200 MiB and larger than the video")
    }

    /// A picked video of 2 GiB, the cap of a person's file, is taken and weighed as it is while no export says what it
    /// writes; one byte more is refused before the preview, with the cap. Of that length without its bytes: sparse
    /// files, removed after.
    func testAPickedVideoOf2GiBIsTakenAndOneByteMoreIsRefused() throws {
        func sparse(_ name: String, _ length: Int64) throws -> URL {
            let url = try folder().appendingPathComponent(name)
            XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
            let handle = try FileHandle(forWritingTo: url)
            try handle.truncate(atOffset: UInt64(length))
            try handle.close()
            return url
        }
        let cap = VideoSendPreprocessor.maxInputBytes
        XCTAssertEqual(cap, 2_147_483_648)
        let exact = try sparse("lecture.mov", cap)
        let over = try sparse("archive.mov", cap + 1)
        with(estimate: { _ in 0 }, free: LargeFileRules.freeSpaceNeeded(cap)) {
            XCTAssertNil(VideoSendPreprocessor.shared.refusal(forPickedVideoAt: exact, name: "lecture.mov"))
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: exact), cap)
            let refusal = VideoSendPreprocessor.shared.refusal(forPickedVideoAt: over, name: "archive.mov")
            XCTAssertEqual(refusal, .fileTooLarge(name: "archive.mov", bytes: cap + 1))
            let personCap = AirFileLimits.personCapBytes
            let words = AirFileLimits.tooLargeText(name: "archive.mov", bytes: cap + 1, capBytes: personCap)
            XCTAssertEqual(refusal?.errorDescription, words)
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: over), 0)
        }
    }

    /// A video of 11 minutes goes, made smaller; one over 10 minutes was refused. Of 128 by 96 pixels at a picture a
    /// second, exported with the preset of 640 by 480 (the only one expected within 200 MiB), so it takes seconds.
    func testAVideoOfElevenMinutesGoes() throws {
        let source = try phoneVideo(width: 128, height: 96, seconds: 660, framesPerSecond: 1)
        XCTAssertGreaterThan(CMTimeGetSeconds(AVURLAsset(url: source).duration), 600)
        let over = VideoSendPreprocessor.maxOutputBytes + 1
        try with(estimate: { $0 == AVAssetExportPreset640x480 ? 1_000_000 : over }, free: 1 << 40) {
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: source), 1_000_000)
            let prepared = try prepare(source, timeout: 60)
            assertName(prepared.lastPathComponent, role: "video", ext: "mp4")
            XCTAssertGreaterThan(CMTimeGetSeconds(AVURLAsset(url: prepared).duration), 600)
        }
    }

    /// The estimates are asked in order up to the first within 200 MiB or the first that does not say, as each answer
    /// may wait 10 s: a video whose first preset says nothing asks that one alone, for its weight and for its export,
    /// and that preset is run, as before (here the export is refused for want of room before it runs).
    func testAPresetThatDoesNotSayWhatItWritesIsTheLastOneAsked() throws {
        let source = try phoneVideo(width: 1920, height: 1080)
        let size = Int64(try Data(contentsOf: source).count)
        var asked: [String] = []
        with(estimate: { asked.append($0); return 0 }, free: 0) {
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: source), size)
            XCTAssertEqual(asked.count, 1, "asked for the weight: \(asked)")
            asked.removeAll()
            let outcome = preparation(of: source)
            guard case .failure(let error)? = outcome else {
                return XCTFail("a video went without room for its export: \(String(describing: outcome))")
            }
            XCTAssertEqual(error as? VideoSendError, .noRoom(name: String(localized: "media_label_video"), bytes: size))
            XCTAssertEqual(asked.count, 1, "asked for the export: \(asked)")
        }
    }

    /// The export runs with the first preset expected within 200 MiB, in the order they are tried, not the last one nor
    /// the smallest: a video of 1920 by 1080 comes out 1280 by 720.
    func testAVideoIsExportedWithTheFirstPresetExpectedWithin200MiB() throws {
        let mib: Int64 = 1 << 20
        let source = try phoneVideo(width: 1920, height: 1080)
        let expected: [String: Int64] = [AVAssetExportPresetHEVC1920x1080: 300 * mib,
                                         AVAssetExportPreset1280x720: 150 * mib,
                                         AVAssetExportPresetMediumQuality: 100 * mib,
                                         AVAssetExportPreset640x480: 50 * mib]
        try with(estimate: { expected[$0] ?? 0 }, free: 1 << 40) {
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: source), 150 * mib)
            let prepared = try prepare(source, timeout: 120)
            assertName(prepared.lastPathComponent, role: "video", ext: "mp4")
            let track = try XCTUnwrap(AVURLAsset(url: prepared).tracks(withMediaType: .video).first)
            XCTAssertEqual(track.naturalSize, CGSize(width: 1280, height: 720), "not the first preset within the cap")
        }
    }

    /// A video every preset expects over 200 MiB and larger than it goes as it is, cleaned in place: making a video
    /// smaller is a choice about size, no longer a gate.
    func testAVideoEveryPresetExpectsOver200MiBGoesAsItIs() throws {
        let source = try phoneVideo(width: 1920, height: 1080)
        let before = try Data(contentsOf: source)
        try with(estimate: { _ in VideoSendPreprocessor.maxOutputBytes + 1 }, free: 1 << 40) {
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: source), Int64(before.count))
            let prepared = try prepare(source, timeout: 60)
            let data = try Data(contentsOf: prepared)
            assertMedia(data, named: prepared.lastPathComponent, role: "video", ext: "mov")
            XCTAssertEqual(data.count, before.count, "the video was exported")
            let track = try XCTUnwrap(AVURLAsset(url: prepared).tracks(withMediaType: .video).first)
            XCTAssertEqual(track.naturalSize, CGSize(width: 1920, height: 1080))
        }
    }

    /// An export needs room for what it expects to write and the margin of the rest of the app, max(5 %, 100 MB); the
    /// copy it is made from lies on the device already. Without that room the video does not go and the words say the
    /// room it needs; with it, it goes. A long send weighs the same bytes. The room is given to the test: the device is
    /// not filled.
    func testAnExportWithoutRoomForWhatItWritesIsRefusedWithTheRoomItNeeds() throws {
        let source = try phoneVideo(width: 1920, height: 1080)
        let writes: Int64 = 5_000_000
        let needed = LargeFileRules.freeSpaceNeeded(writes)
        let name = String(localized: "media_label_video")
        with(estimate: { _ in writes }, free: needed - 1) {
            XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: source), writes)
            let outcome = preparation(of: source)
            guard case .failure(let error)? = outcome, let refusal = error as? VideoSendError else {
                return XCTFail("a video went without room for its export: \(String(describing: outcome))")
            }
            XCTAssertEqual(refusal, .noRoom(name: name, bytes: writes))
            XCTAssertEqual(refusal.errorDescription, AirFileLimits.noRoomText(name: name, sizeBytes: writes,
                                                                              freeBytes: needed - 1))
            XCTAssertFalse(refusal.isFinal)
            XCTAssertTrue(FileManager.default.fileExists(atPath: source.path), "the video was let go")
        }
        try with(estimate: { _ in writes }, free: needed) {
            let prepared = try prepare(source, timeout: 120)
            assertName(prepared.lastPathComponent, role: "video", ext: "mp4")
        }
    }

    // MARK: - Forward

    func testAForwardedPhotoVideoAndCircleLeaveCleanAndADocumentAsItIs() throws {
        let photo = try write(try MediaVectors.input("jpeg", "a phone's camera photo"), "IMG_20261201_091530.jpg")
        let video = try write(try MediaVectors.input("bmff", "an MP4 from a phone, index first"), "VID_20261201.mp4")
        let circle = try folder().appendingPathComponent("circle_77aa01b2.mp4")
        try ShotCircleClip.write(to: circle, hue: 0.3, seconds: 1)
        let document = try write(try MediaVectors.input("jpeg", "a phone's camera photo"), "scan.pdf")

        let files = SentFilesMock()
        let manager = try forwardManager(files: files)
        let target = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        kept += [manager, files, target]
        for (url, name, uti, tag) in [(photo, "IMG_20261201_091530.jpg", "public.jpeg", nil),
                                      (video, "VID_20261201.mp4", nil, nil),
                                      (circle, "circle_77aa01b2.mp4", nil, ShotCircleClip.tagHex(durationMs: 1_300)),
                                      (document, "scan.pdf", "com.adobe.pdf", nil)] as [(URL, String, String?, String?)] {
            XCTAssertTrue(MessageForwarder.forward(try row(url, name: name, uti: uti, id: tag), to: target, manager: manager),
                          "\(name) did not go")
        }
        XCTAssertEqual(files.sent.count, 4)
        guard files.sent.count == 4 else {
            return
        }
        assertMedia(files.sent[0].data, named: files.sent[0].name, role: "photo", ext: "jpg")
        XCTAssertEqual(files.sent[1].data, try MediaVectors.expected("bmff", "an MP4 from a phone, index first"))
        assertName(files.sent[1].name, role: "video", ext: "mov")
        XCTAssertTrue(MediaMetadata.isClean(files.sent[2].data), "the circle")
        XCTAssertNotNil(files.sent[2].name.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression))
        XCTAssertEqual(files.sent[3].data, try Data(contentsOf: document), "a document was changed")
        XCTAssertEqual(files.sent[3].name, "scan.pdf")
    }

    func testAForwardedAlbumLeavesCleanUnderNamesOfTheirOwn() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 1, hasCaption: false))
        let photo = try write(try MediaVectors.input("jpeg", "a phone's camera photo"), "IMG_1.jpg")
        let video = try write(try MediaVectors.input("bmff", "an MP4 from a phone, index first"), "IMG_2.MOV")
        let items = [try row(photo, name: "IMG_1.jpg", uti: "public.jpeg", id: plan.itemIds[0]),
                     try row(video, name: "IMG_2.MOV", uti: "com.apple.quicktime-movie", id: plan.itemIds[1])]
        let grid = MediaAlbum.Grid(anchor: 0, shape: plan.shape, author: "them", cells: [0, 1], caption: nil,
                                   items: [0, 1], copies: [])
        let album = MediaAlbumLog.Album(grid: grid, anchor: items[0], cells: items, items: items, copies: [], caption: nil)

        let files = SentFilesMock()
        let manager = try forwardManager(files: files)
        let target = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        kept += [manager, files, target]
        XCTAssertTrue(MessageForwarder.forward(album, to: target, manager: manager))
        XCTAssertEqual(files.sent.count, 2)
        guard files.sent.count == 2 else {
            return
        }
        assertMedia(files.sent[0].data, named: files.sent[0].name, role: "photo", ext: "jpg")
        XCTAssertEqual(files.sent[1].data, try MediaVectors.expected("bmff", "an MP4 from a phone, index first"))
        assertName(files.sent[1].name, role: "video", ext: "mov")
        XCTAssertEqual(files.sentIds.compactMap { MediaAlbum.readTag($0, at: .file)?.index }, [0, 1], "no longer one album")
    }

    // MARK: - Shares and copies

    func testASharedPhotoOrVideoIsMediaAndADocumentIsNot() {
        XCTAssertEqual(OutgoingMedia.sharedMediaIsVideo(fileName: "IMG_0001.HEIC"), false)
        XCTAssertEqual(OutgoingMedia.sharedMediaIsVideo(fileName: "party.gif"), false)
        XCTAssertEqual(OutgoingMedia.sharedMediaIsVideo(fileName: "IMG_0002.MOV"), true)
        XCTAssertNil(OutgoingMedia.sharedMediaIsVideo(fileName: "contract.pdf"))
        XCTAssertNil(OutgoingMedia.sharedMediaIsVideo(fileName: "notes"))
        XCTAssertEqual(OutgoingMedia.forwardedMediaIsVideo(uti: "public.jpeg", fileName: "a.jpg"), false)
        XCTAssertEqual(OutgoingMedia.forwardedMediaIsVideo(uti: nil, fileName: "a.mp4"), true)
        XCTAssertNil(OutgoingMedia.forwardedMediaIsVideo(uti: "public.mpeg-4-audio", fileName: "voice.file.m4a"))
        XCTAssertNil(OutgoingMedia.forwardedMediaIsVideo(uti: "com.adobe.pdf", fileName: "a.pdf"))
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG shared into Khandaq or forwarded goes as a file, as it
    /// is, by its name or by the type it kept, as a document does. It was taken for a photo, which the encoder of
    /// photos then refused.
    func testASharedOrForwardedSVGGoesAsAFile() {
        XCTAssertEqual([OutgoingMedia.sharedMediaIsVideo(fileName: "drawing.svg"),
                        OutgoingMedia.sharedMediaIsVideo(fileName: "Plan.SVG"),
                        OutgoingMedia.sharedMediaIsVideo(fileName: "map.svgz"),
                        OutgoingMedia.forwardedMediaIsVideo(uti: "public.svg-image", fileName: "drawing.svg"),
                        OutgoingMedia.forwardedMediaIsVideo(uti: "public.svg-image", fileName: "drawing")],
                       [Bool?](repeating: nil, count: 5))
        XCTAssertEqual(OutgoingMedia.sharedMediaIsVideo(fileName: "drawing.png"), false)
        XCTAssertEqual(OutgoingMedia.forwardedMediaIsVideo(uti: "public.png", fileName: "drawing.png"), false)
    }

    func testEveryKindOfTheVectorsIsCopiedCleanUnderTheNameOfItsKind() throws {
        let cases: [(group: String, what: String, isVideo: Bool, role: String, ext: String)] = [
            ("png", "a screenshot", false, "photo", "png"),
            ("gif", "a comment and an XMP go", false, "photo", "gif"),
            ("webp", "EXIF and XMP go", false, "photo", "webp"),
            ("bmff", "a HEIF photo: its Exif", false, "photo", "heic"),
            ("bmff", "an MP4 from a phone, index first", true, "video", "mov"),
        ]
        for item in cases {
            let source = try write(try MediaVectors.input(item.group, item.what), "shared.bin")
            guard case .ready(let copy) = OutgoingMedia.cleanCopy(of: .file(source.path), isVideo: item.isVideo,
                                                                  into: try folder()) else {
                XCTFail("\(item.what): no copy")
                continue
            }
            XCTAssertEqual(try Data(contentsOf: copy), try MediaVectors.expected(item.group, item.what), item.what)
            assertName(copy.lastPathComponent, role: item.role, ext: item.ext)
            XCTAssertEqual(try Data(contentsOf: source), try MediaVectors.input(item.group, item.what), "the source changed")
        }
    }

    func testWhatCannotBeCleanedIsMadeAnewOrDoesNotGoAsMedia() throws {
        // A picture of a kind no walk reads (a TIFF, turned and with a place): encoded anew, upright, and cleaned.
        let tiff = try write(try Self.tiffWithPlace(), "IMG_0001.TIF")
        guard case .ready(let made) = OutgoingMedia.cleanCopy(of: .file(tiff.path), isVideo: false, into: try folder()) else {
            return XCTFail("a TIFF was not made anew")
        }
        let data = try Data(contentsOf: made)
        assertMedia(data, named: made.lastPathComponent, role: "photo", ext: "jpg")
        XCTAssertEqual(try MediaMetadata.orientation(of: data), 1, "a picture made anew keeps a turn")
        XCTAssertEqual(UIImage(data: data)?.size, CGSize(width: 8, height: 16), "not drawn upright")

        // A "photo" that is no picture does not go; nor a "video" of a kind no client writes again (section 6).
        let text = try write(Data("not a picture".utf8), "IMG_0002.JPG")
        XCTAssertEqual(OutgoingMedia.cleanCopy(of: .file(text.path), isVideo: false, into: try folder()), .refused)
        XCTAssertEqual(OutgoingMedia.cleanCopy(of: .file(text.path), isVideo: true, into: try folder()), .refused)
    }

    /// Section 6 of version 2 (MED-26): a WebM, a Matroska or an AVI video (the vectors otherVideos) is no media: its
    /// copy for sending and the video a preparation staged are refused, the file as it was, so the send asks whether it
    /// goes as a file, which goes byte for byte under its own name.
    func testAWebMMatroskaOrAVIVideoIsRefusedAsMedia() throws {
        let vectors = try AppearanceCascadeTests.json("tools/media-metadata/media_metadata_vectors.json")
        let cases = try XCTUnwrap(vectors["otherVideos"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 3)
        for (item, name) in zip(cases, ["clip.webm", "clip.mkv", "clip.avi"]) {
            let what = "\(item["what"] ?? "")"
            let video = MediaVectors.data(try XCTUnwrap(item["hex"] as? String))
            let source = try write(video, name)
            XCTAssertEqual(OutgoingMedia.cleanCopy(of: .file(source.path), isVideo: true, into: try folder()), .refused, what)
            XCTAssertEqual(OutgoingMedia.cleanInPlace(videoAt: source), .refused, what)
            XCTAssertEqual(try Data(contentsOf: source), video, "\(what): the file was changed")
            XCTAssertEqual(source.lastPathComponent, name, "\(what): the file was renamed")
        }
    }

    func testANameOfMedia() {
        for _ in 0..<20 {
            assertName(OutgoingMedia.name(.photo, fileExtension: "jpg"), role: "photo", ext: "jpg")
            assertName(OutgoingMedia.name(.video, fileExtension: "mp4"), role: "video", ext: "mp4")
        }
        XCTAssertFalse(OutgoingMedia.isMediaName("IMG_20261201_091530.jpg"))
    }

    /// Section 7: a file whose bytes hold no photo or video (sound alone) is no media, whatever its name says: shared,
    /// forwarded or prepared as a video, it goes as it is, under its name.
    func testSoundAloneIsNoMediaAndGoesAsItIs() throws {
        let sound = try MediaVectors.named("sound alone")
        let shared = try write(sound, "clip.mp4")
        XCTAssertEqual(OutgoingMedia.cleanCopy(of: .file(shared.path), isVideo: true, into: try folder()), .notMedia)

        let files = SentFilesMock()
        let manager = try forwardManager(files: files)
        let target = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        kept += [manager, files, target]
        XCTAssertTrue(MessageForwarder.forward(try row(shared, name: "clip.mp4", uti: "public.mpeg-4", id: nil), to: target,
                                               manager: manager))
        XCTAssertEqual(files.sent.first?.name, "clip.mp4")
        XCTAssertEqual(files.sent.first?.data, sound, "sound alone was changed")

        let prepared = try prepare(try write(sound, "song.mp4"))
        XCTAssertEqual(try Data(contentsOf: prepared), sound, "sound alone was changed")
        XCTAssertFalse(OutgoingMedia.isMediaName(prepared.lastPathComponent))
    }

    // MARK: - Sending it as a file instead (section 6)

    func testTheQuestionAfterMediaThatCouldNotBePreparedOffersToSendItAsAFile() throws {
        let file = try write(Data(repeating: 0x5A, count: 3_000), "IMG_0001.MOV")
        var sent = 0
        var dropped = 0
        let question = OutgoingMedia.sendAsFileQuestion([file], reason: String(localized: "video_send_preparation_failed"),
                                                        send: { sent += 1 }, cancel: { dropped += 1 })
        XCTAssertEqual(question.title, String(localized: "air_file_send_title"))
        let message = try XCTUnwrap(question.message)
        XCTAssertTrue(message.hasPrefix(String(localized: "video_send_preparation_failed")), message)
        XCTAssertTrue(message.contains("IMG_0001.MOV"), message)
        XCTAssertEqual(question.actions.map { $0.title ?? "" }, [String(localized: "alert_cancel"), String(localized: "air_compose_send")])
        XCTAssertEqual(question.preferredAction?.title, String(localized: "air_compose_send"))
        try tap(String(localized: "air_compose_send"), on: question)
        try tap(String(localized: "alert_cancel"), on: question)
        XCTAssertEqual(sent, 1)
        XCTAssertEqual(dropped, 1)
        for code in ["en", "ru", "ar", "zh"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: code))
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
            XCTAssertNotNil(table["air_file_send_title"], code)
            XCTAssertEqual(table["air_file_send_what_format"]?.components(separatedBy: "%").count, 3, code)
        }
    }

    func testAVideoThatCannotBeCleanedIsKeptForTheQuestionAndSentAsItIsOnSend() throws {
        let bytes = Data(repeating: 0x5A, count: 64 * 1024)
        let source = try write(bytes, "IMG_0003.MOV")
        // The preprocessor: not a video by its bytes, and no muxer reads it: it ends as notMedia with its copy kept.
        let ended = expectation(description: "the preparation ended")
        var outcome: Result<URL, Error>?
        VideoSendPreprocessor.shared.prepareVideo(at: try write(bytes, "copy.mov"), progress: { _ in }) { result in
            outcome = result
            ended.fulfill()
        }
        wait(for: [ended], timeout: 60)
        guard case .failure(let error)? = outcome, case VideoSendError.notMedia(let kept)? = error as? VideoSendError else {
            return XCTFail("not refused as media: \(String(describing: outcome))")
        }
        directories.append(kept)
        XCTAssertEqual(try Data(contentsOf: kept), bytes, "the copy kept for the question was changed")

        // The chat with a person: the question comes; Send sends the copy as it is.
        let (screen, files) = try personScreen()
        screen.sendConfirmedPreviewItems([.video(source, fileName: "IMG_0003.MOV")], caption: "")
        let question = try XCTUnwrap(shownAlert(titled: String(localized: "air_file_send_title")), "no question")
        question.presentingViewController?.dismiss(animated: false, completion: nil)
        try tap(String(localized: "air_compose_send"), on: question)
        XCTAssertEqual(files.sent.count, 1)
        XCTAssertEqual(files.sent.first?.data, bytes, "a file was changed")
        XCTAssertFalse(OutgoingMedia.isMediaName(files.sent.first?.name ?? ""), "a file went under a name of media")
    }

    func testAForwardOfAVideoThatCannotBeCleanedAsksAndGoesAsAFile() throws {
        let bytes = Data(repeating: 0x5A, count: 4_096)
        let video = try write(bytes, "clip.mp4")
        let files = SentFilesMock()
        let manager = try forwardManager(files: files)
        let target = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        kept += [manager, files, target]
        let message = try row(video, name: "clip.mp4", uti: "public.mpeg-4", id: nil)
        var unprepared: [(file: OCTMessageAbstract, line: String?)] = []
        XCTAssertFalse(MessageForwarder.forward(message, to: target, manager: manager,
                                                unprepared: { unprepared.append((file: $0, line: $1)) }))
        XCTAssertEqual(unprepared.count, 1, "the question would not come")
        XCTAssertNil(unprepared.first?.line, "a file forwarded without a line was to go with one")
        XCTAssertTrue(files.sent.isEmpty, "a video that could not be cleaned went")
        XCTAssertTrue(MessageForwarder.forward(message, to: target, manager: manager, asFile: true))
        XCTAssertEqual(files.sent.first?.name, "clip.mp4")
        XCTAssertEqual(files.sent.first?.data, bytes, "a file was changed")
        let held = try XCTUnwrap(OutgoingMedia.heldCopy(ofFileAt: video.path, name: "IMG_7.MOV"))
        directories.append(held.deletingLastPathComponent())
        XCTAssertEqual(held.lastPathComponent, "IMG_7.MOV")
        XCTAssertEqual(try Data(contentsOf: held), bytes)
        XCTAssertNotEqual(OutgoingMedia.heldCopy(ofFileAt: video.path, name: "../x")?.lastPathComponent, "../x")
    }

    // MARK: - Checks

    /// The bytes of media: clean by the contract, none of the camera's words in them, no place, device or dates as the
    /// system reads them, and a name of media.
    private func assertMedia(_ data: Data, named name: String, role: String, ext: String?,
                             file: StaticString = #file, line: UInt = #line) {
        XCTAssertTrue(MediaMetadata.isClean(data), "\(role) is not clean", file: file, line: line)
        XCTAssertEqual(Self.wordsIn(data), [], "\(role) carries what the camera wrote", file: file, line: line)
        XCTAssertEqual(Self.systemReads(data), [], "\(role): the system reads metadata", file: file, line: line)
        assertName(name, role: role, ext: ext, file: file, line: line)
    }

    private func assertName(_ name: String, role: String, ext: String?, file: StaticString = #file, line: UInt = #line) {
        let pattern = "^\(role)_[0-9a-f]{8}\\.\(ext ?? "[0-9a-z]+")$"
        XCTAssertNotNil(name.range(of: pattern, options: .regularExpression), "\(name) is no name of media", file: file, line: line)
    }

    private func assertPlays(_ url: URL, file: StaticString = #file, line: UInt = #line) {
        let generator = AVAssetImageGenerator(asset: AVURLAsset(url: url))
        XCTAssertNoThrow(try generator.copyCGImage(at: kCMTimeZero, actualTime: nil), "no picture in the video",
                         file: file, line: line)
    }

    /// The words of the camera found in `data`.
    static func wordsIn(_ data: Data) -> [String] {
        return cameraWords.filter { data.range(of: Data($0.utf8)) != nil }
    }

    /// What the system reads of a picture's metadata or of a movie's (place, device, dates, software, owner); a file
    /// it reads nothing of says nothing.
    static func systemReads(_ data: Data) -> [String] {
        var found: [String] = []
        if let source = CGImageSourceCreateWithData(data as CFData, nil), CGImageSourceGetCount(source) > 0,
           let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [String: Any] {
            for dictionary in [kCGImagePropertyGPSDictionary, kCGImagePropertyIPTCDictionary, kCGImagePropertyMakerAppleDictionary]
                where properties[dictionary as String] != nil {
                found.append(dictionary as String)
            }
            let tiff = properties[kCGImagePropertyTIFFDictionary as String] as? [String: Any] ?? [:]
            for key in [kCGImagePropertyTIFFMake, kCGImagePropertyTIFFModel, kCGImagePropertyTIFFDateTime,
                        kCGImagePropertyTIFFSoftware, kCGImagePropertyTIFFArtist] where tiff[key as String] != nil {
                found.append(key as String)
            }
            let exif = properties[kCGImagePropertyExifDictionary as String] as? [String: Any] ?? [:]
            for key in [kCGImagePropertyExifDateTimeOriginal, kCGImagePropertyExifDateTimeDigitized,
                        kCGImagePropertyExifBodySerialNumber, kCGImagePropertyExifLensModel,
                        kCGImagePropertyExifCameraOwnerName, kCGImagePropertyExifUserComment] where exif[key as String] != nil {
                found.append(key as String)
            }
        }
        return found
    }

    // MARK: - Helpers

    /// What stands over the window of the app, the last controller shown there.
    private static func topOfTheApp() -> UIViewController? {
        var top = UIApplication.shared.delegate?.window??.rootViewController
        while let shown = top?.presentedViewController {
            top = shown
        }
        return top
    }

    /// KHANDAQ (MED-14): an alert the test brought over the window of the app (a refusal, a question) is taken down
    /// once it is up, and waited for until it is gone, so that the next test finds the window as this one did: one
    /// still coming up is not taken down. testAVideoChosenWithFileInAGroupGoesByteForByte left its refusal of a
    /// video over the cap of a group there.
    private func takeDownWhatTheTestLeftOverTheApp() {
        guard let alert = Self.topOfTheApp() as? UIAlertController, alert !== shownBefore,
              let presenting = alert.presentingViewController else {
            return
        }
        wait(until: "the alert the test left over the app is up") {
            presenting.transitionCoordinator == nil && !alert.isBeingPresented
        }
        presenting.dismiss(animated: false)
        wait(until: "the alert the test left over the app went") { presenting.presentedViewController == nil }
    }

    /// The alert over the window of the app with `title`, waited for up to 30 s.
    private func shownAlert(titled title: String) -> UIAlertController? {
        func shown() -> UIAlertController? {
            var top = UIApplication.shared.delegate?.window??.rootViewController
            while let presented = top?.presentedViewController {
                top = presented
            }
            return (top as? UIAlertController).flatMap { $0.title == title ? $0 : nil }
        }
        let deadline = Date().addingTimeInterval(30)
        while shown() == nil && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        return shown()
    }

    private func tap(_ title: String, on alert: UIAlertController, file: StaticString = #file, line: UInt = #line) throws {
        let action = try XCTUnwrap(alert.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        guard let block = action.value(forKey: "handler") as AnyObject? else {
            return
        }
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    private func folder() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("outgoing-media-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        return url
    }

    private func write(_ data: Data, _ name: String) throws -> URL {
        let url = try folder().appendingPathComponent(name)
        try data.write(to: url)
        return url
    }

    /// A manager for the forwards of these tests, with `files` as its files: the submanagers of the mocks over a
    /// profile's own store. Not OCTManagerMock, whose demo world seeds singletons of the app (AirLocalStore's demo marks,
    /// a failed send, group invitations) that outlive the test and change the classes run after it.
    private func forwardManager(files: OCTSubmanagerFiles) throws -> OCTManager {
        let (_, realm) = try profileWithChat()
        let manager = MediaForwardManager(chats: OCTSubmanagerChatsMock(realm: realm), files: files,
                                          groups: OCTSubmanagerGroupsMock(), objects: OCTSubmanagerObjectsMock(realm: realm))
        kept.append(manager)
        return manager
    }

    /// A file of a chat at `url`, as a row that came.
    private func row(_ url: URL, name: String, uti: String?, id: String?) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = "outgoing-media-\(UUID().uuidString)"
        message.senderUniqueIdentifier = "them"
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileUTI = uti
        file.fileIdHex = id
        file.fileType = .ready
        file.fileSize = Int64((try? Data(contentsOf: url).count) ?? 0)
        file.internalSetFilePath(url.path)
        message.messageFile = file
        kept += [message, file]
        return message
    }

    /// Prepares `source` as a video of the send preview and returns what it hands over.
    private func prepare(_ source: URL, timeout: TimeInterval = 30) throws -> URL {
        let outcome = preparation(of: source, timeout: timeout)
        guard case .success(let prepared)? = outcome else {
            throw NSError(domain: "OutgoingMediaTests", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "not prepared: \(String(describing: outcome))"])
        }
        return prepared
    }

    /// What the preparation of `source` as a video of the send preview ends with; a file it hands over is removed
    /// after.
    private func preparation(of source: URL, timeout: TimeInterval = 30) -> Result<URL, Error>? {
        let ended = expectation(description: "the preparation ended")
        var outcome: Result<URL, Error>?
        VideoSendPreprocessor.shared.prepareVideo(at: source, progress: { _ in }) { result in
            outcome = result
            ended.fulfill()
        }
        wait(for: [ended], timeout: timeout)
        if case .success(let prepared)? = outcome {
            directories.append(prepared)
        }
        return outcome
    }

    /// Runs `body` with what the export of each preset expects to write (`estimate`, by the name of the preset; 0: not
    /// said) and the free bytes of the device (`free`) as the test gives them; the app's own again after.
    private func with(estimate: @escaping (String) -> Int64, free: Int64?, _ body: () throws -> Void) rethrows {
        let keptEstimate = VideoSendPreprocessor.estimatedBytes
        let keptFree = AirFileLimits.freeBytes
        VideoSendPreprocessor.estimatedBytes = { estimate($0.presetName) }
        AirFileLimits.freeBytes = { free }
        defer {
            VideoSendPreprocessor.estimatedBytes = keptEstimate
            AirFileLimits.freeBytes = keptFree
        }
        try body()
    }

    /// A QuickTime movie as a phone writes one: `seconds` of pictures, `framesPerSecond` of them a second (a second of
    /// ten by default), with the place, the make, the model, the software and the date of the camera.
    private func phoneVideo(width: Int, height: Int, seconds: Int = 1, framesPerSecond: Int32 = 10) throws -> URL {
        let url = try folder().appendingPathComponent("IMG_0042.MOV")
        let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
        func item(_ identifier: AVMetadataIdentifier, _ value: String) -> AVMetadataItem {
            let item = AVMutableMetadataItem()
            item.identifier = identifier
            item.value = value as NSString
            item.dataType = kCMMetadataBaseDataType_UTF8 as String
            return item
        }
        writer.metadata = [item(.quickTimeMetadataLocationISO6709, "+41.0082+028.9784+039.000/"),
                           item(.quickTimeMetadataMake, "Khandaq Phone Co"), item(.quickTimeMetadataModel, "KQ-7 Pro"),
                           item(.quickTimeMetadataSoftware, "Camera 17.2"),
                           item(.quickTimeMetadataCreationDate, "2026-12-01T09:15:30+0300")]
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
        ])
        input.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        guard writer.startWriting() else {
            throw NSError(domain: "OutgoingMediaTests", code: 2)
        }
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * Int(framesPerSecond)) {
            let until = Date(timeIntervalSinceNow: 5)
            while !input.isReadyForMoreMediaData && Date() < until {
                usleep(2_000)
            }
            var made: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool, CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made) == kCVReturnSuccess,
                  let buffer = made else {
                throw NSError(domain: "OutgoingMediaTests", code: 3)
            }
            CVPixelBufferLockBaseAddress(buffer, [])
            if let base = CVPixelBufferGetBaseAddress(buffer) {
                memset(base, Int32(40 + frame * 20), CVPixelBufferGetBytesPerRow(buffer) * height)
            }
            CVPixelBufferUnlockBaseAddress(buffer, [])
            adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(frame), timescale: framesPerSecond))
        }
        input.markAsFinished()
        let done = DispatchSemaphore(value: 0)
        writer.finishWriting {
            done.signal()
        }
        done.wait()
        guard writer.status == .completed else {
            throw NSError(domain: "OutgoingMediaTests", code: 4)
        }
        return url
    }

    /// A TIFF of 16 by 8 pixels turned a quarter (orientation 6), with a place, a make and a date.
    private static func tiffWithPlace() throws -> Data {
        let context = try XCTUnwrap(CGContext(data: nil, width: 16, height: 8, bitsPerComponent: 8, bytesPerRow: 0,
                                              space: CGColorSpaceCreateDeviceRGB(),
                                              bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue))
        context.setFillColor(UIColor.systemTeal.cgColor)
        context.fill(CGRect(x: 0, y: 0, width: 16, height: 8))
        let image = try XCTUnwrap(context.makeImage())
        let data = NSMutableData()
        let destination = try XCTUnwrap(CGImageDestinationCreateWithData(data, "public.tiff" as CFString, 1, nil))
        let properties: [String: Any] = [
            kCGImagePropertyOrientation as String: 6,
            kCGImagePropertyGPSDictionary as String: [kCGImagePropertyGPSLatitude as String: 41.0082,
                                                      kCGImagePropertyGPSLatitudeRef as String: "N"],
            kCGImagePropertyTIFFDictionary as String: [kCGImagePropertyTIFFMake as String: "Khandaq Phone Co",
                                                       kCGImagePropertyTIFFDateTime as String: "2026:12:01 09:15:30"],
        ]
        CGImageDestinationAddImage(destination, image, properties as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return data as Data
    }

    private func profileWithChat() throws -> (OCTChat, RLMRealm) {
        let directory = try folder()
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        kept.append(realmManager)
        return (chat, realmManager.realm)
    }

    private func presenter() -> UIViewController {
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        return presenter
    }

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func personScreen() throws -> (ChatInputViewManager, SentFilesMock) {
        let (chat, realm) = try profileWithChat()
        let theme = try self.theme()
        let input = ChatInputView(theme: theme)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = SentFilesMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        let screen = ChatInputViewManager(inputView: input, theme: theme, chat: chat, submanagerChats: chats,
                                          submanagerFiles: files, submanagerObjects: objects, presentingViewController: presenter)
        kept += [input, chats, files, objects, presenter, screen]
        return (screen, files)
    }

    private func groupScreen() throws -> (ChatGroupInputViewManager, OCTSubmanagerGroupsMock) {
        let (chat, realm) = try profileWithChat()
        let input = ChatInputView(theme: try theme())
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        let screen = ChatGroupInputViewManager(inputView: input, chat: chat, submanagerGroups: groups,
                                               submanagerObjects: objects, presentingViewController: presenter)
        kept += [input, groups, objects, presenter, screen]
        return (screen, groups)
    }

    /// Lets the main loop run until `condition` holds; photos are encoded off the main queue.
    private func wait(until what: String, timeout: TimeInterval = 15, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        func check() {
            if condition() {
                done.fulfill()
            }
            else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: check)
            }
        }
        check()
        wait(for: [done], timeout: timeout)
    }
}

/// The manager of `OutgoingMediaTests.forwardManager`.
private final class MediaForwardManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats
    var files: OCTSubmanagerFiles
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(chats: OCTSubmanagerChats, files: OCTSubmanagerFiles, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects) {
        self.chats = chats
        self.files = files
        self.groups = groups
        self.objects = objects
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

    /// KHANDAQ (task 10, power P5): the pace of tox_iterate, which these tests do not run.
    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}

/// The files a chat with a person hands to the core, with their bytes as they were handed.
final class SentFilesMock: OCTSubmanagerFilesMock {
    private(set) var sent: [(name: String, data: Data)] = []
    private(set) var sentIds: [String?] = []

    override func send(_ data: Data, withFileName fileName: String, replyHeader: String?, fileIdHex: String?, to chat: OCTChat,
                       failureBlock: ((Error) -> Void)? = nil) {
        sent.append((name: fileName, data: data))
        sentIds.append(fileIdHex)
        super.send(data, withFileName: fileName, replyHeader: replyHeader, fileIdHex: fileIdHex, to: chat, failureBlock: failureBlock)
    }

    override func sendFile(atPath filePath: String, moveToUploads: Bool, replyHeader: String?, fileIdHex: String?, to chat: OCTChat,
                           failureBlock: ((Error) -> Void)? = nil) {
        sent.append((name: (filePath as NSString).lastPathComponent,
                     data: FileManager.default.contents(atPath: filePath) ?? Data()))
        sentIds.append(fileIdHex)
        try? FileManager.default.removeItem(atPath: filePath)
        super.sendFile(atPath: filePath, moveToUploads: moveToUploads, replyHeader: replyHeader, fileIdHex: fileIdHex, to: chat,
                       failureBlock: failureBlock)
    }
}
