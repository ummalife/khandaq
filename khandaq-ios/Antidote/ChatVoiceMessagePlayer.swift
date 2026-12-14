// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import AVKit
import Foundation

extension Notification.Name {
    static let chatVoiceMessagePlayerStateDidChange = Notification.Name("chatVoiceMessagePlayerStateDidChange")
}

struct ChatVoiceMessagePlayerState {
    let messageId: String
    let isPlaying: Bool
    let progress: Float
    let currentTime: TimeInterval
    let duration: TimeInterval
}

/// KHANDAQ (ideas 1): how fast voice notes play. A tap on the speed of the note that plays goes from 1x to
/// 1.5x, 2x and back to 1x; the choice is the app's, kept for every note after it (UserDefaultsManager).
/// KHANDAQ (owner, 30.11.2026, task 7): 1.25x comes between 1x and 1.5x, and an audio file goes through the same
/// speeds, with a choice of its own kept as the notes keep theirs (ChatVoiceMessagePlayer). The voice keeps its pitch.
enum VoicePlaybackSpeed {
    static let steps: [Float] = [1, 1.25, 1.5, 2]

    /// How a player that is not AVAudioPlayer stretches time: the pitch stays, and speech stays clear (a video).
    /// AVAudioPlayer keeps the pitch by itself once it takes a rate (enableRate).
    static let pitchAlgorithm = AVAudioTimePitchAlgorithm.timeDomain

    /// The speeds the player of the system offers over a video: its own, in its order (the system lists them from the
    /// fastest down), with 1.25x among them where it has none.
    @available(iOS 16.0, *)
    static func videoSpeeds(from system: [AVPlaybackSpeed]) -> [AVPlaybackSpeed] {
        let quarter: Float = 1.25
        guard !system.contains(where: { $0.rate == quarter }) else {
            return system
        }
        let added = AVPlaybackSpeed(rate: quarter, localizedName: text(for: quarter))
        let fastestFirst = (system.first?.rate ?? 0) > (system.last?.rate ?? 0)
        let index = system.firstIndex { fastestFirst ? $0.rate < quarter : $0.rate > quarter } ?? system.count
        var speeds = system
        speeds.insert(added, at: index)
        return speeds
    }

    /// The speed after `speed`; a value that is not a step goes back to the first.
    static func next(after speed: Float) -> Float {
        guard let index = steps.firstIndex(of: speed) else {
            return steps[0]
        }
        return steps[(index + 1) % steps.count]
    }

    /// `speed` when it is a step, else the first: a stored value is read back through it.
    static func valid(_ speed: Float) -> Float {
        return steps.contains(speed) ? speed : steps[0]
    }

    /// "1.5x", "1.25x", the number in the digits of the app's language, as a file entry writes its size.
    static func text(for speed: Float, locale: Locale = AppLanguage.locale) -> String {
        let formatter = NumberFormatter()
        formatter.locale = locale
        formatter.numberStyle = .decimal
        formatter.minimumFractionDigits = 0
        formatter.maximumFractionDigits = 2
        let number = formatter.string(from: NSNumber(value: speed)) ?? String(speed)
        return String(localized: "air_voice_speed_format", number)
    }
}

final class ChatVoiceMessagePlayer: NSObject, AVAudioPlayerDelegate {
    static let shared = ChatVoiceMessagePlayer()
    /// How often the note that plays says where it is. KHANDAQ (owner, 29.11.2026): the knob of the wave glides
    /// from one place to the next over this time (ChatVoiceMessageView).
    static let tickInterval: TimeInterval = 0.05

    private(set) var activeMessageId: String?
    private var player: AVAudioPlayer?
    /// KHANDAQ (task 10, power P9): 20 times a second while a note plays, and not in the background, where nobody sees it.
    private var progressTimer: ForegroundTimer?
    /// KHANDAQ (tester 8263): what plays is an audio file, not a voice note. KHANDAQ (task 7): it plays at the speed
    /// of the audio files, whatever the speed of the notes, and shows it.
    private var activeIsAudioFile = false

