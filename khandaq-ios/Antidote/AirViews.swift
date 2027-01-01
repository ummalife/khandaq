// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// Building blocks of the Air screen, as the design system draws them (design/system/index.html: tile,
// pill, section head, reach mark, transit flag, unread badge, command line, button, sheet). Every
// colour, size, radius, stroke and duration comes from DesignTokens.swift. Colours are dynamic, so views
// follow the window's interface style; the few that live in Core Animation (the ground and the border of a
// tile) are resolved again whenever the traits change.

enum AirIcon {
    /// An icon of the kit (Images.xcassets/Air, kq-<Lucide name>; the sprite's older names stay as aliases), tinted by
    /// the view that shows it. A directional glyph (an arrow, a chevron: Flippable in the catalog) is drawn mirrored in
    /// a right-to-left layout.
    static func image(_ name: String) -> UIImage? {
        guard let icon = UIImage(named: "kq-" + name) else {
            return nil
        }
        return keepingDirection(of: icon, icon.withRenderingMode(.alwaysTemplate))
    }

    /// The icon drawn at a side of its own, for a button whose image view takes the size of its image. The
    /// sprite is vector, so the glyph stays sharp at any side; a directional one still mirrors in a right-to-left
    /// layout (a drawn copy loses the catalog's setting, so it is given back).
    static func image(_ name: String, side: CGFloat) -> UIImage? {
        return catalogImage("kq-" + name, side: side)
    }

    /// KHANDAQ (19.12.2026, the RTL audit): a glyph of the catalog by its whole name (the menu's msg-action-*), as
    /// image(_:) gives the kit's: tinted by its view, and mirrored right to left when the catalog marks it directional.
    static func catalogImage(_ assetName: String) -> UIImage? {
        guard let icon = UIImage(named: assetName) else {
            return nil
        }
        return keepingDirection(of: icon, icon.withRenderingMode(.alwaysTemplate))
    }

    /// The glyph of the catalog named `assetName` drawn at `side`, as image(_:side:) draws the kit's.
    static func catalogImage(_ assetName: String, side: CGFloat) -> UIImage? {
        guard let icon = catalogImage(assetName) else {
            return nil
        }
        return keepingDirection(of: icon, leftToRight(icon, named: assetName, side: side))
    }

    /// KHANDAQ (20.12.2026): the icon drawn at `side` pointing the way a layout `rightToLeft` or not reads: a
    /// directional glyph mirrored here, once, and marked to mirror no more, so no view mirrors it again; any other as
    /// it is. For a glyph in an item of a bar, which the bar draws: a bar mirrored a glyph marked to mirror by the
    /// direction of the language the app started in, not by the app's own. With Arabic picked in the app on a phone in
    /// English the way back of every screen stood at the right pointing left and Forward of Select pointed right, and
    /// with English picked on a phone in Arabic the other way round (iOS 27.2, window ihnc; the ways back in Arabic on
    /// iOS 26.5 too, window ihmd; 20.12.2026). The view that lays the item out says which way (StackBack.glyph).
    static func image(_ name: String, side: CGFloat, rightToLeft: Bool) -> UIImage? {
        return catalogImage("kq-" + name, side: side, rightToLeft: rightToLeft)
    }

    /// The glyph of the catalog named `assetName` drawn at `side` pointing the way `rightToLeft` says, as
    /// image(_:side:rightToLeft:) draws the kit's.
    static func catalogImage(_ assetName: String, side: CGFloat, rightToLeft: Bool) -> UIImage? {
        guard let icon = catalogImage(assetName) else {
            return nil
        }
        let drawn = leftToRight(icon, named: assetName, side: side)
        guard rightToLeft, isDirectional(icon) else {
            return drawn
        }
        // The drawn picture copied mirrored, pixel for pixel, as a view that mirrors it shows it.
        return UIGraphicsImageRenderer(size: drawn.size, format: drawn.imageRendererFormat).image { context in
            context.cgContext.translateBy(x: drawn.size.width, y: 0)
            context.cgContext.scaleBy(x: -1, y: 1)
            drawn.draw(at: .zero)
        }.withRenderingMode(.alwaysTemplate)
    }

    /// `icon`, the glyph of the catalog named `assetName`, drawn at `side` as it runs left to right, to be tinted by
    /// the view that shows it. KHANDAQ (19.12.2026, the RTL audit): a process started right to left (a phone in Arabic)
    /// loads the catalog's right-to-left look, which draws mirrored in the traits of the moment; a copy of it marked to
    /// mirror once more pointed the way back of every screen to the left there, so the copy is drawn from the glyph's
    /// left-to-right look whatever the process.
    private static func leftToRight(_ icon: UIImage, named assetName: String, side: CGFloat) -> UIImage {
        let leftToRight = UITraitCollection(traitsFrom: [UITraitCollection.current, UITraitCollection(layoutDirection: .leftToRight)])
        let glyph = UIImage(named: assetName, in: nil, compatibleWith: leftToRight) ?? icon
        let size = CGSize(width: side, height: side)
        return UIGraphicsImageRenderer(size: size).image { _ in
            leftToRight.performAsCurrent {
                glyph.draw(in: CGRect(origin: .zero, size: size))
            }
        }.withRenderingMode(.alwaysTemplate)
    }

    /// The catalog marks a directional glyph on its right-to-left look only: `UIImage(named:)` resolves the glyph for
    /// the traits of the moment (the phone's language), while the app turns its views by the in-app language
    /// (`semanticContentAttribute`, AppLanguage). So the glyph is asked for its right-to-left look, and a directional
    /// one is marked to mirror whatever the traits it was loaded with.
    private static func isDirectional(_ icon: UIImage) -> Bool {
        if icon.flipsForRightToLeftLayoutDirection {
            return true
        }
        guard let rightToLeft = icon.imageAsset?.image(with: UITraitCollection(layoutDirection: .rightToLeft)) else {
            return false
        }
        return rightToLeft.flipsForRightToLeftLayoutDirection || rightToLeft.imageOrientation == .upMirrored
    }

    private static func keepingDirection(of icon: UIImage, _ image: UIImage) -> UIImage {
        guard isDirectional(icon), !image.flipsForRightToLeftLayoutDirection else {
            return image
        }
        return image.imageFlippedForRightToLeftLayoutDirection()
    }
}

/// The Large Content Viewer of iOS for the controls that keep their size while the text grows: at the
/// accessibility text sizes a long press shows the glyph and the name of the control large in the middle of
/// the screen, and lifting the finger on the control acts on it. The system gives it to its own bar items;
/// the controls drawn here get it from this.
enum AirLargeContent {
    /// The side a glyph of a 44 point target grows to at the accessibility text sizes, where it stands
    /// beside text many times its size: 8 points of the target stay around it (28).
    static let grownGlyph: CGFloat = KQSize.targetIos - 2 * KQSpace.x8

    static func show(on view: UIView, title: String?, image: UIImage?,
                     delegate: UILargeContentViewerInteractionDelegate? = nil) {
        view.showsLargeContentViewer = true
        view.largeContentTitle = title
        view.largeContentImage = image
        view.scalesLargeContentImage = true
        placeInteraction(on: view, delegate: delegate)
    }

    /// A navigation bar shows the viewer for the views of its items itself, from the same properties. With
    /// an interaction of its own there, a view showed nothing on a long press (the title of a conversation
    /// at AX5, stage 5), so a view in a bar keeps the properties only and elsewhere has an interaction of
    /// its own. A view that moves between the two calls this again.
    static func placeInteraction(on view: UIView, delegate: UILargeContentViewerInteractionDelegate? = nil) {
        let own = view.interactions.first { $0 is UILargeContentViewerInteraction }
        if isInBar(view) {
            if let own = own {
                view.removeInteraction(own)
            }
        }
        else if own == nil {
            view.addInteraction(UILargeContentViewerInteraction(delegate: delegate))
        }
    }

    private static func isInBar(_ view: UIView) -> Bool {
        var ancestor = view.superview
        while let current = ancestor {
            if current is UINavigationBar {
                return true
            }
            ancestor = current.superview
        }
        return false
    }
}

enum AirInitials {
    /// The first letters of the first two words, or one letter for a single word. The end of a key after a name
    /// ("Isa #A1B2C3", docs/NAMES.md §5.2, §5.5) is no word.
    static func from(_ title: String) -> String {
        let words = NameDisplay.withoutKeySuffix(title).components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }
        let letters = words.prefix(2).compactMap { $0.first }.map { String($0).uppercased() }
        // A zero-width non-joiner keeps two Arabic letters in their separate forms instead of joining them.
        return letters.joined(separator: "\u{200C}")
    }
}

/// The six identity tones: the initials on a person's or a group's tile, and later an author's name in
/// a group. A tone only tells people apart; it never carries a state.
enum AirTone {
    static let colors: [UIColor] = [KQColor.tone1, KQColor.tone2, KQColor.tone3, KQColor.tone4, KQColor.tone5, KQColor.tone6]

    /// A stable tone for a key (a public key or a chat id): the same person keeps the same colour on
    /// every launch and every device, so the hash is spelled out (FNV-1a) instead of Hasher, whose
    /// seed changes with each process.
    static func index(for key: String) -> Int {
        var hash: UInt32 = 0x811C9DC5
        for byte in key.uppercased().utf8 {
            hash ^= UInt32(byte)
            hash = hash &* 0x01000193
        }
        return Int(hash % UInt32(colors.count))
    }

    static func color(at index: Int) -> UIColor {
        return colors[((index % colors.count) + colors.count) % colors.count]
    }

    /// KHANDAQ (0.2.60): "You" over your own entries, in a tone of the names as every author is: in the
    /// secondary ink it read as a line of the text under it (users could not tell who wrote). The same
    /// tone on every platform: tone-5, the teal next to the app's own.
    static var you: UIColor {
        return KQColor.tone5
    }
}

extension UIView {
    /// The colour for Core Animation as it resolves under this view's traits right now.
    func airCGColor(_ color: UIColor) -> CGColor {
        return color.resolvedColor(with: traitCollection).cgColor
    }

    /// KHANDAQ (task 59): the priority of the width of a view a stack shows and hides (a mark of a chat's row): below
    /// required, so the stack lays it out at no width while it is hidden ('UISV-hiding') without breaking a constraint,
    /// and above anything else around it, so the view keeps its width while it is shown.
    static let airHideableWidth: Float = 999

    /// KHANDAQ (task 59): shows or hides this view of a stack only when that changes. A view a stack hides again while
    /// it is hidden, inside an animation block above all, may still be laid out as hidden after one show: a hypothesis,
    /// not measured here. The chat list configures its rows inside animations (the band of the network, the move of a
    /// pinned row, a screen's transition), and a screenshot of the list showed both clocks of a row in transit where
    /// the view after each begins (01.01.2027).
    func airShowInStack(_ shown: Bool) {
        if isHidden == shown {
            isHidden = !shown
        }
    }
}

// MARK: - Tile

/// A rounded square with initials, a photo or an icon: people, groups (a single tile, as the kit's: X3 of the shots of
/// W1, Android 97bfce83b), a request still waiting (dashed), yourself (ink) and saved messages (bookmark).
final class AirTileView: UIView {
    enum Style: Equatable {
        /// `tone` is an AirTone index.
        case person(initials: String, tone: Int)
        case group(initials: String, tone: Int)
        case pending
        /// A group not joined yet (the command line's "Join the group with this key").
        case pendingGroup
        case me(initials: String)
        case saved
        /// KHANDAQ (0.2.60): Khandaq Community, the app's own group: the logo of the app instead of initials
        /// (owner, 2026-11-18), the same on every device.
        case community
        /// KHANDAQ (tester 21.11, 8255): the author of a group entry nobody confirmed (one the history brought
        /// without a signature over it): neither initials nor a tone, so it stands for no member. KHANDAQ (owner,
        /// 28.11): a question mark in a dashed frame, the frame of what is not settled yet; the empty square read as
        /// a picture that failed to load.
        case unconfirmed
    }

