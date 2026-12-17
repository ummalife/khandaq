// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (task 16, stage 2b, part 3): a warning line of Your colours (design/DESIGN.md, "The warnings"): a warning of
/// one side, or the same code and seed on both sides as one line, which takes its words from the light side and whose
/// Fix gives each side its own fix.
struct AirColoursLine: Equatable {
    let warning: KQWarning
    /// The side of a line of one side.
    let dark: Bool
    /// The dark side's warning of a line of both sides.
    let darkWarning: KQWarning?

    var both: Bool {
        return darkWarning != nil
    }

    /// Whether the line has Fix: a fix on either of its sides.
    var fixable: Bool {
        return warning.fix != nil || darkWarning?.fix != nil
    }

    /// unreadable has Fix only: a Keep would hide a warning that still holds Apply.
    var keepable: Bool {
        return warning.code != .unreadable
    }

    /// The words: "%1: %2" for both sides, "%1, %2: %3" with the side otherwise (the group, the side, the warning).
    var text: String {
        let group = AirColourGroup.title(warning.seed)
        let words = AirColoursLine.words(warning)
        if both {
            return String(localized: "settings_colours_warning", group, words)
        }
        let side = String(localized: dark ? "settings_colours_side_dark" : "settings_colours_side_light")
        return String(localized: "settings_colours_warning_side", group, side, words)
    }

    /// The words of a warning; a meaning follows the token it stands against.
    static func words(_ warning: KQWarning) -> String {
        switch warning.code {
            case .unreadable:
                return String(localized: "settings_colours_unreadable")
            case .hardToRead:
                return String(localized: "settings_colours_hard_to_read")
            case .blends:
                return String(localized: "settings_colours_blends")
            case .sides:
                return String(localized: "settings_colours_sides")
            case .marks:
                return String(localized: "settings_colours_marks")
            case .meaning:
                switch warning.against {
                    case .some(.transitTray), .some(.transit):
                        return String(localized: "settings_colours_meaning_transit")
                    case .some(.dangerSoft), .some(.danger):
                        return String(localized: "settings_colours_meaning_danger")
                    default:
                        return String(localized: "settings_colours_meaning_private")
                }
            case .accentMeaning:
                switch warning.against {
                    case .some(.live):
                        return String(localized: "settings_colours_accent_live")
                    case .some(.transit), .some(.transitTray):
                        return String(localized: "settings_colours_accent_transit")
                    case .some(.danger), .some(.dangerSoft):
                        return String(localized: "settings_colours_accent_danger")
                    case .some(.focus):
                        return String(localized: "settings_colours_accent_focus")
                    default:
                        return String(localized: "settings_colours_accent_private")
                }
        }
    }

    /// The lines of the warnings of both sides: one per warning of the light side, joined with the dark side's of
    /// the same code and seed, then the dark side's that stand alone.
    static func lines(light: [KQWarning], dark: [KQWarning]) -> [AirColoursLine] {
        var darks = dark
        var out: [AirColoursLine] = []
        for warning in light {
            if let index = darks.firstIndex(where: { $0.seed == warning.seed && $0.code == warning.code }) {
                out.append(AirColoursLine(warning: warning, dark: false, darkWarning: darks.remove(at: index)))
            } else {
                out.append(AirColoursLine(warning: warning, dark: false, darkWarning: nil))
            }
        }
        out += darks.map { AirColoursLine(warning: $0, dark: true, darkWarning: nil) }
        return out
    }
}

/// A dot of a colour with a hairline round it, drawn as a path: a layer's own border round a circle came out with
/// straight bits at its four sides in a picture of it (a snapshot, layer.render).
private final class AirColourDot: UIView {
    private let shape = CAShapeLayer()

    var colour: UIColor? {
        didSet {
            restyle()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        shape.lineWidth = KQStroke.hairline
        layer.addSublayer(shape)
        restyle()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        shape.frame = bounds
        let inset = KQStroke.hairline / 2
        shape.path = UIBezierPath(ovalIn: bounds.insetBy(dx: inset, dy: inset)).cgPath
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        restyle()
    }

    private func restyle() {
        shape.fillColor = colour?.resolvedColor(with: traitCollection).cgColor
        shape.strokeColor = KQColor.lineStrong.resolvedColor(with: traitCollection).cgColor
    }
}

/// KHANDAQ (task 16, stage 2b, part 3): a choice of Your colours (design/DESIGN.md, "The swatches, drawn"): a swatch, a
/// circle of `size.chip` in its colour, or "Theme's" and "Other colour", pills as high as a chip with a dot of their
/// colour ("Other colour" a plus while it holds none). The chosen one has the ring of the theme cards and is said
/// selected; a swatch is said by its #rrggbb.
final class AirColourChip: UIControl {
    enum Kind {
        case swatch
        case pill(String)
    }

