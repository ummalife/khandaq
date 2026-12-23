// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a phone of the tests' own for EarPlayback. Its clock moves only when a
/// test moves it, its sensor says what a test says, and it remembers what it was asked, in order. It never turns the
/// sensor of the computer on, nor sets up a session that records.
final class FakeEarPhone: EarPhone {
    private(set) var asked: [String] = []
    var nowMs = 10_000
    var hasSensor = true
    /// What plays; nil: what the app's players play now (IPhoneEar.playsNow).
    var plays: Bool?
    var onlyBuiltIn = true
    var inCall = false
    var microphoneAnswered = true
    /// The system gives the session of the ear.
    var earGiven = true
    /// Its pauses reach the app's players and chains, as the phone's do (IPhoneEar.leaveTheEar).
    var pausesThePlayers = false
    /// Something is near as the sensor turns on: it says so at once, to `ear`.
    var nearAsItTurnsOn = false
    weak var ear: EarPlayback?
    private(set) var awake = false
    private var tasks: [(at: Int, task: () -> Void)] = []

    func later(_ ms: Int, _ task: @escaping () -> Void) {
        tasks.append((at: nowMs + ms, task: task))
    }

    /// The clock moves `ms` on; what was due by then runs, the earliest first.
    func pass(_ ms: Int) {
        let until = nowMs + ms
        while let next = tasks.enumerated().filter({ $0.element.at <= until }).min(by: { $0.element.at < $1.element.at }) {
            tasks.remove(at: next.offset)
            nowMs = next.element.at
            next.element.task()
        }
        nowMs = until
    }

    func monitor(_ on: Bool) -> Bool {
        guard !on || hasSensor else {
            return false
        }
        asked.append(on ? "sensor on" : "sensor off")
        if on && nearAsItTurnsOn {
            ear?.reading(near: true)
        }
        return on
    }

    var somethingPlays: Bool {
        return plays ?? IPhoneEar.playsNow
    }

    func sessionToEar() -> Bool {
        asked.append("session to the ear")
        return earGiven
    }

    func sessionBack() {
        asked.append("session back")
    }

    func sessionForPlaying(atTheEar: Bool) {
        asked.append(atTheEar ? "plays at the ear" : "plays out loud")
    }

    func keepAwake(_ on: Bool) {
        awake = on
        asked.append(on ? "awake" : "may sleep")
    }

    func pauseAll() {
        asked.append("pause all")
        if pausesThePlayers {
            IPhoneEar.leaveTheEar()
        }
    }
}

/// KHANDAQ (task 49): the calls of an audio session, kept by a test; it throws where the test says.
final class FakeEarAudio: EarAudioSession {
    struct Refused: Error {}

    var category = AVAudioSessionCategoryPlayback
    var mode = AVAudioSessionModeSpokenAudio
    var options: AVAudioSessionCategoryOptions = [.allowBluetoothA2DP, .duckOthers]
    var microphoneAnswered = true
    var onlyBuiltIn = true
    private(set) var active = false
    /// The loudspeaker by force (overrideOutputAudioPort(.speaker)), as something before the ear may have left it.
    private(set) var forcedToTheLoudspeaker = true
    /// The system refuses to make it active.
    var refusesActive = false
    /// The system refuses a category with options.
    var refusesOptions = false
    private(set) var calls: [String] = []

    func setCategory(_ category: String, options: AVAudioSessionCategoryOptions) throws {
        calls.append("category")
        if refusesOptions && !options.isEmpty {
            throw Refused()
        }
        self.category = category
        self.options = options
    }

    func setMode(_ mode: String) throws {
        calls.append("mode")
        self.mode = mode
    }

    func outputNotOverridden() throws {
        calls.append("output")
        forcedToTheLoudspeaker = false
    }

    func setActive(_ active: Bool) throws {
        calls.append("active")
        if refusesActive && active {
            throw Refused()
        }
        self.active = active
    }
}

/// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): when the ear reads the sensor, when the sound goes to the earpiece,
/// and when it comes back, with a phone of the tests' own and its clock.
final class EarPlaybackStateTests: XCTestCase {
    private var phone: FakeEarPhone!
    private var ear: EarPlayback!
    private let chat = NSObject()

    override func setUp() {
        super.setUp()
        phone = FakeEarPhone()
        phone.plays = false
        ear = EarPlayback(phone: phone)
    }

    override func tearDown() {
        ear = nil
        phone = nil
        super.tearDown()
    }