    private let side: CGFloat
    private let cornerRadius: CGFloat
    private let fill = CAShapeLayer()
    private let border = CAShapeLayer()
    private let initialsLabel = UILabel()
    private let iconView = UIImageView()
    private let photoView = UIImageView()
    /// KHANDAQ (GRP-25): a group's photo is cut to the path its ground and its line are drawn on, so the three are one
    /// shape at every size (AirTileView.shape).
    private let photoMask = CAShapeLayer()
    private var style: Style = .person(initials: "", tone: 0)

    /// KHANDAQ (task 56, APP-15 level 2b, design/DESIGN.md "Your tile on a bar"): a tile on a person's bars, your tile
    /// at the top of Chats: without a photo it stands in the bar's accent with your initials in the bar's ground;
    /// without bars as anywhere, in ink.
    var standsOnBar = false {
        didSet {
            apply()
        }
    }

    /// KHANDAQ (redesign v2, C07): for a tile whose side follows its place (the person on a call without video), its
    /// corners and its letters as shares of the side it has now, in place of the radius and the font it was made with.
    /// The letters keep their size whatever the text size, as the tile does.
    var sideShares: (corner: CGFloat, initials: CGFloat)? {
        didSet {
            initialsLabel.adjustsFontForContentSizeCategory = sideShares == nil
            setNeedsLayout()
        }
    }

    /// The radius of the corners as the tile draws them now.
    var currentCornerRadius: CGFloat {
        guard let shares = sideShares else {
            return cornerRadius
        }
        return bounds.width * shares.corner
    }

    /// KHANDAQ (redesign v2, 21.12.2026): a tile whose place names neither has the kit's corners, `avatar-corner` of
    /// its side, as Android's AirTileView, and the letters of its side (`letters(side:)`). Until then such a tile had
    /// the corners of a control (7) and the letters of a caption: the rows that named nothing stood squarer than the
    /// rest.
    /// KHANDAQ (calls stage, 26.11): `initialsFont` and `cornerRadius` for a tile far larger than a row's, such as the
    /// person on a call without video (R9).
    init(side: CGFloat, initialsFont: UIFont? = nil, cornerRadius: CGFloat? = nil) {
        self.side = side
        self.cornerRadius = cornerRadius ?? side * KQRatio.avatarCorner
        super.init(frame: CGRect(x: 0, y: 0, width: side, height: side))

        isAccessibilityElement = false
        isUserInteractionEnabled = false

        layer.addSublayer(fill)

        photoView.contentMode = .scaleAspectFill
        photoView.layer.cornerRadius = self.cornerRadius
        photoView.clipsToBounds = true
        // KHANDAQ (TestFlight 143044): a photo never sizes its tile. Pinned to the tile's edges, the image view asked
        // for the photo's own size with the priorities of any view's content, as strong as the tile's own side
        // (intrinsicContentSize), and where nothing else held the tile, a person's row of the Contacts page, a photo
        // taller than the tile stretched it down the screen. The side is the tile's, or what its place gives it.
        for axis in [UILayoutConstraintAxis.horizontal, .vertical] {
            photoView.setContentHuggingPriority(.fittingSizeLevel, for: axis)
            photoView.setContentCompressionResistancePriority(.fittingSizeLevel, for: axis)
        }
        addSubview(photoView)

        initialsLabel.font = initialsFont ?? AirTileView.letters(side: side)
        initialsLabel.adjustsFontForContentSizeCategory = true
        // The tile keeps its size at every text size, so its letters stop growing where two of them
        // still fit: at the accessibility sizes they were cut to "...". The name beside it grows.
        initialsLabel.maximumContentSizeCategory = .extraExtraExtraLarge
        initialsLabel.textAlignment = .center
        initialsLabel.adjustsFontSizeToFitWidth = true
        initialsLabel.minimumScaleFactor = 0.7
        addSubview(initialsLabel)

        iconView.contentMode = .scaleAspectFit
        addSubview(iconView)

        border.fillColor = UIColor.clear.cgColor
        border.lineWidth = KQStroke.hairline
        border.zPosition = 1
        layer.addSublayer(border)

        photoView.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        initialsLabel.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x2)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x2)
        }
        iconView.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.iconSmall)
        }

        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: side, height: side)
    }

    /// The letters of a tile of `side`: the nearest role of the type scale to the kit's 36.5 % of it (.portrait), 17 on
    /// the 48 of the list of chats, 15 on the 44 of a row and the 40 of a header, 13 on the 32 beside a bubble.
    static func letters(side: CGFloat) -> UIFont {
        if side >= KQSize.tilePhone {
            return KQFont.font(.body, weight: 600)
        }
        return side >= KQSize.tileHeader ? KQFont.font(.label, weight: 600) : KQFont.font(.caption, weight: 600)
    }

    func configure(style: Style, photo: UIImage?) {
        self.style = style
        // A photo the person chose stays theirs to show, and a group's the one its founder or a moderator set (KHANDAQ
        // GRP-25, docs/GROUP-PHOTO.md rule 34); requests and saved messages have none.
        switch style {
            case .person, .me, .group:
                photoView.image = photo
            case .pending, .pendingGroup, .saved, .unconfirmed:
                photoView.image = nil
            case .community:
                photoView.image = UIImage(named: "kq-community")
        }
        apply()
    }

    /// Whether `rect`, the tile's bounds inside half its border, holds a shape: neither null nor infinite nor empty.
    static func hasRoom(_ rect: CGRect) -> Bool {
        return !rect.isNull && !rect.isInfinite && rect.width > 0 && rect.height > 0
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let inset = KQStroke.hairline / 2
        let rect = bounds.insetBy(dx: inset, dy: inset)
        let radius = currentCornerRadius
        photoView.layer.cornerRadius = radius
        if let shares = sideShares, bounds.width > 0 {
            let size = (bounds.width * shares.initials).rounded()
            if initialsLabel.font.pointSize != size {
                initialsLabel.font = initialsLabel.font.withSize(size)
            }
        }
        // A tile with no room yet (a row that shows no tile, a tile before its first layout) has no shape: the inset of
        // an empty rectangle is CGRect.null, whose infinite origin gave CoreGraphics NaN three times a tile, 74 000
        // lines of a full XCTest log (17.12.2026).
        guard AirTileView.hasRoom(rect) else {
            fill.path = nil
            border.path = nil
            photoMask.path = nil
            return
        }
        let path = AirTileView.shape(rect, radius: radius)
        fill.path = path
        border.path = path
        // The photo fills the tile (its edges are the tile's): the mask stands on the photo as the path on the tile.
        photoMask.frame = bounds
        photoMask.path = path
    }

    /// KHANDAQ (18.12.2026): the tile's shape, a square whose corners are quarter circles of `radius` (at most half the
    /// side), as the kit's border-radius and Android's drawRoundRect draw it. UIBezierPath(roundedRect:cornerRadius:)
    /// drew the corners of 34 % of the side (KQRatio.avatarCorner) as a circle: past about a third of the side its
    /// smoothed corners leave no straight edge, and the tiles of 96 (You, a contact's profile, a group's header) and of
    /// a row came out round.
    static func shape(_ rect: CGRect, radius: CGFloat) -> CGPath {
        let corner = max(0, min(radius, rect.width / 2, rect.height / 2))
        return CGPath(roundedRect: rect, cornerWidth: corner, cornerHeight: corner, transform: nil)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    private func apply() {
        var fillColor = KQColor.sunken
        var borderColor = KQColor.line
        var textColor = KQColor.ink2
        var dashed = false
        var initials = ""
        var icon: String?
        var iconTint = KQColor.ink3

        switch style {
            case .person(let letters, let tone):
                initials = letters
                textColor = AirTone.color(at: tone)
            case .group(let letters, let tone):
                initials = letters
                textColor = AirTone.color(at: tone)
            case .pending:
                fillColor = .clear
                borderColor = KQColor.lineStrong
                dashed = true
                icon = "user-plus"
            case .pendingGroup:
                fillColor = .clear
                borderColor = KQColor.lineStrong
                dashed = true
                icon = "users"
            case .me(let letters):
                fillColor = standsOnBar ? KQColor.bar(.barAccent, or: KQColor.ink) : KQColor.ink
                borderColor = fillColor
                textColor = standsOnBar ? KQColor.bar(.bar, or: KQColor.onInk) : KQColor.onInk
                initials = letters
            case .saved:
                icon = "bookmark"
                iconTint = KQColor.ink
            case .unconfirmed:
                borderColor = KQColor.lineStrong
                dashed = true
                initials = "?"
                textColor = KQColor.ink3
            case .community:
                break
        }

        let showsPhoto = photoView.image != nil
        photoView.isHidden = !showsPhoto
        // Cut to the corners only while it shows a photo: a tile without one, in every row of a log, clips nothing.
        photoView.clipsToBounds = showsPhoto
        if case .group = style, showsPhoto {
            photoView.layer.mask = photoMask
        }
        else {
            photoView.layer.mask = nil
        }
        initialsLabel.text = showsPhoto ? nil : initials
        initialsLabel.textColor = textColor
        iconView.image = icon.flatMap { AirIcon.image($0) }
        iconView.tintColor = iconTint
        iconView.isHidden = icon == nil

        fill.fillColor = airCGColor(fillColor)
        border.strokeColor = airCGColor(borderColor)
        border.lineDashPattern = dashed ? [NSNumber(value: Double(KQSpace.x4)), NSNumber(value: Double(KQSpace.x2))] : nil
    }
}

// MARK: - Rolling counter

/// A short label whose new value rolls in from below (a larger number) or above (a smaller one),
/// so a section count or a pill count changes without a jump; instant when motion is reduced.
final class AirRollingLabel: UIView {
    var font: UIFont = KQFont.tabular(KQFont.font(.caption, weight: 500)) {
        didSet {
            current.font = font
            invalidateIntrinsicContentSize()
        }
    }

    var textColor: UIColor = KQColor.ink3 {
        didSet {
            current.textColor = textColor
        }
    }

    var textAlignment: NSTextAlignment = .natural {
        didSet {
            current.textAlignment = textAlignment
        }
    }

    private(set) var text = ""
    private var current = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        isAccessibilityElement = false
        install(current)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var intrinsicContentSize: CGSize {
        return current.intrinsicContentSize
    }

    func setText(_ newText: String, animated: Bool, upward: Bool) {
        guard newText != text else {
            return
        }
        text = newText

        guard animated, window != nil, !UIAccessibilityIsReduceMotionEnabled(), bounds.height > 0 else {
            current.text = newText
            invalidateIntrinsicContentSize()
            return
        }

        let outgoing = current
        let incoming = UILabel()
        install(incoming)
        incoming.text = newText
        current = incoming
        invalidateIntrinsicContentSize()

        let distance = bounds.height
        incoming.transform = CGAffineTransform(translationX: 0, y: upward ? distance : -distance)
        incoming.alpha = 0

        let animator = UIViewPropertyAnimator(duration: KQMotion.duration(KQMotion.state), timingParameters: KQMotion.easeOut)
        animator.addAnimations {
            incoming.transform = .identity
            incoming.alpha = 1
            outgoing.transform = CGAffineTransform(translationX: 0, y: upward ? -distance : distance)
            outgoing.alpha = 0
        }
        animator.addCompletion { _ in
            outgoing.removeFromSuperview()
        }
        animator.startAnimation()
    }

    private func install(_ label: UILabel) {
        label.font = font
        label.textColor = textColor
        label.textAlignment = textAlignment
        label.adjustsFontForContentSizeCategory = true
        label.isAccessibilityElement = false
        addSubview(label)
        label.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }
}

// MARK: - Marks and flags

/// The reachability mark next to a row's name: a still green dot with "online", or a quiet grey text.
final class AirReachView: UIView {
    private let dot = UIView()
    private let label = UILabel()
    private let stack = UIStackView()