    let kind: Kind
    private let dot = AirColourDot()
    private let plus = UIImageView(image: AirIcon.image("plus"))
    private let titleLabel = AirKit.label(.label, color: KQColor.ink)
    private let ring = CAShapeLayer()
    /// A pill's ground and hairline, drawn as a path: a layer's border round a curve was drawn with straight bits at its
    /// ends where the layer is rendered into a picture (the dots of #883 had the same).
    private let plate = CAShapeLayer()
    /// The colour shown, #RRGGBBAA; nil for none (a plus).
    private(set) var colour: UInt32?

    var isMarked = false {
        didSet {
            if isMarked != oldValue {
                showMark()
            }
        }
    }

    init(kind: Kind) {
        self.kind = kind
        super.init(frame: .zero)
        isAccessibilityElement = true
        ring.fillColor = UIColor.clear.cgColor
        ring.lineWidth = KQStroke.focus
        layer.addSublayer(ring)
        plus.isUserInteractionEnabled = false
        plus.tintColor = KQColor.ink2
        plus.contentMode = .scaleAspectFit
        addSubview(dot)
        switch kind {
            case .swatch:
                dot.snp.makeConstraints {
                    $0.edges.equalToSuperview()
                    $0.size.equalTo(KQSize.chip)
                }
            case .pill(let title):
                accessibilityLabel = title
                plate.lineWidth = KQStroke.hairline
                layer.insertSublayer(plate, at: 0)
                layer.cornerRadius = KQSize.chip / 2
                titleLabel.text = title
                titleLabel.isUserInteractionEnabled = false
                addSubview(plus)
                addSubview(titleLabel)
                for mark in [dot, plus] as [UIView] {
                    mark.snp.makeConstraints {
                        $0.leading.equalToSuperview().offset(KQSpace.x8)
                        $0.centerY.equalToSuperview()
                        $0.size.equalTo(KQSize.iconSmall)
                    }
                }
                titleLabel.snp.makeConstraints {
                    $0.leading.equalTo(dot.snp.trailing).offset(KQSpace.x6)
                    $0.trailing.equalToSuperview().offset(-KQSpace.x12)
                    $0.centerY.equalToSuperview()
                    $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x2)
                }
                // As high as a chip, or as its words at a large text size. The group places the chip by its frame,
                // so the height is held inside it, not on the chip.
                let floor = UIView()
                floor.isUserInteractionEnabled = false
                addSubview(floor)
                floor.snp.makeConstraints {
                    $0.leading.top.bottom.equalToSuperview()
                    $0.width.equalTo(0)
                    $0.height.greaterThanOrEqualTo(KQSize.chip)
                }
        }
        restyle()
        showMark()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The colour shown and, for a swatch, said.
    func show(_ colour: UInt32?) {
        self.colour = colour
        dot.colour = colour.map(KQColor.rgba)
        dot.isHidden = colour == nil
        plus.isHidden = colour != nil
        switch kind {
            case .swatch:
                accessibilityLabel = colour.map(KQDerive.hex)
            case .pill:
                accessibilityValue = colour.map(KQDerive.hex)
        }
    }

    private func showMark() {
        ring.isHidden = !isMarked
        accessibilityTraits = isMarked ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                                       : UIAccessibilityTraitButton
        setNeedsLayout()
    }

    private func restyle() {
        ring.strokeColor = KQColor.ink.resolvedColor(with: traitCollection).cgColor
        plate.fillColor = KQColor.raised.resolvedColor(with: traitCollection).cgColor
        plate.strokeColor = KQColor.lineStrong.resolvedColor(with: traitCollection).cgColor
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // A pill is round at both ends at the height it has: taller than KQSize.chip (its words, a large text size), a
        // fixed radius left a straight stroke at each end.
        if case .pill = kind {
            layer.cornerRadius = bounds.height / 2
            plate.frame = bounds
            let inset = KQStroke.hairline / 2
            plate.path = UIBezierPath(roundedRect: bounds.insetBy(dx: inset, dy: inset),
                                      cornerRadius: max(0, bounds.height / 2 - inset)).cgPath
        }
        // As the ring of a theme card: 2 apart, 2 wide, round with the chip.
        let away = KQSpace.x2 + KQStroke.focus / 2
        ring.frame = bounds
        ring.path = UIBezierPath(roundedRect: bounds.insetBy(dx: -away, dy: -away),
                                 cornerRadius: bounds.height / 2 + away).cgPath
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        restyle()
    }

