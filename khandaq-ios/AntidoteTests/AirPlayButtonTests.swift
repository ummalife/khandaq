// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 KHANDAQ (0.2.56, owner request): a voice note plays from a round play button, as in Telegram and as
 AirPlayButton on the desktop, in place of the word "Listen".

 The numbers of the desktop: a 36 point disc, a triangle 11 by 13 moved 1.5 past the centre, two bars 3.5
 by 12 and 4 apart, all scaled with the disc; on iOS the disc stands at the leading edge of a 44 point
 target, and only its place follows a right-to-left layout, not the glyph. The colours are those of the ink
 button. Then the voice note: the words stay the button's name, Listen or Pause, with the length as its
 value, and the wave keeps its distance from the disc.
 */
final class AirPlayButtonTests: XCTestCase {
    private let target = CGRect(x: 0, y: 0, width: 56, height: 56)
    private let disc36 = CGRect(x: 0, y: 0, width: 36, height: 36)

    /// KHANDAQ (redesign v2, C05 voice): the kit's round 48, at the leading edge of a larger box.
    func testTheDiscIs48PointsAtTheLeadingEdge() {
        XCTAssertEqual(AirPlayGlyph.disc(in: target, isRightToLeft: false), CGRect(x: 0, y: 4, width: 48, height: 48))
        XCTAssertEqual(AirPlayGlyph.disc(in: target, isRightToLeft: true), CGRect(x: 8, y: 4, width: 48, height: 48))
        // A smaller button holds a smaller disc.
        XCTAssertEqual(AirPlayGlyph.disc(in: CGRect(x: 0, y: 0, width: 24, height: 30), isRightToLeft: false),
                       CGRect(x: 0, y: 3, width: 24, height: 24))
    }

    func testTheTriangleIsTheOneOfTheDesktop() {
        // 11 by 13, pointing to the right, its flat side 1.5 past where a centred box would put it.
        XCTAssertEqual(AirPlayGlyph.playTriangle(in: disc36),
                       [CGPoint(x: 14, y: 11.5), CGPoint(x: 25, y: 18), CGPoint(x: 14, y: 24.5)])
        XCTAssertEqual(AirPlayGlyph.triangleStroke(in: disc36), 2)
    }

    func testTwoBarsWhilePlaying() {
        let bars = AirPlayGlyph.pauseBars(in: disc36)
        XCTAssertEqual(bars, [CGRect(x: 12.5, y: 12, width: 3.5, height: 12), CGRect(x: 20, y: 12, width: 3.5, height: 12)])
        XCTAssertEqual(bars[1].minX - bars[0].maxX, 4, "the bars are 4 apart")
        XCTAssertEqual((bars[0].minX + bars[1].maxX) / 2, disc36.midX, "the bars stand about the centre")
    }

    func testTheGlyphScalesWithTheDisc() {
        let disc = CGRect(x: 10, y: 20, width: 72, height: 72)
        XCTAssertEqual(AirPlayGlyph.playTriangle(in: disc),
                       [CGPoint(x: 38, y: 43), CGPoint(x: 60, y: 56), CGPoint(x: 38, y: 69)])
        XCTAssertEqual(AirPlayGlyph.triangleStroke(in: disc), 4)
        XCTAssertEqual(AirPlayGlyph.pauseBars(in: disc),
                       [CGRect(x: 35, y: 44, width: 7, height: 24), CGRect(x: 50, y: 44, width: 7, height: 24)])
    }

    func testTheGlyphIsNotMirroredRightToLeft() {
        let leftToRight = AirPlayGlyph.disc(in: target, isRightToLeft: false)
        let rightToLeft = AirPlayGlyph.disc(in: target, isRightToLeft: true)
        let triangle = AirPlayGlyph.playTriangle(in: rightToLeft)
        XCTAssertGreaterThan(triangle[1].x, triangle[0].x, "the triangle points to the right in both layouts")
        let shift = rightToLeft.minX - leftToRight.minX
        XCTAssertEqual(triangle, AirPlayGlyph.playTriangle(in: leftToRight).map { CGPoint(x: $0.x + shift, y: $0.y) },
                       "the same triangle, moved with the disc")
    }

    func testANewDirectionDrawsTheDiscAgain() {
        // The bounds keep their size when the layout turns right to left, so only the direction can move
        // the disc to the other edge.
        let button = AirPlayButton(frame: target)
        button.layer.displayIfNeeded()
        XCTAssertFalse(button.layer.needsDisplay())
        button.semanticContentAttribute = .forceRightToLeft
        XCTAssertTrue(button.layer.needsDisplay())
    }

    /// KHANDAQ (redesign v2, C05 voice): the disc filled in the action colour with its label colour's mark, at 72 % under
    /// the finger; a note that cannot play keeps the plate of its bubble and a mark in its meta. It was an ink mark on
    /// the plate of the bubble (owner, 01.12.2026).
    func testTheColoursAreThoseOfTheKit() {
        for fill in [AirBubbleFill.own, .other] {
            XCTAssertTrue(AirPlayGlyph.discColor(on: fill, pressed: false) === KQColor.accent)
            let light = UITraitCollection(userInterfaceStyle: .light)
            XCTAssertEqual(AirPlayGlyph.discColor(on: fill, pressed: true).resolvedColor(with: light),
                           KQColor.accent.resolvedColor(with: light).withAlphaComponent(AirButton.pressedAlpha))
            XCTAssertTrue(AirPlayGlyph.discColor(on: fill, pressed: false, enabled: false) === fill.plate)
            XCTAssertTrue(AirPlayGlyph.markColor(on: fill, enabled: true) === KQColor.onAccent)
            XCTAssertTrue(AirPlayGlyph.markColor(on: fill, enabled: false) === fill.meta)
        }
    }