    /// Whether the words may take more lines: under the name of a stacked row at the accessibility text
    /// sizes, where one line of them could be wider than the row. The dot then stands on the first line.
    var wraps = false {
        didSet {
            label.numberOfLines = wraps ? 0 : 1
            let resistance: UILayoutPriority = wraps ? .defaultHigh : .required
            label.setContentCompressionResistancePriority(resistance, for: .horizontal)
            setContentCompressionResistancePriority(resistance, for: .horizontal)
            stack.alignment = wraps ? .firstBaseline : .center
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false

        dot.layer.cornerRadius = KQSize.dot / 2
        dot.backgroundColor = KQColor.live
        label.font = KQFont.font(.caption)
        label.adjustsFontForContentSizeCategory = true

        stack.addArrangedSubview(dot)
        stack.addArrangedSubview(label)
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x6
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(KQSize.dot)
        }

        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
        label.setContentHuggingPriority(.required, for: .horizontal)
        label.setContentCompressionResistancePriority(.required, for: .horizontal)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(text: String, isLive: Bool) {
        label.text = text
        label.textColor = isLive ? KQColor.live : KQColor.ink3
        dot.isHidden = !isLive
        isHidden = text.isEmpty
    }
}

/// The flag of a row whose messages wait for the other side to come online. KHANDAQ (redesign v2, C02; on Android
/// air_row_transit): the kit's clock and the count in the colour of waiting, on the row's own ground; VoiceOver hears
/// "N in transit" in the row's words.
final class AirTransitFlag: UIView {
    private let icon = UIImageView(image: AirIcon.image("clock-3"))
    private let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false

        icon.tintColor = KQColor.transit
        icon.contentMode = .scaleAspectFit
        label.font = KQFont.tabular(KQFont.font(.caption, weight: 600))
        label.adjustsFontForContentSizeCategory = true
        label.textColor = KQColor.transit

        let stack = UIStackView(arrangedSubviews: [icon, label])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x4
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        // KHANDAQ (task 59): below required (airHideableWidth): the row's stack lays the flag out at no width while it
        // is hidden.
        icon.snp.makeConstraints {
            $0.width.equalTo(KQSize.iconSmall).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.iconSmall)
        }

        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(count: Int) {
        label.text = AirCountBadge.countText(count)
        airShowInStack(count > 0)
    }
}

/// A count on a round plate: the unread count of a row (on the accent, the kit's counter) or of a jump button (ink),
/// or the count inside a pill. KHANDAQ (redesign v2): the number in the kit's counter (KQTypeUse.counter), with tabular
/// figures.
final class AirCountBadge: UIView {
    enum Tone {
        case unread
        /// KHANDAQ (redesign v2, C02; on Android air_row_unread): the kit's counter of a row of the chat list,
        /// on-accent on the accent.
        case counter
        case pill
        case pillSelected
        case pillTransit
    }

    private let label = AirRollingLabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        label.font = KQFont.tabular(KQTypeScale.font(.counter))
        label.textAlignment = .center
        addSubview(label)
        label.snp.makeConstraints {
            $0.centerY.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x6)
            $0.trailing.equalToSuperview().offset(-KQSpace.x6)
        }
        snp.makeConstraints {
            $0.height.equalTo(KQSize.badge)
            // KHANDAQ (task 59): below required, so a stack that hides the count lays it out at no width.
            $0.width.greaterThanOrEqualTo(KQSize.badge).priority(UIView.airHideableWidth)
        }
        layer.cornerRadius = KQSize.badge / 2
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
        apply(.unread)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// KHANDAQ (redesign v2, C02): the count of a filter is the kit's (.filters small): on field-fill at the corners of
    /// a control, in the caption at 500, in the second ink, in the action colour on the chosen filter, the transit one
    /// in its own colours; the unread counts of a row and of a jump button stay round, in the counter.
    func apply(_ tone: Tone) {
        let inFilter = tone != .unread && tone != .counter
        layer.cornerRadius = inFilter ? KQRadius.control : KQSize.badge / 2
        label.font = KQFont.tabular(inFilter ? KQFont.font(.caption, weight: 500) : KQTypeScale.font(.counter))
        switch tone {
            case .unread:
                backgroundColor = KQColor.ink
                label.textColor = KQColor.onInk
            case .counter:
                backgroundColor = KQColor.accent
                label.textColor = KQColor.onAccent
            case .pill:
                backgroundColor = KQColor.fieldFill
                label.textColor = KQColor.ink2
            case .pillSelected:
                backgroundColor = KQColor.fieldFill
                label.textColor = KQColor.accent
            case .pillTransit:
                backgroundColor = KQColor.transitSoft
                label.textColor = KQColor.transit
        }
    }

    /// The words of the count shown, nil while none is.
    var countText: String? {
        return isHidden ? nil : label.text
    }

    func setCount(_ count: Int, animated: Bool) {
        let previous = AppDigits.integer(label.text) ?? 0
        // In the digits of the app's language (UX-1, CNT-10).
        label.setText(AirCountBadge.countText(count), animated: animated, upward: count > previous)
        airShowInStack(count > 0)
    }

    /// The words of a count: "99+" above 99 (`count_text()` of tools/chatlist-badges), in the digits of the language.
    static func countText(_ count: Int, language: String = AppLanguage.current) -> String {
        return count > 99 ? AppDigits.local("99+", language: language) : AppDigits.number(count, language: language)
    }
}

/// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §3): the `@` of a chat with unread mentions of us, next to its
/// unread count: a ring of `strong` in ink, badge by badge, no fill (`kq-at-flag` of the design system). No number.
final class AirAtFlag: UIView {
    private let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        label.text = "@"
        label.font = KQFont.font(.caption, weight: 600)
        label.textColor = KQColor.ink
        label.textAlignment = .center
        addSubview(label)
        label.snp.makeConstraints {
            $0.center.equalToSuperview()
        }
        // KHANDAQ (task 59): its width below required, so a stack that hides the flag lays it out at no width.
        snp.makeConstraints {
            $0.width.equalTo(KQSize.badge).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.badge)
        }
        layer.cornerRadius = KQSize.badge / 2
        // Circular, not the continuous corners a view's layer has: layer.render(in:), which draws the snapshots,
        // draws a border on continuous corners of half the side with straight ends past its circle.
        layer.cornerCurve = .circular
        layer.borderWidth = KQStroke.strong
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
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
        layer.borderColor = airCGColor(KQColor.ink)
    }
}

/// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §3, D3): the mark of new reactions to our messages: a disc of
/// `bubble-own`, the tint that says "ours", badge by badge, with the emoji of the newest in its middle. No number.
final class AirReactionDisc: UIView {
    private let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        backgroundColor = KQColor.bubbleOwn
        label.font = KQFont.font(.caption)
        label.textAlignment = .center
        label.adjustsFontSizeToFitWidth = true
        label.minimumScaleFactor = 0.6
        addSubview(label)
        label.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.width.lessThanOrEqualToSuperview().offset(-KQSpace.x2)
        }
        // KHANDAQ (task 59): its width below required, so a stack that hides the disc lays it out at no width.
        snp.makeConstraints {
            $0.width.equalTo(KQSize.badge).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.badge)
        }
        layer.cornerRadius = KQSize.badge / 2
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var emoji: String? {
        get {
            return label.text
        }
        set {
            label.text = newValue
        }
    }
}

// MARK: - Pills

/// A filter of the list with its count; the filters never change order. KHANDAQ (redesign v2, C02; on Android the
/// tabs of fcbc63c78): the kit's filter tab (.filters button), a target of 44 on no ground: its words in the label
/// size at 500, in the second ink, in the action colour while chosen, with the kit's rule (3) under them; its count on
/// field-fill (the transit one in its own colours). The name of the type and the identifiers (air.filter.<name>) stay
/// for the screens and the tests that look for them.
final class AirPillButton: UIControl {
    let filter: AirFilter

    private let titleLabel = UILabel()
    private let badge = AirCountBadge()
    /// The kit's rule under the words of the chosen filter, as wide as they are.
    private let underline = UIView()
    private let isTransit: Bool
    private var count = 0

    init(filter: AirFilter, title: String) {
        self.filter = filter
        self.isTransit = filter == .transit
        super.init(frame: .zero)

        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.filter.\(filter.accessibilityName)"

        titleLabel.text = title
        titleLabel.font = KQFont.font(.label, weight: 500)
        titleLabel.adjustsFontForContentSizeCategory = true

        let stack = UIStackView(arrangedSubviews: [titleLabel, badge])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x6
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x4)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4)
            $0.leading.trailing.equalToSuperview()
        }
        underline.backgroundColor = KQColor.accent
        underline.layer.cornerRadius = KQStroke.rule / 2
        underline.isUserInteractionEnabled = false
        addSubview(underline)
        underline.snp.makeConstraints {
            $0.leading.trailing.equalTo(titleLabel)
            $0.bottom.equalToSuperview()
            $0.height.equalTo(KQStroke.rule)
        }
        // A thumb's reach while its words fit; at the largest text sizes the tab grows with them instead of the words
        // standing out of it.
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            $0.height.equalTo(KQSize.targetIos).priority(.low)
        }

        badge.setCount(0, animated: false)
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isSelected: Bool {
        didSet {
            apply()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.7 : 1
        }
    }

    func setCount(_ value: Int, animated: Bool) {
        count = value
        badge.setCount(value, animated: animated)
        updateAccessibility()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        apply()
    }

    private func apply() {
        backgroundColor = .clear
        titleLabel.textColor = isSelected ? KQColor.accent : KQColor.ink2
        underline.isHidden = !isSelected
        if isTransit {
            badge.apply(.pillTransit)
        }
        else {
            badge.apply(isSelected ? .pillSelected : .pill)
        }
        updateAccessibility()
    }

    private func updateAccessibility() {
        accessibilityLabel = titleLabel.text
        accessibilityValue = count > 0 ? AppDigits.number(count) : nil
        if isSelected {
            accessibilityTraits = UIAccessibilityTraitButton | UIAccessibilityTraitSelected
        }
        else {
            accessibilityTraits = UIAccessibilityTraitButton
        }
    }
}

// MARK: - Buttons

/// The design-system button of the kit v2 (redesign, 16.12.2026): 50 high, iOS button corners, no line.
/// - `normal`: tinted, a plate one step off the ground it stands on (paper on the page, the page's ground on paper),
///   ink words and the glyph in the action colour;
/// - `ink`: the one main action, the action colour with its own label colour (the name stays for the callers);
/// - `danger`: an action that removes something, red words on the tinted plate;
/// - `dangerFill`: the verb of a confirmation that removes something, red with the action label colour.
/// Pressed, it fades to 72 % (the kit's press); a disabled button sinks and greys, as .kq-btn:disabled does.
final class AirButton: UIControl {
    enum Style {
        case normal
        case ink
        case danger
        case dangerFill
    }

    /// The height of the kit's action button on a page (.id-act, min-block-size 50).
    static let height: CGFloat = KQSize.pageButton
    /// The opacity of a pressed button (the kit's press).
    static let pressedAlpha: CGFloat = 0.72

    private let style: Style
    private let iconView = UIImageView()
    private let titleLabel = UILabel()
    private let busyDot = UIView()
    private var restingTitle: String
    /// Keeps the busy words clear of the dot; on only while busy, so resting words stay centred.
    private var busyRoom: Constraint?

    /// While true the button says what is happening next to a still dot and takes no taps (busy).
    private(set) var isBusy = false

    /// KHANDAQ (redesign v2, C08): the glyph gives its room to the words where, beside it, they would be cut even at
    /// their smallest (a long answer of the request card on the narrowest phone, Decline in Russian at 320); off, the glyph
    /// always shows.
    var yieldsIconToWords = false {
        didSet {
            setNeedsLayout()
        }
    }

