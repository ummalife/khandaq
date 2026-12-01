// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (owner, 30.11.2026, task 7): an audio file and a video are scrubbed as a voice note is, by one scrub
 (MediaSeek): a point of the scale gives its time, held between the ends; a finger that drags holds the scale while the
 player ticks on; a move leaves a paused player paused; VoiceOver moves 5 seconds a swipe. Nothing here is heard: the
 sounds are silence and the players are muted.
 */
final class MediaSeekTests: XCTestCase {
    private var files: [URL] = []
    private var window: UIWindow?

    override func tearDown() {
        ChatVoiceMessagePlayer.shared.stop()
        window?.isHidden = true
        window = nil
        files.forEach { try? FileManager.default.removeItem(at: $0) }
        files = []
        super.tearDown()
    }

    func testAPointOfTheScaleGivesItsTime() {
        XCTAssertEqual(MediaSeek.fraction(atX: 75, width: 300, isRightToLeft: false), 0.25)
        XCTAssertEqual(MediaSeek.time(atFraction: 0.25, duration: 180), 45, accuracy: 0.0001)
        // Right to left the scale starts at the right edge.
        XCTAssertEqual(MediaSeek.fraction(atX: 75, width: 300, isRightToLeft: true), 0.75)
        XCTAssertEqual(MediaSeek.time(atFraction: 0.75, duration: 3600), 2700, accuracy: 0.001)
        // A scale not laid out yet, and a length not known yet, give the start.
        XCTAssertEqual(MediaSeek.fraction(atX: 10, width: 0, isRightToLeft: false), 0)
        XCTAssertEqual(MediaSeek.time(atFraction: 0.5, duration: 0), 0)
        XCTAssertEqual(MediaSeek.time(atFraction: 0.5, duration: .nan), 0)
    }

    func testThePlaceIsHeldBetweenTheStartAndTheLength() {
        XCTAssertEqual(MediaSeek.fraction(atX: -40, width: 300, isRightToLeft: false), 0)
        XCTAssertEqual(MediaSeek.fraction(atX: 340, width: 300, isRightToLeft: false), 1)
        XCTAssertEqual(MediaSeek.clamped(.nan), 0)
        XCTAssertEqual(MediaSeek.clamped(-.infinity), 0)
        XCTAssertEqual(MediaSeek.time(atFraction: 1.4, duration: 180), 180)
        XCTAssertEqual(MediaSeek.time(atFraction: -0.2, duration: 180), 0)

        let target = FakeSeekTarget(duration: 180, position: 30)
        XCTAssertEqual(MediaSeek.seek(target, toFraction: 1.4), 180)
        XCTAssertEqual(target.moves, [180])
        XCTAssertEqual(MediaSeek.seek(target, toFraction: -3), 0)
        XCTAssertEqual(target.moves, [180, 0])
        // A length not known yet moves nothing.
        let unknown = FakeSeekTarget(duration: nil, position: 0)
        XCTAssertNil(MediaSeek.seek(unknown, toFraction: 0.5))
        XCTAssertNil(MediaSeek.step(unknown, by: 1))
        XCTAssertEqual(unknown.moves, [])
    }

    func testVoiceOverMovesAPlayerFiveSecondsASwipe() {
        XCTAssertEqual(MediaSeek.voiceOverStep, 5)
        let target = FakeSeekTarget(duration: 40, position: 12)
        XCTAssertEqual(MediaSeek.step(target, by: 1) ?? -1, 17, accuracy: 0.0001)
        XCTAssertEqual(MediaSeek.step(target, by: -1) ?? -1, 12, accuracy: 0.0001)
        XCTAssertEqual(MediaSeek.step(target, by: -3) ?? -1, 0, accuracy: 0.0001, "past the start")
        target.position = 38
        XCTAssertEqual(MediaSeek.step(target, by: 1) ?? -1, 40, accuracy: 0.0001, "past the end")
        // A step never stops a hair short of its 5 seconds, which VoiceOver would say a second early.
        target.position = 2
        XCTAssertGreaterThanOrEqual(MediaSeek.step(target, by: 1) ?? -1, 7)
    }

