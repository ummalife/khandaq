// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (owner, 01.12.2026, bubbles): how a message that comes in takes its place: theirs rises 8 and fades in; ours comes
/// out of the field, from lower by its own height and the gap to the field (64 at most), and the log moves up with it. With
/// Reduce Motion a message only fades, within 120 ms, and nothing else moves.
struct AirArrivalMotion: Equatable {
    /// How far under its place it starts.
    let offset: CGFloat
    let duration: TimeInterval
    let movesLog: Bool

    /// The furthest ours starts from under its place.
    static let deepest: CGFloat = KQSpace.x64

    /// `height` is that of the row, its gap to the next one with it, and `gap` is from the row to the field.
    init(fromField: Bool, height: CGFloat, gap: CGFloat, reduceMotion: Bool) {
        if reduceMotion {
            offset = 0
            duration = min(KQMotion.state, KQMotion.tap)
            movesLog = false
        }
        else if fromField {
            offset = min(AirArrivalMotion.deepest, max(0, height) + max(0, gap))
            duration = KQMotion.layout
            movesLog = true
        }
        else {
            offset = KQSpace.x8
            duration = KQMotion.state
            movesLog = false
        }
    }
}

/// The messages that come into a log while its end is in view (AirArrivalMotion), and the rows that move up for ours. The
/// motion is added over the rows as they stand, so a row that is laid out, measured or reused under way keeps its place,
/// and one drawn again under way (a file tells how it goes at once) goes on from where it was.
final class AirArrivals {
    private struct Arrival {
        let fromField: Bool
        let delay: TimeInterval
        /// When its row first showed.
        var began: CFTimeInterval?
        var motion: AirArrivalMotion?
        var movedLog = false
    }

    private static let riseKey = "air.arrival.rise"
    private static let fadeKey = "air.arrival.fade"
    private static let shiftKey = "air.arrival.shift"

    private var arriving: [String: Arrival] = [:]
    private var shift: (began: CFTimeInterval, distance: CGFloat)?

    /// The row of the message `id` comes in when it next shows; forgotten after a moment, so a row scrolled to later does
    /// not. `fromField`: the person has just sent it; a message that leaves the tray rises as one of theirs does.
    func add(id: String, fromField: Bool, delay: TimeInterval = 0) {
        arriving[id] = Arrival(fromField: fromField, delay: delay, began: nil, motion: nil, movedLog: false)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1 + delay) { [weak self] in
            self?.arriving.removeValue(forKey: id)
        }
    }

    /// Whether the row of the message `id` comes in when it next shows (add(id:fromField:delay:)), until it is
    /// forgotten.
    func comes(_ id: String) -> Bool {
        return arriving[id] != nil
    }

    /// The row of the message `id` is about to show in `tableView`.
    func show(_ cell: UITableViewCell, in tableView: UITableView, flipped: Bool, id: @autoclosure () -> String?) {
        let layer = cell.contentView.layer
        [AirArrivals.riseKey, AirArrivals.fadeKey, AirArrivals.shiftKey].forEach { layer.removeAnimation(forKey: $0) }
        let now = CACurrentMediaTime()
        let message = arriving.isEmpty ? nil : id()
        let known = message.flatMap { arriving[$0] }
        // The rows over a message of ours that has just come out of the field go on moving up.
        if let shift = shift, now < shift.began + KQMotion.layout, known?.movedLog != true {
            AirArrivals.move(layer, from: shift.distance, at: shift.began, duration: KQMotion.layout, key: AirArrivals.shiftKey)
        }
        guard let shown = message, var arrival = known else {
            return
        }
        let motion = arrival.motion ?? AirArrivalMotion(fromField: arrival.fromField,
                                                        height: cell.bounds.height,
                                                        gap: flipped ? tableView.adjustedContentInset.top : tableView.adjustedContentInset.bottom,
                                                        reduceMotion: UIAccessibilityIsReduceMotionEnabled())
        let began = arrival.began ?? now
        arrival.motion = motion
        arrival.began = began
        arriving[shown] = arrival
        let start = began + (motion.offset > 0 ? arrival.delay : 0)
        guard now < start + motion.duration else {
            return
        }
        if motion.offset > 0 {
            AirArrivals.move(layer, from: motion.offset, at: start, duration: motion.duration, key: AirArrivals.riseKey)
        }
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0
        fade.toValue = 1
        AirArrivals.add(fade, to: layer, at: start, duration: motion.duration, key: AirArrivals.fadeKey)
    }

    /// The log has taken its new rows: those over a message of ours that has just come out of the field move up with it.
    /// `id` gives the message of a row; the newest row is the first of a flipped log, the last of any other.
    func moveLog(_ tableView: UITableView, flipped: Bool, id: (Int) -> String?) {
        guard arriving.contains(where: { $0.value.fromField && !$0.value.movedLog }), tableView.window != nil else {
            return
        }
        tableView.layoutIfNeeded()
        let count = tableView.numberOfRows(inSection: 0)
        var distance: CGFloat = 0
        var fresh = 0
        while fresh < count {
            let row = flipped ? fresh : count - 1 - fresh
            guard let fresher = id(row), var arrival = arriving[fresher], arrival.motion?.movesLog == true, !arrival.movedLog else {
                break
            }
            arrival.movedLog = true
            arriving[fresher] = arrival
            distance += tableView.rectForRow(at: IndexPath(row: row, section: 0)).height
            fresh += 1
        }
        guard distance > 0 else {
            return
        }
        let now = CACurrentMediaTime()
        shift = (now, distance)
        for path in tableView.indexPathsForVisibleRows ?? [] where (flipped ? path.row : count - 1 - path.row) >= fresh {
            if let layer = tableView.cellForRow(at: path)?.contentView.layer {
                AirArrivals.move(layer, from: distance, at: now, duration: KQMotion.layout, key: AirArrivals.shiftKey)
            }
        }
    }

    private static func move(_ layer: CALayer, from distance: CGFloat, at start: CFTimeInterval, duration: TimeInterval, key: String) {
        let move = CABasicAnimation(keyPath: "position.y")
        move.isAdditive = true
        move.fromValue = distance
        move.toValue = 0
        add(move, to: layer, at: start, duration: duration, key: key)
    }

    private static func add(_ animation: CABasicAnimation, to layer: CALayer, at start: CFTimeInterval, duration: TimeInterval, key: String) {
        let first = KQMotion.easeOut.controlPoint1
        let second = KQMotion.easeOut.controlPoint2
        animation.duration = duration
        animation.beginTime = layer.convertTime(start, from: nil)
        animation.fillMode = kCAFillModeBackwards
        animation.timingFunction = CAMediaTimingFunction(controlPoints: Float(first.x), Float(first.y), Float(second.x), Float(second.y))
        layer.add(animation, forKey: key)
    }
}
