// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (task 15): what an update never cuts or covers (docs/UPDATES.md section 7): a call (ours, or one of the phone
 that CallKit sees), a voice note being recorded, a file that is moving, the PIN screen, and no profile open (the
 first launch and the sign-in pages). While one of them holds, the window waits and the update action is disabled.
 */
enum UpdateBusy {
    /// A file moves while its progress came within this long, the group files' stall window.
    static let fileIdleSeconds: TimeInterval = 8

    private static let lock = NSLock()
    private static var lastFileProgress: TimeInterval?

    /// What an update waits for, each on its own.
    struct Facts: Equatable {
        var inCall = false
        var recording = false
        var filesMoving = false
        var locked = false
        /// The first launch or the sign-in pages: no profile is open.
        var noProfile = false
    }

    /// Busy now. Main thread (it reads the screens of the app).
    static func busy() -> Bool {
        return held(facts())
    }

    /// The facts of the app now. Main thread.
    static func facts() -> Facts {
        var facts = Facts()
        facts.inCall = AlertAudioPlayer.shared.isInCall
        facts.recording = GroupVoiceMessageRecorder.isRecording
        facts.filesMoving = filesMoving(Date().timeIntervalSince1970)
        facts.locked = PinAuthorizationCoordinator.isLockScreenShown
        facts.noProfile = KhandaqLinkRouter.shared.appState() != .ready
        return facts
    }

    /// Any one of them holds the window and the update action.
    static func held(_ facts: Facts) -> Bool {
        return facts.inCall || facts.recording || facts.filesMoving || facts.locked || facts.noProfile
    }

    /// A file transfer moved now: one of a conversation (objcTox's progress) or of a group (the progress of its cell).
    /// Any thread.
    static func noteFileProgress() {
        let now = Date().timeIntervalSince1970
        lock.lock()
        lastFileProgress = now
        lock.unlock()
    }

    /// A file moved within fileIdleSeconds. Any thread.
    static func filesMoving(_ now: TimeInterval) -> Bool {
        lock.lock()
        let stamp = lastFileProgress
        lock.unlock()
        return recent(stamp, now)
    }

    /**
     A stamp within fileIdleSeconds either way: a clock set back by more than that does not keep an update waiting
     until it has caught up, and a file still moving stamps again at once.
     */
    static func recent(_ stamp: TimeInterval?, _ now: TimeInterval) -> Bool {
        guard let stamp = stamp else {
            return false
        }
        let since = now - stamp
        return since > -fileIdleSeconds && since < fileIdleSeconds
    }
}
