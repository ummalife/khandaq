// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 1): in the preview after Stop a tap on the circle pauses it where it
/// stands and the next plays it on; off the screen and back, a circle a tap paused stays paused (one that plays plays on,
/// VideoMessageRecordingTests.testThePreviewIsSilentOffTheScreenAndPlaysOnBackOnIt). To VoiceOver the circle is a button
/// that says what it does, in the words of a circle in the log, and its double tap is the tap. KHANDAQ (APP-13 i25):
/// what it says and what its tap does go by what the player does, whoever paused it.
final class VideoMessagePreviewTapTests: XCTestCase {
    private var directory: URL!
    private var window: UIWindow?
    private var volume: Float = 1

    override func setUp() {
        super.setUp()
        volume = VideoCirclePlayer.soundVolume
        VideoCirclePlayer.soundVolume = 0
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("circle-preview-" + UUID().uuidString, isDirectory: true)
        XCTAssertNoThrow(try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                                 attributes: nil))
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        try? FileManager.default.removeItem(at: directory)
        VideoCirclePlayer.soundVolume = volume
        super.tearDown()
    }

    /// A preview of a circle of 1.5 s on a window, playing.
    private func playing() throws -> VideoMessagePreviewView {
        let sky = try ChatFileMediaLoaderTests.evenSky()
        let path = try CircleTestVideo.write(frames: 15, named: "circle_1a2b3c4d.mp4", in: directory) { _ in sky }
        let host = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 700))
        let preview = VideoMessagePreviewView(path: path)
        preview.frame = host.bounds
        host.addSubview(preview)
        host.isHidden = false
        window = host
        preview.play()
        preview.layoutIfNeeded()
        return preview
    }

    func testATapOnTheCirclePausesItAndTheNextPlaysItOn() throws {
        let preview = try playing()
        let taps = (preview.circle.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }
        XCTAssertEqual(taps.count, 1, "the circle has no tap")
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0, "it plays")

        preview.circleTapped()
        XCTAssertEqual(preview.player?.rate, 0, "a tap pauses it")
        XCTAssertTrue(preview.pausedByTap)
        XCTAssertNotNil(preview.player, "paused, not stopped")
        XCTAssertFalse(preview.sendButton.isHidden || preview.deleteButton.isHidden, "Send and Delete stay")

        preview.circleTapped()
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0, "the next plays it on")
        XCTAssertFalse(preview.pausedByTap)
    }

    func testACirclePausedByATapStaysPausedOffTheScreenAndBack() throws {
        let preview = try playing()
        let host = try XCTUnwrap(preview.superview)
        preview.circleTapped()
        preview.removeFromSuperview()
        host.addSubview(preview)
        XCTAssertEqual(preview.player?.rate, 0, "back on the screen it played again by itself")
        preview.circleTapped()
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0)
    }

    func testToVoiceOverTheCircleIsAButtonThatSaysWhatItDoes() throws {
        let preview = try playing()
        let circle = preview.circle
        XCTAssertTrue(circle.isAccessibilityElement)
        XCTAssertNotEqual(circle.accessibilityTraits & UIAccessibilityTraitButton, 0)
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_voice_pause"))

        XCTAssertTrue(circle.accessibilityActivate(), "its double tap does nothing")
        XCTAssertEqual(preview.player?.rate, 0)
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_media_play_video"))

        XCTAssertTrue(circle.accessibilityActivate())
        XCTAssertGreaterThan(preview.player?.rate ?? 0, 0)
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_voice_pause"))

        // Sent or deleted, nothing plays: the circle offers Play, which does nothing.
        preview.stop()
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_media_play_video"))
        preview.circleTapped()
        XCTAssertNil(preview.player)
    }

    /// KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): a player paused from outside, as iOS pauses a video seen on the
    /// screen as the app goes to the background, makes the circle say Play the video, where it said Pause still, and
    /// the first tap plays it on, where it paused it once more; nothing plays it on by itself.
    func testAPlayerPausedFromOutsideSaysPlayAndTheFirstTapPlaysItOn() throws {
        let preview = try playing()
        let circle = preview.circle
        let player = try XCTUnwrap(preview.player)
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_voice_pause"))

        player.pause()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(player.rate, 0, "the player played on by itself")
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_media_play_video"),
                       "paused from outside, the circle says Pause still")

        XCTAssertTrue(circle.accessibilityActivate())
        XCTAssertGreaterThan(player.rate, 0, "the first tap did not play a player paused from outside")
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_voice_pause"))
        XCTAssertFalse(preview.pausedByTap)

        XCTAssertTrue(circle.accessibilityActivate())
        XCTAssertEqual(player.rate, 0, "the next tap did not pause it")
        XCTAssertEqual(circle.accessibilityLabel, String(localized: "air_media_play_video"))
        XCTAssertTrue(preview.pausedByTap)
    }
}
