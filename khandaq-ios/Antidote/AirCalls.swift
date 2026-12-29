// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import SnapKit
import UIKit

// Calls (redesign stage 3, E9): no crash and no silent refusal. Before a call the app checks the
// microphone, and the camera for a video call; a refusal is explained with the way to the settings.
// A call to someone who is offline says it will not get through and offers to wait for them. The call
// screens are dark in both themes: the person and the state of the link at the top, the 64 pt controls
// at the bottom, in the thumb zone. A call stands in the transcript as an entry like a text.

/// What the call screens and the transcript say about a call.
enum AirCallText {
    /// The length of a call: "0:42", "12:05", "1:02:09"; shown in tabular figures, in the digits of the app's language
    /// (UX-1, CNT-10).
    static func duration(_ seconds: TimeInterval) -> String {
        guard seconds.isFinite, seconds > 0 else {
            return AppDigits.local("0:00")
        }
        let total = Int(seconds.rounded(.down))
        let hours = total / 3600
        let minutes = (total % 3600) / 60
        let rest = total % 60
        if hours > 0 {
            return AppDigits.local(String(format: "%d:%02d:%02d", hours, minutes, rest))
        }
        return AppDigits.local(String(format: "%d:%02d", minutes, rest))
    }

    /// A call in the transcript: "Call, 4:12"; theirs that nobody answered is missed, ours had no answer.
    static func entry(answered: Bool, duration: TimeInterval, incoming: Bool) -> String {
        if answered {
            return String(localized: "air_call_entry_format", self.duration(duration))
        }
        return String(localized: incoming ? "air_call_missed" : "air_call_no_answer")
    }

    /// "Yusuf is offline: the call will not get through".
    static func offlineTitle(name: String) -> String {
        return String(localized: "air_call_offline_title_format", NameDisplay.isolate(name))
    }

    /// What waiting does: with a push token their phone gets a signal without text first.
    static func offlineDetail(hasPush: Bool) -> String {
        return String(localized: hasPush ? "air_call_offline_push" : "air_call_offline_wait")
    }

    static func waiting(name: String) -> String {
        return String(localized: "air_call_waiting_format", NameDisplay.isolate(name))
    }

    static func waitingDetail(hasPush: Bool) -> String {
        return String(localized: hasPush ? "air_call_waiting_push" : "air_call_waiting_no_push")
    }

    /// The line under the state on the call screen.
    static func line(_ link: AirLinkState) -> String {
        switch link {
            case .direct:
                return String(localized: "air_call_line_direct")
            case .relay:
                return String(localized: "air_call_line_relay")
            case .none:
                return String(localized: "air_call_line_none")
        }
    }
}

// MARK: - Stage

/// KHANDAQ (calls stage, 26.11): the geometry of a video call as plain values, by the rules Android and
/// the desktop follow too (calls stage SPEC, R1 to R6): how a video takes its place without being
/// stretched, the size and the corner of your own picture, where it lands when let go, and which video
/// is the big one. AirCallTests checks it with exact numbers.
enum AirCallStage {
    /// How a frame takes a place: covering it with a centred crop, or whole inside it with bars.
    enum ScaleMode {
        case fill
        case fit
    }

    /// A corner of the stage as it is on the screen; your picture starts bottom trailing.
    enum Corner {
        case topLeft
        case topRight
        case bottomLeft
        case bottomRight

        static let all: [Corner] = [.topLeft, .topRight, .bottomLeft, .bottomRight]

        var isTop: Bool {
            return self == .topLeft || self == .topRight
        }

        var isLeft: Bool {
            return self == .topLeft || self == .bottomLeft
        }

        /// Bottom right, or bottom left in a right-to-left language.
        static func bottomTrailing(rightToLeft: Bool) -> Corner {
            return rightToLeft ? .bottomLeft : .bottomRight
        }
    }

    /// The two videos of a call: the other person's and your own camera.
    enum Video {
        case remote
        case own
    }

    /// R3: the short side of your picture is this share of the stage's short side, within the limits.
    static let ownShortSideShare: CGFloat = 0.26
    static let ownShortSideMin: CGFloat = 88
    static let ownShortSideMax: CGFloat = 168
    /// R2: the shape of your picture until the camera says its own: 3:4, upright.
    static let unknownOwnFrame = CGSize(width: 3, height: 4)
    /// R5: the gap around your picture, from the safe edges, the head and the row of controls.
    static let gap = KQSpace.x16
    /// R6: a release carries your picture on at the speed it was let go with for this long, in seconds.
    static let releaseProjection: CGFloat = 0.15
    /// R7: the row of controls is four columns of 96 at most, in the middle of a wider stage.
    static let rowMaxWidth: CGFloat = 4 * 96
    /// C07 (the kit's large text): two rows of controls stand this far apart.
    static let controlsRowGap = KQSpace.x10
    /// Two to a line, the words of the first control keep this far from the circle of the second: twice the 6 from
    /// their own circle, so they read as its words.
    static let controlsColumnGap = KQSpace.x12

    /// C07 (the kit's large text, controlsInTwoRows on Android): the controls of a call stand two to a row, each circle
    /// at the tap size with its words beside it, when the widest words of the controls, at the smallest share R7 lets
    /// them take, still do not fit the column each has in one row. A ringing call keeps its row of three, whose
    /// circles stay large to answer.
    static func controlsInTwoRows(ringing: Bool, widestWords: CGFloat, minShare: CGFloat, columnRoom: CGFloat) -> Bool {
        return !ringing && widestWords > 0 && columnRoom > 0 && widestWords * minShare > columnRoom
    }
    /// R9, KHANDAQ (redesign v2, C07): the person's tile on a call without video takes this share of the stage's
    /// width, up to the most (the kit's .km-portrait: ratio.call-portrait, size.call-portrait); with large text a
    /// smaller share and most, so the words keep their room. Its corners are a share of its side
    /// (ratio.call-portrait-corner), and its letters (AirCallStage on Android: the same numbers).
    static let avatarWidthShare = KQRatio.callPortrait
    static let avatarMax = KQSize.callPortrait
    static let avatarLargeTextShare: CGFloat = 0.36
    static let avatarLargeTextMax: CGFloat = 138
    static let avatarCornerShare = KQRatio.callPortraitCorner
    static let avatarInitialsShare: CGFloat = 0.36

    /// R9: the side of the person's tile on a stage `stageWidth` wide. Short of height it gives way below this
    /// (CallBaseController), so the name and the state are never cut off for it.
    static func avatarSide(stageWidth: CGFloat, largeText: Bool) -> CGFloat {
        let share = largeText ? avatarLargeTextShare : avatarWidthShare
        let most = largeText ? avatarLargeTextMax : avatarMax
        return max(0, min(most, (stageWidth * share).rounded()))
    }

    /// Portrait is taller than wide; a square counts as landscape.
    static func isPortrait(_ size: CGSize) -> Bool {
        return size.height > size.width
    }

    /// R1: a frame fills the stage while both are portrait or both landscape, and fits it otherwise.
    static func scaleMode(frame: CGSize, stage: CGSize) -> ScaleMode {
        return isPortrait(frame) == isPortrait(stage) ? .fill : .fit
    }

    /// The rect a frame takes in `bounds`, centred and in the frame's own shape: covering the bounds
    /// (fill) or inside them (fit). A frame of no size takes the bounds.
    static func contentRect(frame: CGSize, in bounds: CGRect, mode: ScaleMode) -> CGRect {
        guard frame.width > 0, frame.height > 0, bounds.width > 0, bounds.height > 0 else {
            return bounds
        }
        let scaleX = bounds.width / frame.width
        let scaleY = bounds.height / frame.height
        let scale = mode == .fill ? max(scaleX, scaleY) : min(scaleX, scaleY)
        let width = frame.width * scale
        let height = frame.height * scale
        return CGRect(x: bounds.midX - width / 2, y: bounds.midY - height / 2, width: width, height: height)
    }

