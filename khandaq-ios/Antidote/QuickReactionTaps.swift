// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import UIKit.UIGestureRecognizerSubclass

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.4): the double tap of a message, a recognizer of its own: two taps of
 one finger, the second coming down within QuickReaction.window of the first one's lift and close to it. It recognizes
 at the second lift, and fails as soon as a second tap can no longer come, so that what opens on a tap (a tap named
 QuickReactionTaps.waitsName, which waits for it to fail) opens 300 ms after the lift, within the limit of 350 ms. A
 tap of UIKit of two taps fails only after a window of its own, which is not documented and is longer than the limit
 (measured on the simulator, section 2.4).
 */
final class QuickReactionDoubleTap: UIGestureRecognizer {
    /// How far a touch may move and still be a tap.
    static let slop: CGFloat = 16
    /// How far from the first tap the second may come down.
    static let reach: CGFloat = 44
    /// How long a touch may be held and still be a tap: a longer one is a press (the menu opens at 0.4 s).
    static let held: TimeInterval = 0.35

    /// Where the first tap went down, in the recognizer's view; nil before it.
    private var firstPoint: CGPoint?
    /// Where the touch followed now went down.
    private var downPoint = CGPoint.zero
    /// The touch followed now; nil between the two taps.
    private var tracked: UITouch?
    private var lifts = 0
    private var timer: Timer?

    /// When the last first tap went up, and when the recognizer last failed for want of a second, in the uptime of the
    /// system: what the tests measure the wait of a tap by.
    @objc private(set) var liftedAt: TimeInterval = 0
    @objc private(set) var failedAt: TimeInterval = 0

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        name = QuickReactionTaps.name
        // Every touch reaches the views as before: the double tap only listens.
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        guard state == .possible else {
            return
        }
        guard tracked == nil, touches.count == 1, let touch = touches.first else {
            // A second finger: no double tap.
            fail()
            return
        }
        let point = touch.location(in: view)
        if let first = firstPoint {
            // The second tap: within the window after the first one's lift, and close to it.
            let late = moment(of: touch) - liftedAt > QuickReaction.window
            guard !late, QuickReactionDoubleTap.distance(point, first) <= QuickReactionDoubleTap.reach else {
                fail()
                return
            }
        }
        else {
            firstPoint = point
        }
        stopTimer()
        tracked = touch
        downPoint = point
        // A touch held longer is a press.
        startTimer(after: QuickReactionDoubleTap.held)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        guard state == .possible, let touch = tracked, touches.contains(touch) else {
            return
        }
        if QuickReactionDoubleTap.distance(touch.location(in: view), downPoint) > QuickReactionDoubleTap.slop {
            fail()
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        guard state == .possible, let touch = tracked, touches.contains(touch) else {
            return
        }
        tracked = nil
        stopTimer()
        lifts += 1
        guard lifts == 1 else {
            state = .ended
            return
        }
        liftedAt = moment(of: touch)
        startTimer(after: max(0, liftedAt + QuickReaction.window - ProcessInfo.processInfo.systemUptime))
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
        guard state == .possible else {
            return
        }
        fail()
    }

    override func reset() {
        super.reset()
        stopTimer()
        firstPoint = nil
        tracked = nil
        lifts = 0
    }

    /// The point of the first tap, in `view`: the message the double tap is on.
    override func location(in view: UIView?) -> CGPoint {
        guard let first = firstPoint, let own = self.view else {
            return super.location(in: view)
        }
        return own.convert(first, to: view)
    }

    /// It takes nothing from another recognizer, and none takes it: the taps that wait for it fail when it succeeds.
    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool {
        return false
    }

    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool {
        return false
    }

    private func fail() {
        stopTimer()
        guard state == .possible else {
            return
        }
        failedAt = ProcessInfo.processInfo.systemUptime
        state = .failed
    }

