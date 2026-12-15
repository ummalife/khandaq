// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import AVFoundation

/// KHANDAQ (sounds, 29.11.2026): the call tones of docs/SOUNDS.md, in the call's audio session. They play
/// in the background too, while the call goes on (rule 5).
class AudioPlayer {
    fileprivate var players = [KhandaqSound: AVAudioPlayer]()

    func playSound(_ sound: KhandaqSound, loop: Bool) {
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA plays nothing on the computer (CallQAMedia).
        if CallQAMedia.isOn {
            return
        }
        #endif
        guard let player = playerForSound(sound) else {
            return
        }

        // Loops are whole cycles, silence included: the file repeats as it is. Once is once.
        player.numberOfLoops = loop ? -1 : 0
        player.currentTime = 0.0
        player.play()
    }

    func isPlayingSound(_ sound: KhandaqSound) -> Bool {
        guard let player = playerForSound(sound) else {
            return false
        }

        return player.isPlaying
    }

    func isPlaying() -> Bool {
        let pl = players.filter {
            $0.1.isPlaying
        }

        return !pl.isEmpty
    }

    func stopSound(_ sound: KhandaqSound) {
        guard let player = playerForSound(sound) else {
            return
        }
        player.stop()
    }

    func stopAll() {
        for (_, player) in players {
            player.stop()
        }
    }
}

private extension AudioPlayer {
    func playerForSound(_ sound: KhandaqSound) -> AVAudioPlayer? {
        if let player = players[sound] {
            return player
        }

        guard let path = Bundle.main.path(forResource: sound.rawValue, ofType: KhandaqSound.fileExtension) else {
            return nil
        }

        guard let player = try? AVAudioPlayer(contentsOf: URL(fileURLWithPath: path)) else {
            return nil
        }

        players[sound] = player
        return player
    }
}