    /// R2: a camera frame as its preview shows it. Turned a quarter (90 or 270 degrees) it stands
    /// upright: 1280x720 becomes 720x1280.
    static func shownFrame(_ frame: CGSize, rotationAngle: CGFloat) -> CGSize {
        let quarters = Int((rotationAngle / 90).rounded())
        return quarters % 2 == 0 ? frame : CGSize(width: frame.height, height: frame.width)
    }

    /// R2, R3: the size of your picture. Its short side comes from the stage's short side, its long side
    /// from the shape of the frame (3:4 upright while unknown).
    static func ownSize(frame: CGSize?, stage: CGSize) -> CGSize {
        var shape = unknownOwnFrame
        if let frame = frame, frame.width > 0, frame.height > 0 {
            shape = frame
        }
        let share = (ownShortSideShare * min(stage.width, stage.height)).rounded()
        let short = min(max(share, ownShortSideMin), ownShortSideMax)
        let long = (short * max(shape.width, shape.height) / min(shape.width, shape.height)).rounded()
        return isPortrait(shape) ? CGSize(width: short, height: long) : CGSize(width: long, height: short)
    }

    /// R5, C07: your picture scaled down with its shape kept until it fits `room` (a small video card); never
    /// scaled up (fitInside on Android).
    static func fitInside(_ size: CGSize, room: CGSize) -> CGSize {
        guard size.width > 0, size.height > 0, room.width > 0, room.height > 0 else {
            return size
        }
        let factor = min(room.width / size.width, room.height / size.height)
        guard factor < 1 else {
            return size
        }
        // The small epsilon keeps a side that lands exactly on the limit from flooring a point short.
        return CGSize(width: (size.width * factor + 1e-4).rounded(.down), height: (size.height * factor + 1e-4).rounded(.down))
    }

    /// R5: where your picture may stand: the stage within its safe edges (the notch, the status bar,
    /// the home indicator), 16 in from them.
    static func ownArea(stage: CGRect, safeInsets: UIEdgeInsets) -> CGRect {
        return CGRect(x: stage.minX + safeInsets.left + gap,
                      y: stage.minY + safeInsets.top + gap,
                      width: stage.width - safeInsets.left - safeInsets.right - 2 * gap,
                      height: stage.height - safeInsets.top - safeInsets.bottom - 2 * gap)
    }

    /// R5: your picture in a corner of the area, 16 clear of what it would cross on the stage. Crossing
    /// the head sends a top corner down below it; crossing the row of controls sends a bottom corner up
    /// above it. With no room left it stays inside the area all the same.
    static func ownRect(size: CGSize, corner: Corner, area: CGRect, obstacles: [CGRect]) -> CGRect {
        var rect = CGRect(x: corner.isLeft ? area.minX : area.maxX - size.width,
                          y: corner.isTop ? area.minY : area.maxY - size.height,
                          width: size.width,
                          height: size.height)
        let clearances = obstacles.filter { !$0.isEmpty }.map { $0.insetBy(dx: -gap, dy: -gap) }
        if corner.isTop {
            for clearance in clearances.sorted(by: { $0.minY < $1.minY }) where rect.intersects(clearance) {
                rect.origin.y = clearance.maxY
            }
        }
        else {
            for clearance in clearances.sorted(by: { $0.maxY > $1.maxY }) where rect.intersects(clearance) {
                rect.origin.y = clearance.minY - size.height
            }
        }
        rect.origin.y = max(area.minY, min(rect.origin.y, area.maxY - size.height))
        return rect
    }

    /// R6: where a release carries a point, at the speed it was let go with.
    static func projected(_ point: CGPoint, velocity: CGPoint) -> CGPoint {
        return CGPoint(x: point.x + velocity.x * releaseProjection, y: point.y + velocity.y * releaseProjection)
    }

    /// R6: the corner your picture snaps to on release: the one whose place lies nearest to where the
    /// release carries its centre.
    static func snapCorner(center: CGPoint, velocity: CGPoint, size: CGSize, area: CGRect, obstacles: [CGRect]) -> Corner {
        let target = projected(center, velocity: velocity)
        func distance(_ corner: Corner) -> CGFloat {
            let rect = ownRect(size: size, corner: corner, area: area, obstacles: obstacles)
            return hypot(rect.midX - target.x, rect.midY - target.y)
        }
        var nearest = Corner.all[0]
        for corner in Corner.all.dropFirst() where distance(corner) < distance(nearest) {
            nearest = corner
        }
        return nearest
    }

    /// C07: the video card stands this far in from the sides of the screen and this far above the row.
    static let cardInset = KQSpace.x10
    static let cardGapAboveRow = KQSpace.x20

    /// C07 (the kit's .km-video, AirCallStage.videoCard on Android): with a picture on the stage the big picture is
    /// a card, the room between the top bar and the row (the zone, inside the safe edges) `inset` in from its sides;
    /// none with the person in the middle or where the zone leaves no room. The zone comes by its edges, so one
    /// upside down (the row above the bar) is no room rather than a rect turned the right way.
    static func videoCard(personInMiddle: Bool, zoneLeft: CGFloat, zoneTop: CGFloat, zoneRight: CGFloat, zoneBottom: CGFloat,
                          inset: CGFloat) -> CGRect? {
        guard !personInMiddle else {
            return nil
        }
        let left = zoneLeft + inset
        let right = zoneRight - inset
        guard right > left, zoneBottom > zoneTop else {
            return nil
        }
        return CGRect(x: left, y: zoneTop, width: right - left, height: zoneBottom - zoneTop)
    }

    /// R2, R6: which video takes the stage and which the box. Your picture stands in the box while it is
    /// sent; a tap swaps the two, which needs both.
    static func placement(remote: Bool, own: Bool, swapped: Bool) -> (stage: Video?, box: Video?) {
        switch (remote, own) {
            case (true, true):
                return swapped ? (.own, .remote) : (.remote, .own)
            case (true, false):
                return (.remote, nil)
            case (false, true):
                return (nil, .own)
            case (false, false):
                return (nil, nil)
        }
    }
}

/// KHANDAQ (task 23, 06.12.2026): your camera's preview on the call screen, which the screen turns as it stands itself.
/// The owner's iPhone showed the box on its side, upright on the screen, and after the app came back from the
/// background an upright box with the picture inside on its side: objcTox turned the preview by the phone's own
/// orientation (UIDevice), which a phone held on its side, lying flat or just back from the background reports while
/// the call screen stays upright, and the box read its shape from that turn. The screen turns the preview now, by the
/// orientation of the screen, and the box takes its shape from the same turn.
protocol AirCallCameraPreview: AnyObject {
    /// The camera's frames as it gives them, unturned: in the shape it switched them to (task 55, OCTCameraShape), else
    /// as its active format gives them; nil while no camera is attached.
    var sensorFrame: CGSize? { get }
    /// The turn the preview gives its frames now, clockwise in degrees; nil while it has no connection to a camera.
    var shownRotationAngle: CGFloat? { get }
    /// Turns the preview's frames by `angle` (clockwise, in degrees): by its connection where that takes it, else by the
    /// preview's own layer (task 33, AirCallCamera.turn).
    func turnPreview(to angle: CGFloat)
    /// Task 55: the unique ID of the camera the preview shows; nil while no camera is attached.
    var cameraID: String? { get }
    /// Task 55: the level of the preview's camera (AirCallPreviewLevel), `changed` told on the main queue each time its
    /// turn changes; nil before iOS 17 and while no camera is attached.
    func makeLevel(changed: @escaping () -> Void) -> AirCallPreviewLevel?
}

