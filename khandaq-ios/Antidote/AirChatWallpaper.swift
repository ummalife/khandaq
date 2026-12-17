// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import PhotosUI
import SnapKit
import UIKit
import UniformTypeIdentifiers

/// KHANDAQ (task 16, stage 3, part 2): a solid colour's colour of each side, #RRGGBBAA: what the Solid colour tile
/// shows and chooses.
struct AirSolidColour: Equatable {
    var light: UInt32
    var dark: UInt32

    /// The colour of a side.
    func side(dark isDark: Bool) -> UInt32 {
        return isDark ? dark : light
    }

    /// What the tile shows while a chat has no solid colour of its own: the ground swatch of Your colours at
    /// backgrounds.defaults.solid-hue (a sand).
    static var standard: AirSolidColour {
        let swatches = KQDerive.swatches(.ground)
        let swatch = swatches.first { abs($0.hue - KQBackgroundTokens.solidHue) < 1e-9 } ?? swatches.first
        return AirSolidColour(light: swatch?.light ?? 0xFFFFFFFF, dark: swatch?.dark ?? 0x000000FF)
    }

    /// The colours of a solid wallpaper; nil for another kind.
    static func of(_ background: KQBackground) -> AirSolidColour? {
        guard let light = background.solidColour(dark: false), let dark = background.solidColour(dark: true) else {
            return nil
        }
        return AirSolidColour(light: light, dark: dark)
    }
}

/// KHANDAQ (task 16, stage 3): a tile of Chat wallpaper (design/DESIGN.md, "Chat backgrounds"): None, Gradient,
/// Radial, a pattern of the set, Solid colour on a chat's screen (part 2) and Your photo (part 3).
enum AirWallpaperTileKind: Equatable {
    case none
    case gradient(radial: Bool)
    case pattern(String)
    case solid
    case photo

    /// None, Gradient, Radial and the nine patterns.
    private static var drawn: [AirWallpaperTileKind] {
        return [.none, .gradient(radial: false), .gradient(radial: true)] + KQBackgroundTokens.order.map { .pattern($0) }
    }

    /// The tiles of the screen of every chat in their order: None, Gradient, Radial, the nine patterns, Your photo.
    static var all: [AirWallpaperTileKind] {
        return drawn + [.photo]
    }

    /// The tiles of a chat's screen in the order of the kinds: those of every chat with Solid colour before Your photo.
    static var forChat: [AirWallpaperTileKind] {
        return drawn + [.solid, .photo]
    }

    /// Its name on the tile and on the row of Appearance.
    var name: String {
        switch self {
            case .none:
                return String(localized: "settings_wallpaper_none")
            case .gradient(let radial):
                return String(localized: radial ? "settings_wallpaper_radial" : "settings_wallpaper_gradient")
            case .pattern(let id):
                return KQBackgrounds.name(id, language: AppLanguage.current)
            case .solid:
                return String(localized: "settings_wallpaper_solid")
            case .photo:
                return String(localized: "settings_wallpaper_photo")
        }
    }

    var identifier: String {
        switch self {
            case .none:
                return "none"
            case .gradient(let radial):
                return radial ? "radial" : "gradient"
            case .pattern(let id):
                return id
            case .solid:
                return "solid"
            case .photo:
                return "photo"
        }
    }

    /// The tile of a wallpaper; nil for a solid colour where the screen has no tile of it (the screen of every chat).
    static func of(_ background: KQBackground, offersSolid: Bool = false) -> AirWallpaperTileKind? {
        switch background.kind {
            case .none:
                return AirWallpaperTileKind.none
            case .gradient:
                return .gradient(radial: background.isRadial)
            case .pattern:
                return background.pattern.map { .pattern($0) }
            case .solid:
                return offersSolid ? .solid : nil
            case .photo:
                return .photo
        }
    }

    /// The wallpaper of this tile at the settings carried between the tiles (derive.tile_entry): what is not carried
    /// yet at its default, a pattern's own intensity; Solid colour in `solid`, else the standard sand.
    func background(_ settings: AirWallpaperSettings, solid: AirSolidColour? = nil,
                    photo: KQBackground? = nil) -> KQBackground {
        let brightness = settings.brightness ?? KQBackgroundTokens.defaults.brightness
        switch self {
            case .none:
                return KQBackground.none
            case .gradient(let radial):
                return KQBackground.gradient(radial: radial, brightness: brightness)
            case .pattern(let id):
                return KQBackground.pattern(id, intensity: settings.intensity ?? KQBackgrounds.defaultIntensity(id),
                                            scale: settings.scale ?? KQBackgroundTokens.defaults.scale,
                                            brightness: brightness)
            case .solid:
                let colour = solid ?? AirSolidColour.standard
                return KQBackground.solid(light: KQDerive.hex(colour.light), dark: KQDerive.hex(colour.dark),
                                          brightness: brightness)
            case .photo:
                // The photo the tile holds; a photo without one is chosen through the picker first.
                return photo ?? KQBackground(kind: .photo)
        }
    }

    /// What the row of Appearance says of the wallpaper of every chat, and the dossier's row of a chat's own: the name
    /// of its tile; "Solid colour" for a solid colour; "Your photo" for a photo whose file is there (a caller passes what
    /// draws, so a photo without its file is None).
    static func rowValue(_ background: KQBackground) -> String {
        return (of(background, offersSolid: true) ?? AirWallpaperTileKind.none).name
    }
}

/// The settings carried between the tiles (design/DESIGN.md, "Settings", derive.carry_settings): the brightness across
/// the gradients, the patterns and the solid colour, the intensity and the scale across the patterns; nil until
/// something sets them, when a tile takes its default (a pattern its own intensity).
struct AirWallpaperSettings: Equatable {
    var intensity: Double?
    var scale: Double?
    var brightness: Double?

    init(intensity: Double? = nil, scale: Double? = nil, brightness: Double? = nil) {
        self.intensity = intensity
        self.scale = scale
        self.brightness = brightness
    }

    /// These settings with what a wallpaper holds laid over them.
    func taking(_ background: KQBackground) -> AirWallpaperSettings {
        var out = self
        if [.gradient, .pattern, .solid].contains(background.kind) {
            out.brightness = background.brightness ?? out.brightness
        }
        if background.kind == .pattern {
            out.intensity = background.intensity ?? out.intensity
            out.scale = background.scale ?? out.scale
        }
        return out
    }

    /// The settings carried, as the reference writes them: only those set.
    var carried: [String: Double] {
        var out: [String: Double] = [:]
        out["intensity"] = intensity
        out["scale"] = scale
        out["brightness"] = brightness
        return out
    }
}

/// A setting of a wallpaper on its slider.
enum AirWallpaperSetting: String, CaseIterable {
    case intensity
    case scale
    case brightness
    /// A photo's dim of the side in force (part 3).
    case dim
    /// A photo's blur, before it is written (part 3).
    case blur

    var title: String {
        switch self {
            case .intensity:
                return String(localized: "settings_wallpaper_intensity")
            case .scale:
                return String(localized: "settings_wallpaper_scale")
            case .brightness:
                return String(localized: "settings_wallpaper_brightness")
            case .dim:
                return String(localized: "settings_wallpaper_dim")
            case .blur:
                return String(localized: "settings_wallpaper_blur")
        }
    }

    var range: (low: Double, high: Double) {
        switch self {
            case .intensity:
                return KQBackgroundTokens.intensityRange
            case .scale:
                return KQBackgroundTokens.scaleRange
            case .brightness:
                return KQBackgroundTokens.brightnessRange
            case .dim:
                return KQBackgroundTokens.dimRange
            case .blur:
                return KQBackgroundTokens.blurRange
        }
    }

