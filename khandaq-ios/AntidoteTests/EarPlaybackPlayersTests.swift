// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the ear with the app's own conversations and players. A voice note or
/// a circle with sound that plays in a conversation goes on at the ear, pauses where it is when the phone leaves it, the
/// next one of a chain plays there, a recording gives the session back, and the chat sounds keep quiet. The phone is the
/// tests' own (FakeEarPhone): no sensor of the computer and no session that records; the files are silence, the players
/// play at volume 0.
final class EarPlaybackPlayersTests: XCTestCase {
    private var worlds: [PlayNextWorld] = []
    private var phone: FakeEarPhone!
    private var savedPhone: EarPhone!
    private let ear = EarPlayback.shared

    override func setUp() {
        super.setUp()
        VideoCirclePlayer.soundVolume = 0
        VideoCircleAutoplay.conditions = {
            VideoCircleAutoplay.Conditions(reduceMotion: false, lowPower: false, active: true,
                                           soundPlays: VideoCirclePlayer.shared.withSound)
        }
        PlayNextChain.announce = { _ in }
        PlayNextChain.reduceMotion = { false }
        PlayNextChain.callIsOn = { false }
        savedPhone = ear.phone
        ear.forget()
        phone = FakeEarPhone()
        phone.pausesThePlayers = true
        ear.phone = phone
    }