    init(style: Style, title: String, icon: String? = nil) {
        self.style = style
        self.restingTitle = title
        super.init(frame: .zero)

        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title

        layer.cornerRadius = KQRadius.buttonIos
        layer.cornerCurve = .continuous

        titleLabel.text = title
        titleLabel.font = KQTypeScale.font(.button)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textAlignment = .center
        titleLabel.numberOfLines = 1
        titleLabel.adjustsFontSizeToFitWidth = true
        titleLabel.minimumScaleFactor = 0.8

        iconView.image = icon.flatMap { AirIcon.image($0) }
        iconView.contentMode = .scaleAspectFit
        iconView.isHidden = icon == nil

        let stack = UIStackView(arrangedSubviews: [iconView, titleLabel])
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x16)
            // Words taller than the 44 point target (the accessibility text sizes) make the button
            // taller instead of standing over its edges.
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x8).priority(999.0)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x8).priority(999.0)
        }
        iconView.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirButton.height)
        }
        applyTitleLines()

        busyDot.isUserInteractionEnabled = false
        busyDot.isHidden = true
        busyDot.layer.cornerRadius = KQSize.dot / 2
        addSubview(busyDot)
        busyDot.snp.makeConstraints {
            $0.centerY.equalToSuperview()
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.size.equalTo(KQSize.dot)
        }
        stack.snp.makeConstraints {
            busyRoom = $0.trailing.lessThanOrEqualTo(busyDot.snp.leading).offset(-KQSpace.x8).constraint
        }
        busyRoom?.deactivate()

        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            apply()
        }
    }

    override var isEnabled: Bool {
        didSet {
            apply()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        yieldIconIfCramped()
    }

    /// yieldsIconToWords: the glyph hides while the words on their one line, shrunk as far as they may, would not fit
    /// beside it, and shows again once they do. Where the words wrap (the accessibility text sizes) it stays.
    private func yieldIconIfCramped() {
        guard iconView.image != nil else {
            return
        }
        var hide = false
        if yieldsIconToWords, titleLabel.numberOfLines == 1, bounds.width > 0 {
            let words = (titleLabel.text ?? "") as NSString
            let needed = words.size(withAttributes: [NSAttributedStringKey.font: titleLabel.font as Any]).width
                * titleLabel.minimumScaleFactor
            hide = needed > bounds.width - 2 * KQSpace.x16 - KQSize.icon - KQSpace.x8
        }
        if iconView.isHidden != hide {
            iconView.isHidden = hide
            setNeedsLayout()
        }
    }

    /// For a reused button whose words change (a request card that turns into an invitation).
    func setTitle(_ title: String) {
        restingTitle = title
        guard !isBusy else {
            return
        }
        titleLabel.text = title
        accessibilityLabel = title
    }

    /// Busy (.kq-btn.is-busy): `words` say what is happening ("Creating the profile") and a still dot
    /// stands at the end; nothing moves without end. nil gives the button its own words back.
    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirStepKit.setBusy): VoiceOver hears the words as they
    /// come or change, once, after what it says: it does not read a new name of the button under its focus, and the
    /// work can start from a field. The same words again, as a profile that opens after its password was checked under
    /// them, are not said twice. Through the lock's gate (SpokenGate), as everything said by itself.
    func setBusy(_ words: String?) {
        let says = words.map { !isBusy || $0 != accessibilityLabel } ?? false
        isBusy = words != nil
        titleLabel.text = words ?? restingTitle
        accessibilityLabel = words ?? restingTitle
        busyDot.isHidden = !isBusy
        if isBusy {
            busyRoom?.activate()
        }
        else {
            busyRoom?.deactivate()
        }
        isUserInteractionEnabled = !isBusy
        apply()
        if says, let words = words {
            SpokenGate.say(words, from: self, queued: true, still: { [weak self] in
                self?.isBusy == true && self?.accessibilityLabel == words
            })
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            applyTitleLines()
        }
        apply()
    }

    /// A tinted plate takes its colour from the ground it stands on, known once it is placed.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        apply()
    }

    /// The plate of a tinted button: the page's ground on paper (a surface or a raised plate), paper anywhere else,
    /// from the nearest view behind it that has a colour.
    func tintedPlate() -> UIColor {
        return AirKit.standsOnPaper(self) ? KQColor.bg : KQColor.surface
    }

    /// One line, a little smaller when it is long; at the accessibility text sizes the words wrap
    /// whole onto more lines instead, so none is cut.
    private func applyTitleLines() {
        let wraps = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        titleLabel.numberOfLines = wraps ? 0 : 1
        titleLabel.lineBreakMode = wraps ? .byWordWrapping : .byTruncatingTail
    }

    /// KHANDAQ (inbox #182, 19.12.2026): a button that turns something on and off (Brightness of a full-screen code) is
    /// selected while it is on, which VoiceOver says as it says a switch's state.
    override var isSelected: Bool {
        didSet {
            apply()
        }
    }

    private func apply() {
        // The traits were set by hand, so UIKit no longer adds "dimmed" for a disabled control itself, nor "selected".
        var traits = isEnabled ? UIAccessibilityTraitButton : UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
        if isSelected {
            traits |= UIAccessibilityTraitSelected
        }
        accessibilityTraits = traits
        alpha = isEnabled && isHighlighted ? AirButton.pressedAlpha : 1
        guard isEnabled else {
            backgroundColor = KQColor.sunken
            titleLabel.textColor = KQColor.ink3
            iconView.tintColor = KQColor.ink3
            busyDot.backgroundColor = titleLabel.textColor
            return
        }
        switch style {
            case .normal:
                backgroundColor = tintedPlate()
                titleLabel.textColor = KQColor.ink
                iconView.tintColor = KQColor.accent
            case .danger:
                backgroundColor = tintedPlate()
                titleLabel.textColor = KQColor.danger
                iconView.tintColor = KQColor.danger
            case .ink:
                backgroundColor = KQColor.accent
                titleLabel.textColor = KQColor.onAccent
                iconView.tintColor = KQColor.onAccent
            case .dangerFill:
                backgroundColor = KQColor.danger
                titleLabel.textColor = KQColor.onAccent
                iconView.tintColor = KQColor.onAccent
        }
        busyDot.backgroundColor = titleLabel.textColor
    }
}

/// A bare icon button: a 20 point glyph (`glyphSide`) in a 44 point target, grey until pressed.
final class AirIconButton: UIControl {
    private let iconView = UIImageView()
    private var iconSide: Constraint?
    /// The dot of setMark, made the first time it shows.
    private var mark: UIView?

    init(icon: String, label: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = label

        layer.cornerRadius = KQRadius.control
        iconView.image = AirIcon.image(icon)
        iconView.contentMode = .scaleAspectFit
        iconView.tintColor = KQColor.ink2
        iconView.isUserInteractionEnabled = false
        addSubview(iconView)
        iconView.snp.makeConstraints {
            $0.center.equalToSuperview()
            iconSide = $0.size.equalTo(KQSize.icon).constraint
        }
        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        // At the accessibility text sizes the glyph of 20 points stands beside text many times larger: a
        // long press shows it and its name large.
        AirLargeContent.show(on: self, title: label, image: iconView.image)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The Large Content Viewer names the button as VoiceOver does, also after the name changes with a state.
    override var accessibilityLabel: String? {
        didSet {
            largeContentTitle = accessibilityLabel
        }
    }

    /// In the header of a conversation the button is a view of a bar item, and the bar shows the viewer.
    override func didMoveToSuperview() {
        super.didMoveToSuperview()
        AirLargeContent.placeInteraction(on: self)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        AirLargeContent.placeInteraction(on: self)
    }

    /// The glyph grows with the text at the accessibility sizes, to 28 points in the 44 point target that
    /// stays; at the other sizes it keeps its 20, so nothing moves. For a button beside text of the body
    /// size: the paperclip in the field.
    var growsWithText = false {
        didSet {
            updateIconSide()
        }
    }

    /// The side of the glyph below the accessibility sizes: the kit's 20 (icon), or the composer's 22
    /// (icon-composer, task 42) for its paperclip and smile.
    var glyphSide: CGFloat = KQSize.icon {
        didSet {
            updateIconSide()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            updateIconSide()
        }
    }

    private func updateIconSide() {
        let grown = growsWithText && traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        iconSide?.update(offset: grown ? AirLargeContent.grownGlyph : glyphSide)
    }

    /// KHANDAQ (task 56, APP-15 level 2b): a button of the top of Chats, which stands on a person's bars where they are
    /// set: pressed, its plate `bar-selected` and its glyph `bar-on-selected`; without bars `selected` and ink.
    var standsOnBar = false

    /// The colour of the glyph at rest: grey, or the colour of a state (live media on, video coming in).
    var restingTint: UIColor = KQColor.ink2 {
        didSet {
            if !isHighlighted {
                iconView.tintColor = restingTint
            }
        }
    }

    /// For a button whose glyph follows its state.
    func setIcon(_ name: String) {
        iconView.image = AirIcon.image(name)
        largeContentImage = iconView.image
    }

    /// For a glyph drawn from one of the sprite: the chevron up of the steps of a search (ChatSearchStepperBar).
    func setIcon(image: UIImage?) {
        iconView.image = image
        largeContentImage = image
    }

    /// KHANDAQ (task 15; redesign v2: in the action colour): a still dot at the top trailing corner of the glyph, for
    /// something that waits behind the button (a new version of the app, behind Settings). VoiceOver hears `words` as
    /// the button's value.
    func setMark(_ shown: Bool, words: String? = nil) {
        if shown && mark == nil {
            let dot = UIView()
            dot.isUserInteractionEnabled = false
            dot.backgroundColor = KQColor.accent
            dot.layer.cornerRadius = KQSize.dot / 2
            dot.accessibilityIdentifier = "air.iconButton.mark"
            addSubview(dot)
            dot.snp.makeConstraints {
                $0.size.equalTo(KQSize.dot)
                $0.centerX.equalTo(iconView.snp.trailing)
                $0.centerY.equalTo(iconView.snp.top)
            }
            mark = dot
        }
        mark?.isHidden = !shown
        accessibilityValue = shown ? words : nil
    }

    override var isHighlighted: Bool {
        didSet {
            let plate = standsOnBar ? KQColor.bar(.barSelected, or: KQColor.selected) : KQColor.selected
            let glyph = standsOnBar ? KQColor.bar(.barOnSelected, or: KQColor.ink) : KQColor.ink
            backgroundColor = isHighlighted ? plate : .clear
            iconView.tintColor = isHighlighted ? glyph : restingTint
        }
    }

    /// Disabled like .kq-send:disabled: the same icon at 40 percent, and VoiceOver says so.
    override var isEnabled: Bool {
        didSet {
            alpha = isEnabled ? 1 : 0.4
            accessibilityTraits = isEnabled ? UIAccessibilityTraitButton : UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
        }
    }
}

/// KHANDAQ (TF 143033): a button of a navigation bar as a plain bar item: the glyph of the design system, 20 points,
/// grey at rest, with the button's name as its title. From iOS 26 a navigation bar moves the items it has no room for
/// into a menu behind "⋯", and a menu shows an item by its title and image and runs its action. The buttons of the
/// conversations' headers were custom views (AirIconButton), which such a menu cannot show: on a phone that draws the
/// iOS 26 bar the header of a group read "search, ⋯" and the "⋯" did nothing. The bar draws the glyph; the title is
/// for that menu, VoiceOver and the Large Content Viewer, which the bar gives its own items.
enum AirBarItem {
    static func make(icon: String, label: String, identifier: String, target: AnyObject, action: Selector) -> UIBarButtonItem {
        let item = UIBarButtonItem(image: AirIcon.image(icon, side: KQSize.icon), style: .plain, target: target, action: action)
        item.title = label
        item.accessibilityLabel = label
        item.accessibilityIdentifier = identifier
        // KHANDAQ (task 56, APP-15 level 2b): the bar's tint, bar-ink-2 on a person's bars.
        item.tintColor = ThemeChrome.barTint
        return item
    }

    /// KHANDAQ (redesign v2, the kit's chat and group headers): "More" (⋯) of a conversation's header, a plain bar item
    /// with the kit's ellipsis that opens a menu. The menu is made each time it opens (`entries`), so its items say what
    /// the buttons they stand for say at that moment: dimmed while such a button is disabled, the title of its state.
    static func more(identifier: String, entries: @escaping () -> [UIMenuElement]) -> UIBarButtonItem {
        let label = String(localized: "air_you_more")
        let deferred = UIDeferredMenuElement.uncached { completion in
            completion(entries())
        }
        let item = UIBarButtonItem(image: AirIcon.image("more", side: KQSize.icon), menu: UIMenu(title: "", children: [deferred]))
        item.title = label
        item.accessibilityLabel = label
        item.accessibilityIdentifier = identifier
        item.tintColor = ThemeChrome.barTint
        return item
    }

