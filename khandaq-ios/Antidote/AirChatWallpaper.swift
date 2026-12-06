// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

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
/// Radial, a pattern of the set, or Solid colour on a chat's screen (part 2). Your photo has no tile yet: a wallpaper
/// of it marks none.
enum AirWallpaperTileKind: Equatable {
    case none
    case gradient(radial: Bool)
    case pattern(String)
    case solid

    /// The tiles of the screen of every chat in their order: None, Gradient, Radial, the nine patterns.
    static var all: [AirWallpaperTileKind] {
        return [.none, .gradient(radial: false), .gradient(radial: true)] + KQBackgroundTokens.order.map { .pattern($0) }
    }

    /// The tiles of a chat's screen: those of every chat, then Solid colour (design/DESIGN.md, the order of the kinds).
    static var forChat: [AirWallpaperTileKind] {
        return all + [.solid]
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
        }
    }

    /// The tile of a wallpaper; nil for a photo, which has none yet, and for a solid colour where the screen has no
    /// tile of it (the screen of every chat).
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
                return nil
        }
    }

    /// The wallpaper of this tile at the settings carried between the tiles (derive.tile_entry): what is not carried
    /// yet at its default, a pattern's own intensity; Solid colour in `solid`, else the standard sand.
    func background(_ settings: AirWallpaperSettings, solid: AirSolidColour? = nil) -> KQBackground {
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
        }
    }

    /// What the row of Appearance says of the wallpaper of every chat, and the dossier's row of a chat's own: the name
    /// of its tile; "Solid colour" for a solid colour; None for a photo, which this version draws as none.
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

    var title: String {
        switch self {
            case .intensity:
                return String(localized: "settings_wallpaper_intensity")
            case .scale:
                return String(localized: "settings_wallpaper_scale")
            case .brightness:
                return String(localized: "settings_wallpaper_brightness")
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
        let formatter = NumberFormatter()
        formatter.numberStyle = .percent
        // The language's own percent, as the text size writes it, whatever the phone's region writes ("%35" in
        // Turkey); Arabic in its own digits and sign ("٣٥٪"), which a locale of the language alone does not always
        // give: the digits are made the language's at the end too (AppDigits).
        formatter.locale = Locale(identifier: language == "ar" ? "ar@numbers=arab" : language)
        formatter.maximumFractionDigits = 0
        let rounded = (value * 100).rounded() / 100
        if self == .brightness && rounded > 0 {
            formatter.positivePrefix = formatter.plusSign + formatter.positivePrefix
        }
        let text = formatter.string(from: NSNumber(value: rounded == 0 ? 0 : rounded)) ?? "\(Int((value * 100).rounded())) %"
        return AppDigits.local(text, language: language)
    }

    /// Its value in a wallpaper.
    func value(of background: KQBackground) -> Double? {
        switch self {
            case .intensity:
                return background.intensity
            case .scale:
                return background.scale
            case .brightness:
                return background.brightness
        }
    }
}

/// A tile of Chat wallpaper: the wallpaper drawn as it will be at the settings carried, at the size of a theme card,
/// with its name under it; one button named by its name, said selected and ringed as a theme card when chosen.
final class AirWallpaperTile: UIControl {
    let kind: AirWallpaperTileKind
    let wallpaper = ChatWallpaperView()
    private let nameLabel = AirKit.label(.label, weight: 500, color: KQColor.ink2)
    private let ring = CAShapeLayer()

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
        wallpaper.layer.cornerRadius = KQRadius.card
        wallpaper.layer.borderWidth = KQStroke.hairline
        nameLabel.text = kind.name
        nameLabel.textAlignment = .center
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.isUserInteractionEnabled = false
        ring.fillColor = UIColor.clear.cgColor
        ring.lineWidth = KQStroke.focus
        layer.addSublayer(ring)
        addSubview(wallpaper)
        addSubview(nameLabel)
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

    private func showMark() {
        nameLabel.font = KQFont.font(.label, weight: isMarked ? 600 : 500)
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
    private(set) lazy var tiles: [AirWallpaperTile] = (chat == nil ? AirWallpaperTileKind.all : AirWallpaperTileKind.forChat).map {
        AirWallpaperTile(kind: $0, tiles: tileBitmaps)
    }
    private(set) lazy var grid = AirWallpaperTileGrid(tiles: tiles)
    /// The ground swatches of Your colours and Other colour, for the Solid colour of a chat.
    let solidGroup = AirColourGroup(seed: .ground, offersThemes: false)
    let sliders: [AirWallpaperSlider] = AirWallpaperSetting.allCases.map { AirWallpaperSlider(setting: $0) }
    private var slidersSection: UIStackView?
    let resetButton = AirButton(style: .normal, title: String(localized: "chat_wallpaper_reset"))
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
        takeStart()

        fitList.accessibilityIdentifier = "settings.wallpaper.fit"
        warningLabel.accessibilityIdentifier = "settings.wallpaper.warning"
        solidWarnings.accessibilityIdentifier = "settings.wallpaper.solid.warnings"
        addSection(nil, views: [preview, fitList, warningLabel, solidWarnings])
        addSection(nil, views: [grid])
        for tile in tiles {
            tile.addTarget(self, action: #selector(tileChosen(_:)), for: .touchUpInside)
        }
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
        slidersSection = addSection(nil, views: [solidGroup] + sliders)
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
        // Back: what the screen opened with, nothing written.
        if isMovingFromParentViewController {
            cancel()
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
        if let chat = chat {
            start = ThemeAppearance.background(forChat: chat.key)
            hasOwnEntry = ThemeAppearance.hasOwnBackground(chat: chat.key)
        }
        else {
            start = ThemeAppearance.background
            hasOwnEntry = false
        }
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
        return tile.map { $0.background(settings, solid: solid) } ?? start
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
        return KQBackgrounds.blending(palettes, shown)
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

    /// Cancel: what the screen opened with, the bar gone; nothing is written.
    func cancel() {
        tile = AirWallpaperTileKind.of(start, offersSolid: chat != nil)
        settings = startSettings
        solid = startSolid
        fit = nil
        heldBack = false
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
        fit = tile == nil ? nil : KQBackgrounds.fitBoth(palettes, chosen, seeds: seedsInForce)
        showState()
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
        // Every tile at the settings as the sliders show them.
        let carried = settings.taking(shown)
        for tileView in tiles {
            tileView.wallpaper.shown = tileView.kind.background(carried, solid: solid)
            tileView.isMarked = tileView.kind == tile
        }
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
                settingsShown = AirWallpaperSetting.allCases
            case .gradient:
                settingsShown = [.brightness]
            case .solid:
                settingsShown = chat == nil ? [] : [.brightness]
            case .none, .photo:
                settingsShown = []
        }
        for slider in sliders {
            slider.isHidden = !settingsShown.contains(slider.setting)
            slider.show(slider.setting.value(of: shown) ?? 0)
        }
        let showsSolid = chat != nil && tile == .solid
        solidGroup.isHidden = !showsSolid
        if showsSolid {
            solidGroup.show(inDark: showsDark, light: solid.light, dark: solid.dark)
        }
        slidersSection?.isHidden = settingsShown.isEmpty && !showsSolid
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
