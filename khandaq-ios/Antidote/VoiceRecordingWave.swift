// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreGraphics
import Foundation
import UIKit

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

extension VoiceRecordingLevels {
    /// Where fewer bars than this fit, the bar of the recording keeps its still dot instead of the wave (Android's rule).
    static let fewestBars = 8

    /// The frames of the bars of `levels` (the oldest first) in a wave of `size`: 2 wide and 2 apart, the newest at the
    /// end edge (the left one in a language written from the right), each as tall as its level and centred, a flat bar
    /// as tall as it is wide.
    static func bars(_ levels: [Float], in size: CGSize, rightToLeft: Bool) -> [CGRect] {
        let step = barWidth + barGap
        let count = levels.count
        return levels.enumerated().map { index, level in
            let fromEnd = CGFloat(count - 1 - index) * step
            let x = rightToLeft ? fromEnd : size.width - barWidth - fromEnd
            let shown = level.isNaN ? 0 : min(1, max(0, level))
            let height = max(barWidth, (size.height * CGFloat(shown)).rounded())
            return CGRect(x: x, y: ((size.height - height) / 2).rounded(), width: barWidth, height: height)
        }
    }
}

/// KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the live wave of a recording, as Android's VoiceRecordingWaveView.
/// The bars of the last levels (VoiceRecordingLevels.bars) in the action colour; a new level draws it once, nothing is
/// eased and nothing runs between two levels, so the wave stands still while the recording is paused. It is no
/// accessibility element: the timer is what VoiceOver hears of the recording.
final class VoiceRecordingWaveView: UIView {
    private(set) var ring = VoiceRecordingLevels.Ring(capacity: 0)

    /// The colour of the bars.
    var barColor = KQColor.accent {
        didSet {
            setNeedsDisplay()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .clear
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        contentMode = .redraw
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether the wave has the room for its fewest bars; the bar of the recording shows its still dot when it has not.
    var hasRoom: Bool {
        return ring.capacity >= VoiceRecordingLevels.fewestBars
    }

    /// A level of the recorder came (GroupVoiceMessageRecorder.currentLevel): one bar more at the end edge. Nil, while
    /// paused or stopped, adds nothing.
    func add(_ level: Float?) {
        guard let level = level else {
            return
        }
        ring.append(level)
        setNeedsDisplay()
    }

    /// A new recording starts flat.
    func clear() {
        ring.clear()
        setNeedsDisplay()
    }

    /// The frames the bars are drawn in now.
    var barFrames: [CGRect] {
        return VoiceRecordingLevels.bars(ring.levels, in: bounds.size,
                                         rightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let capacity = VoiceRecordingLevels.capacity(width: bounds.width)
        if capacity != ring.capacity {
            ring.resize(to: capacity)
            setNeedsDisplay()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        guard let context = UIGraphicsGetCurrentContext() else {
            return
        }
        context.setFillColor(barColor.resolvedColor(with: traitCollection).cgColor)
        for frame in barFrames {
            context.addPath(UIBezierPath(roundedRect: frame, cornerRadius: VoiceRecordingLevels.barWidth / 2).cgPath)
        }
        context.fillPath()
    }
}
