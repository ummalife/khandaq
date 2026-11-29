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
    private var systemSounds = [KhandaqSound: SystemSoundID]()

    var isInCall: Bool {
        return isKhandaqCallActive || callObserver.calls.contains { !$0.hasEnded }
    }

    deinit {
        for (_, systemSound) in systemSounds {
            AudioServicesDisposeSystemSoundID(systemSound)
        }
    }

    /// Plays `sound` now; message_in and notification count for the burst limit.
    func play(_ sound: KhandaqSound) {
        if sound != .messageOut {
            noteChatSound()
        }
        guard let systemSound = systemSound(for: sound) else {
            return
        }
        AudioServicesPlaySystemSound(systemSound)
    }

    /// A chat sound that a local notification rings with: it counts for the burst limit as one played here.
    func noteChatSound() {
        lastChatSoundAt = Date()
    }

    /// message_out, once per send action (rule 2): call it where the action hands its message over, not
    /// from a retry or a resend.
    func playMessageSent() {
        var facts = ChatSoundFacts(event: .sent)
        facts.inCall = isInCall
        facts.chatSoundsEnabled = UserDefaultsManager().chatSoundsEnabled
        if let sound = ChatSoundPolicy.sound(for: facts) {
            play(sound)
        }
    }
}

private extension AlertAudioPlayer {
    func systemSound(for sound: KhandaqSound) -> SystemSoundID? {
        if let systemSound = systemSounds[sound] {
            return systemSound
        }
        guard let url = Bundle.main.url(forResource: sound.rawValue, withExtension: KhandaqSound.fileExtension) else {
            return nil
        }
        var systemSound: SystemSoundID = 0
        guard AudioServicesCreateSystemSoundID(url as CFURL, &systemSound) == kAudioServicesNoError else {
            return nil
        }
        systemSounds[sound] = systemSound
        return systemSound
    }
}
