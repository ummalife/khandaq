// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import CoreImage
import UIKit

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 2): the file of a circle, written as it is recorded: H.264 (Main,
/// level 3.1) and AAC-LC in MP4, square at 480 by 480, 30 frames a second, the centre square of each picture it is
/// given, at the bit rates of the contract, made for the network (the index first), with no metadata of its own.
///
/// The pictures come not mirrored, each with the clockwise turn it still needs to stand as the phone is held (task 30,
/// VideoMessageUpright): the writer turns its pixels before it cuts the square, so nothing is left in a rotation flag
/// and writing behind the person reads right. With Mirror video messages on (task 43), a picture of the front camera
/// comes with `mirrored`, and the writer mirrors it left to right once it stands, as the live circle showed it. The
/// writer knows nothing of where its pictures and its sound come from: the camera in the app, a source made of
/// generated frames and a tone in the tests.
///
/// Not thread-safe: append and finish on one serial queue (the capture's).
final class VideoMessageWriter {
    enum Failure: Error, Equatable {
        /// AVAssetWriter could not start, or failed while writing.
        case cannotWrite
        /// Nothing was written: no picture came.
        case noPictures
        /// The file is over the cap even when made once more at the lower rate (section 2).
        case overCap
    }

    struct Settings: Equatable {
        var side = VideoMessage.Limits.sidePx
        var fps = VideoMessage.Limits.fps
        var videoKbps = VideoMessage.Limits.videoKbps
        var audioKbps = VideoMessage.Limits.audioKbps
        /// 48 kHz, or 44.1 where the phone records only that.
        var audioSampleRate: Double = 48_000
    }

    /// A file written whole.
    struct Written: Equatable {
        let url: URL
        /// The length of the pictures, from the first to the end of the last.
        let durationMs: Int
        let side: Int
    }

    let url: URL
    let settings: Settings
    private let writer: AVAssetWriter
    private let videoInput: AVAssetWriterInput
    private let audioInput: AVAssetWriterInput?
    private let adaptor: AVAssetWriterInputPixelBufferAdaptor
    private var firstTime: CMTime?
    /// The last picture taken, written or waiting to be.
    private var lastTime: CMTime?
    private var ended = false
    /// What a source that is not live gave and an input was not ready for yet (appendPictureWaiting).
    private var waitingPictures: [(buffer: CVPixelBuffer, time: CMTime, turn: Int, mirrored: Bool)] = []
    private var waitingSounds: [CMSampleBuffer] = []
    /// How much may wait before the source is held back.
    private static let mostWaiting = 30
    private static let pictures = CIContext(options: [kCIContextUseSoftwareRenderer: false])

    /// The output settings of the pictures: H.264 Main at level 3.1, the target rate, a key frame every second.
    static func videoSettings(_ settings: Settings) -> [String: Any] {
        return [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: settings.side,
            AVVideoHeightKey: settings.side,
            AVVideoScalingModeKey: AVVideoScalingModeResizeAspectFill,
            AVVideoCompressionPropertiesKey: [
                AVVideoAverageBitRateKey: settings.videoKbps * 1_000,
                AVVideoProfileLevelKey: AVVideoProfileLevelH264Main31,
                AVVideoExpectedSourceFrameRateKey: settings.fps,
                AVVideoMaxKeyFrameIntervalKey: settings.fps,
                AVVideoAllowFrameReorderingKey: false,
            ],
        ]
    }

    /// The output settings of the sound: AAC-LC, one channel, at the rate of the contract.
    static func audioSettings(_ settings: Settings) -> [String: Any] {
        return [
            AVFormatIDKey: kAudioFormatMPEG4AAC,
            AVNumberOfChannelsKey: 1,
            AVSampleRateKey: settings.audioSampleRate,
            AVEncoderBitRateKey: settings.audioKbps * 1_000,
        ]
    }

    /// A writer of a new file at `url` (any file there goes). `realTime`: the pictures come as they are taken, and one
    /// the encoder is not ready for is dropped; a source that is not live waits for it instead (appendWaiting).
    init(url: URL, settings: Settings = Settings(), withAudio: Bool = true, realTime: Bool = true) throws {
        self.url = url
        self.settings = settings
        try? FileManager.default.removeItem(at: url)
        do {
            writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        }
        catch {
            throw Failure.cannotWrite
        }
        writer.shouldOptimizeForNetworkUse = true
        // Nothing of the camera: no place, no device, no date beyond the container's own.
        writer.metadata = []

        let video = VideoMessageWriter.videoSettings(settings)
        guard writer.canApply(outputSettings: video, forMediaType: .video) else {
            throw Failure.cannotWrite
        }
        videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: video)
        videoInput.expectsMediaDataInRealTime = realTime
        videoInput.transform = .identity
        adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: videoInput, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: settings.side,
            kCVPixelBufferHeightKey as String: settings.side,
        ])
        guard writer.canAdd(videoInput) else {
            throw Failure.cannotWrite
        }
        writer.add(videoInput)

        if withAudio {
            let audio = VideoMessageWriter.audioSettings(settings)
            guard writer.canApply(outputSettings: audio, forMediaType: .audio) else {
                throw Failure.cannotWrite
            }
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: audio)
            input.expectsMediaDataInRealTime = realTime
            guard writer.canAdd(input) else {
                throw Failure.cannotWrite
            }
            writer.add(input)
            audioInput = input
        }
        else {
            audioInput = nil
        }
        guard writer.startWriting() else {
            throw Failure.cannotWrite
        }
    }

    /// The length written so far, in milliseconds.
    var writtenMs: Int {
        guard let first = firstTime, let last = lastTime else {
            return 0
        }
        return VideoMessageWriter.milliseconds(CMTimeAdd(CMTimeSubtract(last, first), frameDuration))
    }

    private var frameDuration: CMTime {
        return CMTime(value: 1, timescale: CMTimeScale(settings.fps))
    }

    /// Whether a picture taken at `time` is taken: one that comes sooner than a frame after the last is passed over, so
    /// the file never has more than `fps` a second, and none from the minute on (section 1). The first starts the file.
    private func takes(pictureAt time: CMTime) -> Bool {
        guard !ended, writer.status == .writing, time.isValid else {
            return false
        }
        if let last = lastTime {
            // A frame of 30 a second, less a little for the camera's own jitter.
            let soonest = CMTimeSubtract(CMTimeAdd(last, frameDuration), CMTime(value: 2, timescale: 1_000))
            guard CMTimeCompare(time, soonest) >= 0 else {
                return false
            }
        }
        if let first = firstTime {
            guard VideoMessageWriter.milliseconds(CMTimeSubtract(time, first)) < VideoMessage.Limits.maxMs else {
                return false
            }
        }
        else {
            writer.startSession(atSourceTime: time)
            firstTime = time
        }
        return true
    }

    /// Whether sound taken at `time` belongs to the file: from the first picture to the minute.
    private func takes(soundAt time: CMTime) -> Bool {
        guard !ended, writer.status == .writing, audioInput != nil, let first = firstTime, CMTimeCompare(time, first) >= 0 else {
            return false
        }
        return VideoMessageWriter.milliseconds(CMTimeSubtract(time, first)) < VideoMessage.Limits.maxMs
    }

    /// A picture taken at `time` (a live source), turned clockwise by `turn` to stand and then, when `mirrored`, mirrored
    /// left to right: its centre square, scaled to the side, written as the next frame when the encoder is ready for it.
    /// False when it was not written.
    @discardableResult
    func appendPicture(_ buffer: CVPixelBuffer, at time: CMTime, turn: Int = 0, mirrored: Bool = false) -> Bool {
        guard videoInput.isReadyForMoreMediaData, takes(pictureAt: time) else {
            return false
        }
        lastTime = time
        return write(picture: buffer, at: time, turn: turn, mirrored: mirrored)
    }

    /// Sound taken at the time it carries (a live source); what comes before the first picture is passed over.
    @discardableResult
    func appendSound(_ sample: CMSampleBuffer) -> Bool {
        guard let input = audioInput, input.isReadyForMoreMediaData, takes(soundAt: CMSampleBufferGetPresentationTimeStamp(sample)) else {
            return false
        }
        return input.append(sample)
    }

    /// A picture of a source that is not live (the tests' frames), which gives faster than the encoder takes: what an
    /// input is not ready for waits here, and each call writes what the inputs take. Neither input is waited for alone:
    /// AVAssetWriter holds one back until the other catches up, and a source blocked on one never gave the other.
    @discardableResult
    func appendPictureWaiting(_ buffer: CVPixelBuffer, at time: CMTime, turn: Int = 0, mirrored: Bool = false) -> Bool {
        guard takes(pictureAt: time) else {
            return false
        }
        lastTime = time
        waitingPictures.append((buffer, time, turn, mirrored))
        writeWaiting(until: VideoMessageWriter.mostWaiting)
        return true
    }

    @discardableResult
    func appendSoundWaiting(_ sample: CMSampleBuffer) -> Bool {
        guard takes(soundAt: CMSampleBufferGetPresentationTimeStamp(sample)) else {
            return false
        }
        waitingSounds.append(sample)
        writeWaiting(until: VideoMessageWriter.mostWaiting)
        return true
    }

    /// Writes what waits while the inputs take it, until at most `most` wait (at most 20 s).
    private func writeWaiting(until most: Int) {
        let until = Date(timeIntervalSinceNow: 20)
        repeat {
            var wrote = true
            while wrote {
                wrote = false
                if let picture = waitingPictures.first, videoInput.isReadyForMoreMediaData {
                    waitingPictures.removeFirst()
                    _ = write(picture: picture.buffer, at: picture.time, turn: picture.turn, mirrored: picture.mirrored)
                    wrote = true
                }
                if let sound = waitingSounds.first, let input = audioInput, input.isReadyForMoreMediaData {
                    waitingSounds.removeFirst()
                    _ = input.append(sound)
                    wrote = true
                }
            }
            if waitingPictures.count + waitingSounds.count <= most || writer.status != .writing {
                return
            }
            usleep(2_000)
        } while Date() < until
    }

    private func write(picture buffer: CVPixelBuffer, at time: CMTime, turn: Int, mirrored: Bool) -> Bool {
        guard let square = squarePicture(of: buffer, turn: turn, mirrored: mirrored) else {
            return false
        }
        return adaptor.append(square, withPresentationTime: time)
    }

    /// Ends the file: `done` hears it written whole, or why not, on the main queue.
    func finish(_ done: @escaping (Result<Written, Failure>) -> Void) {
        guard !ended else {
            return
        }
        // What a source that is not live gave goes in before the end.
        if writer.status == .writing {
            writeWaiting(until: 0)
        }
        ended = true
        guard let first = firstTime, let last = lastTime, writer.status == .writing else {
            writer.cancelWriting()
            try? FileManager.default.removeItem(at: url)
            DispatchQueue.main.async {
                done(.failure(self.firstTime == nil ? .noPictures : .cannotWrite))
            }
            return
        }
        let end = CMTimeAdd(last, frameDuration)
        writer.endSession(atSourceTime: end)
        videoInput.markAsFinished()
        audioInput?.markAsFinished()
        let durationMs = VideoMessageWriter.milliseconds(CMTimeSubtract(end, first))
        let side = settings.side
        writer.finishWriting { [writer, url] in
            let result: Result<Written, Failure> = writer.status == .completed
                ? .success(Written(url: url, durationMs: durationMs, side: side))
                : .failure(.cannotWrite)
            if case .failure = result {
                try? FileManager.default.removeItem(at: url)
            }
            DispatchQueue.main.async {
                done(result)
            }
        }
    }

    /// Ends the file and deletes it: Cancel, Delete, a recording under a second.
    func cancel() {
        guard !ended else {
            return
        }
        ended = true
        if writer.status == .writing {
            writer.cancelWriting()
        }
        try? FileManager.default.removeItem(at: url)
    }

    /// The centre square of `buffer` turned clockwise by `turn` and, when `mirrored`, mirrored after the turn, scaled to
    /// the side, in a buffer of the writer's pool.
    private func squarePicture(of buffer: CVPixelBuffer, turn: Int, mirrored: Bool) -> CVPixelBuffer? {
        guard let pool = adaptor.pixelBufferPool else {
            return nil
        }
        var made: CVPixelBuffer?
        guard CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made) == kCVReturnSuccess, let target = made else {
            return nil
        }
        let side = CGFloat(settings.side)
        let standing = VideoMessageUpright.turned(CIImage(cvPixelBuffer: buffer), by: turn)
        let image = mirrored ? VideoMessageUpright.mirrored(standing) : standing
        let crop = VideoMessageWriter.centreSquare(of: image.extent.size)
        guard crop.width > 0 else {
            return nil
        }
        let scale = side / crop.width
        let placed = image.cropped(to: crop)
            .transformed(by: CGAffineTransform(translationX: -crop.minX, y: -crop.minY))
            .transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        VideoMessageWriter.pictures.render(placed, to: target, bounds: CGRect(x: 0, y: 0, width: side, height: side),
                                           colorSpace: CGColorSpaceCreateDeviceRGB())
        return target
    }

    /// The largest square in the middle of a picture of `size`, on whole pixels.
    static func centreSquare(of size: CGSize) -> CGRect {
        let side = floor(min(size.width, size.height))
        return CGRect(x: floor((size.width - side) / 2), y: floor((size.height - side) / 2), width: side, height: side)
    }

    static func milliseconds(_ time: CMTime) -> Int {
        guard time.isValid, time.timescale > 0 else {
            return 0
        }
        return Int((Double(time.value) * 1_000 / Double(time.timescale)).rounded())
    }
}

