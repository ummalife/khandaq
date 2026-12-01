// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (inbox #92): the numbers of the swipe that closes the media gallery, as in Telegram, kept apart from UIKit
/// so that they can be tested. The photo or the video follows a finger dragged up or down and the black behind it
/// fades; let go past a share of the height, or thrown fast the way it was dragged, it leaves that way and the gallery
/// closes; short of that it goes back. The same numbers as Android's MediaSwipeDismissLayout.
enum MediaDismissSwipe {
    /// What a release does.
    enum Release: Equatable {
        /// The page leaves through the bottom of the screen and the gallery closes.
        case closeDown
        /// The page leaves through the top of the screen and the gallery closes.
        case closeUp
        /// The page goes back to its place.
        case settle
    }

    /// The share of the gallery's height a page has to be dragged, up or down, for a release to close the gallery.
    static let distanceShare: CGFloat = 0.18
    /// How fast (points a second) a throw the way the page was dragged closes the gallery short of that distance.
    static let flickVelocity: CGFloat = 800
    /// The share of the height over which the black behind the page fades as the page moves away.
    static let fadeShare: CGFloat = 0.5
    /// How far the black fades: from opaque to 1 - fadeDepth.
    static let fadeDepth: CGFloat = 0.85
    /// A photo counts as at its smallest within this much of its minimum zoom: zoomed in, a drag moves the photo.
    static let zoomTolerance: CGFloat = 0.01
    /// The height of the bottom of a video's player where its time bar is (the system player's controls sit there):
    /// no swipe starts on it, so scrubbing never closes the gallery.
    static let playerControlsHeight: CGFloat = 96
    /// The spring a page goes back with: the `spring` of the motion brief (response 0.35 s, damping 0.86, for the
    /// gestures of the phones), which tokens.json does not carry yet.
    static let springResponse: CGFloat = 0.35
    static let springDamping: CGFloat = 0.86
    /// How fast, at most, a page goes back for each point it has to travel: a finger let go a few points from the
    /// place would throw the spring past all measure.
    static let maxRelativeVelocity: CGFloat = 10

    /// Whether a drag may start the swipe: clearly more up or down than across (a sideways drag turns the page), on a
    /// photo at its smallest. `velocity` decides; a drag that reports none is judged by how it moved.
    static func begins(velocity: CGPoint, translation: CGPoint, zoomScale: CGFloat, minimumZoomScale: CGFloat) -> Bool {
        let movement = velocity == .zero ? translation : velocity
        guard abs(movement.y) > abs(movement.x) else {
            return false
        }
        return zoomScale <= minimumZoomScale + zoomTolerance
    }

    /// Whether `point` is on the controls at the bottom of a video's player, whose frame is `playerFrame` (both in the
    /// gallery's view).
    static func isOnPlayerControls(_ point: CGPoint, playerFrame: CGRect) -> Bool {
        guard playerFrame.contains(point) else {
            return false
        }
        return point.y >= playerFrame.maxY - playerControlsHeight
    }

    /// What a release `offset` points from the place (down is positive), moving at `velocity` points a second, does
    /// in a gallery `height` points tall.
    static func release(offset: CGFloat, velocity: CGFloat, height: CGFloat) -> Release {
        guard height > 0, offset != 0 else {
            return .settle
        }
        let isFar = abs(offset) >= height * distanceShare
        let isThrown = abs(velocity) >= flickVelocity && (velocity > 0) == (offset > 0)
        guard isFar || isThrown else {
            return .settle
        }
        return offset > 0 ? .closeDown : .closeUp
    }

    /// How opaque the black behind a page `offset` points from its place is.
    static func backdropAlpha(offset: CGFloat, height: CGFloat) -> CGFloat {
        guard height > 0 else {
            return 1
        }
        return 1 - fadeDepth * min(1, abs(offset) / (height * fadeShare))
    }

    /// How long a page let go `offset` points from its place at `velocity` takes to leave the screen: at the speed of
    /// the finger, within the motion tokens (`tap` for the fastest throw, `state` for a slow release).
    static func flightDuration(offset: CGFloat, velocity: CGFloat, height: CGFloat) -> TimeInterval {
        let remaining = max(0, height - abs(offset))
        let speed = abs(velocity)
        guard speed > 0 else {
            return KQMotion.state
        }
        return min(KQMotion.state, max(KQMotion.tap, TimeInterval(remaining / speed)))
    }

    /// The speed a page let go `offset` points from its place at `velocity` starts back with, as a share of the way
    /// back a second (what UISpringTimingParameters takes).
    static func relativeVelocity(offset: CGFloat, velocity: CGFloat) -> CGFloat {
        guard abs(offset) >= 1 else {
            return 0
        }
        return max(-maxRelativeVelocity, min(maxRelativeVelocity, velocity / -offset))
    }

    /// The spring of the motion brief, as the stiffness and the damping of a unit mass.
    static func springTiming(offset: CGFloat, velocity: CGFloat) -> UISpringTimingParameters {
        let stiffness = pow(2 * CGFloat.pi / springResponse, 2)
        let damping = 4 * CGFloat.pi * springDamping / springResponse
        return UISpringTimingParameters(mass: 1, stiffness: stiffness, damping: damping,
                                        initialVelocity: CGVector(dx: 0, dy: relativeVelocity(offset: offset, velocity: velocity)))
    }
}