/// KHANDAQ (task 55, 28.12.2026): the turn that shows a camera's preview level with the horizon on the screen as it
/// stands, as the system gives it for that camera (AVCaptureDevice.RotationCoordinator, iOS 17 and later). The sensor
/// of the Center Stage front camera of the iPhone 17 line is mounted upright, where every front camera before it lay
/// on its side (Apple, WWDC26 session 341): its preview stands level at 0 on an upright screen, and the fixed 90 of
/// task 23 showed the picture a quarter turned, on its side, in a box of the wrong shape.
protocol AirCallPreviewLevel: AnyObject {
    /// The turn, clockwise in degrees, as videoRotationAngle takes it.
    var previewAngle: CGFloat { get }
}

/// Task 55: the level of a camera's preview by AVCaptureDevice.RotationCoordinator: its angle for a preview level with
/// the horizon, told on the main queue as it changes, until this is let go. Held by the call screen, not by the layer.
/// Task 55 (29.12.2026): a change of the shape of the camera's pictures is told too, so that the box takes it.
@available(iOS 17.0, *)
final class AirCallRotationLevel: AirCallPreviewLevel {
    private let coordinator: AVCaptureDevice.RotationCoordinator
    private var observation: NSKeyValueObservation?
    /// The size of the camera's pictures in the shape it switched them to (dynamicDimensions), followed from iOS 26.
    private var shapeObservation: NSKeyValueObservation?

    init(camera: AVCaptureDevice, previewLayer: CALayer, changed: @escaping () -> Void) {
        coordinator = AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: previewLayer)
        // The coordinator tells its changes on the main queue.
        observation = coordinator.observe(\.videoRotationAngleForHorizonLevelPreview, options: [.new]) { _, _ in
            changed()
        }
        // The front camera that stands upright switches its pictures to a tall shape as it is asked (OCTCameraShape),
        // and tells it on a queue of its own.
        if #available(iOS 26.0, *) {
            shapeObservation = camera.observe(\.dynamicDimensions, options: []) { _, _ in
                DispatchQueue.main.async {
                    changed()
                }
            }
        }
    }

    deinit {
        observation?.invalidate()
        shapeObservation?.invalidate()
    }

    var previewAngle: CGFloat {
        return coordinator.videoRotationAngleForHorizonLevelPreview
    }
}

/// KHANDAQ (task 33, 15.12.2026): what the call screen asks of the connection of a camera's preview, so that a test can
/// give one that refuses a turn, as AVCaptureConnection can on some iPhones on iOS 17 and later.
protocol AirCallPreviewConnection: AnyObject {
    /// The turn the connection gives the frames now, clockwise in degrees.
    var previewTurn: CGFloat { get }
    /// Whether the connection mirrors the frames, as it does the front camera's: the mirror stands inside the layer.
    var mirrorsPreview: Bool { get }
    /// Turns the frames by `angle` with videoRotationAngle of iOS 17 and later, where the connection takes that angle.
    func turnByAngle(_ angle: CGFloat) -> Bool
    /// Turns the frames by `angle` with videoOrientation of before iOS 17, where the connection still takes one.
    func turnByOrientation(_ angle: CGFloat) -> Bool
}

extension AVCaptureConnection: AirCallPreviewConnection {
    var previewTurn: CGFloat {
        if #available(iOS 17.0, *) {
            return videoRotationAngle
        }
        return AirCallCamera.rotationAngle(of: videoOrientation)
    }

    var mirrorsPreview: Bool {
        return isVideoMirrored
    }

    func turnByAngle(_ angle: CGFloat) -> Bool {
        if #available(iOS 17.0, *), isVideoRotationAngleSupported(angle) {
            videoRotationAngle = angle
            return true
        }
        return false
    }

    func turnByOrientation(_ angle: CGFloat) -> Bool {
        guard isVideoOrientationSupported else {
            return false
        }
        videoOrientation = AirCallCamera.videoOrientation(forRotationAngle: angle)
        return true
    }
}

extension CALayer {
    /// KHANDAQ (task 33): the turn the call screen gave this layer itself, clockwise in degrees (0 or a quarter's
    /// multiple), where its connection took none (AirCallCamera.turn); 0 when none.
    var airPreviewLayerTurn: CGFloat {
        get {
            return (value(forKey: AirCallCamera.layerTurnKey) as? NSNumber).map { CGFloat($0.doubleValue) } ?? 0
        }
        set {
            // At once: a preview layer is no view's own, and its turn would otherwise spin for a quarter of a second.
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            setValue(NSNumber(value: Double(newValue)), forKey: AirCallCamera.layerTurnKey)
            setAffineTransform(newValue == 0 ? .identity : CGAffineTransform(rotationAngle: newValue * .pi / 180))
            CATransaction.commit()
        }
    }
}

extension AVCaptureVideoPreviewLayer: AirCallCameraPreview {
    /// The camera the preview's session takes its pictures from.
    private var airShownCamera: AVCaptureDevice? {
        let devices = (session?.inputs ?? []).compactMap { ($0 as? AVCaptureDeviceInput)?.device }
        return devices.first(where: { $0.hasMediaType(.video) })
    }

    var sensorFrame: CGSize? {
        guard let camera = airShownCamera else {
            return nil
        }
        // Task 55 (29.12.2026): the size of the shape the camera switched its pictures to, from iOS 26.
        var switched: CMVideoDimensions?
        if #available(iOS 26.0, *) {
            switched = camera.dynamicDimensions
        }
        let format = camera.activeFormat.formatDescription
        return AirCallCamera.pictureSize(format: CMVideoFormatDescriptionGetDimensions(format), switched: switched)
    }

    var shownRotationAngle: CGFloat? {
        guard let connection = connection else {
            return nil
        }
        return AirCallCamera.shownAngle(connection, layer: self)
    }

    func turnPreview(to angle: CGFloat) {
        guard let connection = connection else {
            return
        }
        AirCallCamera.turn(connection, layer: self, to: angle)
    }

    var cameraID: String? {
        return airShownCamera?.uniqueID
    }

    func makeLevel(changed: @escaping () -> Void) -> AirCallPreviewLevel? {
        guard #available(iOS 17.0, *), let camera = airShownCamera else {
            return nil
        }
        return AirCallRotationLevel(camera: camera, previewLayer: self, changed: changed)
    }
}

/// KHANDAQ (calls stage, 26.11): the size of the frame a layer of a call shows (R2): your camera's
/// format turned as its preview turns it, or the image a layer holds. Nil while nothing says.
enum AirCallCamera {
    /// The shape of a camera's frames while it has not said its own: Standard, 640x480 (CALL-05).
    static let unknownSensorFrame = CGSize(width: 4, height: 3)

    /// Task 55 (29.12.2026): the size of a camera's pictures, unturned: the size of the shape it switched them to
    /// (`switched`, dynamicDimensions of iOS 26, {0, 0} for a format that switches none), else its format's; nil for
    /// no size. The front camera that stands upright gives pictures taller than wide in its square format once it
    /// switched them (OCTCameraShape).
    static func pictureSize(format: CMVideoDimensions, switched: CMVideoDimensions?) -> CGSize? {
        if let switched = switched, switched.width > 0, switched.height > 0 {
            return CGSize(width: CGFloat(switched.width), height: CGFloat(switched.height))
        }
        guard format.width > 0, format.height > 0 else {
            return nil
        }
        return CGSize(width: CGFloat(format.width), height: CGFloat(format.height))
    }