/// KHANDAQ (task 30, docs/VIDEO-MESSAGES.md section 2 "Upright", vectors `uprights`): a picture stands as the phone is
/// held once it is turned clockwise by the angle for a capture level with the horizon (the rotation coordinator's, or
/// before iOS 17 that of how the phone is held), less what its connection turned already; it is never mirrored. The one
/// place the turn is reckoned and made, for the camera and the tests alike.
enum VideoMessageUpright {
    /// The clockwise quarter turn, 0, 90, 180 or 270, a picture still needs: the rotation coordinator's angle for a
    /// capture level with the horizon, less what the connection that gave the picture turned already (Apple: a
    /// connection may turn by default, the Center Stage front camera's does).
    static func turn(horizonLevelAngle: CGFloat, connectionAngle: CGFloat) -> Int {
        let quarters = Int(((horizonLevelAngle - connectionAngle) / 90).rounded())
        return (((quarters % 4) + 4) % 4) * 90
    }

    /// Before iOS 17, which has no rotation coordinator: the angle for a capture level with the horizon from how the phone
    /// is held, in the angles of AVCaptureConnection (AirCallCamera.videoOrientation): upright 90, upside down 270, on
    /// its side with the home button on the right (UIDeviceOrientation.landscapeLeft) 0, the other side 180. Lying flat
    /// or not known, the last angle stays.
    static func horizonLevelAngle(holding orientation: UIDeviceOrientation, last: CGFloat) -> CGFloat {
        switch orientation {
            case .portrait:
                return 90
            case .portraitUpsideDown:
                return 270
            case .landscapeLeft:
                return 0
            case .landscapeRight:
                return 180
            default:
                return last
        }
    }