    func testTheEarIsOnForIOS() {
        XCTAssertTrue(EarPlayback.onIOS, "on unless a phone shows the microphone in use for it")
        XCTAssertEqual(EarPlayback.startMs, 300)
        XCTAssertEqual(EarPlayback.farMs, 250)
    }

    /// A conversation on the screen and something that plays: the sensor is read; a near once the reading has gone on
    /// takes the sound to the earpiece, and the phone does not lock by itself.
    func testANearAfterTheStartTakesTheSoundToTheEar() {
        playInChat()
        XCTAssertTrue(ear.reads)
        XCTAssertEqual(phone.asked, ["sensor on"])
        phone.pass(EarPlayback.startMs)
        ear.reading(near: true)
        XCTAssertTrue(ear.atTheEar)
        XCTAssertEqual(phone.asked, ["sensor on", "session to the ear", "awake"])
        XCTAssertTrue(phone.awake)
    }

    /// A near in the first 300 ms was there before (a finger, a case): this sound stays on the loudspeaker and the sensor
    /// is let go, so that the screen comes on. The next sound reads it again.
    func testANearInTheFirst300MsLeavesThisSoundOnTheLoudspeaker() {
        playInChat()
        phone.pass(EarPlayback.startMs - 1)
        ear.reading(near: true)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(ear.reads, "the screen comes on")
        XCTAssertEqual(phone.asked, ["sensor on", "sensor off"])
        phone.pass(1_000)
        ear.reading(near: false)
        ear.reading(near: true)
        XCTAssertFalse(ear.atTheEar, "not for this sound")

        stopSound()
        phone.plays = true
        ear.soundMayHaveChanged()
        XCTAssertTrue(ear.reads, "the next sound reads it again")
        raise()
        XCTAssertTrue(ear.atTheEar)
    }

    /// Something near as the sensor turns on (a pocket, the phone face down): told at once, it is read as a near at the
    /// start, and the screen comes on.
    func testANearToldAsTheSensorTurnsOnLeavesTheSoundOnTheLoudspeaker() {
        phone.ear = ear
        phone.nearAsItTurnsOn = true
        playInChat()
        XCTAssertFalse(ear.reads, "the screen comes on")
        XCTAssertEqual(phone.asked, ["sensor on", "sensor off"])
        phone.nearAsItTurnsOn = false
        raise()
        XCTAssertFalse(ear.atTheEar, "not for this sound")
    }

