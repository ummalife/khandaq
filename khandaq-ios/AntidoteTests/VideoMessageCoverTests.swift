// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 47, docs/VIDEO-MESSAGES.md sections 4 and 5): the cover of a circle, a second in or its middle, its
/// first frame when the frame there is blank: in the log, in a reply's quote and in the gallery, and as the poster of the
/// tail of its BEGIN, which says its tag's length and side. A camera that has only just started gives the first frames of
/// a circle dark (the owner's screenshot of 22.12.2026); dark is not blank, so the picture of a video took it. Also Play
/// on its disc of the media shade, and the system's Auto-Play Video Previews.
final class VideoMessageCoverTests: XCTestCase {
    private var directory: URL!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("circle-cover-" + UUID().uuidString, isDirectory: true)
        XCTAssertNoThrow(try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                                 attributes: nil))
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    // MARK: - The cover in the log, the quote and the gallery

    func testACircleShowsItsCoverASecondInNotTheDarkStartOfItsCamera() throws {
        let night = try ChatFileMediaLoaderTests.streetAtNight()
        let sky = try ChatFileMediaLoaderTests.evenSky()
        // The camera's dark first second, then the picture it comes to, to the end of its 3 s.
        let path = try CircleTestVideo.write(frames: 30, named: "circle_1a2b3c4d.mp4", in: directory) {
            $0 < 10 ? night : sky
        }

        let asVideo = try XCTUnwrap(preview(of: path, circle: false)?.image.cgImage)
        XCTAssertLessThan(try CircleTestVideo.brightness(of: asVideo), 60, "a video's picture: its first frame, dark")
        let cover = try XCTUnwrap(preview(of: path, circle: true))
        XCTAssertGreaterThan(try CircleTestVideo.brightness(of: try XCTUnwrap(cover.image.cgImage)), 150,
                             "not the frame a second in")
        XCTAssertEqual(cover.durationText, String(timeInterval: 3))
        // Kept apart: the same file as a video keeps its own picture.
        let keptVideo = try XCTUnwrap(ChatFileMediaLoader.cachedPreview(for: path)?.image.cgImage)
        let keptCover = try XCTUnwrap(ChatFileMediaLoader.cachedPreview(for: path, circle: true)?.image.cgImage)
        XCTAssertLessThan(try CircleTestVideo.brightness(of: keptVideo), 60)
        XCTAssertGreaterThan(try CircleTestVideo.brightness(of: keptCover), 150)
    }

    func testACircleShorterThanTwoSecondsShowsItsMiddle() throws {
        let night = try ChatFileMediaLoaderTests.streetAtNight()
        let sky = try ChatFileMediaLoaderTests.evenSky()
        // 1.5 s: dark to 0.7 s; its cover is at 0.75 s.
        let path = try CircleTestVideo.write(frames: 15, named: "circle_5e6f7a8b.mp4", in: directory) {
            $0 < 7 ? night : sky
        }
        let cover = try XCTUnwrap(preview(of: path, circle: true)?.image.cgImage)
        XCTAssertGreaterThan(try CircleTestVideo.brightness(of: cover), 150, "not its middle")
    }

    func testACircleBlankAtItsCoverShowsItsFirstFrame() throws {
        let sky = try ChatFileMediaLoaderTests.evenSky()
        let page = try ChatFileMediaLoaderTests.loadingPage()
        let path = try CircleTestVideo.write(frames: 30, named: "circle_9c0d1e2f.mp4", in: directory) {
            $0 < 10 ? sky : page
        }
        let cover = try XCTUnwrap(preview(of: path, circle: true)?.image.cgImage)
        XCTAssertFalse(ChatFileMediaLoader.isBlank(cover), "the blank frame a second in")
        XCTAssertLessThan(try CircleTestVideo.brightness(of: cover), 200, "not the sky of its first frame")
    }

    func testTheCoverIsLookedForWhereTheRuleSays() {
        XCTAssertEqual(VideoMessage.coverAtMs, 1_000)
        XCTAssertEqual(VideoMessage.coverMs(durationMs: 12_500), 1_000)
        XCTAssertEqual(VideoMessage.coverMs(durationMs: 1_500), 750)
        XCTAssertEqual(VideoMessage.coverMs(durationMs: 12_500, blank: true), 0)
        XCTAssertEqual(VideoMessage.coverMs(durationMs: 0), 0)
    }

    // MARK: - The poster of the tail of its BEGIN

    func testTheTailOfACirclesBeginSaysItsTagsLengthAndSideWithItsCoverAsItsPoster() throws {
        let night = try ChatFileMediaLoaderTests.streetAtNight()
        let sky = try ChatFileMediaLoaderTests.evenSky()
        let name = "circle_1a2b3c4d.mp4"
        let path = try CircleTestVideo.write(frames: 30, named: name, in: directory) { $0 < 10 ? night : sky }
        // The tag's length is the recording's, a little off the file's own 3 s, as it is on a phone.
        let tagHex = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 2_960, side: 360))
        let fileId = Data(try XCTUnwrap(VideoMessage.bytes(fromHex: tagHex)))
        var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
        begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.replaceSubrange(8..<40, with: fileId)
        begin.replaceSubrange(44..<(44 + name.utf8.count), with: Data(name.utf8))

        let circle = try XCTUnwrap(OCTBeginTail.tail(path: path, name: name, fileId: fileId))
        let kept = try XCTUnwrap(OCTBeginTail.tail(begin: begin + circle), "a receiver drops the tail of our circle")
        XCTAssertEqual(kept.kind, .video)
        XCTAssertEqual(kept.durationMs, 2_960)
        XCTAssertEqual(kept.width, 360)
        XCTAssertEqual(kept.height, 360)
        XCTAssertGreaterThan(try CircleTestVideo.brightness(of: try poster(of: kept)), 150, "its cover, the sky")

        // The same file under an id that is no circle's, or none: a video's tail, its own length and shape and its first
        // frame, which a receiver drops under a circle's id, as it dropped our circles' tails before.
        for id in [Data(repeating: 0x5D, count: 32), nil] {
            let plain = try XCTUnwrap(OCTBeginTail.tail(path: path, name: name, fileId: id))
            let video = try XCTUnwrap(OCTBeginTail.read(begin: begin + plain))
            XCTAssertEqual(Double(video.durationMs), 3_000, accuracy: 100)
            XCTAssertEqual(video.width, 360)
            XCTAssertEqual(video.height, 416)
            XCTAssertLessThan(try CircleTestVideo.brightness(of: try poster(of: video)), 60, "its first frame, the night")
            XCTAssertNil(OCTBeginTail.tail(begin: begin + plain))
        }
    }

    func testABlankCoverGivesTheTailOfACircleItsFirstFrame() throws {
        let sky = try ChatFileMediaLoaderTests.evenSky()
        let page = try ChatFileMediaLoaderTests.loadingPage()
        let name = "circle_9c0d1e2f.mp4"
        let path = try CircleTestVideo.write(frames: 30, named: name, in: directory) { $0 < 10 ? sky : page }
        let fileId = Data(try XCTUnwrap(VideoMessage.bytes(fromHex: try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000,
                                                                                                         side: 360)))))
        let bytes = try XCTUnwrap(OCTBeginTail.tail(path: path, name: name, fileId: fileId))
        var begin = Data(count: Int(OCTBeginTail.beginV1Length()))
        begin.replaceSubrange(0..<8, with: [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        let tail = try XCTUnwrap(OCTBeginTail.read(begin: begin + bytes))
        let picture = try poster(of: tail)
        XCTAssertFalse(ChatFileMediaLoader.isBlank(picture), "the blank frame a second in")
        XCTAssertLessThan(try CircleTestVideo.brightness(of: picture), 200, "not the sky of its first frame")
    }

    // MARK: - Play, and the system's autoplay

    func testPlayStandsOnADiscOfTheMediaShadeAsOnAVideo() throws {
        let view = VideoCircleView(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        view.show(VideoCircleView.Content(lengthMs: 12_500, size: "1.6 MB", here: true, action: nil, actionTitle: nil,
                                          progress: nil, unread: false, rightToLeft: false))
        view.layoutIfNeeded()
        view.playMark.layoutIfNeeded()
        XCTAssertFalse(view.playMark.isHidden)
        XCTAssertEqual(view.playMark.symbol, ChatGenericFileCell.playSymbol)
        XCTAssertEqual(view.playMark.frame, CGRect(x: 100 - KQSize.control / 2, y: 100 - KQSize.control / 2,
                                                   width: KQSize.control, height: KQSize.control))
        let disc = try XCTUnwrap(view.playMark.subviews.first as? UIImageView, "no disc")
        XCTAssertFalse(disc.isHidden)
        XCTAssertNotNil(disc.backgroundColor, "the disc has no ground")
        XCTAssertEqual(disc.layer.cornerRadius, KQSize.control / 2, "not a disc")
        // Rounded by its corners alone: nothing of a circle is clipped off screen.
        XCTAssertFalse(disc.layer.masksToBounds)
        view.showPlayback(.muted)
        XCTAssertTrue(view.playMark.isHidden, "a circle that plays shows no Play")
    }

    func testNoCircleAutoplaysWithTheSystemsAutoPlayVideoPreviewsOff() {
        let one = VideoCircleAutoplay.Candidate(id: "a", shown: 1, nearEnd: 100, here: true)
        let on = VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true, soundPlays: false)
        XCTAssertTrue(on.videoAutoplay, "on unless the system says otherwise")
        XCTAssertEqual(VideoCircleAutoplay.choose([one], on), "a")
        var off = on
        off.videoAutoplay = false
        XCTAssertNil(VideoCircleAutoplay.choose([one], off))
        XCTAssertEqual(VideoCircleAutoplay.Conditions.now.videoAutoplay, UIAccessibility.isVideoAutoplayEnabled)
    }

    // MARK: - Helpers

    /// The preview of `path` as loadPreview gives it, a circle's or a video's.
    private func preview(of path: String, circle: Bool) -> ChatFileMediaLoader.Preview? {
        var result: ChatFileMediaLoader.Preview?
        let loaded = expectation(description: "the preview of \(path)")
        ChatFileMediaLoader.loadPreview(at: path, circle: circle) { preview in
            result = preview
            loaded.fulfill()
        }
        wait(for: [loaded], timeout: 20)
        return result
    }

    private func poster(of tail: OCTBeginTail) throws -> CGImage {
        let data = try XCTUnwrap(tail.poster, "no poster")
        return try XCTUnwrap(UIImage(data: data)?.cgImage)
    }
}

