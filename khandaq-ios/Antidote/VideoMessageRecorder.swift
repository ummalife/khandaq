// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (task 26): where the pictures and the sound of a circle come from: the camera and the microphone in the app
/// (VideoMessageCamera), a source of generated frames and a tone in the tests. The recorder takes whichever it is given
/// and runs the same writing path for both.
protocol VideoMessageSource: AnyObject {
    /// What the source sees, for the live circle: the front camera's picture mirrored, as a mirror is.
    var previewLayer: CALayer { get }
    /// The pictures come as they are taken (a camera): one the encoder is not ready for is dropped. A source that is not
    /// live is waited for instead.
    var isLive: Bool { get }
    /// The rate of its sound: 48 kHz, or 44.1 where the phone records only that.
    var soundSampleRate: Double { get }
    /// Starts, handing every picture (upright, not mirrored) and every piece of sound to the blocks on `queue`; `failed`
    /// on the main queue when it cannot start or stops by itself (another app took the camera).
    func start(on queue: DispatchQueue,
               picture: @escaping (CVPixelBuffer, CMTime) -> Void,
               sound: @escaping (CMSampleBuffer) -> Void,
               failed: @escaping () -> Void)
    /// Front to back and back; the recording goes on.
    func switchCamera()
    /// Stops at once: the camera and the microphone are released.
    func stop()
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1, 2 and 6): one recording of a circle: the source runs, its
/// pictures and sound go into the file, the minute stops it, and its end gives the file or nothing. Recording happens
/// only between start and stop or cancel; the source is released the moment it ends.
final class VideoMessageRecorder {
    /// The source of every new recorder: the camera, or what a test puts here.
    static var makeSource: () -> VideoMessageSource = { VideoMessageCamera() }

    /// Where a circle is written before it is sent: the app's private storage.
    static func directory() -> URL {
        // KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1): the second space stages them in its temporary folder.
        if OpenSpace.current != nil {
            return SpaceFiles.appFolder("KhandaqVideoMessages", staging: true)
        }
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let directory = base.appendingPathComponent("KhandaqVideoMessages", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        return directory
    }

    let source: VideoMessageSource
    private let queue = DispatchQueue(label: "khandaq.videomessage.capture", qos: .userInitiated)
    private let writer: VideoMessageWriter
    private var stopped = false
    private var minuteSaid = false
    /// The length written, told on the main queue as it grows.
    var onProgress: ((Int) -> Void)?
    /// The minute is written: the recording takes nothing more (section 1); on the main queue.
    var onMinute: (() -> Void)?
    /// The source failed: nothing will be sent; on the main queue.
    var onFailure: (() -> Void)?
    private(set) var elapsedMs = 0

    init(source: VideoMessageSource = VideoMessageRecorder.makeSource(), settings: VideoMessageWriter.Settings? = nil,
         url: URL = VideoMessageRecorder.directory().appendingPathComponent(UUID().uuidString + ".mp4")) throws {
        self.source = source
        var written = settings ?? VideoMessageWriter.Settings()
        written.audioSampleRate = source.soundSampleRate
        writer = try VideoMessageWriter(url: url, settings: written, realTime: source.isLive)
    }

    deinit {
        if !stopped {
            source.stop()
            writer.cancel()
        }
    }

    var fileURL: URL {
        return writer.url
    }

    func start() {
        let live = source.isLive
        source.start(on: queue, picture: { [weak self] buffer, time in
            guard let self = self, !self.stopped else {
                return
            }
            let written = live ? self.writer.appendPicture(buffer, at: time) : self.writer.appendPictureWaiting(buffer, at: time)
            guard written else {
                return
            }
            let elapsed = self.writer.writtenMs
            let minute = VideoMessage.stopsAt(elapsedMs: elapsed)
            if minute {
                // Nothing more is taken: the writer ends at the minute, whatever the source still sends.
                self.stopped = true
            }
            DispatchQueue.main.async {
                self.elapsedMs = elapsed
                self.onProgress?(elapsed)
                if minute && !self.minuteSaid {
                    self.minuteSaid = true
                    self.onMinute?()
                }
            }
        }, sound: { [weak self] sample in
            guard let self = self, !self.stopped else {
                return
            }
            if live {
                self.writer.appendSound(sample)
            }
            else {
                self.writer.appendSoundWaiting(sample)
            }
        }, failed: { [weak self] in
            self?.cancel()
            self?.onFailure?()
        })
    }

    func switchCamera() {
        source.switchCamera()
    }

    /// Ends the recording: the source goes at once, and `done` hears the file written whole (with its length), or why
    /// not, on the main queue.
    func stop(_ done: @escaping (Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>) -> Void) {
        source.stop()
        queue.async {
            self.stopped = true
            self.writer.finish(done)
        }
    }

    /// Ends the recording and deletes what was written: Cancel, a slide to cancel, leaving the conversation.
    func cancel() {
        source.stop()
        queue.async {
            self.stopped = true
            self.writer.cancel()
        }
    }
}

/// KHANDAQ (task 26): what is sent of a written circle: the file under the name of the contract, in a folder of its own
/// so that its name is the one that goes, and its id, a tag whose length is the file's (section 3).
struct VideoMessageOutgoing: Equatable {
    let path: String
    let tagHex: String
    let durationMs: Int