    // KHANDAQ (Android parity): per-message resume positions — pausing (or being displaced by
    // another voice) remembers the spot for the session; the bubble renders it and the next play
    // resumes from it instead of starting over. Durations are cached so idle bubbles can show
    // a meaningful progress for a partially-played note.
    private var savedPositions = [String: TimeInterval]()
    private var knownDurations = [String: TimeInterval]()
    /// KHANDAQ (task 29, docs/PLAY-NEXT.md): what the last seek by hand of a note left of it to play, in ms; an end
    /// reached when less than PlayNext.handSeekTailMs was left is the hand's, and starts nothing.
    private var handSeekLeftMs = [String: Int]()
    /// KHANDAQ (task 29): when the note that plays last started or went on after a pause.
    private var playingSince: Date?

    /// KHANDAQ (task 29): the audio taken by another sound, or the headphones gone.
    private var audioObservers: [NSObjectProtocol] = []
    /// KHANDAQ (task 31): messages that went at their end (messagesGone(_:)).
    private var autoDeleteObserver: NSObjectProtocol?

    private override init() {
        super.init()
        // KHANDAQ (task 29, docs/PLAY-NEXT.md section 9): another sound takes the audio (a call of the phone, another app)
        // or the headphones go: the note pauses where it is, as a tap pauses it, and nothing follows it. The system pauses
        // it itself for an interruption; the loudspeaker would have gone on with it after the headphones.
        audioObservers = PlayNext.observeAudioTakenAway { [weak self] in
            self?.pauseActive()
        }
        autoDeleteObserver = NotificationCenter.default.addObserver(forName: .octAutoDeleteDidRemoveMessages, object: nil,
                                                                    queue: .main) { [weak self] note in
            self?.messagesGone(note.userInfo?[kOCTAutoDeleteRemovedIdentifiersKey] as? [String] ?? [])
        }
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6; the audit of MSG-34, 2l): the messages with these ids went
    /// at their end. The voice note or the audio file of one that plays, or waits paused, stops, and nothing follows it;
    /// the spots and lengths kept for them are forgotten.
    func messagesGone(_ messageIds: [String]) {
        guard !messageIds.isEmpty else {
            return
        }
        if let active = activeMessageId, messageIds.contains(active) {
            stop()
        }
        for messageId in messageIds {
            savedPositions[messageId] = nil
            knownDurations[messageId] = nil
            handSeekLeftMs[messageId] = nil
        }
    }

    /// The UI tests, and the unit tests, hear nothing: they run on a Mac someone uses.
    private static let playsSilently: Bool = {
        let process = ProcessInfo.processInfo
        return process.arguments.contains("UI_TESTING") || process.environment["XCTestConfigurationFilePath"] != nil
    }()

    /// KHANDAQ (ideas 1): the speed every note plays at, the app's one choice (VoicePlaybackSpeed).
    var speed: Float {
        return VoicePlaybackSpeed.valid(UserDefaultsManager().voicePlaybackSpeed)
    }

    /// KHANDAQ (task 7): the speed every audio file plays at, the app's one choice for them: a song does not take the
    /// 2x of the voice notes.
    var audioFileSpeed: Float {
        return VoicePlaybackSpeed.valid(UserDefaultsManager().audioFilePlaybackSpeed)
    }

    private func speed(isAudioFile: Bool) -> Float {
        return isAudioFile ? audioFileSpeed : speed
    }

    /// KHANDAQ (ideas 1): the next speed, kept for the app and applied at once to the note that plays; its
    /// bubble hears of it as of any change of the player. KHANDAQ (task 7): while an audio file plays, the speed of
    /// the audio files. A new rate takes the player where it is: no jump, no start over.
    func cycleSpeed() {
        let isAudioFile = activeMessageId != nil && activeIsAudioFile
        let next = VoicePlaybackSpeed.next(after: speed(isAudioFile: isAudioFile))
        if isAudioFile {
            UserDefaultsManager().audioFilePlaybackSpeed = next
        }
        else {
            UserDefaultsManager().voicePlaybackSpeed = next
        }
        guard let messageId = activeMessageId, let player = player else {
            return
        }
        player.rate = next
        postState(for: messageId, player: player)
    }