    /// The wave of a narrow bubble has as many bars as fit it, the whole note in them.
    func testTheWaveHasAsManyBarsAsItsWidthTakes() {
        XCTAssertEqual(ChatVoiceWave.bars(in: 0, most: 44), 0)
        XCTAssertEqual(ChatVoiceWave.bars(in: 1, most: 44), 1)
        XCTAssertEqual(ChatVoiceWave.bars(in: 3.5 * 20 - 2, most: 44), 20)
        XCTAssertEqual(ChatVoiceWave.bars(in: 3.5 * 20 - 2.5, most: 44), 19)
        XCTAssertEqual(ChatVoiceWave.bars(in: 400, most: 44), 44)
    }

    /// The disc is the target: 48, past the 44 of a touch.
    func testTheTargetIsTheDisc() {
        let size = AirPlayButton().systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        XCTAssertEqual(size, CGSize(width: AirPlayGlyph.side, height: AirPlayGlyph.side))
        XCTAssertEqual(AirPlayGlyph.side, KQSize.voicePlay, "the disc is not the kit's voice-play")
        XCTAssertGreaterThanOrEqual(AirPlayGlyph.side, KQSize.targetIos)
    }

    func testTheVoiceNoteNamesItsButtonByItsWords() {
        let note = ChatVoiceMessageView()
        guard let button = playButton(of: note) else {
            XCTFail("the voice note has no play button")
            return
        }
        XCTAssertEqual(button.accessibilityIdentifier, "air.voice.play")
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_listen"))

        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertFalse(button.isPlaying)
        XCTAssertTrue(button.isEnabled)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_listen"))
        XCTAssertEqual(button.accessibilityValue, "0:14")

        note.update(isPlaying: true, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        XCTAssertTrue(button.isPlaying)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_pause"))
        XCTAssertEqual(button.accessibilityValue, "0:07")

        // A note that is not on this device does not play, and VoiceOver says the button is dimmed.
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 0, enabled: false)
        XCTAssertFalse(button.isPlaying)
        XCTAssertFalse(button.isEnabled)
        XCTAssertNotEqual(button.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0)
    }

    /// KHANDAQ (redesign v2, C05 voice): the wave 10 from the disc, halfway up it; the length under the start of the
    /// wave, under the disc's line.
    func testTheWaveKeepsItsDistanceFromTheDisc() {
        let note = ChatVoiceMessageView(frame: CGRect(x: 0, y: 0, width: 240, height: 78))
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        note.layoutIfNeeded()
        guard let button = playButton(of: note),
              let wave = note.subviews.first(where: { !($0 is AirPlayButton) && !($0 is UILabel) }) else {
            XCTFail("the voice note has no play button or no wave")
            return
        }
        XCTAssertEqual(button.frame, CGRect(x: 0, y: 0, width: AirPlayGlyph.side, height: AirPlayGlyph.side))
        let disc = AirPlayGlyph.disc(in: button.bounds, isRightToLeft: false)
        // The layout engine works in doubles: 45.99999999999999 is 46.
        XCTAssertEqual(wave.frame.minX - (button.frame.minX + disc.maxX), KQSpace.x10, accuracy: 0.001)
        XCTAssertEqual(wave.frame.midY, button.frame.midY, accuracy: 0.5)
        let labels = note.subviews.flatMap { [$0] + $0.subviews }.compactMap { $0 as? UILabel }
        if let length = labels.first(where: { $0.text == "0:14" }) {
            let frame = length.convert(length.bounds, to: note)
            XCTAssertEqual(frame.minX, wave.frame.minX, accuracy: 0.5, "the length is not under the start of the wave")
            XCTAssertGreaterThanOrEqual(frame.minY, button.frame.maxY, "the length is not under the disc's line")
        }
        else {
            XCTFail("the voice note shows no length")
        }
    }

    private func playButton(of note: ChatVoiceMessageView) -> AirPlayButton? {
        return note.subviews.compactMap { $0 as? AirPlayButton }.first
    }
}

/**
 KHANDAQ (ideas 1): the speed of voice notes, 1x, 1.5x and 2x in turn from a tap on the speed of the note
 that plays; the app keeps one speed for every note, and the note that plays takes a new one at once.
 KHANDAQ (task 7): 1.25x comes between 1x and 1.5x; an audio file has the same speeds with a choice of its own
 (MediaSpeedTests).
 */
final class VoicePlaybackSpeedTests: XCTestCase {
    /// Where UserDefaultsManager keeps the speed, and that of the audio files.
    private let speedKey = "user-info/voice-playback-speed"
    private let audioSpeedKey = "user-info/audio-file-playback-speed"
    private var savedSpeed: Any?
    private var savedAudioSpeed: Any?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var files: [URL] = []

    override func setUp() {
        super.setUp()
        savedSpeed = UserDefaults.standard.object(forKey: speedKey)
        savedAudioSpeed = UserDefaults.standard.object(forKey: audioSpeedKey)
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        UserDefaults.standard.removeObject(forKey: speedKey)
        UserDefaults.standard.removeObject(forKey: audioSpeedKey)
    }

