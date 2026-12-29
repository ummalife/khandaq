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
    /// Starts, handing every picture (never mirrored) with the clockwise turn it still needs to stand as the phone is held
    /// (0, 90, 180 or 270; 0 for pictures that stand already) and whether the live circle shows it mirrored (the front
    /// camera's, task 43), and every piece of sound, to the blocks on `queue`; `failed` on the main queue when it cannot
    /// start or stops by itself (another app took the camera).
    func start(on queue: DispatchQueue,
               picture: @escaping (CVPixelBuffer, CMTime, Int, Bool) -> Void,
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
///
/// KHANDAQ (task 43, section 2 "Mirror video messages"): with that setting on as the recording starts, the pictures the
/// live circle shows mirrored (the front camera's) are written mirrored too, each as it comes, so Switch camera on a
/// locked recording mirrors the front camera's and not the back one's.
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
    /// KHANDAQ (task 43, SET-16): Mirror video messages, as the recorder was made; it holds until the recording ends.
    let mirrorsLiveMirror: Bool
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
    /// KHANDAQ (APP-10, 16.12.2026): when the recording began by the clock of the frames (CACurrentMediaTime), set as
    /// its first picture is written; on the main queue.
    private(set) var beganAt: CFTimeInterval?

    /// KHANDAQ (APP-10, 16.12.2026): the time recorded at `now`, read once a frame for the ring (VideoMessageSession):
    /// of a camera, by the clock since the recording began, so the ring moves between its pictures too, never short of
    /// what is written nor past the minute; of a source that is not live (a file of the tests), what is written.
    func recordedMs(now: CFTimeInterval = CACurrentMediaTime()) -> Int {
        guard source.isLive, let began = beganAt else {
            return elapsedMs
        }
        return min(VideoMessage.Limits.maxMs, max(elapsedMs, Int((now - began) * 1_000)))
    }

    init(source: VideoMessageSource = VideoMessageRecorder.makeSource(), settings: VideoMessageWriter.Settings? = nil,
         url: URL = VideoMessageRecorder.directory().appendingPathComponent(UUID().uuidString + ".mp4"),
         mirrorsLiveMirror: Bool = UserDefaultsManager().mirrorVideoMessages) throws {
        self.source = source
        self.mirrorsLiveMirror = mirrorsLiveMirror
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
        let mirrorsLiveMirror = self.mirrorsLiveMirror
        source.start(on: queue, picture: { [weak self] buffer, time, turn, mirroredLive in
            guard let self = self, !self.stopped else {
                return
            }
            let mirrored = VideoMessageUpright.fileMirrored(liveMirrored: mirroredLive, setting: mirrorsLiveMirror)
            let written = live ? self.writer.appendPicture(buffer, at: time, turn: turn, mirrored: mirrored)
                : self.writer.appendPictureWaiting(buffer, at: time, turn: turn, mirrored: mirrored)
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
                if self.beganAt == nil {
                    self.beganAt = CACurrentMediaTime() - Double(elapsed) / 1_000
                }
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
///
/// KHANDAQ (task 30, section 2 "Upright"): the turn follows how the phone is held. On iOS 17 and later the video data
/// output's connection takes the angle the rotation coordinator of the camera in use gives for a capture level with the
/// horizon (the system turns the pixels as each camera needs, front and back, and mirrors nothing), and the live circle
/// takes its angle for the preview; before iOS 17 the connection takes the orientation of how the phone is held
/// (UIDevice) and the live circle the screen's. Each picture goes with what is left to turn, the angle less the
/// connection's (VideoMessageUpright), which the writer turns in its pixels: nothing when the connection took the angle.
/// The connection used to be turned a fixed quarter from the sensor, which stood the owner's circle on its side
/// (13.12.2026): a camera mounted otherwise (Apple: the Center Stage front camera of the iPhone 17 line) and a phone held
/// on its side need another.
///
/// KHANDAQ (task 55, 29.12.2026): the camera at a side is the one a call takes there (OCTCameraChoice): at the front
/// the Center Stage front camera where the phone has one, a builtInUltraWideCamera by Apple's account, which the
/// wide-angle camera alone is not. Its preset and its shape stay as they were: the writer cuts the centre square of
/// whatever shape its pictures come in. The camera comes first and its preset after it, set only where the session can
/// take it with that camera; else the wide-angle camera at that side with it, the camera taken before; else the
/// smallest format of 480 lines or more (OCTCameraChoice take). The session never stays without a camera there.
final class VideoMessageCamera: NSObject, VideoMessageSource, AVCaptureVideoDataOutputSampleBufferDelegate,
                                AVCaptureAudioDataOutputSampleBufferDelegate {
    /// How the session is made, in one place, so that it can be read without a camera.
    struct Plan: Equatable {
        var firstPosition = AVCaptureDevice.Position.front
        var preset = AVCaptureSession.Preset.vga640x480
        var pixelFormat = kCVPixelFormatType_32BGRA
        var fps = VideoMessage.Limits.fps
        /// The angle of a phone held upright, until the coordinator or the phone says another (iOS before 17 starts
        /// with it, and keeps the last angle while the phone lies flat).
        var uprightRotationAngle: CGFloat = 90
        /// The pictures to the file: not mirrored by the connection (with Mirror video messages on, the writer mirrors
        /// the front camera's after their turn, task 43).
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
    private var picture: ((CVPixelBuffer, CMTime, Int, Bool) -> Void)?
    private var sound: ((CMSampleBuffer) -> Void)?
    private var failed: (() -> Void)?
    private var observers: [NSObjectProtocol] = []
    private let sessionQueue = DispatchQueue(label: "khandaq.videomessage.session")
    /// The rotation coordinator of the camera in use (iOS 17 and later), made anew with each camera, and what watches it;
    /// on the session queue.
    private var coordinator: AnyObject?
    private var coordinatorObservers: [NSKeyValueObservation] = []
    /// The angle for a capture level with the horizon (the coordinator's, or before iOS 17 that of how the phone is held);
    /// read on the capture queue.
    private let angleLock = NSLock()
    private var horizonLevelCaptureAngle: CGFloat = VideoMessageCamera.plan.uprightRotationAngle
    /// Before iOS 17: the phone's orientation is watched while the camera runs.
    private var watchesDevice = false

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

    func start(on queue: DispatchQueue, picture: @escaping (CVPixelBuffer, CMTime, Int, Bool) -> Void,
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
        if #unavailable(iOS 17.0) {
            // Before iOS 17 there is no coordinator: how the phone is held turns the file, the screen the live circle.
            UIDevice.current.beginGeneratingDeviceOrientationNotifications()
            watchesDevice = true
            setHorizonLevelCaptureAngle(VideoMessageUpright.horizonLevelAngle(holding: UIDevice.current.orientation,
                                                                              last: VideoMessageCamera.plan.uprightRotationAngle))
            observers.append(center.addObserver(forName: .UIDeviceOrientationDidChange, object: nil, queue: .main) { [weak self] _ in
                self?.phoneTurned()
            })
        }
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
        // The preset comes with the camera, after it (attachCamera).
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

    /// The camera at `position` into the session, which holds none: the camera first, then the plan's preset, set only
    /// where the session can take it with that camera; else the wide-angle camera at that side, else the smallest
    /// format (OCTCameraChoice take). On the session queue, within its configuration.
    private func attachCamera(at position: AVCaptureDevice.Position) -> Bool {
        let plan = VideoMessageCamera.plan
        guard let camera = OCTCameraChoice.take(OCTCameraChoice.camera(at: position), into: session,
                                                preset: plan.preset) else {
            return false
        }
        follow(camera)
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

    /// The file's pictures turned by the angle for a capture level with the horizon and not mirrored; the preview turned
    /// as the coordinator or the screen says and, of the front camera, mirrored. On the session queue.
    private func turnConnections() {
        let plan = VideoMessageCamera.plan
        if let connection = videoOutput.connection(with: .video) {
            VideoMessageCamera.turn(connection, by: currentHorizonLevelCaptureAngle)
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = plan.fileMirrored
            }
        }
        if let connection = preview.connection {
            if #available(iOS 17.0, *), let coordinator = coordinator as? AVCaptureDevice.RotationCoordinator {
                VideoMessageCamera.turn(connection, by: coordinator.videoRotationAngleForHorizonLevelPreview)
            }
            else {
                VideoMessageCamera.turn(connection, by: VideoMessageCamera.screenAngle())
            }
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = plan.previewMirroredForFront && position == .front
            }
        }
    }

    /// Before iOS 17: the angle of the preview by how the screen stands (as the call screen turns its preview).
    private static func screenAngle() -> CGFloat {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
        return AirCallCamera.previewRotationAngle(for: scene?.interfaceOrientation ?? .portrait)
    }

    /// Before iOS 17: the phone turned; the file follows how it is held (lying flat keeps the last), the live circle the
    /// screen. On the main queue.
    private func phoneTurned() {
        let angle = VideoMessageUpright.horizonLevelAngle(holding: UIDevice.current.orientation, last: currentHorizonLevelCaptureAngle)
        let screen = VideoMessageCamera.screenAngle()
        sessionQueue.async { [weak self] in
            guard let self = self else {
                return
            }
            self.setHorizonLevelCaptureAngle(angle)
            if let connection = self.videoOutput.connection(with: .video) {
                VideoMessageCamera.turn(connection, by: angle)
            }
            if let connection = self.preview.connection {
                VideoMessageCamera.turn(connection, by: screen)
            }
        }
    }

    /// Turns `connection` by `angle` where it takes it: the angle on iOS 17 and later, the orientation before.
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

    /// iOS 17 and later: a rotation coordinator for `camera`, whose angle for a capture level with the horizon each
    /// picture takes and whose angle for the preview the live circle takes, now and whenever the phone turns. On the
    /// session queue.
    private func follow(_ camera: AVCaptureDevice) {
        coordinatorObservers.forEach { $0.invalidate() }
        coordinatorObservers = []
        coordinator = nil
        guard #available(iOS 17.0, *) else {
            return
        }
        let made = AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: preview)
        coordinator = made
        setHorizonLevelCaptureAngle(made.videoRotationAngleForHorizonLevelCapture)
        let preview = self.preview
        // The coordinator tells its changes on the main queue; the connection of the file is turned on the session's.
        coordinatorObservers = [
            made.observe(\.videoRotationAngleForHorizonLevelCapture, options: [.new]) { [weak self] coordinator, _ in
                let angle = coordinator.videoRotationAngleForHorizonLevelCapture
                self?.sessionQueue.async {
                    guard let self = self else {
                        return
                    }
                    self.setHorizonLevelCaptureAngle(angle)
                    if let connection = self.videoOutput.connection(with: .video) {
                        VideoMessageCamera.turn(connection, by: angle)
                    }
                }
            },
            made.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.new]) { coordinator, _ in
                if let connection = preview.connection {
                    VideoMessageCamera.turn(connection, by: coordinator.videoRotationAngleForHorizonLevelPreview)
                }
            },
        ]
    }

    private func setHorizonLevelCaptureAngle(_ angle: CGFloat) {
        angleLock.lock()
        horizonLevelCaptureAngle = angle
        angleLock.unlock()
    }

    private var currentHorizonLevelCaptureAngle: CGFloat {
        angleLock.lock()
        defer {
            angleLock.unlock()
        }
        return horizonLevelCaptureAngle
    }

    /// The clockwise turn a picture that came through `connection` still needs: the angle for a capture level with the
    /// horizon less what the connection turned (nothing once it took the angle; what it could not, or not yet, take).
    private func turn(ofPictureFrom connection: AVCaptureConnection) -> Int {
        let turned: CGFloat
        if #available(iOS 17.0, *) {
            turned = connection.videoRotationAngle
        }
        else {
            turned = AirCallCamera.rotationAngle(of: connection.videoOrientation)
        }
        return VideoMessageUpright.turn(horizonLevelAngle: currentHorizonLevelCaptureAngle, connectionAngle: turned)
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
        if watchesDevice {
            watchesDevice = false
            UIDevice.current.endGeneratingDeviceOrientationNotifications()
        }
        videoOutput.setSampleBufferDelegate(nil, queue: nil)
        audioOutput.setSampleBufferDelegate(nil, queue: nil)
        let session = self.session
        sessionQueue.async { [weak self] in
            self?.coordinatorObservers.forEach { $0.invalidate() }
            self?.coordinatorObservers = []
            self?.coordinator = nil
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
            // KHANDAQ (task 43): whether the live circle shows this picture mirrored, by the camera it came from (the
            // connection's own port, so a picture of before a switch keeps its camera).
            let front = connection.inputPorts.first?.sourceDevicePosition == .front
            picture?(buffer, CMSampleBufferGetPresentationTimeStamp(sampleBuffer), turn(ofPictureFrom: connection),
                     VideoMessageCamera.plan.previewMirroredForFront && front)
        }
        else {
            sound?(sampleBuffer)
        }
    }
}