    /// Taken from the ear for 250 ms: what plays pauses first, then the session goes back, the phone may lock and the
    /// sensor is let go.
    func testAFarThatLasts250MsPausesAndGivesTheLoudspeakerBack() {
        playInChat()
        raise()
        ear.reading(near: false)
        phone.pass(EarPlayback.farMs - 1)
        XCTAssertTrue(ear.atTheEar)
        phone.pass(1)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["pause all", "session back", "may sleep", "sensor off"])
        XCTAssertFalse(ear.reads)
        XCTAssertFalse(phone.awake)
    }

    func testAFarShorterThan250MsKeepsTheEar() {
        playInChat()
        raise()
        ear.reading(near: false)
        phone.pass(EarPlayback.farMs - 50)
        ear.reading(near: true)
        phone.pass(EarPlayback.farMs * 4)
        XCTAssertTrue(ear.atTheEar)
        XCTAssertEqual(phone.asked, ["sensor on", "session to the ear", "awake"])
    }

    /// Headphones or Bluetooth: the sensor is not read and nothing changes; once they go it is read, and as they come
    /// back the reading ends.
    func testHeadphonesKeepEverythingAsItWas() {
        phone.onlyBuiltIn = false
        playInChat()
        XCTAssertFalse(ear.reads)
        phone.pass(1_000)
        ear.reading(near: true)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(phone.asked, [])

        phone.onlyBuiltIn = true
        ear.routeChanged()
        XCTAssertTrue(ear.reads)
        phone.onlyBuiltIn = false
        ear.routeChanged()
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, ["sensor on", "sensor off"])
    }

    /// Headphones that come at the ear take the sound without a pause; the screen stays off until the phone leaves the
    /// ear.
    func testHeadphonesThatComeAtTheEarTakeTheSoundWithoutAPause() {
        playInChat()
        raise()
        phone.onlyBuiltIn = false
        ear.routeChanged()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["session back", "may sleep"])
        XCTAssertTrue(ear.reads, "the screen stays off at the ear")
        ear.reading(near: false)
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked.last, "sensor off")
    }

    /// The end at the ear: the session goes back once nothing played for a while, with no pause; the screen stays off
    /// until the phone leaves the ear, as after a call.
    func testTheEndAtTheEarGivesTheSessionBackAndTheScreenWaitsForTheFar() {
        playInChat()
        raise()
        phone.plays = false
        ear.soundMayHaveChanged()
        phone.pass(EarPlayback.settleMs - 1)
        XCTAssertTrue(ear.atTheEar, "the next one of a chain starts within it")
        phone.pass(1)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["session back", "may sleep"])
        XCTAssertTrue(ear.reads, "the screen stays off at the ear")
        ear.reading(near: false)
        XCTAssertFalse(ear.reads)
    }

    /// The next one of a chain keeps the ear, and plays in its session.
    func testTheNextOneOfAChainKeepsTheEar() {
        playInChat()
        raise()
        phone.plays = false
        ear.soundMayHaveChanged()
        phone.pass(EarPlayback.settleMs / 2)
        ear.sessionForPlaying()
        phone.plays = true
        ear.soundMayHaveChanged()
        phone.pass(EarPlayback.settleMs * 3)
        XCTAssertTrue(ear.atTheEar)
        XCTAssertEqual(phone.asked, ["sensor on", "session to the ear", "awake", "plays at the ear"])
    }

    func testOffTheEarWhatStartsPlaysOutLoud() {
        playInChat()
        ear.sessionForPlaying()
        XCTAssertEqual(phone.asked.last, "plays out loud")
    }

    /// The conversation leaves the screen at the ear: what plays pauses, then the session goes back. Another
    /// conversation's leaving is not this one's.
    func testLeavingTheConversationAtTheEarPauses() {
        playInChat()
        raise()
        ear.chatLeft(NSObject())
        XCTAssertTrue(ear.atTheEar)
        ear.chatLeft(chat)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["pause all", "session back", "may sleep"])
        XCTAssertTrue(ear.reads, "the screen stays off at the ear")
        ear.reading(near: false)
        XCTAssertFalse(ear.reads)
    }

    /// What started in one conversation goes to the ear in another that comes on the screen after it.
    func testWhatPlaysGoesToTheEarInTheNextConversationToo() {
        let other = NSObject()
        playInChat()
        ear.chatLeft(chat)
        XCTAssertFalse(ear.reads)
        ear.chatAppeared(other)
        XCTAssertTrue(ear.reads)
        raise()
        XCTAssertTrue(ear.atTheEar)
        ear.chatLeft(chat)
        XCTAssertTrue(ear.atTheEar, "the one shown now is another")
    }

    /// The app goes to the background at the ear (the side button): what plays pauses and everything goes back.
    func testTheBackgroundAtTheEarPauses() {
        playInChat()
        raise()
        let center = NotificationCenter.default
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        center.post(name: .UIApplicationWillEnterForeground, object: nil)
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["pause all", "session back", "may sleep", "sensor off"])
    }

    /// A recording that starts at the ear: the session goes back at once, before the recording takes its own; the
    /// recording paused what played itself.
    func testARecordingAtTheEarGivesTheSessionBackAtOnce() {
        playInChat()
        raise()
        ear.recordingStarts()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertEqual(Array(phone.asked.dropFirst(3)), ["session back", "may sleep"])
    }

    /// A call keeps the loudspeaker and the screen: nothing is read, and a call that came while it was read ends the
    /// reading at the next near.
    func testACallKeepsEverything() {
        phone.inCall = true
        playInChat()
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, [])

        phone.inCall = false
        ear.routeChanged()
        XCTAssertTrue(ear.reads)
        phone.inCall = true
        raise()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, ["sensor on", "sensor off"])
    }

    /// The microphone's permission not answered yet: a session that records would ask for it, so nothing is read and
    /// nothing is asked of the session, ever.
    func testWithTheMicrophoneNotAnsweredNothingIsAsked() {
        phone.microphoneAnswered = false
        playInChat()
        raise()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, [])
    }

    func testNothingIsReadWithoutSoundOrWithoutAConversation() {
        ear.chatAppeared(chat)
        XCTAssertFalse(ear.reads, "a conversation without sound")
        ear.chatLeft(chat)
        phone.plays = true
        ear.soundMayHaveChanged()
        XCTAssertFalse(ear.reads, "sound without a conversation")
        ear.chatAppeared(chat)
        XCTAssertTrue(ear.reads)
        stopSound()
        XCTAssertFalse(ear.reads, "the sound ended")
        XCTAssertEqual(phone.asked, ["sensor on", "sensor off"])
    }

    func testAPhoneWithoutTheSensorChangesNothing() {
        phone.hasSensor = false
        playInChat()
        raise()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, [])
    }

    /// The system refuses the session of the ear: the sound stays where it is and the screen comes on.
    func testASessionTheSystemRefusesKeepsTheLoudspeaker() {
        phone.earGiven = false
        playInChat()
        raise()
        XCTAssertFalse(ear.atTheEar)
        XCTAssertFalse(ear.reads)
        XCTAssertEqual(phone.asked, ["sensor on", "session to the ear", "sensor off"])
        XCTAssertFalse(phone.awake)
    }

    // MARK: - Helpers

    private func playInChat() {
        ear.chatAppeared(chat)
        phone.plays = true
        ear.soundMayHaveChanged()
    }

    /// To the ear once the reading has gone on for a while.
    private func raise() {
        phone.pass(EarPlayback.startMs + 100)
        ear.reading(near: true)
    }

    /// Nothing plays any more, for long enough.
    private func stopSound() {
        phone.plays = false
        ear.soundMayHaveChanged()
        phone.pass(EarPlayback.settleMs)
    }
}

