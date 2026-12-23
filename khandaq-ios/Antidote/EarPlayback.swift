// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what EarPlayback reads of the phone and asks of it, on the main
/// queue. The app's is IPhoneEar; the tests give one of their own, so that no test turns the sensor on or sets up a
/// session that records.
protocol EarPhone: class {
    /// Milliseconds of a clock that only goes forward.
    var nowMs: Int { get }
    /// `task` on the main queue in `ms` milliseconds.
    func later(_ ms: Int, _ task: @escaping () -> Void)
    /// Proximity monitoring on or off. On: false when the phone has no sensor. While it is on, the system turns the
    /// screen off near the ear.
    func monitor(_ on: Bool) -> Bool
    /// A voice note, an audio file of a chat or a circle with sound plays, or a chain waits for the next one.
    var somethingPlays: Bool { get }
    /// The sound goes to the phone's own loudspeaker or earpiece, to nothing outside it.
    var onlyBuiltIn: Bool { get }
    /// A call, ours or the phone's.
    var inCall: Bool { get }
    /// The microphone's permission has its answer, granted or denied: a session that records asks nothing then.
    var microphoneAnswered: Bool { get }
    /// The audio session to the earpiece, the one before kept; false when the system refused it (as it was then).
    func sessionToEar() -> Bool
    /// The audio session as it was before the ear.
    func sessionBack()
    /// What a voice note or a circle that starts plays in: at the ear the session of the ear stays, else the session
    /// for playing.
    func sessionForPlaying(atTheEar: Bool)
    /// The phone does not lock by itself while the sound is at the ear, and as before after it.
    func keepAwake(_ on: Bool)
    /// What plays pauses and a chain ends, as when the headphones go (PlayNext.observeAudioTakenAway).
    func pauseAll()
}

/// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note, an audio file of a chat or a circle with sound, heard
/// with the phone at the ear, goes on through the earpiece where it is, and the screen goes off; taken from the ear, it
/// pauses. Everything on the main queue.
///
/// Off: nothing is read. Watching: a chat is on the screen, something plays with sound, and it could go to the
/// earpiece (no headphones, no call, the microphone's permission answered): the proximity sensor is read, the system
/// turning the screen off near it. At the ear: the session plays and records without the loudspeaker.
/// - A near within `startMs` of the start of the reading was there before it (a finger, a case, a pocket): this sound
///   stays on the loudspeaker and the sensor is let go, so that the screen comes on; the next sound reads it again.
///   Android waits for a far and a near there instead (DESIGN-ear-playback.md section 4).
/// - A near after that: to the ear.
/// - A far at the ear that lasts `farMs`: what plays pauses, then the session goes back; a shorter far is nothing.
/// - Headphones or Bluetooth that come at the ear: the session goes back without a pause.
/// - Silence at the ear (nothing plays `settleMs` after it stopped, and no chain waits), or a recording that starts:
///   the session goes back at once; the screen stays off until the phone leaves the ear, as after a call.
/// - The chat leaves the screen at the ear, or the app goes to the background: what plays pauses, then back.
final class EarPlayback {
    /// The ear on iOS. Off, every sound stays on the loudspeaker as before: for a phone that would show the microphone
    /// in use for the session of the ear (DESIGN-ear-playback.md section 3).
    static let onIOS = true
    /// A near this soon after the reading starts was there before it.
    static let startMs = 300
    /// A far at the ear counts once it has lasted this long.
    static let farMs = 250
    /// Silence counts once it has lasted this long: the next one of a chain starts within it.
    static let settleMs = 300

    /// Posted by IPhoneEar when the phone left the ear: the players pause and a chain ends (PlayNext).
    static let leftTheEar = Notification.Name("khandaq.ear.leftTheEar")

    static let shared = EarPlayback(phone: IPhoneEar(session: EarSession(audio: AVEarSession())))

    enum Mode {
        case off, watching, ear
    }

    /// The phone it asks; the tests put one of their own and give this one back.
    var phone: EarPhone
    private(set) var mode = Mode.off
    /// The conversation on the screen (ChatPrivateController, ChatGroupController).
    private weak var chat: AnyObject?
    private var inForeground = true
    private var sound = false
    private var watchingSinceMs = 0
    /// The last reading said near.
    private var near = false
    /// A near came at the start of this sound: the sensor is not read again until it ends.
    private var gaveUp = false
    /// The sensor is on by the ear's asking.
    private var monitoring = false
    /// The ear went while the phone was near: the sensor stays on until the phone leaves it, the screen off meanwhile.
    private var screenWaits = false
    /// A far at the ear, or a silence, that waits for its time; a newer one, or an event, takes its place.
    private var awayTask = 0
    private var settleTask = 0
    private var observers: [NSObjectProtocol] = []