    /// When `touch` happened, in the uptime of the system: its own time, or now for one that has none.
    private func moment(of touch: UITouch) -> TimeInterval {
        let now = ProcessInfo.processInfo.systemUptime
        return touch.timestamp > 0 && touch.timestamp <= now ? touch.timestamp : now
    }

    private func startTimer(after interval: TimeInterval) {
        let timer = Timer(timeInterval: interval, repeats: false) { [weak self] _ in
            self?.fail()
        }
        // In every mode of the loop: a scroll that tracks the finger must not hold it.
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    private func stopTimer() {
        timer?.invalidate()
        timer = nil
    }

    private static func distance(_ one: CGPoint, _ other: CGPoint) -> CGFloat {
        return hypot(one.x - other.x, one.y - other.y)
    }
}

/// A screen whose log takes the double tap (docs/QUICK-REACTION.md 2.1): a chat with a person, Saved Messages, a group.
protocol QuickReactionScreen: AnyObject {
    /// The log of the screen.
    var quickReactionLog: UITableView? { get }
    /// The message a reaction on the row of `cell` goes to (an album's on its item 0), found again in the log by the id
    /// the row was drawn with; nil for a row that draws none, and once the message left the log. A lookup in the log:
    /// only a double tap and the action of a screen reader ask it, once each (react(on:)).
    func quickReactionMessage(of cell: ChatMovableDateCell) -> OCTMessageAbstract?
    /// Whether `message` takes a reaction now, by QuickReaction.takes with the screen's place.
    func quickReactionTakes(_ message: OCTMessageAbstract) -> Bool
    /// Puts ours with `emoji` on `message`, or takes it back: the function a pick in the bar of the menu calls.
    func quickReactionToggle(_ message: OCTMessageAbstract, emoji: String)
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.1 to 2.6): the double tap of the messages of a log. It listens on
 the table, where every touch of the log reaches it, and takes a touch only on a part of a line that reacts (2.3): the
 words, the bubble around them, a picture, a circle, a map, the row of a file, on a line that takes a reaction (2.2),
 with the setting not Off, nothing chosen and no screen reader nor switch running; a link, a mention, a chip and every
 control keep their own taps. The taps of what opens on a tap (named `waitsName`) and the text's own double tap wait for
 it to fail. It reacts as a pick of the reaction in the bar of the menu does, with a tick and the chip's motion when
 ours changed (section 3); a screen reader has the same as the first action of the entry (offerAction(on:target:)).
 A row keeps the message a reaction on it goes to as it is drawn: a touch and the action read that, and nothing of the
 log is looked up until a double tap or the action, which find it again by its id once.
 */
final class QuickReactionTaps: NSObject, UIGestureRecognizerDelegate {
    /// The name of the double tap on a log.
    static let name = "kq.quickReaction"
    /// The name of a tap of a part that opens what it shows (a picture, an item of an album, a circle, the map, the row
    /// of a file): on a line that takes the double tap it waits for it to fail (section 2.4).
    static let waitsName = "kq.quickReaction.waits"

    private weak var screen: QuickReactionScreen?
    let recognizer: QuickReactionDoubleTap

