// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AudioToolbox
import CallKit
import Foundation

/// KHANDAQ (sounds, 29.11.2026): the chat sounds of docs/SOUNDS.md (message_in, message_out, notification),
/// played as system sounds (rule 6): they keep the Ring/Silent switch, play at the ringer's volume and mix
/// with other audio. One player for the whole app, so that the burst limit of rule 4 spans every chat.
final class AlertAudioPlayer {
    static let shared = AlertAudioPlayer()

    /// A call of ours is on (CallCoordinator). One of the phone, or one CallKit rings, is seen by `isInCall`.
    var isKhandaqCallActive = false

    /// When message_in or notification last played, here or with a local notification.
    private(set) var lastChatSoundAt: Date?

    private let callObserver = CXCallObserver()
    /// By the file's name: each set has files of its own (docs/SOUNDS.md, rule 9).
    private var systemSounds = [String: SystemSoundID]()
    /// The sound a Sound set list plays as a preview, its own so that leaving the list stops it.
    private var previewSound: SystemSoundID?

    var isInCall: Bool {
        return isKhandaqCallActive || callObserver.calls.contains { !$0.hasEnded }
    }

    deinit {
        stopPreview()
        for (_, systemSound) in systemSounds {
            AudioServicesDisposeSystemSoundID(systemSound)
        }
    }

    /// Plays the sound of `decision` now, from the file of its set; message_in and notification count for the burst
    /// limit.
    func play(_ decision: ChatSoundDecision) {
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA plays nothing on the computer (CallQAMedia).
        if CallQAMedia.isOn {
            return
        }
        #endif
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): at the ear the chat sounds keep quiet, as in a call
        // (SOUNDS.md rule 6).
        guard let name = decision.resourceName, !EarPlayback.shared.atTheEar else {
            return
        }
        if decision.movesBurstClock {
            noteChatSound()
        }
        guard let systemSound = systemSound(named: name) else {
            return
        }
        AudioServicesPlaySystemSound(systemSound)
    }

    /// KHANDAQ (sound sets, 30.11.2026): the notification of `set`, as a Sound set list plays it when a set is tapped
    /// (docs/SOUNDS.md, rule 9): a system sound, so the Ring/Silent switch applies, and even with "Sounds in chat" off,
    /// since the person asked for it. It is not a chat sound and leaves the burst limit alone. A preview that still
    /// plays stops first.
    func preview(_ set: SoundSet) {
        stopPreview()
        guard let url = Bundle.main.url(forResource: KhandaqSound.notification.resourceName(in: set),
                                        withExtension: KhandaqSound.fileExtension) else {
            return
        }
        var systemSound: SystemSoundID = 0
        guard AudioServicesCreateSystemSoundID(url as CFURL, &systemSound) == kAudioServicesNoError else {
            return
        }
        previewSound = systemSound
        AudioServicesPlaySystemSound(systemSound)
    }

    /// Stops a preview that still plays: disposing of a system sound ends it.
    func stopPreview() {
        if let systemSound = previewSound {
            AudioServicesDisposeSystemSoundID(systemSound)
            previewSound = nil
        }
    }

    /// A chat sound that a local notification rings with: it counts for the burst limit as one played here.
    func noteChatSound() {
        lastChatSoundAt = Date()
    }

    /// message_out, once per send action (rule 2): call it where the action hands its message over, not
    /// from a retry or a resend.
    func playMessageSent() {
        let userDefaults = UserDefaultsManager()
        var facts = ChatSoundFacts(event: .sent)
        facts.inCall = isInCall
        facts.chatSoundsEnabled = userDefaults.chatSoundsEnabled
        facts.busyQuiet = AirOwnStatus.quiet(busySound: userDefaults.busySound)
        facts.soundSet = userDefaults.soundSet
        play(ChatSoundPolicy.decision(for: facts))
    }
}

private extension AlertAudioPlayer {
    func systemSound(named name: String) -> SystemSoundID? {
        if let systemSound = systemSounds[name] {
            return systemSound
        }
        guard let url = Bundle.main.url(forResource: name, withExtension: KhandaqSound.fileExtension) else {
            return nil
        }
        var systemSound: SystemSoundID = 0
        guard AudioServicesCreateSystemSoundID(url as CFURL, &systemSound) == kAudioServicesNoError else {
            return nil
        }
        systemSounds[name] = systemSound
        return systemSound
    }
}