    init(phone: EarPhone) {
        self.phone = phone
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .chatVoiceMessagePlayerStateDidChange, object: nil,
                                            queue: .main) { [weak self] _ in
            self?.soundMayHaveChanged()
        })
        observers.append(center.addObserver(forName: .AVAudioSessionRouteChange, object: nil, queue: .main) { [weak self] _ in
            self?.routeChanged()
        })
        observers.append(center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil,
                                            queue: .main) { [weak self] _ in
            self?.foreground(false)
        })
        observers.append(center.addObserver(forName: .UIApplicationWillEnterForeground, object: nil,
                                            queue: .main) { [weak self] _ in
            self?.foreground(true)
        })
    }

    deinit {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
    }

    /// The sound is at the ear: the chat sounds keep quiet (AlertAudioPlayer), and what starts plays there.
    var atTheEar: Bool {
        return mode == .ear
    }

    /// The sensor is read now; for the tests.
    var reads: Bool {
        return monitoring
    }

    /// The session a voice note or a circle that starts plays in (ChatVoiceMessagePlayer, VideoCirclePlayer): at the
    /// ear the session of the ear stays, so that the next one of a chain plays there too.
    func sessionForPlaying() {
        phone.sessionForPlaying(atTheEar: atTheEar)
    }

    // MARK: - What the app tells

    /// A conversation came on the screen (its viewDidAppear).
    func chatAppeared(_ chat: AnyObject) {
        self.chat = chat
        shownChanged()
    }

    /// It left the screen (its viewWillDisappear): at the ear, what plays pauses. Another shown since keeps it.
    func chatLeft(_ chat: AnyObject) {
        guard self.chat === chat else {
            return
        }
        self.chat = nil
        shownChanged()
    }

    /// The voice notes' player told a change, a circle played or stopped, a chain began or ended a wait: something
    /// plays now at once; nothing plays once `settleMs` passed without it.
    func soundMayHaveChanged() {
        if phone.somethingPlays {
            settleTask += 1
            if !sound {
                soundNow(true)
            }
            return
        }
        guard sound else {
            return
        }
        settleTask += 1
        let task = settleTask
        phone.later(EarPlayback.settleMs) { [weak self] in
            guard let self = self, self.settleTask == task, !self.phone.somethingPlays else {
                return
            }
            self.soundNow(false)
        }
    }

    /// A voice note or a circle starts recording (PlayNext.recordingStarts), after it paused what played: the session
    /// goes back now, before the recording sets up its own.
    func recordingStarts() {
        settleTask += 1
        sound = false
        gaveUp = false
        if mode == .ear {
            leave(pause: false, screenWaitsForFar: near)
            return
        }
        update()
    }

    /// What the proximity sensor says (IPhoneEar, or the tests).
    func reading(near isNear: Bool) {
        guard monitoring else {
            return
        }
        near = isNear
        switch mode {
            case .ear:
                awayTask += 1
                guard !isNear else {
                    return
                }
                let task = awayTask
                phone.later(EarPlayback.farMs) { [weak self] in
                    guard let self = self, self.awayTask == task, self.mode == .ear else {
                        return
                    }
                    self.leave(pause: true, screenWaitsForFar: false)
                }
            case .watching:
                guard isNear else {
                    return
                }
                guard phone.nowMs - watchingSinceMs >= EarPlayback.startMs else {
                    // Near before it was read: this sound stays where it is, the screen on.
                    gaveUp = true
                    update()
                    return
                }
                guard canWatch else {
                    update()
                    return
                }
                if phone.sessionToEar() {
                    mode = .ear
                    phone.keepAwake(true)
                }
                else {
                    gaveUp = true
                    update()
                }
            case .off:
                // The ear went near the ear: the screen comes on as the phone leaves it.
                if screenWaits && !isNear {
                    stopMonitoring()
                }
        }
    }

    // MARK: - The rest

    /// The route changed: headphones or Bluetooth that come at the ear take the sound without a pause; while watching,
    /// they end the reading.
    func routeChanged() {
        if mode == .ear && !phone.onlyBuiltIn {
            leave(pause: false, screenWaitsForFar: near)
            return
        }
        update()
    }

    private var chatShown: Bool {
        return chat != nil && inForeground
    }

    private func foreground(_ on: Bool) {
        inForeground = on
        shownChanged()
    }

    private func shownChanged() {
        if !chatShown && mode == .ear {
            leave(pause: true, screenWaitsForFar: near && inForeground)
            return
        }
        update()
    }

    private func soundNow(_ on: Bool) {
        sound = on
        if !on {
            // The next sound reads the sensor again.
            gaveUp = false
            if mode == .ear {
                leave(pause: false, screenWaitsForFar: near)
                return
            }
        }
        update()
    }

    /// Whether the sensor is read now: a chat on the screen, something that plays, and a sound that could go to the
    /// earpiece. Reading it turns the screen off near it, so not otherwise.
    private var canWatch: Bool {
        return EarPlayback.onIOS && chatShown && sound && !gaveUp && phone.onlyBuiltIn && !phone.inCall
            && phone.microphoneAnswered
    }

    private func update() {
        let watch = canWatch
        switch mode {
            case .off:
                guard watch else {
                    return
                }
                mode = .watching
                watchingSinceMs = phone.nowMs
                if monitoring {
                    // The screen waited for the phone to leave the ear: the reading goes on from here.
                    screenWaits = false
                    return
                }
                // Set before the sensor is on: a near it tells as it turns on is read.
                monitoring = true
                near = false
                if !phone.monitor(true) {
                    monitoring = false
                    mode = .off
                }
            case .watching:
                if !watch {
                    mode = .off
                    stopMonitoring()
                }
            case .ear:
                break
        }
    }

    /// Off the ear: what plays pauses first when `pause` (else a moment of it would come out loud), then the session
    /// goes back.
    private func leave(pause: Bool, screenWaitsForFar: Bool) {
        awayTask += 1
        mode = .off
        if pause {
            sound = false
            settleTask += 1
            phone.pauseAll()
        }
        phone.sessionBack()
        phone.keepAwake(false)
        if screenWaitsForFar && near {
            screenWaits = true
        }
        else {
            stopMonitoring()
        }
    }

    private func stopMonitoring() {
        screenWaits = false
        if mode == .watching {
            mode = .off
        }
        guard monitoring else {
            return
        }
        monitoring = false
        _ = phone.monitor(false)
    }

    /// Everything as at the start, the phone left as it is: the tests begin from nothing.
    func forget() {
        if mode == .ear {
            phone.sessionBack()
            phone.keepAwake(false)
        }
        if monitoring {
            _ = phone.monitor(false)
        }
        mode = .off
        chat = nil
        inForeground = true
        sound = false
        gaveUp = false
        monitoring = false
        screenWaits = false
        near = false
        awayTask += 1
        settleTask += 1
    }
}

