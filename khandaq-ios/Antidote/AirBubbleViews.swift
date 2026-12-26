// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// KHANDAQ (owner, 01.12.2026, #102): what the bubbles of a conversation are drawn with (AirBubble.swift has the rules).

extension UIView {
    /// The direction of the interface the view is drawn in: forced on it (the in-app language through the appearance
    /// proxy, a test), or the in-app language's, which a row not yet on screen has not taken.
    var airRunsRightToLeft: Bool {
        switch semanticContentAttribute {
            case .forceRightToLeft:
                return true
            case .forceLeftToRight:
                return false
            default:
                return window != nil ? effectiveUserInterfaceLayoutDirection == .rightToLeft : AppLanguage.isRightToLeft
        }
    }

    /// Puts the view at `rect` and leaves its transform alone: the swipe to reply moves a row by the transforms of its
    /// views, and the frame of a view with one is not its own.
    func airPlace(_ rect: CGRect) {
        let size = CGRect(origin: bounds.origin, size: rect.size)
        let middle = CGPoint(x: rect.midX, y: rect.midY)
        if bounds != size {
            bounds = size
        }
        if center != middle {
            center = middle
        }
    }
}

extension UILabel {
    /// KHANDAQ (21.12.2026): puts the words at the side the reading starts from. For the title of a sheet as tall as what
    /// it holds, which measures it before it comes into its window: a language picked in the app that runs the other way
    /// than the phone's gives the views their direction only there (AppLanguage), and UIKit leaves the words of a label
    /// measured before at the side it was measured at, so in Arabic the title stood at the left until the next start.
    /// Called as the sheet is laid out.
    func airAlignToStart() {
        textAlignment = airRunsRightToLeft ? .right : .left
    }
}

/// The images the bubbles are stretched from, one for each colour and shape. Main thread only.
enum AirBubbleImages {
    private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 96
        return cache
    }()

    /// A bubble of `corners` filled with `color` (resolved), its middle one point wide and high: stretched to a bubble's
    /// size it keeps its corners. A shape is drawn once and its image shared by every row that has it.
    static func fill(_ color: UIColor, corners: AirBubbleCorners, scale: CGFloat) -> UIImage {
        return image(kind: "fill", color, corners: corners, scale: scale) { rect in
            corners.path(in: rect)
        }
    }

    /// What is outside the corners of a bubble, in `color`: laid over a picture it cuts the picture's corners where what
    /// lies under the bubble has that colour.
    static func cover(_ color: UIColor, corners: AirBubbleCorners, scale: CGFloat) -> UIImage {
        return image(kind: "cover", color, corners: corners, scale: scale) { rect in
            let path = UIBezierPath(rect: rect)
            path.append(corners.path(in: rect))
            path.usesEvenOddFillRule = true
            return path
        }
    }

    /// The side of the image of `corners`: its ends and one point between them.
    static func side(_ corners: AirBubbleCorners) -> CGFloat {
        return 2 * ceil(corners.largest) + 1
    }

    private static func image(kind: String, _ color: UIColor, corners: AirBubbleCorners, scale: CGFloat,
                              path: (CGRect) -> UIBezierPath) -> UIImage {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        let key = "\(kind) \(red) \(green) \(blue) \(alpha) \(corners.topLeft) \(corners.topRight) \(corners.bottomLeft) \(corners.bottomRight) \(scale)" as NSString
        if let known = cache.object(forKey: key) {
            return known
        }
        let side = self.side(corners)
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let made = UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).image { _ in
            color.setFill()
            path(CGRect(x: 0, y: 0, width: side, height: side)).fill()
        }
        cache.setObject(made, forKey: key)
        return made
    }
}

/// One layer stretched from a shared image (AirBubbleImages): no mask, no shadow, no clipping and no tint, so nothing is
/// drawn off screen as the log scrolls and a dimmed screen (a sheet, an alert) leaves the colour alone.
class AirBubbleShapeView: UIView {
    private(set) var color = UIColor.clear
    private(set) var corners = AirBubbleCorners(all: KQRadius.bubble)
    private var drawn: (color: UIColor, corners: AirBubbleCorners, scale: CGFloat)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        backgroundColor = .clear
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(_ color: UIColor, corners: AirBubbleCorners) {
        self.color = color
        self.corners = corners
        refresh()
    }