    /// The ticks of the player do not move a scale a finger drags; the player moves where the finger lets go, and not at
    /// all when the system takes the drag away.
    func testTheTicksOfThePlayerDoNotMoveAScaleAFingerDrags() {
        var scrub = MediaScrub()
        XCTAssertFalse(scrub.isDragging)
        XCTAssertEqual(scrub.shown(playerShare: 0.3), 0.3)
        XCTAssertFalse(scrub.move(to: 0.5), "a scale moved with no finger on it")

        scrub.begin(at: 0.6)
        XCTAssertTrue(scrub.isDragging)
        XCTAssertEqual(scrub.shown(playerShare: 0.31), 0.6, "a tick of the player moved the scale under the finger")
        XCTAssertTrue(scrub.move(to: 1.7))
        XCTAssertEqual(scrub.shown(playerShare: 0.32), 1, "the finger took the scale past its end")
        XCTAssertEqual(scrub.end(seeking: true), 1)
        XCTAssertFalse(scrub.isDragging)
        XCTAssertEqual(scrub.shown(playerShare: 0.33), 0.33)

        scrub.begin(at: 0.2)
        XCTAssertNil(scrub.end(seeking: false), "a drag the system took away moved the player")
        XCTAssertNil(scrub.end(seeking: true), "a finger let go twice")
    }

    /// A file moved before it ever played starts there when it plays, also near the end of a short file; at its very
    /// end it starts over.
    func testAFileMovedBeforeItPlaysStartsThere() {
        XCTAssertTrue(MediaSeek.resumes(from: 1.5, duration: 2), "a file of 2 seconds moved to 1.5 starts over")
        XCTAssertTrue(MediaSeek.resumes(from: 170, duration: 180))
        XCTAssertFalse(MediaSeek.resumes(from: 179.5, duration: 180), "a file at its end plays nothing")
        XCTAssertFalse(MediaSeek.resumes(from: 1.95, duration: 2))
        XCTAssertFalse(MediaSeek.resumes(from: 0, duration: 2))
        XCTAssertFalse(MediaSeek.resumes(from: 3, duration: 0))
    }

    func testTimesAreWrittenAsTheLengthsOfVoiceNotesArePastAnHourToo() {
        XCTAssertEqual(MediaSeek.timeText(42.9), "0:42")
        XCTAssertEqual(MediaSeek.timeText(195), "3:15")
        XCTAssertEqual(MediaSeek.timeText(3599), "59:59")
        XCTAssertEqual(MediaSeek.timeText(3600), "1:00:00")
        XCTAssertEqual(MediaSeek.timeText(3723), "1:02:03")
        XCTAssertEqual(MediaSeek.timeText(.nan), "0:00")
        XCTAssertEqual(MediaSeek.unknownTimeText, "--:--")
    }

    /// An audio file moves from its scale as a voice note does: before it ever played (it starts there), paused (it
    /// stays paused there) and playing (it plays on from there), through its entry as the conversation wires it.
    func testAnAudioFileEntryMovesBeforeItPlaysPausedAndPlaying() throws {
        let song = try silentAudio(seconds: 60, name: "Song.m4a")
        let (cell, _) = try audioEntry(path: song.path, id: "song")
        let player = ChatVoiceMessagePlayer.shared
        let wave = cell.voiceMessageView.scrubArea

        // Before it ever played: the place is kept, shown, and played from.
        cell.voiceMessageView.jump(to: 0.5)
        var state = try XCTUnwrap(player.state(for: "song"), "the place moved to before playing is not kept")
        XCTAssertFalse(state.isPlaying, "a move started the file")
        XCTAssertEqual(state.currentTime, 30, accuracy: 0.05)
        XCTAssertEqual(MediaTestKnob.center(of: wave), wave.bounds.width / 2, accuracy: 1)
        cell.voicePlayTogglePressed()
        state = try XCTUnwrap(player.state(for: "song"))
        XCTAssertTrue(state.isPlaying)
        XCTAssertEqual(state.currentTime, 30, accuracy: 0.3, "the file did not start where it was moved to")

        // Paused: a move leaves it paused at the new place, through the ticks that follow.
        cell.voicePlayTogglePressed()
        XCTAssertFalse(try XCTUnwrap(player.state(for: "song")).isPlaying)
        cell.voiceMessageView.jump(to: 0.25)
        run(for: 0.3)
        state = try XCTUnwrap(player.state(for: "song"))
        XCTAssertFalse(state.isPlaying, "a move on a paused file played it")
        XCTAssertEqual(state.currentTime, 15, accuracy: 0.05)

        // Playing: it plays on from the new place.
        cell.voicePlayTogglePressed()
        cell.voiceMessageView.jump(to: 0.75)
        state = try XCTUnwrap(player.state(for: "song"))
        XCTAssertTrue(state.isPlaying, "a move stopped the playing file")
        XCTAssertEqual(state.currentTime, 45, accuracy: 0.3)
        run(for: 0.4)
        XCTAssertGreaterThan(try XCTUnwrap(player.state(for: "song")).currentTime, 45, "the file does not play on from there")
    }