    /// The entry of `item` (a button made with make, not on the bar) in the menu of `more`: its title, glyph and
    /// identifier, dimmed while the item is disabled, checked while `isOn`; choosing it sends the item's action, as a
    /// press of the button did.
    static func menuAction(for item: UIBarButtonItem, isOn: Bool = false) -> UIAction {
        let action = UIAction(title: item.title ?? "", image: item.image,
                              attributes: item.isEnabled ? [] : [.disabled], state: isOn ? .on : .off) { [weak item] _ in
            guard let item = item, let selector = item.action else {
                return
            }
            UIApplication.shared.sendAction(selector, to: item.target, from: item, for: nil)
        }
        action.accessibilityIdentifier = item.accessibilityIdentifier
        return action
    }
}

/// KHANDAQ (iOS 27, 19.12.2026, main): the actions at the end of a conversation's header (the call, "⋯", the live video
/// of a group) drawn on the bar itself. The bar of iOS 27 stands its own items 16 from its edge and further apart than the
/// kit's toolbar (its last action 6 from the edge, the actions side by side), and neither the bar nor an item has a
/// setting that moves them; a custom item of the title runs no further than 372 points on 402 and takes no touch past
/// its frame. So each action is a button of a 44 point target with the glyph of its item, the buttons side by side from
/// the end, the last 6 from the edge (KhandaqNavigationBar places the view, mirrored right to left). The items stay the
/// model: their glyph, tint, enabled state, words for VoiceOver and the Large Content Viewer, and their action or their
/// menu (the menu of "⋯" opens as the bar's item opened it, as its first action) are the buttons', followed as they
/// change. VoiceOver reads the buttons after the title, in the order they stand from the start of the bar.
final class AirHeaderActions: UIView {
    /// The items the buttons stand for, items[0] at the end of the bar (as rightBarButtonItems).
    let items: [UIBarButtonItem]
    /// The buttons, buttons[i] for items[i].
    let buttons: [UIButton]
    private var watches: [NSKeyValueObservation] = []

    /// The width of the targets side by side.
    var preferredWidth: CGFloat {
        return CGFloat(items.count) * KQSize.targetIos
    }

    init(items: [UIBarButtonItem]) {
        self.items = items
        buttons = items.map { _ in UIButton(type: .system) }
        super.init(frame: .zero)
        accessibilityIdentifier = "air.header.actions"
        for (item, button) in zip(items, buttons) {
            button.addTarget(self, action: #selector(pressed(_:)), for: .primaryActionTriggered)
            // UIKit makes a button an element only while an assistive technology runs (MenuAccessibilityTests).
            button.isAccessibilityElement = true
            addSubview(button)
            follow(item, on: button)
            let followed: (UIBarButtonItem) -> Void = { [weak self] item in
                self?.follow(item)
            }
            watches += [
                item.observe(\.isEnabled) { item, _ in followed(item) },
                item.observe(\.image) { item, _ in followed(item) },
                item.observe(\.title) { item, _ in followed(item) },
                item.observe(\.tintColor) { item, _ in followed(item) },
                item.observe(\.accessibilityLabel) { item, _ in followed(item) },
                item.observe(\.accessibilityValue) { item, _ in followed(item) },
                item.observe(\.menu) { item, _ in followed(item) },
            ]
        }
        // From the start of the bar, as they stand and are read: the item at the end last.
        accessibilityElements = Array(buttons.reversed())
        // At the accessibility text sizes a long press shows the button under the finger large and a lift on it does
        // what a tap does, as the bar's viewer does for its items. That viewer shows the views of the bar's items
        // only: for these buttons, drawn on the bar beside them, it showed nothing and a lift on "⋯" opened no menu.
        // With a viewer of their own they show their glyph and words, a lift on "⋯" opens its menu, and the bar's
        // viewer still shows the title (iOS 27.2 at the largest text, window ihfc, 20.12.2026). AirLargeContent keeps
        // views inside the bar's items without one.
        addInteraction(UILargeContentViewerInteraction(delegate: self))
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The button of `item` as `item` is now.
    private func follow(_ item: UIBarButtonItem) {
        guard let index = items.firstIndex(where: { $0 === item }) else {
            return
        }
        follow(item, on: buttons[index])
    }

    private func follow(_ item: UIBarButtonItem, on button: UIButton) {
        button.setImage(item.image, for: .normal)
        button.tintColor = item.tintColor ?? ThemeChrome.barTint
        button.isEnabled = item.isEnabled
        let words = item.accessibilityLabel ?? item.title
        button.accessibilityLabel = words
        button.accessibilityValue = item.accessibilityValue
        button.accessibilityIdentifier = item.accessibilityIdentifier
        button.showsLargeContentViewer = true
        button.largeContentTitle = item.title ?? words
        button.largeContentImage = item.image
        button.scalesLargeContentImage = true
        button.menu = item.menu
        button.showsMenuAsPrimaryAction = item.menu != nil
        button.isPointerInteractionEnabled = true
    }

    /// A tap on a button sends the action of its item, as a tap on the bar's item did; a button with a menu opens it.
    @objc private func pressed(_ button: UIButton) {
        guard let index = buttons.firstIndex(of: button) else {
            return
        }
        let item = items[index]
        guard item.menu == nil, let action = item.action else {
            return
        }
        UIApplication.shared.sendAction(action, to: item.target, from: item, for: nil)
    }

    /// Right to left the buttons stand mirrored, as the view is given its direction (AppLanguage: as it comes into a
    /// window); one given later lays them out again, as the bar only moves the view, which keeps its size.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let side = KQSize.targetIos
        for (index, button) in buttons.enumerated() {
            // items[0] at the end of the bar: at the right, at the left right to left.
            let fromEnd = CGFloat(index + 1) * side
            let x = rightToLeft ? CGFloat(index) * side : bounds.width - fromEnd
            button.frame = CGRect(x: x, y: (bounds.height - side) / 2, width: side, height: side)
        }
    }
}

extension AirHeaderActions: UILargeContentViewerInteractionDelegate {
    /// A lift on a button in the viewer does what a tap does: "⋯" opens its menu, another button sends its item's
    /// action; a disabled one does nothing.
    func largeContentViewerInteraction(_ interaction: UILargeContentViewerInteraction,
                                       didEndOn item: UILargeContentViewerItem?, at point: CGPoint) {
        guard let button = item as? UIButton, buttons.contains(button), button.isEnabled else {
            return
        }
        if button.showsMenuAsPrimaryAction {
            if #available(iOS 17.4, *) {
                button.performPrimaryAction()
            }
            return
        }
        pressed(button)
    }
}

/// KHANDAQ (0.2.56, owner request): kq-play, the round button of a voice note, as in Telegram and as
/// AirPlayButton on the desktop: a disc with a play triangle, or two bars while the note plays. Its
/// words (Listen, Pause) are not drawn: they are its accessibility label. The disc is 36 points in a 44
/// point target and stands at the leading edge of it, level with the words of the entry above; the target
/// reaches past the disc toward the wave. Media controls keep their direction in a right-to-left layout,
/// so the glyph is never mirrored.
final class AirPlayButton: UIControl {
    /// The bubble the button stands in (owner, 01.12.2026, bubbles): an ink mark on its plate.
    var fill = AirBubbleFill.other {
        didSet {
            if fill != oldValue {
                setNeedsDisplay()
            }
        }
    }

    /// Two bars while the note plays, the triangle otherwise.
    var isPlaying = false {
        didSet {
            if isPlaying != oldValue {
                setNeedsDisplay()
            }
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
        snp.makeConstraints {
            $0.size.equalTo(AirPlayGlyph.side)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            setNeedsDisplay()
        }
    }

    /// Disabled (a note that is not on this device): a grey mark, and VoiceOver says so.
    override var isEnabled: Bool {
        didSet {
            accessibilityTraits = isEnabled ? UIAccessibilityTraitButton : UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
            setNeedsDisplay()
        }
    }

    /// The disc stands at the leading edge, so a new direction draws it again: the bounds keep their size,
    /// and nothing else would.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            setNeedsDisplay()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        let disc = AirPlayGlyph.disc(in: bounds, isRightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
        AirPlayGlyph.discColor(on: fill, pressed: isEnabled && isHighlighted, enabled: isEnabled).setFill()
        UIBezierPath(ovalIn: disc).fill()

        let mark = AirPlayGlyph.markColor(on: fill, enabled: isEnabled)
        mark.setFill()
        if isPlaying {
            for bar in AirPlayGlyph.pauseBars(in: disc) {
                UIBezierPath(roundedRect: bar, cornerRadius: bar.width / 2).fill()
            }
            return
        }
        let corners = AirPlayGlyph.playTriangle(in: disc)
        let triangle = UIBezierPath()
        triangle.move(to: corners[0])
        corners.dropFirst().forEach { triangle.addLine(to: $0) }
        triangle.close()
        // The stroke rounds the corners.
        triangle.lineWidth = AirPlayGlyph.triangleStroke(in: disc)
        triangle.lineJoinStyle = .round
        triangle.lineCapStyle = .round
        mark.setStroke()
        triangle.fill()
        triangle.stroke()
    }
}

/// The geometry and colours of AirPlayButton apart from drawing, so they can be tested: the numbers of
/// AirPlayButton on the desktop (airwidgets.cpp), drawn for the 36 point disc and scaled with it.
enum AirPlayGlyph {
    /// KHANDAQ (redesign v2, C05 voice): the disc of Play of a voice note, the kit's voice-play (48).
    static let side: CGFloat = KQSize.voicePlay

    /// Where the disc stands in the button: 48 points or as large as the button allows, halfway up, at
    /// the leading edge (the right one in a right-to-left layout).
    static func disc(in bounds: CGRect, isRightToLeft: Bool) -> CGRect {
        let side = min(AirPlayGlyph.side, bounds.width, bounds.height)
        let x = isRightToLeft ? bounds.maxX - side : bounds.minX
        return CGRect(x: x, y: bounds.midY - side / 2, width: side, height: side)
    }

    /// The corners of the play triangle, 11 by 13 at 36 points, pointing to the right in every layout. It
    /// stands 1.5 past the centre: its weight sits in its left half, so a triangle centred by its box looks
    /// off to the left.
    static func playTriangle(in disc: CGRect) -> [CGPoint] {
        let unit = disc.width / KQSize.control
        let width = 11 * unit
        let height = 13 * unit
        let left = disc.midX - width / 2 + 1.5 * unit
        return [CGPoint(x: left, y: disc.midY - height / 2),
                CGPoint(x: left + width, y: disc.midY),
                CGPoint(x: left, y: disc.midY + height / 2)]
    }

    /// The stroke that rounds the corners of the triangle: 2 at 36 points.
    static func triangleStroke(in disc: CGRect) -> CGFloat {
        return 2 * disc.width / KQSize.control
    }

    /// The two bars of pause, 3.5 by 12 at 36 points and 4 apart about the centre; their ends are round.
    static func pauseBars(in disc: CGRect) -> [CGRect] {
        let unit = disc.width / KQSize.control
        let width = 3.5 * unit
        let height = 12 * unit
        let gap = 4 * unit
        let top = disc.midY - height / 2
        return [CGRect(x: disc.midX - gap / 2 - width, y: top, width: width, height: height),
                CGRect(x: disc.midX + gap / 2, y: top, width: width, height: height)]
    }

    /// KHANDAQ (redesign v2, C05 voice): the disc filled in the action colour, at 72 % under the finger (the kit's
    /// press); a note that cannot play keeps the plate of its bubble.
    static func discColor(on fill: AirBubbleFill, pressed: Bool, enabled: Bool = true) -> UIColor {
        guard enabled else {
            return fill.plate
        }
        return pressed ? KQColor.accent.withAlphaComponent(AirButton.pressedAlpha) : KQColor.accent
    }