    /// The image of the shape; the cover draws the outside.
    fileprivate func makeImage(_ color: UIColor, corners: AirBubbleCorners, scale: CGFloat) -> UIImage {
        return AirBubbleImages.fill(color, corners: corners, scale: scale)
    }

    private func refresh() {
        let scale = window?.screen.scale ?? UIScreen.main.scale
        let resolved = color.resolvedColor(with: traitCollection)
        if let drawn = drawn, drawn.color == resolved, drawn.corners == corners, drawn.scale == scale {
            return
        }
        drawn = (resolved, corners, scale)
        let side = AirBubbleImages.side(corners)
        let end = (side - 1) / 2
        layer.contents = makeImage(resolved, corners: corners, scale: scale).cgImage
        layer.contentsScale = scale
        layer.contentsCenter = CGRect(x: end / side, y: end / side, width: 1 / side, height: 1 / side)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The colour follows the theme of the window.
        refresh()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil {
            refresh()
        }
    }
}

/// The fill of a bubble.
final class AirBubbleFillView: AirBubbleShapeView {}

/// The corners of a bubble over a picture that fills it, in the colour of the log: the picture is cut by them without a
/// mask. Only where the log lies under the bubble; anywhere else (the copy a menu lifts) the bubble is cut to its path.
final class AirBubbleCoverView: AirBubbleShapeView {
    fileprivate override func makeImage(_ color: UIColor, corners: AirBubbleCorners, scale: CGFloat) -> UIImage {
        return AirBubbleImages.cover(color, corners: corners, scale: scale)
    }

    /// KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Chat backgrounds"): the corners of `bubble` over its
    /// picture. Where the wallpaper under the log is one flat colour (none, a solid colour) they are painted in it, which
    /// costs nothing as the log scrolls; over a gradient, a pattern or a photo the views in `cut` (the picture and its
    /// strip) are cut by the bubble's path instead, so the wallpaper shows in the corners: a pass off screen for each
    /// such bubble, only there.
    func showCorners(of bubble: UIView, _ corners: AirBubbleCorners, cut views: [UIView]) {
        let flat = ChatWallpaperView.isFlat(around: bubble)
        alpha = flat ? 1 : 0
        if flat {
            show(ChatWallpaperView.logGround(around: bubble), corners: corners)
        }
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        for view in views {
            AirBubbleCutLayer.cut(view, of: bubble, by: flat ? nil : corners)
        }
        CATransaction.commit()
    }
}

/// KHANDAQ (task 16, stage 3, part 3): the mask that cuts a picture of a bubble (and its strip) by the bubble's path,
/// over a wallpaper that is not one flat colour (AirBubbleCoverView.showCorners).
final class AirBubbleCutLayer: CAShapeLayer {
    /// `view` cut by the path of `bubble` with `corners`; nil takes off a cut this class made (no other mask).
    static func cut(_ view: UIView, of bubble: UIView, by corners: AirBubbleCorners?) {
        guard let corners = corners else {
            if view.layer.mask is AirBubbleCutLayer {
                view.layer.mask = nil
            }
            return
        }
        let mask = view.layer.mask as? AirBubbleCutLayer ?? AirBubbleCutLayer()
        mask.frame = view.bounds
        mask.path = corners.path(in: bubble.convert(bubble.bounds, to: view)).cgPath
        if view.layer.mask !== mask {
            view.layer.mask = mask
        }
    }
}

// MARK: - Service plate

/// Centred words on a plate: a day, the unread mark, a service line, the day over a scrolled log.
enum AirServicePlate {
    static let paddingX: CGFloat = KQSpace.x10
    static let paddingY: CGFloat = KQSpace.x4

    /// The radius of a plate `height` tall.
    static func radius(height: CGFloat) -> CGFloat {
        return min(KQRadius.bubble, max(0, height) / 2)
    }

