// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8.3): a video the camera of a chat recorded here goes fitted into
 the box of Camera quality, 1280 by 720 for HD and 1920 by 1080 for Full HD either way it stands, at that quality's rate
 (2000 or 4000 kbit/s), its turn kept, as on Android (VideoShrinkTest, the same cases). One inside the box goes as it is
 unless its rate is over the quality's by more than a quarter. A video picked from the library goes as before (MED-16).
 The simulator has no camera, so Camera quality is HD here.
 */
final class RecordedVideoShrinkTests: XCTestCase {
    private let hd = CGSize(width: 1280, height: 720)
    private let fullHd = CGSize(width: 1920, height: 1080)
    /// A phone held upright: its pictures are stored on their side, 1920 by 1080, and turned by the flag of the file.
    private let upright = CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 1080, ty: 0)
    /// The same turn for pictures stored at 1280 by 720.
    private let uprightHd = CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 720, ty: 0)
    private var folder: URL!

    override func setUp() {
        super.setUp()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("recorded-shrink-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    func testOnlyAVideoTheCameraRecordedHereIsMadeAgain() throws {
        let source = folder.appendingPathComponent("capturedvideo.MOV")
        try Data([1, 2, 3]).write(to: source)
        let recorded = try VideoSendPreprocessor.shared.stagePickerVideo(at: source, recordedHere: true)
        let picked = try VideoSendPreprocessor.shared.stagePickerVideo(at: source)
        defer {
            try? FileManager.default.removeItem(at: recorded)
            try? FileManager.default.removeItem(at: picked)
        }
        XCTAssertTrue(recorded.lastPathComponent.hasPrefix(RecordedVideoShrink.stagedPrefix))
        XCTAssertEqual(RecordedVideoShrink.stagedPrefix, "recorded-")
        XCTAssertEqual(recorded.pathExtension, "MOV")
        XCTAssertTrue(RecordedVideoShrink.isRecordedHere(recorded))
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(picked))
        let temporary = URL(fileURLWithPath: NSTemporaryDirectory())
        let uuid = UUID().uuidString
        XCTAssertTrue(RecordedVideoShrink.isRecordedHere(temporary.appendingPathComponent("recorded-\(uuid).mp4")))
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(temporary.appendingPathComponent("recorded-\(uuid)")))
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(temporary.appendingPathComponent("recorded-clip.mov")))
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(temporary.appendingPathComponent("\(uuid).mov")))
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(folder.appendingPathComponent("recorded-\(uuid).mov")),
                       "another folder")
        XCTAssertFalse(RecordedVideoShrink.isRecordedHere(try XCTUnwrap(URL(string: "https://example.com/recorded-\(uuid).mov"))))
    }

    func testAVideoIsFittedIntoTheBoxEitherWayItStands() {
        func fit(_ width: Int, _ height: Int, _ box: CGSize) -> RecordedVideoShrink.Size {
            return RecordedVideoShrink.fit(width: width, height: height, box: box)
        }
        XCTAssertEqual(fit(3840, 2160, hd), RecordedVideoShrink.Size(width: 1280, height: 720))
        XCTAssertEqual(fit(1920, 1080, hd), RecordedVideoShrink.Size(width: 1280, height: 720))
        XCTAssertEqual(fit(1080, 1920, hd), RecordedVideoShrink.Size(width: 720, height: 1280))
        XCTAssertEqual(fit(3840, 2160, fullHd), RecordedVideoShrink.Size(width: 1920, height: 1080))
        XCTAssertEqual(fit(2160, 3840, fullHd), RecordedVideoShrink.Size(width: 1080, height: 1920))
        XCTAssertEqual(fit(1440, 1080, hd), RecordedVideoShrink.Size(width: 960, height: 720))
        // Its proportions kept, each side even.
        XCTAssertEqual(fit(2340, 1080, hd), RecordedVideoShrink.Size(width: 1280, height: 590))
        // Inside the box it keeps its size.
        XCTAssertEqual(fit(1920, 1080, fullHd), RecordedVideoShrink.Size(width: 1920, height: 1080))
        XCTAssertEqual(fit(640, 360, hd), RecordedVideoShrink.Size(width: 640, height: 360))
    }

    func testAVideoInsideTheBoxGoesAsItIsUnlessItsRateIsTooHigh() {
        func needed(_ width: Int, _ height: Int, _ durationMs: Int64, _ bytes: Int64, _ box: CGSize, _ kbps: Int) -> Bool {
            return RecordedVideoShrink.needed(width: width, height: height, durationMs: durationMs, bytes: bytes, box: box,
                                              kbps: kbps)
        }
        // Over the box.
        XCTAssertTrue(needed(1920, 1080, 10_000, 1_000_000, hd, 2000))
        XCTAssertTrue(needed(3840, 2160, 10_000, 1_000_000, fullHd, 4000))
        // Inside it: 10 s at 4000 kbit/s is 5 MB, up to 5000 kbit/s goes as it is.
        XCTAssertFalse(needed(1920, 1080, 10_000, 5_000_000, fullHd, 4000))
        XCTAssertFalse(needed(1920, 1080, 10_000, 6_250_000, fullHd, 4000))
        XCTAssertTrue(needed(1920, 1080, 10_000, 6_251_000, fullHd, 4000))
        XCTAssertTrue(needed(1920, 1080, 10_000, 21_250_000, fullHd, 4000), "as the phone's camera writes Full HD")
        XCTAssertFalse(needed(1280, 720, 10_000, 3_000_000, hd, 2000))
        XCTAssertTrue(needed(1280, 720, 10_000, 3_200_000, hd, 2000))
        // What cannot be read goes as it is.
        XCTAssertFalse(needed(0, 0, 10_000, 100_000_000, hd, 2000))
        XCTAssertFalse(needed(1280, 720, 0, 100_000_000, hd, 2000))
        XCTAssertEqual(RecordedVideoShrink.rateMarginPercent, 25)
        XCTAssertEqual(RecordedVideoShrink.expectedBytes(kbps: 2000, durationMs: 10_000), 2_500_000)
    }

    /// The turn of the pictures made again is the turn of the source, moved for their new size.
    func testTheTurnIsKeptForTheNewSize() {
        func turned(_ a: CGFloat, _ b: CGFloat, _ c: CGFloat, _ d: CGFloat, _ tx: CGFloat, _ ty: CGFloat) -> CGAffineTransform {
            return RecordedVideoShrink.transform(CGAffineTransform(a: a, b: b, c: c, d: d, tx: tx, ty: ty),
                                                 width: 1280, height: 720)
        }
        XCTAssertEqual(turned(1, 0, 0, 1, 0, 0), .identity)
        XCTAssertEqual(turned(0, 1, -1, 0, 1080, 0), uprightHd)
        XCTAssertEqual(turned(-1, 0, 0, -1, 1920, 1080), CGAffineTransform(a: -1, b: 0, c: 0, d: -1, tx: 1280, ty: 720))
        XCTAssertEqual(turned(0, -1, 1, 0, 0, 1920), CGAffineTransform(a: 0, b: -1, c: 1, d: 0, tx: 0, ty: 1280))
    }

    func testAVideoRecordedHereIsMadeAgainInsideTheBoxItsTurnKept() throws {
        let source = folder.appendingPathComponent("recorded.mov")
        try movie(width: 1920, height: 1080, transform: upright, into: source)
        let asset = AVURLAsset(url: source)
        let facts = try XCTUnwrap(RecordedVideoShrink.Facts(asset: asset, durationSeconds: CMTimeGetSeconds(asset.duration)))
        XCTAssertEqual(RecordedVideoShrink.Size(width: facts.width, height: facts.height),
                       RecordedVideoShrink.Size(width: 1920, height: 1080))
        XCTAssertTrue((900...1100).contains(facts.durationMs), "\(facts.durationMs)")
        let size = RecordedVideoShrink.fit(width: facts.width, height: facts.height, box: hd)
        let made = folder.appendingPathComponent("made.mp4")
        var told: [Float] = []
        XCTAssertTrue(RecordedVideoShrink.make(asset, facts: facts, size: size, kbps: 2000, into: made,
                                               job: RecordedVideoShrink.Job()) { told.append($0) })
        let result = AVURLAsset(url: made)
        let track = try XCTUnwrap(result.tracks(withMediaType: .video).first)
        XCTAssertEqual(track.naturalSize, CGSize(width: 1280, height: 720))
        let sourceTrack = try XCTUnwrap(asset.tracks(withMediaType: .video).first)
        XCTAssertEqual(sourceTrack.preferredTransform, upright)
        XCTAssertEqual(track.preferredTransform, uprightHd, "its turn kept as the flag of the file")
        let format = try XCTUnwrap(track.formatDescriptions.first.map { $0 as! CMFormatDescription })
        XCTAssertEqual(CMFormatDescriptionGetMediaSubType(format), kCMVideoCodecType_H264)
        XCTAssertFalse(told.isEmpty, "its progress is told")
        XCTAssertTrue(told.allSatisfy { $0 >= 0 && $0 <= 1 }, "\(told)")
    }

    func testCancelStopsTheMakingAndWritesNoFile() throws {
        let source = folder.appendingPathComponent("recorded.mov")
        try movie(width: 1920, height: 1080, into: source)
        let asset = AVURLAsset(url: source)
        let facts = try XCTUnwrap(RecordedVideoShrink.Facts(asset: asset, durationSeconds: CMTimeGetSeconds(asset.duration)))
        let job = RecordedVideoShrink.Job()
        XCTAssertFalse(job.isCancelled)
        job.cancel()
        XCTAssertTrue(job.isCancelled)
        let made = folder.appendingPathComponent("made.mp4")
        XCTAssertFalse(RecordedVideoShrink.make(asset, facts: facts, size: RecordedVideoShrink.Size(width: 1280, height: 720),
                                                kbps: 2000, into: made, job: job) { _ in })
        XCTAssertFalse(FileManager.default.fileExists(atPath: made.path))
    }

    /// The whole preparation of a send: the copy staged as recorded here goes fitted into the box of HD, and the copy
    /// goes with it.
    func testThePreparationOfAVideoRecordedHereFitsItIntoTheBox() throws {
        let source = folder.appendingPathComponent("capturedvideo.MOV")
        try movie(width: 1920, height: 1080, transform: upright, into: source)
        let staged = try VideoSendPreprocessor.shared.stagePickerVideo(at: source, recordedHere: true)
        defer {
            try? FileManager.default.removeItem(at: staged)
        }
        let done = expectation(description: "prepared")
        var outcome: Result<URL, Error>?
        VideoSendPreprocessor.shared.prepareVideo(at: staged, progress: { _ in }) { result in
            outcome = result
            done.fulfill()
        }
        wait(for: [done], timeout: 120)
        let prepared = try XCTUnwrap(outcome).get()
        defer {
            try? FileManager.default.removeItem(at: prepared)
        }
        let track = try XCTUnwrap(AVURLAsset(url: prepared).tracks(withMediaType: .video).first)
        XCTAssertEqual(track.naturalSize, CGSize(width: 1280, height: 720))
        XCTAssertEqual(track.preferredTransform, uprightHd)
        XCTAssertFalse(FileManager.default.fileExists(atPath: staged.path), "the staged copy went with its preparation")
    }

    /// The time a group takes weighs a video recorded here as it will go: at the rate of the quality over its length, or
    /// its own size when it goes as it is.
    func testAGroupWeighsAVideoRecordedHereAsItWillGo() throws {
        let large = folder.appendingPathComponent("large.MOV")
        try movie(width: 1920, height: 1080, into: large)
        let small = folder.appendingPathComponent("small.MOV")
        try movie(width: 640, height: 360, into: small)
        let stagedLarge = try VideoSendPreprocessor.shared.stagePickerVideo(at: large, recordedHere: true)
        let stagedSmall = try VideoSendPreprocessor.shared.stagePickerVideo(at: small, recordedHere: true)
        defer {
            try? FileManager.default.removeItem(at: stagedLarge)
            try? FileManager.default.removeItem(at: stagedSmall)
        }
        let asset = AVURLAsset(url: stagedLarge)
        let facts = try XCTUnwrap(RecordedVideoShrink.Facts(asset: asset, durationSeconds: CMTimeGetSeconds(asset.duration)))
        XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: stagedLarge),
                       RecordedVideoShrink.expectedBytes(kbps: 2000, durationMs: facts.durationMs))
        XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: stagedSmall),
                       VideoSendPreprocessor.fileBytes(at: stagedSmall))
    }

    /// By the code: the camera of a chat and of a group records at its highest and marks what it recorded; the
    /// preparation takes such a video its own way before MED-16's, and Cancel stops it.
    func testTheCameraOfAChatRecordsAtItsHighestAndMarksWhatItRecorded() throws {
        for path in ["Antidote/ChatInputViewManager.swift", "Antidote/ChatGroupInputViewManager.swift"] {
            let text = try ForumTopicWiringTests.source(path)
            let picker = try Self.swiftFunction("func presentCameraPicker()", in: text)
            XCTAssertTrue(picker.contains("controller.sourceType = .camera"), path)
            XCTAssertTrue(picker.contains("controller.videoQuality = .typeHigh"), path)
            XCTAssertFalse(picker.contains(".typeMedium"), path)
            XCTAssertTrue(text.contains("recordedHere: picker.sourceType == .camera"), path)
        }
        let chat = try ForumTopicWiringTests.source("Antidote/ChatInputViewManager.swift")
        XCTAssertTrue(try Self.swiftFunction("func stageVideoURL(", in: chat)
            .contains("VideoSendPreprocessor.shared.stagePickerVideo(at: sourceURL, recordedHere: recordedHere)"))
        XCTAssertTrue(try Self.swiftFunction("func loadPreviewItems(fromImagePickerInfo", in: chat)
            .contains("stageVideoURL(url, recordedHere: recordedHere)"))
        let group = try ForumTopicWiringTests.source("Antidote/ChatGroupInputViewManager.swift")
        XCTAssertTrue(try Self.swiftFunction("func sendMovie(imagePickerInfo", in: group)
            .contains("VideoSendPreprocessor.shared.stagePickerVideo(at: url, recordedHere: recordedHere)"))
        let preprocessor = try ForumTopicWiringTests.source("Antidote/VideoSendPreprocessor.swift")
        try ForumTopicWiringTests.assertInOrder(try Self.swiftFunction("private func prepareVideoOnBackground(",
                                                                      in: preprocessor), [
            "let original = Original(url: sourceURL, bytes: inputBytes, asset: asset)",
            "if RecordedVideoShrink.isRecordedHere(sourceURL) {",
            "prepareRecorded(asset: asset, original: original, progress: progress, completion: completion)",
            "prepareByPresets(asset: asset, original: original, progress: progress, completion: completion)",
        ])
        for cancel in ["func cancelPreparation(", "func cancelAll("] {
            XCTAssertTrue(try Self.swiftFunction(cancel, in: preprocessor).contains("self.activeShrink?.cancel()"), cancel)
        }
    }

    /// The text of the Swift function `signature` starts, up to the brace that closes it at its own indentation.
    static func swiftFunction(_ signature: String, in text: String) throws -> String {
        let start = try XCTUnwrap(text.range(of: signature), "no \(signature)")
        let lineStart = text.range(of: "\n", options: .backwards, range: text.startIndex..<start.lowerBound)?.upperBound
            ?? text.startIndex
        let indent = String(text[lineStart...].prefix { $0 == " " })
        let close = try XCTUnwrap(text.range(of: "\n" + indent + "}\n", range: start.upperBound..<text.endIndex),
                                  "no end of \(signature)")
        return String(text[start.lowerBound..<close.upperBound])
    }

    /// A movie of `seconds` of pictures, `framesPerSecond` of them a second, `width` by `height` as stored and turned by
    /// `transform`, without sound.
    private func movie(width: Int, height: Int, seconds: Int = 1, framesPerSecond: Int32 = 10,
                       transform: CGAffineTransform = .identity, into url: URL) throws {
        let writer = try AVAssetWriter(outputURL: url, fileType: .mov)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height,
        ])
        input.expectsMediaDataInRealTime = false
        input.transform = transform
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        guard writer.startWriting() else {
            throw NSError(domain: "RecordedVideoShrinkTests", code: 1)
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
                throw NSError(domain: "RecordedVideoShrinkTests", code: 2)
            }
            CVPixelBufferLockBaseAddress(buffer, [])
            if let base = CVPixelBufferGetBaseAddress(buffer) {
                memset(base, Int32(40 + (frame * 20) % 200), CVPixelBufferGetBytesPerRow(buffer) * height)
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
            throw NSError(domain: "RecordedVideoShrinkTests", code: 3)
        }
    }
}