    /// While a finger drags the scale of a playing audio file, the ticks of the player move neither the knob nor the time
    /// under the finger; the file moves there when the finger lets go.
    func testTheTicksOfAPlayingAudioFileDoNotUndoADrag() throws {
        let song = try silentAudio(seconds: 60, name: "Talk.m4a")
        let (cell, _) = try audioEntry(path: song.path, id: "talk")
        let note = cell.voiceMessageView!
        let wave = note.scrubArea
        cell.voicePlayTogglePressed()
        XCTAssertTrue(try XCTUnwrap(ChatVoiceMessagePlayer.shared.state(for: "talk")).isPlaying)

        note.beginScrub(at: 0.8)
        run(for: 0.5)
        XCTAssertEqual(MediaTestKnob.center(of: wave), wave.bounds.width * 0.8, accuracy: 1, "a tick moved the knob under the finger")
        XCTAssertTrue(MediaTestKnob.labels(of: note).contains("0:48"), "a tick changed the time under the finger")
        XCTAssertLessThan(try XCTUnwrap(ChatVoiceMessagePlayer.shared.state(for: "talk")).currentTime, 5, "the file moved before the finger let go")

        note.endScrub(seeking: true)
        let state = try XCTUnwrap(ChatVoiceMessagePlayer.shared.state(for: "talk"))
        XCTAssertTrue(state.isPlaying)
        XCTAssertEqual(state.currentTime, 48, accuracy: 0.3, "the file did not move where the finger let go")
    }

    /// For VoiceOver the scale of an audio file is the knob of a voice note: adjustable, "0:15 of 1:00", 5 seconds a swipe.
    func testVoiceOverMovesAnAudioFileFiveSecondsASwipe() throws {
        let song = try silentAudio(seconds: 60, name: "Lecture.m4a")
        let (cell, _) = try audioEntry(path: song.path, id: "lecture")
        let wave = cell.voiceMessageView.scrubArea
        cell.voiceMessageView.jump(to: 0.25)
        cell.refreshVoicePlaybackState(theme: try MediaTestKnob.theme())
        XCTAssertTrue(wave.isAccessibilityElement)
        XCTAssertNotEqual(wave.accessibilityTraits & UIAccessibilityTraitAdjustable, 0)
        XCTAssertEqual(wave.accessibilityValue, String(localized: "air_voice_position_format", "0:15", "1:00"))

        wave.accessibilityIncrement()
        XCTAssertEqual(try XCTUnwrap(ChatVoiceMessagePlayer.shared.state(for: "lecture")).currentTime, 20, accuracy: 0.05)
        wave.accessibilityDecrement()
        wave.accessibilityDecrement()
        XCTAssertEqual(try XCTUnwrap(ChatVoiceMessagePlayer.shared.state(for: "lecture")).currentTime, 10, accuracy: 0.05)
    }