    override func tearDown() {
        ChatVoiceMessagePlayer.shared.stop()
        files.forEach { try? FileManager.default.removeItem(at: $0) }
        files = []
        UserDefaults.standard.set(savedSpeed, forKey: speedKey)
        UserDefaults.standard.set(savedAudioSpeed, forKey: audioSpeedKey)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheSpeedGoesOneOneAndAQuarterOneAndAHalfTwoAndBack() {
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1), 1.25)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1.25), 1.5)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 1.5), 2)
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 2), 1)
        // A value that is not a step starts over.
        XCTAssertEqual(VoicePlaybackSpeed.next(after: 0.75), 1)
        XCTAssertEqual(VoicePlaybackSpeed.valid(3), 1)
        XCTAssertEqual(VoicePlaybackSpeed.valid(1.5), 1.5)
    }

    func testTheSpeedIsWrittenAsTheLanguageWritesNumbers() {
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1, locale: Locale(identifier: "en_US")), "1x")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1.5, locale: Locale(identifier: "en_US")), "1.5x")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 2, locale: Locale(identifier: "en_US")), "2x")
        XCTAssertEqual(VoicePlaybackSpeed.text(for: 1.5, locale: Locale(identifier: "ru_RU")), "1,5x")
        // Arabic-Indic digits and the Arabic decimal mark in Arabic, as every number of ours there (AppLanguage.locale;
        // UX-1, CNT-10).
        let arabic = VoicePlaybackSpeed.text(for: 1.5, locale: AppLanguage.locale(forLanguage: "ar", system: Locale(identifier: "en_US")))
        // Code point for code point: a plain search of a text that holds Arabic finds "١" where "1" stands.
        XCTAssertNotNil(arabic.range(of: "١٫٥", options: .literal), arabic)
    }

    func testTheWordsAreInEveryLanguage() {
        assertTranslated(["air_voice_speed", "air_voice_speed_format"])
    }

    /// One speed for the app: a tap with no note playing changes it too, and it is kept.
    func testTheSpeedIsTheAppsAndKept() {
        let player = ChatVoiceMessagePlayer.shared
        XCTAssertEqual(player.speed, 1, "a first speed other than 1x")
        player.cycleSpeed()
        XCTAssertEqual(player.speed, 1.25)
        XCTAssertEqual(UserDefaultsManager().voicePlaybackSpeed, 1.25, "the speed is not kept")
        player.cycleSpeed()
        XCTAssertEqual(player.speed, 1.5)
        player.cycleSpeed()
        player.cycleSpeed()
        XCTAssertEqual(player.speed, 1)
        // A value written by anything else reads as 1x.
        UserDefaultsManager().voicePlaybackSpeed = 7
        XCTAssertEqual(player.speed, 1)
    }

    /// The note that plays goes faster the moment the speed changes, the next note starts at the kept speed,
    /// and only a note in progress shows it.
    func testTheNoteThatPlaysTakesTheNewSpeedAtOnce() throws {
        let player = ChatVoiceMessagePlayer.shared
        let first = try silentNote(seconds: 6)
        player.togglePlayback(messageId: "first", filePath: first.path)
        XCTAssertEqual(player.activeRate, 1)
        XCTAssertEqual(player.speedShown(for: "first"), 1)
        XCTAssertNil(player.speedShown(for: "second"), "a note that does not play shows a speed")

        player.cycleSpeed()
        player.cycleSpeed()
        player.cycleSpeed()
        XCTAssertEqual(player.activeRate, 2, "the note that plays kept its speed")
        XCTAssertEqual(player.speedShown(for: "first"), 2)
        let start = try XCTUnwrap(player.state(for: "first")).currentTime
        run(for: 0.8)
        let played = try XCTUnwrap(player.state(for: "first")).currentTime - start
        XCTAssertGreaterThan(played, 1.1, "0.8 s at 2x played only \(played) s of the note")

        // Paused part of the way, the note keeps showing its speed.
        player.togglePlayback(messageId: "first", filePath: first.path)
        XCTAssertEqual(player.speedShown(for: "first"), 2)

        let second = try silentNote(seconds: 2)
        player.togglePlayback(messageId: "second", filePath: second.path)
        XCTAssertEqual(player.activeRate, 2, "the next note did not start at the kept speed")
        XCTAssertNil(player.speedShown(for: "first"))
        player.stop()
        XCTAssertNil(player.speedShown(for: "second"))
    }

    /// KHANDAQ (redesign v2, C05 voice): the speed stands after the length on the line under the wave, which keeps its
    /// width; the note keeps its height with it or without it.
    func testTheSpeedStandsAfterTheLengthOnlyWhenShown() throws {
        let note = ChatVoiceMessageView(frame: CGRect(x: 0, y: 0, width: 240, height: 67))
        note.update(isPlaying: true, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        let speed = try XCTUnwrap(control(of: note, "air.voice.speed"))
        note.showSpeed(nil)
        note.layoutIfNeeded()
        XCTAssertTrue(speed.isHidden)
        XCTAssertNil(note.shownSpeedText)
        let waveWithout = try XCTUnwrap(wave(of: note)).frame.width
        let without = note.bodySize(width: 240, meta: .zero)

        note.showSpeed(1.5)
        note.layoutIfNeeded()
        XCTAssertFalse(speed.isHidden)
        // "1.5x", with the decimal mark of the app's locale.
        let text = VoicePlaybackSpeed.text(for: 1.5)
        XCTAssertTrue(text.hasPrefix("1") && text.hasSuffix("5x"), text)
        XCTAssertEqual(note.shownSpeedText, text)
        XCTAssertEqual(speed.accessibilityLabel, String(localized: "air_voice_speed"))
        XCTAssertEqual(speed.accessibilityValue, text)
        let length = try XCTUnwrap(labels(of: note).first { $0.text == "0:07" })
        XCTAssertGreaterThan(speed.convert(speed.bounds, to: note).minX, length.convert(length.bounds, to: note).maxX,
                             "the speed does not stand after the length")
        XCTAssertEqual(try XCTUnwrap(wave(of: note)).frame.width, waveWithout, "the wave changed with the speed under it")
        XCTAssertEqual(note.bodySize(width: 240, meta: .zero), without, "the note changed its size with the speed")
        XCTAssertGreaterThanOrEqual(speed.convert(speed.bounds, to: note).minY, AirPlayGlyph.side,
                                    "the speed is not on the line under the wave")
        // Drawn one line high, it takes a touch over 44.
        XCTAssertTrue(speed.point(inside: CGPoint(x: speed.bounds.midX, y: speed.bounds.midY - KQSize.targetIos / 2 + 1), with: nil))

        var taps = 0
        note.onSpeedTapped = {
            taps += 1
        }
        speed.sendActions(for: .touchUpInside)
        XCTAssertEqual(taps, 1)
    }

    /// The file entry of a note shows the speed while that note plays, not on the other notes.
    func testAVoiceEntryShowsTheSpeedOfItsNoteOnly() throws {
        let note = try silentNote(seconds: 4)
        ChatVoiceMessagePlayer.shared.togglePlayback(messageId: "playing", filePath: note.path)
        let theme = try Theme(yamlString: String(contentsOfFile: try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml")),
                                                 encoding: .utf8))

        let playing = voiceEntry(id: "playing")
        let playingCell = ChatIncomingFileCell()
        playingCell.setupWithTheme(theme, model: playing)
        XCTAssertEqual(playingCell.voiceMessageView.shownSpeedText, VoicePlaybackSpeed.text(for: 1))

        let other = voiceEntry(id: "other")
        let otherCell = ChatIncomingFileCell()
        otherCell.setupWithTheme(theme, model: other)
        XCTAssertNil(otherCell.voiceMessageView.shownSpeedText)

        // A tap on the speed reaches the player, and the entry shows the new one when it is drawn again.
        playingCell.voiceMessageView.onSpeedTapped?()
        playingCell.refreshVoicePlaybackState(theme: theme)
        XCTAssertEqual(playingCell.voiceMessageView.shownSpeedText, VoicePlaybackSpeed.text(for: 1.25))
        XCTAssertEqual(ChatVoiceMessagePlayer.shared.activeRate, 1.25)
    }

    /// KHANDAQ (tester 8263): the files that play in their entry: the formats the player reads, never a voice note.
    func testWhichFilesPlayInTheirEntry() {
        XCTAssertTrue(VoiceMessageHelper.isInlineAudioFile(fileName: "Song.mp3", filePath: nil))
        XCTAssertTrue(VoiceMessageHelper.isInlineAudioFile(fileName: "Talk.M4A", filePath: nil))
        XCTAssertTrue(VoiceMessageHelper.isInlineAudioFile(fileName: "take", filePath: "/files/take.wav"))
        XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: VoiceMessageHelper.makeOutgoingFileName(), filePath: nil),
                       "a voice note plays as a file")
        XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: "note.ogg", filePath: nil))
        XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: "Report.pdf", filePath: nil))
        XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: "Clip.mp4", filePath: nil))
        XCTAssertFalse(VoiceMessageHelper.isInlineAudioFile(fileName: nil, filePath: nil))
    }

    /// KHANDAQ (tester 8263): an audio file does not play at the speed of the voice notes. KHANDAQ (task 7): it plays
    /// at the speed of the audio files and shows it; a tap on it changes that one, and the next voice note plays at the
    /// notes' speed again.
    func testAnAudioFilePlaysAtTheSpeedOfTheAudioFiles() throws {
        let player = ChatVoiceMessagePlayer.shared
        player.cycleSpeed()
        XCTAssertEqual(player.speed, 1.25)

        let song = try silentNote(seconds: 4)
        XCTAssertTrue(player.togglePlayback(messageId: "song", filePath: song.path, atOwnSpeed: true))
        XCTAssertEqual(player.activeRate, 1, "an audio file plays at the speed of the voice notes")
        XCTAssertEqual(player.speedShown(for: "song"), 1, "an audio file shows no speed")
        player.cycleSpeed()
        XCTAssertEqual(player.activeRate, 1.25, "the audio file did not take its new speed")
        XCTAssertEqual(player.audioFileSpeed, 1.25)
        XCTAssertEqual(player.speed, 1.25, "a tap on an audio file changed the speed of the notes")

        let note = try silentNote(seconds: 2)
        XCTAssertTrue(player.togglePlayback(messageId: "note", filePath: note.path))
        XCTAssertEqual(player.activeRate, 1.25)
        XCTAssertEqual(player.speedShown(for: "note"), 1.25)
    }

    /// KHANDAQ (tester 8263): a file the player does not read, or one that is gone, is not played; the entry
    /// opens it in QuickLook instead.
    func testAFileThePlayerCannotReadIsNotPlayed() throws {
        let player = ChatVoiceMessagePlayer.shared
        let fake = FileManager.default.temporaryDirectory.appendingPathComponent("not-audio-\(UUID().uuidString).mp3")
        files.append(fake)
        try Data("no sound in here".utf8).write(to: fake)

        XCTAssertFalse(player.togglePlayback(messageId: "fake", filePath: fake.path, atOwnSpeed: true))
        XCTAssertNil(player.activeMessageId)
        XCTAssertFalse(player.togglePlayback(messageId: "gone", filePath: fake.path + ".gone", atOwnSpeed: true))
        XCTAssertNil(player.activeMessageId)
    }

    /// KHANDAQ (tester 8263): the entry of an audio file plays in it, and a tap on the name row opens the file (QuickLook:
    /// share, save, another app). KHANDAQ (task 7): its speed shows while it plays. KHANDAQ (redesign v2, C05; Android's
    /// AirFileEntry.placeHead, MED-06, 16.12.2026): the name row stands over the player, its name before its sound, as
    /// VoiceOver goes through them; it stood under the player since 8263.
    func testAnAudioFileEntryHasItsNameRowOverThePlayer() throws {
        let song = try silentNote(seconds: 4)
        // An id of its own: the shared player keeps the place MediaSeekTests moved "song" to, and shows it.
        let noteId = "name-row-song"
        let theme = try Theme(yamlString: String(contentsOfFile: try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml")),
                                                 encoding: .utf8))
        let model = ChatIncomingFileCellModel()
        model.state = .done
        model.fileName = "Song.mp3"
        model.fileSize = "64 KB"
        model.isAudioFile = true
        model.voiceMessageId = noteId
        model.voiceDuration = 4
        var opened = 0
        model.openHandle = {
            opened += 1
        }
        model.voicePlayToggleHandle = {
            ChatVoiceMessagePlayer.shared.togglePlayback(messageId: noteId, filePath: song.path, atOwnSpeed: true)
        }
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)

        XCTAssertFalse(cell.voiceMessageView.isHidden, "an audio file has no player")
        XCTAssertFalse(cell.fileRow.isHidden, "an audio file lost its name row")
        XCTAssertTrue(labels(of: cell.fileRow).contains { $0.text == "Song.mp3" }, "the row does not name the file")
        XCTAssertTrue(labels(of: cell.voiceMessageView).contains { $0.text == "0:04" }, "the player does not give the length")
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: 400)
        cell.layoutIfNeeded()
        let row = cell.fileRow.convert(cell.fileRow.bounds, to: cell)
        let player = cell.voiceMessageView.convert(cell.voiceMessageView.bounds, to: cell)
        XCTAssertLessThanOrEqual(row.maxY, player.minY + 0.5, "the name row does not stand over the player")
        let order = (cell.accessibilityElements ?? []).compactMap { $0 as? UIView }
        XCTAssertLessThan(try XCTUnwrap(order.firstIndex { $0 === cell.fileRow }),
                          try XCTUnwrap(order.firstIndex { $0 === cell.voiceMessageView }), "VoiceOver hears the player first")

        cell.voicePlayTogglePressed()
        cell.refreshVoicePlaybackState(theme: theme)
        XCTAssertEqual(ChatVoiceMessagePlayer.shared.activeMessageId, noteId)
        XCTAssertEqual(cell.voiceMessageView.shownSpeedText, VoicePlaybackSpeed.text(for: 1), "a playing audio file shows no speed")

        cell.fileRowTapped()
        XCTAssertEqual(opened, 1, "a tap on the name row did not open the file")
    }
}