/// KHANDAQ (task 49): the calls of the audio session that the ear makes: AVAudioSession's (AVEarSession), or the
/// tests'.
protocol EarAudioSession: class {
    var category: String { get }
    var mode: String { get }
    var options: AVAudioSessionCategoryOptions { get }
    /// The microphone's permission is granted or denied, not waiting for its answer.
    var microphoneAnswered: Bool { get }
    /// The outputs of the route are the phone's own loudspeaker or earpiece.
    var onlyBuiltIn: Bool { get }
    func setCategory(_ category: String, options: AVAudioSessionCategoryOptions) throws
    func setMode(_ mode: String) throws
    /// The output as the category gives it, not the loudspeaker by force.
    func outputNotOverridden() throws
    func setActive(_ active: Bool) throws
}

/// AVAudioSession itself.
final class AVEarSession: EarAudioSession {
    private var session: AVAudioSession {
        return AVAudioSession.sharedInstance()
    }

    var category: String {
        return session.category
    }

    var mode: String {
        return session.mode
    }

    var options: AVAudioSessionCategoryOptions {
        return session.categoryOptions
    }

    var microphoneAnswered: Bool {
        return session.recordPermission() != .undetermined
    }

    var onlyBuiltIn: Bool {
        let outputs = session.currentRoute.outputs
        return !outputs.isEmpty && !outputs.contains {
            $0.portType != AVAudioSessionPortBuiltInSpeaker && $0.portType != AVAudioSessionPortBuiltInReceiver
        }
    }

    func setCategory(_ category: String, options: AVAudioSessionCategoryOptions) throws {
        try session.setCategory(category, with: options)
    }

    func setMode(_ mode: String) throws {
        try session.setMode(mode)
    }

    func outputNotOverridden() throws {
        try session.overrideOutputAudioPort(.none)
    }

    func setActive(_ active: Bool) throws {
        try session.setActive(active)
    }
}

/// KHANDAQ (task 49): the session of the ear and the one a voice note or a circle plays in (EarPlaybackSessionTests).
final class EarSession {
    let audio: EarAudioSession
    /// The session before the ear, while the ear has it.
    private(set) var kept: (category: String, options: AVAudioSessionCategoryOptions, mode: String)?

    init(audio: EarAudioSession) {
        self.audio = audio
    }

    /// Playing and recording without the loudspeaker, so that the sound goes to the earpiece (or to Bluetooth
    /// headphones that come meanwhile), the output not overridden. False, with the session as it was, when the system
    /// refuses it.
    func toEar() -> Bool {
        let was = (category: audio.category, options: audio.options, mode: audio.mode)
        do {
            try audio.setCategory(AVAudioSessionCategoryPlayAndRecord, options: [.allowBluetoothA2DP])
            try audio.setMode(AVAudioSessionModeDefault)
            try audio.outputNotOverridden()
            try audio.setActive(true)
        }
        catch {
            try? audio.setCategory(was.category, options: was.options)
            try? audio.setMode(was.mode)
            return false
        }
        kept = was
        return true
    }