    /// The speed the note or the audio file with `messageId` shows: while it plays, or waits paused part of the way
    /// through. Nil on every other one, and once it has played to the end.
    func speedShown(for messageId: String) -> Float? {
        guard activeMessageId == messageId, let player = player,
              player.isPlaying || player.currentTime > 0 else {
            return nil
        }
        return speed(isAudioFile: activeIsAudioFile)
    }

    /// KHANDAQ (task 29): a note or an audio file plays now (not paused, not at its end).
    var isPlaying: Bool {
        return player?.isPlaying == true
    }

    /// The rate the note that plays goes at; nil while none does. Read by the tests.
    var activeRate: Float? {
        return player?.rate
    }

    /// Whether the note that plays keeps its pitch at another speed: AVAudioPlayer stretches time without changing the
    /// pitch once it takes a rate. Nil while none plays. Read by the tests.
    var activeKeepsPitch: Bool? {
        return player?.enableRate
    }

    func state(for messageId: String) -> ChatVoiceMessagePlayerState? {
        guard activeMessageId == messageId, let player = player else {
            // KHANDAQ: a non-active note that was partially played still shows its remembered spot
            if let saved = savedPositions[messageId], saved > 0,
               let duration = knownDurations[messageId], duration > 0 {
                return ChatVoiceMessagePlayerState(
                    messageId: messageId,
                    isPlaying: false,
                    progress: Float(saved / duration),
                    currentTime: saved,
                    duration: duration
                )
            }
            return nil
        }

        let duration = player.duration
        let current = player.currentTime
        let progress = duration > 0 ? Float(current / duration) : 0
        return ChatVoiceMessagePlayerState(
            messageId: messageId,
            isPlaying: player.isPlaying,
            progress: progress,
            currentTime: current,
            duration: duration
        )
    }

    /// Plays or pauses the note or the audio file with `messageId`. An audio file (`atOwnSpeed`) plays at the speed of
    /// its own, that of the audio files, a note at that of the notes. False when there is nothing to play: no file, or
    /// one the player does not read; whatever played before has stopped then.
    @discardableResult
    func togglePlayback(messageId: String, filePath: String, atOwnSpeed: Bool = false) -> Bool {
        if activeMessageId == messageId, let player = player {
            if player.isPlaying {
                player.pause()
                savedPositions[messageId] = player.currentTime
            }
            else {
                activatePlaybackSession()
                player.play()
                playingSince = Date()
            }
            postState(for: messageId, player: player)
            updateTimer(for: player)
            if !player.isPlaying {
                releaseAudioSession()
            }
            return true
        }

        // The note before stops; the session stays up for this one.
        halt()

        guard FileManager.default.fileExists(atPath: filePath) else {
            releaseAudioSession()
            return false
        }

        activatePlaybackSession()

        // KHANDAQ (task 18, I8): a voice note of the open second space plays from its bytes in memory.
        guard let audioPlayer = SpaceMedia.audioPlayer(filePath) else {
            releaseAudioSession()
            return false
        }

        audioPlayer.delegate = self
        // KHANDAQ (ideas 1): a player takes a new rate only when told so before it is prepared.
        audioPlayer.enableRate = true
        audioPlayer.prepareToPlay()
        audioPlayer.rate = speed(isAudioFile: atOwnSpeed)
        // UI tests play the notes of the demo world without a sound: the walks run on a Mac someone uses. So do the
        // unit tests, which play files of silence besides.
        if Self.playsSilently {
            audioPlayer.volume = 0
        }

        // KHANDAQ (Android parity): resume from the remembered spot (unless it is right at the end). KHANDAQ (task 7):
        // the end of a short file is its last tenth, not its last second, which was the half of a file of 2 seconds
        // moved before it played (MediaSeek.resumes).
        knownDurations[messageId] = audioPlayer.duration
        if let resume = savedPositions[messageId], MediaSeek.resumes(from: resume, duration: audioPlayer.duration) {
            audioPlayer.currentTime = resume
        }

        audioPlayer.play()
        playingSince = Date()

        player = audioPlayer
        activeMessageId = messageId
        activeIsAudioFile = atOwnSpeed
        postState(for: messageId, player: audioPlayer)
        updateTimer(for: audioPlayer)
        return true
    }