/// KHANDAQ (task 49): the session of the ear plays and records without the loudspeaker, and the session is as before after
/// it; what starts at the ear plays there.
final class EarPlaybackSessionTests: XCTestCase {
    func testTheEarPlaysAndRecordsWithoutTheLoudspeakerAndThenTheSessionIsAsBefore() {
        let audio = FakeEarAudio()
        let session = EarSession(audio: audio)
        XCTAssertTrue(session.toEar())
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayAndRecord)
        XCTAssertFalse(audio.options.contains(.defaultToSpeaker), "the earpiece, not the loudspeaker")
        XCTAssertTrue(audio.options.contains(.allowBluetoothA2DP), "headphones that come take the sound")
        XCTAssertEqual(audio.mode, AVAudioSessionModeDefault)
        XCTAssertFalse(audio.forcedToTheLoudspeaker)
        XCTAssertTrue(audio.active)

        session.back(callHasIt: false)
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayback)
        XCTAssertEqual(audio.options, [.allowBluetoothA2DP, .duckOthers])
        XCTAssertEqual(audio.mode, AVAudioSessionModeSpokenAudio)
        XCTAssertNil(session.kept)
        let calls = audio.calls.count
        session.back(callHasIt: false)
        XCTAssertEqual(audio.calls.count, calls, "given back once")
    }

    func testASessionTheSystemRefusesIsLeftAsItWas() {
        let audio = FakeEarAudio()
        audio.refusesActive = true
        let session = EarSession(audio: audio)
        XCTAssertFalse(session.toEar())
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayback)
        XCTAssertEqual(audio.options, [.allowBluetoothA2DP, .duckOthers])
        XCTAssertEqual(audio.mode, AVAudioSessionModeSpokenAudio)
        XCTAssertNil(session.kept)
    }

    /// A call of ours that set the session up meanwhile keeps it.
    func testACallThatTookTheSessionKeepsIt() throws {
        let audio = FakeEarAudio()
        let session = EarSession(audio: audio)
        XCTAssertTrue(session.toEar())
        try audio.setCategory(AVAudioSessionCategoryPlayAndRecord, options: [.mixWithOthers])
        try audio.setMode(AVAudioSessionModeVoiceChat)
        session.back(callHasIt: true)
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayAndRecord)
        XCTAssertEqual(audio.options, [.mixWithOthers])
        XCTAssertEqual(audio.mode, AVAudioSessionModeVoiceChat)
    }

    /// What starts at the ear plays in the session of the ear; else in the app's playback session, as before.
    func testWhatStartsAtTheEarPlaysThereAndElseOutLoud() {
        let audio = FakeEarAudio()
        let session = EarSession(audio: audio)
        XCTAssertTrue(session.toEar())
        session.forPlaying(atTheEar: true)
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayAndRecord)
        XCTAssertTrue(audio.active)

        session.back(callHasIt: false)
        session.forPlaying(atTheEar: false)
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayback)
        XCTAssertEqual(audio.options, [.allowBluetoothA2DP])
        XCTAssertTrue(audio.active)
    }

    func testThePlaybackSessionWithoutOptionsWhenTheSystemRefusesThem() {
        let audio = FakeEarAudio()
        audio.refusesOptions = true
        EarSession(audio: audio).forPlaying(atTheEar: false)
        XCTAssertEqual(audio.category, AVAudioSessionCategoryPlayback)
        XCTAssertEqual(audio.options, [])
        XCTAssertTrue(audio.active)
    }
}