    /// The target reaches 44 points, whatever the chip's size.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let dx = min(0, (bounds.width - KQSize.targetIos) / 2), dy = min(0, (bounds.height - KQSize.targetIos) / 2)
        return bounds.insetBy(dx: dx, dy: dy).contains(point)
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }
}

/// KHANDAQ (task 16, stage 2b, part 3): a group of Your colours: "Theme's", the swatches of its seed and "Other colour",
/// wrapped to the width of the column, 8 apart both ways.
final class AirColourGroup: UIView {
    let seed: KQSeed
    let themesChip = AirColourChip(kind: .pill(String(localized: "settings_colours_theme")))
    let swatchChips: [AirColourChip]
    let otherChip = AirColourChip(kind: .pill(String(localized: "settings_colours_other")))
    let swatches: [(hue: Double, light: UInt32, dark: UInt32)]
    /// Whether "Theme's" stands first: not in the Solid colour of a chat's wallpaper (task 16, stage 3, part 2).
    let offersThemes: Bool

    var chips: [AirColourChip] {
        return (offersThemes ? [themesChip] : []) + swatchChips + [otherChip]
    }

    /// The name of the group of a seed, as a heading and in a warning.
    static func title(_ seed: KQSeed) -> String {
        switch seed {
            case .accent:
                return String(localized: "settings_colours_accent")
            case .bubbleOwn:
                return String(localized: "settings_colours_own")
            case .bubbleOther:
                return String(localized: "settings_colours_their")
            case .ground:
                return String(localized: "settings_colours_ground")
        }
    }

