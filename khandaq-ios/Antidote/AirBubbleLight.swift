// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// What a lit bubble looks like: what is laid over its fill or its picture, in which corners.
enum AirBubbleLightShape: Equatable {
    /// The selected fill in the bubble's shape.
    case fill
    /// The scrim over a bubble that is all picture.
    case picture
    /// The selected fill under a large emoji, at the radius of a bubble.
    case emoji
}

/// KHANDAQ (owner, 01.12.2026, bubbles): the light on a bubble: while its menu is open, while it is chosen in Select, and
/// for a moment when a tapped quote, a pinned message or a search brings it up. It is the selected fill in the bubble's own
/// shape over the fill at rest (AirBubbleLightShape), never a layer over the row. Its layer is made on first use and hidden
/// while the light is off, so the bubbles of a log that scrolls carry nothing of it.
final class AirBubbleLight {
    /// How long the light of a message brought up takes, in and out.
    static let duration: TimeInterval = 1.2

    private unowned let bubble: BubbleView
    private(set) var view: AirBubbleFillView?
    /// KHANDAQ (redesign v2, docs/MEDIA-BOX.md section 4): the corners of a picture in a lit bubble, in the light's colour
    /// over those the bubble paints in its fill's (BubbleView.pictureCorners), in step with the light.
    private(set) var pictureCorners: AirBubbleCoverView?

    /// The light and the corners of its picture, which go on and off together.
    private var shown: [UIView] {
        return [view, pictureCorners].compactMap { $0 }
    }

    private func setAlpha(_ alpha: CGFloat) {
        shown.forEach { $0.alpha = alpha }
    }

    private func setHidden(_ hidden: Bool) {
        shown.forEach { $0.isHidden = hidden }
    }

    private func stopAnimations() {
        shown.forEach { $0.layer.removeAllAnimations() }
    }
    private var isChosen = false
    private var menuIsOpen = false
    /// The light of a message brought up, under way; each has a number of its own, so the end of one does not end the next.
    private var glow: Int?
    private var glowCount = 0

    init(bubble: BubbleView) {
        self.bubble = bubble
    }

    /// The light stays on: the bubble is chosen, or its menu is open.
    private var stays: Bool {
        return isChosen || menuIsOpen
    }

    var isOn: Bool {
        return stays || glow != nil
    }

    func showChosen(_ chosen: Bool, animated: Bool) {
        guard chosen != isChosen else {
            return
        }
        isChosen = chosen
        turn(animated: animated)
    }

    func showMenu(_ open: Bool, animated: Bool) {
        guard open != menuIsOpen else {
            return
        }
        menuIsOpen = open
        turn(animated: animated)
    }

    /// Lights the bubble for a moment, in and out; with Reduce Motion, or without animations, the light stands still for
    /// that while. One that stays lit anyway is left as it is.
    func glowOnce() {
        guard !stays else {
            return
        }
        glowCount += 1
        let number = glowCount
        glow = number
        _ = ready()
        stopAnimations()
        setHidden(false)
        guard !UIAccessibilityIsReduceMotionEnabled(), UIView.areAnimationsEnabled else {
            setAlpha(1)
            DispatchQueue.main.asyncAfter(deadline: .now() + AirBubbleLight.duration) { [weak self] in
                self?.endGlow(number)
            }
            return
        }
        setAlpha(0)
        UIView.animateKeyframes(withDuration: AirBubbleLight.duration, delay: 0,
                                options: [.calculationModeLinear, .allowUserInteraction],
                                animations: {
            UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 1.0 / 3.0) {
                self.setAlpha(1)
            }
            UIView.addKeyframe(withRelativeStartTime: 1.0 / 3.0, relativeDuration: 1.0 / 3.0) {
                self.setAlpha(1)
            }
            UIView.addKeyframe(withRelativeStartTime: 2.0 / 3.0, relativeDuration: 1.0 / 3.0) {
                self.setAlpha(0)
            }
        }, completion: { [weak self] _ in
            self?.endGlow(number)
        })
    }

    /// Ends the light of a message brought up at once.
    func endGlow() {
        if let number = glow {
            stopAnimations()
            endGlow(number)
        }
    }

    /// The row shows another message.
    func reset() {
        isChosen = false
        menuIsOpen = false
        glow = nil
        stopAnimations()
        setAlpha(0)
        setHidden(true)
    }

    /// Runs `draw` with the light on or off, whatever it is now, for a picture of the bubble.
    func drawn<Result>(lit: Bool, _ draw: () -> Result) -> Result {
        let view = ready()
        let was = (alpha: view.alpha, hidden: view.isHidden)
        setAlpha(lit ? 1 : 0)
        setHidden(!lit)
        defer {
            setAlpha(was.alpha)
            setHidden(was.hidden)
        }
        return draw()
    }

    /// Puts the light in the bubble as it is now.
    func place() {
        guard let view = view else {
            return
        }
        let shape = bubble.lightShape
        view.frame = bubble.bounds
        switch shape {
            case .fill:
                view.show(bubble.fill.selectedGround, corners: bubble.corners)
            case .picture:
                view.show(KQColor.scrim, corners: bubble.corners)
            case .emoji:
                view.show(bubble.fill.selectedGround, corners: AirBubbleCorners(all: min(KQRadius.bubble, bubble.bounds.height / 2)))
        }
        // Over the picture and the corners the bubble paints on it, under the bubble's own corners; or right over the fill.
        let cover = bubble.pictureCorners.flatMap { $0.isHidden ? nil : $0 }
        let under: UIView = shape == .picture ? cover ?? bubble.pictureView ?? bubble.fillView : bubble.fillView
        let views = bubble.subviews
        if let below = views.index(of: under), below + 1 >= views.count || views[below + 1] !== view {
            bubble.insertSubview(view, aboveSubview: under)
        }
        // A picture under the lit fill: its corners in the light's colour over those in the fill's.
        guard shape == .fill, let painted = cover, bubble.pictureView != nil else {
            pictureCorners?.removeFromSuperview()
            pictureCorners = nil
            return
        }
        let corners = pictureCorners ?? AirBubbleCoverView()
        if pictureCorners == nil {
            corners.alpha = view.alpha
            corners.isHidden = view.isHidden
            pictureCorners = corners
        }
        corners.frame = painted.frame
        corners.show(bubble.fill.selectedGround, corners: painted.corners)
        let now = bubble.subviews
        if let below = now.index(of: painted), below + 1 >= now.count || now[below + 1] !== corners {
            bubble.insertSubview(corners, aboveSubview: painted)
        }
    }

    private func ready() -> AirBubbleFillView {
        let shown: AirBubbleFillView
        if let known = view {
            shown = known
        }
        else {
            shown = AirBubbleFillView()
            shown.alpha = 0
            shown.isHidden = true
            bubble.insertSubview(shown, aboveSubview: bubble.fillView)
            view = shown
        }
        UIView.performWithoutAnimation {
            place()
        }
        return shown
    }

    private func turn(animated: Bool) {
        let on = stays
        guard on || view != nil else {
            return
        }
        _ = ready()
        glow = nil
        setHidden(false)
        guard animated, UIView.areAnimationsEnabled, bubble.window != nil else {
            stopAnimations()
            setAlpha(on ? 1 : 0)
            setHidden(!on)
            return
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap), delay: 0,
                       options: [.curveEaseOut, .beginFromCurrentState, .allowUserInteraction],
                       animations: {
            self.setAlpha(on ? 1 : 0)
        }, completion: { [weak self] _ in
            self?.hideIfOff()
        })
    }

    private func endGlow(_ number: Int) {
        guard glow == number else {
            return
        }
        glow = nil
        if !stays {
            setAlpha(0)
        }
        hideIfOff()
    }

    private func hideIfOff() {
        if !isOn {
            setHidden(true)
        }
    }
}