    /// The session as it was before the ear; left as it is when a call of ours set it up meanwhile (`callHasIt`).
    func back(callHasIt: Bool) {
        guard let was = kept else {
            return
        }
        kept = nil
        guard !callHasIt else {
            return
        }
        try? audio.setCategory(was.category, options: was.options)
        try? audio.setMode(was.mode)
    }

    /// What a voice note or a circle that starts plays in: the session of the ear while it is there, else the playback
    /// session of the app (the loudspeaker, or the headphones). `.defaultToSpeaker` is only for `.playAndRecord`: with
    /// `.playback` it makes setCategory throw.
    func forPlaying(atTheEar: Bool) {
        if atTheEar {
            try? audio.setActive(true)
            return
        }
        do {
            try audio.setCategory(AVAudioSessionCategoryPlayback, options: [.allowBluetoothA2DP])
            try audio.setActive(true)
        }
        catch {
            try? audio.setCategory(AVAudioSessionCategoryPlayback, options: [])
            try? audio.setActive(true)
        }
    }
}

/// KHANDAQ (task 49): the phone itself.
final class IPhoneEar: EarPhone {
    let session: EarSession
    private var proximityObserver: NSObjectProtocol?
    /// The idle timer as it was before the ear, while the ear keeps the phone awake.
    private var idleTimerWas: Bool?

    init(session: EarSession) {
        self.session = session
    }

    var nowMs: Int {
        return Int(ProcessInfo.processInfo.systemUptime * 1_000)
    }

    func later(_ ms: Int, _ task: @escaping () -> Void) {
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(ms), execute: task)
    }

    func monitor(_ on: Bool) -> Bool {
        let device = UIDevice.current
        if on {
            // Heard from before it is on: something already near is told as it turns on.
            if proximityObserver == nil {
                proximityObserver = NotificationCenter.default.addObserver(forName: .UIDeviceProximityStateDidChange,
                                                                           object: nil, queue: .main) { _ in
                    EarPlayback.shared.reading(near: UIDevice.current.proximityState)
                }
            }
            device.isProximityMonitoringEnabled = true
            // A phone without the sensor keeps it off.
            if device.isProximityMonitoringEnabled {
                return true
            }
        }
        if let observer = proximityObserver {
            NotificationCenter.default.removeObserver(observer)
            proximityObserver = nil
        }
        // A call of ours has the sensor: it lets it go itself (CallBaseController).
        if !AlertAudioPlayer.shared.isKhandaqCallActive {
            device.isProximityMonitoringEnabled = false
        }
        return false
    }

    var somethingPlays: Bool {
        return IPhoneEar.playsNow
    }

    /// A voice note or an audio file of a chat plays, a circle plays with sound, or a chain waits for the next one.
    static var playsNow: Bool {
        let circles = VideoCirclePlayer.shared
        return ChatVoiceMessagePlayer.shared.isPlaying || (circles.withSound && !circles.isPaused)
            || PlayNextChain.waitingChains > 0
    }

    var onlyBuiltIn: Bool {
        return session.audio.onlyBuiltIn
    }

    var inCall: Bool {
        return AlertAudioPlayer.shared.isInCall
    }

    var microphoneAnswered: Bool {
        return session.audio.microphoneAnswered
    }

    func sessionToEar() -> Bool {
        return session.toEar()
    }

    func sessionBack() {
        session.back(callHasIt: AlertAudioPlayer.shared.isKhandaqCallActive)
        // As before the ear: once nothing plays the session goes (ChatVoiceMessagePlayer), which it kept at the ear.
        ChatVoiceMessagePlayer.shared.releaseAudioSession()
    }

    func sessionForPlaying(atTheEar: Bool) {
        session.forPlaying(atTheEar: atTheEar)
    }

    func keepAwake(_ on: Bool) {
        let app = UIApplication.shared
        if on {
            if idleTimerWas == nil {
                idleTimerWas = app.isIdleTimerDisabled
            }
            app.isIdleTimerDisabled = true
        }
        else if let was = idleTimerWas {
            idleTimerWas = nil
            app.isIdleTimerDisabled = was
        }
    }

    func pauseAll() {
        IPhoneEar.leaveTheEar()
    }

    /// The voice note and the circle pause, a chain's wait ends (PlayNext.observeAudioTakenAway).
    static func leaveTheEar() {
        NotificationCenter.default.post(name: EarPlayback.leftTheEar, object: nil)
    }
}