    /// A length not known yet is "--:--", not "0:00"; once known it is the length, an hour as 1:00:00.
    func testALengthNotKnownIsDashes() throws {
        let note = ChatVoiceMessageView(frame: CGRect(x: 0, y: 0, width: 320, height: KQSize.targetIos))
        note.layoutIfNeeded()
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 0, enabled: true)
        XCTAssertEqual(MediaTestKnob.labels(of: note).first, MediaSeek.unknownTimeText)
        XCTAssertEqual(note.spokenText, MediaSeek.unknownTimeText)
        // A note not here yet keeps saying its size.
        note.unknownLengthText = "48 KB"
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 0, enabled: false)
        XCTAssertEqual(MediaTestKnob.labels(of: note).first, "48 KB")
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 3600, enabled: true)
        XCTAssertEqual(MediaTestKnob.labels(of: note).first, "1:00:00")
    }

    /// A video moved while it waits paused stays paused there; one moved while it plays plays on from there. VoiceOver
    /// moves it 5 seconds a swipe from the scale of the player.
    func testAVideoMovesAndStaysPausedOrPlaying() throws {
        let clip = try silentVideo(seconds: 20)
        let player = AVPlayer(url: clip)
        player.volume = 0
        defer {
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        run(until: 5) { player.currentItem?.status == .readyToPlay }
        XCTAssertEqual(player.mediaDuration ?? 0, 20, accuracy: 0.05)

        XCTAssertEqual(MediaSeek.seek(player, toFraction: 0.5) ?? -1, 10, accuracy: 0.001)
        run(until: 2) { abs(player.currentTime().seconds - 10) < 0.01 }
        XCTAssertEqual(player.currentTime().seconds, 10, accuracy: 0.01)
        XCTAssertEqual(player.rate, 0, "a move played the paused video")

        MediaSeek.step(player, by: 1)
        run(until: 2) { abs(player.currentTime().seconds - 15) < 0.01 }
        XCTAssertEqual(player.currentTime().seconds, 15, accuracy: 0.01)
        XCTAssertEqual(player.rate, 0)

        // From 0:15 back to 0:05: the move is done once the time is under 0:15 again, and it plays on from there.
        player.play()
        MediaSeek.seek(player, toFraction: 0.25)
        run(until: 5) { (5...8).contains(player.currentTime().seconds) }
        XCTAssertGreaterThan(player.rate, 0, "a move stopped the playing video")
        XCTAssertEqual(player.currentTime().seconds, 6, accuracy: 1)
    }

    /// The video in the gallery: VoiceOver has the scale of the video as an adjustable element of its own, "0:10 of 0:20",
    /// 5 seconds a swipe; it takes no touch, which stays the system's.
    func testVoiceOverMovesTheVideoOfTheGalleryFiveSecondsASwipe() throws {
        let clip = try silentVideo(seconds: 20)
        let host = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = host
        window.isHidden = false
        self.window = window
        let inline = try XCTUnwrap(InlineVideoPlayer(url: clip))
        let player = try XCTUnwrap(inline.controller.player)
        player.volume = 0
        inline.attach(to: host, in: host.view, playing: false)
        defer {
            inline.detach()
        }
        run(until: 5) { player.currentItem?.status == .readyToPlay }
        let element = try XCTUnwrap(inline.positionElement.superview === host.view ? inline.positionElement : nil,
                                    "the scale of the video is not on the screen of the player")
        XCTAssertTrue(element.isAccessibilityElement)
        XCTAssertFalse(element.isUserInteractionEnabled, "the scale of VoiceOver takes the touches of the player")
        XCTAssertNotEqual(element.accessibilityTraits & UIAccessibilityTraitAdjustable, 0)
        XCTAssertEqual(element.accessibilityLabel, String(localized: "air_voice_position"))
        XCTAssertEqual(element.accessibilityValue, String(localized: "air_voice_position_format", "0:00", "0:20"))

        element.accessibilityIncrement()
        element.accessibilityIncrement()
        run(until: 2) { abs(player.currentTime().seconds - 10) < 0.01 }
        XCTAssertEqual(player.currentTime().seconds, 10, accuracy: 0.01)
        XCTAssertEqual(player.rate, 0, "VoiceOver played the waiting video")
        XCTAssertEqual(element.accessibilityValue, String(localized: "air_voice_position_format", "0:10", "0:20"))
        element.accessibilityDecrement()
        run(until: 2) { abs(player.currentTime().seconds - 5) < 0.01 }
        XCTAssertEqual(player.currentTime().seconds, 5, accuracy: 0.01)
    }
}

/**
 KHANDAQ (owner, 30.11.2026, task 7): the speeds of voice notes and audio files go 1x, 1.25x, 1.5x, 2x and back to 1x.
 Each kind keeps its own speed for the app, as the voice notes kept theirs; a new speed takes the file where it is,
 and the voice keeps its pitch. The video of the gallery offers 1.25x among the speeds of the system.
 */
final class MediaSpeedTests: XCTestCase {
    private let voiceKey = "user-info/voice-playback-speed"
    private let audioKey = "user-info/audio-file-playback-speed"
    private var saved: [String: Any?] = [:]
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var files: [URL] = []

