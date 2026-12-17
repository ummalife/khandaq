// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreGraphics
import Foundation

/// KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the live wave of a voice recording, drawn from the recorder's own
/// levels (AVAudioRecorder metering in GroupVoiceMessageRecorder.currentLevel: no new permission, no second stream),
/// read on the 0.2 s tick the recording timer already has. A level that does not come (paused, stopped) adds no bar, so
/// the wave stands still. Plain values, the same rules as Android's (dsg-chat plan 5.11), pinned by
/// VoiceRecordingLevelsTests.
enum VoiceRecordingLevels {
    /// The quietest level drawn: anything at or under it is a flat bar.
    static let floorDecibels: Float = -50
    /// A bar's width and the gap between two bars, in points.
    static let barWidth: CGFloat = 2
    static let barGap: CGFloat = 2

    /// A level of the recorder (its average power in dBFS, 0 the loudest) as the height of a bar, 0...1, linear in
    /// decibels from `floorDecibels`; silence (-inf) and a reading that is not a number are 0.
    static func level(decibels: Float) -> Float {
        guard !decibels.isNaN else {
            return 0
        }
        let clamped = min(0, max(floorDecibels, decibels))
        return (clamped - floorDecibels) / -floorDecibels
    }

    /// How many bars a width holds, `barWidth` wide with `barGap` between them; 0 where not even one fits.
    static func capacity(width: CGFloat, barWidth: CGFloat = barWidth, gap: CGFloat = barGap) -> Int {
        guard width.isFinite, barWidth > 0, gap >= 0, width >= barWidth else {
            return 0
        }
        return Int(((width + gap) / (barWidth + gap)).rounded(.down))
    }

    /// The last levels, oldest first: the newest bar stands at the trailing edge, the oldest leaves at the leading one.
    struct Ring: Equatable {
        private(set) var levels: [Float] = []
        private(set) var capacity: Int

        init(capacity: Int) {
            self.capacity = max(0, capacity)
        }

        /// A new level, kept within 0...1; the oldest goes once the ring is full.
        mutating func append(_ level: Float) {
            guard capacity > 0 else {
                return
            }
            levels.append(level.isNaN ? 0 : min(1, max(0, level)))
            trim()
        }

        /// A new width: the newest levels stay.
        mutating func resize(to capacity: Int) {
            self.capacity = max(0, capacity)
            trim()
        }

        mutating func clear() {
            levels.removeAll()
        }

        private mutating func trim() {
            if levels.count > capacity {
                levels.removeFirst(levels.count - capacity)
            }
        }
    }
}
