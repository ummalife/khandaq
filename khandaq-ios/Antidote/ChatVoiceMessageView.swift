// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// A voice note in the transcript (redesign stage 3, E8): the round play button (0.2.56, as in Telegram),
/// the wave that fills as it plays, and the length in tabular figures, so the line keeps its width while
/// the seconds run. A tap or a drag on the wave moves to that point. While the note plays, its speed
/// stands after the length (ideas 1).
///
/// KHANDAQ (owner, 29.11.2026, "like WhatsApp, with a ruler and a round knob"): a round knob on the wave
/// shows where the note is and glides on with the sound (ChatVoiceKnobGeometry). Under a finger it grows,
/// the length says the time under the finger, and the note moves there once the finger lets go: it plays
/// on from there if it played, or waits there. For VoiceOver the wave is an adjustable element.
final class ChatVoiceMessageView: UIView {
    var onPlayTapped: (() -> Void)?
    // KHANDAQ (Android parity): scrub, a drag or a tap on the wave seeks; reports the share 0 to 1.
    var onSeek: ((Float) -> Void)? {
        didSet {
            refreshPositionForVoiceOver()
        }
    }
    /// KHANDAQ (ideas 1): a tap on the speed, which goes on to the next one.
    var onSpeedTapped: (() -> Void)?
    /// Said instead of "0:00" while the length is not known, as for a note that is not here yet: its size.
    var unknownLengthText: String?

    private let playButton = AirPlayButton()
    private let waveformView = VoiceWaveformView()
    private let durationLabel = UILabel()
    private let speedButton = VoiceSpeedButton()
    /// The length and, while the note plays, its speed: a hidden speed takes no room.
    private let trailingStack = UIStackView()
    private var fontCategory = UIApplication.shared.preferredContentSizeCategory
    private var isPlaying = false
    /// KHANDAQ (owner, 29.11.2026): the note as the player last gave it: where it is, as a share and in
    /// seconds, its length, and the words of the length (the length at rest, the time played while it plays).
    /// The knob and the length go back to it when a finger lets the knob go.
    private var playedShare: Float = 0
    private var playedTime: TimeInterval = 0
    private var duration: TimeInterval = 0
    private var playerTimeText: String?
    /// The share under the finger while it drags the knob, nil otherwise.
    private var scrubShare: Float?
    private let scrubGate = VoiceScrubGate()