    override func setUp() {
        super.setUp()
        for key in [voiceKey, audioKey] {
            saved[key] = UserDefaults.standard.object(forKey: key)
            UserDefaults.standard.removeObject(forKey: key)
        }
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        ChatVoiceMessagePlayer.shared.stop()
        files.forEach { try? FileManager.default.removeItem(at: $0) }
        files = []
        for (key, value) in saved {
            UserDefaults.standard.set(value, forKey: key)
        }
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheSpeedsGoOneOneAndAQuarterOneAndAHalfTwoAndBack() {
        XCTAssertEqual(VoicePlaybackSpeed.steps, [1, 1.25, 1.5, 2])
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1), 1.25)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1.25), 1.5)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1.5), 2)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 2), 1)
        XCTAssertEqual(VoicePlaybackSpeed.valid(1.25), 1.25)
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1.25, locale: Locale(identifier: "en_US")), "1.25x")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1.25, locale: Locale(identifier: "ru_RU")), "1,25x",
                       "1.25x is not written as the other speeds are in Russian")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1.5, locale: Locale(identifier: "en_US")), "1.5x")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 2, locale: Locale(identifier: "en_US")), "2x")
    }

    /// An audio file has a speed of its own, kept for the app as the speed of the voice notes is: a tap on the speed of a
    /// playing audio file changes it, not the voice notes', and the next audio file starts at it.
    func testAnAudioFileHasASpeedOfItsOwnKeptForTheApp() throws {
        let player = ChatVoiceMessagePlayer.shared
        let song = try silentAudio(seconds: 8, name: "Song.m4a")
        XCTAssertTrue(player.togglePlayback(messageId: "song", filePath: song.path, atOwnSpeed: true))
        XCTAssertEqual(player.activeRate, 1)
        XCTAssertEqual(player.speedShown(for: "song"), 1, "an audio file shows no speed")

        player.cycleSpeed()
        XCTAssertEqual(player.activeRate, 1.25, "the playing audio file did not take 1.25x")
        XCTAssertEqual(player.speedShown(for: "song"), 1.25)
        XCTAssertEqual(UserDefaultsManager().audioFilePlaybackSpeed, 1.25, "the speed of audio files is not kept")
        XCTAssertEqual(player.speed, 1, "the speed of an audio file changed the voice notes'")

        let note = try silentAudio(seconds: 4, name: VoiceMessageHelper.makeOutgoingFileName())
        XCTAssertTrue(player.togglePlayback(messageId: "note", filePath: note.path))
        XCTAssertEqual(player.activeRate, 1, "a voice note took the speed of the audio files")
        player.cycleSpeed()
        XCTAssertEqual(player.speed, 1.25)
        XCTAssertEqual(UserDefaultsManager().audioFilePlaybackSpeed, 1.25)

        let other = try silentAudio(seconds: 4, name: "Other.m4a")
        XCTAssertTrue(player.togglePlayback(messageId: "other", filePath: other.path, atOwnSpeed: true))
        XCTAssertEqual(player.activeRate, 1.25, "the next audio file did not start at the kept speed")
    }

    /// A new speed takes the file where it is, playing or paused: no jump, no start over.
    func testANewSpeedTakesTheFileWhereItIs() throws {
        let player = ChatVoiceMessagePlayer.shared
        let song = try silentAudio(seconds: 60, name: "Speech.m4a")
        XCTAssertTrue(player.togglePlayback(messageId: "speech", filePath: song.path, atOwnSpeed: true))
        player.seek(messageId: "speech", filePath: song.path, fraction: 0.5)
        run(for: 0.2)
        for _ in 0..<4 {
            let before = try XCTUnwrap(player.state(for: "speech")).currentTime
            player.cycleSpeed()
            let after = try XCTUnwrap(player.state(for: "speech")).currentTime
            XCTAssertEqual(after, before, accuracy: 0.1, "the speed \(player.activeRate ?? -1) moved the file")
            XCTAssertGreaterThan(after, 29, "a new speed started the file over")
        }

        player.togglePlayback(messageId: "speech", filePath: song.path, atOwnSpeed: true)
        let paused = try XCTUnwrap(player.state(for: "speech"))
        XCTAssertFalse(paused.isPlaying)
        player.cycleSpeed()
        let afterPaused = try XCTUnwrap(player.state(for: "speech"))
        XCTAssertFalse(afterPaused.isPlaying, "a new speed played the paused file")
        XCTAssertEqual(afterPaused.currentTime, paused.currentTime, accuracy: 0.001)
    }

    /// The voice keeps its pitch at every speed: AVAudioPlayer stretches time only with enableRate, which it takes before
    /// it is prepared; a video's item stretches time with an algorithm that keeps the pitch.
    func testThePitchIsKept() throws {
        let player = ChatVoiceMessagePlayer.shared
        let note = try silentAudio(seconds: 4, name: VoiceMessageHelper.makeOutgoingFileName())
        XCTAssertTrue(player.togglePlayback(messageId: "note", filePath: note.path))
        XCTAssertEqual(player.activeKeepsPitch, true)
        player.cycleSpeed()
        XCTAssertEqual(player.activeKeepsPitch, true)

        XCTAssertEqual(VoicePlaybackSpeed.pitchAlgorithm, AVAudioTimePitchAlgorithm.timeDomain)
        let clip = try silentVideo(seconds: 2)
        let inline = try XCTUnwrap(InlineVideoPlayer(url: clip))
        XCTAssertEqual(inline.controller.player?.currentItem?.audioTimePitchAlgorithm, AVAudioTimePitchAlgorithm.timeDomain)
    }

    /// The player of the system offers its speeds over a video; 1.25x is among them, and the speeds of the system keep
    /// their places.
    func testTheVideoOffersOneAndAQuarter() throws {
        guard #available(iOS 16.0, *) else {
            throw XCTSkip("the player of the system offers speeds from iOS 16 on")
        }
        let clip = try silentVideo(seconds: 2)
        let inline = try XCTUnwrap(InlineVideoPlayer(url: clip))
        let rates = inline.controller.speeds.map { $0.rate }
        XCTAssertTrue(rates.contains(1.25), "no 1.25x for a video: \(rates)")
        XCTAssertTrue(rates.contains(1))
        let systemRates = AVPlaybackSpeed.systemDefaultSpeeds.map { $0.rate }
        XCTAssertEqual(rates.filter { systemRates.contains($0) }, systemRates, "the speeds of the system moved or went")

        // Speeds without 1.25x get it in their own order: fastest first as the system lists them, or slowest first.
        func speeds(_ rates: [Float]) -> [AVPlaybackSpeed] {
            rates.map { AVPlaybackSpeed(rate: $0, localizedName: "\($0)x") }
        }
        XCTAssertEqual(VoicePlaybackSpeed.videoSpeeds(from: speeds([2, 1.5, 1, 0.5])).map { $0.rate }, [2, 1.5, 1.25, 1, 0.5],
                       "1.25x is not added where the system has none")
        XCTAssertEqual(VoicePlaybackSpeed.videoSpeeds(from: speeds([1])).map { $0.rate }, [1, 1.25])
        XCTAssertEqual(VoicePlaybackSpeed.videoSpeeds(from: speeds([0.5, 1, 2])).map { $0.rate }, [0.5, 1, 1.25, 2])
        let added = VoicePlaybackSpeed.videoSpeeds(from: speeds([2, 1]))
        XCTAssertEqual(added.first { $0.rate == 1.25 }?.localizedName, VoicePlaybackSpeed.text(for: 1.25))
    }
}

