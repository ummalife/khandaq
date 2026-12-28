// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1, 2 and 9): a circle recorded on iOS, on the app's own path, with
/// the pictures and the sound of SyntheticVideoMessageSource in place of the camera and the microphone (never a device of
/// this machine): the file is H.264 and AAC in MP4, square at 480, upright, not mirrored, the centre square of the
/// picture, at most the cap, with no metadata of the camera; its id is a tag whose length is the file's and whose side is
/// its side. Under a second nothing goes; the minute stops a recording; a held one is sent, a locked one goes to its
/// preview and nothing goes until Send; an encode over the cap is made once more at the lower rate. The capture session
/// is read, never run. Access is asked camera first, then microphone, with the words when denied.
final class VideoMessageRecordingTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var made: [URL] = []
    /// The field's own ways to a screen reader, kept while a test listens (listen()).
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?
    private var focusedElementBefore: (() -> Any?)?

    override func setUp() {
        super.setUp()
        VideoMessageAccess.statuses = { (.allowed, .allowed) }
        VideoCirclePlayer.soundVolume = 0
    }

    override func tearDown() {
        if let post = postBefore, let isFocused = isFocusedBefore, let focusedElement = focusedElementBefore {
            ChatInputView.post = post
            ChatInputView.isFocused = isFocused
            ChatInputView.focusedElement = focusedElement
        }
        postBefore = nil
        isFocusedBefore = nil
        focusedElementBefore = nil
        TestCircleFrames.restore()
        VideoMessageRecorder.makeSource = { VideoMessageCamera() }
        VideoMessageAccess.statuses = {
            let status = { (status: AVAuthorizationStatus) -> VideoMessageAccess.Status in
                status == .authorized ? .allowed : (status == .notDetermined ? .notAsked : .denied)
            }
            return (status(AVCaptureDevice.authorizationStatus(for: .video)), status(AVCaptureDevice.authorizationStatus(for: .audio)))
        }
        VideoMessageSession.cap = VideoMessage.Limits.capBytes
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows.removeAll()
        kept.removeAll()
        made.forEach { try? FileManager.default.removeItem(at: $0) }
        made.removeAll()
        super.tearDown()
    }

    // MARK: - The file

    func testACircleItWritesIsH264AndAACInMP4SquareAt480UprightNotMirroredWithoutMetadata() throws {
        let written = try record(seconds: 2.5)
        let asset = AVURLAsset(url: written.url)
        made.append(written.url)

        // MP4, its index first (made for the network).
        let bytes = try Data(contentsOf: written.url)
        XCTAssertEqual(String(decoding: bytes[4..<8], as: UTF8.self), "ftyp")
        let moov = try XCTUnwrap(bytes.range(of: Data("moov".utf8))?.lowerBound)
        let mdat = try XCTUnwrap(bytes.range(of: Data("mdat".utf8))?.lowerBound)
        XCTAssertLessThan(moov, mdat, "the index before the data")
        XCTAssertLessThanOrEqual(Int64(bytes.count), VideoMessage.Limits.capBytes)

        // H.264, Main or Baseline, level 3.1 at most; square at 480; upright in its pixels; 30 a second.
        let video = try XCTUnwrap(asset.tracks(withMediaType: .video).first)
        let videoFormat = try XCTUnwrap(video.formatDescriptions.first.map { $0 as! CMFormatDescription })
        XCTAssertEqual(CMFormatDescriptionGetMediaSubType(videoFormat), kCMVideoCodecType_H264)
        let atoms = try XCTUnwrap(CMFormatDescriptionGetExtension(videoFormat, kCMFormatDescriptionExtension_SampleDescriptionExtensionAtoms)
                                  as? [String: Any])
        let avcC = try XCTUnwrap(atoms["avcC"] as? Data)
        XCTAssertTrue([66, 77].contains(avcC[1]), "profile \(avcC[1])")
        XCTAssertLessThanOrEqual(avcC[3], 31, "level \(avcC[3])")
        XCTAssertEqual(video.naturalSize, CGSize(width: 480, height: 480))
        XCTAssertEqual(video.preferredTransform, .identity, "the turn is in the pixels, not in a flag")
        XCTAssertEqual(Double(video.nominalFrameRate), 30, accuracy: 1)

        // AAC-LC, one channel, 48 kHz.
        let audio = try XCTUnwrap(asset.tracks(withMediaType: .audio).first)
        let audioFormat = try XCTUnwrap(audio.formatDescriptions.first.map { $0 as! CMAudioFormatDescription })
        XCTAssertEqual(CMFormatDescriptionGetMediaSubType(audioFormat), kAudioFormatMPEG4AAC)
        let stream = try XCTUnwrap(CMAudioFormatDescriptionGetStreamBasicDescription(audioFormat)?.pointee)
        XCTAssertEqual(stream.mChannelsPerFrame, 1)
        XCTAssertEqual(stream.mSampleRate, 48_000)
        XCTAssertEqual(stream.mFormatID, kAudioFormatMPEG4AAC, "AAC-LC, not HE-AAC")

        // The length the writer gives is the file's.
        XCTAssertEqual(Double(written.durationMs), CMTimeGetSeconds(asset.duration) * 1_000, accuracy: 100)
        XCTAssertEqual(written.durationMs, 2_500, "\(written.durationMs)")

        // Nothing of the camera: no place, no device, no software.
        let camera: [AVMetadataIdentifier] = [.commonIdentifierLocation, .commonIdentifierMake, .commonIdentifierModel,
                                              .commonIdentifierSoftware, .quickTimeMetadataLocationISO6709]
        XCTAssertTrue(asset.metadata.filter { $0.identifier.map(camera.contains) ?? false }.isEmpty, "\(asset.metadata)")
        XCTAssertTrue(asset.commonMetadata.filter { $0.identifier.map(camera.contains) ?? false }.isEmpty)

        // The centre square, upright and not mirrored: red at its top start corner, blue at its top end corner, no green
        // of the bands above and below it.
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = kCMTimeZero
        generator.requestedTimeToleranceAfter = kCMTimeZero
        let frame = try generator.copyCGImage(at: CMTime(value: 1, timescale: 2), actualTime: nil)
        XCTAssertEqual(frame.width, 480)
        XCTAssertEqual(frame.height, 480)
        let pixels = try XCTUnwrap(CirclePixels(frame))
        let topStart = pixels.at(60, 60), topEnd = pixels.at(420, 60), top = pixels.at(240, 4), bottom = pixels.at(240, 476)
        XCTAssertTrue(topStart.r > 150 && topStart.b < 100, "top start corner \(topStart): red, as the camera saw it")
        XCTAssertTrue(topEnd.b > 150 && topEnd.r < 100, "top end corner \(topEnd): blue, so not mirrored")
        XCTAssertFalse(top.g > 150 && top.r < 100 && top.b < 100, "no band above the square \(top)")
        XCTAssertFalse(bottom.g > 150 && bottom.r < 100 && bottom.b < 100, "no band below the square \(bottom)")
    }

    func testItsIdIsATagOfTheFilesLengthAndSideAndItsNameACirclesName() throws {
        let written = try record(seconds: 1.5)
        let outgoing = try XCTUnwrap(VideoMessageOutgoing.make(from: written, in: try folder()))
        let name = (outgoing.path as NSString).lastPathComponent
        XCTAssertNotNil(name.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression), name)
        let tag = try XCTUnwrap(VideoMessage.readTag(hex: outgoing.tagHex))
        let asset = AVURLAsset(url: URL(fileURLWithPath: outgoing.path))
        XCTAssertEqual(Double(tag.durationMs), CMTimeGetSeconds(asset.duration) * 1_000, accuracy: 100)
        XCTAssertEqual(tag.side, Int(try XCTUnwrap(asset.tracks(withMediaType: .video).first).naturalSize.width))
        let size = (try FileManager.default.attributesOfItem(atPath: outgoing.path)[.size] as? NSNumber)?.int64Value ?? 0
        XCTAssertEqual(VideoMessage.kindOf(name: name, size: size, id: try XCTUnwrap(VideoMessage.bytes(fromHex: outgoing.tagHex))).kind,
                       .circle, "what it sends reads as a circle on every client")
        outgoing.discard()
        XCTAssertFalse(FileManager.default.fileExists(atPath: outgoing.path))
    }

    func testAMinuteWrittenLongerIsTaggedAsAMinute() throws {
        let url = try folder().appendingPathComponent("long.mp4")
        try Data([0]).write(to: url)
        let outgoing = try XCTUnwrap(VideoMessageOutgoing.make(from: VideoMessageWriter.Written(url: url, durationMs: 60_033, side: 480),
                                                               in: try folder()))
        XCTAssertEqual(VideoMessage.readTag(hex: outgoing.tagHex)?.durationMs, 60_000)
        outgoing.discard()
    }

    // MARK: - The end of a recording (section 1)

    func testAHeldRecordingIsSentAtOnce() throws {
        let (session, sent) = try session(seconds: 1.6)
        let after = try end(session, locked: false)
        XCTAssertEqual(after, .send)
        XCTAssertEqual(sent.count, 1)
        XCTAssertNil(session.previewView)
        let circle = try XCTUnwrap(sent.first)
        XCTAssertEqual(Double(try XCTUnwrap(VideoMessage.readTag(hex: circle.tagHex)).durationMs), 1_600, accuracy: 100)
    }

    func testALockedRecordingGoesToItsPreviewAndNothingGoesUntilSend() throws {
        let (session, sent) = try session(seconds: 1.6)
        let after = try end(session, locked: true)
        XCTAssertEqual(after, .preview)
        XCTAssertTrue(sent.isEmpty, "a locked recording is not sent: its preview comes")
        let preview = try XCTUnwrap(session.previewView)
        XCTAssertNotNil(preview.superview)
        XCTAssertEqual(preview.player?.isMuted, false, "the preview plays with sound")
        let path = try XCTUnwrap(session.pending?.path)
        XCTAssertTrue(FileManager.default.fileExists(atPath: path))
        preview.sendButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(sent.count, 1)
        XCTAssertNil(session.previewView?.superview)
    }

    func testThePreviewIsSilentOffTheScreenAndPlaysOnBackOnIt() throws {
        let (session, sent) = try session(seconds: 1.6)
        XCTAssertEqual(try end(session, locked: true), .preview)
        let preview = try XCTUnwrap(session.previewView)
        let host = try XCTUnwrap(preview.superview)
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0, "it plays")
        preview.removeFromSuperview()
        XCTAssertEqual(preview.player?.rate, 0, "another screen over the conversation: silent")
        host.addSubview(preview)
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0, "back: it plays on")
        XCTAssertTrue(sent.isEmpty)
        session.tearDown()
    }

    func testDeleteOnThePreviewDeletesTheFileAndSendsNothing() throws {
        let (session, sent) = try session(seconds: 1.6)
        XCTAssertEqual(try end(session, locked: true), .preview)
        let path = try XCTUnwrap(session.pending?.path)
        try XCTUnwrap(session.previewView).deleteButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(sent.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: path), "Delete deletes the file")
        XCTAssertNil(session.pending)
    }

    /// A source at the pace of a camera (live): the writer takes its pictures as they come.
    func testALiveSourceIsWrittenAsItComes() throws {
        let source = SyntheticVideoMessageSource(seconds: 6, live: true)
        VideoMessageRecorder.makeSource = { source }
        let sent = SentList()
        kept.append(sent)
        let (session, _) = try host { sent.items.append($0) }
        session.recordingBegan()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 2.2))
        let elapsed = session.recorder?.elapsedMs ?? -1
        XCTAssertGreaterThan(elapsed, 1_500, "written as it comes")
        let after = try end(session, locked: true)
        XCTAssertEqual(after, .preview, "elapsed \(elapsed)")
        XCTAssertNotNil(session.previewView)
        XCTAssertTrue(source.stopped)
    }

    /// KHANDAQ (APP-10, 16.12.2026): the ring of a recording steps once a frame of the screen, reading the time
    /// recorded once a frame, where each picture of the camera stepped it: of a camera, by the clock since its first
    /// picture, never past the minute. Its frames end with it.
    func testTheRingOfARecordingStepsOnceAFrameByTheTimeRecorded() throws {
        TestCircleFrames.use()
        let source = SyntheticVideoMessageSource(seconds: 6, live: true)
        VideoMessageRecorder.makeSource = { source }
        let sent = SentList()
        kept.append(sent)
        let (session, _) = try host { sent.items.append($0) }
        session.recordingBegan()
        let deadline = Date(timeIntervalSinceNow: 10)
        while session.recorder?.beganAt == nil && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(session.recordingFrames.isRunning)
        let recorder = try XCTUnwrap(session.recorder)
        let began = try XCTUnwrap(recorder.beganAt)
        XCTAssertEqual(recorder.recordedMs(now: began + 2.5), max(2_500, recorder.elapsedMs))
        XCTAssertEqual(recorder.recordedMs(now: began + 75), VideoMessage.Limits.maxMs, "never past the minute")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        let frames = try XCTUnwrap(TestCircleFrames.made.last)
        let before = recorder.recordedMs()
        frames.tick()
        let after = recorder.recordedMs()
        let view = try XCTUnwrap(session.recordingView)
        let shown = Int((view.progress * CGFloat(VideoMessage.Limits.maxMs)).rounded())
        XCTAssertGreaterThanOrEqual(shown, before - 1)
        XCTAssertLessThanOrEqual(shown, after + 1)
        XCTAssertGreaterThan(shown, 0)
        _ = try end(session, locked: true)
        XCTAssertFalse(session.recordingFrames.isRunning, "its frames end with it")
        XCTAssertFalse(frames.running)
    }

    func testARecordingUnderASecondSendsNothing() throws {
        for locked in [false, true] {
            let (session, sent) = try session(seconds: 0.9)
            XCTAssertEqual(try end(session, locked: locked), .drop, "locked \(locked)")
            XCTAssertTrue(sent.isEmpty, "locked \(locked)")
            XCTAssertNil(session.previewView, "locked \(locked)")
        }
    }

    func testCancelSendsNothingAndLeavesNoFile() throws {
        let (session, sent) = try session(seconds: 1.6)
        let file = try XCTUnwrap(session.recorder?.fileURL)
        XCTAssertEqual(try end(session, locked: false, cancelled: true), .drop)
        // The writer lets its file go on its own queue, once what it encodes is done.
        let until = Date(timeIntervalSinceNow: 5)
        while FileManager.default.fileExists(atPath: file.path) && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(sent.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path), "the file of a cancelled circle goes")
    }

    func testTheMinuteStopsARecordingHeldItIsSentLockedItGoesToItsPreview() throws {
        for locked in [false, true] {
            let source = SyntheticVideoMessageSource(seconds: 62)
            VideoMessageRecorder.makeSource = { source }
            var sent: [VideoMessageOutgoing] = []
            let (session, _) = try host { sent.append($0) }
            let minute = expectation(description: "the minute, locked \(locked)")
            var after: VideoMessage.After?
            session.onMinute = {
                session.recordingEnded(cancelled: false, locked: locked) { end in
                    after = end
                    minute.fulfill()
                }
            }
            session.recordingBegan()
            XCTAssertNotNil(session.recorder, "allowed: it records")
            wait(for: [minute], timeout: 240)
            XCTAssertTrue(source.stopped, "the camera is let go at the minute")
            XCTAssertEqual(after, locked ? .preview : .send)
            if locked {
                XCTAssertTrue(sent.isEmpty)
                session.sendPreview()
            }
            let circle = try XCTUnwrap(sent.first, "locked \(locked)")
            XCTAssertEqual(VideoMessage.readTag(hex: circle.tagHex)?.durationMs, 60_000)
            let asset = AVURLAsset(url: URL(fileURLWithPath: circle.path))
            XCTAssertEqual(CMTimeGetSeconds(asset.duration), 60, accuracy: 0.1)
            made.append(URL(fileURLWithPath: circle.path).deletingLastPathComponent())
        }
    }

    // MARK: - The cap (section 2)

    func testAnEncodeOverTheCapIsMadeOnceMoreAtTheLowerRate() throws {
        // A first encode well over the retry rate (2000 kbit/s of a square of noise), so that the cap between them is
        // one the first is over and the lower rate is under.
        var settings = VideoMessageWriter.Settings()
        settings.videoKbps = 2_000
        let written = try record(seconds: 2, noise: true, settings: settings)
        let first = VideoMessageRetry.size(of: written.url)
        let firstRate = try XCTUnwrap(AVURLAsset(url: written.url).tracks(withMediaType: .video).first).estimatedDataRate
        XCTAssertGreaterThan(firstRate, 1_200_000, "noise reaches far over the retry rate")
        let cap = first * 6 / 10
        let again = try folder().appendingPathComponent("again.mp4")
        let done = expectation(description: "made once more")
        var result: Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>?
        VideoMessageRetry.underCap(written, cap: cap, into: again) {
            result = $0
            done.fulfill()
        }
        wait(for: [done], timeout: 60)
        guard case .success(let file)? = result else {
            return XCTFail("not made once more: \(String(describing: result))")
        }
        XCTAssertEqual(file.url, again)
        XCTAssertLessThanOrEqual(VideoMessageRetry.size(of: again), cap)
        XCTAssertFalse(FileManager.default.fileExists(atPath: written.url.path), "the first encode goes")
        let rate = try XCTUnwrap(AVURLAsset(url: again).tracks(withMediaType: .video).first).estimatedDataRate
        XCTAssertLessThan(rate, 800_000, "at the retry rate of 600 kbit/s")
        XCTAssertEqual(try XCTUnwrap(AVURLAsset(url: again).tracks(withMediaType: .audio).first).formatDescriptions.count, 1,
                       "its sound copied as it was")
    }

    func testStillOverTheCapItIsNotSentAndSaysSo() throws {
        let source = SyntheticVideoMessageSource(seconds: 1.6, noise: true)
        VideoMessageRecorder.makeSource = { source }
        VideoMessageSession.cap = 10_000
        var sent: [VideoMessageOutgoing] = []
        let (session, host) = try self.host { sent.append($0) }
        session.recordingBegan()
        try waitUntil(source)
        let after = try endRecording(session, locked: false)
        XCTAssertNil(after, "nothing was made")
        XCTAssertTrue(sent.isEmpty)
        let toast = try XCTUnwrap(circleView(withIdentifier: "air.toast", in: host))
        XCTAssertTrue(circleTexts(in: toast).contains(String(localized: "video_message_failed")), "\(circleTexts(in: toast))")
    }

    func testAFileUnderTheCapIsKeptAsItIs() throws {
        let written = try record(seconds: 1.2)
        let done = expectation(description: "kept")
        var result: Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>?
        VideoMessageRetry.underCap(written, into: try folder().appendingPathComponent("unused.mp4")) {
            result = $0
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        guard case .success(let file)? = result else {
            return XCTFail("\(String(describing: result))")
        }
        XCTAssertEqual(file, written)
        made.append(written.url)
    }

    // MARK: - The camera, read (section 2)

    func testTheCaptureSessionIsPlannedAsTheContractSays() throws {
        let plan = VideoMessageCamera.plan
        XCTAssertEqual(plan.firstPosition, .front, "the front camera first")
        XCTAssertEqual(plan.preset, .vga640x480, "480 across, so the centre square is 480 without scaling")
        XCTAssertEqual(plan.pixelFormat, kCVPixelFormatType_32BGRA)
        XCTAssertEqual(plan.fps, 30)
        // Task 30: the angle a phone held upright starts with, until the coordinator or the phone says another.
        XCTAssertEqual(plan.uprightRotationAngle, 90, "upright for a phone held upright")
        XCTAssertFalse(plan.fileMirrored, "the file is not mirrored")
        XCTAssertTrue(plan.previewMirroredForFront, "the front camera's picture is shown as a mirror")
        // The words iOS asks with.
        for key in ["NSCameraUsageDescription", "NSMicrophoneUsageDescription"] {
            let words = Bundle.main.object(forInfoDictionaryKey: key) as? String
            XCTAssertFalse((words ?? "").isEmpty, key)
        }
    }

    // MARK: - Upright (task 30, section 2, vectors `uprights`)

    /// A picture as the sensor gives it, for each case of the vectors (the back camera and the front, each turn), through
    /// the turn the camera reckons (VideoMessageUpright.turn of the coordinator's angle and the connection's) and the
    /// writer: the file stands as the scene and is not mirrored. The connection took the coordinator's angle (nothing is
    /// left to turn), or it turns by another (one it could not change, or not yet: the Center Stage front camera's turns
    /// by default): its picture then comes turned by it, and the coordinator's angle less the connection's stands it up.
    func testEveryUprightOfTheVectorsIsWrittenStandingAndNotMirrored() throws {
        let cases = try circleVectorCases("uprights")
        XCTAssertEqual(cases.count, 8, "both cameras, four turns")
        var checked = 0
        for item in cases {
            let name = try XCTUnwrap(item["case"] as? String)
            let turn = try XCTUnwrap((item["turn"] as? NSNumber)?.intValue)
            let sensor = try UprightCorners(item["sensor"])
            let file = try UprightCorners(item["file"])
            for connectionAngle in [0, 90, 270] {
                // What the connection gives: the sensor's picture, turned by the connection's own angle.
                let given = sensor.turned(by: connectionAngle)
                let buffer = try XCTUnwrap(UprightCorners.picture(given, landscape: connectionAngle % 180 == 0))
                // The coordinator's angle for a capture level with the horizon, from the sensor.
                let coordinatorAngle = CGFloat((turn + 360) % 360)
                let reckoned = VideoMessageUpright.turn(horizonLevelAngle: coordinatorAngle,
                                                        connectionAngle: CGFloat(connectionAngle))
                let frame = try firstFrame(writing: buffer, turn: reckoned)
                XCTAssertEqual(frame.width, 480, name)
                XCTAssertEqual(frame.height, 480, name)
                let pixels = try XCTUnwrap(CirclePixels(frame))
                let seen = UprightCorners(topLeft: UprightCorners.colour(pixels.at(60, 60)),
                                          topRight: UprightCorners.colour(pixels.at(420, 60)),
                                          bottomLeft: UprightCorners.colour(pixels.at(60, 420)),
                                          bottomRight: UprightCorners.colour(pixels.at(420, 420)))
                XCTAssertEqual(seen, file, "\(name), the connection turning \(connectionAngle): the file stands as the scene, not mirrored")
                checked += 1
            }
        }
        XCTAssertEqual(checked, 24)
    }

    /// Before iOS 17 (no coordinator): how the phone is held gives the angle (VideoMessageUpright.horizonLevelAngle), the
    /// connection takes it as its orientation, and the writer turns what the connection did not (one still at the
    /// orientation of before while the phone turned): every case of `uprights` stands, not mirrored. Lying flat keeps the
    /// last angle.
    func testBeforeIOS17HowThePhoneIsHeldStandsEveryUprightOfTheVectors() throws {
        let holding: [Int: UIDeviceOrientation] = [90: .portrait, 0: .landscapeLeft, 180: .landscapeRight, 270: .portraitUpsideDown]
        var checked = 0
        for item in try circleVectorCases("uprights") {
            let name = try XCTUnwrap(item["case"] as? String)
            let turn = try XCTUnwrap((item["turn"] as? NSNumber)?.intValue)
            let sensor = try UprightCorners(item["sensor"])
            let file = try UprightCorners(item["file"])
            let held = try XCTUnwrap(holding[turn])
            let angle = VideoMessageUpright.horizonLevelAngle(holding: held, last: 90)
            XCTAssertEqual(Int(angle), turn, "\(name): the angle of a phone held \(held.rawValue)")
            let took = AirCallCamera.videoOrientation(forRotationAngle: angle)
            for orientation in [took, .portrait] {
                let connectionAngle = Int(AirCallCamera.rotationAngle(of: orientation))
                let given = sensor.turned(by: connectionAngle)
                let buffer = try XCTUnwrap(UprightCorners.picture(given, landscape: connectionAngle % 180 == 0))
                let reckoned = VideoMessageUpright.turn(horizonLevelAngle: angle, connectionAngle: CGFloat(connectionAngle))
                let frame = try firstFrame(writing: buffer, turn: reckoned)
                let pixels = try XCTUnwrap(CirclePixels(frame))
                let seen = UprightCorners(topLeft: UprightCorners.colour(pixels.at(60, 60)),
                                          topRight: UprightCorners.colour(pixels.at(420, 60)),
                                          bottomLeft: UprightCorners.colour(pixels.at(60, 420)),
                                          bottomRight: UprightCorners.colour(pixels.at(420, 420)))
                XCTAssertEqual(seen, file, "\(name), held \(held.rawValue), the connection at \(connectionAngle): stands, not mirrored")
                checked += 1
            }
        }
        XCTAssertEqual(checked, 16)
        for flat in [UIDeviceOrientation.faceUp, .faceDown, .unknown] {
            XCTAssertEqual(VideoMessageUpright.horizonLevelAngle(holding: flat, last: 180), 180, "lying flat keeps the last angle")
        }
    }

    // MARK: - Mirror video messages (task 43, section 2, vectors `uprights`: `mirrored_file`)

    /// With the setting on, every case of the vectors through the turn the camera reckons and the writer: the front
    /// camera's file is what its live circle shows (`mirrored_file`, the same as `live`), the back camera's the file of
    /// before, whatever the connection turned; off, nothing changes. Mirrored before the turn, a sideways case would come
    /// out upside down and not mirrored.
    func testWithMirrorVideoMessagesOnTheFrontCamerasFileIsItsLiveCircleAndTheBackOnesAsEver() throws {
        var checked = 0
        for item in try circleVectorCases("uprights") {
            let name = try XCTUnwrap(item["case"] as? String)
            let turn = try XCTUnwrap((item["turn"] as? NSNumber)?.intValue)
            let front = try XCTUnwrap(item["camera"] as? String) == "front"
            let sensor = try UprightCorners(item["sensor"])
            let mirroredFile = try UprightCorners(item["mirrored_file"])
            XCTAssertEqual(mirroredFile, try UprightCorners(item["live"]), "\(name): the file is what the live circle showed")
            // What the camera says of each picture: the front camera's, which the live circle shows mirrored.
            let liveMirrored = VideoMessageCamera.plan.previewMirroredForFront && front
            XCTAssertFalse(VideoMessageUpright.fileMirrored(liveMirrored: liveMirrored, setting: false), "\(name): off, never")
            let mirrored = VideoMessageUpright.fileMirrored(liveMirrored: liveMirrored, setting: true)
            XCTAssertEqual(mirrored, front, name)
            for connectionAngle in [0, 90, 270] {
                let given = sensor.turned(by: connectionAngle)
                let buffer = try XCTUnwrap(UprightCorners.picture(given, landscape: connectionAngle % 180 == 0))
                let reckoned = VideoMessageUpright.turn(horizonLevelAngle: CGFloat((turn + 360) % 360),
                                                        connectionAngle: CGFloat(connectionAngle))
                let frame = try firstFrame(writing: buffer, turn: reckoned, mirrored: mirrored)
                XCTAssertEqual(frame.width, 480, name)
                let pixels = try XCTUnwrap(CirclePixels(frame))
                let seen = UprightCorners(topLeft: UprightCorners.colour(pixels.at(60, 60)),
                                          topRight: UprightCorners.colour(pixels.at(420, 60)),
                                          bottomLeft: UprightCorners.colour(pixels.at(60, 420)),
                                          bottomRight: UprightCorners.colour(pixels.at(420, 420)))
                XCTAssertEqual(seen, mirroredFile, "\(name), the connection turning \(connectionAngle)")
                checked += 1
            }
        }
        XCTAssertEqual(checked, 24)
    }

    /// On the recorder's own path with the test's source: the setting on, the front camera's pictures go mirrored, the
    /// red quarter of the source at the square's top end corner; the back camera's stay as they are, and with the setting
    /// off so do the front camera's.
    func testMirrorVideoMessagesWritesTheFrontCamerasPicturesAsItsLiveCircleShowsThem() throws {
        for (mirror, front, redAtTheEnd) in [(true, true, true), (true, false, false), (false, true, false)] {
            let written = try record(seconds: 1.2, mirror: mirror, front: front)
            made.append(written.url)
            let generator = AVAssetImageGenerator(asset: AVURLAsset(url: written.url))
            generator.appliesPreferredTrackTransform = true
            generator.requestedTimeToleranceBefore = kCMTimeZero
            generator.requestedTimeToleranceAfter = kCMTimeZero
            let frame = try generator.copyCGImage(at: CMTime(value: 1, timescale: 2), actualTime: nil)
            let pixels = try XCTUnwrap(CirclePixels(frame))
            let topStart = pixels.at(60, 60), topEnd = pixels.at(420, 60)
            let red = redAtTheEnd ? topEnd : topStart, blue = redAtTheEnd ? topStart : topEnd
            let what = "the setting \(mirror ? "on" : "off"), the \(front ? "front" : "back") camera"
            XCTAssertTrue(red.r > 150 && red.b < 100, "\(what): red \(red)")
            XCTAssertTrue(blue.b > 150 && blue.r < 100, "\(what): blue \(blue)")
        }
    }

    /// The recorder reads Settings > Chats > Mirror video messages as it is made, off at first; a recording keeps what it
    /// read.
    func testTheRecorderReadsMirrorVideoMessagesAsItStartsOffAtFirst() throws {
        let key = "user-info/mirror-video-messages"
        let stored = SpaceDefaults.object(forKey: key)
        defer {
            SpaceDefaults.set(stored, forKey: key)
        }
        SpaceDefaults.set(nil, forKey: key)
        let defaults = UserDefaultsManager()
        XCTAssertFalse(defaults.mirrorVideoMessages, "off at first")
        let url = { () throws -> URL in try self.folder().appendingPathComponent("\(UUID().uuidString).mp4") }
        let off = try VideoMessageRecorder(source: SyntheticVideoMessageSource(seconds: 1), url: try url())
        XCTAssertFalse(off.mirrorsLiveMirror)
        defaults.mirrorVideoMessages = true
        XCTAssertTrue(UserDefaultsManager().mirrorVideoMessages)
        let on = try VideoMessageRecorder(source: SyntheticVideoMessageSource(seconds: 1), url: try url())
        XCTAssertTrue(on.mirrorsLiveMirror)
        defaults.mirrorVideoMessages = false
        XCTAssertTrue(on.mirrorsLiveMirror, "a recording keeps what it read as it started")
        XCTAssertFalse(off.mirrorsLiveMirror)
    }

    /// The turn of the cases a phone meets: what the coordinator says for a capture level with the horizon, less what
    /// the connection turns. The fixed quarter turn of before stood a camera that needs none on its side.
    func testTheTurnIsTheCoordinatorsAngleLessTheConnections() {
        // A back camera, or a front camera of the iPhones before 17, held upright: a quarter.
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 90, connectionAngle: 0), 90)
        // The Center Stage front camera held upright, or a back camera held on its side with its top to the left
        // (landscape right): the coordinator says 0 (Apple, forums 825928 and 813548): no turn.
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 0, connectionAngle: 0), 0)
        // Held on its side the other way, and upside down.
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 180, connectionAngle: 0), 180)
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 270, connectionAngle: 0), 270)
        // A connection that kept a turn of its own: what is left of the coordinator's.
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 0, connectionAngle: 90), 270)
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 90, connectionAngle: 90), 0)
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 270, connectionAngle: 90), 180)
        // Angles as the system gives them: floats, whole turns.
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 450, connectionAngle: 0), 90)
        XCTAssertEqual(VideoMessageUpright.turn(horizonLevelAngle: 89.999, connectionAngle: 0), 90)
    }

    func testTheWriterSettingsAreThoseOfTheContract() {
        let video = VideoMessageWriter.videoSettings(VideoMessageWriter.Settings())
        XCTAssertEqual(video[AVVideoWidthKey] as? Int, 480)
        XCTAssertEqual(video[AVVideoHeightKey] as? Int, 480)
        let compression = video[AVVideoCompressionPropertiesKey] as? [String: Any]
        XCTAssertEqual(compression?[AVVideoAverageBitRateKey] as? Int, 1_000_000)
        XCTAssertEqual(compression?[AVVideoProfileLevelKey] as? String, AVVideoProfileLevelH264Main31)
        XCTAssertEqual(compression?[AVVideoExpectedSourceFrameRateKey] as? Int, 30)
        let audio = VideoMessageWriter.audioSettings(VideoMessageWriter.Settings())
        XCTAssertEqual(audio[AVFormatIDKey] as? AudioFormatID, kAudioFormatMPEG4AAC)
        XCTAssertEqual(audio[AVNumberOfChannelsKey] as? Int, 1)
        XCTAssertEqual(audio[AVEncoderBitRateKey] as? Int, 64_000)
        XCTAssertEqual(audio[AVSampleRateKey] as? Double, 48_000)
    }

    // MARK: - Access (section 1)

    func testAccessIsAskedCameraFirstThenMicrophoneAndTheNextHoldRecords() throws {
        var asked: [String] = []
        var camera = VideoMessageAccess.Status.notAsked, microphone = VideoMessageAccess.Status.notAsked
        VideoMessageAccess.statuses = { (camera, microphone) }
        VideoMessageAccess.askCamera = { done in
            asked.append("camera")
            camera = .allowed
            DispatchQueue.main.async { done(true) }
        }
        VideoMessageAccess.askMicrophone = { done in
            asked.append("microphone")
            microphone = .allowed
            DispatchQueue.main.async { done(true) }
        }
        defer {
            restoreAsks()
        }
        let source = SyntheticVideoMessageSource(seconds: 1.5)
        VideoMessageRecorder.makeSource = { source }
        let (session, _) = try host { _ in }
        session.recordingBegan()
        // The finger left before the answers came: nothing records.
        session.recordingEnded(cancelled: false, locked: false)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(asked, ["camera", "microphone"])
        XCTAssertNil(session.recorder, "the answer came after the hold: nothing recorded")
        // The next hold records at once.
        session.recordingBegan()
        XCTAssertNotNil(session.recorder)
        XCTAssertEqual(asked, ["camera", "microphone"], "asked once")
        session.tearDown()
    }

    func testDeniedAHoldSaysTheWordsAndRecordsNothing() throws {
        for denied in [(VideoMessageAccess.Status.denied, VideoMessageAccess.Status.allowed), (.allowed, .denied)] {
            VideoMessageAccess.statuses = { denied }
            var cannot = 0
            let (session, _) = try host { _ in }
            session.onCannotRecord = { cannot += 1 }
            session.recordingBegan()
            XCTAssertNil(session.recorder, "\(denied)")
            XCTAssertEqual(cannot, 1, "the field ends its recording")
            let screen = try XCTUnwrap(windows.last?.rootViewController)
            let alert = try XCTUnwrap(screen.presentedViewController as? UIAlertController, "\(denied)")
            XCTAssertEqual(alert.message, String(localized: "video_message_access"))
            XCTAssertTrue(alert.actions.contains { $0.title == String(localized: "open_settings") })
            screen.dismiss(animated: false)
        }
    }

    // MARK: - The button (section 1)

    func testATapSwitchesTheButtonAndTheChoiceStaysOnTheDevice() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = false
        let (input, steps) = try composer(videoMessages: true)
        let button = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input) as? UIButton)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "voice_message_record"))
        XCTAssertEqual(button.accessibilityCustomActions?.last?.name,
                       String(localized: "video_message_switch_to_video"))
        input.voiceButtonTapped()
        XCTAssertTrue(input.recordsVideo, "the tap switched it to the camera")
        XCTAssertTrue(VideoMessageButtonChoice.recordsVideo, "kept on the device")
        XCTAssertEqual(steps.steps, [], "a tap records nothing")
        XCTAssertEqual(button.accessibilityLabel, String(localized: "video_message_record"))
        XCTAssertEqual(button.accessibilityCustomActions?.last?.name,
                       String(localized: "video_message_switch_to_voice"))
        // A new conversation's button shows the choice.
        let (again, _) = try composer(videoMessages: true)
        XCTAssertTrue(again.recordsVideo)
        input.voiceButtonTapped()
        XCTAssertFalse(input.recordsVideo)
        // Where circles cannot go (Saved Messages) the tap records a voice note hands-free, as before.
        let (saved, savedSteps) = try composer(videoMessages: false)
        VideoMessageButtonChoice.recordsVideo = true
        saved.voiceButtonTapped()
        XCTAssertEqual(savedSteps.steps, ["start"])
        XCTAssertFalse(saved.recordingIsVideo)
        saved.abortActiveRecordingIfNeeded()
    }

    func testAHoldRecordsWhatTheButtonShowsAndTheBarOfACircleHasStopAndNoPause() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = true
        let (input, steps) = try composer(videoMessages: true)
        try play(input, .began, x: 360, y: 20)
        XCTAssertTrue(input.recordingIsVideo)
        XCTAssertEqual(steps.steps, ["start"])
        XCTAssertTrue(circleTexts(in: input).contains(String(localized: "video_message_slide_to_cancel")))
        // Up: locked; Stop for Send, no Pause.
        try play(input, .changed, x: 350, y: -70)
        XCTAssertTrue(input.isRecordingLocked)
        let send = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton)
        XCTAssertEqual(send.accessibilityLabel, String(localized: "video_message_stop"))
        XCTAssertEqual(circleView(withIdentifier: "air.chat.recording.pause", in: input)?.isHidden, true, "no pause in v1")
        steps.now += 2
        send.sendActions(for: .touchUpInside)
        XCTAssertEqual(steps.steps, ["start", "lock", "end"])
        XCTAssertTrue(input.lastRecordingWasLocked)
        // Held and lifted: not locked.
        try play(input, .began, x: 360, y: 20)
        steps.now += 2
        try play(input, .ended, x: 360, y: 20)
        XCTAssertFalse(input.lastRecordingWasLocked)
        // The menu's Audio records a voice note whatever the button shows.
        input.beginVoiceRecordingFromMenu()
        XCTAssertFalse(input.recordingIsVideo)
        input.abortActiveRecordingIfNeeded()
    }

    func testAScreenReadersDoubleTapRecordsAtOnceLocked() throws {
        // VoiceOver is not on in the tests: the locked start it makes is the one a tap made before circles.
        let (input, steps) = try composer(videoMessages: true)
        input.beginLockedRecording()
        XCTAssertTrue(input.isRecordingLocked)
        XCTAssertEqual(steps.steps, ["start"])
        input.abortActiveRecordingIfNeeded()
    }

    /// KHANDAQ (accessibility I-01, 23.12.2026): an activation through accessibility, no touch (VoiceOver's double tap,
    /// and every assistive technology that activates a control through accessibilityActivate), records what the button
    /// shows, at once and locked, and switches nothing; a finger's tap switches (the test above). A dimmed button takes
    /// none. The recorder is the conversation's, the field's delegate: Steps stands in for it here, so nothing captures
    /// a picture or a sound and nothing asks for the camera or the microphone.
    func testAnActivationThatIsNoTouchRecordsWhatTheButtonShowsAtOnceLocked() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        var asked: [String] = []
        VideoMessageAccess.askCamera = { _ in asked.append("camera") }
        VideoMessageAccess.askMicrophone = { _ in asked.append("microphone") }
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
            restoreAsks()
        }
        for video in [false, true] {
            VideoMessageButtonChoice.recordsVideo = video
            let (input, steps) = try composer(videoMessages: true)
            let button = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input) as? UIButton)
            XCTAssertTrue(button.accessibilityActivate(), "the field takes the activation (video \(video))")
            XCTAssertEqual(steps.steps, ["start"], "recorded at once (video \(video))")
            XCTAssertTrue(input.isRecordingLocked, "hands-free (video \(video))")
            XCTAssertEqual(input.recordingIsVideo, video, "what the button shows")
            XCTAssertEqual(input.recordsVideo, video, "the button not switched")
            input.abortActiveRecordingIfNeeded()
        }
        // Where circles cannot go (Saved Messages): a voice note, as a tap records there.
        VideoMessageButtonChoice.recordsVideo = true
        let (saved, savedSteps) = try composer(videoMessages: false)
        let savedButton = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: saved) as? UIButton)
        XCTAssertTrue(savedButton.accessibilityActivate(), "Saved Messages")
        XCTAssertEqual(savedSteps.steps, ["start"])
        XCTAssertFalse(saved.recordingIsVideo)
        saved.abortActiveRecordingIfNeeded()
        // A dimmed button takes none: nothing records.
        let (dimmed, dimmedSteps) = try composer(videoMessages: true)
        dimmed.voiceButtonEnabled = false
        let dimmedButton = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: dimmed) as? UIButton)
        XCTAssertFalse(dimmedButton.accessibilityActivate(), "a dimmed button")
        XCTAssertEqual(dimmedSteps.steps, [], "nothing recorded by a dimmed button")
        XCTAssertEqual(asked, [], "nothing asked for the camera or the microphone")
    }

    /// KHANDAQ (accessibility I-01, 23.12.2026): for the tools that list a control's actions, one records a voice note
    /// and one a circle, at once and locked, whatever the button shows, and the last switches it. Where circles cannot
    /// go the button has none, as before.
    func testItsActionsRecordEachKindAtOnceLocked() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = false
        let (input, steps) = try composer(videoMessages: true)
        let button = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input) as? UIButton)
        XCTAssertEqual(button.accessibilityCustomActions?.map { $0.name },
                       [String(localized: "voice_message_record"), String(localized: "video_message_record"),
                        String(localized: "video_message_switch_to_video")])
        let kinds = [(String(localized: "video_message_record"), true),
                     (String(localized: "voice_message_record"), false)]
        for (name, video) in kinds {
            let action = try XCTUnwrap(button.accessibilityCustomActions?.first { $0.name == name }, name)
            let handler = try XCTUnwrap(action.actionHandler, name)
            XCTAssertTrue(handler(action), name)
            XCTAssertEqual(steps.steps, ["start"], name)
            XCTAssertTrue(input.isRecordingLocked, name)
            XCTAssertEqual(input.recordingIsVideo, video, name)
            XCTAssertFalse(input.recordsVideo, "the button not switched by \(name)")
            input.abortActiveRecordingIfNeeded()
            steps.steps.removeAll()
        }
        let (saved, _) = try composer(videoMessages: false)
        let savedButton = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: saved) as? UIButton)
        XCTAssertNil(savedButton.accessibilityCustomActions, "Saved Messages")
    }

    /// KHANDAQ (accessibility I-01, 23.12.2026): which assistive technology runs decides nothing in the field: the tap
    /// of a finger switches, an activation through accessibility records. The tap asked whether VoiceOver ran, and only
    /// VoiceOver's double tap recorded; the others switched. Read in the source, VoiceOver being off in the tests.
    func testTheTapOfAFingerAsksNoScreenReader() throws {
        let source = try String(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .deletingLastPathComponent().appendingPathComponent("Antidote/ChatInputView.swift"), encoding: .utf8)
        let start = try XCTUnwrap(source.range(of: "@objc func voiceButtonTapped() {"))
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound..<source.endIndex))
        let tapped = source[start.upperBound..<end.lowerBound]
        XCTAssertFalse(tapped.contains("VoiceOver"), String(tapped))
        XCTAssertTrue(tapped.contains("switchRecordingKind()"), String(tapped))
    }

    // MARK: - VoiceOver's focus and the conversation under the overlay (APP-13 i18, i21 and i22, SPOKEN.md section 5)

    /// KHANDAQ (APP-13 i18): a circle has no Pause, so a focus on Lock, should one stand there as a held circle locks,
    /// goes to Stop, as Android's goes to Stop; a voice note's still goes to Pause (AirVoiceHoldTests).
    func testLockOfACircleGivesItsFocusToStopAsACircleHasNoPause() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = true
        let (input, _) = try composer(videoMessages: true)
        let reader = listen()
        try play(input, .began, x: 360, y: 20)
        XCTAssertTrue(input.recordingIsVideo)
        let atLock = reader.moves.count
        reader.focused = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.lock", in: input))
        try play(input, .changed, x: 350, y: -70)
        XCTAssertTrue(input.isRecordingLocked)
        let stop = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input))
        XCTAssertFalse(stop.isHidden, "Stop shows")
        XCTAssertEqual(reader.moves(after: atLock).map { $0 === stop }, [true], "the focus on Lock did not go to Stop")
        XCTAssertEqual(reader.others, [])
        input.abortActiveRecordingIfNeeded()
    }

    /// KHANDAQ (APP-13 i18): a focus on Switch camera of the live circle comes back to the camera button of the field
    /// as the recording ends and its overlay goes, held and lifted (so sent) or cancelled, as Android's does: one
    /// layout change to the camera button, nothing announced.
    func testAFocusOnTheLiveCircleComesBackToTheCameraButtonAsTheRecordingEnds() throws {
        for cancelled in [false, true] {
            let (session, input, sent) = try circleOnTheField(seconds: 1.6)
            let reader = listen()
            let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input))
            reader.focused = try XCTUnwrap(session.recordingView?.switchButton)
            let after: VideoMessage.After = cancelled ? .drop : .send
            XCTAssertEqual(try end(session, locked: false, cancelled: cancelled), after)
            XCTAssertNil(session.recordingView, "the overlay went (cancelled \(cancelled))")
            XCTAssertEqual(reader.moves.map { $0 === camera }, [true],
                           "the focus on Switch camera did not come back to the camera button (cancelled \(cancelled))")
            XCTAssertEqual(reader.others, [], "cancelled \(cancelled)")
            XCTAssertEqual(sent.count, cancelled ? 0 : 1, "cancelled \(cancelled)")
            session.tearDown()
        }
    }

    /// KHANDAQ (APP-13 i18): a focus in the preview, on Send, on Delete or on its circle, comes back to the camera
    /// button of the field as Send or Delete takes the preview away, as Android's does.
    func testAFocusInThePreviewComesBackToTheCameraButtonAtSendOrDelete() throws {
        for (focus, press) in [("send", "send"), ("delete", "delete"), ("circle", "send")] {
            let (session, input, sent) = try circleOnTheField(seconds: 1.6)
            XCTAssertEqual(try end(session, locked: true), .preview, focus)
            let preview = try XCTUnwrap(session.previewView, focus)
            let reader = listen()
            let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input))
            let button: UIButton = (press == "delete") ? (preview.deleteButton as UIButton) : preview.sendButton
            reader.focused = (focus == "circle") ? (preview.circle as UIView) : (button as UIView)
            button.sendActions(for: .touchUpInside)
            XCTAssertNil(preview.superview, focus)
            XCTAssertEqual(reader.moves.map { $0 === camera }, [true],
                           "the focus on \(focus) did not come back to the camera button at \(press)")
            XCTAssertEqual(reader.others, [], focus)
            XCTAssertEqual(sent.count, (press == "send") ? 1 : 0, focus)
        }
    }

    /// KHANDAQ (APP-13 i18): a focus elsewhere, out of the conversation's screen (in a window over it, say), stays
    /// where it is as the overlay goes, the live circle's at its end and the preview's at Delete.
    func testAFocusElsewhereStaysAsTheOverlayGoes() throws {
        let (session, _, _) = try circleOnTheField(seconds: 1.6)
        let reader = listen()
        reader.focused = UILabel()
        XCTAssertEqual(try end(session, locked: true), .preview)
        try XCTUnwrap(session.previewView).deleteButton.sendActions(for: .touchUpInside)
        XCTAssertNil(session.previewView)
        XCTAssertEqual(reader.moves.count, 0, "a focus elsewhere moved")
        XCTAssertEqual(reader.others, [])
    }

    /// KHANDAQ (APP-13 i18): with text in the field the camera button gives its place to Send, and a focus in the
    /// preview as it goes is given to no hidden button, as Android's AirFocusKeep.pass gives none.
    func testWithTextInTheFieldAFocusInThePreviewGoesToNoHiddenCameraButton() throws {
        let (session, input, _) = try circleOnTheField(seconds: 1.6)
        XCTAssertEqual(try end(session, locked: true), .preview)
        input.text = "Hi"
        let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input))
        XCTAssertTrue(camera.isHidden, "the camera button gives its place to Send")
        let preview = try XCTUnwrap(session.previewView)
        let reader = listen()
        reader.focused = preview.deleteButton
        preview.deleteButton.sendActions(for: .touchUpInside)
        XCTAssertNil(preview.superview)
        XCTAssertEqual(reader.moves.count, 0, "a move to a hidden button")
        XCTAssertEqual(reader.others, [])
    }

    /// KHANDAQ (APP-13 i18): the session's tearDown, its end as the conversation is left, moves no focus, whatever the
    /// overlay held.
    func testTheSessionsTearDownMovesNoFocus() throws {
        let (session, _, _) = try circleOnTheField(seconds: 1.6)
        XCTAssertEqual(try end(session, locked: true), .preview)
        let reader = listen()
        reader.focused = try XCTUnwrap(session.previewView?.sendButton)
        session.tearDown()
        XCTAssertNil(session.previewView)
        XCTAssertEqual(reader.moves.count, 0, "the session's tearDown moved a focus")
        XCTAssertEqual(reader.others, [])
    }

    /// KHANDAQ (APP-13 i21): a circle begun at once, locked, by VoiceOver's double tap on the camera button or by its
    /// action Record a video message, gives the button's focus to Stop of the bar, as Android's gives the camera
    /// button's focus to Stop as a circle locks; a voice note begun so, by the action Record a voice message, gives it
    /// to the time, as before (I-09). What the recording is decides, not what the button shows.
    func testACircleBegunAtOnceGivesTheButtonsFocusToStopAndAVoiceNoteToTheTime() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        let ways: [(action: String?, shows: Bool, circle: Bool)] = [
            (nil, true, true),
            (String(localized: "video_message_record"), false, true),
            (String(localized: "voice_message_record"), true, false),
        ]
        for way in ways {
            let what = way.action ?? "the double tap"
            VideoMessageButtonChoice.recordsVideo = way.shows
            let (input, steps) = try composer(videoMessages: true)
            let reader = listen()
            let button = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input) as? UIButton, what)
            reader.focused = button
            if let name = way.action {
                let action = try XCTUnwrap(button.accessibilityCustomActions?.first { $0.name == name }, name)
                let handler = try XCTUnwrap(action.actionHandler, name)
                XCTAssertTrue(handler(action), name)
            }
            else {
                XCTAssertTrue(button.accessibilityActivate(), what)
            }
            XCTAssertEqual(steps.steps, ["start"], what)
            XCTAssertTrue(input.isRecordingLocked, what)
            XCTAssertEqual(input.recordingIsVideo, way.circle, what)
            let goesTo = way.circle ? "air.chat.recording.send" : "air.chat.recording.time"
            let target = try XCTUnwrap(circleView(withIdentifier: goesTo, in: input), what)
            XCTAssertFalse(target.isHidden, what)
            XCTAssertEqual(reader.moves.map { $0 === target }, [true],
                           "\(what): the button's focus did not go to \(goesTo)")
            XCTAssertEqual(reader.others, [], what)
            input.abortActiveRecordingIfNeeded()
        }
    }

    /// KHANDAQ (APP-13 i21): the bar of a held circle took the camera button's focus on its time as the hold began
    /// (I-09); as the circle locks at the slide up, the time gives it to Stop, as Android's camera button gives its
    /// focus to Stop. A held voice note's time keeps it as it locks (I-09), and a focus elsewhere stays.
    func testAsAHeldCircleLocksTheTimeGivesItsFocusToStop() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        for (what, circle, elsewhere) in [("a circle", true, false), ("a voice note", false, false),
                                          ("a focus elsewhere", true, true)] {
            VideoMessageButtonChoice.recordsVideo = circle
            let (input, _) = try composer(videoMessages: true)
            let reader = listen()
            let button = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input), what)
            reader.focused = elsewhere ? UILabel() as UIView : button
            try play(input, .began, x: 360, y: 20)
            XCTAssertEqual(input.recordingIsVideo, circle, what)
            let time = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.time", in: input), what)
            XCTAssertEqual(reader.moves.map { $0 === time }, elsewhere ? [] : [true], "\(what): as the hold began")
            let atLock = reader.moves.count
            try play(input, .changed, x: 350, y: -70)
            XCTAssertTrue(input.isRecordingLocked, what)
            // Stop of a circle, Send of a voice note.
            let send = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input), what)
            XCTAssertFalse(send.isHidden, what)
            XCTAssertEqual(reader.moves(after: atLock).map { $0 === send }, (circle && !elsewhere) ? [true] : [],
                           "\(what): as it locked")
            XCTAssertEqual(reader.others, [], what)
            input.abortActiveRecordingIfNeeded()
        }
    }

    /// KHANDAQ (APP-13 i21): the way of a circle under VoiceOver's focus, the field and the session wired as a
    /// conversation wires them: the double tap on the camera button records it locked at once and gives the focus to
    /// Stop, and the overlay comes with no change of the screen; Stop gives it back to the camera button as the bar
    /// goes (I-09), which gives it to Send as the preview comes, as Android's Stop hands it to Send; Send gives it back
    /// to the camera button as the preview goes (APP-13 i18). Nothing is announced and the screen does not change.
    func testUnderVoiceOversFocusACircleGoesFromTheCameraButtonToStopThenToSendAndBack() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = true
        let (session, input, sent, source) = try circleWiredToTheField(seconds: 1.6)
        let reader = listen()
        let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input))
        let stop = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton)
        reader.focused = camera
        XCTAssertTrue(camera.accessibilityActivate(), "the double tap")
        XCTAssertTrue(input.isRecordingLocked)
        XCTAssertTrue(input.recordingIsVideo)
        XCTAssertNotNil(session.recordingView?.superview, "the overlay came")
        XCTAssertEqual(said(reader.moves, [("Stop", stop)]), ["Stop"], "the camera button's focus did not go to Stop")
        try waitUntil(source)
        stop.sendActions(for: .touchUpInside)
        let preview = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview))
        let names: [(String, UIView)] = [("Stop", stop), ("the camera button", camera), ("Send", preview.sendButton)]
        XCTAssertEqual(said(reader.moves, names), ["Stop", "the camera button", "Send"],
                       "Stop's focus did not come back to the camera button as the bar went and go on to Send")
        preview.sendButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(sent.count, 1)
        XCTAssertEqual(said(reader.moves, names), ["Stop", "the camera button", "Send", "the camera button"])
        XCTAssertEqual(reader.others, [], "an announcement or a change of the screen")
    }

    /// KHANDAQ (APP-13 i21): the minute ends a locked circle as Stop does: a focus on Stop, on the time of the bar or
    /// on Switch camera of the live circle comes back to the camera button as they go (I-09, APP-13 i18), and goes on
    /// to Send as the preview comes. Nothing else is posted.
    func testAtTheMinuteAFocusInTheBarOrOnTheLiveCircleGoesOnToSendAsThePreviewComes() throws {
        for standsOn in ["Stop", "the time", "Switch camera"] {
            let (session, input, _, source) = try circleWiredToTheField(seconds: 1.6)
            input.beginLockedRecording(video: true)
            let live = try XCTUnwrap(session.recordingView, standsOn)
            try waitUntil(source)
            let reader = listen()
            let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input), standsOn)
            let focus: UIView?
            switch standsOn {
                case "Stop":
                    focus = circleView(withIdentifier: "air.chat.recording.send", in: input)
                case "the time":
                    focus = circleView(withIdentifier: "air.chat.recording.time", in: input)
                default:
                    focus = live.switchButton
            }
            reader.focused = try XCTUnwrap(focus, standsOn)
            input.endRecordingAtTheMinute()
            let preview = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview, standsOn))
            XCTAssertEqual(said(reader.moves, [("the camera button", camera), ("Send", preview.sendButton)]),
                           ["the camera button", "Send"], "\(standsOn): the focus did not go on to Send")
            XCTAssertEqual(reader.others, [], standsOn)
            session.tearDown()
        }
    }

    /// KHANDAQ (APP-13 i21): a focus elsewhere, out of the conversation's screen (in a window over it, say), stays
    /// where it is as a circle begins locked, as its overlay comes, as Stop ends it and as its preview comes: nothing
    /// moves and nothing is posted.
    func testAFocusElsewhereStaysAsACircleComesAndGivesItsPreview() throws {
        let (session, input, _, source) = try circleWiredToTheField(seconds: 1.6)
        let reader = listen()
        let elsewhere = UILabel()
        reader.focused = elsewhere
        input.beginLockedRecording(video: true)
        XCTAssertNotNil(session.recordingView?.superview, "the overlay came")
        try waitUntil(source)
        let stop = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton)
        stop.sendActions(for: .touchUpInside)
        _ = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview))
        XCTAssertEqual(reader.moves.count, 0, "a focus elsewhere moved")
        XCTAssertTrue(reader.focused === elsewhere)
        XCTAssertEqual(reader.others, [], "an announcement or a change of the screen")
        session.tearDown()
    }

    /// KHANDAQ (APP-13 i22): as a held circle locks, the conversation under its overlay, the views under it in the
    /// conversation's view, leaves what VoiceOver reads, as it leaves the eye under the dimming, as Android's does from
    /// the lock; held, it stays read, the finger on the camera button. Each view comes back with the value it had as
    /// the live circle goes, at Stop or at Cancel, and the preview takes it out again until Send. The field stays read;
    /// a strip drawn after it, over its place, goes under the overlay with the rest as the field rises over them
    /// (APP-13 i23); a second lock changes nothing.
    func testAsACircleLocksTheConversationUnderItsOverlayLeavesWhatVoiceOverReadsTillTheOverlayGoes() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = true
        for ends in ["Stop", "Cancel"] {
            let (session, input, sent, source) = try circleWiredToTheField(seconds: 1.6)
            let under = try conversationUnder(input)
            let reader = listen()
            // Read or not: the plate, the log, the field, the strip drawn after the field.
            let read: () -> [Bool] = {
                return [under.plate, under.log, input, under.strip].map { !$0.accessibilityElementsHidden }
            }
            XCTAssertEqual(read(), [false, true, true, true], ends)
            try play(input, .began, x: 360, y: 20)
            XCTAssertNotNil(session.recordingView?.superview, "\(ends): the overlay came")
            XCTAssertEqual(read(), [false, true, true, true], "\(ends): held, the conversation stays read")
            try play(input, .changed, x: 350, y: -70)
            XCTAssertTrue(input.isRecordingLocked, ends)
            XCTAssertEqual(read(), [false, false, true, false], "\(ends): locked, the conversation under it is out")
            session.recordingLocked()
            try waitUntil(source)
            let id = (ends == "Stop") ? "air.chat.recording.send" : "air.chat.recording.cancel"
            try XCTUnwrap(circleView(withIdentifier: id, in: input) as? UIButton, ends).sendActions(for: .touchUpInside)
            XCTAssertNil(session.recordingView, ends)
            XCTAssertEqual(read(), [false, true, true, true], "\(ends): read again as the live circle went, as it was")
            if ends == "Stop" {
                let preview = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview))
                XCTAssertEqual(read(), [false, false, true, false], "the preview takes the conversation out again")
                preview.sendButton.sendActions(for: .touchUpInside)
                XCTAssertNil(preview.superview)
                XCTAssertEqual(read(), [false, true, true, true], "read again as the preview went")
            }
            XCTAssertEqual(sent.count, (ends == "Stop") ? 1 : 0, ends)
            XCTAssertEqual(reader.moves.count, 0, "\(ends): a focus that stood nowhere moved")
            XCTAssertEqual(reader.others, [], ends)
            session.tearDown()
        }
    }

    /// KHANDAQ (APP-13 i22): a focus in the conversation under the overlay, on a message or on a part of a row read as
    /// parts (an element of its own), goes to Stop as the circle locks, held at the slide up or begun locked, as a view
    /// out of the reading holds no focus; and to Send as the preview comes, should it have gone into the conversation,
    /// read again between Stop and the preview. One layout change each, nothing announced.
    func testAFocusInTheConversationUnderTheOverlayGoesToStopAsTheCircleLocksAndToSendAsThePreviewComes() throws {
        let before = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(before, forKey: VideoMessageButtonChoice.storageKey)
        }
        VideoMessageButtonChoice.recordsVideo = true
        let ways: [(what: String, held: Bool, onPart: Bool)] = [("held", true, false), ("begun locked", false, false),
                                                                ("on a part", false, true)]
        for (what, held, onPart) in ways {
            let (session, input, _, source) = try circleWiredToTheField(seconds: 1.6)
            let under = try conversationUnder(input)
            let reader = listen()
            reader.focused = under.message
            if onPart {
                // On the message, the element of the row stands for it; once the focus moves, the reader says where.
                ChatInputView.focusedElement = {
                    return (reader.focused === under.message) ? under.part : reader.focused
                }
            }
            let stop = try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton,
                                     what)
            let camera = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: input), what)
            if held {
                try play(input, .began, x: 360, y: 20)
                XCTAssertEqual(reader.moves.count, 0, "\(what): held, the focus stays in the conversation")
                try play(input, .changed, x: 350, y: -70)
            }
            else {
                input.beginLockedRecording(video: true)
            }
            XCTAssertTrue(under.log.accessibilityElementsHidden, what)
            XCTAssertEqual(said(reader.moves, [("Stop", stop)]), ["Stop"],
                           "\(what): the focus in the conversation did not go to Stop")
            try waitUntil(source)
            stop.sendActions(for: .touchUpInside)
            XCTAssertFalse(under.log.accessibilityElementsHidden, "\(what): read between Stop and the preview")
            reader.focused = under.message
            let preview = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview, what))
            let names: [(String, UIView)] = [("Stop", stop), ("the camera button", camera),
                                             ("Send", preview.sendButton)]
            XCTAssertEqual(said(reader.moves, names), ["Stop", "the camera button", "Send"],
                           "\(what): the focus in the conversation did not go to Send as the preview came")
            XCTAssertEqual(reader.others, [], what)
            session.tearDown()
        }
    }

    /// KHANDAQ (APP-13 i22): whatever takes the overlay away, the conversation under it comes back with the value each
    /// view had: Delete of the preview, the conversation left with the live circle (the field's end of its recording,
    /// as a conversation calls it as it goes) and the session's own end with the preview. A focus out of the
    /// conversation's screen (in a window over it, say) stays where it is all along, and nothing is posted; the strip
    /// drawn after the field goes under the overlay with the rest (APP-13 i23) and comes back with it.
    func testTheConversationComesBackAsTheOverlayGoesWhateverTakesItAwayAndAFocusOutOfTheScreenStays() throws {
        for ends in ["Delete", "leaving with the live circle", "the session's end"] {
            let (session, input, sent, source) = try circleWiredToTheField(seconds: 1.6)
            let under = try conversationUnder(input)
            let reader = listen()
            let elsewhere = UILabel()
            reader.focused = elsewhere
            input.beginLockedRecording(video: true)
            XCTAssertTrue(under.log.accessibilityElementsHidden, "\(ends): the live circle takes the conversation out")
            XCTAssertTrue(under.strip.accessibilityElementsHidden, "\(ends): the strip goes under the overlay with it")
            try waitUntil(source)
            if ends == "leaving with the live circle" {
                input.abortActiveRecordingIfNeeded()
                XCTAssertNil(session.recordingView, ends)
            }
            else {
                let stop = circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton
                try XCTUnwrap(stop, ends).sendActions(for: .touchUpInside)
                let preview = try waitForView(VideoMessagePreviewView.self, in: try XCTUnwrap(input.superview, ends))
                XCTAssertTrue(under.log.accessibilityElementsHidden, "\(ends): the preview takes it out")
                if ends == "Delete" {
                    preview.deleteButton.sendActions(for: .touchUpInside)
                }
                else {
                    session.tearDown()
                }
                XCTAssertNil(preview.superview, ends)
            }
            XCTAssertFalse(under.log.accessibilityElementsHidden, "\(ends): the conversation is read again")
            XCTAssertTrue(under.plate.accessibilityElementsHidden, "\(ends): the plate as it was")
            XCTAssertFalse(under.strip.accessibilityElementsHidden, ends)
            XCTAssertEqual(reader.moves.count, 0, "\(ends): a focus out of the screen moved")
            XCTAssertTrue(reader.focused === elsewhere, ends)
            XCTAssertEqual(reader.others, [], ends)
            XCTAssertEqual(sent.count, 0, ends)
            session.tearDown()
        }
    }

    // MARK: - Sent to a person and into a group (section 3)

    func testACircleGoesToAPersonWithItsTagAsTheToxFileId() throws {
        let files = KeptFilesMock()
        let source = SyntheticVideoMessageSource(seconds: 1.4)
        VideoMessageRecorder.makeSource = { source }
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        let (input, screen) = try composerScreen()
        let realm = try circleRealm()
        let manager = ChatInputViewManager(inputView: input, theme: try circleTheme(), chat: chat,
                                           submanagerChats: OCTSubmanagerChatsMock(realm: realm), submanagerFiles: files,
                                           submanagerObjects: OCTSubmanagerObjectsMock(realm: realm), presentingViewController: screen)
        kept += [manager, files]
        input.beginLockedRecording(video: true)
        try waitUntil(source)
        try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton).sendActions(for: .touchUpInside)
        let preview = try waitForView(VideoMessagePreviewView.self, in: screen.view)
        XCTAssertTrue(files.sentFileIds.isEmpty, "nothing goes until Send")
        preview.sendButton.sendActions(for: .touchUpInside)
        let sent = try XCTUnwrap(files.sentFileIds.first)
        XCTAssertNotNil((sent.file as NSString).lastPathComponent.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression))
        let tag = try XCTUnwrap(VideoMessage.readTag(hex: sent.fileIdHex))
        XCTAssertEqual(Double(tag.durationMs), 1_400, accuracy: 100)
        XCTAssertEqual(tag.side, 480)
        XCTAssertEqual(files.keptSizes.first.map { $0 > 0 }, true, "the file was there when it went")
    }

    func testACircleGoesIntoAGroupWithItsTagAsTheGroupFileId() throws {
        let groups = OCTSubmanagerGroupsMock()
        let source = SyntheticVideoMessageSource(seconds: 1.4)
        VideoMessageRecorder.makeSource = { source }
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        let (input, screen) = try composerScreen()
        let manager = ChatGroupInputViewManager(inputView: input, chat: chat, submanagerGroups: groups,
                                                submanagerObjects: OCTSubmanagerObjectsMock(realm: try circleRealm()),
                                                presentingViewController: screen)
        kept += [manager, groups]
        VideoMessageButtonChoice.recordsVideo = true
        defer {
            VideoMessageButtonChoice.recordsVideo = false
        }
        // Held and lifted: sent at once.
        let press = CirclePress(target: nil, action: nil)
        press.playedState = .began
        press.playedPoint = CGPoint(x: 360, y: 20)
        input.holdClock = { Date(timeIntervalSince1970: 0) }
        input.voiceLongPress(press)
        try waitUntil(source)
        input.holdClock = { Date(timeIntervalSince1970: 5) }
        press.playedState = .ended
        input.voiceLongPress(press)
        let until = Date(timeIntervalSinceNow: 20)
        while groups.sentFileMsgIds.isEmpty && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        let id = try XCTUnwrap(groups.sentFileMsgIds.first ?? nil)
        XCTAssertEqual(Double(try XCTUnwrap(VideoMessage.readTag(hex: id)).durationMs), 1_400, accuracy: 100)
        let path = try XCTUnwrap(groups.sentFilePaths.first)
        XCTAssertNotNil((path as NSString).lastPathComponent.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression))
    }

    // MARK: - Kept in Saved Messages (task 30, section 4)

    /// The button records a circle in Saved Messages as in any conversation; Send on its preview keeps it as a saved file
    /// whose id is its tag, nothing goes over Tox, and the row stands round as ours, its file here to play.
    func testACircleRecordedInSavedMessagesIsKeptWithItsTagAndNothingIsSent() throws {
        let source = SyntheticVideoMessageSource(seconds: 1.4)
        VideoMessageRecorder.makeSource = { source }
        let realmManager = try circleRealmManager()
        let saved = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        XCTAssertTrue(saved.isSavedMessages)
        let objects = SavedCircleObjects(realmManager: realmManager)
        let files = KeptFilesMock()
        let (input, screen) = try composerScreen()
        let manager = ChatInputViewManager(inputView: input, theme: try circleTheme(), chat: saved,
                                           submanagerChats: OCTSubmanagerChatsMock(realm: realmManager.realm),
                                           submanagerFiles: files, submanagerObjects: objects, presentingViewController: screen)
        kept += [manager, files, objects]
        XCTAssertTrue(input.videoMessagesEnabled, "the button is two-way in Saved Messages too")
        input.beginLockedRecording(video: true)
        try waitUntil(source)
        try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton).sendActions(for: .touchUpInside)
        let preview = try waitForView(VideoMessagePreviewView.self, in: screen.view)
        XCTAssertTrue(objects.kept.isEmpty, "nothing is kept until Send")
        preview.sendButton.sendActions(for: .touchUpInside)
        let until = Date(timeIntervalSinceNow: 20)
        while objects.kept.isEmpty && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        let row = try XCTUnwrap(objects.kept.first, "the circle is kept in Saved Messages")
        XCTAssertTrue(files.keptSizes.isEmpty && files.sentFileIds.isEmpty, "nothing is sent")
        let tag = try XCTUnwrap(VideoMessage.readTag(hex: try XCTUnwrap(row.messageFile?.fileIdHex)), "kept under its tag")
        XCTAssertEqual(Double(tag.durationMs), 1_400, accuracy: 100)
        XCTAssertEqual(tag.side, 480)
        XCTAssertEqual(VideoMessage.circleMs(of: row, isGroup: false), tag.durationMs, "it stands round, as one sent")
        XCTAssertNotNil(row.messageFile?.fileName?.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression))
        XCTAssertTrue(row.isOutgoing(), "ours")
        let path = try XCTUnwrap(VideoMessage.playablePath(of: row), "its file is here and plays")
        XCTAssertGreaterThan(VideoMessageRetry.size(of: URL(fileURLWithPath: path)), 0)
        try? FileManager.default.removeItem(atPath: path)
    }

    /// objcTox keeps the id a saved file is given only when it is one: 64 hex digits; the old call keeps none.
    func testASavedFileKeepsAnIdOnlyWhenItIsOne() throws {
        let realmManager = try circleRealmManager()
        let saved = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        let tag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000))
        let circle = try XCTUnwrap(realmManager.addSavedFileMessage(withPath: "/nowhere/circle_00000000.mp4",
                                                                    fileName: "circle_00000000.mp4", fileSize: 1_000,
                                                                    fileUTI: nil, fileIdHex: tag.lowercased(), to: saved))
        XCTAssertEqual(circle.messageFile?.fileIdHex, tag.uppercased())
        XCTAssertEqual(VideoMessage.circleMs(of: circle, isGroup: false), 3_000)
        let wrong = try XCTUnwrap(realmManager.addSavedFileMessage(withPath: "/nowhere/a.mp4", fileName: "a.mp4", fileSize: 1_000,
                                                                   fileUTI: nil, fileIdHex: "not hex", to: saved))
        XCTAssertNil(wrong.messageFile?.fileIdHex)
        let plain = try XCTUnwrap(realmManager.addSavedFileMessage(withPath: "/nowhere/b.mp4", fileName: "b.mp4", fileSize: 1_000,
                                                                   fileUTI: nil, to: saved))
        XCTAssertNil(plain.messageFile?.fileIdHex)
        XCTAssertNil(VideoMessage.circleMs(of: plain, isGroup: false), "a video without a tag stays a video")
    }

    // MARK: - Queued for a group, after a start (task 30)

    /// A circle into a group nobody in it could get it from yet waits (groupPendingSend, loading) and goes once somebody
    /// can. After a start of the app it still waits: the start took it, its bytes all here as every file of ours, for a
    /// member's group file that had come whole, marked it ready and sent, and the queue passed it over, so it never went
    /// (the hand pass of 13.12.2026, a circle into a group, the app closed). A member's file whose bytes all came is
    /// still made ready, and the tag stays.
    func testACircleQueuedForAGroupStillWaitsAfterAStart() throws {
        let realmManager = try circleRealmManager()
        let realm: RLMRealm = realmManager.realm
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 0
        chat.groupName = "Circles"
        chat.groupChatIdHex = String(repeating: "5E", count: 32)
        realmManager.add(chat)
        let directory = try folder()
        let oursPath = directory.appendingPathComponent("circle_0a0b0c0d.mp4")
        let theirsPath = directory.appendingPathComponent("circle_1a1b1c1d.mp4")
        try Data(repeating: 7, count: 2_000).write(to: oursPath)
        try Data(repeating: 9, count: 2_000).write(to: theirsPath)
        let tag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 2_000)).uppercased()
        let theirTag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 2_000)).uppercased()
        let ours = try XCTUnwrap(realmManager.addGroupMessage(withFileName: "circle_0a0b0c0d.mp4", fileSize: 2_000,
                                                              filePath: oursPath.path, fileType: .loading, chat: chat, peerId: 0,
                                                              fileUTI: nil, groupMsgIdHashHex: tag, groupTransferProgress: 0))
        let theirs = try XCTUnwrap(realmManager.addGroupMessage(withFileName: "circle_1a1b1c1d.mp4", fileSize: 2_000,
                                                                filePath: theirsPath.path, fileType: .loading, chat: chat, peerId: 5,
                                                                fileUTI: nil, groupMsgIdHashHex: theirTag, groupTransferProgress: 0.5))
        realm.beginWriteTransaction()
        ours.groupPendingSend = true
        theirs.messageFile?.groupSenderPubkey = String(repeating: "AB", count: 32)
        try realm.commitWriteTransaction()

        let storageClass = try GroupTestBed.appClass("OCTDefaultFileStorage", as: OCTDefaultFileStorage.Type.self)
        let storage = try XCTUnwrap(storageClass.init(baseDirectory: directory.path,
                                                      temporaryDirectory: directory.appendingPathComponent("tmp").path))
        let source = StartSweepDataSource(realmManager: realmManager, storage: storage)
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        files.setValue(source, forKey: "dataSource")
        kept += [files, source, storage]
        // The start of the app.
        files.perform(NSSelectorFromString("configure"))
        realm.refresh()

        XCTAssertEqual(ours.messageFile?.fileType, .loading, "ours still waits for its group, not taken for sent")
        XCTAssertTrue(ours.groupPendingSend, "and stays in the queue, to go once somebody can get it")
        XCTAssertEqual(ours.messageFile?.groupMsgIdHashHex, tag, "with its tag")
        XCTAssertEqual(VideoMessage.circleMs(of: ours, isGroup: true), 2_000, "still a circle")
        XCTAssertEqual(theirs.messageFile?.fileType, .ready, "a member's file whose bytes all came is made ready, as before")
    }

    // MARK: - Under way when the app stopped, after a start (MED-16)

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of ours the last run was sending to a group, straight
    /// and not from its queue, waits for its group after a start, as one queued for it: in the queue, its entry
    /// "Waiting for the connection" with its progress, and it keeps the place its send kept. The start took it, its
    /// bytes all here as every file of ours, for a member's file that had come whole, marked it ready, and nothing of
    /// it went again but what a member that kept a part asked for. One of ours whose bytes are not all here is still
    /// cancelled, and a row of ours that history brought and a member's file whose bytes all came are still made
    /// ready. The places of files that wait no more go, those of a group gone and those of no file too; other values
    /// stay.
    func testAGroupFileOfOursTheLastRunWasSendingWaitsForItsGroupAfterAStart() throws {
        let realmManager = try circleRealmManager()
        let realm: RLMRealm = realmManager.realm
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 0
        chat.groupName = "Lectures"
        chat.groupChatIdHex = String(repeating: "6A", count: 32)
        realmManager.add(chat)
        let directory = try folder()
        func row(_ name: String, bytes: Int, id: String, peerId: UInt32, progress: Float) throws -> OCTMessageAbstract {
            let path = directory.appendingPathComponent(name)
            try Data(repeating: 3, count: bytes).write(to: path)
            return try XCTUnwrap(realmManager.addGroupMessage(withFileName: name, fileSize: 3_000, filePath: path.path,
                                                              fileType: .loading, chat: chat, peerId: peerId,
                                                              fileUTI: nil, groupMsgIdHashHex: id,
                                                              groupTransferProgress: progress))
        }
        func id(_ byte: String) -> String {
            return String(repeating: byte, count: 32)
        }
        let ours = try row("lecture.pdf", bytes: 3_000, id: id("1A"), peerId: 0, progress: 0.6)
        let short = try row("notes.pdf", bytes: 1_000, id: id("2B"), peerId: 0, progress: 0.2)
        let synced = try row("slides.pdf", bytes: 3_000, id: id("3C"), peerId: 0, progress: 0)
        let theirs = try row("answers.pdf", bytes: 3_000, id: id("4D"), peerId: 5, progress: 0.5)
        realm.beginWriteTransaction()
        synced.groupHistorySync = true
        theirs.messageFile?.groupSenderPubkey = String(repeating: "AB", count: 32)
        try realm.commitWriteTransaction()
        let group = "kqngcresume_" + String(repeating: "6a", count: 32) + "|"
        let places = [group + String(repeating: "1a", count: 32), group + String(repeating: "4d", count: 32),
                      group + String(repeating: "3c", count: 32),
                      "kqngcresume_" + String(repeating: "77", count: 32) + "|" + String(repeating: "1a", count: 32),
                      "kqngcresume_nothing"]
        for key in places {
            XCTAssertTrue(realmManager.setNgcValue("31", forKey: key))
        }
        XCTAssertTrue(realmManager.setNgcValue("1", forKey: "kqngcleave_" + String(repeating: "6a", count: 32)))

        let storageClass = try GroupTestBed.appClass("OCTDefaultFileStorage", as: OCTDefaultFileStorage.Type.self)
        let storage = try XCTUnwrap(storageClass.init(baseDirectory: directory.path,
                                                      temporaryDirectory: directory.appendingPathComponent("tmp").path))
        let source = StartSweepDataSource(realmManager: realmManager, storage: storage)
        let files = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        files.setValue(source, forKey: "dataSource")
        kept += [files, source, storage]
        // The start of the app.
        files.perform(NSSelectorFromString("configure"))
        realm.refresh()

        XCTAssertEqual(ours.messageFile?.fileType, .loading, "ours under way was taken for sent")
        XCTAssertTrue(ours.groupPendingSend, "ours under way does not wait for its group")
        XCTAssertEqual(ours.messageFile?.pausedBy, .connection, "its entry does not say it waits for the connection")
        XCTAssertEqual(ours.messageFile?.groupTransferProgress, 0.6, "its progress went")
        XCTAssertEqual(short.messageFile?.fileType, .canceled, "ours not all here is cancelled, as before")
        XCTAssertFalse(short.groupPendingSend)
        XCTAssertEqual(synced.messageFile?.fileType, .ready, "a row of ours history brought is made ready, as before")
        XCTAssertFalse(synced.groupPendingSend, "a row of ours history brought is sent")
        XCTAssertEqual(theirs.messageFile?.fileType, .ready, "a member's file come whole is made ready, as before")
        XCTAssertFalse(theirs.groupPendingSend)
        XCTAssertEqual(realmManager.ngcValue(forKey: places[0]), "31", "the place of ours under way went")
        for key in places.dropFirst() {
            XCTAssertNil(realmManager.ngcValue(forKey: key), "the place \(key) stays")
        }
        XCTAssertEqual(realmManager.ngcValue(forKey: "kqngcleave_" + String(repeating: "6a", count: 32)), "1")
    }

    // MARK: - Helpers

    /// A database of a profile of the test's own, its manager.
    private func circleRealmManager() throws -> OCTRealmManager {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let manager = try XCTUnwrap(managerClass.init(databaseFileURL: try folder().appendingPathComponent("profile.realm"),
                                                      encryptionKey: nil))
        kept.append(manager)
        return manager
    }

    /// The first picture of a file the writer made of `buffer` given a few times with `turn` (and `mirrored`), with no
    /// sound.
    private func firstFrame(writing buffer: CVPixelBuffer, turn: Int, mirrored: Bool = false) throws -> CGImage {
        let url = try folder().appendingPathComponent("\(UUID().uuidString).mp4")
        let writer = try VideoMessageWriter(url: url, withAudio: false, realTime: false)
        for index in 0..<6 {
            XCTAssertTrue(writer.appendPictureWaiting(buffer, at: CMTime(value: CMTimeValue(index), timescale: 30), turn: turn,
                                                      mirrored: mirrored))
        }
        let done = expectation(description: "written")
        var result: Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>?
        writer.finish {
            result = $0
            done.fulfill()
        }
        wait(for: [done], timeout: 30)
        guard case .success(let written)? = result else {
            throw NSError(domain: "VideoMessageRecordingTests", code: 2, userInfo: [NSLocalizedDescriptionKey: "\(String(describing: result))"])
        }
        let asset = AVURLAsset(url: written.url)
        XCTAssertEqual(asset.tracks(withMediaType: .video).first?.preferredTransform, .identity, "the turn is in the pixels")
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = kCMTimeZero
        generator.requestedTimeToleranceAfter = kCMTimeZero
        return try generator.copyCGImage(at: kCMTimeZero, actualTime: nil)
    }

    /// The cases of `name` in tools/video-messages/video_message_vectors.json, read from the checkout.
    private func circleVectorCases(_ name: String) throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/video-messages/video_message_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        let all = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(all[name] as? [[String: Any]], name)
    }

    /// A recording of `seconds` of the test's source, written whole: its pictures the front camera's unless `front` is
    /// false, with Mirror video messages as `mirror` says (task 43; off unless a test turns it on).
    private func record(seconds: Double, noise: Bool = false, settings: VideoMessageWriter.Settings? = nil,
                        mirror: Bool = false, front: Bool = true) throws -> VideoMessageWriter.Written {
        let source = SyntheticVideoMessageSource(seconds: seconds, noise: noise)
        source.front = front
        let recorder = try VideoMessageRecorder(source: source, settings: settings,
                                                url: try folder().appendingPathComponent("\(UUID().uuidString).mp4"),
                                                mirrorsLiveMirror: mirror)
        recorder.start()
        try waitUntil(source)
        let done = expectation(description: "written")
        var result: Result<VideoMessageWriter.Written, VideoMessageWriter.Failure>?
        recorder.stop {
            result = $0
            done.fulfill()
        }
        wait(for: [done], timeout: 30)
        XCTAssertTrue(source.stopped, "the source is let go when the recording ends")
        guard case .success(let written)? = result else {
            throw NSError(domain: "VideoMessageRecordingTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "\(String(describing: result))"])
        }
        return written
    }

    /// The database of a profile of the test's own.
    private func circleRealm() throws -> RLMRealm {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let manager = try XCTUnwrap(managerClass.init(databaseFileURL: try folder().appendingPathComponent("profile.realm"),
                                                      encryptionKey: nil))
        kept.append(manager)
        return manager.realm
    }

    private func waitUntil(_ source: SyntheticVideoMessageSource, timeout: TimeInterval = 120) throws {
        let given = expectation(description: "the source gave everything")
        source.onDone = {
            given.fulfill()
        }
        wait(for: [given], timeout: timeout)
    }

    private func folder() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("circles-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true, attributes: nil)
        made.append(url)
        return url
    }

    /// A session in a screen of its own, its sends collected.
    private func host(_ send: @escaping VideoMessageSession.Send) throws -> (VideoMessageSession, UIView) {
        let screen = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = screen
        window.isHidden = false
        windows.append(window)
        screen.view.layoutIfNeeded()
        let session = VideoMessageSession(host: screen.view, presenter: screen, field: nil, send: send)
        kept.append(session)
        return (session, screen.view)
    }

    /// A session recording `seconds` of the test's source, its source having given everything.
    private func session(seconds: Double) throws -> (VideoMessageSession, SentList) {
        let source = SyntheticVideoMessageSource(seconds: seconds)
        VideoMessageRecorder.makeSource = { source }
        let sent = SentList()
        let (session, _) = try host { sent.items.append($0) }
        session.recordingBegan()
        XCTAssertNotNil(session.recorder)
        try waitUntil(source)
        kept.append(sent)
        return (session, sent)
    }

    private func end(_ session: VideoMessageSession, locked: Bool, cancelled: Bool = false) throws -> VideoMessage.After? {
        return try endRecording(session, locked: locked, cancelled: cancelled)
    }

    private func endRecording(_ session: VideoMessageSession, locked: Bool, cancelled: Bool = false) throws -> VideoMessage.After? {
        let done = expectation(description: "ended")
        var after: VideoMessage.After?
        session.recordingEnded(cancelled: cancelled, locked: locked) {
            after = $0
            done.fulfill()
        }
        wait(for: [done], timeout: 60)
        return after
    }

    private func restoreAsks() {
        VideoMessageAccess.askCamera = { done in
            AVCaptureDevice.requestAccess(for: .video) { granted in
                DispatchQueue.main.async { done(granted) }
            }
        }
        VideoMessageAccess.askMicrophone = { done in
            AVAudioSession.sharedInstance().requestRecordPermission { granted in
                DispatchQueue.main.async { done(granted) }
            }
        }
    }

    private func composerScreen() throws -> (ChatInputView, UIViewController) {
        let input = ChatInputView(theme: try circleTheme())
        input.useAirStyle()
        let screen = UIViewController()
        screen.view.addSubview(input)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = screen
        window.isHidden = false
        windows.append(window)
        screen.view.layoutIfNeeded()
        input.frame = CGRect(x: 0, y: screen.view.bounds.height - 64, width: screen.view.bounds.width, height: 64)
        input.layoutIfNeeded()
        kept += [input, screen]
        return (input, screen)
    }

    /// A circle recording `seconds` of the test's source, over a conversation with its field: the session's overlay
    /// above the field, which is where the focus comes back to.
    private func circleOnTheField(seconds: Double) throws -> (VideoMessageSession, ChatInputView, SentList) {
        let source = SyntheticVideoMessageSource(seconds: seconds)
        VideoMessageRecorder.makeSource = { source }
        let (input, screen) = try composerScreen()
        input.voiceButtonEnabled = true
        input.videoMessagesEnabled = true
        let sent = SentList()
        let session = VideoMessageSession(host: screen.view, presenter: screen, field: input) { sent.items.append($0) }
        kept += [session, sent]
        session.recordingBegan()
        XCTAssertNotNil(session.recorder)
        try waitUntil(source)
        XCTAssertNotNil(session.recordingView?.superview, "the overlay over the conversation")
        return (session, input, sent)
    }

    /// A field and a session wired as a conversation wires them (CircleWiring, as ChatInputViewManager): what the field
    /// records as a circle the session records, `seconds` of the test's source, its overlay above the field.
    private func circleWiredToTheField(seconds: Double) throws
        -> (VideoMessageSession, ChatInputView, SentList, SyntheticVideoMessageSource) {
        let source = SyntheticVideoMessageSource(seconds: seconds)
        VideoMessageRecorder.makeSource = { source }
        let (input, screen) = try composerScreen()
        input.voiceButtonEnabled = true
        input.videoMessagesEnabled = true
        let sent = SentList()
        let session = VideoMessageSession(host: screen.view, presenter: screen, field: input) { sent.items.append($0) }
        let wiring = CircleWiring(session: session)
        input.delegate = wiring
        kept += [session, sent, wiring]
        return (session, input, sent, source)
    }

    /// Views of a conversation round the field of `input`'s screen: a plate VoiceOver never reads (as the wallpaper),
    /// then the log with a message and a row read as parts (an element of its own), both under the field and so under
    /// the overlay that comes below it; and a strip drawn after the field, over its place (as the tray and the reply
    /// are), which goes under the overlay with the rest as the field rises over them (APP-13 i23).
    private func conversationUnder(_ input: ChatInputView) throws
        -> (plate: UIView, log: UIView, message: UILabel, part: UIAccessibilityElement, strip: UIView) {
        let host = try XCTUnwrap(input.superview)
        let log = UIView(frame: CGRect(x: 0, y: 0, width: host.bounds.width, height: input.frame.minY))
        let message = UILabel(frame: CGRect(x: 16, y: 120, width: 240, height: 40))
        message.text = "See you at six"
        log.addSubview(message)
        let row = UIView(frame: CGRect(x: 16, y: 200, width: 240, height: 120))
        let part = UIAccessibilityElement(accessibilityContainer: row)
        part.accessibilityLabel = "Photo"
        part.accessibilityFrameInContainerSpace = row.bounds
        row.accessibilityElements = [part]
        log.addSubview(row)
        host.insertSubview(log, belowSubview: input)
        let plate = UIView(frame: log.frame)
        plate.accessibilityElementsHidden = true
        host.insertSubview(plate, belowSubview: log)
        let strip = UILabel(frame: CGRect(x: 0, y: input.frame.minY - 44, width: host.bounds.width, height: 44))
        strip.text = "In transit"
        host.addSubview(strip)
        kept += [log, plate, strip, part]
        return (plate, log, message, part, strip)
    }

    /// The views a focus went to, each by its name in `names`: "another view" for one not named, "nothing" for none.
    private func said(_ moves: [UIView?], _ names: [(String, UIView)]) -> [String] {
        return moves.map { view in
            guard let view = view else {
                return "nothing"
            }
            return names.first { $0.1 === view }?.0 ?? "another view"
        }
    }

    /// A screen reader the field tells where its focus goes (ChatInputView.post, isFocused and focusedElement),
    /// standing nowhere yet.
    private func listen() -> ScreenReader {
        if postBefore == nil {
            postBefore = ChatInputView.post
            isFocusedBefore = ChatInputView.isFocused
            focusedElementBefore = ChatInputView.focusedElement
        }
        let reader = ScreenReader()
        ChatInputView.post = { notification, argument in
            reader.hear(notification, argument)
        }
        ChatInputView.isFocused = { view in
            return view === reader.focused
        }
        ChatInputView.focusedElement = {
            return reader.focused
        }
        kept.append(reader)
        return reader
    }

    private func composer(videoMessages: Bool) throws -> (ChatInputView, Steps) {
        let (input, _) = try composerScreen()
        input.voiceButtonEnabled = true
        input.videoMessagesEnabled = videoMessages
        let steps = Steps()
        input.delegate = steps
        input.holdClock = { [unowned steps] in steps.now }
        kept.append(steps)
        return (input, steps)
    }

    private func play(_ input: ChatInputView, _ state: UIGestureRecognizer.State, x: CGFloat, y: CGFloat) throws {
        let press = CirclePress(target: nil, action: nil)
        press.playedState = state
        press.playedPoint = CGPoint(x: x, y: y)
        input.voiceLongPress(press)
    }

    private func waitForView<T: UIView>(_ type: T.Type, in root: UIView, timeout: TimeInterval = 30) throws -> T {
        let until = Date(timeIntervalSinceNow: timeout)
        while Date() < until {
            if let found = circleFirstView(type, in: root) {
                return found
            }
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        return try XCTUnwrap(circleFirstView(type, in: root), "no \(type)")
    }
}

/// What the sessions of a test sent.
final class SentList {
    var items: [VideoMessageOutgoing] = []

    var count: Int {
        return items.count
    }

    var isEmpty: Bool {
        return items.isEmpty
    }

    var first: VideoMessageOutgoing? {
        return items.first
    }
}

/// What a field told its conversation.
private final class Steps: ChatInputViewDelegate {
    var steps: [String] = []
    var now = Date(timeIntervalSince1970: 1_764_604_800)

    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {}
    func chatInputViewSendButtonPressed(_ view: ChatInputView) {}
    func chatInputViewTextDidChange(_ view: ChatInputView) {}

    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {
        steps.append("start")
    }

    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {
        steps.append(cancelled ? "drop" : "end")
    }

    func chatInputViewRecordingDidLock(_ view: ChatInputView) {
        steps.append("lock")
    }
}

/// KHANDAQ (APP-13 i21): the conversation's input manager as it wires the circles of a field to its session
/// (ChatInputViewManager): a circle the field begins, locks and ends, the session begins, locks and ends.
private final class CircleWiring: ChatInputViewDelegate {
    private let session: VideoMessageSession

    init(session: VideoMessageSession) {
        self.session = session
    }

    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {}
    func chatInputViewSendButtonPressed(_ view: ChatInputView) {}
    func chatInputViewTextDidChange(_ view: ChatInputView) {}

    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {
        if view.recordingIsVideo {
            session.recordingBegan()
        }
    }

    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {
        if view.recordingIsVideo {
            session.recordingEnded(cancelled: cancelled, locked: view.lastRecordingWasLocked)
        }
    }

    func chatInputViewRecordingDidLock(_ view: ChatInputView) {
        if view.recordingIsVideo {
            session.recordingLocked()
        }
    }
}

/// The files mock that keeps the size of each file as it was when it went (the session lets its copy go after).
final class KeptFilesMock: OCTSubmanagerFilesMock {
    private(set) var keptSizes: [Int64] = []

    override func sendFile(atPath filePath: String, moveToUploads: Bool, replyHeader: String?, fileIdHex: String?, to chat: OCTChat,
                           failureBlock: ((Error) -> Void)? = nil) {
        keptSizes.append(VideoMessageRetry.size(of: URL(fileURLWithPath: filePath)))
        super.sendFile(atPath: filePath, moveToUploads: moveToUploads, replyHeader: replyHeader, fileIdHex: fileIdHex, to: chat,
                       failureBlock: failureBlock)
    }
}

/// A long press that reports the hold a test plays through it.
final class CirclePress: UILongPressGestureRecognizer {
    var playedState: UIGestureRecognizer.State = .possible
    var playedPoint: CGPoint = .zero

    override var state: UIGestureRecognizer.State {
        get { return playedState }
        set { playedState = newValue }
    }

    override func location(in view: UIView?) -> CGPoint {
        return playedPoint
    }
}

/// The pixels of an image as RGBA.
struct CirclePixels {
    let width: Int
    let height: Int
    private let data: [UInt8]

    init?(_ image: CGImage) {
        width = image.width
        height = image.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        guard let context = CGContext(data: &bytes, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return nil
        }
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        data = bytes
    }

    /// The alpha at `x`, `y` from the top left.
    func alpha(_ x: Int, _ y: Int) -> Int {
        let offset = (y * width + x) * 4 + 3
        guard offset >= 0, offset < data.count else {
            return 0
        }
        return Int(data[offset])
    }

    /// The pixel at `x`, `y` from the top left.
    func at(_ x: Int, _ y: Int) -> (r: Int, g: Int, b: Int) {
        let offset = (y * width + x) * 4
        guard offset >= 0, offset + 2 < data.count else {
            return (0, 0, 0)
        }
        return (Int(data[offset]), Int(data[offset + 1]), Int(data[offset + 2]))
    }
}

/// KHANDAQ (task 30): what objcTox's files ask of their manager at a start: the database, the notification center and
/// the folders, all of the test's own.
private final class StartSweepDataSource: NSObject {
    private let realmManager: OCTRealmManager
    private let storage: AnyObject
    private let center = NotificationCenter()

    init(realmManager: OCTRealmManager, storage: AnyObject) {
        self.realmManager = realmManager
        self.storage = storage
        super.init()
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return center
    }

    @objc func managerGetFileStorage() -> AnyObject {
        return storage
    }
}

/// KHANDAQ (task 30): the files of Saved Messages kept in a database of the test's own, as objcTox keeps them.
private final class SavedCircleObjects: OCTSubmanagerObjectsMock {
    private let realmManager: OCTRealmManager
    private(set) var kept: [OCTMessageAbstract] = []

    init(realmManager: OCTRealmManager) {
        self.realmManager = realmManager
        super.init(realm: realmManager.realm)
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize, fileUTI: String?,
                                      to chat: OCTChat!) -> OCTMessageAbstract! {
        return addSavedFileMessage(withPath: filePath, fileName: fileName, fileSize: fileSize, fileUTI: fileUTI, fileIdHex: nil,
                                   to: chat)
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize, fileUTI: String?,
                                      fileIdHex: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        let row = realmManager.addSavedFileMessage(withPath: filePath, fileName: fileName, fileSize: fileSize, fileUTI: fileUTI,
                                                   fileIdHex: fileIdHex, to: chat)
        if let row = row {
            kept.append(row)
        }
        return row
    }
}

/// KHANDAQ (task 30): the four corners of a picture of the vectors `uprights` (left and right as its pixels are stored),
/// each a colour by name, and a picture of them for the writer.
struct UprightCorners: Equatable {
    var topLeft: String
    var topRight: String
    var bottomLeft: String
    var bottomRight: String

    init(topLeft: String, topRight: String, bottomLeft: String, bottomRight: String) {
        self.topLeft = topLeft
        self.topRight = topRight
        self.bottomLeft = bottomLeft
        self.bottomRight = bottomRight
    }

    init(_ value: Any?) throws {
        let corners = try XCTUnwrap(value as? [String: String])
        self.init(topLeft: try XCTUnwrap(corners["top_left"]), topRight: try XCTUnwrap(corners["top_right"]),
                  bottomLeft: try XCTUnwrap(corners["bottom_left"]), bottomRight: try XCTUnwrap(corners["bottom_right"]))
    }

    /// Turned clockwise by `turn` (video_messages.turned).
    func turned(by turn: Int) -> UprightCorners {
        var corners = self
        for _ in 0..<(((turn / 90) % 4 + 4) % 4) {
            corners = UprightCorners(topLeft: corners.bottomLeft, topRight: corners.topLeft,
                                     bottomLeft: corners.bottomRight, bottomRight: corners.topRight)
        }
        return corners
    }

    static let colours: [String: (r: UInt8, g: UInt8, b: UInt8)] = [
        "red": (230, 30, 30), "green": (30, 200, 40), "blue": (30, 40, 230), "white": (250, 250, 250),
    ]

    /// The name of the colour nearest `pixel`.
    static func colour(_ pixel: (r: Int, g: Int, b: Int)) -> String {
        return colours.min { first, second in
            distance(pixel, first.value) < distance(pixel, second.value)
        }?.key ?? "?"
    }

    private static func distance(_ pixel: (r: Int, g: Int, b: Int), _ colour: (r: UInt8, g: UInt8, b: UInt8)) -> Int {
        let r = pixel.r - Int(colour.r), g = pixel.g - Int(colour.g), b = pixel.b - Int(colour.b)
        return r * r + g * g + b * b
    }

    /// A camera's picture of 640 by 480 (`landscape`) or 480 by 640, BGRA, a quarter of it in the colour of each corner.
    static func picture(_ corners: UprightCorners, landscape: Bool) -> CVPixelBuffer? {
        let width = landscape ? 640 : 480, height = landscape ? 480 : 640
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any]] as CFDictionary
        guard CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, attributes, &made) == kCVReturnSuccess,
              let buffer = made else {
            return nil
        }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer {
            CVPixelBufferUnlockBaseAddress(buffer, [])
        }
        guard let base = CVPixelBufferGetBaseAddress(buffer) else {
            return nil
        }
        let row = CVPixelBufferGetBytesPerRow(buffer)
        let pixels = base.assumingMemoryBound(to: UInt8.self)
        for y in 0..<height {
            for x in 0..<width {
                let top = y < height / 2, left = x < width / 2
                let name = top ? (left ? corners.topLeft : corners.topRight) : (left ? corners.bottomLeft : corners.bottomRight)
                let colour = colours[name] ?? (0, 0, 0)
                let offset = y * row + x * 4
                pixels[offset] = colour.b
                pixels[offset + 1] = colour.g
                pixels[offset + 2] = colour.r
                pixels[offset + 3] = 255
            }
        }
        return buffer
    }
}

func circleTheme() throws -> Theme {
    let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
    return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
}

func circleFirstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
    for subview in view.subviews {
        if let match = subview as? T ?? circleFirstView(type, in: subview) {
            return match
        }
    }
    return nil
}

func circleView(withIdentifier identifier: String, in root: UIView) -> UIView? {
    if root.accessibilityIdentifier == identifier {
        return root
    }
    for subview in root.subviews {
        if let found = circleView(withIdentifier: identifier, in: subview) {
            return found
        }
    }
    return nil
}

func circleTexts(in root: UIView) -> [String] {
    let own = (root as? UILabel)?.text.map { [$0] } ?? []
    return own + root.subviews.flatMap { circleTexts(in: $0) }
}