    /// The triangle or the bars: the action's label colour on the disc, the bubble's meta for a note that cannot play.
    static func markColor(on fill: AirBubbleFill, enabled: Bool) -> UIColor {
        return enabled ? KQColor.onAccent : fill.meta
    }
}

// MARK: - Command line

/// "Find a chat or paste an ID": one field for search and for adding a person. KHANDAQ (redesign v2, C02; on Android
/// the list's AirQueryField, 87fe7eca4): the kit's search field (AirSearchField: its plate, the glyph and the hint in
/// the second ink, the X once there are words), with Scan QR at its end while it is empty when the screen gives it
/// (onScan). The words are taken as an ID or a key may be: no capitals, suggestions or smart punctuation.
final class AirCommandField: UIView {
    let field = AirSearchField(placeholder: String(localized: "air_command_placeholder"))

    var textField: UITextField {
        return field.textField
    }

    var onTextChange: ((String) -> Void)?
    var onReturn: ((String) -> Void)?
    var onFocusChange: ((Bool) -> Void)?
    /// Scan QR at the end of the empty field (air_nc_scan); nil leaves it out.
    var onScan: (() -> Void)? {
        didSet {
            guard let scan = onScan else {
                field.removeAction()
                return
            }
            field.setAction(glyph: "scan-qr-code", label: String(localized: "air_nc_scan"),
                            identifier: "air.command.scan", onTap: scan)
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        addSubview(field)
        field.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        let words = field.textField
        words.autocapitalizationType = .none
        words.smartDashesType = .no
        words.smartQuotesType = .no
        words.smartInsertDeleteType = .no
        words.enablesReturnKeyAutomatically = true
        words.accessibilityIdentifier = "air.command"
        field.onChange = { [weak self] _ in
            self?.reportChange()
        }
        field.onReturn = { [weak self] words in
            self?.onReturn?(words)
        }
        field.onFocusChange = { [weak self] focused in
            self?.onFocusChange?(focused)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Setting it does not call `onTextChange`: the caller already knows what it wrote.
    var text: String {
        get {
            return field.text
        }
        set {
            field.text = newValue
            reportedText = newValue
        }
    }

    /// The last text handed to `onTextChange`, so the X and `.editingChanged` never report the same value twice.
    private var reportedText = ""

    private func reportChange() {
        let current = text
        guard current != reportedText else {
            return
        }
        reportedText = current
        onTextChange?(current)
    }
}

// MARK: - The "you" block

/// Your photo at the end of the top bar of Chats, with the dot of your node while it is online (direct or through a
/// relay). KHANDAQ (redesign v2, C02, the kit's .word; on Android air_you, 81cd6619a): it opens "You" (My profile),
/// which grows out of it (AirYouTransition). Your name and the state of your node left the bar for the profile card at
/// the top of Settings (E4); VoiceOver still hears them here, and has the Network screen as an action of the photo,
/// as Network stays a tap away on the band of no network and in Settings. One target of 44, the photo of 34 in it.
final class AirSelfView: UIControl {
    /// The side of the photo in the bar (the kit's small face).
    static let photoSide: CGFloat = 34

    /// The Network screen was asked for (the VoiceOver action of the photo).
    var onNetworkTap: (() -> Void)?

    private let tile = AirTileView(side: AirSelfView.photoSide, initialsFont: KQFont.unscaled(.caption, weight: 600),
                                   cornerRadius: AirSelfView.photoSide * KQRatio.avatarCorner)
    /// The dot of your node while it is online, ringed in the bar's surface. KHANDAQ (task 56, APP-15 level 2b): on a
    /// person's bars the bar's live colour cut into the bar, and your tile in the bar's accent
    /// (AirTileView.standsOnBar).
    private let onlineDot = AirOnlineDot(ring: KQColor.bar(.bar, or: KQColor.surface), dot: KQSize.dot,
                                         fill: KQColor.bar(.barLive, or: KQColor.liveDot))
    private var name = ""
    private var network: AirNetworkState = .connecting

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.you"
        accessibilityHint = String(localized: "air_you_hint")
        accessibilityCustomActions = [UIAccessibilityCustomAction(name: String(localized: "air_settings_network")) { [weak self] _ in
            self?.onNetworkTap?()
            return true
        }]

        tile.isUserInteractionEnabled = false
        tile.standsOnBar = true
        onlineDot.isUserInteractionEnabled = false
        addSubview(tile)
        addSubview(onlineDot)

        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        tile.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(AirSelfView.photoSide)
        }
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }

        setNetwork(.connecting, animated: false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether the header stacks its parts at this text size: never since the redesign v2, where the bar holds the
    /// brand at its own size and three targets of 44. Kept for the callers that ask.
    static func stacks(_ traits: UITraitCollection) -> Bool {
        return false
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    /// Your tile: "You" grows out of it (AirYouTransition).
    var tileView: UIView {
        return tile
    }

    /// Whether the dot of your node shows: while it is online.
    var showsOnlineDot: Bool {
        return !onlineDot.isHidden
    }

    func configure(name: String, photo: UIImage?) {
        self.name = name.isEmpty ? String(localized: "air_you") : name
        tile.configure(style: .me(initials: AirInitials.from(self.name)), photo: photo)
        updateAccessibility()
    }

    func setNetwork(_ state: AirNetworkState, animated: Bool) {
        network = state
        let live = state == .direct || state == .relay
        let change = {
            self.onlineDot.alpha = live ? 1 : 0
        }
        onlineDot.isHidden = false
        if animated && window != nil {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.state), animations: change) { _ in
                self.onlineDot.isHidden = !live
            }
        }
        else {
            change()
            onlineDot.isHidden = !live
        }
        updateAccessibility()
    }

    /// The words of the state of your node, as the line under your name said them (air_net_*).
    static func networkWords(_ state: AirNetworkState) -> String {
        switch state {
            case .direct:
                return String(localized: "air_net_direct")
            case .relay:
                return String(localized: "air_net_relay")
            case .connecting:
                return String(localized: "air_net_connecting")
            case .restricted:
                return String(localized: "air_net_restricted")
            case .offline:
                return String(localized: "air_net_offline")
        }
    }

    /// "You", then your name isolated (UX-1, CNT-09).
    static func spokenYou(_ name: String, join: SpokenJoin = .current) -> String {
        return [String(localized: "air_you"), NameDisplay.spokenName(name)].filter { !$0.isEmpty }
            .joined(separator: join.parts)
    }

    private func updateAccessibility() {
        accessibilityLabel = [AirSelfView.spokenYou(name), AirSelfView.networkWords(network)]
            .joined(separator: SpokenJoin.current.parts)
    }
}

// MARK: - The band of no network

/// KHANDAQ (0.2.57, SPEC-network part 2): the band above the header of the chat list (redesign v2, C02) and under
/// the header of a conversation. It comes once the device has had no network for 3 s, says Connecting while our node
/// gets online again and Back online for a moment, then slides away (AirNetworkNotice). It pushes the
/// content down and covers nothing; it makes no sound, and a screen reader hears its title once each time
/// it comes, once it is open. The line under the name and the hint under the field say what they always
/// said. The tokens of the band on the desktop: the sunken ground over a line rule, label and caption
/// text, a 20-point icon.
/// KHANDAQ (redesign v2, C02; on Android 4602bd72f): the kit's .netstrip: on the sunken ground over a hairline, 10
/// above and below its words and 16 at the sides, the icon at 20 with 10 to the words, the words one paragraph in the
/// caption size: the title strong in ink, the line after it in the second ink. KHANDAQ (redesign v2, C02; on Android a
/// tap on the connection banner): a tap opens the Network screen, since the line under your name left the top bar.
final class AirNetworkBandView: UIView {
    /// KHANDAQ (APP-13 i2, docs/SPOKEN.md section 5): what the band tells a screen reader goes through here; the tests
    /// listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    /// Whether Reduce Motion is on, as the band reads it; the tests set it.
    static var reduceMotion: () -> Bool = { UIAccessibilityIsReduceMotionEnabled() }

    /// The bands whose title a lock held back: each says it once the last lock goes, if it still shows.
    private static let waiting = NSHashTable<AirNetworkBandView>.weakObjects()

    private static let lockWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: .khandaqLockCoverDidChange, object: nil, queue: nil) { _ in
        AirNetworkBandView.sayHeldTitles()
    }

    /// A tap on the band; with it set the band is a button for VoiceOver.
    var onTap: (() -> Void)? {
        didSet {
            accessibilityTraits = onTap == nil ? UIAccessibilityTraitStaticText : UIAccessibilityTraitButton
            accessibilityHint = onTap == nil ? nil : String(localized: "air_net_hint")
        }
    }

    /// Lays out the screen the band stands in; the band calls it inside its own animation.
    var layoutHost: (() -> Void)?

    private(set) var phase: AirNetworkNoticePhase = .hidden

    /// KHANDAQ (QA 20.12.2026; on Android AirNoNetworkBand.setSavedNotes): the band of Saved Messages. Nothing there
    /// waits for the network, so with no network its line says the notes stay on this device; the words in sight
    /// change at once.
    var savedNotes = false {
        didSet {
            if savedNotes != oldValue, phase != .hidden {
                configureWords(for: phase)
            }
        }
    }