/**
 KHANDAQ (owner, 30.11.2026, task 7): the files of the matrix of the task (scratchpad of the agent, made with ffmpeg):
 AAC in M4A, MP3 (and MP3 of a variable bitrate, with and without its table of contents), Opus in Ogg and WAV of
 2 seconds, 3 minutes and an hour, the voice notes as the phones and the desktop write them, and a file cut in half as
 one still on its way. Without KQ_MEDIA_DIR the matrix is skipped.
 */
final class MediaFormatMatrixTests: XCTestCase {
    private let audioSpeedKey = "user-info/audio-file-playback-speed"
    private var savedAudioSpeed: Any?
    private var directory: String?

    override func setUpWithError() throws {
        try super.setUpWithError()
        savedAudioSpeed = UserDefaults.standard.object(forKey: audioSpeedKey)
        directory = ProcessInfo.processInfo.environment["KQ_MEDIA_DIR"].flatMap { $0.isEmpty ? nil : $0 }
        try XCTSkipIf(directory == nil, "KQ_MEDIA_DIR does not name the files of the matrix")
    }

    override func tearDown() {
        ChatVoiceMessagePlayer.shared.stop()
        UserDefaults.standard.set(savedAudioSpeed, forKey: audioSpeedKey)
        super.tearDown()
    }

    private func path(_ name: String) throws -> String {
        return try XCTUnwrap(directory) + "/" + name
    }

