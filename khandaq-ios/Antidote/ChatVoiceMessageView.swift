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
///
/// KHANDAQ (owner, 30.11.2026, task 7): an audio file plays in the same view; the scrub, the drag and the VoiceOver
/// step are those of every player of the app (MediaSeek, MediaScrub), the video's too.
final class ChatVoiceMessageView: UIView {
    /// KHANDAQ (APP-13 i4, docs/SPOKEN.md section 4, the third way): what tells VoiceOver that Listen became Pause, or
    /// Pause Listen, under its focus, and where the speed that goes gives the focus; the tests listen here, as for
    /// ChatInputView.post.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether VoiceOver's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }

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
    /// KHANDAQ (task 7): the finger on the knob, the drag of every scale of the app (MediaScrub).
    private var scrub = MediaScrub()
    private let scrubGate = VoiceScrubGate()
    /// The bubble the note stands in (owner, 01.12.2026, bubbles).
    private var fill = AirBubbleFill.other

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
        // The words are not drawn: they are what VoiceOver says for the button, said again under its focus (relabel).
        ChatVoiceMessageView.relabel(playButton, String(localized: isPlaying ? "air_voice_pause" : "air_voice_listen"))
        // At rest the length of the note; while it plays the time played so far. KHANDAQ (task 7): a length not
        // known yet, with no size to say instead, is "--:--", not a length of "0:00".
        if isPlaying {
            playerTimeText = MediaSeek.timeText(currentTime)
        }
        else if duration > 0 {
            playerTimeText = MediaSeek.timeText(duration)
        }
        else if let size = unknownLengthText, !size.isEmpty {
            playerTimeText = size
        }
        else {
            playerTimeText = MediaSeek.unknownTimeText
        }
        playButton.accessibilityValue = playerTimeText
        apply(enabled: enabled)
        // KHANDAQ (owner, 29.11.2026): a finger on the knob keeps it, and the time under it, until it lets go.
        if !scrub.isDragging {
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
        scrub.begin(at: share)
        scrubGate.tick.selectionChanged()
        showScrub()
        waveformView.isKnobGrown = true
    }

    /// The finger drags the knob on to `share`.
    func moveScrub(to share: Float) {
        guard scrub.move(to: share) else {
            return
        }
        showScrub()
    }

    /// The finger lets the knob go: the note moves there, unless the system took the drag away (`seeking`
    /// false), and the knob takes its size again. The player then says where the note is, as after a tap.
    func endScrub(seeking: Bool) {
        guard scrub.isDragging else {
            return
        }
        let target = scrub.end(seeking: seeking)
        waveformView.progress = target ?? playedShare
        waveformView.isKnobGrown = false
        durationLabel.text = playerTimeText
        refreshPositionForVoiceOver()
        if let target = target {
            onSeek?(target)
        }
    }

    /// A tap on the wave: the note jumps there, and the knob with it.
    func jump(to share: Float) {
        guard !scrub.isDragging else {
            return
        }
        let target = MediaSeek.clamped(share)
        waveformView.progress = target
        onSeek?(target)
    }

    /// KHANDAQ (ideas 1): the speed of the note while it plays or waits paused (ChatVoiceMessagePlayer
    /// .speedShown); nil hides it.
    func showSpeed(_ speed: Float?) {
        let text = speed.map { VoicePlaybackSpeed.text(for: $0) }
        guard text != shownSpeedText else {
            return
        }
        // KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5): a new speed under VoiceOver's focus, at a tap on it, is said
        // again where the focus stands, as Listen and Pause are (relabel): VoiceOver does not read a value that changes
        // under it. A focus elsewhere stays.
        let saidAgain = text != nil && !speedButton.isHidden && ChatVoiceMessageView.isFocused(speedButton)
        if let text = text {
            speedButton.text = text
        }
        // KHANDAQ (APP-13 i4): the speed goes as the note ends; VoiceOver's focus on it goes to the play button, which
        // says Listen by then, as Android's AirFocusKeep.handOver. A focus elsewhere stays.
        let focusGoes = text == nil && !speedButton.isHidden && ChatVoiceMessageView.isFocused(speedButton)
        speedButton.isHidden = text == nil
        if focusGoes {
            ChatVoiceMessageView.post(UIAccessibilityLayoutChangedNotification, playButton)
        }
        else if saidAgain {
            ChatVoiceMessageView.post(UIAccessibilityLayoutChangedNotification, speedButton)
        }
        // The wave gives the speed its room, or takes it back, on the next pass.
        setNeedsLayout()
    }

    /// The speed as it shows, nil while it is hidden.
    var shownSpeedText: String? {
        return speedButton.isHidden ? nil : speedButton.text
    }