    init(screen: QuickReactionScreen, log: UITableView) {
        self.screen = screen
        recognizer = QuickReactionDoubleTap(target: nil, action: nil)
        super.init()
        recognizer.addTarget(self, action: #selector(doubleTapped(_:)))
        recognizer.delegate = self
        log.addGestureRecognizer(recognizer)
    }

    // MARK: - The double tap

    @objc func doubleTapped(_ recognizer: UIGestureRecognizer) {
        guard let log = screen?.quickReactionLog, let cell = row(at: recognizer.location(in: log), in: log) else {
            return
        }
        // No word stays chosen by it, whatever the text did with the taps meanwhile (section 2.3).
        cell.bubble?.clearTextSelection()
        react(on: cell)
    }

    /// What a double tap on the row of `cell` does: the reaction of the setting on its message, as a pick of it in the bar
    /// of the menu, when the line takes one; the tick and the chip's motion when ours changed. Whether it reacted.
    @discardableResult
    func react(on cell: ChatMovableDateCell) -> Bool {
        guard let screen = screen, let log = screen.quickReactionLog, !log.isEditing, let emoji = QuickReaction.now(),
              let message = screen.quickReactionMessage(of: cell), !message.isInvalidated,
              screen.quickReactionTakes(message) else {
            return false
        }
        let before = ChatReactionsFormat.keptOwnEmoji(from: message.reactionsJSON)
        let messageId = message.uniqueIdentifier
        screen.quickReactionToggle(message, emoji: emoji)
        guard !message.isInvalidated else {
            return true
        }
        let after = ChatReactionsFormat.keptOwnEmoji(from: message.reactionsJSON)
        if after != before {
            QuickReactionFeedback.changed(on: cell, messageId: messageId, before: before, after: after,
                                          reactionsAfter: message.reactionsJSON)
        }
        return true
    }

    /// Whether a double tap may start on `cell` now: its line takes a reaction, the setting is not Off and nothing is
    /// chosen.
    func isActive(_ cell: ChatMovableDateCell) -> Bool {
        return QuickReaction.now() != nil && takesReaction(cell)
    }

    /// Whether the line of `cell` takes a reaction now, nothing chosen: by the message the row keeps as it was drawn
    /// (ChatMovableDateCell.quickReactionTarget), which is not looked up in the log for it.
    private func takesReaction(_ cell: ChatMovableDateCell) -> Bool {
        guard let screen = screen, let log = screen.quickReactionLog, !log.isEditing,
              let message = cell.quickReactionTarget, !message.isInvalidated else {
            return false
        }
        return screen.quickReactionTakes(message)
    }

    // MARK: - A screen reader (section 2.6)

    /// The action of the entry of `cell` that does what a double tap does, "React with E", or "Remove reaction E" where
    /// ours is E: first among its actions (ChatMovableDateCell.quickReactionAction); none where the line takes none or
    /// the setting is Off. Offered as the row is drawn with `target`, the message a reaction on it goes to, which the
    /// cell keeps; asked again whenever a screen reader reads the actions of the row (refreshAction(on:)).
    func offerAction(on cell: ChatMovableDateCell, target: OCTMessageAbstract?) {
        cell.quickReactionTaps = self
        cell.quickReactionTarget = target
        refreshAction(on: cell)
    }

    /// The action of the entry of `cell` as the setting, Off and Select are now, for the message the cell keeps.
    func refreshAction(on cell: ChatMovableDateCell) {
        guard let emoji = QuickReaction.now(), takesReaction(cell), let message = cell.quickReactionTarget else {
            cell.quickReactionAction = nil
            return
        }
        let name = QuickReaction.actionName(emoji: emoji, ours: ChatReactionsFormat.keptOwnEmoji(from: message.reactionsJSON))
        cell.quickReactionAction = UIAccessibilityCustomAction(name: name) { [weak self, weak cell] _ in
            guard let self = self, let cell = cell else {
                return false
            }
            return self.react(on: cell)
        }
    }

    // MARK: - Where the finger is (section 2.3)

    /// The part of the message of `cell` that a touch which came down on `view` at `point` (in the cell) is on; nil off
    /// the message (the empty width of the row, the line of a day, the author's tile, the room between chips under the
    /// bubble).
    static func part(on view: UIView?, at point: CGPoint, in cell: ChatMovableDateCell) -> QuickReactionPart? {
        guard let bubble = cell.bubble, let view = view else {
            return nil
        }
        let inBubble = cell.convert(point, to: bubble)
        // The chips, in the bubble or under it.
        let chips = bubble.reactionsView
        if view.isDescendant(of: chips) {
            if chips.chip(at: cell.convert(point, to: chips)) != nil {
                return .chip
            }
            return bubble.bounds.contains(inBubble) ? .meta : nil
        }
        guard view.isDescendant(of: bubble) else {
            return nil
        }
        // A touch on the words lands on a view inside the text view, of UIKit's own, with taps of its own: the walk
        // starts at the text view.
        let inWords = sequence(first: view, next: { $0.superview }).prefix(while: { $0 !== bubble })
            .first { $0 is UITextView }
        var piece: UIView? = inWords ?? view
        while let current = piece, current !== bubble {
            if let part = ownPart(of: current) {
                return part
            }
            piece = current.superview
        }
        // The map of a location takes the bubble's own tap.
        if let waiting = waitingTap(of: bubble) {
            return waitingPart(of: waiting)
        }
        if bubble.wordsTakeTap(at: inBubble) {
            return bubble.link(at: inBubble) != nil ? .link : .mention
        }
        if cell.bubbleEntry?.editedMark.takes(cell.convert(point, to: cell.contentView), on: view) == true {
            return .edited
        }
        return .words
    }

    /// The part `piece` is itself, nil for a piece that is only a part of the bubble around it.
    private static func ownPart(of piece: UIView) -> QuickReactionPart? {
        if let waiting = waitingTap(of: piece) {
            return waitingPart(of: waiting)
        }
        switch piece {
            case is ChatReplyQuoteView:
                return .quote
            case is UIControl:
                return .button
            case is AirAuthorLabel:
                return .name
            case is UITextView:
                return nil
            default:
                // A piece with a tap of its own, as the wave of a voice note.
                let taps = (piece.gestureRecognizers ?? []).contains { $0 is UITapGestureRecognizer && $0.isEnabled }
                return taps ? .button : nil
        }
    }

    /// The tap of `piece` that waits for the double tap, if it has one.
    private static func waitingTap(of piece: UIView) -> UIGestureRecognizer? {
        return (piece.gestureRecognizers ?? []).first { $0.name == waitsName && $0.isEnabled }
    }

    /// What a tap that waits opens, by the view it is on.
    private static func waitingPart(of tap: UIGestureRecognizer) -> QuickReactionPart {
        switch tap.view {
            case is VideoCircleView:
                return .circle
            case is AirFileRowView:
                return .fileRow
            case is BubbleView:
                return .location
            default:
                return .picture
        }
    }

    /// The row of the log at `point`, a row of a message.
    private func row(at point: CGPoint, in log: UITableView) -> ChatMovableDateCell? {
        guard let indexPath = log.indexPathForRow(at: point) else {
            return nil
        }
        return log.cellForRow(at: indexPath) as? ChatMovableDateCell
    }

    // MARK: - UIGestureRecognizerDelegate

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard !UIAccessibilityIsVoiceOverRunning(), !UIAccessibilityIsSwitchControlRunning(),
              let log = screen?.quickReactionLog, let cell = row(at: touch.location(in: log), in: log),
              isActive(cell) else {
            return false
        }
        let part = QuickReactionTaps.part(on: touch.view, at: touch.location(in: cell), in: cell)
        return part?.reacts == true
    }