    /// `image` turned clockwise by `turn` degrees (a multiple of 90; anything else is no turn), its extent from the
    /// origin. Nothing is mirrored.
    static func turned(_ image: CIImage, by turn: Int) -> CIImage {
        let orientation: CGImagePropertyOrientation
        switch ((turn % 360) + 360) % 360 {
            case 90:
                orientation = .right
            case 180:
                orientation = .down
            case 270:
                orientation = .left
            default:
                return image
        }
        let standing = image.oriented(orientation)
        return standing.transformed(by: CGAffineTransform(translationX: -standing.extent.minX, y: -standing.extent.minY))
    }

    /// KHANDAQ (task 43, section 2 "Mirror video messages"; the reference's `sent`): whether the file is mirrored: the
    /// live circle's mirror (the front camera's) with the setting on; never otherwise.
    static func fileMirrored(liveMirrored: Bool, setting: Bool) -> Bool {
        return liveMirrored && setting
    }

    /// KHANDAQ (task 43): `image` mirrored left to right, as a mirror shows it (left as its pixels are stored), its extent
    /// from the origin: a standing picture of the front camera as the live circle showed it.
    static func mirrored(_ image: CIImage) -> CIImage {
        let flipped = image.oriented(.upMirrored)
        return flipped.transformed(by: CGAffineTransform(translationX: -flipped.extent.minX, y: -flipped.extent.minY))
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 2): a circle that came out over the cap is made once more at the
/// lower rate (`retryVideoKbps`): its pictures read back and encoded again, its sound copied as it is. Still over, it is
/// not sent.
enum VideoMessageRetry {
    /// Gives `written` back when it is at most `cap` bytes; else makes it once more at the retry rate into `url` and gives
    /// that when it is at most the cap, deleting the first; else `.overCap`, deleting both. On the main queue.
    static func underCap(_ written: VideoMessageWriter.Written, cap: Int64 = VideoMessage.Limits.capBytes,
                         into url: URL, done: @escaping (Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>) -> Void) {
        guard size(of: written.url) > cap else {
            DispatchQueue.main.async {
                done(.success(written))
            }
            return
        }
        var settings = VideoMessageWriter.Settings()
        settings.side = written.side
        settings.videoKbps = VideoMessage.Limits.retryVideoKbps
        DispatchQueue.global(qos: .userInitiated).async {
            let again = reencode(written, settings: settings, into: url)
            try? FileManager.default.removeItem(at: written.url)
            let result: Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>
            if let again = again, size(of: again.url) <= cap {
                result = .success(again)
            }
            else {
                try? FileManager.default.removeItem(at: url)
                result = .failure(.overCap)
            }
            DispatchQueue.main.async {
                done(result)
            }
        }
    }

