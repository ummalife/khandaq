// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles play one after another in a conversation on iOS, in the
/// app's own two players. A voice note or a circle the person started that plays to its end by itself starts the next one
/// below, ours or theirs, passing over texts and audio files; the voice notes at the speed they have, a circle at 1x with
/// sound and grown. A pause, a seek to the end by hand, leaving the conversation, a next one that waits for a tap end the
/// chain; a next one coming by itself is waited for. A screen reader hears the next one start. Short silent files made by
/// the test; nothing sounds.
final class PlayNextChainTests: XCTestCase {
    private let speedKey = "user-info/voice-playback-speed"
    private var savedSpeed: Any?
    private var worlds: [PlayNextWorld] = []
    private var heard: [String] = []

    override func setUp() {
        super.setUp()
        savedSpeed = UserDefaults.standard.object(forKey: speedKey)
        UserDefaultsManager().voicePlaybackSpeed = 2
        VideoCirclePlayer.soundVolume = 0
        VideoCircleAutoplay.conditions = {
            VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true,
                                           soundPlays: VideoCirclePlayer.shared.withSound)
        }
        heard = []
        PlayNextChain.announce = { [weak self] words in
            self?.heard.append(words)
        }
        PlayNextChain.reduceMotion = { false }
        PlayNextChain.callIsOn = { false }
    }

    override func tearDown() {
        worlds.forEach { $0.close() }
        worlds.removeAll()
        VideoCircleAutoplay.conditions = { VideoCircleAutoplay.Conditions.now }
        PlayNextChain.announce = { words in
            guard UIAccessibilityIsVoiceOverRunning() else {
                return
            }
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, words)
        }
        PlayNextChain.reduceMotion = { UIAccessibilityIsReduceMotionEnabled() }
        PlayNextChain.callIsOn = { InlineVideoPlayer.isCallActive() }
        UserDefaults.standard.set(savedSpeed, forKey: speedKey)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        super.tearDown()
    }

    /// Two voice notes, a circle and a voice note with a text and an audio file between: each starts when the one before
    /// it ends, the voice notes at the speed the first had (2x), the circle at 1x with sound and grown; after the last,
    /// nothing plays. A screen reader hears each one start.
    func testTheNextOneBelowStartsByItselfAtTheSpeedOfTheVoiceNotes() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .text(ours: true),
                              .voice(ours: true, here: true, seconds: 1), .audioFile(ours: false, here: true, seconds: 1),
                              .circle(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared, circles = VideoCirclePlayer.shared
        try world.tapVoice(0)
        XCTAssertEqual(voice.activeRate, 2)
        try waitFor("ours, below the text, plays next") { voice.activeMessageId == world.id(2) && voice.isPlaying }
        XCTAssertEqual(voice.activeRate, 2, "the speed carries on")
        try waitFor("the circle, past the audio file, plays next") { circles.playsWithSound(id: world.id(4)) }
        XCTAssertEqual(circles.player?.isMuted, false, "with sound")
        XCTAssertEqual(circles.player?.rate, PlayNext.circleSpeed, "a circle at 1x")
        let cell = try XCTUnwrap(try world.cell(of: 4) as? ChatCircleCell)
        XCTAssertEqual(cell.picture?.size.width, ChatCircleCell.grownSide, "grown, as a tap plays it")
        try waitFor("the voice note after the circle") { voice.activeMessageId == world.id(5) && voice.isPlaying }
        XCTAssertEqual(voice.activeRate, 2, "the voice notes' speed again after the circle")
        XCTAssertTrue(VideoCirclePlayed.shared.isPlayed(world.id(4)), "the circle of theirs heard to its end is played")
        XCTAssertFalse(cell.circleView.unread, "its dot went")
        try waitFor("the last one ends", timeout: 3) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        XCTAssertFalse(voice.isPlaying, "nothing after the last")
        XCTAssertFalse(circles.withSound)
        XCTAssertEqual(heard, [String(localized: "play_next_voice_spoken"), String(localized: "play_next_circle_spoken"),
                               String(localized: "play_next_voice_spoken")])
    }

    /// In a group the same: a voice note of a member, ours, then a circle of the member.
    func testInAGroupTheNextOneStartsToo() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: true, here: true, seconds: 1),
                              .circle(ours: false, here: true, seconds: 1)], group: true)
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("ours plays next") { voice.activeMessageId == world.id(1) && voice.isPlaying }
        try waitFor("the member's circle plays next") { VideoCirclePlayer.shared.playsWithSound(id: world.id(2)) }
        XCTAssertEqual(heard, [String(localized: "play_next_voice_spoken"), String(localized: "play_next_circle_spoken")])
    }

    /// A pause ends nothing by itself, but nothing follows it either: the one after starts only once the paused one,
    /// played on, reaches its end.
    func testAPauseStopsTheChain() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.15))
        try world.tapVoice(0)
        XCTAssertFalse(voice.isPlaying, "paused")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 1))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "nothing follows a pause")
        XCTAssertFalse(voice.isPlaying)
        try world.tapVoice(0)
        try waitFor("played on to its end, the next one starts") { voice.activeMessageId == world.id(1) && voice.isPlaying }
    }

    /// A seek by hand to the end, or to less than 400 ms before it: the end is the hand's, nothing follows.
    func testASeekByHandToTheEndStartsNothing() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 2), .voice(ours: false, here: true, seconds: 1),
                              .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        let path = try XCTUnwrap(world.rows[0].messageFile?.filePath())
        try world.tapVoice(0)
        voice.seek(messageId: world.id(0), filePath: path, fraction: 1)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "a seek to the end: the note moved stays, nothing follows")
        XCTAssertFalse(voice.isPlaying, "a seek to the end")
        try world.tapVoice(0)
        voice.seek(messageId: world.id(0), filePath: path, fraction: 0.9)
        try waitFor("it plays to its end", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "0.2 s left by the hand: its end is the hand's")
        // A seek that leaves 400 ms or more: its own end.
        try world.tapVoice(1)
        let second = try XCTUnwrap(world.rows[1].messageFile?.filePath())
        voice.seek(messageId: world.id(1), filePath: second, fraction: 0.2)
        try waitFor("its own end starts the next one") { voice.activeMessageId == world.id(2) && voice.isPlaying }
    }

    /// Leaving the conversation: the voice note plays on behind it (iOS plays on), and nothing follows its end; nor when
    /// the person came back before it ended: the conversation was not open all the while it played.
    func testLeavingTheConversationStartsNothing() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        world.leave()
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "nothing follows once the conversation left")

        world.comeBack()
        try world.tapVoice(0)
        world.leave()
        world.comeBack()
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "left on the way and back: nothing follows")

        try world.tapVoice(0)
        try waitFor("open all the while, the next one follows") { voice.activeMessageId == world.id(1) && voice.isPlaying }
    }

    /// KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 6, item 3): a voice note started while the
    /// conversation stood away (in the chat's gallery, with the one player) starts nothing at its end, though the
    /// conversation came back before it ended; one started there again chains on.
    func testANoteStartedAwayStartsNothingThoughTheConversationCameBack() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        let path = try XCTUnwrap(world.rows[0].messageFile?.filePath())
        world.leave()
        XCTAssertTrue(voice.togglePlayback(messageId: world.id(0), filePath: path))
        world.comeBack()
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0),
                       "a note started away chained on once the conversation was back")

        try world.tapVoice(0)
        try waitFor("started in the conversation, the next one follows") {
            voice.activeMessageId == world.id(1) && voice.isPlaying
        }
    }

    /// A call, a recording, another sound taking the audio or the headphones gone: what plays pauses (the call aside,
    /// which the chain hears at the end) and nothing follows.
    func testACallARecordingAnotherSoundOrTheHeadphonesGoneEndTheChain() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        let stops: [(String, () -> Void)] = [
            ("a call", { PlayNextChain.callIsOn = { true } }),
            ("a recording", { PlayNext.recordingStarts() }),
            ("another sound", {
                NotificationCenter.default.post(name: .AVAudioSessionInterruption, object: nil, userInfo: [
                    AVAudioSessionInterruptionTypeKey: NSNumber(value: AVAudioSessionInterruptionType.began.rawValue)])
            }),
            ("the headphones gone", {
                NotificationCenter.default.post(name: .AVAudioSessionRouteChange, object: nil, userInfo: [
                    AVAudioSessionRouteChangeReasonKey: NSNumber(value: AVAudioSessionRouteChangeReason.oldDeviceUnavailable.rawValue)])
            }),
        ]
        for (name, stop) in stops {
            PlayNextChain.callIsOn = { false }
            voice.stop()
            try world.tapVoice(0)
            XCTAssertTrue(voice.isPlaying, name)
            stop()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 1.2))
            XCTAssertEqual(voice.activeMessageId, world.id(0), "\(name): nothing follows")
            XCTAssertFalse(voice.isPlaying, name)
        }
    }

    /// Only what is below counts: a voice note above the one that ended is never played.
    func testAVoiceNoteAboveIsNeverPlayed() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: true, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(1)
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(1), "the one above stays")
    }

    /// A circle below while the person reads elsewhere is not on the screen: the chain ends at it.
    func testACircleOffTheScreenEndsTheChain() throws {
        var rows: [PlayNextWorld.Row] = [.voice(ours: false, here: true, seconds: 1)]
        rows += Array(repeating: .text(ours: false), count: 24)
        rows.append(.circle(ours: false, here: true, seconds: 1))
        rows += Array(repeating: .text(ours: true), count: 24)
        let world = try open(rows)
        let table = try XCTUnwrap(world.table)
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        table.scrollToRow(at: IndexPath(row: 0, section: 0), at: .bottom, animated: false)
        table.layoutIfNeeded()
        let offset = table.contentOffset
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertFalse(VideoCirclePlayer.shared.withSound, "the circle out of view does not play")
        XCTAssertEqual(table.contentOffset, offset, "the log stays where the person reads")
    }

    /// An audio file played to its end starts nothing: it is a document with a player of its own.
    func testAnAudioFileStartsNoChain() throws {
        let world = try open([.audioFile(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        let path = try XCTUnwrap(world.rows[0].messageFile?.filePath())
        XCTAssertTrue(voice.togglePlayback(messageId: world.id(0), filePath: path, atOwnSpeed: true))
        try waitFor("it ends", timeout: 3) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0))
    }

    /// The next one waits for a tap (Accept): the chain ends at it, fetches nothing, and plays nothing past it.
    func testANextOneThatWaitsForATapEndsTheChain() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: false, seconds: 1),
                              .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it ends", timeout: 2) { !voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(voice.activeMessageId, world.id(0), "the chain ends at the one that waits")
        XCTAssertNil(try XCTUnwrap(world.screen).playNextWaits, "nothing is waited for")
        XCTAssertEqual(world.files.accepted, [], "nothing is fetched")
    }

    /// The next one's bytes are coming by themselves: the chain waits, and it plays once they are whole.
    func testANextOneComingByItselfIsWaitedFor() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: false, seconds: 1)])
        world.realm.beginWriteTransaction()
        world.rows[1].messageFile?.fileType = .loading
        try world.realm.commitWriteTransaction()
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        let screen = try XCTUnwrap(world.screen)
        try waitFor("the chain waits for it") { screen.playNextWaits == world.id(1) }
        try world.arrive(1)
        try waitFor("whole, it plays") { voice.activeMessageId == world.id(1) && voice.isPlaying }
    }

    /// The log follows a person who follows: the one that ended was seen and the next one stands below the visible
    /// part; it is brought whole into view. One reading elsewhere is left where they read, and a voice note plays.
    func testTheLogFollowsOnlyAPersonWhoFollows() throws {
        var rows: [PlayNextWorld.Row] = [.voice(ours: false, here: true, seconds: 1)]
        rows += Array(repeating: .text(ours: false), count: 24)
        rows.append(.voice(ours: true, here: true, seconds: 1))
        rows += Array(repeating: .text(ours: true), count: 24)
        let world = try open(rows)
        let table = try XCTUnwrap(world.table)
        let voice = ChatVoiceMessagePlayer.shared
        _ = try world.cell(of: 0)
        XCTAssertFalse(try world.isWhollyShown(25), "the next one is out of view")
        try world.tapVoice(0)
        try waitFor("the next one plays") { voice.activeMessageId == world.id(25) && voice.isPlaying }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: KQMotion.layout + 0.1))
        XCTAssertTrue(try world.isWhollyShown(25), "the log brought it whole into view")
        voice.stop()

        // Reading elsewhere: the newest rows in view, far from the one that plays.
        _ = try world.cell(of: 0)
        try world.tapVoice(0)
        table.scrollToRow(at: IndexPath(row: 0, section: 0), at: .bottom, animated: false)
        table.layoutIfNeeded()
        let offset = table.contentOffset
        try waitFor("the next one plays where it stands") { voice.activeMessageId == world.id(25) && voice.isPlaying }
        XCTAssertEqual(table.contentOffset, offset, "the log stays where the person reads")
    }

    /// A circle plays with sound only while at least half of it is on the screen (VIDEO-MESSAGES.md section 5,
    /// PLAY-NEXT.md section 6): scrolled to 40 % it stops; at 60 % it plays on.
    func testACircleWithSoundStopsUnderHalfOnTheScreen() throws {
        var rows: [PlayNextWorld.Row] = Array(repeating: .text(ours: false), count: 20)
        rows.append(.circle(ours: false, here: true, seconds: 4))
        rows += Array(repeating: .text(ours: true), count: 20)
        let world = try open(rows)
        let table = try XCTUnwrap(world.table)
        let circles = VideoCirclePlayer.shared
        for (share, plays) in [(CGFloat(0.6), true), (0.4, false)] {
            circles.stopAll()
            try world.tapCircle(20)
            XCTAssertTrue(circles.playsWithSound(id: world.id(20)))
            RunLoop.main.run(until: Date(timeIntervalSinceNow: KQMotion.layout + 0.1))
            let cell = try XCTUnwrap(try world.cell(of: 20) as? ChatCircleCell)
            try world.place(cell.circleView, shown: share)
            VideoCircleAutoplay.of(table).update()
            XCTAssertEqual(circles.playsWithSound(id: world.id(20)), plays, "\(Int(share * 100)) % on the screen")
        }
    }

    /// A circle seen 55 % at the upper edge of the log, tapped: it grows upwards (the log is a table turned upside down)
    /// and would stand under half on the screen; the log moves the least that shows it half, and it plays on.
    func testAGrownCircleAtTheUpperEdgeIsBroughtHalfIntoViewAndPlaysOn() throws {
        var rows: [PlayNextWorld.Row] = Array(repeating: .text(ours: false), count: 20)
        rows.append(.circle(ours: false, here: true, seconds: 4))
        rows += Array(repeating: .text(ours: true), count: 20)
        let world = try open(rows)
        let table = try XCTUnwrap(world.table)
        let circles = VideoCirclePlayer.shared
        var cell = try XCTUnwrap(try world.cell(of: 20) as? ChatCircleCell)
        try world.place(cell.circleView, shown: 0.55, atTop: true)
        cell.circleView.onTap?()
        XCTAssertTrue(circles.playsWithSound(id: world.id(20)))
        RunLoop.main.run(until: Date(timeIntervalSinceNow: KQMotion.layout + 0.2))
        cell = try XCTUnwrap(table.visibleCells.compactMap { $0 as? ChatCircleCell }.first { $0.messageId == world.id(20) })
        XCTAssertEqual(cell.picture?.size.width, ChatCircleCell.grownSide)
        XCTAssertGreaterThanOrEqual(world.shownShare(of: cell.circleView), VideoCircleAutoplay.soundShown, "half on the screen")
        VideoCircleAutoplay.of(table).update()
        XCTAssertTrue(circles.playsWithSound(id: world.id(20)), "it plays on")
    }

    /// KHANDAQ (the audit of MSG-34, 2l): a text of the chat goes (a delete of the other side, the sweep of auto-delete)
    /// while a circle plays with sound, and in that moment, before the table hears of it, a voice note is tapped: the
    /// circle stops and shrinks back. Its row is measured again once the table is told; an empty update of the table
    /// before that made UIKit throw on the count of its rows ("Invalid batch updates"), which stops the app.
    func testACircleThatShrinksBeforeTheTableHearsOfARowThatWentThrowsNothing() throws {
        let world = try open([.circle(ours: false, here: true, seconds: 2), .voice(ours: false, here: true, seconds: 1),
                              .text(ours: false)])
        let circles = VideoCirclePlayer.shared, voice = ChatVoiceMessagePlayer.shared
        let circle = world.id(0)
        let note = try XCTUnwrap(try world.cell(of: 1) as? ChatGenericFileCell)
        try world.tapCircle(0)
        try waitFor("the circle plays with sound") { circles.playsWithSound(id: circle) }
        let cell = try XCTUnwrap(try world.cell(of: 0) as? ChatCircleCell)
        XCTAssertEqual(cell.picture?.size.width, ChatCircleCell.grownSide, "grown, as a tap plays it")

        try world.remove([2])
        note.voicePlayTogglePressed()
        XCTAssertFalse(circles.playsWithSound(id: circle), "the circle plays on beside the voice note")
        XCTAssertTrue(voice.isPlaying)
        try waitFor("the table hears of the text that went") { world.table?.numberOfRows(inSection: 0) == 2 }
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the voice note that plays goes at
    /// its end: it stops, and the note below does not start after it. The end of another message leaves it playing.
    func testAVoiceNoteThatGoesAtItsEndStopsAndNothingFollows() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .text(ours: true),
                              .voice(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        let first = world.id(0)
        XCTAssertTrue(voice.isPlaying)
        try end([1], of: world)
        XCTAssertEqual(voice.activeMessageId, first, "the end of a text stopped the note")
        XCTAssertTrue(voice.isPlaying)

        try end([0], of: world)
        XCTAssertNil(voice.activeMessageId)
        XCTAssertFalse(voice.isPlaying)
        XCTAssertNil(voice.state(for: first), "a spot of the note that went is kept")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 1.3))
        XCTAssertFalse(voice.isPlaying, "the note below started after the one that went")
        XCTAssertNil(voice.activeMessageId)
    }

    /// A circle that plays with sound goes at its end: it stops at once, in the turn the sweep tells of it, and not only
    /// once the table takes its row out (whose cell, leaving the window, stopped it a turn or an animation later); the
    /// voice note below does not start after it.
    func testACircleThatGoesAtItsEndStops() throws {
        let world = try open([.circle(ours: false, here: true, seconds: 1), .voice(ours: false, here: true, seconds: 1)])
        let circles = VideoCirclePlayer.shared, voice = ChatVoiceMessagePlayer.shared
        try world.tapCircle(0)
        let circle = world.id(0)
        try waitFor("the circle plays with sound") { circles.playsWithSound(id: circle) }

        try world.remove([0])
        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: [circle]])
        XCTAssertFalse(circles.playsWithSound(id: circle), "the circle that went plays on until its row is taken out")
        XCTAssertNotEqual(circles.currentId, circle, "the circle that went still plays")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 1.3))
        XCTAssertFalse(circles.playsWithSound(id: circle))
        XCTAssertFalse(voice.isPlaying, "the voice note below started after the circle that went")
    }

    // MARK: - Helpers

    /// The rows of `world` at `indexes` go at their end, as the book takes them: out of the profile, then its word, as the
    /// app hears it (ToxNotificationBridge).
    private func end(_ indexes: [Int], of world: PlayNextWorld) throws {
        let ids = indexes.map { world.id($0) }
        try world.remove(indexes)
        NotificationCenter.default.post(name: .octAutoDeleteDidRemoveMessages, object: nil,
                                        userInfo: [kOCTAutoDeleteRemovedIdentifiersKey: ids])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
    }

    private func open(_ rows: [PlayNextWorld.Row], group: Bool = false) throws -> PlayNextWorld {
        let world = try PlayNextWorld(rows, group: group)
        worlds.append(world)
        return world
    }

    private func waitFor(_ what: String, timeout: TimeInterval = 4, _ condition: () -> Bool) throws {
        let until = Date(timeIntervalSinceNow: timeout)
        while !condition() && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        XCTAssertTrue(condition(), what)
    }
}