private extension VoicePlaybackSpeedTests {
    /// A silent note of `seconds` the player can open: plain PCM, nothing to hear.
    func silentNote(seconds: Double) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("silent-note-\(UUID().uuidString).caf")
        files.append(url)
        let format = try XCTUnwrap(AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 8_000, channels: 1, interleaved: true))
        let frames = AVAudioFrameCount(seconds * 8_000)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames))
        buffer.frameLength = frames
        let samples = try XCTUnwrap(buffer.int16ChannelData)
        samples[0].initialize(repeating: 0, count: Int(frames))
        do {
            let file = try AVAudioFile(forWriting: url, settings: format.settings, commonFormat: .pcmFormatInt16, interleaved: true)
            try file.write(from: buffer)
        }
        return url
    }

    func voiceEntry(id: String) -> ChatIncomingFileCellModel {
        let model = ChatIncomingFileCellModel()
        model.state = .done
        model.fileName = "voice.m4a"
        model.isVoiceMessage = true
        model.voiceMessageId = id
        model.voiceDuration = 4
        return model
    }

    /// Lets the main loop run for `seconds`.
    func run(for seconds: TimeInterval) {
        let ran = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            ran.fulfill()
        }
        wait(for: [ran], timeout: seconds + 5)
    }

    func control(of view: UIView, _ identifier: String) -> UIControl? {
        for subview in view.subviews {
            if let control = subview as? UIControl, control.accessibilityIdentifier == identifier {
                return control
            }
            if let found = control(of: subview, identifier) {
                return found
            }
        }
        return nil
    }

    func labels(of view: UIView) -> [UILabel] {
        return view.subviews.flatMap { subview -> [UILabel] in
            ((subview as? UILabel).map { [$0] } ?? []) + labels(of: subview)
        }
    }

    /// The wave: the view beside the play button that is neither a control nor a stack.
    func wave(of note: ChatVoiceMessageView) -> UIView? {
        return note.subviews.first { !($0 is UIControl) && !($0 is UIStackView) && !($0 is UILabel) }
    }
}

