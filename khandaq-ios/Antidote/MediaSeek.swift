// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (owner, 30.11.2026, task 7): the one scrub of the players of the app. A voice note and an audio file (both
/// ChatVoiceMessageView over ChatVoiceMessagePlayer) and a video (InlineVideoPlayer) are moved by it: the share of the
/// length under a finger, held between the ends; the time at a share; the step of VoiceOver, 5 seconds; the drag that
/// holds the scale while the player ticks on (MediaScrub); and the move itself, which leaves a player that plays playing
/// and one that waits waiting (MediaSeekTarget).
enum MediaSeek {
    /// How far one swipe of VoiceOver moves a player, on or back.
    static let voiceOverStep: TimeInterval = 5

    /// The length while it is not known: never "0:00", which reads as a length.
    static let unknownTimeText = "--:--"

    /// A share of the length held between 0 and 1; one that is not a number is the start.
    static func clamped(_ fraction: Float) -> Float {
        guard fraction.isFinite else {
            return 0
        }
        return max(0, min(1, fraction))
    }

    /// The share of the length under a finger at `x` on a scale `width` wide. In a right-to-left layout the scale starts
    /// at the right edge; a finger past an end is at that end.
    static func fraction(atX x: CGFloat, width: CGFloat, isRightToLeft: Bool) -> Float {
        guard width > 0, x.isFinite else {
            return 0
        }
        return clamped(Float((isRightToLeft ? width - x : x) / width))
    }

    /// The time at the share `fraction` of a length `duration`.
    static func time(atFraction fraction: Float, duration: TimeInterval) -> TimeInterval {
        guard duration.isFinite, duration > 0 else {
            return 0
        }
        return TimeInterval(clamped(fraction)) * duration
    }

    /// The share VoiceOver moves to: `steps` steps of 5 seconds from `start`, on for 1 and back for -1, never past either
    /// end. A share is a Float, so it is taken up to the next one when its time falls short of the step: the player would
    /// stop a hair before 0:07, and the place would be said as 0:06.
    static func fraction(steppingFrom start: TimeInterval, steps: Int, duration: TimeInterval) -> Float {
        guard duration.isFinite, duration > 0 else {
            return 0
        }
        let from = start.isFinite ? start : 0
        let target = max(0, min(duration, from + TimeInterval(steps) * voiceOverStep))
        var share = clamped(Float(target / duration))
        if time(atFraction: share, duration: duration) < target, share < 1 {
            share = share.nextUp
        }
        return share
    }

    /// Whether a drag that begins on a scale scrubs: the finger has gone more sideways than up or down. One up or down is
    /// left to the scroll around the scale.
    static func beginsScrub(movement: CGPoint) -> Bool {
        return abs(movement.x) > abs(movement.y)
    }

    /// Whether a file opened again goes on from `position` of its `duration`. Not from its very end, where it would end
    /// at once and start over: the last second, or the last tenth of a file shorter than 10 seconds, is the end. A file
    /// of 2 seconds moved to 1.5 before it ever played starts at 1.5, not at the start.
    static func resumes(from position: TimeInterval, duration: TimeInterval) -> Bool {
        guard position.isFinite, duration.isFinite, position > 0, duration > 0 else {
            return false
        }
        return position < duration - min(1, duration / 10)
    }

    /// "0:42", or "1:02:03" from an hour on; a time that is not a number, or below 0, is "0:00". In the digits of the
    /// app's language (UX-1, CNT-10).
    static func timeText(_ seconds: TimeInterval) -> String {
        guard seconds.isFinite, seconds >= 0 else {
            return AppDigits.local("0:00")
        }
        let total = Int(seconds.rounded(.down))
        if total >= 3600 {
            return AppDigits.local(String(format: "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60))
        }
        return AppDigits.local(String(format: "%d:%02d", total / 60, total % 60))
    }

    /// Moves `target` to `fraction` of its length; it plays on if it played and waits if it waited. The time moved to;
    /// nil while the length is not known, and nothing moves then.
    @discardableResult
    static func seek(_ target: MediaSeekTarget, toFraction fraction: Float) -> TimeInterval? {
        guard let duration = target.mediaDuration else {
            return nil
        }
        let time = self.time(atFraction: fraction, duration: duration)
        target.moveMedia(to: time)
        return time
    }

    /// VoiceOver's swipe up (1) or down (-1): `target` moves 5 seconds a step, never past an end, from `start`, the place
    /// VoiceOver said last, or else from where it is.
    @discardableResult
    static func step(_ target: MediaSeekTarget, by steps: Int, from start: TimeInterval? = nil) -> TimeInterval? {
        guard let duration = target.mediaDuration else {
            return nil
        }
        let from = start ?? target.mediaPosition
        return seek(target, toFraction: fraction(steppingFrom: from, steps: steps, duration: duration))
    }
}

/// KHANDAQ (task 7): a finger on a scale. While it drags, the scale shows the share under it, whatever the player says on
/// its ticks; the player moves only when the finger lets go, and not at all when the system takes the drag away.
struct MediaScrub {
    /// The share under the finger while it drags, nil otherwise.
    private(set) var share: Float?

    var isDragging: Bool {
        return share != nil
    }

    /// A finger takes the scale at `share`.
    mutating func begin(at share: Float) {
        self.share = MediaSeek.clamped(share)
    }

    /// The finger moves on to `share`; false while no finger drags.
    @discardableResult
    mutating func move(to share: Float) -> Bool {
        guard isDragging else {
            return false
        }
        self.share = MediaSeek.clamped(share)
        return true
    }

    /// The finger lets go: the share to move the player to, nil when the system took the drag away (`seeking` false) or
    /// no finger dragged.
    mutating func end(seeking: Bool) -> Float? {
        let released = share
        share = nil
        return seeking ? released : nil
    }

    /// What the scale shows: the share under the finger while it drags, else where the player is.
    func shown(playerShare: Float) -> Float {
        return share ?? playerShare
    }
}

/// KHANDAQ (task 7): a player the scrub moves.
protocol MediaSeekTarget: AnyObject {
    /// The length; nil while it is not known.
    var mediaDuration: TimeInterval? { get }
    /// Where the player is.
    var mediaPosition: TimeInterval { get }
    /// Moves to `time`, already held between 0 and the length. A player that plays plays on from there, one that waits
    /// waits there.
    func moveMedia(to time: TimeInterval)
}

/// The player of voice notes and audio files.
extension AVAudioPlayer: MediaSeekTarget {
    var mediaDuration: TimeInterval? {
        return duration.isFinite && duration > 0 ? duration : nil
    }

    var mediaPosition: TimeInterval {
        return currentTime
    }

    func moveMedia(to time: TimeInterval) {
        currentTime = time
    }
}

/// The player of videos.
extension AVPlayer: MediaSeekTarget {
    var mediaDuration: TimeInterval? {
        guard let seconds = currentItem?.duration.seconds, seconds.isFinite, seconds > 0 else {
            return nil
        }
        return seconds
    }

    var mediaPosition: TimeInterval {
        let seconds = currentTime().seconds
        return seconds.isFinite ? max(0, seconds) : 0
    }

    /// Exactly there, as the finger or VoiceOver said; a seek leaves the rate, so a paused video stays paused.
    func moveMedia(to time: TimeInterval) {
        seek(to: CMTime(seconds: time, preferredTimescale: 600), toleranceBefore: kCMTimeZero, toleranceAfter: kCMTimeZero)
    }
}