    func stop() {
        halt()
        releaseAudioSession()
    }

    private func halt() {
        progressTimer?.invalidate()
        progressTimer = nil
        let previous = activeMessageId
        // KHANDAQ (Android parity): being displaced/stopped remembers the spot for later resume
        if let previous = previous, let player = player {
            savedPositions[previous] = player.currentTime
        }
        player?.stop()
        player = nil
        activeMessageId = nil
        activeIsAudioFile = false

        // KHANDAQ (#36): notify the previously-active cell so it resets to the play icon (now with
        // its remembered position instead of a hard 0).
        if let previous = previous {
            let saved = savedPositions[previous] ?? 0
            let duration = knownDurations[previous] ?? 0
            NotificationCenter.default.post(
                name: .chatVoiceMessagePlayerStateDidChange,
                object: self,
                userInfo: ["state": ChatVoiceMessagePlayerState(
                    messageId: previous, isPlaying: false,
                    progress: duration > 0 ? Float(saved / duration) : 0,
                    currentTime: saved, duration: duration)]
            )
        }
    }

    /// KHANDAQ (task 18, I9): another space opens: what plays stops, and no spot or length of a note of the closed one
    /// is kept.
    func reset() {
        stop()
        savedPositions.removeAll()
        knownDurations.removeAll()
        handSeekLeftMs.removeAll()
    }

    private static func milliseconds(_ seconds: TimeInterval) -> Int {
        guard seconds.isFinite else {
            return 0
        }
        return max(0, Int((seconds * 1_000).rounded()))
    }

    /// KHANDAQ: pause whatever is playing, remembering its spot (recording starts, etc). The session stays: the
    /// recording that pauses it takes the session up in its own category next.
    func pauseActive() {
        guard let messageId = activeMessageId, let player = player, player.isPlaying else {
            return
        }
        player.pause()
        savedPositions[messageId] = player.currentTime
        postState(for: messageId, player: player)
        progressTimer?.invalidate()
        progressTimer = nil
    }

    /// KHANDAQ (Android parity): scrub. Seeks the active note live; for a non-active note the
    /// position is staged so the next play starts there (duration probed from the file if unknown).
    /// KHANDAQ (task 7): the move is that of every player of the app (MediaSeek): held between the ends, and the
    /// note that plays plays on while the one that waits waits.
    func seek(messageId: String, filePath: String, fraction: Float) {
        if activeMessageId == messageId, let player = player {
            // KHANDAQ (task 7): moved to its very end while it plays, a file ends there as when it plays to it. An MP3
            // or a WAV set at its end started over and played on (AVAudioPlayer); only an M4A ended.
            if player.isPlaying, MediaSeek.clamped(fraction) >= 1 {
                player.pause()
                // KHANDAQ (task 29): moved to its end by hand, nothing of it left to play: the end is the hand's.
                finish(player, failed: false, seekLeftMs: 0)
                return
            }
            MediaSeek.seek(player, toFraction: fraction)
            savedPositions[messageId] = player.currentTime
            handSeekLeftMs[messageId] = Self.milliseconds(player.duration - player.currentTime)
            postState(for: messageId, player: player)
            return
        }

        var duration = knownDurations[messageId]
        if duration == nil, FileManager.default.fileExists(atPath: filePath),
           let probe = SpaceMedia.audioPlayer(filePath) {
            duration = probe.duration
            knownDurations[messageId] = probe.duration
        }
        guard let total = duration, total > 0 else {
            return
        }
        let target = MediaSeek.time(atFraction: fraction, duration: total)
        savedPositions[messageId] = target
        handSeekLeftMs[messageId] = Self.milliseconds(total - target)
        NotificationCenter.default.post(
            name: .chatVoiceMessagePlayerStateDidChange,
            object: self,
            userInfo: ["state": ChatVoiceMessagePlayerState(
                messageId: messageId, isPlaying: false,
                progress: Float(target / total), currentTime: target, duration: total)]
        )
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        guard let messageId = activeMessageId else {
            return
        }
        // KHANDAQ (task 29): the end of its file reached by playing, with what the last seek by hand left to play.
        finish(player, failed: !flag, seekLeftMs: handSeekLeftMs[messageId])
    }