    /// What opens on a tap waits for the double tap (section 2.4), and the text's own double tap, which would choose a
    /// word, gives way to it (2.3). Asked only of a touch the double tap took, on a line that takes it.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        if otherGestureRecognizer.name == QuickReactionTaps.waitsName {
            return true
        }
        guard otherGestureRecognizer.view is UITextView else {
            return false
        }
        return ((otherGestureRecognizer as? UITapGestureRecognizer)?.numberOfTapsRequired ?? 0) >= 2
    }
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 3): what a double tap that changed ours is felt by: one light tick, as
 the long press of the menu's; the chip of ours before it fading in the tap time when it goes with it, and the chip that
 holds ours after it coming in from 0.6 of its size with a fade, in the state time on the out curve, once the row is
 drawn again with it. With Reduce Motion a fade alone, of at most 120 ms. Only the opacity and the scale of the layers
 move, so the layout of the chips is not touched. Open to the tests by its name in the runtime, KQQuickReactionFeedback.
 */
@objc(KQQuickReactionFeedback)
final class QuickReactionFeedback: NSObject {
    /// How small a chip that comes in starts.
    @objc static let arrivalScale: CGFloat = 0.6
    /// The key of the motion of a chip on its layer.
    @objc static let motionKey = "kq.quickReaction.motion"
    /// How long after its double tap the row may be drawn again for its chip to come in.
    static let arrivalWait: TimeInterval = 2
    private static let arrivalsKept = 16
    private static var arrivals: [(messageId: String, emoji: String, at: TimeInterval)] = []

