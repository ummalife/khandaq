// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1, F12): what reads the sealed files of the open second space. A photo,
 a sound and a video are read in memory (the video through its resource loader), and nothing plain is left on the disk
 by them; a viewer's copy is made only for a viewer and goes with it. The space is opened through the app (SpaceMedia
 reaches the app's own copy of objcTox), in folders of the test's own.
 */
final class SpaceMediaTests: XCTestCase {
    private var base: URL!
    private var folders: SpaceFolders!
    private var space: OpenSpace!
    private var spacesBefore = LockSession.spacesOn

    override func setUpWithError() throws {
        try super.setUpWithError()
        base = FileManager.default.temporaryDirectory.appendingPathComponent("space-media-\(UUID().uuidString)",
                                                                             isDirectory: true)
        try FileManager.default.createDirectory(at: base, withIntermediateDirectories: true, attributes: nil)
        folders = SpaceFolders(support: base.appendingPathComponent("support", isDirectory: true),
                               temporary: base.appendingPathComponent("tmp", isDirectory: true))
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        let primitives = SodiumLockPrimitives()
        space = try XCTUnwrap(OpenSpace.open(id: primitives.random(16), sk: primitives.random(32), folders: folders))
    }

    override func tearDown() {
        OpenSpace.current?.close()
        LockSession.spacesOn = spacesBefore
        try? FileManager.default.removeItem(at: base)
        super.tearDown()
    }

    /// A file of the space, sealed where it lies.
    private func sealed(_ bytes: Data, named name: String) throws -> String {
        let url = space.folder.appendingPathComponent("files/\(name)")
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try bytes.write(to: url)
        SpaceFiles.seal(url)
        XCTAssertTrue(SpaceMedia.isSealed(url.path), name)
        return url.path
    }

    private func plainFiles() -> [String] {
        var out: [String] = []
        let walk = FileManager.default.enumerator(at: folders.plainFolder(space.id), includingPropertiesForKeys: nil)
        while let url = walk?.nextObject() as? URL {
            var directory: ObjCBool = false
            if FileManager.default.fileExists(atPath: url.path, isDirectory: &directory), !directory.boolValue {
                out.append(url.lastPathComponent)
            }
        }
        return out
    }