    /// Task 23: the turn your preview takes on a screen standing in `orientation`, clockwise in degrees, by the
    /// mapping of AVCaptureConnection (landscape right, the home button on the right, is the camera's own 0). It
    /// follows the screen, never the phone: a preview turned by the phone stands on its side on an upright screen.
    static func previewRotationAngle(for orientation: UIInterfaceOrientation) -> CGFloat {
        switch orientation {
            case .landscapeRight:
                return 0
            case .landscapeLeft:
                return 180
            case .portraitUpsideDown:
                return 270
            default:
                return 90
        }
    }

    /// Task 23: how the call screen stands: as its window's scene says; a window without a scene (a test's) by the
    /// shape of the stage, upright unless it is wider than tall.
    static func interfaceOrientation(scene: UIInterfaceOrientation?, stage: CGSize) -> UIInterfaceOrientation {
        if let scene = scene, scene != .unknown {
            return scene
        }
        return stage.width > stage.height ? .landscapeRight : .portrait
    }

    /// R2 and task 23: the shape of what a layer of your camera shows. A preview the screen turns shows its sensor's
    /// frame turned by the turn it has, or by `angle`, the turn it is about to get, while it has no connection yet;
    /// any other layer the image it holds.
    static func shownFrame(of layer: CALayer, angle: CGFloat) -> CGSize? {
        if let preview = layer as? AirCallCameraPreview {
            let turn = preview.shownRotationAngle ?? angle
            return AirCallStage.shownFrame(preview.sensorFrame ?? unknownSensorFrame, rotationAngle: turn)
        }
        guard let contents = layer.contents, CFGetTypeID(contents as CFTypeRef) == CGImage.typeID else {
            return nil
        }
        let image = contents as! CGImage
        guard image.width > 0, image.height > 0 else {
            return nil
        }
        return CGSize(width: image.width, height: image.height)
    }

    /// Task 33: the key under which a layer keeps the turn the call screen gave it itself (airPreviewLayerTurn).
    static let layerTurnKey = "khandaq.previewLayerTurn"

    /// Task 33 (15.12.2026): turns a camera's preview by `angle`, clockwise in degrees: by its connection with
    /// videoRotationAngle where it takes the angle (iOS 17 and later), else with the videoOrientation of before iOS 17
    /// where it still takes one, else by turning the layer itself by what the connection's own turn lacks. The owner's
    /// iPhone (iOS 26, 1.4.41) showed his own picture turned on the call screen, and task 23 turned the preview only
    /// where the connection took the angle, doing nothing otherwise. A way counts only once the connection says it
    /// turns the frames so (iOS 17 may keep its angle under the old orientation). The connection mirrors a picture (the
    /// front camera's) inside the layer and the layer turns outside it, so for a mirrored picture the layer turns the
    /// other way: on the screen's coordinates (y down) the front camera's picture is to go (x, y) -> (y, x), a quarter
    /// clockwise and then the mirror; the mirror and then a quarter of the layer clockwise give (-y, -x), the picture
    /// upside down, and a quarter counterclockwise gives (y, x).
    static func turn(_ connection: AirCallPreviewConnection, layer: CALayer, to angle: CGFloat) {
        let wanted = quarterTurn(angle)
        if took(connection.turnByAngle(wanted), connection, wanted)
            || took(connection.turnByOrientation(wanted), connection, wanted) {
            layer.airPreviewLayerTurn = 0
            return
        }
        let lacking = wanted - connection.previewTurn
        layer.airPreviewLayerTurn = quarterTurn(connection.mirrorsPreview ? -lacking : lacking)
    }

    /// Task 33: a way of turning the connection took, and the connection says it turns the frames by `wanted` now.
    private static func took(_ taken: Bool, _ connection: AirCallPreviewConnection, _ wanted: CGFloat) -> Bool {
        return taken && quarterTurn(connection.previewTurn) == wanted
    }

    /// Task 33: the turn a preview shows: its connection's and its layer's own, the layer's the other way for a mirrored
    /// picture (turn).
    static func shownAngle(_ connection: AirCallPreviewConnection, layer: CALayer) -> CGFloat {
        let own = layer.airPreviewLayerTurn
        return quarterTurn(connection.previewTurn + (connection.mirrorsPreview ? -own : own))
    }

    /// Task 33: a turn as one of 0, 90, 180 and 270.
    static func quarterTurn(_ angle: CGFloat) -> CGFloat {
        return CGFloat(((Int((angle / 90).rounded()) % 4 + 4) % 4) * 90)
    }

    /// Task 33: puts a layer over `rect`; a layer the call screen turned itself a quarter (airPreviewLayerTurn) has its
    /// sides swapped, so that the turn shows it over `rect`.
    static func place(_ layer: CALayer, in rect: CGRect) {
        let turn = layer.airPreviewLayerTurn
        guard turn != 0 else {
            layer.frame = rect
            return
        }
        let sideways = Int((turn / 90).rounded()) % 2 != 0
        layer.bounds = CGRect(origin: .zero, size: sideways ? CGSize(width: rect.height, height: rect.width) : rect.size)
        layer.position = CGPoint(x: rect.midX, y: rect.midY)
    }

    /// The turn of an orientation of AVCaptureConnection before iOS 17.
    static func rotationAngle(of orientation: AVCaptureVideoOrientation) -> CGFloat {
        switch orientation {
            case .landscapeRight:
                return 0
            case .landscapeLeft:
                return 180
            case .portraitUpsideDown:
                return 270
            default:
                return 90
        }
    }

    /// The orientation of AVCaptureConnection before iOS 17 that turns by `angle`.
    static func videoOrientation(forRotationAngle angle: CGFloat) -> AVCaptureVideoOrientation {
        switch ((Int(angle.rounded()) % 360) + 360) % 360 {
            case 0:
                return .landscapeRight
            case 180:
                return .landscapeLeft
            case 270:
                return .portraitUpsideDown
            default:
                return .portrait
        }
    }
}

/// KHANDAQ (calls stage, 26.11): the person on a call without video (R9), as the conversation's header
/// shows them: their photo, else their initials in their tone.
struct AirCallPerson {
    let tile: AirTileView.Style
    let photo: UIImage?

    init(name: String, friend: OCTFriend?) {
        let live = friend.flatMap { $0.isInvalidated ? nil : $0 }
        tile = .person(initials: AirInitials.from(name), tone: AirTone.index(for: live?.publicKey ?? name))
        photo = live?.avatarData.flatMap { UIImage(data: $0) }
    }
}

extension AirLinkState {
    /// The link to the other person of a call right now.
    init(friend: OCTFriend?) {
        guard let friend = friend, !friend.isInvalidated else {
            self = .none
            return
        }
        switch friend.connectionStatus {
            case .UDP:
                self = .direct
            case .TCP:
                self = .relay
            default:
                self = .none
        }
    }
}

/// The microphone and the camera for a call.
enum AirCallAccess {
    enum Device {
        case microphone
        case camera
    }