    init(seed: KQSeed, offersThemes: Bool = true) {
        self.seed = seed
        self.offersThemes = offersThemes
        swatches = KQDerive.swatches(seed)
        swatchChips = swatches.map { _ in AirColourChip(kind: .swatch) }
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.colours.\(seed.rawValue)"
        themesChip.accessibilityIdentifier = "settings.colours.\(seed.rawValue).theme"
        otherChip.accessibilityIdentifier = "settings.colours.\(seed.rawValue).other"
        for (index, chip) in swatchChips.enumerated() {
            chip.accessibilityIdentifier = "settings.colours.\(seed.rawValue).\(index)"
        }
        chips.forEach { addSubview($0) }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// What the group shows on the side edited: `themes` the base theme's colour, `chosen` the person's colour of the
    /// seed on that side. The ring is on "Theme's" while there is none, on the swatch of that colour, else on "Other
    /// colour", which then shows it.
    func show(dark: Bool, themes: UInt32, chosen: UInt32?) {
        themesChip.show(themes)
        var marked = chosen == nil ? themesChip : nil
        for (chip, swatch) in zip(swatchChips, swatches) {
            let colour = dark ? swatch.dark : swatch.light
            chip.show(colour)
            if marked == nil, let chosen = chosen, colour == chosen {
                marked = chip
            }
        }
        otherChip.show(marked == nil ? chosen : nil)
        for chip in chips {
            chip.isMarked = chip === (marked ?? otherChip)
        }
    }

    /// KHANDAQ (task 16, stage 3, part 2): what the group shows for a colour of each side (the Solid colour of a chat's
    /// wallpaper, design/DESIGN.md "The Solid colour's choice"): the swatches of the side in force; the ring on the
    /// swatch whose light and dark colours both are these, else on "Other colour", which then shows the colour of the
    /// side in force.
    func show(inDark: Bool, light: UInt32, dark: UInt32) {
        var marked: AirColourChip?
        for (chip, swatch) in zip(swatchChips, swatches) {
            chip.show(inDark ? swatch.dark : swatch.light)
            if marked == nil, swatch.light == light, swatch.dark == dark {
                marked = chip
            }
        }
        otherChip.show(marked == nil ? (inDark ? dark : light) : nil)
        for chip in chips {
            chip.isMarked = chip === (marked ?? otherChip)
        }
    }

    /// Lays the chips out in rows of `width`, from the start of the reading direction; the height they take.
    @discardableResult
    private func place(width: CGFloat, lay: Bool) -> CGFloat {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        // The ring of a chip stands 4 outside it.
        let ringRoom = KQSpace.x2 + KQStroke.focus
        var x = ringRoom, y = ringRoom, rowHeight: CGFloat = 0
        for chip in chips {
            let size = chip.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
            if x > ringRoom && x + size.width > width - ringRoom {
                x = ringRoom
                y += rowHeight + KQSpace.x8
                rowHeight = 0
            }
            if lay {
                let left = rightToLeft ? width - x - size.width : x
                chip.frame = CGRect(x: left, y: y, width: size.width, height: size.height)
            }
            x += size.width + KQSpace.x8
            rowHeight = max(rowHeight, size.height)
        }
        return y + rowHeight + ringRoom
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let height = place(width: bounds.width, lay: true)
        if abs(height - bounds.height) > 0.5 {
            invalidateIntrinsicContentSize()
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        return CGSize(width: size.width, height: place(width: size.width, lay: false))
    }

    override var intrinsicContentSize: CGSize {
        let width = bounds.width > 0 ? bounds.width : UIScreen.main.bounds.width - 2 * KQSpace.x16
        return CGSize(width: UIViewNoIntrinsicMetric, height: place(width: width, lay: false))
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if traitCollection.preferredContentSizeCategory != previousTraitCollection?.preferredContentSizeCategory
            || traitCollection.layoutDirection != previousTraitCollection?.layoutDirection {
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }

    /// A direction forced on the group (the language picked in the app, a test) places the chips again, from the other
    /// side.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }
}

/// KHANDAQ (task 16, stage 2b, part 3): the conversation of the text settings (AirTypePreview, the real bubbles) on its
/// ground, drawn in a palette that is not the one in force: a picture, as a theme card is, since KQColor resolves the
/// palette in force. The conversation it is drawn from stands outside the view's bounds, in its window, so it has the
/// window's text size and direction.
final class AirColoursPreview: UIView {
    private let stage = UIView()
    private let conversation = AirTypePreview()
    private let picture = UIImageView()
    /// The table drawn (one side, every role) and whether it is a dark side.
    private var palette: (table: [UInt32], dark: Bool)?
    /// What the picture was drawn for, to draw it again only when that changes.
    private var drawn: (table: [UInt32], dark: Bool, width: CGFloat, rightToLeft: Bool, size: UIContentSizeCategory)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "settings.colours.preview"
        isAccessibilityElement = true
        accessibilityLabel = String(localized: "settings_text_preview")
        clipsToBounds = true
        layer.cornerRadius = KQRadius.card
        stage.isUserInteractionEnabled = false
        stage.accessibilityElementsHidden = true
        stage.addSubview(conversation)
        addSubview(stage)
        picture.contentMode = .topLeft
        addSubview(picture)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The side of a palette to draw (a table in the order of KQColorRole).
    func show(_ table: [UInt32], dark: Bool) {
        palette = (table, dark)
        redraw()
    }

    /// The image shown, for the tests.
    var image: UIImage? {
        return picture.image
    }

    private func redraw() {
        guard let palette = palette, bounds.width > 0, window != nil,
              palette.table.count == KQColorRole.allCases.count else {
            return
        }
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let now = (table: palette.table, dark: palette.dark, width: bounds.width, rightToLeft: rightToLeft,
                   size: traitCollection.preferredContentSizeCategory)
        if let drawn = drawn, drawn.table == now.table, drawn.dark == now.dark, drawn.width == now.width,
           drawn.rightToLeft == now.rightToLeft, drawn.size == now.size {
            return
        }
        drawn = now
        let saved = KQPalette.current
        // The side asked on both sides of the palette, so no trait decides it (as a theme card).
        KQPalette.current = KQPalette(theme: saved.theme, black: saved.black, light: palette.table, dark: palette.table)
        defer {
            KQPalette.current = saved
        }
        stage.overrideUserInterfaceStyle = palette.dark ? .dark : .light
        stage.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        conversation.semanticContentAttribute = stage.semanticContentAttribute
        stage.backgroundColor = KQColor.chatGround
        conversation.fill()
        let inner = bounds.width - 2 * KQSpace.x12
        let size = conversation.sizeThatFits(CGSize(width: inner, height: .greatestFiniteMagnitude))
        // Outside the bounds, which clip it: drawn into the picture only.
        stage.frame = CGRect(x: bounds.width + KQSpace.x16, y: 0, width: bounds.width, height: size.height)
        conversation.frame = CGRect(x: KQSpace.x12, y: 0, width: inner, height: size.height)
        stage.setNeedsLayout()
        stage.layoutIfNeeded()
        picture.image = ChatReactionPopup.drawing(of: stage, rect: stage.bounds)
        picture.frame = CGRect(origin: .zero, size: stage.bounds.size)
        invalidateIntrinsicContentSize()
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: UIViewNoIntrinsicMetric, height: picture.image?.size.height ?? KQSpace.x48)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        redraw()
        picture.frame.origin = .zero
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        redraw()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }

    /// A direction forced on the preview draws the conversation again in it.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }
}

/// KHANDAQ (task 16, stage 2b, part 3): Settings > Appearance > Your colours (design/DESIGN.md, "Your colours"): the
/// conversation of the text settings in the colours being chosen on the side edited, the warnings of both sides under
/// it with Fix and Keep, the segment of the side, the groups Accent, Your messages, Their messages and Chat background,
/// Reset colours, and from the first change on the bar of Cancel and Apply. The base is the theme in force as the
/// screen opens; nothing is written until Apply, which makes the theme "custom" with the colours of both sides and the
/// app again in them. Cancel and the app going to the background put back the colours the screen opened with; Back
/// leaves them.
final class AirYourColoursController: AirScrollController {
    /// The side edited when the screen comes back after Apply made the session again.
    static var sideAfterRemake: Bool?

    /// The warnings and their fixes are derived off the main thread (a fix can take many derivations); a test derives
    /// them at once.
    var derivesAtOnce = false
    /// Apply makes the app again in the colours applied; a test keeps the app around it as it is.
    var announcesChanges = true
    /// "Other colour": the system's picker without alpha, from the colour shown; a test stands in.
    lazy var pickColour: (UInt32, @escaping (UInt32) -> Void) -> Void = { [weak self] colour, picked in
        self?.presentPicker(colour, picked: picked)
    }

    private(set) var base = "air"
    private(set) var black = false
    private(set) var start = (light: KQSeeds(), dark: KQSeeds())
    private(set) var chosen = (light: KQSeeds(), dark: KQSeeds())
    private(set) var editsDark = false
    /// The warnings of the colours chosen, light and dark; nil while they are being derived.
    private(set) var warnings: (light: [KQWarning], dark: [KQWarning])?
    /// The warnings kept: each until the colour of its seed on its side changes.
    private var kept: [(dark: Bool, seed: KQSeed, code: KQWarningCode, colour: UInt32?)] = []
    private var generation = 0
    private static let queue = DispatchQueue(label: "khandaq.your-colours", qos: .userInitiated)
    private var picking: ((UInt32) -> Void)?

    let preview = AirColoursPreview()
    let warningList = AirKit.column([], spacing: KQSpace.x12)
    private(set) lazy var sideControl = AirSegmentedControl(
        label: String(localized: "settings_your_colours"),
        titles: [String(localized: "settings_theme_light"), String(localized: "settings_theme_dark")],
        identifiers: ["settings.colours.side.light", "settings.colours.side.dark"],
        selectedIndex: editsDark ? 1 : 0)
    let groups: [AirColourGroup] = KQSeed.allCases.map { AirColourGroup(seed: $0) }
    let resetRow = AirSettingRow(title: String(localized: "settings_colours_reset"), opens: false)
    /// KHANDAQ (redesign v2, C11 `customColors`; Android 0352b7409): Apply is the kit's main button with its check.
    let bar = AirThemePreviewBar(applyIcon: "check")

    override func viewDidLoad() {
        super.viewDidLoad()
        title = String(localized: "settings_your_colours")
        view.accessibilityIdentifier = "settings.colours.screen"
        adjustsForKeyboard = false
        let opened = ThemeAppearance.coloursToEdit()
        base = opened.base
        black = ThemeAppearance.black
        start = (opened.light, opened.dark)
        chosen = start
        editsDark = AirYourColoursController.sideAfterRemake ?? ThemeAppearance.isDarkMode
        AirYourColoursController.sideAfterRemake = nil
        sideControl.select(editsDark ? 1 : 0)

        warningList.accessibilityIdentifier = "settings.colours.warnings"
        addSection(nil, views: [preview, warningList])
        sideControl.accessibilityIdentifier = "settings.colours.side"
        sideControl.addTarget(self, action: #selector(sideChanged), for: .valueChanged)
        addSection(nil, views: [sideControl])
        for group in groups {
            addSection(AirColourGroup.title(group.seed), views: [group])
            group.themesChip.addTarget(self, action: #selector(themesChosen(_:)), for: .touchUpInside)
            group.otherChip.addTarget(self, action: #selector(otherChosen(_:)), for: .touchUpInside)
            for chip in group.swatchChips {
                chip.addTarget(self, action: #selector(swatchChosen(_:)), for: .touchUpInside)
            }
        }
        resetRow.accessibilityIdentifier = "settings.colours.reset"
        resetRow.addTarget(self, action: #selector(resetChosen), for: .touchUpInside)
        addSection(nil, rows: [resetRow])

        view.addSubview(bar)
        bar.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
        }
        bar.cancelButton.addTarget(self, action: #selector(cancelChosen), for: .touchUpInside)
        bar.applyButton.addTarget(self, action: #selector(applyChosen), for: .touchUpInside)
        NotificationCenter.default.addObserver(self, selector: #selector(wentToBackground),
                                               name: .UIApplicationDidEnterBackground, object: nil)
        derive()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // The last row stays above the bar.
        let room = bar.isHidden ? 0 : max(0, bar.bounds.height - view.safeAreaInsets.bottom)
        if scroll.contentInset.bottom != room {
            scroll.contentInset.bottom = room
            scroll.verticalScrollIndicatorInsets.bottom = room
        }
    }

    // MARK: - What the screen holds

    /// Whether the colours chosen differ from those the screen opened with: the bar stands then.
    var hasChanges: Bool {
        return chosen.light != start.light || chosen.dark != start.dark
    }

    /// Whether Apply waits: a colour of either side leaves text unreadable.
    var applyWaits: Bool {
        guard let warnings = warnings else {
            return false
        }
        return (warnings.light + warnings.dark).contains { $0.code == .unreadable }
    }

    /// The side the dark colours are derived on: black while the document's black is on.
    private var darkVariant: KQVariant {
        return black ? .black : .dark
    }

    /// The base theme's palette on a side: the colours of "Theme's".
    private func themesColours(_ variant: KQVariant) -> [UInt32] {
        return KQPalette.table(theme: base, side: variant.rawValue) ?? []
    }

    private func seeds(dark: Bool) -> KQSeeds {
        return dark ? chosen.dark : chosen.light
    }

    /// The warning lines shown: the warnings of both sides that are not kept.
    var lines: [AirColoursLine] {
        guard let warnings = warnings else {
            return []
        }
        let shown = { (dark: Bool, list: [KQWarning]) in
            list.filter { warning in
                !self.kept.contains { $0.dark == dark && $0.seed == warning.seed && $0.code == warning.code }
            }
        }
        return AirColoursLine.lines(light: shown(false, warnings.light), dark: shown(true, warnings.dark))
    }

    // MARK: - Choices

    /// A seed of a side set (nil: Theme's).
    private func set(_ seed: KQSeed, dark: Bool, _ colour: UInt32?) {
        if dark {
            chosen.dark[seed] = colour
        } else {
            chosen.light[seed] = colour
        }
    }

    /// "Theme's": the seed of the group out of both sides.
    func chooseThemes(_ seed: KQSeed) {
        set(seed, dark: false, nil)
        set(seed, dark: true, nil)
        derive()
    }

    /// A swatch writes both sides: its light colour and its dark one (the accent the same on both).
    func chooseSwatch(_ seed: KQSeed, index: Int) {
        let swatches = KQDerive.swatches(seed)
        guard swatches.indices.contains(index) else {
            return
        }
        set(seed, dark: false, swatches[index].light)
        set(seed, dark: true, swatches[index].dark)
        derive()
    }

    /// "Other colour" writes the side edited only.
    func chooseOther(_ seed: KQSeed, colour: UInt32) {
        set(seed, dark: editsDark, colour | 0xFF)
        derive()
    }

    /// Reset colours: every group back to "Theme's".
    func reset() {
        chosen = (KQSeeds(), KQSeeds())
        derive()
    }

    func editDark(_ dark: Bool) {
        guard dark != editsDark else {
            return
        }
        editsDark = dark
        sideControl.select(dark ? 1 : 0)
        showState()
    }

    /// Fix: the seed of each side of the line becomes its fix.
    func fix(_ line: AirColoursLine) {
        if let fix = line.warning.fix {
            set(line.warning.seed, dark: line.dark, fix)
        }
        if let darkWarning = line.darkWarning, let fix = darkWarning.fix {
            set(darkWarning.seed, dark: true, fix)
        }
        derive()
    }

    /// Keep: the warning goes until that colour changes, on both sides of a line of both.
    func keep(_ line: AirColoursLine) {
        guard line.keepable else {
            return
        }
        kept.append((line.dark, line.warning.seed, line.warning.code, seeds(dark: line.dark)[line.warning.seed]))
        if let darkWarning = line.darkWarning {
            kept.append((true, darkWarning.seed, darkWarning.code, chosen.dark[darkWarning.seed]))
        }
        showState()
    }

    /// Cancel: the colours the screen opened with, the bar gone; nothing is written.
    func cancel() {
        guard hasChanges || !kept.isEmpty else {
            return
        }
        chosen = start
        kept = []
        derive()
    }

    /// Apply: the theme becomes "custom" with the colours of both sides, and the app is made again in them. Nothing
    /// happens while Apply waits.
    @discardableResult
    func apply() -> Bool {
        guard hasChanges else {
            return false
        }
        if warnings == nil {
            deriveNow()
        }
        guard !applyWaits else {
            return false
        }
        start = chosen
        showState()
        // The session may be made again in the new palette; the screen comes back on the side edited.
        AirYourColoursController.sideAfterRemake = editsDark
        ThemeAppearance.applyColours(AppearanceColours(base: base, light: chosen.light, dark: chosen.dark),
                                     announce: announcesChanges)
        if viewIfLoaded?.window != nil {
            AirYourColoursController.sideAfterRemake = nil
        }
        return true
    }

    // MARK: - Deriving

    /// The colours changed: the kept warnings of a colour that changed go, the preview is drawn again at once and the
    /// warnings of both sides are derived (off the main thread unless derivesAtOnce).
    private func derive() {
        kept = kept.filter { seeds(dark: $0.dark)[$0.seed] == $0.colour }
        generation += 1
        let mine = generation
        let work = deriving()
        if derivesAtOnce {
            warnings = work()
        } else {
            warnings = nil
            AirYourColoursController.queue.async { [weak self] in
                let result = work()
                DispatchQueue.main.async {
                    guard let self = self, self.generation == mine else {
                        return
                    }
                    self.warnings = result
                    self.showState()
                }
            }
        }
        showState()
    }

    /// The warnings of the colours chosen now, at once (Apply tapped before they came).
    private func deriveNow() {
        generation += 1
        warnings = deriving()()
        showState()
    }

    /// The derivation of the warnings of both sides of the colours chosen now, safe off the main thread: it reads only
    /// the tables of KQPalette and the constants of KQDeriveTokens.
    private func deriving() -> () -> (light: [KQWarning], dark: [KQWarning]) {
        let base = self.base, light = chosen.light, dark = chosen.dark, variant = darkVariant
        return {
            (KQDerive.custom(base: base, colours: light, variant: .light).warnings,
             KQDerive.custom(base: base, colours: dark, variant: variant).warnings)
        }
    }

    // MARK: - Showing

    /// The screen as the colours, the side and the warnings say.
    private func showState() {
        guard isViewLoaded else {
            return
        }
        let variant: KQVariant = editsDark ? darkVariant : .light
        let colours = seeds(dark: editsDark)
        preview.show(KQDerive.customPalette(base: base, colours: colours, variant: variant), dark: editsDark)
        let themes = themesColours(variant)
        for group in groups {
            let role = AirYourColoursController.role(group.seed)
            guard themes.indices.contains(role.rawValue) else {
                continue
            }
            group.show(dark: editsDark, themes: themes[role.rawValue], chosen: colours[group.seed])
        }
        showWarnings()
        resetRow.isEnabled = chosen.light != KQSeeds() || chosen.dark != KQSeeds()
        bar.isHidden = !hasChanges
        let waits = applyWaits
        bar.applyButton.isEnabled = !waits
        bar.showNote(waits)
        bar.applyButton.accessibilityHint = waits ? bar.note.text : nil
        view.setNeedsLayout()
    }

    private func showWarnings() {
        // While the warnings of a change are being derived the lines of the last ones stay, without their buttons.
        guard warnings != nil else {
            for control in AirYourColoursController.controls(in: warningList) {
                control.isEnabled = false
            }
            return
        }
        warningList.arrangedSubviews.forEach { $0.removeFromSuperview() }
        for (index, line) in lines.enumerated() {
            let words = AirKit.label(.label, weight: 400, color: KQColor.ink, lines: 0)
            words.text = line.text
            words.accessibilityIdentifier = "settings.colours.warning.\(index)"
            var buttons: [UIView] = []
            if line.fixable {
                let fix = AirButton(style: .normal, title: String(localized: "settings_colours_fix"))
                fix.accessibilityIdentifier = "settings.colours.warning.\(index).fix"
                fix.accessibilityHint = line.text
                fix.onTap { [weak self] in
                    self?.fix(line)
                }
                buttons.append(fix)
            }
            if line.keepable {
                let keep = AirButton(style: .normal, title: String(localized: "settings_colours_keep"))
                keep.accessibilityIdentifier = "settings.colours.warning.\(index).keep"
                keep.accessibilityHint = line.text
                keep.onTap { [weak self] in
                    self?.keep(line)
                }
                buttons.append(keep)
            }
            let row = UIStackView(arrangedSubviews: buttons)
            row.axis = .horizontal
            row.spacing = KQSpace.x8
            // Each button as wide as its word, at the start of the line: an AirButton has no width of its own, so the
            // row is pulled as narrow as its words let it.
            row.snp.makeConstraints {
                $0.width.equalTo(0).priority(1.0)
            }
            let line = AirKit.column([words, AirKit.leading(row)], spacing: KQSpace.x8)
            // A line made after the screen reads in the screen's direction, whatever the appearance proxy gave it.
            AirYourColoursController.direct(line, rightToLeft: view.effectiveUserInterfaceLayoutDirection == .rightToLeft)
            warningList.addArrangedSubview(line)
        }
        warningList.isHidden = warningList.arrangedSubviews.isEmpty
    }

    /// `view` and everything in it in one direction.
    private static func direct(_ view: UIView, rightToLeft: Bool) {
        view.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        view.subviews.forEach { direct($0, rightToLeft: rightToLeft) }
    }

    private static func controls(in view: UIView) -> [UIControl] {
        return view.subviews.flatMap { subview -> [UIControl] in
            (subview as? UIControl).map { [$0] } ?? controls(in: subview)
        }
    }

    // MARK: - Taps

    @objc private func sideChanged() {
        editDark(sideControl.selectedIndex == 1)
    }

    @objc private func themesChosen(_ chip: AirColourChip) {
        guard let group = groups.first(where: { $0.themesChip === chip }) else {
            return
        }
        chooseThemes(group.seed)
    }

    @objc private func swatchChosen(_ chip: AirColourChip) {
        for group in groups {
            if let index = group.swatchChips.firstIndex(where: { $0 === chip }) {
                chooseSwatch(group.seed, index: index)
                return
            }
        }
    }

    @objc private func otherChosen(_ chip: AirColourChip) {
        guard let group = groups.first(where: { $0.otherChip === chip }) else {
            return
        }
        let themes = themesColours(editsDark ? darkVariant : .light)
        let role = AirYourColoursController.role(group.seed).rawValue
        guard let shown = seeds(dark: editsDark)[group.seed] ?? (themes.indices.contains(role) ? themes[role] : nil) else {
            return
        }
        pickColour(shown) { [weak self] colour in
            self?.chooseOther(group.seed, colour: colour)
        }
    }

    @objc private func resetChosen() {
        reset()
    }

    @objc private func cancelChosen() {
        cancel()
    }

    @objc private func applyChosen() {
        apply()
    }

    /// The app going to the background is Cancel: the changes go, the screen stays.
    @objc private func wentToBackground() {
        cancel()
    }

    /// The role of the palette a seed sets.
    static func role(_ seed: KQSeed) -> KQColorRole {
        switch seed {
            case .accent: return .accent
            case .bubbleOwn: return .bubbleOwn
            case .bubbleOther: return .bubbleOther
            case .ground: return .chatGround
        }
    }

    // MARK: - Other colour

    private func presentPicker(_ colour: UInt32, picked: @escaping (UInt32) -> Void) {
        let picker = UIColorPickerViewController()
        picker.supportsAlpha = false
        picker.selectedColor = KQColor.rgba(colour)
        picker.delegate = self
        picking = picked
        present(picker, animated: true, completion: nil)
    }

    /// A colour of the picker in sRGB, #RRGGBBAA opaque; a colour of a wider gamut is brought within it.
    static func srgb(_ color: UIColor) -> UInt32? {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let converted = color.cgColor.converted(to: space, intent: .defaultIntent, options: nil),
              let parts = converted.components, parts.count >= 3 else {
            return nil
        }
        return KQDerive.pack(Double(parts[0]) * 255, Double(parts[1]) * 255, Double(parts[2]) * 255)
    }
}

extension AirYourColoursController: UIColorPickerViewControllerDelegate {
    func colorPickerViewController(_ viewController: UIColorPickerViewController, didSelect color: UIColor,
                                   continuously: Bool) {
        // A drag tells every colour it passes; the one it stops at, or a swatch tapped, is the choice.
        guard !continuously, let colour = AirYourColoursController.srgb(color) else {
            return
        }
        picking?(colour)
    }

    func colorPickerViewControllerDidFinish(_ viewController: UIColorPickerViewController) {
        if let colour = AirYourColoursController.srgb(viewController.selectedColor) {
            picking?(colour)
        }
        picking = nil
    }
}