/**
 KHANDAQ (owner, 29.11.2026, "like WhatsApp, with a ruler and a round knob"): the knob of a voice note. It stands
 where the player has the note, on the edge of the part played and whole on the wave, 12 points across in the ink
 of the part played, and glides on while the note plays. Under a finger it grows to 18, the length says the time
 under the finger, and the note moves there only when the finger lets go. A drag up or down is left to the scroll
 of the conversation, and a finger on the knob is on the wave, which the swipe to reply leaves alone. VoiceOver has
 the wave as an adjustable element: "0:12 of 0:40", 5 seconds a swipe.
 */
final class ChatVoiceKnobTests: XCTestCase {
    private typealias Geometry = ChatVoiceKnobGeometry
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheKnobIs12PointsAcrossAndGrowsTo18UnderAFinger() {
        XCTAssertEqual(Geometry.diameter(isDragged: false), 12)
        XCTAssertEqual(Geometry.diameter(isDragged: true), 18)
        XCTAssertLessThanOrEqual(Geometry.draggedDiameter, KQSize.controlSmall, "the grown knob is taller than the wave")
    }

    /// KHANDAQ (task 7): the share under the finger, the time at a share and the VoiceOver step are those of every
    /// scale of the app (MediaSeek), an audio file's and a video's too.
    func testTheShareUnderTheFinger() {
        XCTAssertEqual(MediaSeek.fraction(atX: 0, width: 200, isRightToLeft: false), 0)
        XCTAssertEqual(MediaSeek.fraction(atX: 50, width: 200, isRightToLeft: false), 0.25)
        XCTAssertEqual(MediaSeek.fraction(atX: 200, width: 200, isRightToLeft: false), 1)
        // A finger past an end is at that end.
        XCTAssertEqual(MediaSeek.fraction(atX: -30, width: 200, isRightToLeft: false), 0)
        XCTAssertEqual(MediaSeek.fraction(atX: 260, width: 200, isRightToLeft: false), 1)
        // Right to left the note starts at the right edge.
        XCTAssertEqual(MediaSeek.fraction(atX: 50, width: 200, isRightToLeft: true), 0.75)
        XCTAssertEqual(MediaSeek.fraction(atX: 200, width: 200, isRightToLeft: true), 0)
        // A wave not laid out yet.
        XCTAssertEqual(MediaSeek.fraction(atX: 10, width: 0, isRightToLeft: false), 0)
        XCTAssertEqual(MediaSeek.clamped(.nan), 0)
    }