    /// Every format the entry plays, at every length: moved before it plays it starts there, moved paused it stays
    /// paused there, moved playing it plays on from there, and a new speed takes it where it is.
    func testEveryFormatTheEntryPlaysMoves() throws {
        let player = ChatVoiceMessagePlayer.shared
        let lengths: [String: TimeInterval] = ["2": 2, "180": 180, "3600": 3600]
        for format in ["m4a", "mp3", "wav"] {
            for (suffix, length) in lengths {
                let name = "a-\(suffix).\(format)"
                let path = try self.path(name)
                XCTAssertTrue(VoiceMessageHelper.isInlineAudioFile(fileName: name, filePath: path))
                XCTAssertEqual(VoiceMessageHelper.audioDuration(at: path), length, accuracy: max(0.1, length * 0.002), name)

                // Moved before it plays, it starts there.
                player.seek(messageId: name, filePath: path, fraction: 0.6)
                XCTAssertTrue(player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true), name)
                XCTAssertEqual(try XCTUnwrap(player.state(for: name)).currentTime, length * 0.6, accuracy: max(0.3, length * 0.002), name)
                // Paused, moved, paused.
                player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true)
                player.seek(messageId: name, filePath: path, fraction: 0.25)
                var state = try XCTUnwrap(player.state(for: name))
                XCTAssertFalse(state.isPlaying, name)
                XCTAssertEqual(state.currentTime, length * 0.25, accuracy: max(0.05, length * 0.002), name)
                // Playing, moved near the end: it plays on from there, and a new speed does not move it.
                player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true)
                player.seek(messageId: name, filePath: path, fraction: 0.9)
                state = try XCTUnwrap(player.state(for: name))
                XCTAssertTrue(state.isPlaying, name)
                XCTAssertEqual(state.currentTime, length * 0.9, accuracy: max(0.3, length * 0.002), name)
                player.cycleSpeed()
                XCTAssertEqual(try XCTUnwrap(player.state(for: name)).currentTime, state.currentTime, accuracy: 0.3, "\(name): the speed moved it")
                player.stop()
            }
        }
    }

    /// A file moved to its very end while it plays ends there, as when it plays to it: it waits at its start. An MP3 or
    /// a WAV started over and played on.
    func testAFileMovedToItsEndWhileItPlaysEnds() throws {
        let player = ChatVoiceMessagePlayer.shared
        for name in ["a-2.m4a", "a-2.mp3", "a-2.wav", "a-180.mp3", "a-vbr-180.mp3", "a-vbr-noxing-180.mp3"] {
            let path = try self.path(name)
            XCTAssertTrue(player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true), name)
            player.seek(messageId: name, filePath: path, fraction: 1)
            run(for: 0.6)
            let state = try XCTUnwrap(player.state(for: name))
            XCTAssertFalse(state.isPlaying, "\(name) plays on after it was moved to its end")
            XCTAssertEqual(state.currentTime, 0, accuracy: 0.001, name)
            player.stop()
        }
    }

    /// An MP3 of a variable bitrate, with its table of contents or without it, moves to the share of its length the
    /// player reads, before it plays, paused and playing.
    func testAnMp3OfAVariableBitrateMoves() throws {
        let player = ChatVoiceMessagePlayer.shared
        for name in ["a-vbr-180.mp3", "a-vbr-3600.mp3", "a-vbr-noxing-180.mp3"] {
            let path = try self.path(name)
            player.seek(messageId: name, filePath: path, fraction: 0.5)
            XCTAssertTrue(player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true), name)
            let length = try XCTUnwrap(player.state(for: name)).duration
            print("MEDIA \(name) length read by the player: \(length)")
            XCTAssertGreaterThan(length, 0, name)
            XCTAssertEqual(try XCTUnwrap(player.state(for: name)).currentTime, length * 0.5, accuracy: max(0.3, length * 0.002), name)
            player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true)
            player.seek(messageId: name, filePath: path, fraction: 0.2)
            var state = try XCTUnwrap(player.state(for: name))
            XCTAssertFalse(state.isPlaying, name)
            XCTAssertEqual(state.currentTime, length * 0.2, accuracy: max(0.05, length * 0.002), name)
            player.togglePlayback(messageId: name, filePath: path, atOwnSpeed: true)
            player.seek(messageId: name, filePath: path, fraction: 0.8)
            run(for: 0.3)
            state = try XCTUnwrap(player.state(for: name))
            XCTAssertTrue(state.isPlaying, name)
            XCTAssertEqual(state.currentTime, length * 0.8 + 0.3, accuracy: max(0.6, length * 0.002), name)
            player.stop()
        }
    }

    /// Ogg is not read by the player of the app: it stays a file that opens in QuickLook, as it was (tester 8263).
    func testOggOpensElsewhere() throws {
        for suffix in ["2", "180", "3600"] {
            let name = "a-\(suffix).ogg"
            XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: name, filePath: nil), name)
        }
    }

    /// The voice notes of Android and the desktop (44.1 kHz, 64 kbit/s) and of iOS (48 kHz) play and move, and keep
    /// their pitch at another speed.
    func testTheVoiceNotesOfEveryClientMove() throws {
        let player = ChatVoiceMessagePlayer.shared
        for name in ["voice_a1b2c3d4.file.m4a", "voice_e5f6a7b8.file.m4a"] {
            let path = try self.path(name)
            XCTAssertTrue(VoiceMessageHelper.isVoiceMessage(fileName: name, filePath: path))
            XCTAssertTrue(player.togglePlayback(messageId: name, filePath: path), name)
            XCTAssertEqual(try XCTUnwrap(player.state(for: name)).duration, 40, accuracy: 0.1, name)
            player.seek(messageId: name, filePath: path, fraction: 0.5)
            XCTAssertEqual(try XCTUnwrap(player.state(for: name)).currentTime, 20, accuracy: 0.3, name)
            XCTAssertEqual(player.activeKeepsPitch, true, name)
            player.stop()
        }
    }

    /// A file still on its way is not played: the entry plays only a file that is all here (fileType .ready), so its
    /// scale never reaches past what came. The first half of a file, read as it is, is not played past its bytes either:
    /// it is refused, or it plays and is held within what it has.
    func testAFileCutInHalfIsNotPlayedPastWhatCame() throws {
        let player = ChatVoiceMessagePlayer.shared
        for name in ["part-a-180.m4a", "part-a-180.mp3", "part-a-180.wav"] {
            let path = try self.path(name)
            let id = "part-" + name
            guard player.togglePlayback(messageId: id, filePath: path, atOwnSpeed: true) else {
                print("MEDIA \(name): refused")
                XCTAssertNil(player.activeMessageId, "\(name): a refused file left a player")
                continue
            }
            let duration = try XCTUnwrap(player.state(for: id)).duration
            print("MEDIA \(name): plays, length read \(duration)")
            player.seek(messageId: id, filePath: path, fraction: 0.99)
            let state = try XCTUnwrap(player.state(for: id))
            XCTAssertLessThanOrEqual(state.currentTime, duration + 0.001, "\(name): moved past its length")
            player.stop()
        }
    }
}