    /// The camera for a video call: asks once, then answers on the main queue.
    static func requestCamera(_ completion: @escaping (Bool) -> Void) {
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA sends a drawn picture and opens no camera, so it asks
        // for none (CallQAMedia).
        if CallQAMedia.isOn {
            completion(true)
            return
        }
        #endif
        switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized:
                completion(true)
            case .notDetermined:
                AVCaptureDevice.requestAccess(for: .video) { granted in
                    DispatchQueue.main.async {
                        completion(granted)
                    }
                }
            default:
                completion(false)
        }
    }

    /// The camera was refused before, so a video call goes with sound alone.
    static var cameraRefused: Bool {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        return status == .denied || status == .restricted
    }

    /// Says what a refused device means for the call and offers the settings; `alternative` adds one
    /// more way on ("Call without video").
    static func explain(_ device: Device, from root: UIViewController?, alternative: (title: String, action: () -> Void)? = nil) {
        guard let presenter = topController(from: root) else {
            return
        }
        let isMicrophone = device == .microphone
        let alert = UIAlertController(title: String(localized: isMicrophone ? "air_call_mic_title" : "air_call_camera_title"),
                                      message: String(localized: isMicrophone ? "air_call_mic_message" : "air_call_camera_message"),
                                      preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "air_call_open_settings"), style: .default) { _ in
            if let url = URL(string: UIApplicationOpenSettingsURLString) {
                UIApplication.shared.open(url)
            }
        })
        if let alternative = alternative {
            alert.addAction(UIAlertAction(title: alternative.title, style: .default) { _ in
                alternative.action()
            })
        }
        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        presenter.present(alert, animated: true, completion: nil)
    }

    /// The controller an alert about a call goes over: the topmost one that is not on its way out.
    static func topController(from root: UIViewController?) -> UIViewController? {
        var top = root
        while let next = top?.presentedViewController, !next.isBeingDismissed {
            top = next
        }
        return top
    }
}

// MARK: - Views

/// The ground of the call screens and of the PIN lock: one flat colour, dark in both themes, so the white
/// words and the filled buttons read the same by day and by night. Flat, because the brief allows no
/// gradients (it was lock-top to lock-bottom until stage 5). KHANDAQ (redesign v2, C07): the call screens
/// stand on call-ground, the lock keeps lock-top.
final class AirCallBackdropView: UIView {
    private let ground: UIColor

    init(ground: UIColor = KQColor.lockTop) {
        self.ground = ground
        super.init(frame: .zero)
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        backgroundColor = ground
    }
}

/// KHANDAQ (redesign v2, C07): the top bar of a call screen, 54 high: the Khandaq mark and word in the middle, a
/// decoration VoiceOver does not read, as the kit draws it.
final class AirCallTopBar: UIView {
    /// The mark and the word.
    let brand = UIStackView()

    /// A control of the screen at the start of the bar (the kit's minimise of a group call), its 44 pt target 10 in
    /// from the start.
    var startControl: UIView? {
        didSet {
            guard startControl !== oldValue else {
                return
            }
            oldValue?.removeFromSuperview()
            guard let control = startControl else {
                return
            }
            addSubview(control)
            control.snp.makeConstraints {
                $0.centerY.equalToSuperview()
                $0.leading.equalToSuperview().offset(KQSpace.x10)
                $0.size.equalTo(KQSize.targetIos)
            }
        }
    }

    /// A control of the screen at the end of the bar (the switch of the camera on a video call), its 44 pt target
    /// 10 in from the end.
    var endControl: UIView? {
        didSet {
            guard endControl !== oldValue else {
                return
            }
            oldValue?.removeFromSuperview()
            guard let control = endControl else {
                return
            }
            addSubview(control)
            control.snp.makeConstraints {
                $0.centerY.equalToSuperview()
                $0.trailing.equalToSuperview().offset(-KQSpace.x10)
                $0.size.equalTo(KQSize.targetIos)
            }
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)

        let mark = UIImageView(image: AirIcon.image("brand-mark"))
        mark.tintColor = KQColor.callMark
        mark.contentMode = .scaleAspectFit

        let word = UILabel()
        word.text = AirCallTopBar.word
        // The words of a bar of fixed height keep their size, as its glyphs do.
        word.font = KQFont.unscaled(.heading)
        word.textColor = KQColor.callInk

        brand.addArrangedSubview(mark)
        brand.addArrangedSubview(word)
        brand.axis = .horizontal
        brand.alignment = .center
        brand.spacing = KQSpace.x6
        brand.isAccessibilityElement = false
        brand.accessibilityElementsHidden = true
        addSubview(brand)

        snp.makeConstraints {
            $0.height.equalTo(KQSize.callTop)
        }
        brand.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x10)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x10)
        }
        // The mark at the icon's width in its own shape (40 by 46).
        mark.snp.makeConstraints {
            $0.width.equalTo(KQSize.icon)
            $0.height.equalTo(mark.snp.width).multipliedBy(46.0 / 40.0)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The name of the app, the same in every language.
    static let word = "Khandaq"
}

/// KHANDAQ (redesign v2, C07): the ground under the head at the top of the video card, as wide as the card: call-ground
/// at 92 % at its top, 81 % in its middle and gone at its bottom (the kit's video card; AirCallStageController on
/// Android), with the card's top corners. It takes no touch.
final class AirCallHeadGround: UIView {
    /// The share of call-ground at the top, in the middle and at the bottom.
    static let alphas: [CGFloat] = [0.92, 0.81, 0]

    override class var layerClass: AnyClass {
        return CAGradientLayer.self
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        layer.cornerRadius = KQRadius.callTile
        layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        (layer as? CAGradientLayer)?.colors = AirCallHeadGround.alphas.map { airCGColor(KQColor.callGround.withAlphaComponent($0)) }
    }
}

/// A control of a call: the circle and its word under it.
final class AirCallControl: UIView {
    /// R7: the words shrink to this share of their size before they would wrap.
    static let captionMinShare: CGFloat = 0.8
    /// Beside the circle the words shrink to this share of their size at most, so their longest word fits.
    static let besideMinShare: CGFloat = 0.5

    let button: CallButton
    private let caption = UILabel()
    private var belowConstraints: [Constraint] = []
    private var besideConstraints: [Constraint] = []

    /// C07 (the kit's large text): two to a row, the circle at the tap size with its words beside it, on up to two
    /// lines; else the circle over its words.
    var wordsBeside = false {
        didSet {
            guard wordsBeside != oldValue else {
                return
            }
            applyArrangement()
        }
    }

    /// The width of the words at their own size, before they shrink.
    var wordsWidth: CGFloat {
        guard let text = caption.text, !text.isEmpty else {
            return 0
        }
        return AirCallControl.width(of: text, font: naturalFont())
    }