    func testTheKnobStandsOnTheEdgeOfThePartPlayedAndWholeOnTheWave() {
        XCTAssertEqual(Geometry.centerX(fraction: 0.25, width: 200, diameter: 12, isRightToLeft: false), 50)
        XCTAssertEqual(Geometry.centerX(fraction: 0.5, width: 200, diameter: 12, isRightToLeft: false), 100)
        // At the ends it stops where its edge meets the end of the wave, grown or not.
        XCTAssertEqual(Geometry.centerX(fraction: 0, width: 200, diameter: 12, isRightToLeft: false), 6)
        XCTAssertEqual(Geometry.centerX(fraction: 0.01, width: 200, diameter: 12, isRightToLeft: false), 6)
        XCTAssertEqual(Geometry.centerX(fraction: 1, width: 200, diameter: 12, isRightToLeft: false), 194)
        XCTAssertEqual(Geometry.centerX(fraction: 0, width: 200, diameter: 18, isRightToLeft: false), 9)
        XCTAssertEqual(Geometry.centerX(fraction: 1, width: 200, diameter: 18, isRightToLeft: false), 191)
        // A share outside 0 to 1, or none, is held at the ends.
        XCTAssertEqual(Geometry.centerX(fraction: -0.4, width: 200, diameter: 12, isRightToLeft: false), 6)
        XCTAssertEqual(Geometry.centerX(fraction: 1.7, width: 200, diameter: 12, isRightToLeft: false), 194)
        XCTAssertEqual(Geometry.centerX(fraction: .nan, width: 200, diameter: 12, isRightToLeft: false), 6)
        // Mirrored right to left.
        XCTAssertEqual(Geometry.centerX(fraction: 0.25, width: 200, diameter: 12, isRightToLeft: true), 150)
        XCTAssertEqual(Geometry.centerX(fraction: 0, width: 200, diameter: 12, isRightToLeft: true), 194)
        // A wave narrower than the knob holds it in its middle.
        XCTAssertEqual(Geometry.centerX(fraction: 0.8, width: 10, diameter: 12, isRightToLeft: false), 5)
    }

    func testTheTimeUnderTheFinger() {
        XCTAssertEqual(MediaSeek.time(atFraction: 0.3, duration: 40), 12, accuracy: 0.0001)
        XCTAssertEqual(MediaSeek.time(atFraction: 1.5, duration: 40), 40)
        XCTAssertEqual(MediaSeek.time(atFraction: -1, duration: 40), 0)
        XCTAssertEqual(MediaSeek.time(atFraction: 0.5, duration: 0), 0)
    }

    func testVoiceOverMovesTheNoteFiveSecondsASwipe() {
        XCTAssertEqual(MediaSeek.voiceOverStep, 5)
        XCTAssertEqual(MediaSeek.fraction(steppingFrom: 12, steps: 1, duration: 40), 17 / 40, accuracy: 0.0001)
        XCTAssertEqual(MediaSeek.fraction(steppingFrom: 12, steps: -1, duration: 40), 7 / 40, accuracy: 0.0001)
        // Never past either end.
        XCTAssertEqual(MediaSeek.fraction(steppingFrom: 38, steps: 1, duration: 40), 1)
        XCTAssertEqual(MediaSeek.fraction(steppingFrom: 3, steps: -1, duration: 40), 0)
        XCTAssertEqual(MediaSeek.fraction(steppingFrom: 3, steps: 1, duration: 0), 0)
        // 7 / 40 as a Float is a hair short of 7 seconds: the step does not stop there and say 0:06.
        for (start, steps) in [(12.0, -1), (2.0, 1), (17.0, 1), (40.0, -3)] {
            let target = start + Double(steps) * MediaSeek.voiceOverStep
            let time = MediaSeek.time(atFraction: MediaSeek.fraction(steppingFrom: start, steps: steps, duration: 40), duration: 40)
            XCTAssertGreaterThanOrEqual(time, target, "from \(start) by \(steps)")
            XCTAssertEqual(time, target, accuracy: 0.0001, "from \(start) by \(steps)")
        }
    }