    static func size(of url: URL) -> Int64 {
        return ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.int64Value ?? Int64.max
    }

    /// The pictures of `written` encoded again at `settings`, its sound passed through; nil when it could not be read or
    /// written. Blocks: off the main queue.
    private static func reencode(_ written: VideoMessageWriter.Written, settings: VideoMessageWriter.Settings,
                                 into url: URL) -> VideoMessageWriter.Written? {
        let asset = AVURLAsset(url: written.url)
        guard let reader = try? AVAssetReader(asset: asset),
              let videoTrack = asset.tracks(withMediaType: .video).first else {
            return nil
        }
        let pictures = AVAssetReaderTrackOutput(track: videoTrack, outputSettings: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
        ])
        guard reader.canAdd(pictures) else {
            return nil
        }
        reader.add(pictures)
        let audioTrack = asset.tracks(withMediaType: .audio).first
        let sound = audioTrack.map { AVAssetReaderTrackOutput(track: $0, outputSettings: nil) }
        if let sound = sound {
            guard reader.canAdd(sound) else {
                return nil
            }
            reader.add(sound)
        }
        guard let writer = try? AVAssetWriter(outputURL: url, fileType: .mp4) else {
            return nil
        }
        try? FileManager.default.removeItem(at: url)
        writer.shouldOptimizeForNetworkUse = true
        writer.metadata = []
        let videoInput = AVAssetWriterInput(mediaType: .video, outputSettings: VideoMessageWriter.videoSettings(settings))
        videoInput.expectsMediaDataInRealTime = false
        guard writer.canAdd(videoInput) else {
            return nil
        }
        writer.add(videoInput)
        var audioInput: AVAssetWriterInput?
        if let track = audioTrack {
            let hint = (track.formatDescriptions.first).map { $0 as! CMFormatDescription }
            let input = AVAssetWriterInput(mediaType: .audio, outputSettings: nil, sourceFormatHint: hint)
            input.expectsMediaDataInRealTime = false
            guard writer.canAdd(input) else {
                return nil
            }
            writer.add(input)
            audioInput = input
        }
        guard reader.startReading(), writer.startWriting() else {
            return nil
        }
        writer.startSession(atSourceTime: kCMTimeZero)
        let group = DispatchGroup()
        let queue = DispatchQueue(label: "khandaq.videomessage.retry")
        func pump(_ input: AVAssetWriterInput, _ output: AVAssetReaderTrackOutput) {
            group.enter()
            input.requestMediaDataWhenReady(on: queue) {
                while input.isReadyForMoreMediaData {
                    guard let sample = output.copyNextSampleBuffer(), input.append(sample) else {
                        input.markAsFinished()
                        group.leave()
                        return
                    }
                }
            }
        }
        pump(videoInput, pictures)
        if let input = audioInput, let output = sound {
            pump(input, output)
        }
        group.wait()
        guard reader.status == .completed else {
            writer.cancelWriting()
            return nil
        }
        let finished = DispatchSemaphore(value: 0)
        writer.finishWriting {
            finished.signal()
        }
        finished.wait()
        guard writer.status == .completed else {
            return nil
        }
        return VideoMessageWriter.Written(url: url, durationMs: written.durationMs, side: written.side)
    }
}