    init(button: CallButton, title: String) {
        self.button = button
        super.init(frame: .zero)

        button.accessibilityLabel = title
        addSubview(button)

        caption.text = title
        // KHANDAQ (calls stage, 26.11): one line that shrinks to 80 % before it would wrap (R7); a second
        // line ("Switch camera" in Russian on Android) pushed its circle out of line. KHANDAQ (redesign v2,
        // C07): the caption size at 500, as the kit writes the words of a call's controls.
        caption.font = KQFont.font(.caption, weight: 500)
        caption.adjustsFontForContentSizeCategory = true
        caption.textColor = KQColor.fixedWhite
        caption.textAlignment = .center
        caption.numberOfLines = 1
        caption.adjustsFontSizeToFitWidth = true
        caption.minimumScaleFactor = AirCallControl.captionMinShare
        caption.isAccessibilityElement = false
        addSubview(caption)

        button.snp.makeConstraints {
            belowConstraints = [
                $0.top.equalToSuperview().constraint,
                $0.centerX.equalToSuperview().constraint,
                $0.size.equalTo(button.side).constraint,
                $0.leading.greaterThanOrEqualToSuperview().constraint,
                $0.trailing.lessThanOrEqualToSuperview().constraint,
            ]
        }
        caption.snp.makeConstraints {
            belowConstraints += [
                $0.top.equalTo(button.snp.bottom).offset(KQSpace.x8).constraint,
                $0.leading.trailing.bottom.equalToSuperview().constraint,
                // The width it takes alone; a row of controls shares its width out equally instead, so four
                // fit on a 320 pt screen.
                $0.width.equalTo(button.side + KQSpace.x24).priority(.high).constraint,
            ]
        }
        // Beside: the circle at the tap size at the start, its words 6 after it, both in the middle of the height.
        besideConstraints = button.snp.prepareConstraints {
            $0.leading.equalToSuperview()
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.targetIos)
            $0.top.greaterThanOrEqualToSuperview()
            $0.bottom.lessThanOrEqualToSuperview()
        } + caption.snp.prepareConstraints {
            $0.leading.equalTo(button.snp.trailing).offset(KQSpace.x6)
            $0.trailing.lessThanOrEqualToSuperview()
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview()
            $0.bottom.lessThanOrEqualToSuperview()
        } + snp.prepareConstraints {
            // As low as the circle or the words let it be.
            $0.height.equalTo(0).priority(1)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var title: String {
        get {
            return caption.text ?? ""
        }
        set {
            caption.text = newValue
            button.accessibilityLabel = newValue
        }
    }

    override func layoutSubviews() {
        // Before the layout of the words, so it takes their size.
        fitWordsBeside()
        super.layoutSubviews()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if wordsBeside, traitCollection.preferredContentSizeCategory != previousTraitCollection?.preferredContentSizeCategory {
            setNeedsLayout()
        }
    }

    private func applyArrangement() {
        if wordsBeside {
            belowConstraints.forEach { $0.deactivate() }
            besideConstraints.forEach { $0.activate() }
        }
        else {
            besideConstraints.forEach { $0.deactivate() }
            belowConstraints.forEach { $0.activate() }
        }
        // Beside, the control sizes the words itself (fitWordsBeside); under the circle they follow the text size
        // and shrink on their one line, as R7 has them.
        caption.adjustsFontForContentSizeCategory = !wordsBeside
        caption.adjustsFontSizeToFitWidth = !wordsBeside
        caption.font = naturalFont()
        caption.textAlignment = wordsBeside ? .natural : .center
        caption.numberOfLines = wordsBeside ? 2 : 1
        caption.lineBreakMode = wordsBeside ? .byWordWrapping : .byTruncatingTail
        button.setNeedsLayout()
        setNeedsLayout()
    }

    /// Beside the circle the words take the room after it on up to two lines and a word is never cut in two: the
    /// longest word shrinks them until it fits, to half their size at most.
    private func fitWordsBeside() {
        guard wordsBeside, let text = caption.text, !text.isEmpty else {
            return
        }
        let natural = naturalFont()
        let room = bounds.width - KQSize.targetIos - KQSpace.x6
        let words = text.split(whereSeparator: { $0.isWhitespace || $0.isNewline }).map(String.init)
        let longest = words.max { AirCallControl.width(of: $0, font: natural) < AirCallControl.width(of: $1, font: natural) }
        var font = natural
        if room > 0, let word = longest, AirCallControl.width(of: word, font: natural) > room {
            let least = ceil(natural.pointSize * AirCallControl.besideMinShare)
            var size = max(least, floor(natural.pointSize * room / AirCallControl.width(of: word, font: natural)))
            // The width is not quite in proportion to the size: a point less until the word fits, or the least size.
            while size > least, AirCallControl.width(of: word, font: natural.withSize(size)) > room {
                size -= 1
            }
            font = natural.withSize(size)
        }
        if caption.font != font {
            caption.font = font
        }
    }

    /// The caption role at 500 at the text size of this control's traits, as the words under the circle take it.
    private func naturalFont() -> UIFont {
        guard KQFont.interfaceSize == 1 else {
            // An exact size; the session is made again when the system's text size changes.
            return KQFont.font(.caption, weight: 500)
        }
        // Out of a window the traits have no text size: the app's, as the words under the circle take it then.
        let traits = traitCollection.preferredContentSizeCategory == .unspecified ? nil : traitCollection
        return UIFontMetrics(forTextStyle: KQFont.textStyle(.caption))
            .scaledFont(for: KQFont.unscaled(.caption, weight: 500), compatibleWith: traits)
    }

    private static func width(of text: String, font: UIFont) -> CGFloat {
        return ceil((text as NSString).size(withAttributes: [.font: font]).width)
    }
}

/// KHANDAQ (calls stage, 26.11): a place on the call stage with one video in it, cut to its bounds: the
/// whole stage, or the box of the picture in picture (R1, R2, R4). The video keeps the shape of its
/// frame. A view says that shape as its intrinsic size (objcTox's feed does, from its frames); a layer
/// through `layerFrame`.
final class AirCallVideoSlot: UIView {
    /// The box: rounded, with a hairline, the video always covering it. On the stage a frame of the
    /// other orientation fits instead, between black bars.
    var isBox = false {
        didSet {
            guard isBox != oldValue else {
                return
            }
            applyLook()
            applyAccessibility()
            setNeedsLayout()
        }
    }

    /// KHANDAQ (APP-13 i6, docs/SPOKEN.md section 5, as Android's AirCallStageController.describeTile): what VoiceOver
    /// calls the picture while it is the box, "Your camera" or "Their video". On the stage the picture is no element,
    /// as TalkBack does not see the big one; the box is one, a button that says what a double tap does while there is
    /// another picture to swap it with.
    var spokenName: String? {
        didSet {
            applyAccessibility()
        }
    }

    /// Whether the box has another picture to swap with, the stage's.
    var swaps = false {
        didSet {
            if swaps != oldValue {
                applyAccessibility()
            }
        }
    }

    /// The swap that VoiceOver's double tap on the box asks for.
    var onSwap: (() -> Void)?

    /// KHANDAQ (redesign v2, C07): the stage as the video card, with its corners and call-tile under a frame that
    /// fits; the whole screen with black bars while the controls are hidden.
    var isCard = false {
        didSet {
            guard isCard != oldValue else {
                return
            }
            applyLook()
        }
    }

    /// The size of the frame `videoLayer` shows; nil while unknown.
    var layerFrame: CGSize? {
        didSet {
            if layerFrame != oldValue {
                setNeedsLayout()
            }
        }
    }

    private(set) var video: UIView?
    private(set) var videoLayer: CALayer?

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        applyLook()
        applyAccessibility()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Puts a view of video in, in place of the one there was.
    func show(_ newVideo: UIView?) {
        guard newVideo !== video else {
            return
        }
        if video?.superview === self {
            video?.removeFromSuperview()
        }
        video = newVideo
        if let newVideo = newVideo {
            // Placed by its frame here; a feed that was pinned with constraints before lets them go.
            newVideo.translatesAutoresizingMaskIntoConstraints = true
            insertSubview(newVideo, at: 0)
        }
        setNeedsLayout()
    }

    /// Puts a layer of video in, in place of the one there was.
    func show(layer newLayer: CALayer?) {
        guard newLayer !== videoLayer else {
            return
        }
        if videoLayer?.superlayer === layer {
            videoLayer?.removeFromSuperlayer()
        }
        videoLayer = newLayer
        if let newLayer = newLayer {
            layer.insertSublayer(newLayer, at: 0)
        }
        setNeedsLayout()
    }

    /// The size of the frame shown, once known.
    var frameSize: CGSize? {
        if let video = video {
            let size = video.intrinsicContentSize
            return size.width > 0 && size.height > 0 ? size : nil
        }
        return videoLayer == nil ? nil : layerFrame
    }