    override init(frame: CGRect) {
        super.init(frame: frame)
        createViews()
        installConstraints()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The wave, where a drag scrubs; the swipe that answers the message leaves a drag there to it.
    var scrubArea: UIView {
        return waveformView
    }

    /// The button plays only a note that is on this device.
    func apply(enabled: Bool) {
        playButton.isEnabled = enabled
        waveformView.isEnabled = enabled
        waveformView.isUserInteractionEnabled = enabled
    }

    func update(isPlaying: Bool, progress: Float, currentTime: TimeInterval, duration: TimeInterval, enabled: Bool) {
        // KHANDAQ (owner, 29.11.2026): while the note plays on, the knob glides on to each place the player gives.
        let glides = isPlaying && self.isPlaying && progress > waveformView.progress
        self.isPlaying = isPlaying
        playedShare = progress
        playedTime = currentTime
        self.duration = duration
        playButton.isPlaying = isPlaying
        // The words are not drawn: they are what VoiceOver says for the button.
        playButton.accessibilityLabel = String(localized: isPlaying ? "air_voice_pause" : "air_voice_listen")
        // At rest the length of the note; while it plays the time played so far.
        if isPlaying {
            playerTimeText = Self.formatTime(currentTime)
        }
        else if duration > 0 || (unknownLengthText ?? "").isEmpty {
            playerTimeText = Self.formatTime(max(0, duration))
        }
        else {
            playerTimeText = unknownLengthText
        }
        playButton.accessibilityValue = playerTimeText
        apply(enabled: enabled)
        // KHANDAQ (owner, 29.11.2026): a finger on the knob keeps it, and the time under it, until it lets go.
        if scrubShare == nil {
            if glides {
                waveformView.glide(to: progress, over: ChatVoiceMessagePlayer.tickInterval)
            }
            else {
                waveformView.progress = progress
            }
            durationLabel.text = playerTimeText
        }
        refreshPositionForVoiceOver()
    }

    /// What VoiceOver says about the note: its length, or how far it has played.
    var spokenText: String {
        return playerTimeText ?? ""
    }

    /// KHANDAQ (owner, 29.11.2026): a finger takes the knob at `share` of the note. The knob grows, the length
    /// says the time under the finger, and the finger feels a light tick; the note moves only on release.
    func beginScrub(at share: Float) {
        scrubShare = share
        scrubGate.tick.selectionChanged()
        showScrub()
        waveformView.isKnobGrown = true
    }

    /// The finger drags the knob on to `share`.
    func moveScrub(to share: Float) {
        guard scrubShare != nil else {
            return
        }
        scrubShare = share
        showScrub()
    }

    /// The finger lets the knob go: the note moves there, unless the system took the drag away (`seeking`
    /// false), and the knob takes its size again. The player then says where the note is, as after a tap.
    func endScrub(seeking: Bool) {
        guard let share = scrubShare else {
            return
        }
        scrubShare = nil
        waveformView.progress = seeking ? share : playedShare
        waveformView.isKnobGrown = false
        durationLabel.text = playerTimeText
        refreshPositionForVoiceOver()
        if seeking {
            onSeek?(share)
        }
    }

    /// A tap on the wave: the note jumps there, and the knob with it.
    func jump(to share: Float) {
        guard scrubShare == nil else {
            return
        }
        waveformView.progress = share
        onSeek?(share)
    }

    /// KHANDAQ (ideas 1): the speed of the note while it plays or waits paused (ChatVoiceMessagePlayer
    /// .speedShown); nil hides it.
    func showSpeed(_ speed: Float?) {
        let text = speed.map { VoicePlaybackSpeed.text(for: $0) }
        guard text != shownSpeedText else {
            return
        }
        if let text = text {
            speedButton.text = text
        }
        speedButton.isHidden = text == nil
        // The wave gives the speed its room, or takes it back, on the next pass.
        setNeedsLayout()
    }

    /// The speed as it shows, nil while it is hidden.
    var shownSpeedText: String? {
        return speedButton.isHidden ? nil : speedButton.text
    }

    static func formatTime(_ seconds: TimeInterval) -> String {
        guard seconds.isFinite, seconds >= 0 else {
            return "0:00"
        }
        let total = Int(seconds.rounded(.down))
        return String(format: "%d:%02d", total / 60, total % 60)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != fontCategory {
            fontCategory = category
            durationLabel.font = KQFont.tabular(KQFont.font(.caption))
        }
        durationLabel.textColor = KQColor.ink3
        waveformView.setNeedsDisplay()
    }

    @objc private func playButtonTapped() {
        onPlayTapped?()
    }

    @objc private func speedButtonTapped() {
        onSpeedTapped?()
    }

    private func createViews() {
        playButton.accessibilityIdentifier = "air.voice.play"
        playButton.accessibilityLabel = String(localized: "air_voice_listen")
        playButton.addTarget(self, action: #selector(playButtonTapped), for: .touchUpInside)
        addSubview(playButton)

        // KHANDAQ (Android parity): scrub the note by dragging or tapping on the wave.
        // KHANDAQ (owner, 29.11.2026): the drag begins only sideways (VoiceScrubGate); VoiceOver steps the knob.
        waveformView.accessibilityTraits = UIAccessibilityTraitAdjustable
        waveformView.onVoiceOverStep = { [weak self] steps in
            self?.stepForVoiceOver(steps)
        }
        let pan = UIPanGestureRecognizer(target: self, action: #selector(waveformScrubbed(_:)))
        pan.delegate = scrubGate
        waveformView.addGestureRecognizer(pan)
        let tap = UITapGestureRecognizer(target: self, action: #selector(waveformScrubbed(_:)))
        waveformView.addGestureRecognizer(tap)
        addSubview(waveformView)

        durationLabel.font = KQFont.tabular(KQFont.font(.caption))
        durationLabel.textColor = KQColor.ink3
        durationLabel.isAccessibilityElement = false
        durationLabel.setContentHuggingPriority(.required, for: .horizontal)
        durationLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        speedButton.addTarget(self, action: #selector(speedButtonTapped), for: .touchUpInside)

        trailingStack.axis = .horizontal
        trailingStack.alignment = .center
        trailingStack.spacing = KQSpace.x8
        trailingStack.addArrangedSubview(durationLabel)
        trailingStack.addArrangedSubview(speedButton)
        addSubview(trailingStack)
        speedButton.isHidden = true
    }

    @objc private func waveformScrubbed(_ recognizer: UIGestureRecognizer) {
        let share = shareUnderFinger(of: recognizer)
        guard recognizer is UIPanGestureRecognizer else {
            if let share = share {
                jump(to: share)
            }
            return
        }
        switch recognizer.state {
            case .began:
                if let share = share {
                    beginScrub(at: share)
                }
            case .changed:
                if let share = share {
                    moveScrub(to: share)
                }
            case .ended:
                if let share = share {
                    moveScrub(to: share)
                }
                endScrub(seeking: true)
            case .cancelled, .failed:
                endScrub(seeking: false)
            default:
                break
        }
    }

    /// The share of the note under the finger of `recognizer`; nil while the wave has no width.
    private func shareUnderFinger(of recognizer: UIGestureRecognizer) -> Float? {
        let width = waveformView.bounds.width
        guard width > 0 else {
            return nil
        }
        return ChatVoiceKnobGeometry.fraction(atX: recognizer.location(in: waveformView).x,
                                              width: width,
                                              isRightToLeft: waveformView.effectiveUserInterfaceLayoutDirection == .rightToLeft)
    }

    /// The knob and the wave at the share under the finger, and the time there in the place of the length.
    private func showScrub() {
        guard let share = scrubShare else {
            return
        }
        waveformView.progress = share
        if duration > 0 {
            durationLabel.text = Self.formatTime(ChatVoiceKnobGeometry.time(atFraction: share, duration: duration))
        }
        refreshPositionForVoiceOver()
    }

    /// KHANDAQ (owner, 29.11.2026): for VoiceOver the wave is the knob, an adjustable element that says where
    /// the note is ("0:12 of 0:40") and moves it 5 seconds a swipe. Only a note that is here, with a length,
    /// has it.
    private func refreshPositionForVoiceOver() {
        waveformView.isAccessibilityElement = onSeek != nil && waveformView.isEnabled && duration > 0
        waveformView.accessibilityLabel = String(localized: "air_voice_position")
        let time = scrubShare.map { ChatVoiceKnobGeometry.time(atFraction: $0, duration: duration) } ?? playedTime
        waveformView.accessibilityValue = String(localized: "air_voice_position_format",
                                                 Self.formatTime(time), Self.formatTime(duration))
    }

    /// VoiceOver's swipe up (1) or down (-1) on the wave: the note moves 5 seconds on or back, and plays on
    /// from there if it played. The new place is said at once, before the player answers.
    private func stepForVoiceOver(_ steps: Int) {
        guard let onSeek = onSeek, waveformView.isEnabled, duration > 0, scrubShare == nil else {
            return
        }
        let share = ChatVoiceKnobGeometry.fraction(steppingFrom: playedTime, steps: steps, duration: duration)
        playedShare = share
        playedTime = ChatVoiceKnobGeometry.time(atFraction: share, duration: duration)
        waveformView.progress = share
        refreshPositionForVoiceOver()
        onSeek(share)
    }

    private func installConstraints() {
        playButton.snp.makeConstraints {
            $0.leading.top.equalToSuperview()
            // Gives way while a stack hides the note, instead of fighting its zero height.
            $0.bottom.equalToSuperview().priority(999)
        }
        waveformView.snp.makeConstraints {
            // The target reaches past the disc; the wave keeps its distance from the disc itself.
            $0.leading.equalTo(playButton.snp.trailing).offset(KQSpace.x10 - (KQSize.targetIos - KQSize.control))
            $0.trailing.equalTo(trailingStack.snp.leading).offset(-KQSpace.x10)
            $0.centerY.equalTo(playButton)
            $0.height.equalTo(KQSize.controlSmall)
        }
        trailingStack.snp.makeConstraints {
            $0.trailing.equalToSuperview()
            $0.centerY.equalTo(playButton)
        }
    }
}

/// KHANDAQ (owner, 29.11.2026): the numbers of the knob of a voice note, kept apart from UIKit so they can be
/// tested. The knob is 12 points across, 18 under a finger. It stands on the edge of the part played, but never
/// past an end of the wave, so the whole knob stays on it; the finger gives the share under it, mirrored in a
/// right-to-left layout. VoiceOver moves the note 5 seconds a swipe.
enum ChatVoiceKnobGeometry {
    static let restingDiameter: CGFloat = 12
    static let draggedDiameter: CGFloat = 18
    static let voiceOverStep: TimeInterval = 5

    /// The knob across: grown while a finger drags it.
    static func diameter(isDragged: Bool) -> CGFloat {
        return isDragged ? draggedDiameter : restingDiameter
    }

    /// A share of the note held between 0 and 1; one that is not a number is the start.
    static func clamped(_ fraction: Float) -> Float {
        guard fraction.isFinite else {
            return 0
        }
        return max(0, min(1, fraction))
    }

    /// The share of the note under a finger at `x` on a wave `width` wide. In a right-to-left layout the note
    /// starts at the right edge; a finger past an end is at that end.
    static func fraction(atX x: CGFloat, width: CGFloat, isRightToLeft: Bool) -> Float {
        guard width > 0, x.isFinite else {
            return 0
        }
        return clamped(Float((isRightToLeft ? width - x : x) / width))
    }

    /// The middle of the knob across a wave `width` wide at the share `fraction`: on the edge of the part
    /// played, held a radius in from each end. A wave narrower than the knob holds it in its middle.
    static func centerX(fraction: Float, width: CGFloat, diameter: CGFloat, isRightToLeft: Bool) -> CGFloat {
        guard width > diameter else {
            return max(0, width) / 2
        }
        let radius = diameter / 2
        let along = min(max(CGFloat(clamped(fraction)) * width, radius), width - radius)
        return isRightToLeft ? width - along : along
    }

    /// The time at the share `fraction` of a note `duration` long.
    static func time(atFraction fraction: Float, duration: TimeInterval) -> TimeInterval {
        guard duration.isFinite, duration > 0 else {
            return 0
        }
        return TimeInterval(clamped(fraction)) * duration
    }

    /// The share VoiceOver moves the note to: `steps` steps of 5 seconds from `start`, on for 1 and back for -1,
    /// never past either end. A share is a Float, so it is taken up to the next one when its time falls short of
    /// the step: the player would stop a hair before 0:07, and the place would be said as 0:06.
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

    /// Whether a drag that begins on the wave scrubs: the finger has gone more sideways than up or down. One
    /// up or down is left to the scroll of the conversation.
    static func beginsScrub(movement: CGPoint) -> Bool {
        return abs(movement.x) > abs(movement.y)
    }
}

/// KHANDAQ (owner, 29.11.2026): the delegate of the drag on the wave. The drag begins only sideways
/// (ChatVoiceKnobGeometry.beginsScrub), so a finger that scrolls the conversation neither ticks nor takes the
/// knob. It readies the tick the finger feels as it takes the knob when the finger comes down.
private final class VoiceScrubGate: NSObject, UIGestureRecognizerDelegate {
    let tick = UISelectionFeedbackGenerator()
    /// Where the finger came down on the wave. The recognizer's own translation is still zero when it asks
    /// whether to begin, so the drag is measured from here, as ChatReplySwipe measures it.
    private var touchDown: CGPoint?

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        if gestureRecognizer.numberOfTouches == 0 {
            touchDown = touch.location(in: gestureRecognizer.view)
            tick.prepare()
        }
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let touchDown = touchDown else {
            return false
        }
        let location = gestureRecognizer.location(in: gestureRecognizer.view)
        return ChatVoiceKnobGeometry.beginsScrub(movement: CGPoint(x: location.x - touchDown.x, y: location.y - touchDown.y))
    }
}

/// KHANDAQ (ideas 1): the speed of the note that plays, "1.5x" in tabular figures on a small raised pill,
/// as the filter pills are drawn. It is drawn 28 high and takes a touch over 44.
private final class VoiceSpeedButton: UIControl {
    private let label = UILabel()
    private var fontCategory = UIApplication.shared.preferredContentSizeCategory

    var text: String? {
        get {
            return label.text
        }
        set {
            label.text = newValue
            accessibilityValue = newValue
            invalidateIntrinsicContentSize()
        }
    }

    /// The words and 6 on each side, at least as wide as high: what the stack beside the length gives it.
    override var intrinsicContentSize: CGSize {
        let words = label.intrinsicContentSize
        let height = max(KQSize.controlSmall, words.height + KQSpace.x2 * 2)
        return CGSize(width: max(height, words.width + KQSpace.x6 * 2), height: height)
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_voice_speed")
        accessibilityIdentifier = "air.voice.speed"
        layer.borderWidth = KQStroke.hairline

        label.font = KQFont.tabular(KQFont.font(.caption))
        label.isUserInteractionEnabled = false
        addSubview(label)
        label.snp.makeConstraints {
            $0.center.equalToSuperview()
        }
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.7 : 1
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layer.cornerRadius = bounds.height / 2
    }

    /// The pill is drawn 28 high; the area that takes a touch is 44, so a thumb never aims at 28.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let growX = max(0, (KQSize.targetIos - bounds.width) / 2)
        let growY = max(0, (KQSize.targetIos - bounds.height) / 2)
        return bounds.insetBy(dx: -growX, dy: -growY).contains(point)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != fontCategory {
            fontCategory = category
            label.font = KQFont.tabular(KQFont.font(.caption))
            invalidateIntrinsicContentSize()
        }
        apply()
    }

    private func apply() {
        backgroundColor = KQColor.raised
        layer.borderColor = airCGColor(KQColor.lineStrong)
        label.textColor = KQColor.ink2
    }
}

// KHANDAQ (Figma): the wave of a voice note. There are no samples per message, so the bar heights are
// a fixed pseudo-wave, the same on every draw; the part played is drawn in ink.
private final class VoiceWaveformView: UIView {
    var progress: Float = 0 {
        didSet {
            setNeedsDisplay()
            placeKnob()
        }
    }

    var isEnabled = true {
        didSet {
            setNeedsDisplay()
            // KHANDAQ (owner, 29.11.2026): a note that is not here is not scrubbed, so it has no knob to take.
            knob.isHidden = !isEnabled
            knob.backgroundColor = playedColor
        }
    }

    /// KHANDAQ (owner, 29.11.2026): the knob grows while a finger drags it.
    var isKnobGrown = false {
        didSet {
            guard isKnobGrown != oldValue else {
                return
            }
            UIView.animate(withDuration: KQMotion.duration(KQMotion.tap), delay: 0,
                           options: [.curveEaseOut, .beginFromCurrentState, .allowUserInteraction],
                           animations: {
                self.placeKnob()
            }, completion: nil)
        }
    }

    /// VoiceOver's swipe up (1) or down (-1) on the wave.
    var onVoiceOverStep: ((Int) -> Void)?

    /// KHANDAQ (owner, 29.11.2026): the knob, a round playhead in the ink of the part played. It is made at its
    /// dragged size and scaled down at rest, so it grows round. It takes no touch: a finger on it is on the
    /// wave, which the swipe to reply leaves alone (ChatGenericFileCell.replySwipeExcludedViews).
    private let knob = UIView()

    private static let heights: [CGFloat] = (0..<44).map { i in
        let a = sin(Double(i) * 1.3)
        let b = sin(Double(i) * 0.7 + 1.1)
        let v = abs(a * 0.6 + b * 0.4)
        return CGFloat(0.25 + 0.7 * v)
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw

        let side = ChatVoiceKnobGeometry.draggedDiameter
        knob.bounds = CGRect(x: 0, y: 0, width: side, height: side)
        knob.layer.cornerRadius = side / 2
        knob.backgroundColor = playedColor
        knob.isUserInteractionEnabled = false
        addSubview(knob)
        placeKnob()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The knob goes on to `progress` at an even pace over `duration`: the player says where the note is once
    /// a tick, and in between the knob would stand still.
    func glide(to progress: Float, over duration: TimeInterval) {
        UIView.animate(withDuration: duration, delay: 0,
                       options: [.curveLinear, .beginFromCurrentState, .allowUserInteraction],
                       animations: {
            self.progress = progress
        }, completion: nil)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        placeKnob()
    }

    /// The note starts at the leading edge, so a new direction draws the wave and places the knob again: the
    /// bounds keep their size, and nothing else would.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            setNeedsDisplay()
            placeKnob()
        }
    }

    override func accessibilityIncrement() {
        onVoiceOverStep?(1)
    }

    override func accessibilityDecrement() {
        onVoiceOverStep?(-1)
    }

    /// The swipes move the note; a double tap would tap the middle of the wave and throw the note there.
    override func accessibilityActivate() -> Bool {
        return true
    }

    override func draw(_ rect: CGRect) {
        let heights = Self.heights
        let count = heights.count
        guard count > 0, bounds.width > 0, bounds.height > 0 else {
            return
        }
        let spacing = KQSpace.x2
        let barWidth = max(KQStroke.strong, (bounds.width - spacing * CGFloat(count - 1)) / CGFloat(count))
        let step = barWidth + spacing
        let playedCount = Int((Float(count) * max(0, min(1, progress))).rounded())
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let played = playedColor
        let rest = isEnabled ? KQColor.lineStrong : KQColor.line
        for i in 0..<count {
            let h = max(KQSpace.x2, heights[i] * bounds.height)
            let slot = rightToLeft ? count - 1 - i : i
            let barRect = CGRect(x: CGFloat(slot) * step, y: (bounds.height - h) / 2, width: barWidth, height: h)
            let path = UIBezierPath(roundedRect: barRect, cornerRadius: barWidth / 2)
            (i < playedCount ? played : rest).setFill()
            path.fill()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsDisplay()
    }

    /// The ink of the part played and of the knob; grey while the note is not here.
    private var playedColor: UIColor {
        return isEnabled ? KQColor.ink : KQColor.ink3
    }

    /// The knob at its size, on the edge of the part played and halfway up the wave.
    private func placeKnob() {
        let diameter = ChatVoiceKnobGeometry.diameter(isDragged: isKnobGrown)
        let scale = diameter / ChatVoiceKnobGeometry.draggedDiameter
        knob.transform = CGAffineTransform(scaleX: scale, y: scale)
        knob.center = CGPoint(x: ChatVoiceKnobGeometry.centerX(fraction: progress,
                                                               width: bounds.width,
                                                               diameter: diameter,
                                                               isRightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft),
                              y: bounds.midY)
    }
}