    /// The tag of `written` and its file moved under a new circle's name; nil when it cannot be (a length the contract
    /// does not allow is clamped to it first: a minute written as 60 033 ms is a minute).
    static func make(from written: VideoMessageWriter.Written,
                     in directory: URL = VideoMessageRecorder.directory()) -> VideoMessageOutgoing? {
        let duration = min(max(written.durationMs, VideoMessage.Limits.minMs), VideoMessage.Limits.maxMs)
        guard let tag = VideoMessage.newTagHex(durationMs: duration, side: written.side) else {
            return nil
        }
        let folder = directory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let target = folder.appendingPathComponent(VideoMessage.newFileName())
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            try FileManager.default.moveItem(at: written.url, to: target)
        }
        catch {
            try? FileManager.default.removeItem(at: folder)
            return nil
        }
        return VideoMessageOutgoing(path: target.path, tagHex: tag, durationMs: duration)
    }

    /// The file and its folder go: Delete on the preview, or after the core took its own copy.
    func discard() {
        let folder = URL(fileURLWithPath: path).deletingLastPathComponent()
        try? FileManager.default.removeItem(atPath: path)
        try? FileManager.default.removeItem(at: folder)
    }
}

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 2): the camera and the microphone of a circle: the front camera
/// first, 640 by 480 at 30 frames a second, the pictures turned upright and not mirrored on their way to the file (the
/// preview is mirrored, as a mirror is), and the microphone's sound. Read by the tests through `plan`; it never runs in
/// them.
final class VideoMessageCamera: NSObject, VideoMessageSource, AVCaptureVideoDataOutputSampleBufferDelegate,
                                AVCaptureAudioDataOutputSampleBufferDelegate {
    /// How the session is made, in one place, so that it can be read without a camera.
    struct Plan: Equatable {
        var firstPosition = AVCaptureDevice.Position.front
        var preset = AVCaptureSession.Preset.vga640x480
        var pixelFormat = kCVPixelFormatType_32BGRA
        var fps = VideoMessage.Limits.fps
        /// The pictures to the file: upright (90 degrees from the sensor), not mirrored.
        var fileRotationAngle: CGFloat = 90
        var fileMirrored = false
        /// The live picture of the front camera: mirrored.
        var previewMirroredForFront = true
        var discardsLateFrames = true
    }

    static let plan = Plan()

    private let session = AVCaptureSession()
    private let videoOutput = AVCaptureVideoDataOutput()
    private let audioOutput = AVCaptureAudioDataOutput()
    private let preview: AVCaptureVideoPreviewLayer
    private var position = VideoMessageCamera.plan.firstPosition
    private var picture: ((CVPixelBuffer, CMTime) -> Void)?
    private var sound: ((CMSampleBuffer) -> Void)?
    private var failed: (() -> Void)?
    private var observers: [NSObjectProtocol] = []
    private let sessionQueue = DispatchQueue(label: "khandaq.videomessage.session")

    override init() {
        preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        super.init()
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    var previewLayer: CALayer {
        return preview
    }

    var isLive: Bool {
        return true
    }

    var soundSampleRate: Double {
        // The session's own rate: 48 kHz, or 44.1 where the phone records only that.
        return AVAudioSession.sharedInstance().sampleRate >= 47_000 ? 48_000 : 44_100
    }

    func start(on queue: DispatchQueue, picture: @escaping (CVPixelBuffer, CMTime) -> Void,
               sound: @escaping (CMSampleBuffer) -> Void, failed: @escaping () -> Void) {
        self.picture = picture
        self.sound = sound
        self.failed = failed
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .AVCaptureSessionRuntimeError, object: session, queue: .main) { [weak self] _ in
            self?.fail()
        })
        // Another app took the camera (a call, the system's camera): the circle could not be recorded.
        observers.append(center.addObserver(forName: .AVCaptureSessionWasInterrupted, object: session, queue: .main) { [weak self] _ in
            self?.fail()
        })
        sessionQueue.async { [weak self] in
            guard let self = self else {
                return
            }
            guard self.configure(queue: queue) else {
                DispatchQueue.main.async {
                    self.fail()
                }
                return
            }
            self.session.startRunning()
        }
    }

    private func fail() {
        let failed = self.failed
        self.failed = nil
        stop()
        failed?()
    }

    /// The session as the plan says: the camera at `position`, the microphone, both outputs to `queue`.
    private func configure(queue: DispatchQueue) -> Bool {
        let plan = VideoMessageCamera.plan
        session.beginConfiguration()
        defer {
            session.commitConfiguration()
        }
        if session.canSetSessionPreset(plan.preset) {
            session.sessionPreset = plan.preset
        }
        guard attachCamera(at: position),
              let microphone = AVCaptureDevice.default(for: .audio),
              let micInput = try? AVCaptureDeviceInput(device: microphone),
              session.canAddInput(micInput) else {
            return false
        }
        session.addInput(micInput)
        videoOutput.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: plan.pixelFormat]
        videoOutput.alwaysDiscardsLateVideoFrames = plan.discardsLateFrames
        videoOutput.setSampleBufferDelegate(self, queue: queue)
        audioOutput.setSampleBufferDelegate(self, queue: queue)
        guard session.canAddOutput(videoOutput), session.canAddOutput(audioOutput) else {
            return false
        }
        session.addOutput(videoOutput)
        session.addOutput(audioOutput)
        turnConnections()
        return true
    }

    private func attachCamera(at position: AVCaptureDevice.Position) -> Bool {
        let plan = VideoMessageCamera.plan
        guard let camera = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
              let input = try? AVCaptureDeviceInput(device: camera),
              session.canAddInput(input) else {
            return false
        }
        session.addInput(input)
        if (try? camera.lockForConfiguration()) != nil {
            let frame = CMTime(value: 1, timescale: CMTimeScale(plan.fps))
            if camera.activeFormat.videoSupportedFrameRateRanges.contains(where: { $0.maxFrameRate >= Double(plan.fps) }) {
                camera.activeVideoMinFrameDuration = frame
                camera.activeVideoMaxFrameDuration = frame
            }
            camera.unlockForConfiguration()
        }
        return true
    }

    /// The file's pictures upright and not mirrored; the preview of the front camera mirrored.
    private func turnConnections() {
        let plan = VideoMessageCamera.plan
        if let connection = videoOutput.connection(with: .video) {
            VideoMessageCamera.turn(connection, by: plan.fileRotationAngle)
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = plan.fileMirrored
            }
        }
        if let connection = preview.connection {
            VideoMessageCamera.turn(connection, by: plan.fileRotationAngle)
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = plan.previewMirroredForFront && position == .front
            }
        }
    }

    /// Upright: 90 degrees from the sensor (portrait), by the angle where the system has it.
    private static func turn(_ connection: AVCaptureConnection, by angle: CGFloat) {
        if #available(iOS 17.0, *) {
            if connection.isVideoRotationAngleSupported(angle) {
                connection.videoRotationAngle = angle
            }
        }
        else if connection.isVideoOrientationSupported {
            connection.videoOrientation = AirCallCamera.videoOrientation(forRotationAngle: angle)
        }
    }

    func switchCamera() {
        sessionQueue.async { [weak self] in
            guard let self = self, self.session.isRunning else {
                return
            }
            let next: AVCaptureDevice.Position = self.position == .front ? .back : .front
            self.session.beginConfiguration()
            let cameras = self.session.inputs.compactMap { $0 as? AVCaptureDeviceInput }.filter { $0.device.hasMediaType(.video) }
            cameras.forEach { self.session.removeInput($0) }
            if self.attachCamera(at: next) {
                self.position = next
            }
            else {
                // The other camera is not there: back to this one.
                _ = self.attachCamera(at: self.position)
            }
            self.turnConnections()
            self.session.commitConfiguration()
        }
    }

    func stop() {
        picture = nil
        sound = nil
        videoOutput.setSampleBufferDelegate(nil, queue: nil)
        audioOutput.setSampleBufferDelegate(nil, queue: nil)
        let session = self.session
        sessionQueue.async {
            if session.isRunning {
                session.stopRunning()
            }
            // The camera and the microphone are let go at once.
            session.inputs.forEach { session.removeInput($0) }
            session.outputs.forEach { session.removeOutput($0) }
        }
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        if output === videoOutput {
            guard let buffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
                return
            }
            picture?(buffer, CMSampleBufferGetPresentationTimeStamp(sampleBuffer))
        }
        else {
            sound?(sampleBuffer)
        }
    }
}