    private let content = UIView()
    private let icon = UIImageView()
    /// The title and the line, one paragraph (.netstrip b, span).
    private let wordsLabel = AirKit.label(.caption, color: KQColor.bar(.barInk2, or: KQColor.ink2), lines: 0)
    private var title = ""
    private var line: String?
    private let rule = UIView()
    /// Whether a screen reader is to hear the title once the band is open: it came, and this screen asked first.
    private var titleOwed = false
    /// Whether a lock held the title back: said once the last lock goes, if the band still shows.
    private var titleHeld = false
    /// One more each time the band comes or goes: the end of a way in says the title only if the band stayed.
    private var comings = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        // KHANDAQ (task 56, APP-15 level 2b): on a person's bars the band is a bar too, as the header it comes under:
        // its ground bar, its rule bar-line, its title bar-ink, its line and glyph bar-ink-2, Back online bar-live.
        backgroundColor = KQColor.bar(.bar, or: KQColor.sunken)
        // The words slide down from under the header as the band opens, rather than being squeezed.
        clipsToBounds = true
        isHidden = true
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitStaticText
        accessibilityIdentifier = "air.network.band"
        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(tapped)))
        icon.contentMode = .scaleAspectFit
        rule.backgroundColor = KQColor.bar(.barLine, or: KQColor.line)

        let words = wordsLabel
        content.addSubview(icon)
        content.addSubview(words)
        addSubview(content)
        addSubview(rule)

        content.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
            // Gives way while the stack folds the band, so the words keep their height and leave under the
            // header instead of being squeezed. Below the words' compression resistance (750): at 999 the
            // words gave way first, and mid-slide the title stood over the line. Above the stacks' pull to
            // no height (249), so the band open is as tall as its words.
            $0.top.equalToSuperview().priority(UILayoutPriority.defaultHigh.rawValue - 1)
        }
        icon.snp.makeConstraints {
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x16)
            // Level with the first line of the words.
            $0.centerY.equalTo(words.snp.top).offset(ceil(KQFont.lineHeight(.caption)) / 2)
            $0.size.equalTo(KQSize.icon)
        }
        words.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x10)
            $0.bottom.equalToSuperview().offset(-KQSpace.x10)
            $0.leading.equalTo(icon.snp.trailing).offset(KQSpace.x10)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        rule.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    @objc private func tapped() {
        onTap?()
    }

    override func accessibilityActivate() -> Bool {
        guard let onTap = onTap else {
            return false
        }
        onTap()
        return true
    }

    override func didMoveToSuperview() {
        super.didMoveToSuperview()
        // A stack lets go of the sides of a view it hides. Without these the band folded toward the width of
        // its words as well as its height on the way out, and came in from a narrow frame with the words cut
        // at the left. It keeps the stack's width; one step weaker than required, so it never fights the stack.
        guard let stack = superview as? UIStackView, stack.axis == .vertical else {
            return
        }
        snp.makeConstraints {
            $0.leading.trailing.equalToSuperview().priority(UILayoutPriority.required.rawValue - 1)
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
        }
    }

    /// Follows the notice. A screen reader hears the title once each time the band comes, from the first screen
    /// that has the band on it. KHANDAQ (APP-13 i2, docs/SPOKEN.md sections 4 and 5; Android AirNoNetworkBand): once
    /// the band is open, after what VoiceOver is saying, as the band of a message says its words once it came down; at
    /// once with Reduce Motion or with no motion, where the band is there at once. iOS has no live region: the band
    /// announces the words it shows by then, its title as it is then. A band that goes before it is open says nothing.
    /// Under a lock the title waits for the last lock to go (DESIGN-spaces.md 7.1), and is said then if the band still
    /// shows.
    func follow(_ notice: AirNetworkNotice, animated: Bool) {
        if phase == .hidden && notice.phase != .hidden {
            // Asked before the band opens: with no motion it is open at once.
            titleOwed = window != nil && notice.takeAnnouncement()
        }
        show(notice.phase, animated: animated)
    }

    /// Shows a phase. The band slides in and out with the layout of the screen; with Reduce Motion it is
    /// there or gone at once and its words fade.
    func show(_ next: AirNetworkNoticePhase, animated: Bool) {
        guard next != phase else {
            return
        }
        let previous = phase
        phase = next
        let moves = animated && window != nil
        let reduce = AirNetworkBandView.reduceMotion()

        if next == .hidden {
            // The words of the last phase leave with the band, and a title not said yet with them.
            comings += 1
            titleOwed = false
            titleHeld = false
            guard moves else {
                isHidden = true
                return
            }
            if reduce {
                UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: [.beginFromCurrentState], animations: {
                    self.content.alpha = 0
                }, completion: { _ in
                    guard self.phase == .hidden else {
                        return
                    }
                    self.isHidden = true
                    self.layoutHost?()
                    self.content.alpha = 1
                })
            }
            else {
                UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
                    self.isHidden = true
                    self.layoutHost?()
                }, completion: nil)
            }
            return
        }

        guard moves else {
            configureWords(for: next)
            content.alpha = 1
            isHidden = false
            opened()
            return
        }
        if previous == .hidden {
            configureWords(for: next)
            comings += 1
            let coming = comings
            if reduce {
                content.alpha = 0
                isHidden = false
                layoutHost?()
                UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: [.beginFromCurrentState], animations: {
                    self.content.alpha = 1
                }, completion: nil)
                // There at once, its words fading in: open.
                opened()
            }
            else {
                // The words take their place under the header first, so they come down whole.
                content.alpha = 1
                layoutIfNeeded()
                UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
                    self.isHidden = false
                    self.layoutHost?()
                }, completion: { [weak self] _ in
                    // Open, unless it went on its way.
                    guard let self = self, self.comings == coming else {
                        return
                    }
                    self.opened()
                })
            }
            return
        }
        // From one phase to the next the words cross-fade; the band takes the height of the new words, at
        // once with Reduce Motion.
        content.alpha = 1
        UIView.transition(with: content, duration: KQMotion.duration(KQMotion.state),
                          options: [.transitionCrossDissolve, .beginFromCurrentState, .allowUserInteraction],
                          animations: { self.configureWords(for: next) }, completion: nil)
        if reduce {
            layoutHost?()
        }
        else {
            UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
                self.layoutHost?()
            }, completion: nil)
        }
    }

    /// The band is open: its title, if a screen reader is owed it, after what VoiceOver is saying; under a lock, once
    /// the last lock goes.
    private func opened() {
        guard titleOwed else {
            return
        }
        titleOwed = false
        guard window != nil else {
            return
        }
        if PinAuthorizationCoordinator.isUnderLock(self) {
            _ = AirNetworkBandView.lockWatch
            titleHeld = true
            AirNetworkBandView.waiting.add(self)
            return
        }
        AirNetworkBandView.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(title))
    }

    /// The titles the bands held under a lock, each said once when no lock is up any more, by a band on the screen
    /// that still shows; its title as it is then.
    private static func sayHeldTitles() {
        guard !PinAuthorizationCoordinator.isLockScreenShown else {
            return
        }
        let bands = waiting.allObjects
        waiting.removeAllObjects()
        for band in bands where band.titleHeld {
            band.titleHeld = false
            if band.window != nil, band.phase != .hidden, !band.isHidden {
                post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(band.title))
            }
        }
    }

    private func configureWords(for phase: AirNetworkNoticePhase) {
        let title: String
        var line: String?
        let glyph: String
        var tint = KQColor.bar(.barInk2, or: KQColor.ink2)
        switch phase {
            case .hidden, .offline:
                title = String(localized: "air_net_band_offline")
                if savedNotes {
                    line = String(localized: "air_net_band_offline_line_saved")
                }
                else {
                    line = String(localized: "air_net_band_offline_line")
                }
                glyph = "wifi-off"
            case .connecting:
                title = String(localized: "air_net_band_connecting")
                glyph = "clock"
            case .backOnline:
                title = String(localized: "air_net_band_back")
                glyph = "check"
                tint = KQColor.bar(.barLive, or: KQColor.live)
        }
        self.title = title
        self.line = line
        icon.image = AirIcon.image(glyph)
        icon.tintColor = tint
        arrangeForTextSize()
        accessibilityLabel = [title, line].compactMap { $0 }.joined(separator: SpokenJoin.current.sentences)
    }

    /// The words as one paragraph: the title strong in ink, then the line in the second ink. At the accessibility
    /// text sizes the band keeps the title and leaves the line to a screen reader, so the band does not take the
    /// room of the log, as the presence band leaves its day strip.
    private func arrangeForTextSize() {
        let folded = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        let words = NSMutableAttributedString(string: title, attributes: [
            .font: KQFont.font(.caption, weight: 600),
            .foregroundColor: KQColor.bar(.barInk, or: KQColor.ink),
        ])
        if let line = line, !line.isEmpty, !folded {
            words.append(NSAttributedString(string: " " + line, attributes: [
                .font: KQFont.font(.caption),
                .foregroundColor: KQColor.bar(.barInk2, or: KQColor.ink2),
            ]))
        }
        wordsLabel.attributedText = words
    }
}

// MARK: - Empty state

/// What the list says when it has nothing to show, with the one action that helps. KHANDAQ (redesign v2, C02; mockups
/// list-light-state_empty, search-light-state_empty; on Android air_empty.xml, d3ae030c2): the kit's empty state: the
/// glyph of the state in the action colour on a badge of the selected ground (state-badge 72, its corners at
/// avatar-corner of its side), the title (a heading for VoiceOver), the words under it in the second ink, the main
/// button in the action colour; 16, 12 and 20 between them.
final class AirEmptyView: UIView {
    var onAction: (() -> Void)?

    let titleLabel = UILabel()
    let bodyLabel = UILabel()
    let badge = UIView()
    private let glyphView = UIImageView()
    let button: AirButton

    init(title: String, body: String, action: String, glyph: String) {
        button = AirButton(style: .ink, title: action)
        super.init(frame: .zero)

        badge.backgroundColor = KQColor.selected
        badge.layer.cornerRadius = KQSize.stateBadge * KQRatio.avatarCorner
        badge.layer.cornerCurve = .continuous
        badge.isAccessibilityElement = false
        glyphView.image = AirIcon.image(glyph)
        glyphView.tintColor = KQColor.accent
        glyphView.contentMode = .scaleAspectFit
        badge.addSubview(glyphView)

        titleLabel.text = title
        titleLabel.font = KQFont.font(.title, weight: 600)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.ink
        titleLabel.textAlignment = .center
        titleLabel.numberOfLines = 0
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader

        bodyLabel.text = body
        bodyLabel.font = KQFont.font(.label, weight: 400)
        bodyLabel.adjustsFontForContentSizeCategory = true
        bodyLabel.textColor = KQColor.ink2
        bodyLabel.textAlignment = .center
        bodyLabel.numberOfLines = 0

        button.addTarget(self, action: #selector(actionPressed), for: .touchUpInside)
        button.accessibilityIdentifier = "air.empty.action"

        let stack = UIStackView(arrangedSubviews: [badge, titleLabel, bodyLabel, button])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = KQSpace.x12
        stack.setCustomSpacing(KQSpace.x16, after: badge)
        stack.setCustomSpacing(KQSpace.x20, after: bodyLabel)
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x32)
            $0.bottom.equalToSuperview().offset(-KQSpace.x32)
            $0.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x20)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x20)
        }
        badge.snp.makeConstraints {
            $0.size.equalTo(KQSize.stateBadge)
        }
        glyphView.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(AirHeroTile.glyphSide)
        }
        // The words keep the measure of a dialog on a wide screen, as on Android (kq_size_dialog).
        bodyLabel.snp.makeConstraints {
            $0.width.lessThanOrEqualTo(KQSize.dialog)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    @objc private func actionPressed() {
        onAction?()
    }
}

// MARK: - "Create" sheet

/// The sheet behind "+": a new contact by ID, a new group, a new private group. KHANDAQ (redesign v2, C02; on Android
/// ecd4b7b6d): the kit's sheet of rows: its title in the heading role, then the actions as the kit's rows of settings
/// on one card (the glyph in the action colour, the chevron, a hairline between them), 12 under the title. iOS keeps
/// Join a group as a third row, which Android's sheet has not.
final class AirCreateSheetController: UIViewController {
    struct Action {
        let title: String
        let icon: String
        let identifier: String
        let handler: () -> Void
    }

    private let actions: [Action]
    private let stack = UIStackView()
    private let titleLabel = UILabel()
    private var rows: [AirSettingRow] = []

    init(actions: [Action]) {
        self.actions = actions
        super.init(nibName: nil, bundle: nil)

        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheet
            if #available(iOS 16.0, *) {
                sheet.detents = [.custom { [weak self] _ in
                    return self?.fittingHeight()
                }]
            }
            else {
                sheet.detents = [.medium()]
            }
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.raised

        titleLabel.text = String(localized: "air_create")
        titleLabel.font = KQFont.font(.heading)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.ink
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader

        stack.axis = .vertical
        stack.spacing = KQSpace.x12
        stack.addArrangedSubview(titleLabel)

        for (index, action) in actions.enumerated() {
            let row = AirSettingRow(title: action.title, icon: action.icon)
            row.tag = index
            row.accessibilityIdentifier = action.identifier
            row.addTarget(self, action: #selector(actionPressed(_:)), for: .touchUpInside)
            rows.append(row)
        }
        AirKit.addRowHairlines(rows)
        let list = AirKit.column(rows, spacing: 0)
        let card = AirKit.card()
        card.addSubview(list)
        list.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        stack.addArrangedSubview(card)

        view.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        titleLabel.airAlignToStart()
        rows.forEach { $0.titleLabel.airAlignToStart() }
    }

    @objc private func actionPressed(_ sender: UIControl) {
        guard sender.tag >= 0, sender.tag < actions.count else {
            return
        }
        let handler = actions[sender.tag].handler
        dismiss(animated: true, completion: handler)
    }

    private func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let width = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let size = stack.systemLayoutSizeFitting(
                CGSize(width: width - 2 * KQSpace.x16, height: UILayoutFittingCompressedSize.height),
                withHorizontalFittingPriority: .required,
                verticalFittingPriority: .fittingSizeLevel)
        return KQSpace.x24 + size.height + KQSpace.x24
    }
}

// MARK: - Header

/// The top of the Air screen: the top bar, the command line and the pills. KHANDAQ (redesign v2, C02, the kit's .word;
/// on Android air_top_row, 81cd6619a): the bar holds the Khandaq mark and word at its start, then Lock while a lock is
/// on, your photo with the dot of your node (My profile) and the pen of Create (the create sheet). Settings is a tab of
/// its own (AirTabs), with the mark of a new version on it. While the command line has focus the bar folds away and
/// "Cancel" appears next to the field.
final class AirHeaderView: UIView {
    /// The side of the brand's word: the kit's 26, at its own size whatever the text size, as the brand of the other
    /// screens is a picture (on Android air_brand_word).
    static let brandWordSize: CGFloat = 26
    /// The kit's mark beside the word: 28 wide, 32 high (on Android air_brand_mark_width, _height).
    static let brandMarkSize = CGSize(width: 28, height: 32)