    /// A slider moves by the steps of the tokens, which are those of the fit.
    var step: Double {
        switch self {
            case .intensity:
                return KQBackgroundTokens.steps.intensity
            case .scale:
                return KQBackgroundTokens.steps.scale
            case .brightness:
                return KQBackgroundTokens.steps.brightness
            case .dim:
                return KQBackgroundTokens.steps.dim
            case .blur:
                return KQBackgroundTokens.steps.blur
        }
    }

    /// A value of the slider on its step and within the range.
    func snapped(_ value: Double) -> Double {
        let low = range.low, high = range.high
        let steps = ((value - low) / step).rounded()
        return KQBackgrounds.round4(Swift.max(low, Swift.min(high, low + steps * step)))
    }

    /// The value as the row's end says it, in the app's digits: a whole percent, the brightness signed ("35 %",
    /// "100 %", "+4 %", "0 %", "-20 %" as the language writes a percent).
    func words(_ value: Double, language: String = AppLanguage.current) -> String {
        // A blur is thousandths of the picture's longer side: a whole number in the app's digits, no unit (#902).
        if self == .blur {
            return AppDigits.number(Int(value.rounded()), language: language)
        }
        let formatter = NumberFormatter()
        formatter.numberStyle = .percent
        // The language's own percent, as the text size writes it, whatever the phone's region writes ("%35" in
        // Turkey); Arabic in its own digits and sign ("٣٥٪"), Persian and Pashto in theirs (task 25), which a locale of
        // the language alone does not always give: the digits are made the language's at the end too (AppDigits).
        formatter.locale = AppDigits.numbersLocale(language)
        formatter.maximumFractionDigits = 0
        let rounded = (value * 100).rounded() / 100
        if self == .brightness && rounded > 0 {
            formatter.positivePrefix = formatter.plusSign + formatter.positivePrefix
        }
        let text = formatter.string(from: NSNumber(value: rounded == 0 ? 0 : rounded)) ?? "\(Int((value * 100).rounded())) %"
        return AppDigits.local(text, language: language)
    }

    /// Its value in a wallpaper, a photo's dim that of the side drawn.
    func value(of background: KQBackground, dark: Bool = false) -> Double? {
        switch self {
            case .intensity:
                return background.intensity
            case .scale:
                return background.scale
            case .brightness:
                return background.brightness
            case .dim:
                return dark ? background.dimDark : background.dimLight
            case .blur:
                return background.blur.map(Double.init)
        }
    }
}

/// A tile of Chat wallpaper: the wallpaper drawn as it will be at the settings carried, at the size of a theme card,
/// with its name under it; one button named by its name, said selected and ringed as a theme card when chosen.
final class AirWallpaperTile: UIControl {
    /// The lines a name may take under its tile, as on Android and the desktop.
    static let nameLines = 2

    let kind: AirWallpaperTileKind
    let wallpaper = ChatWallpaperView()
    /// Its name under it; a test measures the names of every language in it. KHANDAQ (redesign v2): the caption size
    /// of the kit's tile names (.id-theme); at the label size, 15 since the kit v2, "グラデーション" no longer fit its tile.
    let nameLabel = AirKit.label(.caption, weight: 500, color: KQColor.ink2)
    private let ring = CAShapeLayer()
    /// KHANDAQ (task 16, stage 3, part 3): Your photo before a photo is chosen, or without its file: `sunken` with the
    /// plus in `ink-3`; and the ring of the work on a picture.
    let emptyPlate = UIView()
    let progress = UIActivityIndicatorView(activityIndicatorStyle: .medium)

    var isMarked = false {
        didSet {
            if isMarked != oldValue {
                showMark()
            }
        }
    }