// MARK: - Helpers

/// A player of a known length that remembers where it was moved.
private final class FakeSeekTarget: MediaSeekTarget {
    let duration: TimeInterval?
    var position: TimeInterval
    private(set) var moves: [TimeInterval] = []

    init(duration: TimeInterval?, position: TimeInterval) {
        self.duration = duration
        self.position = position
    }

    var mediaDuration: TimeInterval? {
        return duration
    }

    var mediaPosition: TimeInterval {
        return position
    }

    func moveMedia(to time: TimeInterval) {
        moves.append(time)
        position = time
    }
}

private enum MediaTestKnob {
    static func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// Where the knob stands across the wave: the one view on it.
    static func center(of wave: UIView) -> CGFloat {
        return wave.subviews.first?.center.x ?? -1
    }

    /// The words beside the wave: the length, or the time under a finger.
    static func labels(of note: ChatVoiceMessageView) -> [String] {
        let stack = note.subviews.compactMap { $0 as? UIStackView }.first
        return (stack?.arrangedSubviews ?? []).compactMap { ($0 as? UILabel)?.text }
    }
}

private extension XCTestCase {
    /// A silent sound of `seconds` the players read: AAC in M4A, or plain PCM for another extension.
    func silentAudio(seconds: Double, name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("media-seek-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let url = directory.appendingPathComponent(name)
        let rate = 16_000.0
        let format = try XCTUnwrap(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: 1, interleaved: false))
        let settings: [String: Any] = url.pathExtension.lowercased() == "m4a"
            ? [AVFormatIDKey: Int(kAudioFormatMPEG4AAC), AVSampleRateKey: rate, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 24_000]
            : format.settings
        let file = try AVAudioFile(forWriting: url, settings: settings, commonFormat: .pcmFormatFloat32, interleaved: false)
        let chunk = AVAudioFrameCount(rate)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: chunk))
        buffer.frameLength = chunk
        try XCTUnwrap(buffer.floatChannelData)[0].initialize(repeating: 0, count: Int(chunk))
        for _ in 0..<Int(seconds.rounded(.up)) {
            try file.write(from: buffer)
        }
        return url
    }

    /// An H.264 video of `seconds`, ten frames a second, with no sound.
    func silentVideo(seconds: Int) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("media-seek-\(UUID().uuidString).mp4")
        addTeardownBlock {
            try? FileManager.default.removeItem(at: url)
        }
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
        XCTAssertTrue(writer.startWriting(), "the writer did not start: \(String(describing: writer.error))")
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * Int(fps)) {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.005)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            if let base = CVPixelBufferGetBaseAddress(pixels) {
                memset(base, Int32(frame * 8 % 256), CVPixelBufferGetDataSize(pixels))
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
        wait(for: [written], timeout: 30)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url
    }

    /// An audio file that is here, as a conversation fills its entry and wires its handles to the player.
    func audioEntry(path: String, id: String) throws -> (ChatIncomingFileCell, ChatIncomingFileCellModel) {
        let model = ChatIncomingFileCellModel()
        model.state = .done
        model.fileName = (path as NSString).lastPathComponent
        model.fileSize = "64 KB"
        model.isAudioFile = true
        model.voiceMessageId = id
        model.voiceDuration = VoiceMessageHelper.cachedAudioDuration(at: path)
        model.voicePlayToggleHandle = {
            ChatVoiceMessagePlayer.shared.togglePlayback(messageId: id, filePath: path, atOwnSpeed: true)
        }
        model.voiceSeekHandle = { fraction in
            ChatVoiceMessagePlayer.shared.seek(messageId: id, filePath: path, fraction: fraction)
        }
        let cell = ChatIncomingFileCell(style: .default, reuseIdentifier: nil)
        let theme = try MediaTestKnob.theme()
        cell.setupWithTheme(theme, model: model)
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: 140)
        cell.layoutIfNeeded()
        // The conversation passes every change of the player on to the entry (refreshVisibleVoiceCells).
        let observer = NotificationCenter.default.addObserver(forName: .chatVoiceMessagePlayerStateDidChange, object: nil, queue: nil) { [weak cell] note in
            guard let state = note.userInfo?["state"] as? ChatVoiceMessagePlayerState, state.messageId == id else {
                return
            }
            cell?.refreshVoicePlaybackState(theme: theme)
        }
        addTeardownBlock {
            NotificationCenter.default.removeObserver(observer)
        }
        return (cell, model)
    }

    /// Lets the main loop run for `seconds`.
    func run(for seconds: TimeInterval) {
        let deadline = Date().addingTimeInterval(seconds)
        while Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// Lets the main loop run until `done` holds, for `seconds` at most.
    func run(until seconds: TimeInterval, _ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}