    /// The size of a plate around words of `size`.
    static func size(words size: CGSize) -> CGSize {
        return CGSize(width: ceil(size.width) + 2 * paddingX, height: ceil(size.height) + 2 * paddingY)
    }

    /// The widest plate in a log `logWidth` wide: as wide as a bubble may be.
    static func widest(logWidth: CGFloat) -> CGFloat {
        return AirBubbleMetrics.widestBubble(column: AirBubbleMetrics.column(logWidth: logWidth).width,
                                             margin: AirBubbleMetrics.margin(tablet: UIDevice.current.userInterfaceIdiom == .pad),
                                             category: UIApplication.shared.preferredContentSizeCategory)
    }

    /// The widest the words of a plate may be where a bubble is at most `widest` wide; then they wrap.
    static func widestWords(_ widest: CGFloat) -> CGFloat {
        return max(0, widest - 2 * paddingX)
    }
}

/// A day or the unread mark: words on a service plate.
final class AirServicePlateView: UIView {
    let label = UILabel()

    /// KHANDAQ (redesign v2, C03 chat; on Android 17.12.2026): false for the day and the unread mark over a message,
    /// the kit's plain words with no plate; the day that floats over a scrolled log keeps it, bubbles passing under it.
    var showsPlate = true {
        didSet {
            backgroundColor = showsPlate ? KQColor.servicePlate : .clear
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.servicePlate
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        label.font = KQFont.font(.caption, weight: 500)
        label.adjustsFontForContentSizeCategory = true
        label.textAlignment = .center
        label.numberOfLines = 0
        label.isAccessibilityElement = false
        addSubview(label)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The words of a day and of the unread mark (redesign v2, as Android's): use dayMark, the time role at 500. A
    /// service line keeps the caption at 500.
    static var dayFont: UIFont {
        return KQTypeScale.font(.dayMark)
    }

    /// A plate of a day or of the unread mark, in the words of a day.
    static func day() -> AirServicePlateView {
        let plate = AirServicePlateView()
        plate.takeTheWordsOfADay()
        return plate
    }

    private func takeTheWordsOfADay() {
        label.font = AirServicePlateView.dayFont
    }

    func show(_ text: String, ink: UIColor) {
        label.text = text
        label.textColor = ink
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// KHANDAQ (GRP-16 stage 3, decision 3): the words on one line, cut at their end where the log is narrower: the
    /// title of a place over a run of the feed of a group with topics.
    func keepOnOneLine() {
        label.numberOfLines = 1
        label.lineBreakMode = .byTruncatingTail
    }

    /// In one line: the day over a scrolled log.
    override var intrinsicContentSize: CGSize {
        return sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude))
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            invalidateIntrinsicContentSize()
        }
    }

    /// The plate for `widest`, the widest bubble of its row.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let words = label.sizeThatFits(CGSize(width: AirServicePlate.widestWords(size.width), height: CGFloat.greatestFiniteMagnitude))
        let plate = AirServicePlate.size(words: words)
        return CGSize(width: min(plate.width, size.width), height: plate.height)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        label.frame = bounds.insetBy(dx: AirServicePlate.paddingX, dy: AirServicePlate.paddingY)
        // A plain fill with a radius and nothing to clip: drawn in one pass.
        layer.cornerRadius = AirServicePlate.radius(height: bounds.height)
    }
}

/// KHANDAQ (inbox #178, 21.12.2026; design/DESIGN.md, "The floating day"): the day of the topmost message shown, floating
/// over the top of a log while the person moves it, in the words of the log's day marks, on the plate of a day. It fades
/// in (`tap`) while the person's finger moves the log or its fling carries it on, and fades out (`layout`) `stays` after
/// the last such move, staying if the log moves again before; a jump to a message, a new message or opening the chat move
/// the log without it. It stands in the log's own frame, 6 under its top edge (under the pinned message; in a group under
/// the card of Khandaq Community), so the header with its search, the bar of the messages picked and the field are never
/// under it. A blank day never shows, and a log that shows no message takes the plate away at once. A person's chat had
/// it alone (ChatPrivateController); a group and the private thread with a member of one have it too, as Android's
/// ConversationDateHeader.
final class AirFloatingDay {
    /// How long the plate stays once the log stops (Android's ConversationDateHeader.STAYS_MS).
    static let staysAfterTheLogStops: TimeInterval = 1.2