    init(kind: AirWallpaperTileKind, tiles: KQPatternTiles) {
        self.kind = kind
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityIdentifier = "settings.wallpaper.tile.\(kind.identifier)"
        accessibilityLabel = kind.name
        wallpaper.tiles = tiles
        // The screen gives Your photo its picture (two bitmaps at most): the tile decodes none of its own.
        wallpaper.loadsStoredPhoto = false
        wallpaper.layer.cornerRadius = KQRadius.card
        wallpaper.layer.borderWidth = KQStroke.hairline
        nameLabel.text = kind.name
        nameLabel.textAlignment = .center
        // KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): a name takes a second line where one is not
        // enough ("Godadka shinnida", "Ngjyrë e njëtrajtshme"), broken between words; only a longer one is cut at its
        // end. The grid lays each row out at the height of its tallest tile.
        nameLabel.numberOfLines = AirWallpaperTile.nameLines
        nameLabel.preferredMaxLayoutWidth = KQSize.themeCard
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.isUserInteractionEnabled = false
        ring.fillColor = UIColor.clear.cgColor
        ring.lineWidth = KQStroke.focus
        layer.addSublayer(ring)
        addSubview(wallpaper)
        addSubview(nameLabel)
        emptyPlate.backgroundColor = KQColor.sunken
        emptyPlate.layer.cornerRadius = KQRadius.card
        emptyPlate.isUserInteractionEnabled = false
        emptyPlate.isHidden = true
        let plus = UIImageView(image: AirIcon.image("plus"))
        plus.tintColor = KQColor.ink3
        plus.contentMode = .scaleAspectFit
        emptyPlate.addSubview(plus)
        plus.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        addSubview(emptyPlate)
        emptyPlate.snp.makeConstraints {
            $0.edges.equalTo(wallpaper)
        }
        progress.hidesWhenStopped = true
        progress.color = KQColor.ink2
        progress.isUserInteractionEnabled = false
        addSubview(progress)
        progress.snp.makeConstraints {
            $0.center.equalTo(wallpaper)
        }
        wallpaper.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.width.equalTo(KQSize.themeCard)
            $0.height.equalTo(KQSize.themeCardHeight)
        }
        nameLabel.snp.makeConstraints {
            $0.top.equalTo(wallpaper.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        restyle()
        showMark()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// KHANDAQ (task 16, stage 3, part 3): Your photo's tile: the picture as the side in force draws it, or the empty
    /// plate; the ring while a picture is being made.
    func showPhoto(_ picture: CGImage?, working: Bool) {
        emptyPlate.isHidden = picture != nil
        wallpaper.photoImage = picture
        if working {
            progress.startAnimating()
        }
        else {
            progress.stopAnimating()
        }
    }

    private func showMark() {
        nameLabel.font = KQFont.font(.caption, weight: isMarked ? 600 : 500)
        nameLabel.textColor = isMarked ? KQColor.ink : KQColor.ink2
        ring.isHidden = !isMarked
        accessibilityTraits = isMarked ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                                       : UIAccessibilityTraitButton
        setNeedsLayout()
    }

    private func restyle() {
        ring.strokeColor = KQColor.ink.resolvedColor(with: traitCollection).cgColor
        wallpaper.layer.borderColor = KQColor.line.resolvedColor(with: traitCollection).cgColor
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // As the ring of a theme card: its stroke's middle 3 outside the wallpaper.
        let away = KQSpace.x2 + KQStroke.focus / 2
        ring.frame = bounds
        ring.path = UIBezierPath(roundedRect: wallpaper.frame.insetBy(dx: -away, dy: -away),
                                 cornerRadius: KQRadius.card + away).cgPath
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        restyle()
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }
}

/// The tiles in rows of the column's width from the start of the reading direction, 8 apart both ways.
final class AirWallpaperTileGrid: UIView {
    let tiles: [AirWallpaperTile]

    init(tiles: [AirWallpaperTile]) {
        self.tiles = tiles
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.wallpaper.tiles"
        tiles.forEach { addSubview($0) }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Lays the tiles out in rows of `width`; the height they take.
    @discardableResult
    private func place(width: CGFloat, lay: Bool) -> CGFloat {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        // The ring of a tile stands 4 outside it.
        let ringRoom = KQSpace.x2 + KQStroke.focus
        var x = ringRoom, y = ringRoom, rowHeight: CGFloat = 0
        for tile in tiles {
            let size = tile.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
            if x > ringRoom && x + size.width > width - ringRoom {
                x = ringRoom
                y += rowHeight + KQSpace.x8
                rowHeight = 0
            }
            if lay {
                let left = rightToLeft ? width - x - size.width : x
                tile.frame = CGRect(x: left, y: y, width: size.width, height: size.height)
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

    /// A direction forced on the grid (the language picked in the app, a test) places the tiles again from the other
    /// side.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }
}

/// The conversation of the text settings (AirTypePreview, the real bubbles) over the wallpaper being chosen, on the
/// side in force, in a card of the column.
final class AirWallpaperPreview: UIView {
    let wallpaper = ChatWallpaperView()
    let conversation = AirTypePreview()

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "settings.wallpaper.preview"
        isAccessibilityElement = true
        accessibilityLabel = String(localized: "settings_text_preview")
        clipsToBounds = true
        layer.cornerRadius = KQRadius.card
        conversation.isUserInteractionEnabled = false
        conversation.accessibilityElementsHidden = true
        addSubview(wallpaper)
        addSubview(conversation)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Room over and under the conversation, so the wallpaper shows around it.
    private static let room = KQSpace.x24

    private func conversationHeight(_ width: CGFloat) -> CGFloat {
        return conversation.sizeThatFits(CGSize(width: max(0, width - 2 * KQSpace.x12), height: .greatestFiniteMagnitude)).height
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        wallpaper.frame = bounds
        let height = conversationHeight(bounds.width)
        conversation.frame = CGRect(x: KQSpace.x12, y: AirWallpaperPreview.room, width: max(0, bounds.width - 2 * KQSpace.x12),
                                    height: height)
        if abs(height + 2 * AirWallpaperPreview.room - bounds.height) > 0.5 {
            invalidateIntrinsicContentSize()
        }
    }

    override var intrinsicContentSize: CGSize {
        let width = bounds.width > 0 ? bounds.width : UIScreen.main.bounds.width - 2 * KQSpace.x16
        return CGSize(width: UIViewNoIntrinsicMetric, height: conversationHeight(width) + 2 * AirWallpaperPreview.room)
    }

    /// A direction forced on the preview lays the conversation out in it; the wallpaper never mirrors.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                conversation.semanticContentAttribute = semanticContentAttribute
                setNeedsLayout()
            }
        }
    }
}

/// KHANDAQ (redesign v2, C11 `wallpaper`; Android 084ec4ee0): Your photo as the kit's row with the image glyph, on a card
/// of its own under the tiles, in place of the last tile. Before a photo, or without its file, it opens the picker (its
/// chevron); with a photo it is an answer of the choice: its check while chosen, a tap marks it. The ring of the work
/// stands at its end while the picture is being decoded, blurred or written.
final class AirWallpaperPhotoRow: UIControl {
    private let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    private let chevron = UIImageView(image: AirIcon.image("chevron-right"))
    private let check = UIImageView(image: AirIcon.image("check"))
    let progress = UIActivityIndicatorView(activityIndicatorStyle: .medium)
    /// Whether a photo is held (chosen here or written with its file).
    private(set) var hasPhoto = false
    /// Whether the photo is the choice of the screen now.
    private(set) var isChosen = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityIdentifier = "settings.wallpaper.photo"
        accessibilityLabel = String(localized: "settings_wallpaper_photo")
        let glyph = UIImageView(image: AirIcon.image("image"))
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        titleLabel.text = String(localized: "settings_wallpaper_photo")
        chevron.tintColor = KQColor.ink2
        chevron.contentMode = .scaleAspectFit
        check.tintColor = KQColor.accent
        check.contentMode = .scaleAspectFit
        progress.hidesWhenStopped = true
        progress.color = KQColor.ink2
        let row = UIStackView(arrangedSubviews: [glyph, titleLabel, progress, check, chevron])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x8
        row.isUserInteractionEnabled = false
        addSubview(row)
        glyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        for mark in [check, chevron] {
            mark.snp.makeConstraints {
                $0.size.equalTo(mark === check ? KQSize.icon : KQSize.iconSmall)
            }
        }
        for view in [glyph, progress, check, chevron] as [UIView] {
            view.setContentHuggingPriority(.required, for: .horizontal)
            view.setContentCompressionResistancePriority(.required, for: .horizontal)
        }
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        show(hasPhoto: false, chosen: false, working: false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(hasPhoto: Bool, chosen: Bool, working: Bool) {
        self.hasPhoto = hasPhoto
        isChosen = hasPhoto && chosen
        chevron.isHidden = hasPhoto || working
        check.isHidden = !isChosen || working
        if working {
            progress.startAnimating()
        }
        else {
            progress.stopAnimating()
        }
        accessibilityTraits = isChosen ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
        applyDirection()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyDirection()
    }

    /// The chevron points to the trailing side in either direction.
    private func applyDirection() {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        chevron.transform = rightToLeft ? CGAffineTransform(scaleX: -1, y: 1) : .identity
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : UIColor.clear
        }
    }
}

/// A setting of the wallpaper chosen: its name at the start of the row and its value at the end, the slider under
/// them, moving by the setting's step.
final class AirWallpaperSlider: UIView {
    let setting: AirWallpaperSetting
    let slider = UISlider()
    private let titleLabel = AirKit.label(.body, color: KQColor.ink)
    let valueLabel = AirKit.label(.body, color: KQColor.ink2)
    /// A value chosen, on its step.
    var onChoose: ((Double) -> Void)?

    init(setting: AirWallpaperSetting) {
        self.setting = setting
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.wallpaper.\(setting.rawValue)"
        titleLabel.text = setting.title
        titleLabel.isAccessibilityElement = false
        valueLabel.isAccessibilityElement = false
        valueLabel.font = KQFont.tabular(valueLabel.font)
        valueLabel.textAlignment = .natural
        valueLabel.setContentHuggingPriority(.required, for: .horizontal)
        valueLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        titleLabel.lineBreakMode = .byTruncatingTail
        slider.minimumValue = Float(setting.range.low)
        slider.maximumValue = Float(setting.range.high)
        slider.isContinuous = false
        slider.minimumTrackTintColor = KQColor.switchOn
        slider.maximumTrackTintColor = KQColor.line
        // KHANDAQ (redesign v2, C11 `wallpaper`; Android 084ec4ee0): the kit's minus and plus at the ends of the slider,
        // the low end at the start in either direction; pictures only, the slider says its value.
        slider.minimumValueImage = AirIcon.image("minus", side: KQSize.iconSmall)
        slider.maximumValueImage = AirIcon.image("plus", side: KQSize.iconSmall)
        slider.tintColor = KQColor.ink2
        slider.accessibilityIdentifier = "settings.wallpaper.\(setting.rawValue).slider"
        slider.accessibilityLabel = setting.title
        slider.addTarget(self, action: #selector(moved), for: .valueChanged)
        let words = UIStackView(arrangedSubviews: [titleLabel, valueLabel])
        words.axis = .horizontal
        words.spacing = KQSpace.x8
        let column = AirKit.column([words, slider], spacing: KQSpace.x4)
        addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        slider.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The value shown and said.
    func show(_ value: Double) {
        slider.value = Float(value)
        valueLabel.text = setting.words(value)
        slider.accessibilityValue = valueLabel.text
    }

    @objc private func moved() {
        let value = setting.snapped(Double(slider.value))
        show(value)
        onChoose?(value)
    }
}

/// A line of what the fit moved, its words at the start, and on the first line Set back at the end.
final class AirWallpaperFitLine: UIView {
    let words = AirKit.label(.label, weight: 400, color: KQColor.ink, lines: 0)
    let setBackButton: AirButton?

    init(text: String, setBack: AirButton?) {
        setBackButton = setBack
        super.init(frame: .zero)
        words.text = text
        addSubview(words)
        if let button = setBack {
            addSubview(button)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private var buttonSize: CGSize {
        guard let button = setBackButton else {
            return .zero
        }
        let fitted = button.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        return CGSize(width: ceil(fitted.width), height: max(KQSize.targetIos, ceil(fitted.height)))
    }

    private func layout(width: CGFloat) -> (words: CGRect, button: CGRect) {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let button = buttonSize
        let gap = button.width > 0 ? KQSpace.x12 : 0
        let wordsWidth = max(0, width - button.width - gap)
        let wordsHeight = ceil(words.sizeThatFits(CGSize(width: wordsWidth, height: .greatestFiniteMagnitude)).height)
        let height = max(wordsHeight, button.height)
        let wordsX = rightToLeft ? width - wordsWidth : 0
        let buttonX = rightToLeft ? 0 : width - button.width
        return (CGRect(x: wordsX, y: (height - wordsHeight) / 2, width: wordsWidth, height: wordsHeight),
                CGRect(x: buttonX, y: (height - button.height) / 2, width: button.width, height: button.height))
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let frames = layout(width: bounds.width)
        words.frame = frames.words
        words.textAlignment = effectiveUserInterfaceLayoutDirection == .rightToLeft ? .right : .left
        setBackButton?.frame = frames.button
        if abs(max(frames.words.maxY, frames.button.maxY) - bounds.height) > 0.5 {
            invalidateIntrinsicContentSize()
        }
    }

    override var intrinsicContentSize: CGSize {
        let width = bounds.width > 0 ? bounds.width : UIScreen.main.bounds.width - 2 * KQSpace.x16
        let frames = layout(width: width)
        return CGSize(width: UIViewNoIntrinsicMetric, height: max(frames.words.maxY, frames.button.maxY))
    }

    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }
}

/// KHANDAQ (task 16, stage 3, part 1): Settings > Appearance > Chat wallpaper (design/DESIGN.md, "Chat backgrounds"):
/// the conversation of the text settings over the wallpaper being chosen on the side in force; the lines of what the
/// fit moved, Set back on the first, and the warnings; the tiles None, Gradient, Radial and the nine patterns, each drawn
/// at the settings carried between them; the sliders of the one chosen; and from the first change on the bar of
/// Cancel and Apply. Each choice fits the light side and the night side in force at once (derive.fit_both): what the
/// preview shows is what Apply writes. Opening fits nothing; nothing is written until Apply, which makes the app again
/// on the new wallpaper; Cancel, Back, leaving the screen and the app going to the background put back what it opened
/// with.
///
/// KHANDAQ (task 16, stage 3, part 2, "A wallpaper for one chat, in detail"): the same screen for one chat, titled with
/// its name, opening on what the chat draws (its own entry, else the wallpaper of every chat), with Solid colour last
/// among the tiles (the ground swatches of Your colours, a swatch for both sides, Other colour for the side in force,
/// and Brightness; a warning row per side it blends on, with Fix) and Reset for this chat at the bottom while the chat
/// has its own entry. Apply writes the chat's entry only (derive.write_chat_background) and the chat's conversations
/// draw it at once, without making the app again; Reset for this chat acts at once. Once the chat or what the screen
/// was opened from went, Apply and Reset write nothing.
final class AirChatWallpaperController: AirScrollController {
    /// Apply makes the app again on the wallpaper applied; a test keeps the app around it as it is.
    var announcesChanges = true
    /// "Other colour": the system's picker without alpha, from the colour shown; a test stands in.
    lazy var pickColour: (UInt32, @escaping (UInt32) -> Void) -> Void = { [weak self] colour, picked in
        self?.presentPicker(colour, picked: picked)
    }

    /// The chat whose own wallpaper the screen sets; nil for the wallpaper of every chat.
    let chat: ChatWallpaperTarget?

    /// The wallpaper the screen opened with, as written: on a chat's screen, what the chat draws.
    private(set) var start = KQBackground.none
    private var startSettings = AirWallpaperSettings()
    /// Whether the chat has an entry of its own: Reset for this chat stands then.
    private(set) var hasOwnEntry = false
    /// The tile chosen; nil while the wallpaper has no tile (a photo; a solid colour on the screen of every chat).
    private(set) var tile: AirWallpaperTileKind?
    private(set) var settings = AirWallpaperSettings()
    /// The colours of the Solid colour tile: the chat's own solid colour, the one chosen here, else the standard sand.
    private(set) var solid = AirSolidColour.standard
    private var startSolid = AirSolidColour.standard
    /// KHANDAQ (task 16, stage 3, part 3): Your photo: the photo the tile holds (its entry: id, dims, blur, samples)
    /// and the one the screen opened with; the picture of a photo chosen here (upright and scaled, unblurred) and the
    /// preview (blurred as it will be stored, or the stored file decoded): two bitmaps at most.
    private(set) var photo: KQBackground?
    private var startPhoto: KQBackground?
    private var photoPicture: CGImage?
    private(set) var photoPreview: CGImage?
    /// Whether the photo was chosen on this screen and is not written yet: Blur stands for it alone.
    private(set) var photoIsNew = false
    /// Whether a picture is being decoded, blurred or encoded, and whether Apply waits for it.
    private(set) var working = false
    private(set) var applyWaiting = false
    /// The work on pictures by generation: what an older one gives (Cancel, another photo) is dropped.
    private var photoGeneration = 0
    /// Whether the last picture chosen did not open.
    private(set) var photoFailed = false
    /// The picker; a test stands in. It gives the bytes of the file chosen, nil when cancelled.
    lazy var pickPhoto: (@escaping (Data?) -> Void) -> Void = { [weak self] picked in
        self?.presentPhotoPicker(picked)
    }
    private var photoPicked: ((Data?) -> Void)?
    /// The screen's longer side in pixels, the most a photo is kept at.
    var screenLongest = Int(Swift.max(UIScreen.main.nativeBounds.width, UIScreen.main.nativeBounds.height))
    /// The work on pictures done at once on the main thread: a test.
    var photoWorkAtOnce = false
    /// What the fit of the last choice gave; nil when no choice was fitted (as opened, after Cancel and Apply).
    private(set) var fit: KQBackgroundFit?
    /// Set back: the person's own values, the fit's moves put back.
    private(set) var heldBack = false
    /// The fixes of a solid colour that blends, by side, kept for the wallpaper and the palettes they were found for.
    private var solidFixCache: (background: KQBackground, palettes: [KQVariant: [UInt32]], fixes: [KQVariant: UInt32?])?
    private var picking: ((UInt32) -> Void)?

    /// The tiles draw from their own bitmaps, not the two a conversation keeps.
    private let tileBitmaps = KQPatternTiles(limit: 2 * KQBackgroundTokens.order.count)
    let preview = AirWallpaperPreview()
    let fitList = AirKit.column([], spacing: KQSpace.x8)
    let warningLabel = AirKit.label(.label, weight: 400, color: KQColor.ink, lines: 0)
    /// A solid colour's warnings, a row per side it blends on, each with Fix when there is a fix.
    let solidWarnings = AirKit.column([], spacing: KQSpace.x8)
    /// KHANDAQ (redesign v2, C11 `wallpaper`): every tile but Your photo, which is the row under them (photoRow).
    private(set) lazy var tiles: [AirWallpaperTile] = (chat == nil ? AirWallpaperTileKind.all : AirWallpaperTileKind.forChat)
        .filter { $0 != .photo }
        .map { AirWallpaperTile(kind: $0, tiles: tileBitmaps) }
    let photoRow = AirWallpaperPhotoRow()
    private(set) lazy var grid = AirWallpaperTileGrid(tiles: tiles)
    /// The ground swatches of Your colours and Other colour, for the Solid colour of a chat.
    let solidGroup = AirColourGroup(seed: .ground, offersThemes: false)
    let sliders: [AirWallpaperSlider] = AirWallpaperSetting.allCases.map { AirWallpaperSlider(setting: $0) }
    private var slidersSection: UIStackView?
    let resetButton = AirButton(style: .normal, title: String(localized: "chat_wallpaper_reset"))
    /// KHANDAQ (task 16, stage 3, part 3): "This picture could not be opened", "To change the blur, choose the photo
    /// again" and "Choose another photo".
    let photoLine = AirKit.label(.label, weight: 400, color: KQColor.ink, lines: 0)
    let blurNote = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    let choosePhotoButton = AirButton(style: .normal, title: String(localized: "settings_wallpaper_photo_another"))
    private var resetSection: UIStackView?
    let bar = AirThemePreviewBar()

    init(chat: ChatWallpaperTarget? = nil) {
        self.chat = chat
        super.init(nibName: nil, bundle: nil)
        title = chat?.name ?? String(localized: "settings_chat_wallpaper")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = chat == nil ? "settings.wallpaper.screen" : "chat.wallpaper.screen"
        adjustsForKeyboard = false
        // The screen gives the preview its picture (two bitmaps at most): it decodes none of its own.
        preview.wallpaper.loadsStoredPhoto = false
        takeStart()

        fitList.accessibilityIdentifier = "settings.wallpaper.fit"
        warningLabel.accessibilityIdentifier = "settings.wallpaper.warning"
        solidWarnings.accessibilityIdentifier = "settings.wallpaper.solid.warnings"
        photoLine.accessibilityIdentifier = "settings.wallpaper.photo.line"
        photoLine.text = String(localized: "settings_wallpaper_photo_failed")
        addSection(nil, views: [preview, fitList, warningLabel, solidWarnings, photoLine])
        addSection(nil, views: [grid])
        for tile in tiles {
            tile.addTarget(self, action: #selector(tileChosen(_:)), for: .touchUpInside)
        }
        photoRow.addTarget(self, action: #selector(photoRowChosen), for: .touchUpInside)
        addSection(nil, rows: [photoRow])
        solidGroup.accessibilityIdentifier = "settings.wallpaper.solid"
        for chip in solidGroup.swatchChips {
            chip.addTarget(self, action: #selector(swatchChosen(_:)), for: .touchUpInside)
        }
        solidGroup.otherChip.addTarget(self, action: #selector(otherChosen), for: .touchUpInside)
        for slider in sliders {
            slider.onChoose = { [weak self] value in
                self?.choose(slider.setting, value)
            }
        }
        blurNote.accessibilityIdentifier = "settings.wallpaper.photo.blur-note"
        blurNote.text = String(localized: "settings_wallpaper_photo_blur_note")
        choosePhotoButton.accessibilityIdentifier = "settings.wallpaper.photo.another"
        choosePhotoButton.addTarget(self, action: #selector(choosePhotoTapped), for: .touchUpInside)
        // As wide as its words, at the start of the line.
        choosePhotoButton.snp.makeConstraints {
            $0.width.equalTo(0).priority(1.0)
        }
        slidersSection = addSection(nil, views: [solidGroup] + sliders + [blurNote, AirKit.leading(choosePhotoButton)])
        if chat != nil {
            resetButton.accessibilityIdentifier = "chat.wallpaper.reset"
            resetButton.addTarget(self, action: #selector(resetChosen), for: .touchUpInside)
            resetSection = addSection(nil, views: [AirKit.leading(resetButton)])
            // As wide as its words, at the start of the line: an AirButton has no width of its own.
            resetButton.snp.makeConstraints {
                $0.width.equalTo(0).priority(1.0)
            }
        }

        view.addSubview(bar)
        bar.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
        }
        bar.cancelButton.addTarget(self, action: #selector(cancelChosen), for: .touchUpInside)
        bar.applyButton.addTarget(self, action: #selector(applyChosen), for: .touchUpInside)
        NotificationCenter.default.addObserver(self, selector: #selector(wentToBackground),
                                               name: .UIApplicationDidEnterBackground, object: nil)
        showState()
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

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // Back: what the screen opened with, nothing written; the work on a picture dropped and its bitmaps gone.
        if isMovingFromParentViewController {
            cancel()
            photoGeneration += 1
            working = false
            photoPicture = nil
            photoPreview = nil
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The other side: the preview and the warnings of the wallpaper as it stands; nothing is fitted again.
        if traitCollection.userInterfaceStyle != previousTraitCollection?.userInterfaceStyle {
            showState()
        }
    }

    // MARK: - What the screen holds

    /// Whether the chat and what the screen was opened from are still there; always for the screen of every chat.
    var isThere: Bool {
        return chat?.isThere() ?? true
    }

    /// What the screen opens on, as written: the wallpaper of every chat, or what the chat draws.
    private func takeStart() {
        // What draws: a photo whose file is not there opens as none (part 3).
        if let chat = chat {
            start = ThemeAppearance.drawnBackground(forChat: chat.key)
            hasOwnEntry = ThemeAppearance.hasOwnBackground(chat: chat.key)
        }
        else {
            start = ThemeAppearance.drawnBackground(forChat: nil)
            hasOwnEntry = false
        }
        photoGeneration += 1
        working = false
        applyWaiting = false
        photoFailed = false
        photoPicture = nil
        photoPreview = nil
        photoIsNew = false
        if start.kind == .photo {
            // The samples the entry keeps, else taken again from the file in memory, written only at Apply.
            start.samples = KQPhotos.storedSamples(ThemeAppearance.storedEntry(forChat: chat?.key))
            startPhoto = start
            loadStoredPreview()
        }
        else {
            startPhoto = nil
        }
        photo = startPhoto
        startSettings = AirWallpaperSettings().taking(start)
        startSolid = AirSolidColour.of(start) ?? AirSolidColour.standard
        tile = AirWallpaperTileKind.of(start, offersSolid: chat != nil)
        settings = startSettings
        solid = startSolid
        fit = nil
        heldBack = false
    }

    /// The light side and the night side in force (dark, or black when the profile asks for it) of the palette in
    /// force: what a choice is fitted on.
    var palettes: [KQVariant: [UInt32]] {
        let palette = KQPalette.current
        let night: KQVariant = palette.black ? .black : .dark
        return [.light: palette.light, night: palette.dark]
    }

    /// The seeds of the palette in force by side, the person's colours laid over their base: what a solid colour's
    /// fix is found over (the fix of the ground seed of Your colours).
    private var seedsInForce: [KQVariant: KQSeeds] {
        let colours = ThemeAppearance.coloursToEdit()
        let custom = ThemeAppearance.isCustom
        var out: [KQVariant: KQSeeds] = [:]
        for variant in palettes.keys {
            let own = custom ? (variant == .light ? colours.light : colours.dark) : KQSeeds()
            out[variant] = KQDerive.themeSeeds(colours.base, variant: variant).laying(own)
        }
        return out
    }

    /// Whether the screen draws the dark side.
    private var showsDark: Bool {
        return (viewIfLoaded?.traitCollection ?? traitCollection).userInterfaceStyle == .dark
    }

    /// The wallpaper with the person's own values.
    var chosen: KQBackground {
        return tile.map { $0.background(settings, solid: solid, photo: photo) } ?? start
    }

    /// A photo's two samples as colours, what the fit and the warnings of a photo read; nil for another kind.
    private func photoSamples(of background: KQBackground) -> [UInt32]? {
        guard background.kind == .photo else {
            return nil
        }
        return (background.samples ?? photo?.samples)?.compactMap(KQDerive.colour)
    }

    /// What the preview shows and Apply writes: the fit's wallpaper, or after Set back the person's own.
    var shown: KQBackground {
        guard let fit = fit, !heldBack else {
            return chosen
        }
        return fit.background
    }

    /// What the fit moved, in order; none after Set back.
    var moves: [KQBackgroundMove] {
        return heldBack ? [] : fit?.moved ?? []
    }

    /// The sides on which the bubbles blend into what is shown.
    var blendingSides: [KQVariant] {
        let shown = self.shown
        return KQBackgrounds.blending(palettes, shown, photoSamples: photoSamples(of: shown))
    }

    /// The fix of a solid colour shown that blends, on each side it blends on (nil where none clears it); empty for
    /// another kind or none that blends.
    var solidFixes: [KQVariant: UInt32?] {
        let shown = self.shown, palettes = self.palettes
        guard shown.kind == .solid else {
            return [:]
        }
        if let cached = solidFixCache, cached.background == shown, cached.palettes == palettes {
            return cached.fixes
        }
        let sides = KQBackgrounds.blending(palettes, shown)
        let fixes = sides.isEmpty ? [:] : KQBackgrounds.solidFixes(shown, sides: sides, seeds: seedsInForce)
        solidFixCache = (shown, palettes, fixes)
        return fixes
    }

    /// Whether what is shown differs from what the screen opened with: the bar stands then.
    var hasChanges: Bool {
        return shown != start
    }

    // MARK: - Choices

    /// A tile: its wallpaper at the settings carried, fitted. What carries is what the sliders show: a value the fit
    /// moved, unless Set back put the person's back.
    func choose(_ kind: AirWallpaperTileKind) {
        guard kind != .solid || chat != nil else {
            return
        }
        // Your photo before a photo: the picker; a photo chosen there marks the tile.
        guard kind != .photo || photo != nil else {
            openPicker()
            return
        }
        settings = settings.taking(shown)
        tile = kind
        refit()
    }

    /// A setting of the wallpaper chosen, the others as the sliders show them, fitted.
    func choose(_ setting: AirWallpaperSetting, _ value: Double) {
        settings = settings.taking(shown)
        let value = setting.snapped(value)
        switch setting {
            case .intensity:
                settings.intensity = value
            case .scale:
                settings.scale = value
            case .brightness:
                settings.brightness = value
            case .dim:
                // The side in force; the other side keeps what the sliders show.
                guard var held = photoShown() else {
                    return
                }
                if showsDark {
                    held.dimDark = value
                }
                else {
                    held.dimLight = value
                }
                photo = held
            case .blur:
                chooseBlur(Int(value.rounded()))
                return
        }
        refit()
    }

    /// KHANDAQ (task 16, stage 3, part 2): a ground swatch of Your colours: its light and its dark colour, both sides,
    /// as the Solid colour chosen.
    func chooseSwatch(_ index: Int) {
        guard chat != nil, solidGroup.swatches.indices.contains(index) else {
            return
        }
        let swatch = solidGroup.swatches[index]
        settings = settings.taking(shown)
        solid = AirSolidColour(light: swatch.light, dark: swatch.dark)
        tile = .solid
        refit()
    }

    /// KHANDAQ (task 16, stage 3, part 2): Other colour: the colour of the side in force only; the other side keeps what
    /// it had.
    func chooseOther(_ colour: UInt32) {
        guard chat != nil else {
            return
        }
        settings = settings.taking(shown)
        if showsDark {
            solid.dark = colour | 0xFF
        }
        else {
            solid.light = colour | 0xFF
        }
        tile = .solid
        refit()
    }

    /// KHANDAQ (task 16, stage 3, part 2): Fix on a solid colour's warning of a side: that side's colour becomes the fix
    /// (derive.fit_both); the other side stays.
    func fixSolid(_ side: KQVariant) {
        guard chat != nil, shown.kind == .solid, let fix = solidFixes[side] ?? nil else {
            return
        }
        settings = settings.taking(shown)
        if side == .light {
            solid.light = fix
        }
        else {
            solid.dark = fix
        }
        tile = .solid
        refit()
    }

    /// Set back: the person's values, which Apply then writes; the warning stays.
    func setBack() {
        guard fit != nil, !heldBack else {
            return
        }
        heldBack = true
        showState()
    }

    /// Cancel: what the screen opened with, the bar gone; nothing is written. The work on a picture is dropped.
    func cancel() {
        let hadNewPhoto = photoIsNew
        tile = AirWallpaperTileKind.of(start, offersSolid: chat != nil)
        settings = startSettings
        solid = startSolid
        fit = nil
        heldBack = false
        photoGeneration += 1
        working = false
        applyWaiting = false
        photoFailed = false
        photoPicture = nil
        photoIsNew = false
        photo = startPhoto
        if hadNewPhoto {
            photoPreview = nil
            loadStoredPreview()
        }
        showState()
    }

    /// Apply: what the preview shows written as the wallpaper of every chat, and the app made again on it; on a chat's
    /// screen as the chat's entry, which its conversations draw at once. Nothing once the chat or what the screen was
    /// opened from went.
    @discardableResult
    func apply() -> Bool {
        guard hasChanges else {
            return false
        }
        guard isThere else {
            leaveForGone()
            return false
        }
        // KHANDAQ (task 16, stage 3, part 3): a photo chosen here goes to its file first: Apply pressed while a picture
        // is still being made is taken, and the file, the document and the sweep follow in that order.
        if shown.kind == .photo && photoIsNew {
            applyWaiting = true
            if !working {
                writePhotoFile()
            }
            showState()
            return true
        }
        return writeApplied()
    }

    /// The new photo encoded by the ladder and written to its file off the main thread, then the document.
    private func writePhotoFile() {
        guard isThere else {
            applyWaiting = false
            leaveForGone()
            return
        }
        guard let id = shown.photo, let folder = ChatWallpaperPhotos.folder, let picture = photoPreview else {
            applyWaiting = false
            ChatWallpaperPhotoLog.note("Wallpaper photo: nothing to write")
            return
        }
        working = true
        let generation = photoGeneration
        // Held from its file to its entry: a sweep meanwhile passes over it.
        ChatWallpaperPhotos.hold(id)
        runPhotoWork({ () -> Bool in
            guard let data = ChatWallpaperPhotos.encode(picture) else {
                ChatWallpaperPhotoLog.note("Wallpaper photo: the encoding failed (\(picture.width) x \(picture.height) px)")
                return false
            }
            return (try? ChatWallpaperPhotos.write(data, id: id, in: folder)) != nil
        }, then: { [weak self] written in
            guard let self = self, self.photoGeneration == generation else {
                // Dropped (Cancel, another photo, the screen gone): a file that landed goes with a sweep, now.
                ChatWallpaperPhotos.release(id)
                ThemeAppearance.sweepPhotos()
                return
            }
            self.working = false
            self.applyWaiting = false
            guard written, self.isThere else {
                ChatWallpaperPhotos.release(id)
                ThemeAppearance.sweepPhotos()
                self.showState()
                if !self.isThere {
                    self.leaveForGone()
                }
                return
            }
            // Written: the picture kept for a new photo goes; Blur gives way to its line.
            self.photoIsNew = false
            self.photoPicture = nil
            self.writeApplied()
            ChatWallpaperPhotos.release(id)
        })
    }

    /// The document written with what is shown, and the sweep after it (ThemeAppearance).
    @discardableResult
    private func writeApplied() -> Bool {
        let written = shown
        if let chat = chat {
            guard ThemeAppearance.applyChatBackground(written, chat: chat.key) else {
                return false
            }
            hasOwnEntry = true
        }
        start = written
        startSettings = settings.taking(written)
        startSolid = AirSolidColour.of(written) ?? solid
        settings = startSettings
        solid = startSolid
        if written.kind == .photo {
            startPhoto = written
            photo = written
        }
        tile = AirWallpaperTileKind.of(written, offersSolid: chat != nil)
        fit = nil
        heldBack = false
        showState()
        if chat == nil {
            ThemeAppearance.applyBackground(written, announce: announcesChanges)
        }
        return true
    }

    /// KHANDAQ (task 16, stage 3, part 2): Reset for this chat: at once, without a question, the chat's entry goes; the
    /// screen stays and shows the wallpaper of every chat, the bar gone. Nothing once the chat or what the screen was
    /// opened from went.
    @discardableResult
    func resetForChat() -> Bool {
        guard let chat = chat, hasOwnEntry else {
            return false
        }
        guard isThere else {
            leaveForGone()
            return false
        }
        guard ThemeAppearance.resetChatBackground(chat: chat.key) else {
            return false
        }
        takeStart()
        showState()
        return true
    }

    /// The chat or what the screen was opened from went: the screen goes, writing nothing.
    private func leaveForGone() {
        guard let navigation = navigationController, navigation.topViewController === self else {
            return
        }
        navigation.popViewController(animated: true)
    }

    /// The choice fitted on both sides at once, once.
    private func refit() {
        heldBack = false
        let chosen = self.chosen
        fit = tile == nil ? nil : KQBackgrounds.fitBoth(palettes, chosen, photoSamples: photoSamples(of: chosen),
                                                       seeds: seedsInForce)
        showState()
    }

    // MARK: - Your photo

    /// The photo as the sliders show it (a dim the fit moved included); nil without a photo.
    private func photoShown() -> KQBackground? {
        guard var held = photo else {
            return nil
        }
        if shown.kind == .photo {
            held.dimLight = shown.dimLight ?? held.dimLight
            held.dimDark = shown.dimDark ?? held.dimDark
        }
        return held
    }

    /// The work on a picture off the main thread, its result on the main thread; at once in a test.
    private func runPhotoWork<T>(_ work: @escaping () -> T, then: @escaping (T) -> Void) {
        if photoWorkAtOnce {
            then(work())
            return
        }
        ChatWallpaperPhotos.queue.async {
            let result = work()
            DispatchQueue.main.async {
                then(result)
            }
        }
    }

    /// The stored photo's file decoded for the preview and the tile, and its samples taken again when the entry has
    /// none (in memory, written only at Apply).
    private func loadStoredPreview() {
        guard let id = startPhoto?.photo else {
            return
        }
        let generation = photoGeneration, side = screenLongest
        let needsSamples = startPhoto?.samples == nil
        working = true
        runPhotoWork({ () -> (CGImage?, [String]?) in
            let image = ChatWallpaperPhotos.load(id, maxPixel: side)
            return (image, needsSamples ? image.flatMap(ChatWallpaperPhotos.samples) : nil)
        }, then: { [weak self] result in
            guard let self = self, self.photoGeneration == generation else {
                return
            }
            self.working = false
            self.photoPreview = result.0
            if let samples = result.1 {
                self.startPhoto?.samples = samples
                self.start.samples = samples
                if self.photo?.photo == id {
                    self.photo?.samples = samples
                }
            }
            self.showState()
        })
    }

    /// The picker opened, unless the chat or what the screen was opened from went.
    func openPicker() {
        guard isThere else {
            leaveForGone()
            return
        }
        pickPhoto { [weak self] data in
            self?.takePicked(data)
        }
    }

    /// The bytes of a picture chosen: decoded at the size it is kept at, upright, off the main thread; then the tile
    /// holds it at blur 0 with the dim of the photo it replaces (KQPhotos.photoEntry). Nil (cancelled) changes nothing;
    /// a picture that does not decode says so in the screen's line, the screen as it was.
    func takePicked(_ data: Data?) {
        guard let data = data, isThere else {
            return
        }
        photoGeneration += 1
        let generation = photoGeneration, side = screenLongest
        let replaced = photoShown()?.fields
        working = true
        photoFailed = false
        showState()
        runPhotoWork({ () -> (CGImage, [String]?)? in
            guard let picture = ChatWallpaperPhotos.decode(data, screenLongest: side) else {
                return nil
            }
            return (picture, ChatWallpaperPhotos.samples(picture))
        }, then: { [weak self] result in
            guard let self = self, self.photoGeneration == generation, self.isThere else {
                return
            }
            self.working = false
            guard let (picture, samples) = result, let taken = samples else {
                self.photoFailed = true
                self.showState()
                return
            }
            self.photoPicture = picture
            self.photoPreview = picture
            self.photoIsNew = true
            self.photo = KQPhotos.photoEntry(photo: ChatWallpaperPhotos.newId(), samples: taken, replaced: replaced)
            self.settings = self.settings.taking(self.shown)
            self.tile = .photo
            self.refit()
        })
    }

    /// Blur on a photo chosen here: the preview blurred again off the main thread, its samples taken again.
    private func chooseBlur(_ blur: Int) {
        guard photoIsNew, let picture = photoPicture, var held = photoShown() else {
            return
        }
        photoGeneration += 1
        let generation = photoGeneration
        held.blur = blur
        photo = held
        working = true
        showState()
        runPhotoWork({ () -> (CGImage, [String]?)? in
            guard let preview = ChatWallpaperPhotos.blurred(picture, blur: blur) else {
                return nil
            }
            return (preview, ChatWallpaperPhotos.samples(preview))
        }, then: { [weak self] result in
            guard let self = self, self.photoGeneration == generation, self.isThere else {
                return
            }
            self.working = false
            if let (preview, samples) = result {
                self.photoPreview = preview
                self.photo?.samples = samples ?? self.photo?.samples
            }
            self.refit()
            if self.applyWaiting {
                self.writePhotoFile()
            }
        })
    }

    @objc private func choosePhotoTapped() {
        openPicker()
    }

    private func presentPhotoPicker(_ picked: @escaping (Data?) -> Void) {
        // Images only, one; no Photos permission is asked for it.
        var configuration = PHPickerConfiguration()
        configuration.filter = .images
        configuration.selectionLimit = 1
        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = self
        photoPicked = picked
        present(picker, animated: true, completion: nil)
    }

    // MARK: - Showing

    /// The words of a move: the setting, its new value, and the side that forced it when only one did.
    static func words(_ move: KQBackgroundMove) -> String {
        let setting = AirWallpaperSetting(rawValue: move.setting)
        let name = setting?.title ?? move.setting
        let value = setting?.words(move.to) ?? "\(move.to)"
        switch sideWord(move.sides) {
            case .some(false):
                return String(localized: "settings_wallpaper_moved_light", name, value)
            case .some(true):
                return String(localized: "settings_wallpaper_moved_dark", name, value)
            case .none:
                return String(localized: "settings_wallpaper_moved", name, value)
        }
    }

    /// The warning of the sides that blend; nil when none does.
    static func warning(_ sides: [KQVariant]) -> String? {
        guard !sides.isEmpty else {
            return nil
        }
        switch sideWord(sides) {
            case .some(false):
                return String(localized: "settings_wallpaper_blends_light")
            case .some(true):
                return String(localized: "settings_wallpaper_blends_dark")
            case .none:
                return String(localized: "settings_colours_blends")
        }
    }

    /// The side named when only one forced a line: false for the light theme, true for the dark (the black side is
    /// said as the dark theme); nil when both did.
    private static func sideWord(_ sides: [KQVariant]) -> Bool? {
        let dark = Set(sides.map { $0.isDark })
        return dark.count == 1 ? dark.first : nil
    }

    /// The screen as the choice, the fit and the side say.
    private func showState() {
        guard isViewLoaded else {
            return
        }
        let shown = self.shown
        preview.wallpaper.shown = shown
        preview.wallpaper.photoImage = shown.kind == .photo ? photoPreview : nil
        // Every tile at the settings as the sliders show them; Your photo with its picture, or empty.
        let carried = settings.taking(shown)
        let heldPhoto = tile == .photo && shown.kind == .photo ? shown : photo
        for tileView in tiles {
            tileView.wallpaper.shown = tileView.kind.background(carried, solid: solid, photo: heldPhoto)
            tileView.isMarked = tileView.kind == tile
        }
        photoRow.show(hasPhoto: photo != nil, chosen: tile == .photo, working: working)
        let rightToLeft = view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        fitList.arrangedSubviews.forEach { $0.removeFromSuperview() }
        for (index, move) in moves.enumerated() {
            var button: AirButton?
            if index == 0 {
                let setBack = AirButton(style: .normal, title: String(localized: "settings_wallpaper_set_back"))
                setBack.accessibilityIdentifier = "settings.wallpaper.set-back"
                setBack.accessibilityHint = AirChatWallpaperController.words(move)
                setBack.onTap { [weak self] in
                    self?.setBack()
                }
                button = setBack
            }
            let line = AirWallpaperFitLine(text: AirChatWallpaperController.words(move), setBack: button)
            line.words.accessibilityIdentifier = "settings.wallpaper.fit.\(index)"
            // A line made after the screen reads in the screen's direction, whatever the appearance proxy gave it.
            AirChatWallpaperController.direct(line, rightToLeft: rightToLeft)
            fitList.addArrangedSubview(line)
        }
        fitList.isHidden = fitList.arrangedSubviews.isEmpty
        showWarnings(shown, rightToLeft: rightToLeft)
        let settingsShown: [AirWallpaperSetting]
        switch shown.kind {
            case .pattern:
                settingsShown = [.intensity, .scale, .brightness]
            case .gradient:
                settingsShown = [.brightness]
            case .solid:
                settingsShown = chat == nil ? [] : [.brightness]
            case .photo:
                // Dim of the side in force; Blur only for a photo chosen here and not written yet (#902).
                settingsShown = photoIsNew ? [.dim, .blur] : [.dim]
            case .none:
                settingsShown = []
        }
        for slider in sliders {
            slider.isHidden = !settingsShown.contains(slider.setting)
            slider.show(slider.setting.value(of: shown, dark: showsDark) ?? 0)
        }
        let showsPhoto = tile == .photo && photo != nil
        blurNote.isHidden = !(showsPhoto && !photoIsNew)
        choosePhotoButton.superview?.isHidden = !showsPhoto
        photoLine.isHidden = !photoFailed
        let showsSolid = chat != nil && tile == .solid
        solidGroup.isHidden = !showsSolid
        if showsSolid {
            solidGroup.show(inDark: showsDark, light: solid.light, dark: solid.dark)
        }
        slidersSection?.isHidden = settingsShown.isEmpty && !showsSolid && !showsPhoto
        resetSection?.isHidden = !hasOwnEntry
        bar.isHidden = !hasChanges
        bar.showNote(false)
        view.setNeedsLayout()
    }

    /// The warning of the sides that blend; for a chat's solid colour a row per side instead, with Fix where there is
    /// a fix.
    private func showWarnings(_ shown: KQBackground, rightToLeft: Bool) {
        solidWarnings.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let sides = blendingSides
        guard chat != nil, shown.kind == .solid else {
            warningLabel.text = AirChatWallpaperController.warning(sides)
            warningLabel.isHidden = warningLabel.text == nil
            solidWarnings.isHidden = true
            return
        }
        warningLabel.text = nil
        warningLabel.isHidden = true
        let fixes = solidFixes
        // The light side, then the night side in force.
        for side in KQVariant.allCases where sides.contains(side) {
            var button: AirButton?
            let text = AirChatWallpaperController.warning([side]) ?? ""
            if (fixes[side] ?? nil) != nil {
                let fix = AirButton(style: .normal, title: String(localized: "settings_colours_fix"))
                fix.accessibilityIdentifier = "settings.wallpaper.solid.fix.\(side.rawValue)"
                fix.accessibilityHint = text
                fix.onTap { [weak self] in
                    self?.fixSolid(side)
                }
                button = fix
            }
            let line = AirWallpaperFitLine(text: text, setBack: button)
            line.words.accessibilityIdentifier = "settings.wallpaper.solid.warning.\(side.rawValue)"
            AirChatWallpaperController.direct(line, rightToLeft: rightToLeft)
            solidWarnings.addArrangedSubview(line)
        }
        solidWarnings.isHidden = solidWarnings.arrangedSubviews.isEmpty
    }

    /// `view` and everything in it in one direction.
    private static func direct(_ view: UIView, rightToLeft: Bool) {
        view.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        view.subviews.forEach { direct($0, rightToLeft: rightToLeft) }
    }

    // MARK: - Taps

    @objc private func tileChosen(_ sender: AirWallpaperTile) {
        choose(sender.kind)
    }

    /// Your photo's row: the picker before a photo, else the photo chosen.
    @objc private func photoRowChosen() {
        choose(.photo)
    }

    @objc private func swatchChosen(_ sender: AirColourChip) {
        if let index = solidGroup.swatchChips.firstIndex(where: { $0 === sender }) {
            chooseSwatch(index)
        }
    }

    /// Other colour opens on the colour of the side in force (the sand while the chat has no solid colour).
    @objc private func otherChosen() {
        pickColour(solid.side(dark: showsDark)) { [weak self] colour in
            self?.chooseOther(colour)
        }
    }

    @objc private func resetChosen() {
        resetForChat()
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

    // MARK: - Other colour

    private func presentPicker(_ colour: UInt32, picked: @escaping (UInt32) -> Void) {
        let picker = UIColorPickerViewController()
        picker.supportsAlpha = false
        picker.selectedColor = KQColor.rgba(colour)
        picker.delegate = self
        picking = picked
        present(picker, animated: true, completion: nil)
    }
}

extension AirChatWallpaperController: PHPickerViewControllerDelegate {
    /// The file of the item chosen is read at once (it goes when this returns); a Live Photo gives its still.
    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true, completion: nil)
        let picked = photoPicked
        photoPicked = nil
        guard let provider = results.first?.itemProvider else {
            picked?(nil)
            return
        }
        provider.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { url, _ in
            // Empty bytes: a file that could not be read says so, as one that does not decode.
            let data = url.flatMap { try? Data(contentsOf: $0) } ?? Data()
            DispatchQueue.main.async {
                picked?(data)
            }
        }
    }
}

extension AirChatWallpaperController: UIColorPickerViewControllerDelegate {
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