    let selfView = AirSelfView()
    /// KHANDAQ (task 18, I4; docs/DESIGN-spaces.md 13.1): Lock, by hand, before your photo; shown only while a lock is
    /// on.
    let lockButton = AirIconButton(icon: "lock", label: String(localized: "air_lock_now"))
    let addButton = AirIconButton(icon: "square-pen", label: String(localized: "air_create"))
    /// The Khandaq mark and word: the heading of the screen for VoiceOver.
    let brandWord = UILabel()
    private let brandMark = UIImageView(image: AirIcon.image("brand-mark"))
    let commandField = AirCommandField()
    let cancelButton = UIButton(type: .system)
    private(set) var pills: [AirFilter: AirPillButton] = [:]
    /// KHANDAQ (task 56, APP-15 level 2b): the ground of a person's bars from the top of the header to the foot of the
    /// top row, which folds away with the row; clear on a side with no bars. The list of chats lays its own under the
    /// status bar down to the same foot (ChatListController).
    let barGround = UIView()

    private let topRow = UIView()
    private let pillsScroll = UIScrollView()
    /// Where the strip was last brought to its start: the direction and the width it had then.
    private var pillsPlaced: (rightToLeft: Bool, width: CGFloat)?
    private let hairline = UIView()
    private var topRowCollapse: Constraint?
    private var cancelVisible: Constraint?
    private var cancelHidden: Constraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface

        // KHANDAQ (task 56, APP-15 level 2b): the top row on a person's bars: the pen and the mark bar-accent, the word
        // bar-ink, Lock bar-ink-2, a pressed button on bar-selected; the theme's own colours without bars.
        addButton.accessibilityIdentifier = "air.create"
        addButton.restingTint = KQColor.bar(.barAccent, or: KQColor.accent)
        addButton.standsOnBar = true
        lockButton.accessibilityIdentifier = "air.lock"
        lockButton.restingTint = KQColor.bar(.barInk2, or: KQColor.ink2)
        lockButton.standsOnBar = true
        lockButton.isHidden = true

        brandMark.tintColor = KQColor.bar(.barAccent, or: KQColor.accent)
        brandMark.contentMode = .scaleAspectFit
        brandMark.isAccessibilityElement = false
        // The kit's word: 600, a little tighter than its letters stand (-0.05 em).
        let wordFont = KQFont.unscaled(.display).withSize(AirHeaderView.brandWordSize)
        brandWord.font = wordFont
        let wordInk = KQColor.bar(.barInk, or: KQColor.ink)
        brandWord.textColor = wordInk
        brandWord.attributedText = NSAttributedString(string: AirCallTopBar.word,
                                                      attributes: [.font: wordFont, .foregroundColor: wordInk,
                                                                   .kern: -0.05 * AirHeaderView.brandWordSize])
        brandWord.lineBreakMode = .byTruncatingTail
        // The brand reads from the left in every language, as the wordmark of the other screens.
        brandWord.semanticContentAttribute = .forceLeftToRight
        brandWord.accessibilityTraits = UIAccessibilityTraitHeader
        brandWord.accessibilityIdentifier = "air.brand"
        brandWord.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        brandWord.setContentHuggingPriority(.defaultLow, for: .horizontal)

        let brand = UIStackView(arrangedSubviews: [brandMark, brandWord])
        brand.axis = .horizontal
        brand.alignment = .center
        brand.spacing = KQSpace.x10
        let actions = UIStackView(arrangedSubviews: [lockButton, selfView, addButton])
        actions.axis = .horizontal
        actions.alignment = .center
        actions.setContentCompressionResistancePriority(.required, for: .horizontal)
        actions.setContentHuggingPriority(.required, for: .horizontal)

        barGround.backgroundColor = KQColor.bar(.bar, or: .clear)
        barGround.isUserInteractionEnabled = false
        addSubview(barGround)
        topRow.clipsToBounds = true
        addSubview(topRow)
        topRow.addSubview(brand)
        topRow.addSubview(actions)

        addSubview(commandField)

        cancelButton.setTitle(String(localized: "alert_cancel"), for: .normal)
        cancelButton.setTitleColor(KQColor.ink, for: .normal)
        cancelButton.titleLabel?.font = KQFont.font(.label)
        cancelButton.titleLabel?.adjustsFontForContentSizeCategory = true
        cancelButton.accessibilityIdentifier = "air.command.cancel"
        cancelButton.alpha = 0
        cancelButton.setContentHuggingPriority(.required, for: .horizontal)
        cancelButton.setContentCompressionResistancePriority(.required, for: .horizontal)
        addSubview(cancelButton)

        pillsScroll.showsHorizontalScrollIndicator = false
        pillsScroll.alwaysBounceHorizontal = false
        addSubview(pillsScroll)

        // KHANDAQ (redesign v2, C02; the kit's .filters, Android's tabs): the filters stand across the strip, the
        // first at its start, the last at its end, at least 8 apart; wider than the strip, they scroll. The stack is
        // never narrower than the strip, so they start at the leading edge in Arabic as well: a scroll view does not
        // mirror short content.
        let pillStack = UIStackView()
        pillStack.axis = .horizontal
        pillStack.alignment = .center
        pillStack.distribution = .equalSpacing
        pillStack.spacing = KQSpace.x8
        pillsScroll.addSubview(pillStack)
        for filter in AirFilter.pills {
            let pill = AirPillButton(filter: filter, title: AirHeaderView.title(for: filter))
            pills[filter] = pill
            pillStack.addArrangedSubview(pill)
        }

        // The kit draws no rule under the strip (Android took it away too); the view keeps the room under it.
        hairline.backgroundColor = .clear
        addSubview(hairline)

        topRow.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x4)
            $0.leading.trailing.equalToSuperview()
            topRowCollapse = $0.height.equalTo(0).constraint
        }
        topRowCollapse?.deactivate()
        barGround.snp.makeConstraints {
            $0.top.left.right.equalToSuperview()
            $0.bottom.equalTo(topRow.snp.bottom)
        }
        brandMark.snp.makeConstraints {
            $0.size.equalTo(AirHeaderView.brandMarkSize)
        }
        brand.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.centerY.equalTo(actions)
            $0.trailing.lessThanOrEqualTo(actions.snp.leading).offset(-KQSpace.x8)
        }
        actions.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x8)
            $0.top.bottom.equalToSuperview().priority(.high)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        arrangeForTextSize()

        commandField.snp.makeConstraints {
            $0.top.equalTo(topRow.snp.bottom).offset(KQSpace.x10)
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            cancelHidden = $0.trailing.equalToSuperview().offset(-KQSpace.x16).constraint
            cancelVisible = $0.trailing.equalTo(cancelButton.snp.leading).offset(-KQSpace.x8).constraint
        }
        cancelVisible?.deactivate()
        cancelButton.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.centerY.equalTo(commandField)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        cancelButton.accessibilityElementsHidden = true

        pillsScroll.snp.makeConstraints {
            $0.top.equalTo(commandField.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.equalToSuperview()
            // The reach of a thumb, and taller when the pills grow with the largest text sizes.
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            $0.height.equalTo(KQSize.targetIos).priority(.low)
        }
        pillStack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.height.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.width.greaterThanOrEqualToSuperview().offset(-2 * KQSpace.x16)
        }

        hairline.snp.makeConstraints {
            $0.top.equalTo(pillsScroll.snp.bottom).offset(KQSpace.x6)
            $0.leading.trailing.bottom.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    static func title(for filter: AirFilter) -> String {
        switch filter {
            case .all:
                return String(localized: "air_filter_all")
            case .requests:
                return String(localized: "air_filter_requests")
            case .transit:
                return String(localized: "air_filter_transit")
            case .favorites:
                return String(localized: "chat_filter_favorites")
            case .online:
                // KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 5): "Online"; no count on it
                // (section 1). The filter's own words, Android's air_filter_online in every language (the kit's in
                // Russian, where a person's status has other words), 18.12.2026.
                return String(localized: "air_filter_online")
        }
    }

    /// KHANDAQ (main, 18.12.2026): whether a sideways swipe that began at `point` (in the header) belongs to the
    /// strip of pills: it began on the strip and the strip can still scroll the way the finger moves (left brings what
    /// is past its right end into sight). Only then does the strip scroll itself; a swipe off the strip, or a flick
    /// past its edge, walks the filters (ChatListController).
    func stripScrollsItself(from point: CGPoint, fingerMovingLeft: Bool) -> Bool {
        let strip = pillsScroll.convert(pillsScroll.bounds, to: self)
        guard strip.contains(point) else {
            return false
        }
        let end = max(0, pillsScroll.contentSize.width - pillsScroll.bounds.width)
        let offset = pillsScroll.contentOffset.x
        return fingerMovingLeft ? offset < end - 0.5 : offset > 0.5
    }

    func setFilter(_ filter: AirFilter) {
        for (key, pill) in pills {
            pill.isSelected = key == filter
        }
        bringIntoSight(filter, animated: window != nil)
    }

    private func bringIntoSight(_ filter: AirFilter, animated: Bool) {
        if let pill = pills[filter] {
            let frame = pill.convert(pill.bounds, to: pillsScroll)
            pillsScroll.scrollRectToVisible(frame.insetBy(dx: -KQSpace.x16, dy: 0), animated: animated)
        }
    }

    /// A direction forced on the header (a test, a view mirrored where it stands) brings the strip to its start again.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        placePills()
    }

    /// The strip starts where reading starts, at the right in Arabic, with the chosen pill in sight. A scroll view
    /// opens at its left end, which in Arabic is the far end of the strip once it is wider than the screen: five pills
    /// on a narrow phone or at the larger text sizes. Once per direction and width, so a strip the person scrolled
    /// stays where it is.
    private func placePills() {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let width = pillsScroll.bounds.width
        guard width > 0,
              pillsPlaced.map({ $0.rightToLeft != rightToLeft || $0.width != width }) ?? true else {
            return
        }
        pillsScroll.layoutIfNeeded()
        let content = pillsScroll.contentSize.width
        guard content > 0 else {
            return
        }
        pillsPlaced = (rightToLeft, width)
        pillsScroll.contentOffset = CGPoint(x: rightToLeft ? max(0, content - width) : 0, y: 0)
        if let chosen = pills.first(where: { $0.value.isSelected })?.key {
            bringIntoSight(chosen, animated: false)
        }
    }

    func setCounts(_ counts: AirCounts, animated: Bool) {
        pills[.requests]?.setCount(counts.requests, animated: animated)
        pills[.transit]?.setCount(counts.transit, animated: animated)
        pills[.favorites]?.setCount(0, animated: false)
    }

    /// Folds the "you" row away while the command line is in use, and brings "Cancel" in.
    func setSearching(_ searching: Bool, animated: Bool) {
        if searching {
            topRowCollapse?.activate()
            cancelHidden?.deactivate()
            cancelVisible?.activate()
        }
        else {
            topRowCollapse?.deactivate()
            cancelVisible?.deactivate()
            cancelHidden?.activate()
        }

        cancelButton.accessibilityElementsHidden = !searching
        topRow.accessibilityElementsHidden = searching
        let changes = {
            self.topRow.alpha = searching ? 0 : 1
            self.cancelButton.alpha = searching ? 1 : 0
            self.superview?.layoutIfNeeded()
        }

        guard animated, window != nil else {
            changes()
            return
        }
        let animator = UIViewPropertyAnimator(duration: KQMotion.duration(KQMotion.layout), timingParameters: KQMotion.easeOut)
        animator.addAnimations(changes)
        animator.startAnimation()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        cancelButton.setTitleColor(KQColor.ink, for: .normal)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
        }
    }

    private func arrangeForTextSize() {
        // The pills change width with the text: the strip starts again where reading starts.
        pillsPlaced = nil
        setNeedsLayout()
    }

    /// KHANDAQ (task 18, I4): Lock shows while a lock is on, and the word gives it room.
    func setLockShown(_ shown: Bool) {
        guard lockButton.isHidden == shown else {
            return
        }
        lockButton.isHidden = !shown
    }
}