    /// R1 on the stage; the box is always covered.
    var scaleMode: AirCallStage.ScaleMode {
        guard !isBox, let frame = frameSize else {
            return .fill
        }
        return AirCallStage.scaleMode(frame: frame, stage: bounds.size)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let rect = frameSize.map { AirCallStage.contentRect(frame: $0, in: bounds, mode: scaleMode) } ?? bounds
        video?.frame = rect
        if let videoLayer = videoLayer {
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            // Task 33: a preview turned by its own layer stands over `rect` with its sides swapped.
            AirCallCamera.place(videoLayer, in: rect)
            CATransaction.commit()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyLook()
    }

    override func accessibilityActivate() -> Bool {
        guard isBox, swaps, let onSwap = onSwap else {
            return false
        }
        onSwap()
        return true
    }

    /// The box is an element with its name, a button with its hint while it swaps; the stage is none.
    private func applyAccessibility() {
        isAccessibilityElement = isBox
        accessibilityLabel = isBox ? spokenName : nil
        accessibilityHint = isBox && swaps ? String(localized: "air_call_swap_views") : nil
        accessibilityTraits = isBox && swaps ? UIAccessibilityTraitButton : UIAccessibilityTraitNone
    }

    /// R4: the box has a hairline of white at 20 % and its ground until the first frame. R1: the stage
    /// shows black bars around a frame that fits. KHANDAQ (redesign v2, C07): the box has the call-self
    /// corners on call-tile, the card the call-tile corners on call-tile.
    private func applyLook() {
        backgroundColor = isBox || isCard ? KQColor.callTile : KQColor.fixedBlack
        layer.cornerRadius = isBox ? KQRadius.callSelf : isCard ? KQRadius.callTile : 0
        layer.borderWidth = isBox ? KQStroke.hairline : 0
        layer.borderColor = airCGColor(KQColor.fixedWhite.withAlphaComponent(0.2))
    }
}

/// KHANDAQ (calls stage, 26.11): the link on the call screen as a chip under the state (R8): a pill of
/// the dark scrim with the link mark and its words in white, legible over any video. It was a bare line.
final class AirCallLinkChip: UIView {
    let label = UILabel()
    private let mark = AirLinkMarkView()

    /// KHANDAQ (redesign v2, C07): bare, with no chip under it, in the middle of a call without video, as the kit
    /// draws it; the chip on the dark scrim stays over video (R8).
    var isBare = false {
        didSet {
            applyGround()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        applyGround()

        // KHANDAQ (redesign v2, C07): the mark and its words in the call's own colours, the words in the mark's.
        mark.liveColor = KQColor.callLink
        mark.noneColor = KQColor.callInk2
        label.font = KQFont.font(.caption, weight: 500)
        label.adjustsFontForContentSizeCategory = true
        label.textColor = mark.color
        label.numberOfLines = 0
        label.isAccessibilityElement = true
        // Short of room on the call screen the person's tile gives way before the words.
        label.setContentCompressionResistancePriority(UILayoutPriority(rawValue: 999), for: .vertical)

        let row = UIStackView(arrangedSubviews: [mark, label])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x8
        addSubview(row)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x4)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x10)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(_ link: AirLinkState) {
        mark.configure(link)
        label.text = AirCallText.line(link)
        label.textColor = mark.color
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layer.cornerRadius = min(KQRadius.round, bounds.height / 2)
    }

    private func applyGround() {
        backgroundColor = isBare ? .clear : KQColor.scrim
    }
}

/// KHANDAQ (redesign v2, C07): a wide action on the call ground, the kit's .km-cancel: call-control with the iOS
/// button corners, its words in the button type in call-ink, as high as the kit's action button at least
/// (AirButton.height); pressed, it fades as AirButton does. At the large text sizes the words wrap whole instead of
/// being cut.
final class AirCallPillButton: UIControl {
    static let minHeight = AirButton.height

    let titleLabel = UILabel()

    init(title: String) {
        super.init(frame: .zero)
        backgroundColor = KQColor.callControl
        layer.cornerRadius = KQRadius.buttonIos
        layer.cornerCurve = .continuous
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title

        titleLabel.text = title
        titleLabel.font = KQFont.font(.button)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.callInk
        titleLabel.textAlignment = .center
        titleLabel.numberOfLines = 0
        titleLabel.isAccessibilityElement = false
        addSubview(titleLabel)
        titleLabel.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x12)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x14)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirCallPillButton.minHeight)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? AirButton.pressedAlpha : 1
        }
    }
}

/// Waiting for someone who is offline before a call: their name, what the app is doing, and Cancel.
/// The call starts on its own when they come online (ChatPrivateController watches for it). Nothing
/// moves while it waits: the brief bans endless animation.
/// KHANDAQ (redesign v2, C07): the kit's waiting screen, as on Android: on call-ground under the top bar, the person's
/// tile at the call screen's size (their photo, else their initials), the name in Call.Name and call-ink, what the
/// app waits for in Call.State and call-ink-2, what it does in the label size and ink-2, in the middle of the room
/// and scrolling at the large text sizes; Cancel the wide pill where End stands on a call.
final class AirCallWaitingController: UIViewController {
    var onCancel: (() -> Void)?

    private let name: String
    private let shortName: String
    private let hasPush: Bool
    private let person: AirCallPerson?
    private let topBar = AirCallTopBar()
    private let tile: AirTileView = {
        let tile = AirTileView(side: AirCallStage.avatarMax, initialsFont: KQFont.font(.display), cornerRadius: KQRadius.sheet)
        tile.sideShares = (corner: AirCallStage.avatarCornerShare, initials: AirCallStage.avatarInitialsShare)
        return tile
    }()
    private var tileSideConstraint: Constraint?
    private var appliedTileSide: CGFloat = AirCallStage.avatarMax

    /// The detail under the state stays this narrow: the kit's .km-audio p (size.call-detail), as on Android.
    static let detailWidth = KQSize.callDetail

    /// `name` heads the screen; `shortName` goes into "Waiting for Yusuf to come online"; `person` gives the tile
    /// their photo and tone (nil: the initials of `name`).
    init(name: String, shortName: String, hasPush: Bool, person: AirCallPerson? = nil) {
        self.name = name
        self.shortName = shortName
        self.hasPush = hasPush
        self.person = person
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
        modalTransitionStyle = .crossDissolve
        overrideUserInterfaceStyle = .dark
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func loadView() {
        view = AirCallBackdropView(ground: KQColor.callGround)
        view.accessibilityViewIsModal = true
        view.addSubview(topBar)

        tile.isAccessibilityElement = false
        tile.accessibilityElementsHidden = true
        tile.configure(style: person?.tile ?? .person(initials: AirInitials.from(name), tone: AirTone.index(for: name)),
                       photo: person?.photo)

        let nameLabel = UILabel()
        nameLabel.text = name
        nameLabel.font = KQFont.font(.callName)
        nameLabel.adjustsFontForContentSizeCategory = true
        nameLabel.textColor = KQColor.callInk
        nameLabel.textAlignment = .center
        nameLabel.numberOfLines = 2
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.accessibilityTraits = UIAccessibilityTraitHeader

        let waitingLabel = UILabel()
        waitingLabel.text = AirCallText.waiting(name: shortName)
        waitingLabel.font = KQFont.font(.callState)
        waitingLabel.adjustsFontForContentSizeCategory = true
        waitingLabel.textColor = KQColor.callInk2
        waitingLabel.textAlignment = .center
        waitingLabel.numberOfLines = 0

        let detailLabel = UILabel()
        detailLabel.text = AirCallText.waitingDetail(hasPush: hasPush)
        detailLabel.font = KQFont.font(.label)
        detailLabel.adjustsFontForContentSizeCategory = true
        detailLabel.textColor = KQColor.ink2
        detailLabel.textAlignment = .center
        detailLabel.numberOfLines = 0

        let head = UIStackView(arrangedSubviews: [tile, nameLabel, waitingLabel, detailLabel])
        head.axis = .vertical
        head.alignment = .center
        head.spacing = KQSpace.x10
        head.setCustomSpacing(KQSpace.x24, after: tile)

        // The head in the middle of the room between the top bar and Cancel, scrolling once it is taller.
        let scroll = UIScrollView()
        scroll.alwaysBounceVertical = false
        let content = UIView()
        scroll.addSubview(content)
        content.addSubview(head)
        view.addSubview(scroll)

        let cancel = AirCallPillButton(title: String(localized: "air_call_cancel"))
        cancel.accessibilityIdentifier = "air.call.waiting.cancel"
        cancel.addTarget(self, action: #selector(cancelPressed), for: .touchUpInside)
        view.addSubview(cancel)

        topBar.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide)
        }
        scroll.snp.makeConstraints {
            $0.top.equalTo(topBar.snp.bottom)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide)
            $0.bottom.equalTo(cancel.snp.top).offset(-KQSpace.x14)
        }
        content.snp.makeConstraints {
            $0.edges.equalTo(scroll.contentLayoutGuide)
            $0.width.equalTo(scroll.frameLayoutGuide)
            $0.height.greaterThanOrEqualTo(scroll.frameLayoutGuide)
        }
        head.snp.makeConstraints {
            $0.centerY.equalToSuperview().priority(.high)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x12)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x24)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x24)
        }
        tile.snp.makeConstraints {
            tileSideConstraint = $0.size.equalTo(AirCallStage.avatarMax).priority(700).constraint
            $0.width.equalTo(tile.snp.height)
        }
        // The side the rule gives, under the side the tile was made with too (as on the call screens).
        tile.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        tile.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        for label in [nameLabel, waitingLabel] {
            label.snp.makeConstraints {
                $0.width.equalToSuperview()
            }
        }
        detailLabel.snp.makeConstraints {
            $0.width.lessThanOrEqualTo(AirCallWaitingController.detailWidth)
            $0.width.lessThanOrEqualToSuperview()
        }
        cancel.snp.makeConstraints {
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x32)
            $0.bottom.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x28)
        }
    }

    /// The tile at the call screen's size: min(48 % of the width, 190), with large text min(36 %, 138).
    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        let side = AirCallStage.avatarSide(stageWidth: view.bounds.width,
                                           largeText: traitCollection.preferredContentSizeCategory > .large)
        if side != appliedTileSide {
            appliedTileSide = side
            tileSideConstraint?.update(offset: side)
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if traitCollection.preferredContentSizeCategory != previousTraitCollection?.preferredContentSizeCategory {
            view.setNeedsLayout()
        }
    }

    @objc private func cancelPressed() {
        onCancel?()
    }
}