    override func tearDown() {
        worlds.forEach { $0.close() }
        worlds.removeAll()
        ear.forget()
        ear.phone = savedPhone
        VideoCircleAutoplay.conditions = { VideoCircleAutoplay.Conditions.now }
        PlayNextChain.announce = { words in
            guard UIAccessibilityIsVoiceOverRunning() else {
                return
            }
            UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, words)
        }
        PlayNextChain.reduceMotion = { UIAccessibilityIsReduceMotionEnabled() }
        PlayNextChain.callIsOn = { InlineVideoPlayer.isCallActive() }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        super.tearDown()
    }

    /// A voice note in a conversation goes on at the ear from where it was, and pauses where it is when the phone leaves
    /// the ear.
    func testAVoiceNoteGoesOnAtTheEarAndPausesWhereItIsWhenTakenAway() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 4)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        raise()
        XCTAssertTrue(ear.atTheEar)
        XCTAssertTrue(voice.isPlaying, "it goes on")
        let atTheEar = try XCTUnwrap(voice.state(for: world.id(0))).currentTime
        XCTAssertGreaterThan(atTheEar, 0, "from where it was, not from the start")

        ear.reading(near: false)
        phone.pass(EarPlayback.farMs)
        XCTAssertFalse(voice.isPlaying, "taken from the ear, it pauses")
        XCTAssertEqual(voice.activeMessageId, world.id(0))
        XCTAssertGreaterThanOrEqual(try XCTUnwrap(voice.state(for: world.id(0))).currentTime, atTheEar, "where it is")
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.suffix(4)), ["pause all", "session back", "may sleep", "sensor off"])
    }

    /// In a group the same, and the group leaving the screen at the ear pauses the voice note.
    func testInAGroupAVoiceNoteGoesToTheEarToo() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 4)], group: true)
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        XCTAssertTrue(ear.atTheEar)
        world.leave()
        XCTAssertFalse(voice.isPlaying)
        XCTAssertFalse(ear.atTheEar)
    }

    /// A circle with sound goes on at the ear and pauses when the phone leaves it.
    func testACircleWithSoundGoesOnAtTheEarAndPausesWhenTakenAway() throws {
        let world = try open([.circle(ours: false, here: true, seconds: 3)])
        let circles = VideoCirclePlayer.shared
        try world.tapCircle(0)
        try waitFor("it plays with sound and the sensor is read") { circles.playsWithSound(id: world.id(0)) && ear.reads }
        raise()
        XCTAssertTrue(ear.atTheEar)
        XCTAssertFalse(circles.isPaused)
        ear.reading(near: false)
        phone.pass(EarPlayback.farMs)
        XCTAssertTrue(circles.isPaused, "taken from the ear, it pauses")
        XCTAssertTrue(circles.playsWithSound(id: world.id(0)), "where it is")
    }

    /// The next one of a chain plays at the ear, a circle after a voice note too; at the end the session goes back with
    /// no pause, and the screen stays off until the phone leaves the ear.
    func testTheNextOnesOfAChainPlayAtTheEar() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .circle(ours: false, here: true, seconds: 1)])
        let voice = ChatVoiceMessagePlayer.shared, circles = VideoCirclePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        XCTAssertTrue(ear.atTheEar)
        try waitFor("the circle plays next", timeout: 5) { circles.playsWithSound(id: world.id(1)) }
        XCTAssertTrue(ear.atTheEar)
        XCTAssertEqual(phone.asked.last, "plays at the ear", "in the session of the ear")
        try waitFor("it ends", timeout: 5) { !circles.withSound }
        phone.pass(EarPlayback.settleMs)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(phone.asked.contains("pause all"))
        XCTAssertEqual(Array(phone.asked.suffix(2)), ["session back", "may sleep"])
        XCTAssertTrue(ear.reads, "the screen stays off at the ear")
        ear.reading(near: false)
        XCTAssertFalse(ear.reads)
    }

    /// A chain that waits for the bytes of the next one keeps the ear; the next one plays there once they came.
    func testAChainThatWaitsKeepsTheEar() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 1), .voice(ours: false, here: false, seconds: 1)])
        world.realm.beginWriteTransaction()
        world.rows[1].messageFile?.fileType = .loading
        try world.realm.commitWriteTransaction()
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        let screen = try XCTUnwrap(world.screen)
        try waitFor("the chain waits", timeout: 5) { screen.playNextWaits == world.id(1) }
        phone.pass(EarPlayback.settleMs * 3)
        XCTAssertTrue(ear.atTheEar, "a chain that waits keeps the ear")
        try world.arrive(1)
        try waitFor("whole, it plays") { voice.activeMessageId == world.id(1) && voice.isPlaying }
        XCTAssertTrue(ear.atTheEar)
        XCTAssertEqual(phone.asked.last, "plays at the ear")
    }

    /// The conversation leaves the screen at the ear: the voice note pauses, which would play on behind it otherwise.
    func testLeavingTheConversationAtTheEarPausesTheVoiceNote() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 4)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        world.leave()
        XCTAssertFalse(voice.isPlaying)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.suffix(3)), ["pause all", "session back", "may sleep"])
    }

    /// A voice note that plays on behind a conversation that left goes to the ear in the next one shown.
    func testAVoiceNoteGoesToTheEarInTheNextConversation() throws {
        let first = try open([.voice(ours: false, here: true, seconds: 4)])
        let voice = ChatVoiceMessagePlayer.shared
        try first.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        first.leave()
        XCTAssertTrue(voice.isPlaying, "it plays on behind")
        XCTAssertFalse(ear.reads, "no conversation on the screen")
        _ = try open([.text(ours: true)])
        XCTAssertTrue(ear.reads)
        raise()
        XCTAssertTrue(ear.atTheEar)
        XCTAssertTrue(voice.isPlaying)
    }

    /// A recording at the ear: it pauses what plays, and the session goes back before it takes its own.
    func testARecordingAtTheEarGivesTheSessionBack() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 4)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        PlayNext.recordingStarts()
        XCTAssertFalse(voice.isPlaying)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.suffix(2)), ["session back", "may sleep"])
    }

    /// A new message at the ear makes no sound: it would come out of the loudspeaker.
    func testTheChatSoundsKeepQuietAtTheEar() throws {
        let world = try open([.voice(ours: false, here: true, seconds: 4)])
        let voice = ChatVoiceMessagePlayer.shared
        try world.tapVoice(0)
        try waitFor("it plays and the sensor is read") { voice.isPlaying && ear.reads }
        raise()
        XCTAssertTrue(ear.atTheEar)
        let player = AlertAudioPlayer.shared
        let before = player.lastChatSoundAt
        var decision = ChatSoundDecision()
        decision.sound = .messageIn
        XCTAssertTrue(decision.movesBurstClock)
        player.play(decision)
        XCTAssertEqual(player.lastChatSoundAt, before)
    }

    // MARK: - Helpers

    private func open(_ rows: [PlayNextWorld.Row], group: Bool = false) throws -> PlayNextWorld {
        let world = try PlayNextWorld(rows, group: group)
        worlds.append(world)
        return world
    }

    /// To the ear once the reading has gone on for a while.
    private func raise() {
        phone.pass(EarPlayback.startMs + 100)
        ear.reading(near: true)
    }

    private func waitFor(_ what: String, timeout: TimeInterval = 4, _ condition: () -> Bool) throws {
        let until = Date(timeIntervalSinceNow: timeout)
        while !condition() && Date() < until {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        XCTAssertTrue(condition(), what)
    }
}