    let plate = AirServicePlateView.day()
    private let stays: TimeInterval
    private var fadeTimer: Timer?
    /// The words the plate says: "" before its first day and once it was taken away.
    private var shownDay = ""

    init(stays: TimeInterval = AirFloatingDay.staysAfterTheLogStops) {
        self.stays = stays
        plate.alpha = 0.0
    }

    deinit {
        fadeTimer?.invalidate()
    }

    /// Puts the plate right over `log` in `view`, under all else that stands over the log: 6 under its top edge, in its
    /// middle.
    func install(over log: UIView, in view: UIView) {
        view.insertSubview(plate, aboveSubview: log)
        plate.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            plate.topAnchor.constraint(equalTo: log.topAnchor, constant: KQSpace.x6),
            plate.centerXAnchor.constraint(equalTo: log.centerXAnchor),
        ])
    }

    /// The log moved. `day`: the words of the day of the topmost message it shows now (topmostRow), nil when it shows
    /// none. `byThePerson`: the person's finger moves it, or the fling after it carries it on (isDragging or
    /// isDecelerating of the log); the plate comes, or stays, only then.
    func logMoved(day: String?, byThePerson: Bool) {
        guard let day = day, !day.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            takeAway()
            return
        }
        if shownDay != day {
            shownDay = day
            plate.show(day, ink: KQColor.ink2)
        }
        guard byThePerson else {
            return
        }
        fadeTimer?.invalidate()
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap)) {
            self.plate.alpha = 1.0
        }
        fadeTimer = Timer.scheduledTimer(withTimeInterval: stays, repeats: false) { [weak self] _ in
            guard let plate = self?.plate else {
                return
            }
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout)) {
                plate.alpha = 0.0
            }
        }
    }

    /// No message to read a day from (a log emptied while the chat stood open): the plate goes at once, and keeps no old
    /// day for the next move.
    private func takeAway() {
        fadeTimer?.invalidate()
        fadeTimer = nil
        plate.layer.removeAllAnimations()
        plate.alpha = 0.0
        if !shownDay.isEmpty {
            shownDay = ""
            plate.show("", ink: KQColor.ink2)
        }
    }

    /// The row on top of what `table` shows, as `view` sees it (a log upside down has its oldest rows on top): the
    /// visible row that starts highest. A row of no height (a caption merged into its photo, an entry an album draws)
    /// shows nothing and is left out.
    static func topmostRow(of table: UITableView, in view: UIView) -> Int? {
        var top: (row: Int, y: CGFloat)?
        for indexPath in table.indexPathsForVisibleRows ?? [] {
            let rect = table.convert(table.rectForRow(at: indexPath), to: view)
            guard rect.height > 0 else {
                continue
            }
            if top.map({ rect.minY < $0.y }) ?? true {
                top = (indexPath.row, rect.minY)
            }
        }
        return top?.row
    }
}

/// Where the day and the unread mark of a row stand: one under the other, centred, 8 from what is around them, half of
/// it theirs.
struct AirServiceMarks: Equatable {
    /// KHANDAQ (GRP-16 stage 3): the title of a place over a run of the feed of a group with topics, over the others.
    var title: CGRect?
    var day: CGRect?
    var unread: CGRect?
    /// The room over the row's bubble.
    var height: CGFloat = 0

    init(title: CGSize? = nil, day: CGSize?, unread: CGSize?, logWidth: CGFloat) {
        let half = AirBubbleMetrics.gapBetweenRuns / 2
        func place(_ size: CGSize) -> CGRect {
            let rect = CGRect(x: ((logWidth - size.width) / 2).rounded(.down), y: height + half, width: size.width, height: size.height)
            height = rect.maxY + half
            return rect
        }
        if let size = title {
            self.title = place(size)
        }
        if let size = day {
            self.day = place(size)
        }
        if let size = unread {
            self.unread = place(size)
        }
    }
}
