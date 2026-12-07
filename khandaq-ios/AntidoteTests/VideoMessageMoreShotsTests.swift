// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md sections 1 and 5): what only an app with circles shows, as a person sees it,
/// in English in the light and in Arabic in the dark: the button switched to the camera, a circle playing with sound
/// grown with its ring, the live circle of a recording held and locked (the pictures of SyntheticVideoMessageSource,
/// never a camera), the preview with Send and Delete, and the words when access is denied. With
/// TEST_RUNNER_VIDEO_MESSAGE_SHOTS naming a folder, the pictures are written there; in any case each step is checked.
final class VideoMessageMoreShotsTests: XCTestCase {
    private var worlds: [CircleWorld] = []
    private var choiceBefore: Any?
    private let shots = ProcessInfo.processInfo.environment["VIDEO_MESSAGE_SHOTS"].map { URL(fileURLWithPath: $0) }
    private let looks: [(language: String, dark: Bool)] = [("en", false), ("ar", true)]

    override func setUp() {
        super.setUp()
        choiceBefore = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        VideoCirclePlayer.soundVolume = 0
        VideoCircleAutoplay.conditions = {
            VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true,
                                           soundPlays: VideoCirclePlayer.shared.withSound)
        }
        VideoMessageAccess.statuses = { (.allowed, .allowed) }
    }

    override func tearDown() {
        VideoCirclePlayer.shared.stopAll()
        worlds.forEach { $0.close() }
        worlds.removeAll()
        VideoCircleAutoplay.conditions = { VideoCircleAutoplay.Conditions.now }
        VideoMessageRecorder.makeSource = { VideoMessageCamera() }
        VideoMessageAccess.statuses = {
            let status = { (status: AVAuthorizationStatus) -> VideoMessageAccess.Status in
                status == .authorized ? .allowed : (status == .notDetermined ? .notAsked : .denied)
            }
            return (status(AVCaptureDevice.authorizationStatus(for: .video)), status(AVCaptureDevice.authorizationStatus(for: .audio)))
        }
        UserDefaults.standard.set(choiceBefore, forKey: VideoMessageButtonChoice.storageKey)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        super.tearDown()
    }

    func testACirclePlayingWithSoundGrownWithItsRing() throws {
        for look in looks {
            let world = try open(look)
            world.updateAutoplay()
            let cell = try world.cell(of: world.theirs)
            cell.circleView.onTap?()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.9))
            world.window.layoutIfNeeded()
            XCTAssertEqual(cell.picture?.size.width, 280)
            try shoot(world, "playing")
            world.close()
        }
    }

    func testTheRecordingHeldAndLockedThenItsPreview() throws {
        for look in looks {
            VideoMessageButtonChoice.recordsVideo = false
            let world = try open(look)
            let input = try XCTUnwrap(world.screen.flatMap { circleFirstView(ChatInputView.self, in: $0.view) })
            XCTAssertTrue(input.videoMessagesEnabled)
            input.voiceButtonTapped()
            XCTAssertTrue(input.recordsVideo)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
            try shoot(world, "field-camera")

            let source = SyntheticVideoMessageSource(seconds: 6, live: true)
            VideoMessageRecorder.makeSource = { source }
            let press = CirclePress(target: nil, action: nil)
            press.playedPoint = CGPoint(x: input.bounds.width - 30, y: 20)
            press.playedState = .began
            input.voiceLongPress(press)
            XCTAssertTrue(input.recordingIsVideo)
            let screenView = try XCTUnwrap(world.screen?.view)
            let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: screenView), "the live circle")
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 1.4))
            XCTAssertGreaterThan(live.progress, 0, "the ring fills")
            XCTAssertLessThanOrEqual(live.circle.bounds.width, VideoMessageRecordingView.largest)
            try shoot(world, "recording-held")

            press.playedPoint = CGPoint(x: input.bounds.width - 40, y: -90)
            press.playedState = .changed
            input.voiceLongPress(press)
            XCTAssertTrue(input.isRecordingLocked)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.8))
            try shoot(world, "recording-locked")

            try XCTUnwrap(circleView(withIdentifier: "air.chat.recording.send", in: input) as? UIButton).sendActions(for: .touchUpInside)
            XCTAssertFalse(input.isRecording)
            XCTAssertTrue(input.lastRecordingWasLocked)
            let until = Date(timeIntervalSinceNow: 20)
            while circleFirstView(VideoMessagePreviewView.self, in: screenView) == nil && Date() < until {
                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
            }
            let said = circleView(withIdentifier: "air.toast", in: screenView).map { circleTexts(in: $0) } ?? []
            let preview = try XCTUnwrap(circleFirstView(VideoMessagePreviewView.self, in: screenView),
                                        "no preview; said \(said); source stopped \(source.stopped)")
            XCTAssertNil(circleFirstView(VideoMessageRecordingView.self, in: screenView), "the live circle went")
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
            try shoot(world, "preview")
            preview.deleteButton.sendActions(for: .touchUpInside)
            XCTAssertNil(circleFirstView(VideoMessagePreviewView.self, in: screenView))
            world.close()
        }
    }

    func testTheWordsWhenAccessIsDenied() throws {
        for look in looks {
            VideoMessageButtonChoice.recordsVideo = true
            VideoMessageAccess.statuses = { (.denied, .allowed) }
            let world = try open(look)
            let input = try XCTUnwrap(world.screen.flatMap { circleFirstView(ChatInputView.self, in: $0.view) })
            let press = CirclePress(target: nil, action: nil)
            press.playedPoint = CGPoint(x: input.bounds.width - 30, y: 20)
            press.playedState = .began
            input.voiceLongPress(press)
            let navigation = try XCTUnwrap(world.window.rootViewController)
            let alert = try XCTUnwrap(navigation.presentedViewController as? UIAlertController)
            XCTAssertEqual(alert.message, String(localized: "video_message_access"))
            XCTAssertFalse(input.isRecording, "nothing records")
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.8))
            try shoot(world, "access")
            navigation.dismiss(animated: false)
            world.close()
        }
    }

    // MARK: - Helpers

    private func open(_ look: (language: String, dark: Bool)) throws -> CircleWorld {
        let world = try CircleWorld(language: look.language, extras: false, dark: look.dark)
        worlds.append(world)
        return world
    }

    private func shoot(_ world: CircleWorld, _ name: String) throws {
        guard let folder = shots else {
            return
        }
        let language = UserDefaults.standard.string(forKey: AppLanguage.storageKey) ?? "en"
        let side = world.window.overrideUserInterfaceStyle == .dark ? "dark" : "light"
        let url = folder.appendingPathComponent("\(name)-\(language)-\(side).png")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        // The alert of the system stands in a window of its own over the conversation's.
        let windows = UIApplication.shared.windows.filter { !$0.isHidden && $0.frame.size == world.window.frame.size }
        // A render of the layers (the test host draws nothing of a window by drawHierarchy); it leaves a hairline of the
        // square around a round mask, which the screen does not draw.
        let image = UIGraphicsImageRenderer(bounds: world.window.bounds, format: format).image { context in
            world.window.layer.render(in: context.cgContext)
            for window in windows where window !== world.window && window.windowLevel > world.window.windowLevel {
                window.layer.render(in: context.cgContext)
            }
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
    }

    private func waitFor<T: UIView>(_ type: T.Type, in root: UIView, timeout: TimeInterval = 30) throws -> T {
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