    /// A photo's size, its picture made smaller, and the picture whole, all read in memory.
    func testAPhotoIsReadInMemory() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
        }
        let path = try sealed(try XCTUnwrap(UIImagePNGRepresentation(picture)), named: "photo.png")
        XCTAssertNil(UIImage(contentsOfFile: path), "the photo reads from the disk as it is")
        XCTAssertEqual(ChatFileMediaLoader.imagePixelSize(at: path), CGSize(width: 40, height: 30))
        XCTAssertNotNil(ChatFileMediaLoader.downsampledImage(at: path, maxPixelSide: 20))
        XCTAssertEqual(SpaceMedia.image(path)?.size.width, 40)
        XCTAssertEqual(plainFiles(), [], "a preview left a plain file")
    }

    /// A video plays through its resource loader: its length, its picture, its track; nothing plain on the disk.
    func testAVideoPlaysThroughItsResourceLoader() throws {
        let clip = try video(seconds: 2)
        let path = try sealed(try Data(contentsOf: URL(fileURLWithPath: clip)), named: "clip.mp4")
        let asset = SpaceMedia.asset(path)
        XCTAssertEqual(asset.url.scheme, SpaceAssetLoader.scheme)
        XCTAssertFalse(asset.url.absoluteString.contains(SpaceFolders.hex(space.id)), "the URL names the space")
        XCTAssertNotNil(asset.tracks(withMediaType: .video).first, "no video track")
        XCTAssertEqual(CMTimeGetSeconds(asset.duration), 2, accuracy: 0.2)
        // What the player is told before the bytes: the plain length, not the sealed file's.
        let loader = try XCTUnwrap(asset.resourceLoader.delegate as? SpaceAssetLoader)
        let plainLength = try XCTUnwrap(FileManager.default.attributesOfItem(atPath: clip)[.size] as? NSNumber).int64Value
        XCTAssertEqual(loader.contentInformation()?.length, plainLength)
        XCTAssertEqual(loader.contentInformation()?.type, "public.mpeg-4")
        let generator = AVAssetImageGenerator(asset: asset)
        XCTAssertNotNil(try? generator.copyCGImage(at: kCMTimeZero, actualTime: nil), "no picture")
        let loaded = expectation(description: "the preview")
        ChatFileMediaLoader.loadPreview(at: path) { preview in
            XCTAssertNotNil(preview)
            loaded.fulfill()
        }
        wait(for: [loaded], timeout: 20)
        XCTAssertEqual(plainFiles(), [], "the video left a plain file")
    }

    /// A sound is played from its bytes in memory.
    func testASoundPlaysFromMemory() throws {
        let path = try sealed(wave(seconds: 1), named: "voice.wav")
        let player = try XCTUnwrap(SpaceMedia.audioPlayer(path))
        XCTAssertEqual(player.duration, 1, accuracy: 0.05)
        XCTAssertEqual(VoiceMessageHelper.audioDuration(at: path), 1, accuracy: 0.05)
        XCTAssertEqual(plainFiles(), [])
    }

    /// A viewer's copy is made for the viewer only, and goes with it; a file of the main space opens as it is.
    func testAViewersCopyGoesWithTheViewer() throws {
        let words = Data("a document of the second space".utf8)
        let path = try sealed(words, named: "plan.txt")
        var copy: String?
        autoreleasepool {
            let viewer = NSObject()
            copy = SpaceMedia.openCopy(path, holder: viewer)
            XCTAssertEqual(copy.flatMap { FileManager.default.contents(atPath: $0) }, words)
            XCTAssertEqual(plainFiles(), ["plan.txt"])
        }
        let made = try XCTUnwrap(copy)
        XCTAssertFalse(FileManager.default.fileExists(atPath: made), "the viewer went and its copy stayed")
        XCTAssertEqual(plainFiles(), [])

        let outside = base.appendingPathComponent("main.txt")
        try words.write(to: outside)
        XCTAssertEqual(SpaceMedia.openCopy(outside.path, holder: NSObject()), outside.path)
        XCTAssertEqual(SpaceMedia.data(outside.path), words)
    }

    // MARK: - Helpers

    /// 16-bit mono PCM at 8 kHz, `seconds` long, as a WAV file.
    private func wave(seconds: Int) -> Data {
        let rate = 8000
        let samples = Data(count: rate * seconds * 2)
        var out = Data("RIFF".utf8)
        func put32(_ value: Int) {
            var little = UInt32(value).littleEndian
            out.append(Data(bytes: &little, count: 4))
        }
        func put16(_ value: Int) {
            var little = UInt16(value).littleEndian
            out.append(Data(bytes: &little, count: 2))
        }
        put32(36 + samples.count)
        out.append(Data("WAVEfmt ".utf8))
        put32(16)
        put16(1)
        put16(1)
        put32(rate)
        put32(rate * 2)
        put16(2)
        put16(16)
        out.append(Data("data".utf8))
        put32(samples.count)
        out.append(samples)
        return out
    }

    /// An H.264 video of `seconds`, ten frames a second (AirFileEntryTests' clip).
    private func video(seconds: Int) throws -> String {
        let url = base.appendingPathComponent("clip.mp4")
        let width = 128
        let height = 96
        let fps: Int32 = 10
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
        XCTAssertTrue(writer.startWriting())
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * Int(fps)) {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            if let address = CVPixelBufferGetBaseAddress(pixels) {
                memset(address, Int32(frame * 8 % 256), CVPixelBufferGetDataSize(pixels))
            }
            CVPixelBufferUnlockBaseAddress(pixels, [])
            XCTAssertTrue(adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(frame), fps)))
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(Int64(seconds) * Int64(fps), fps))
        let written = expectation(description: "the video is written")
        writer.finishWriting {
            written.fulfill()
        }
        wait(for: [written], timeout: 20)
        XCTAssertEqual(writer.status, .completed)
        return url.path
    }
}