    /**
     KHANDAQ (APP-13 i4, docs/SPOKEN.md section 5): `button` is named `label` from now on. VoiceOver says an element's
     words as its focus comes to it, not as they change under it: a new name under its focus, as Listen that becomes
     Pause at a tap or Pause that becomes Listen as the note ends, is said again by a layout change that names the
     button, where the focus already stands. A focus elsewhere stays, and the same name says nothing.
     */
    static func relabel(_ button: UIView, _ label: String) {
        guard button.accessibilityLabel != label else {
            return
        }
        button.accessibilityLabel = label
        if isFocused(button) {
            post(UIAccessibilityLayoutChangedNotification, button)
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != fontCategory {
            fontCategory = category
            durationLabel.font = KQFont.tabular(KQFont.font(.caption))
        }
        waveformView.setNeedsDisplay()
    }

    /// The disc is 36 points and the target 44: a thumb over the bubble's padding is on it.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        return bounds.insetBy(dx: 0, dy: min(0, (bounds.height - KQSize.targetIos) / 2)).contains(point)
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
        applyFill()
    }

    private func applyFill() {
        playButton.fill = fill
        waveformView.fill = fill
        speedButton.fill = fill
        durationLabel.textColor = fill.meta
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
        return MediaSeek.fraction(atX: recognizer.location(in: waveformView).x,
                                  width: width,
                                  isRightToLeft: waveformView.effectiveUserInterfaceLayoutDirection == .rightToLeft)
    }

    /// The knob and the wave at the share under the finger, and the time there in the place of the length.
    private func showScrub() {
        guard let share = scrub.share else {
            return
        }
        waveformView.progress = share
        if duration > 0 {
            durationLabel.text = MediaSeek.timeText(MediaSeek.time(atFraction: share, duration: duration))
        }
        refreshPositionForVoiceOver()
    }

    /// KHANDAQ (owner, 29.11.2026): for VoiceOver the wave is the knob, an adjustable element that says where
    /// the note is ("0:12 of 0:40") and moves it 5 seconds a swipe. Only a note that is here, with a length,
    /// has it.
    private func refreshPositionForVoiceOver() {
        waveformView.isAccessibilityElement = onSeek != nil && waveformView.isEnabled && duration > 0
        waveformView.accessibilityLabel = String(localized: "air_voice_position")
        let time = scrub.share.map { MediaSeek.time(atFraction: $0, duration: duration) } ?? playedTime
        waveformView.accessibilityValue = String(localized: "air_voice_position_format",
                                                 MediaSeek.timeText(time), MediaSeek.timeText(duration))
    }

    /// VoiceOver's swipe up (1) or down (-1) on the wave: the note moves 5 seconds on or back, and plays on
    /// from there if it played. The new place is said at once, before the player answers.
    private func stepForVoiceOver(_ steps: Int) {
        guard let onSeek = onSeek, waveformView.isEnabled, duration > 0, !scrub.isDragging else {
            return
        }
        let share = MediaSeek.fraction(steppingFrom: playedTime, steps: steps, duration: duration)
        playedShare = share
        playedTime = MediaSeek.time(atFraction: share, duration: duration)
        waveformView.progress = share
        refreshPositionForVoiceOver()
        onSeek(share)
    }

    /// KHANDAQ (redesign v2, C05 voice): two lines, as the kit draws a voice note. The round Play and the wave beside
    /// it; under the start of the wave the length (the time played while it plays) and the speed; the time of the
    /// message stays the bubble's, at the end of that line where it has the room.
    private func installConstraints() {
        playButton.snp.makeConstraints {
            $0.leading.top.equalToSuperview()
        }
        waveformView.snp.makeConstraints {
            $0.leading.equalTo(playButton.snp.trailing).offset(KQSpace.x10)
            $0.trailing.equalToSuperview()
            $0.centerY.equalTo(playButton)
            $0.height.equalTo(KQSize.controlSmall)
        }
        trailingStack.snp.makeConstraints {
            $0.leading.equalTo(waveformView)
            $0.top.equalTo(playButton.snp.bottom).offset(KQSpace.x2)
        }
    }
}

// KHANDAQ (owner, 01.12.2026, bubbles): the note in its bubble.
extension ChatVoiceMessageView: AirBubbleBody {
    /// A note is as wide as a photo at most, so a wave is no longer than the thumb goes.
    private static let widest: CGFloat = 240
    /// The room of the speed beside the length, kept whether it shows or not, as a note that plays keeps its bubble.
    private static let speedRoom: CGFloat = KQSize.targetIos

    /// KHANDAQ (redesign v2, C05 voice): the note takes its widest where the bubble has it, in two lines: Play and the
    /// wave, then the length and the room of the speed under the start of the wave. That second line is the last one,
    /// so the bubble's time stands at its end where it fits, under it where it does not.
    func bodySize(width: CGFloat, meta: CGSize) -> AirBubbleBodySize {
        let length = durationLabel.sizeThatFits(CGSize(width: width, height: CGFloat.greatestFiniteMagnitude))
        let lineHeight = max(ceil(length.height), ceil(speedButton.intrinsicContentSize.height))
        let taken = min(width, ChatVoiceMessageView.widest)
        let line = AirPlayGlyph.side + KQSpace.x10 + ceil(length.width) + trailingStack.spacing
            + ChatVoiceMessageView.speedRoom
        return AirBubbleBodySize(size: CGSize(width: taken, height: AirPlayGlyph.side + KQSpace.x2 + lineHeight),
                                 lastLine: min(taken, line))
    }