    /// Ours on the message `messageId` of `cell` changed from `before` to `after`, the message holding `reactionsAfter`.
    static func changed(on cell: ChatMovableDateCell, messageId: String?, before: String?, after: String?,
                        reactionsAfter: String?) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if let before = before, !ChatReactionsFormat.chips(from: reactionsAfter).contains(where: { $0.emoji == before }),
           let going = cell.bubble?.reactionsView.plate(of: before) {
            going.layer.add(departure(), forKey: motionKey)
        }
        guard let messageId = messageId, let after = after else {
            return
        }
        arrivals.removeAll { $0.messageId == messageId }
        arrivals.append((messageId, after, ProcessInfo.processInfo.systemUptime))
        if arrivals.count > arrivalsKept {
            arrivals.removeFirst(arrivals.count - arrivalsKept)
        }
    }

    /// The row of the message `messageId` is drawn in `cell`: the chip that holds ours after its double tap comes in,
    /// once.
    static func arrive(in cell: ChatMovableDateCell, messageId: String?) {
        let now = ProcessInfo.processInfo.systemUptime
        arrivals.removeAll { now - $0.at > arrivalWait }
        guard let messageId = messageId, let index = arrivals.firstIndex(where: { $0.messageId == messageId }),
              let plate = cell.bubble?.reactionsView.plate(of: arrivals[index].emoji) else {
            return
        }
        arrivals.remove(at: index)
        plate.layer.add(arrival(reduced: UIAccessibilityIsReduceMotionEnabled()), forKey: motionKey)
    }

    /// The motion of a chip that comes in: from 0.6 with a fade in the state time on the out curve; with Reduce Motion
    /// the fade alone, of at most 120 ms.
    @objc(arrivalReduced:)
    static func arrival(reduced: Bool) -> CAAnimation {
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0
        fade.toValue = 1
        let motion: CAAnimation
        if reduced {
            motion = fade
        }
        else {
            let scale = CABasicAnimation(keyPath: "transform.scale")
            scale.fromValue = arrivalScale
            scale.toValue = 1
            let group = CAAnimationGroup()
            group.animations = [fade, scale]
            motion = group
        }
        motion.duration = reduced ? KQMotion.tap : KQMotion.state
        motion.timingFunction = timing(KQMotion.easeOut)
        motion.fillMode = kCAFillModeBackwards
        return motion
    }

    /// The motion of a chip that goes: a fade in the tap time, with Reduce Motion too, which leaves it transparent until
    /// the row is drawn again without it.
    @objc(departure)
    static func departure() -> CAAnimation {
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 1
        fade.toValue = 0
        fade.duration = KQMotion.tap
        fade.timingFunction = timing(KQMotion.easeOut)
        fade.fillMode = kCAFillModeForwards
        fade.isRemovedOnCompletion = false
        return fade
    }

    private static func timing(_ curve: UICubicTimingParameters) -> CAMediaTimingFunction {
        return CAMediaTimingFunction(controlPoints: Float(curve.controlPoint1.x), Float(curve.controlPoint1.y),
                                     Float(curve.controlPoint2.x), Float(curve.controlPoint2.y))
    }
}