/// KHANDAQ (task 47): short H.264 files for the tests of circles, and the brightness of a picture.
enum CircleTestVideo {
    struct Failed: Error {
        let what: String
    }

    /// The frames of ChatFileMediaLoaderTests are 360 by 416.
    static let width = 360
    static let height = 416

    /// An H.264 file of `frames` frames, ten a second, each the picture `frame` gives for its number.
    static func write(frames: Int, named name: String, in directory: URL, frame: (Int) -> CGImage) throws -> String {
        let url = directory.appendingPathComponent(name)
        let writer = try AVAssetWriter(outputURL: url, fileType: AVFileType.mp4)
        let input = AVAssetWriterInput(mediaType: AVMediaType.video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        guard writer.startWriting() else {
            throw Failed(what: "the writer did not start: \(String(describing: writer.error))")
        }
        writer.startSession(atSourceTime: kCMTimeZero)
        for index in 0..<frames {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                throw Failed(what: "no pixel buffer for frame \(index)")
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            let canvas = CGContext(data: CVPixelBufferGetBaseAddress(pixels), width: width, height: height,
                                   bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(pixels),
                                   space: CGColorSpaceCreateDeviceRGB(),
                                   bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
            canvas?.draw(frame(index), in: CGRect(x: 0, y: 0, width: width, height: height))
            CVPixelBufferUnlockBaseAddress(pixels, [])
            guard adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(index), 10)) else {
                throw Failed(what: "frame \(index) not written: \(String(describing: writer.error))")
            }
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(Int64(frames), 10))
        let finished = DispatchSemaphore(value: 0)
        writer.finishWriting {
            finished.signal()
        }
        finished.wait()
        guard writer.status == .completed else {
            throw Failed(what: "not written: \(String(describing: writer.error))")
        }
        return url.path
    }

    /// The mean brightness of a picture, 0 to 255: 0.299 R + 0.587 G + 0.114 B over a copy 8 pixels a side.
    static func brightness(of picture: CGImage) throws -> Double {
        var pixels = [UInt8](repeating: 0, count: 8 * 8 * 4)
        guard let space = CGColorSpace(name: CGColorSpace.sRGB) else {
            throw Failed(what: "no sRGB")
        }
        let drawn: Bool = pixels.withUnsafeMutableBytes { buffer in
            guard let canvas = CGContext(data: buffer.baseAddress, width: 8, height: 8, bitsPerComponent: 8,
                                         bytesPerRow: 32, space: space,
                                         bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else {
                return false
            }
            canvas.interpolationQuality = .medium
            canvas.draw(picture, in: CGRect(x: 0, y: 0, width: 8, height: 8))
            return true
        }
        guard drawn else {
            throw Failed(what: "the picture is not drawn")
        }
        let values = stride(from: 0, to: pixels.count, by: 4).map {
            0.299 * Double(pixels[$0]) + 0.587 * Double(pixels[$0 + 1]) + 0.114 * Double(pixels[$0 + 2])
        }
        return values.reduce(0, +) / Double(values.count)
    }
}