    func show(on fill: AirBubbleFill) {
        guard fill != self.fill else {
            return
        }
        self.fill = fill
        applyFill()
    }
}

/// KHANDAQ (owner, 01.12.2026, bubbles): the bars of the wave of a voice note: as many as its width takes at their
/// thinnest, so the wave of a narrow bubble has its whole note.
enum ChatVoiceWave {
    static let gap: CGFloat = KQSpace.x2

    static func bars(in width: CGFloat, most: Int) -> Int {
        guard width > 0 else {
            return 0
        }
        return min(most, max(1, Int(((width + gap) / (KQStroke.strong + gap)).rounded(.down))))
    }
}

/// KHANDAQ (owner, 29.11.2026): the numbers of the knob of a voice note, kept apart from UIKit so they can be
/// tested. The knob is 12 points across, 18 under a finger. It stands on the edge of the part played, but never
/// past an end of the wave, so the whole knob stays on it. KHANDAQ (task 7): the share under a finger, the time at
/// a share and the 5 seconds of a VoiceOver swipe are those of every scale of the app (MediaSeek).
enum ChatVoiceKnobGeometry {
    static let restingDiameter: CGFloat = 12
    static let draggedDiameter: CGFloat = 18

    /// The knob across: grown while a finger drags it.
    static func diameter(isDragged: Bool) -> CGFloat {
        return isDragged ? draggedDiameter : restingDiameter
    }

    /// The middle of the knob across a wave `width` wide at the share `fraction`: on the edge of the part
    /// played, held a radius in from each end. A wave narrower than the knob holds it in its middle.
    static func centerX(fraction: Float, width: CGFloat, diameter: CGFloat, isRightToLeft: Bool) -> CGFloat {
        guard width > diameter else {
            return max(0, width) / 2
        }
        let radius = diameter / 2
        let along = min(max(CGFloat(MediaSeek.clamped(fraction)) * width, radius), width - radius)
        return isRightToLeft ? width - along : along
    }
}

/// KHANDAQ (owner, 29.11.2026): the delegate of the drag on the wave. The drag begins only sideways
/// (MediaSeek.beginsScrub), so a finger that scrolls the conversation neither ticks nor takes the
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
        return MediaSeek.beginsScrub(movement: CGPoint(x: location.x - touchDown.x, y: location.y - touchDown.y))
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

    /// The words and 6 on each side: what the stack beside the length gives it. KHANDAQ (redesign v2, C05 voice): with
    /// no plate it is one line of its words high, the same with a speed or none, so a note keeps its bubble when the
    /// speed comes and goes; its touch still reaches 44 (point(inside:)).
    override var intrinsicContentSize: CGSize {
        let words = label.intrinsicContentSize
        return CGSize(width: words.width + KQSpace.x6 * 2, height: ceil(label.font.lineHeight))
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_voice_speed")
        accessibilityIdentifier = "air.voice.speed"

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

    /// KHANDAQ (redesign v2, C05 voice, as Android's 8c515d45f): the selected fill of the bubble under a finger alone.
    override var isHighlighted: Bool {
        didSet {
            apply()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layer.cornerRadius = bounds.height / 2
    }

    /// The words are drawn one line high; the area that takes a touch is 44, so a thumb never aims at them alone.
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

    /// The bubble the speed stands in. KHANDAQ (redesign v2, C05 voice): its words in the bubble's link colour, on no
    /// plate but under a finger, as the kit writes "1x" under the wave.
    var fill = AirBubbleFill.other {
        didSet {
            apply()
        }
    }

    private func apply() {
        backgroundColor = isHighlighted ? fill.selectedGround : .clear
        label.textColor = fill.link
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

    /// The bubble the wave stands in: the part played in its ink, the rest in its meta.
    var fill = AirBubbleFill.other {
        didSet {
            setNeedsDisplay()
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
        let count = ChatVoiceWave.bars(in: bounds.width, most: heights.count)
        guard count > 0, bounds.height > 0 else {
            return
        }
        let spacing = ChatVoiceWave.gap
        let barWidth = max(KQStroke.strong, (bounds.width - spacing * CGFloat(count - 1)) / CGFloat(count))
        let step = barWidth + spacing
        let playedCount = Int((Float(count) * max(0, min(1, progress))).rounded())
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let played = playedColor
        // KHANDAQ (redesign v2, C05 voice): the rest of the wave in the action colour, faint; grey while not here.
        let rest = isEnabled ? fill.link.withAlphaComponent(VoiceWaveformView.restAlpha) : fill.meta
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

    /// KHANDAQ (redesign v2, C05 voice): the part played and the knob in the bubble's link colour, the kit's accent;
    /// the meta while the note is not here.
    private var playedColor: UIColor {
        return isEnabled ? fill.link : fill.meta
    }

    /// The faint rest of the wave, as the kit draws it: the accent at a third, as on Android (8c515d45f).
    static let restAlpha: CGFloat = 1.0 / 3.0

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