    /// The note or the audio file that played is at its end: the next play starts it from the beginning. KHANDAQ (task 29,
    /// docs/PLAY-NEXT.md): an end the player reached by playing is told (PlayNext.playedToItsEnd), with what the last
    /// seek by hand left of it; one a finger moved it to leaves nothing, and is told as such; a file that failed is not.
    private func finish(_ player: AVAudioPlayer, failed: Bool, seekLeftMs: Int?) {
        guard let messageId = activeMessageId else {
            return
        }

        // finished: forget the resume spot so the next play starts from the beginning
        savedPositions[messageId] = nil
        handSeekLeftMs[messageId] = nil
        player.currentTime = 0
        postState(for: messageId, player: player)
        progressTimer?.invalidate()
        progressTimer = nil
        // KHANDAQ (task 10, power P9): the session goes before PlayNext hears of the end, since what plays next, a
        // note or a circle with sound, takes it up as it starts.
        releaseAudioSession()
        if !failed {
            PlayNext.tellPlayedToItsEnd(messageId: messageId, played: activeIsAudioFile ? .audioFile : .voice,
                                        since: playingSince, seekLeftMs: seekLeftMs)
        }
    }

    private func activatePlaybackSession() {
        // NB: `.defaultToSpeaker` is only valid for `.playAndRecord`; combining it with `.playback`
        // makes setCategory throw, leaving the session in the recorder's category → silent playback.
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(AVAudioSessionCategoryPlayback, with: [.allowBluetoothA2DP])
            try session.setActive(true)
        }
        catch {
            try? session.setCategory(AVAudioSessionCategoryPlayback)
            try? session.setActive(true)
        }
    }

    /// KHANDAQ (task 10, power P9): once nothing plays, the session the player took up goes, so that the audio
    /// hardware can rest and the audio of other apps goes on. Not while anything else holds it: a recording or a call
    /// (another category), or a call that rings in a playback session of its own.
    private func releaseAudioSession() {
        let session = AVAudioSession.sharedInstance()
        guard session.category == AVAudioSessionCategoryPlayback, player?.isPlaying != true else {
            return
        }
        if let manager = AppDelegate.shared.activeToxManager, BackgroundActivity.callActive(manager) {
            return
        }
        // A circle that plays with sound (task 26) holds the same playback session.
        if VideoCirclePlayer.shared.withSound, !VideoCirclePlayer.shared.isPaused {
            return
        }
        try? session.setActive(false, with: .notifyOthersOnDeactivation)
    }

    private func updateTimer(for player: AVAudioPlayer) {
        progressTimer?.invalidate()

        guard player.isPlaying, let messageId = activeMessageId else {
            progressTimer = nil
            return
        }

        progressTimer = ForegroundTimer(interval: Self.tickInterval) { [weak self] in
            guard let self = self, let activePlayer = self.player, self.activeMessageId == messageId else {
                return
            }

            self.postState(for: messageId, player: activePlayer)

            if !activePlayer.isPlaying {
                self.progressTimer?.invalidate()
                self.progressTimer = nil
            }
        }
    }

    private func postState(for messageId: String, player: AVAudioPlayer) {
        let duration = player.duration
        let current = player.currentTime
        let progress = duration > 0 ? Float(current / duration) : 0
        let state = ChatVoiceMessagePlayerState(
            messageId: messageId,
            isPlaying: player.isPlaying,
            progress: progress,
            currentTime: current,
            duration: duration
        )

        NotificationCenter.default.post(
            name: .chatVoiceMessagePlayerStateDidChange,
            object: self,
            userInfo: ["state": state]
        )
    }
}