    func testOnlyASidewaysDragScrubs() {
        XCTAssertTrue(MediaSeek.beginsScrub(movement: CGPoint(x: 12, y: 3)))
        XCTAssertTrue(MediaSeek.beginsScrub(movement: CGPoint(x: -12, y: -3)))
        XCTAssertFalse(MediaSeek.beginsScrub(movement: CGPoint(x: 4, y: 9)), "a scroll of the conversation scrubs")
        XCTAssertFalse(MediaSeek.beginsScrub(movement: CGPoint(x: 6, y: -6)))
        XCTAssertFalse(MediaSeek.beginsScrub(movement: .zero))
    }

    func testTheKnobStandsWhereThePlayerHasTheNote() throws {
        let note = laidOutNote()
        let wave = note.scrubArea
        let knob = try XCTUnwrap(self.knob(of: note))
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertFalse(knob.isHidden)
        XCTAssertFalse(knob.isUserInteractionEnabled)
        XCTAssertEqual(diameter(of: knob), 12, accuracy: 0.001)
        XCTAssertEqual(knob.center.x, 6, accuracy: 0.001, "a note never played has its knob at the start")
        XCTAssertEqual(knob.center.y, wave.bounds.midY, accuracy: 0.001)

        note.update(isPlaying: false, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        XCTAssertEqual(knob.center.x, wave.bounds.width / 2, accuracy: 0.001, "a note paused halfway")
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            XCTAssertEqual(knob.backgroundColor?.resolvedColor(with: traits), KQColor.ink.resolvedColor(with: traits),
                           "the knob is not in the ink of the part played")
        }

        // A note that is not here is not scrubbed: it has no knob to take.
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 0, enabled: false)
        XCTAssertTrue(knob.isHidden)
    }

    func testTheKnobGlidesOnWithTheSound() throws {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 100))
        let note = laidOutNote()
        window.addSubview(note)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let knob = try XCTUnwrap(self.knob(of: note))
        note.update(isPlaying: true, progress: 0.1, currentTime: 1.4, duration: 14, enabled: true)
        knob.layer.removeAllAnimations()

        note.update(isPlaying: true, progress: 0.15, currentTime: 2.1, duration: 14, enabled: true)
        XCTAssertFalse((knob.layer.animationKeys() ?? []).isEmpty, "the knob jumps from one tick of the player to the next")
        XCTAssertEqual(knob.center.x, note.scrubArea.bounds.width * 0.15, accuracy: 0.001)

        // Back to the start at the end of the note: a jump, not a glide.
        knob.layer.removeAllAnimations()
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertTrue((knob.layer.animationKeys() ?? []).isEmpty)
        XCTAssertEqual(knob.center.x, 6, accuracy: 0.001)
    }

    func testAFingerGrowsTheKnobSaysTheTimeUnderItAndMovesTheNoteOnRelease() throws {
        let note = laidOutNote()
        var seeks: [Float] = []
        note.onSeek = {
            seeks.append($0)
        }
        note.update(isPlaying: true, progress: 0.1, currentTime: 1.4, duration: 14, enabled: true)
        let width = note.scrubArea.bounds.width
        let knob = try XCTUnwrap(self.knob(of: note))
        let length = try XCTUnwrap(lengthLabel(of: note))
        XCTAssertEqual(length.text, "0:01")

        note.beginScrub(at: 0.25)
        XCTAssertEqual(diameter(of: knob), 18, accuracy: 0.001, "the knob does not grow under the finger")
        XCTAssertEqual(knob.center.x, width * 0.25, accuracy: 0.001)
        XCTAssertEqual(length.text, "0:03", "the length does not say the time under the finger")

        // The note plays on meanwhile: the knob and the time stay with the finger.
        note.update(isPlaying: true, progress: 0.2, currentTime: 2.8, duration: 14, enabled: true)
        XCTAssertEqual(knob.center.x, width * 0.25, accuracy: 0.001)
        XCTAssertEqual(length.text, "0:03")

        note.moveScrub(to: 0.5)
        XCTAssertEqual(knob.center.x, width * 0.5, accuracy: 0.001)
        XCTAssertEqual(length.text, "0:07")
        XCTAssertEqual(seeks, [], "the note moved before the finger let go")

        note.endScrub(seeking: true)
        XCTAssertEqual(seeks, [0.5], "the note did not move where the finger let go")
        XCTAssertEqual(diameter(of: knob), 12, accuracy: 0.001)
        XCTAssertEqual(knob.center.x, width * 0.5, accuracy: 0.001)

        // The player answers from there, and the length says the time played again.
        note.update(isPlaying: true, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        XCTAssertEqual(length.text, "0:07")
    }

    func testANoteLetGoAtRestWaitsThereWithItsLength() throws {
        let note = laidOutNote()
        var seeks: [Float] = []
        note.onSeek = {
            seeks.append($0)
        }
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        let length = try XCTUnwrap(lengthLabel(of: note))

        note.beginScrub(at: 0.75)
        XCTAssertEqual(length.text, "0:10")
        note.endScrub(seeking: true)
        XCTAssertEqual(seeks, [0.75])
        XCTAssertEqual(length.text, "0:14", "at rest the length says the length of the note")
        XCTAssertEqual(try XCTUnwrap(knob(of: note)).center.x, note.scrubArea.bounds.width * 0.75, accuracy: 0.001)
    }

    func testADragTheSystemTakesAwayLeavesTheNoteWhereItWas() throws {
        let note = laidOutNote()
        var seeks: [Float] = []
        note.onSeek = {
            seeks.append($0)
        }
        note.update(isPlaying: false, progress: 0.2, currentTime: 2.8, duration: 14, enabled: true)
        let knob = try XCTUnwrap(self.knob(of: note))

        note.beginScrub(at: 0.8)
        note.endScrub(seeking: false)
        XCTAssertEqual(seeks, [])
        XCTAssertEqual(diameter(of: knob), 12, accuracy: 0.001)
        XCTAssertEqual(knob.center.x, note.scrubArea.bounds.width * 0.2, accuracy: 0.001)
        XCTAssertEqual(try XCTUnwrap(lengthLabel(of: note)).text, "0:14")
    }

    func testATapJumpsThere() throws {
        let note = laidOutNote()
        var seeks: [Float] = []
        note.onSeek = {
            seeks.append($0)
        }
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        let knob = try XCTUnwrap(self.knob(of: note))

        note.jump(to: 0.6)
        XCTAssertEqual(seeks, [0.6])
        XCTAssertEqual(knob.center.x, note.scrubArea.bounds.width * 0.6, accuracy: 0.001)
        XCTAssertEqual(diameter(of: knob), 12, accuracy: 0.001, "a tap grew the knob")
    }

    /// The swipe to reply leaves the wave its drags (replySwipeExcludedViews), and a finger on the knob is on the wave.
    func testAFingerOnTheKnobIsOnTheWave() throws {
        let note = laidOutNote()
        note.update(isPlaying: false, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        let knob = try XCTUnwrap(self.knob(of: note))
        XCTAssertTrue(note.hitTest(note.scrubArea.convert(knob.center, to: note), with: nil) === note.scrubArea)

        let cell = ChatIncomingFileCell(style: .default, reuseIdentifier: nil)
        let cellKnob = try XCTUnwrap(self.knob(of: cell.voiceMessageView))
        XCTAssertTrue(cell.replySwipeExcludedViews.contains { cellKnob.isDescendant(of: $0) },
                      "a drag that starts on the knob answers the message")
    }

    func testVoiceOverMovesTheKnobFiveSecondsASwipeAndSaysWhereItIs() {
        let note = laidOutNote()
        var seeks: [Float] = []
        note.onSeek = {
            seeks.append($0)
        }
        note.update(isPlaying: false, progress: 0.3, currentTime: 12, duration: 40, enabled: true)
        let wave = note.scrubArea
        XCTAssertTrue(wave.isAccessibilityElement)
        XCTAssertNotEqual(wave.accessibilityTraits & UIAccessibilityTraitAdjustable, 0)
        XCTAssertEqual(wave.accessibilityLabel, "Playback position")
        XCTAssertEqual(wave.accessibilityValue, "0:12 of 0:40")

        wave.accessibilityIncrement()
        XCTAssertEqual(seeks.count, 1)
        XCTAssertEqual(seeks.last ?? -1, 17 / 40, accuracy: 0.0001)
        XCTAssertEqual(wave.accessibilityValue, "0:17 of 0:40", "VoiceOver does not say the new place")
        wave.accessibilityDecrement()
        wave.accessibilityDecrement()
        XCTAssertEqual(seeks.count, 3)
        XCTAssertEqual(wave.accessibilityValue, "0:07 of 0:40")

        // A double tap does not throw the note to the middle of the wave.
        XCTAssertTrue(wave.accessibilityActivate())
        XCTAssertEqual(seeks.count, 3)

        // A note that is not here has nothing to move.
        note.onSeek = nil
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 0, enabled: false)
        XCTAssertFalse(wave.isAccessibilityElement)
    }

    func testTheWordsAreInEveryLanguage() {
        assertTranslated(["air_voice_position", "air_voice_position_format"])
        for language in AppLanguage.supportedCodes {
            guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
                  let table = NSDictionary(contentsOfFile: path) as? [String: String],
                  let format = table["air_voice_position_format"] else {
                XCTFail("\(language): no air_voice_position_format")
                continue
            }
            let words = String(format: format, "0:12", "0:40")
            XCTAssertTrue(words.contains("0:12") && words.contains("0:40"), "\(language): \(words)")
        }
    }
}

private extension ChatVoiceKnobTests {
    /// A voice note laid out as wide as the row of a phone.
    func laidOutNote() -> ChatVoiceMessageView {
        let note = ChatVoiceMessageView(frame: CGRect(x: 0, y: 0, width: 320, height: KQSize.targetIos))
        note.layoutIfNeeded()
        return note
    }

    /// The knob: the one view on the wave.
    func knob(of note: ChatVoiceMessageView) -> UIView? {
        return note.scrubArea.subviews.first
    }

    /// How large the knob is drawn: it is made at its dragged size and scaled down at rest.
    func diameter(of knob: UIView) -> CGFloat {
        return knob.bounds.width * knob.transform.a
    }

    /// The length beside the wave, the first of its stack.
    func lengthLabel(of note: ChatVoiceMessageView) -> UILabel? {
        return note.subviews.compactMap { $0 as? UIStackView }.first?.arrangedSubviews.first as? UILabel
    }
}