/// A conversation with Amina, or a group with her, in a profile of the test's own, opened in a window of a phone, with the
/// rows a test asks for, the oldest first: texts, voice notes, circles and audio files, each here or not. The sounds are
/// silence made by the test, the circles a clip made by the test; the players play at volume 0.
final class PlayNextWorld {
    enum Row {
        case text(ours: Bool)
        case voice(ours: Bool, here: Bool, seconds: Double)
        case circle(ours: Bool, here: Bool, seconds: Int)
        case audioFile(ours: Bool, here: Bool, seconds: Double)
    }

    let realm: RLMRealm
    let chat: OCTChat
    let window: UIWindow
    let files: RecordingFiles
    /// The messages of the rows, in the order they were asked for (the oldest first).
    let rows: [OCTMessageAbstract]
    private(set) weak var screen: PlayNextScreen?
    private var held: [AnyObject] = []
    private let directory: URL
    private let isGroup: Bool

    init(_ specs: [Row], group: Bool = false) throws {
        isGroup = group
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("play-next-\(UUID().uuidString)",
                                                                                      isDirectory: true)
        self.directory = directory
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)

        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        let chat: OCTChat
        let theirId: String
        if group {
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 2
            realmManager.add(chat)
            theirId = "peer-7"
        }
        else {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.nickname = "Amina"
            friend.publicKey = String(repeating: "3C7D", count: 16)
            friend.capabilities2 = ""
            realmManager.add(friend)
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
            theirId = friend.uniqueIdentifier
        }
        self.chat = chat
        let realm: RLMRealm = realmManager.realm
        self.realm = realm
        let start: TimeInterval = 1_800_000_000
        var rows: [OCTMessageAbstract] = []