// MARK: - Transcript

/// A call in the log (redesign stage 3, E9): a bubble on the side of who called (AirBubbleEntry) with the phone glyph and
/// "Call, 4:12", "Missed call" or "No answer", and the time beside it. ChatIncomingCallCell and ChatOutgoingCallCell only
/// say which way it went.
class AirCallEntryCell: ChatMovableDateCell {
    /// The way the call went; ChatOutgoingCallCell says false.
    var isIncoming: Bool {
        return true
    }

    private let entry = AirBubbleEntry()
    private let callBody = AirCallBodyView()
    private var entryModel: ChatMovableDateCellModel?

    var bubbleView: BubbleView {
        return entry.bubble
    }

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let model = model as? ChatMovableDateCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }
        entryModel = model

        var answered = false
        var duration: TimeInterval = 0
        if let incoming = model as? ChatIncomingCallCellModel {
            answered = incoming.answered
            duration = incoming.callDuration
        }
        else if let outgoing = model as? ChatOutgoingCallCellModel {
            answered = outgoing.answered
            duration = outgoing.callDuration
        }

        let words = AirCallText.entry(answered: answered, duration: duration, incoming: isIncoming)
        callBody.show(words, figures: answered)
        entry.show(model, fill: AirBubbleFill.of(side: model.side, isPrivate: false, mentionsYou: false))
        bubbleView.showBody(callBody)
        entry.mark.isHidden = true
        entry.showMeta(time: model.timeText.isEmpty ? model.dateString : model.timeText)

        canBeCopied = false
        canBeReacted = false
        accessibilityLabel = AirBubbleEntry.spokenLabel(model)
        accessibilityValue = [transcriptMarksSpoken, words].compactMap { $0 }.filter { !$0.isEmpty }
            .joined(separator: SpokenJoin.current.parts)
    }

    override func createViews() {
        revealsTime = false
        super.createViews()

        entry.install(in: self)
        isAccessibilityElement = true
    }

    override func move(to place: AirBubbleRunPlace) -> Bool {
        return entry.move(to: place)
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        return CGSize(width: targetSize.width, height: entry.height(rowWidth: targetSize.width))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        entry.place()
    }

    override var bubble: BubbleView? {
        return bubbleView
    }

    override func setEditing(_ editing: Bool, animated: Bool) {
        super.setEditing(editing, animated: animated)
        bubbleView.isUserInteractionEnabled = !editing
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        guard let model = entryModel,
              previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory else {
            return
        }
        // The fixed-size font of the time is made again for a new text size.
        entry.showMeta(time: model.timeText.isEmpty ? model.dateString : model.timeText)
    }
}

/// The phone glyph on the plate of the bubble and the words of a call.
final class AirCallBodyView: UIView, AirBubbleBody {
    private let plate = UIView()
    private let iconView = UIImageView()
    private let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        plate.layer.cornerRadius = KQRadius.control
        iconView.image = AirIcon.image("phone")
        iconView.contentMode = .scaleAspectFit
        iconView.isAccessibilityElement = false
        label.numberOfLines = 0
        label.isAccessibilityElement = false
        [plate, iconView, label].forEach { addSubview($0) }
        show(on: .other)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// `figures`: the words hold a length, whose figures are of one width.
    func show(_ words: String, figures: Bool) {
        label.text = words
        label.font = figures ? KQFont.tabular(KQFont.font(.body)) : KQFont.font(.body)
        setNeedsLayout()
    }

    func show(on fill: AirBubbleFill) {
        plate.backgroundColor = fill.plate
        iconView.tintColor = fill.ink
        label.textColor = fill.ink
    }

    private static let start: CGFloat = KQSize.control + KQSpace.x10

    func bodySize(width: CGFloat, meta: CGSize) -> AirBubbleBodySize {
        let words = label.sizeThatFits(CGSize(width: max(0, width - AirCallBodyView.start), height: CGFloat.greatestFiniteMagnitude))
        let size = CGSize(width: min(width, AirCallBodyView.start + ceil(words.width)), height: max(KQSize.control, ceil(words.height)))
        return AirBubbleBodySize(size: size, lastLine: size.width)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let rightToLeft = airRunsRightToLeft
        func place(_ view: UIView, _ rect: CGRect) {
            view.frame = rightToLeft ? CGRect(x: bounds.width - rect.maxX, y: rect.minY, width: rect.width, height: rect.height) : rect
        }
        let wordsWidth = max(0, bounds.width - AirCallBodyView.start)
        let words = label.sizeThatFits(CGSize(width: wordsWidth, height: CGFloat.greatestFiniteMagnitude))
        let plateY = ((bounds.height - KQSize.control) / 2).rounded(.down)
        place(plate, CGRect(x: 0, y: plateY, width: KQSize.control, height: KQSize.control))
        place(iconView, CGRect(x: (KQSize.control - KQSize.icon) / 2, y: plateY + (KQSize.control - KQSize.icon) / 2,
                               width: KQSize.icon, height: KQSize.icon))
        place(label, CGRect(x: AirCallBodyView.start, y: ((bounds.height - ceil(words.height)) / 2).rounded(.down),
                            width: min(wordsWidth, ceil(words.width)), height: ceil(words.height)))
    }
}

// ChatEditable
extension AirCallEntryCell {
    override func shouldShowMenu() -> Bool {
        return true
    }

    override func menuTargetRect() -> CGRect {
        return bubbleView.frame
    }
}