// MARK: - The message brought up

extension AirBubbleLight {
    /// Lights the message of `row` for a moment; a row without a bubble has no light.
    static func glow(on row: UITableViewCell) {
        (row as? ChatMovableDateCell)?.bubble?.light.glowOnce()
    }

    static func endGlow(on row: UITableViewCell) {
        (row as? ChatMovableDateCell)?.bubble?.light.endGlow()
    }

    static func glows(on row: UITableViewCell) -> Bool {
        return (row as? ChatMovableDateCell)?.bubble?.light.glow != nil
    }
}

// MARK: - The copy a menu lifts

/// KHANDAQ (owner, 01.12.2026, bubbles): the bubble as its menu lifts it over the dimmed log: a picture of it cut by its
/// own path (what lies under it there is not the log, so no corners of the log's colour cut a picture in it), with the
/// light it takes in the tap time. The beginning of a message taller than `maxHeight`.
final class AirLiftedBubbleView: UIView {
    /// What the end of a message cut short fades into; nil for a picture, which is cut without a fade.
    let fadeColor: UIColor?
    private let lit = UIImageView()

    init?(_ bubble: BubbleView, maxHeight: CGFloat) {
        bubble.layoutIfNeeded()
        let shown = CGRect(x: 0, y: 0, width: bubble.bounds.width, height: min(bubble.bounds.height, maxHeight))
        guard shown.width >= 1, shown.height >= 1 else {
            return nil
        }
        fadeColor = bubble.lightShape == .picture ? nil : bubble.fill.selectedGround
        super.init(frame: CGRect(origin: .zero, size: shown.size))
        isUserInteractionEnabled = false
        let rest = UIImageView(image: bubble.liftedImage(of: shown, lit: false))
        lit.image = bubble.liftedImage(of: shown, lit: true)
        for view in [rest, lit] {
            view.frame = bounds
            addSubview(view)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The bubble takes its light as the menu comes.
    func lightUp() {
        guard UIView.areAnimationsEnabled else {
            return
        }
        lit.alpha = 0
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap), delay: 0, options: [.curveEaseOut], animations: {
            self.lit.alpha = 1
        }, completion: nil)
    }
}

extension BubbleView {
    /// A picture of `shown` of the bubble, cut by its path and without the corners that stand for the log. A picture in it
    /// keeps the corners painted in its fill (MEDIA-BOX.md section 4): they are of the bubble.
    func liftedImage(of shown: CGRect, lit: Bool) -> UIImage {
        return light.drawn(lit: lit) {
            withoutPictureCover {
                ChatReactionPopup.drawing(of: self, rect: shown, clip: isLargeEmoji ? nil : corners.path(in: bounds))
            }
        }
    }
}