        realm.beginWriteTransaction()
        for (index, spec) in specs.enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            let ours: Bool
            switch spec {
                case .text(let mine):
                    ours = mine
                    let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                    text.text = "Row \(index)"
                    text.isDelivered = mine
                    message.messageText = text
                case .voice(let mine, let here, let seconds):
                    ours = mine
                    let name = VoiceMessageHelper.makeOutgoingFileName()
                    message.messageFile = try PlayNextWorld.file(name: name, ours: mine, here: here, in: directory) { url in
                        try PlayNextWorld.silence(seconds: seconds, to: url)
                    }
                case .circle(let mine, let here, let seconds):
                    ours = mine
                    let name = VideoMessage.newFileName()
                    let file = try PlayNextWorld.file(name: name, ours: mine, here: here, in: directory) { url in
                        try ShotCircleClip.write(to: url, hue: 0.3, seconds: seconds)
                    }
                    // A circle is read from its Tox file id to a person, from the group file's id in a group.
                    if group {
                        file.groupMsgIdHashHex = ShotCircleClip.tagHex(durationMs: seconds * 1_000)
                    }
                    else {
                        file.fileIdHex = ShotCircleClip.tagHex(durationMs: seconds * 1_000)
                    }
                    message.messageFile = file
                case .audioFile(let mine, let here, let seconds):
                    ours = mine
                    message.messageFile = try PlayNextWorld.file(name: "Talk \(index).m4a", ours: mine, here: here,
                                                                 in: directory) { url in
                        try PlayNextWorld.silence(seconds: seconds, to: url)
                    }
            }
            message.senderUniqueIdentifier = ours ? nil : theirId
            realm.add(message)
            rows.append(message)
        }
        chat.lastReadDateInterval = start + 60 * TimeInterval(specs.count + 1)
        try realm.commitWriteTransaction()
        self.rows = rows

        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = RecordingFiles()
        self.files = files
        // A window of the app's scene where there is one, as the app draws its screens (and as a picture of it is taken).
        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        }
        else {
            window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        }
        self.window = window
        let screen: UIViewController & PlayNextScreen
        if group {
            let groups = OCTSubmanagerGroupsMock()
            groups.realm = realm
            groups.selfPublicKey = String(repeating: "F6", count: 28) + "FFFF0006"
            let friends = OCTSubmanagerFriendsMock()
            let delegate = QuietPlayNextGroup()
            held = [realmManager, chats, objects, user, delegate, files, groups, friends]
            screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        }
        else {
            let delegate = QuietPlayNextConversation()
            held = [realmManager, chats, objects, user, delegate, files]
            screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        }
        self.screen = screen
        window.overrideUserInterfaceStyle = .light
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        // UIKit says viewDidAppear once such a window is up, but not always in a whole run, after the windows other tests
        // leave behind (AirConversationModelTests): the test says it itself.
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        screen.viewDidAppear(false)
        window.layoutIfNeeded()
    }

    /// A file of the row: written to the folder of the test for ours and for theirs that is here; theirs not here waits
    /// for Accept with nothing on the disk.
    private static func file(name: String, ours: Bool, here: Bool, in directory: URL,
                             write: (URL) throws -> Void) throws -> OCTMessageFile {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.isDelivered = ours
        let url = directory.appendingPathComponent(name)
        if here || ours {
            try write(url)
            file.internalSetFilePath(url.path)
            file.fileSize = Int64(ShotCircleClip.size(of: url))
            file.fileType = .ready
        }
        else {
            file.fileSize = 20_000
            file.fileType = .waitingConfirmation
        }
        return file
    }

    /// The file of a row of theirs comes whole: written where it waits and marked here, as objcTox does at its end.
    func arrive(_ row: Int, seconds: Double = 1) throws {
        let message = rows[row]
        let url = directory.appendingPathComponent(message.messageFile?.fileName ?? "arrived.file.m4a")
        try PlayNextWorld.silence(seconds: seconds, to: url)
        realm.beginWriteTransaction()
        message.messageFile?.internalSetFilePath(url.path)
        message.messageFile?.fileType = .ready
        try realm.commitWriteTransaction()
    }

    /// The rows at `indexes` go from the profile on this thread, as a delete writes them: the messages of the log lose
    /// them at once, and the table hears of it on a later turn of the loop.
    func remove(_ indexes: [Int]) throws {
        realm.beginWriteTransaction()
        for index in indexes {
            realm.delete(rows[index])
        }
        try realm.commitWriteTransaction()
    }

    var table: UITableView? {
        guard let screen = screen as? UIViewController else {
            return nil
        }
        var views: [UIView] = [screen.view]
        while let view = views.popLast() {
            if let table = view as? UITableView {
                return table
            }
            views.append(contentsOf: view.subviews)
        }
        return nil
    }

    /// The cell of `row`, scrolled to.
    func cell(of row: Int) throws -> UITableViewCell {
        let table = try XCTUnwrap(self.table)
        let screen = try XCTUnwrap(self.screen)
        let id = rows[row].uniqueIdentifier
        for index in 0..<table.numberOfRows(inSection: 0)
            where screen.messageEntry(atDisplayIndex: index).message.uniqueIdentifier == id {
            let path = IndexPath(row: index, section: 0)
            table.scrollToRow(at: path, at: .middle, animated: false)
            table.layoutIfNeeded()
            return try XCTUnwrap(table.cellForRow(at: path), "row \(index) not drawn")
        }
        throw NSError(domain: "PlayNextWorld", code: 1, userInfo: [NSLocalizedDescriptionKey: "no row \(row)"])
    }

    /// The row stands whole in the part of the log the screen shows (less the bars and the field), without scrolling.
    func isWhollyShown(_ row: Int) throws -> Bool {
        let table = try XCTUnwrap(self.table)
        let screen = try XCTUnwrap(self.screen)
        let id = rows[row].uniqueIdentifier
        for index in 0..<table.numberOfRows(inSection: 0)
            where screen.messageEntry(atDisplayIndex: index).message.uniqueIdentifier == id {
            let place = PlayNextPlace(table: table)
            let span = place.span(of: table.rectForRow(at: IndexPath(row: index, section: 0)))
            return PlayNext.isWholeInView(span, in: place.view)
        }
        return false
    }

    /// A tap on the play button of the voice note of `row`, as a finger makes it.
    func tapVoice(_ row: Int) throws {
        let cell = try XCTUnwrap(try cell(of: row) as? ChatGenericFileCell)
        cell.voicePlayTogglePressed()
    }

    /// A tap on the circle of `row`.
    func tapCircle(_ row: Int) throws {
        let cell = try XCTUnwrap(try cell(of: row) as? ChatCircleCell)
        cell.circleView.onTap?()
    }

    func id(_ row: Int) -> String {
        return rows[row].uniqueIdentifier
    }

    /// The conversation leaves the screen, as Back does.
    func leave() {
        (screen as? UIViewController)?.viewWillDisappear(false)
    }

    /// Scrolls the log so that `share` of `view` stands inside the part of the log the screen shows (less the bars and the
    /// field), the rest beyond its lower edge, or beyond its upper edge with `atTop`.
    func place(_ view: UIView, shown share: CGFloat, atTop: Bool = false) throws {
        let table = try XCTUnwrap(self.table)
        for _ in 0..<3 {
            let circle = view.convert(view.bounds, to: window)
            let edges = shownEdges()
            let delta = atTop ? edges.upper + share * circle.height - circle.maxY : edges.lower - share * circle.height - circle.minY
            guard abs(delta) > 0.5 else {
                return
            }
            // A table turned upside down moves its rows down the screen as its offset grows.
            table.contentOffset.y += table.transform.d < 0 ? delta : -delta
            table.layoutIfNeeded()
        }
        XCTAssertEqual(shownShare(of: view), share, accuracy: 0.01, "placed")
    }

    /// The upper and the lower edge, in the window, of the part of the log the screen shows.
    func shownEdges() -> (upper: CGFloat, lower: CGFloat) {
        guard let table = table else {
            return (0, 0)
        }
        let insets = table.adjustedContentInset
        let inverted = table.transform.d < 0
        let frame = table.convert(table.bounds, to: window)
        return (frame.minY + (inverted ? insets.bottom : insets.top), frame.maxY - (inverted ? insets.top : insets.bottom))
    }

    /// How much of `view`'s height stands in the part of the log the screen shows.
    func shownShare(of view: UIView) -> CGFloat {
        let frame = view.convert(view.bounds, to: window)
        let edges = shownEdges()
        guard frame.height > 0 else {
            return 0
        }
        return max(0, min(frame.maxY, edges.lower) - max(frame.minY, edges.upper)) / frame.height
    }

    /// The conversation is on the screen again.
    func comeBack() {
        (screen as? UIViewController)?.viewWillAppear(false)
        (screen as? UIViewController)?.viewDidAppear(false)
        window.layoutIfNeeded()
    }

    func close() {
        ChatVoiceMessagePlayer.shared.stop()
        VideoCirclePlayer.shared.stopAll()
        window.rootViewController = nil
        window.isHidden = true
        held.removeAll()
        try? FileManager.default.removeItem(at: directory)
    }

    /// `seconds` of silence in an M4A (AAC), as a voice note is written.
    static func silence(seconds: Double, to url: URL) throws {
        try? FileManager.default.removeItem(at: url)
        let rate = 16_000.0
        let format = try XCTUnwrap(AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: 1, interleaved: false))
        let settings: [String: Any] = [AVFormatIDKey: Int(kAudioFormatMPEG4AAC), AVSampleRateKey: rate, AVNumberOfChannelsKey: 1,
                                       AVEncoderBitRateKey: 24_000]
        let file = try AVAudioFile(forWriting: url, settings: settings, commonFormat: .pcmFormatFloat32, interleaved: false)
        let frames = AVAudioFrameCount(rate * seconds)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames))
        buffer.frameLength = frames
        try XCTUnwrap(buffer.floatChannelData)[0].initialize(repeating: 0, count: Int(frames))
        try file.write(from: buffer)
    }
}

/// The files manager of the conversation, which remembers the files it was asked to fetch.
final class RecordingFiles: OCTSubmanagerFilesMock {
    private(set) var accepted: [String] = []

    override func acceptFileTransfer(_ message: OCTMessageAbstract, failureBlock: ((Error) -> Void)? = nil) {
        accepted.append(message.uniqueIdentifier)
    }
}

private final class QuietPlayNextGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class QuietPlayNextConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
