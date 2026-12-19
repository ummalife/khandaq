// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 16, stage 4): the text settings of Settings > Appearance (design/DESIGN.md, "Font settings"): the
/// size of message text (five presets and an exact size), Heavier, the face per script (Latin and Cyrillic: Plex or
/// the system's; Arabic: Plex, Naskh or the system's), the line spacing and Default, over a preview of a
/// conversation drawn by the real bubbles; and the chat list, Regular or Compact. A choice is saved into the open profile and makes the interface again in it
/// (ThemeAppearance.chooseText), as a new theme does.
final class AirTypeSettings {
    static let presetTitles = ["XS", "S", "M", "L", "XL"]
    /// What VoiceOver says of each preset.
    static var spokenPresetTitles: [String] {
        return [String(localized: "settings_size_xs"), String(localized: "settings_size_s"),
                String(localized: "settings_size_m"), String(localized: "settings_size_l"),
                String(localized: "settings_size_xl")]
    }

    private(set) lazy var sizeControl = AirSegmentedControl(
        label: String(localized: "settings_message_size"),
        titles: AirTypeSettings.presetTitles,
        identifiers: AirTypeSettings.presetTitles.map { "settings.message-size.\($0.lowercased())" },
        selectedIndex: KQTypeScale.presetIndex(ThemeAppearance.text.messageSize) ?? -1,
        spokenTitles: AirTypeSettings.spokenPresetTitles)
    let exactRow = AirSettingRow(title: String(localized: "settings_message_size_exact"),
                                 detail: AirTypeSettings.percent(ThemeAppearance.text.messageSize), opens: false)
    let exactStepper = UIStepper()
    /// The size of the interface (task 16): the same presets, an exact size of 85 to 150 % in 5 % steps.
    private(set) lazy var interfaceControl = AirSegmentedControl(
        label: String(localized: "settings_interface_size"),
        titles: AirTypeSettings.presetTitles,
        identifiers: AirTypeSettings.presetTitles.map { "settings.interface-size.\($0.lowercased())" },
        selectedIndex: KQTypeScale.presetIndex(ThemeAppearance.text.interfaceSize) ?? -1,
        spokenTitles: AirTypeSettings.spokenPresetTitles)
    let interfaceExactRow = AirSettingRow(title: String(localized: "settings_message_size_exact"),
                                          detail: AirTypeSettings.percent(ThemeAppearance.text.interfaceSize), opens: false)
    let interfaceStepper = UIStepper()
    private(set) lazy var heavierRow = AirSettingRow.toggle(
        title: String(localized: "settings_heavier"), detail: String(localized: "settings_heavier_detail"),
        isOn: ThemeAppearance.text.heavier, identifier: "settings.heavier") { on in
            var text = ThemeAppearance.text
            text.heavier = on
            ThemeAppearance.chooseText(text)
        }
    private(set) lazy var spacingControl = AirSegmentedControl(
        label: String(localized: "settings_line_spacing"),
        titles: [String(localized: "settings_line_compact"), String(localized: "settings_line_normal"),
                 String(localized: "settings_line_relaxed")],
        identifiers: AirTypeSettings.spacings.map { "settings.line-spacing.\($0.rawValue)" },
        selectedIndex: AirTypeSettings.spacings.firstIndex(of: ThemeAppearance.text.spacing) ?? 1)
    private(set) lazy var latinControl = AirSegmentedControl(
        label: String(localized: "settings_font_latin"),
        titles: [String(localized: "settings_font_plex"), String(localized: "settings_font_system")],
        identifiers: AppearanceText.latinFaces.map { "settings.font-latin.\($0)" },
        selectedIndex: AppearanceText.latinFaces.firstIndex(of: ThemeAppearance.text.latin) ?? 0,
        spokenTitles: AirTypeSettings.spokenFaceTitles(AppearanceText.latinFaces))
    private(set) lazy var arabicControl = AirSegmentedControl(
        label: String(localized: "settings_font_arabic"),
        titles: [String(localized: "settings_font_plex"), String(localized: "settings_font_naskh"),
                 String(localized: "settings_font_system")],
        identifiers: AppearanceText.arabicFaces.map { "settings.font-arabic.\($0)" },
        selectedIndex: AppearanceText.arabicFaces.firstIndex(of: ThemeAppearance.text.arabic) ?? 0,
        spokenTitles: AirTypeSettings.spokenFaceTitles(AppearanceText.arabicFaces))
    /// The names of the two choices of a face over their controls; VoiceOver hears each as its control's label.
    let latinCaption = AirTypeSettings.caption(String(localized: "settings_font_latin"))
    let arabicCaption = AirTypeSettings.caption(String(localized: "settings_font_arabic"))
    let defaultRow = AirSettingRow(title: String(localized: "settings_text_default"), opens: false)
    /// The chat list, Regular or Compact (the profile's `density`, design/DESIGN.md).
    private(set) lazy var densityControl = AirSegmentedControl(
        label: String(localized: "settings_chat_list"),
        titles: [String(localized: "settings_chat_list_regular"), String(localized: "settings_chat_list_compact")],
        identifiers: AirTypeSettings.densities.map { "settings.chat-list.\($0.rawValue)" },
        selectedIndex: AirTypeSettings.densities.firstIndex(of: ThemeAppearance.density) ?? 0)
    let preview = AirTypePreview()

    private static let spacings: [KQTypeScale.Spacing] = [.compact, .normal, .relaxed]
    static let densities: [ChatListDensity] = [.regular, .compact]
    private let target = Target()

    /// The sections of the settings, each its heading and its views in their order.
    var sections: [(title: String, views: [UIView])] {
        return [(String(localized: "settings_message_size"), [preview, sizeControl, exactRow, heavierRow]),
                (String(localized: "settings_interface_size"), [interfaceControl, interfaceExactRow]),
                (String(localized: "settings_font_per_script"), [latinCaption, latinControl, arabicCaption, arabicControl]),
                (String(localized: "settings_line_spacing"), [spacingControl, defaultRow]),
                (String(localized: "settings_chat_list"), [densityControl])]
    }

    private static func caption(_ text: String) -> UILabel {
        let label = AirKit.body(text)
        label.isAccessibilityElement = false
        return label
    }

    /// What VoiceOver says of each face: its full name, or "System font".
    static func spokenFaceTitles(_ faces: [String]) -> [String] {
        let spoken = ["plex": String(localized: "settings_font_plex_spoken"),
                      "naskh": String(localized: "settings_font_naskh_spoken"),
                      "system": String(localized: "settings_font_system_spoken")]
        return faces.map { spoken[$0] ?? $0 }
    }

    init() {
        target.owner = self
        sizeControl.accessibilityIdentifier = "settings.message-size"
        sizeControl.addTarget(target, action: #selector(Target.sizeChosen), for: .valueChanged)
        exactStepper.minimumValue = Double(KQTypeScaleTokens.messageMin * 100)
        exactStepper.maximumValue = Double(KQTypeScaleTokens.messageMax * 100)
        exactStepper.stepValue = Double(KQTypeScaleTokens.messageStep * 100)
        exactStepper.value = Double(ThemeAppearance.text.messageSize * 100)
        exactStepper.accessibilityIdentifier = "settings.message-size.exact"
        exactStepper.accessibilityLabel = String(localized: "settings_message_size_exact")
        exactStepper.accessibilityValue = AirTypeSettings.percent(ThemeAppearance.text.messageSize)
        exactStepper.addTarget(target, action: #selector(Target.exactChosen), for: .valueChanged)
        exactRow.setAccessory(exactStepper)
        exactRow.accessibilityIdentifier = "settings.message-size.exact-row"
        interfaceControl.accessibilityIdentifier = "settings.interface-size"
        interfaceControl.addTarget(target, action: #selector(Target.interfaceChosen), for: .valueChanged)
        interfaceStepper.minimumValue = Double(KQTypeScaleTokens.interfaceMin * 100)
        interfaceStepper.maximumValue = Double(KQTypeScaleTokens.interfaceMax * 100)
        interfaceStepper.stepValue = Double(KQTypeScaleTokens.interfaceStep * 100)
        interfaceStepper.value = Double(ThemeAppearance.text.interfaceSize * 100)
        interfaceStepper.accessibilityIdentifier = "settings.interface-size.exact"
        interfaceStepper.accessibilityLabel = String(localized: "settings_interface_size_exact")
        interfaceStepper.accessibilityValue = AirTypeSettings.percent(ThemeAppearance.text.interfaceSize)
        interfaceStepper.addTarget(target, action: #selector(Target.interfaceExactChosen), for: .valueChanged)
        interfaceExactRow.setAccessory(interfaceStepper)
        interfaceExactRow.accessibilityIdentifier = "settings.interface-size.exact-row"
        latinControl.accessibilityIdentifier = "settings.font-latin"
        latinControl.addTarget(target, action: #selector(Target.latinChosen), for: .valueChanged)
        arabicControl.accessibilityIdentifier = "settings.font-arabic"
        arabicControl.addTarget(target, action: #selector(Target.arabicChosen), for: .valueChanged)
        spacingControl.accessibilityIdentifier = "settings.line-spacing"
        spacingControl.addTarget(target, action: #selector(Target.spacingChosen), for: .valueChanged)
        densityControl.accessibilityIdentifier = "settings.chat-list"
        densityControl.addTarget(target, action: #selector(Target.densityChosen), for: .valueChanged)
        defaultRow.accessibilityIdentifier = "settings.text-default"
        defaultRow.addTarget(target, action: #selector(Target.defaultChosen), for: .touchUpInside)
        defaultRow.isEnabled = ThemeAppearance.text != AppearanceText()
    }

    /// A size as a percentage as the app's language writes it, whatever the phone's region: "100%" in English,
    /// "100 %" in Russian, Arabic-Indic digits in Arabic, the digits of the language in each (task 25, AppDigits).
    static func percent(_ factor: CGFloat, language: String = AppLanguage.current) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .percent
        formatter.locale = AppDigits.numbersLocale(language)
        formatter.maximumFractionDigits = 2
        let written = formatter.string(from: NSNumber(value: Double(factor))) ?? "\(Int((factor * 100).rounded())) %"
        return AppDigits.local(written, language: language)
    }

    fileprivate func choose(_ change: (inout AppearanceText) -> Void) {
        var text = ThemeAppearance.text
        change(&text)
        ThemeAppearance.chooseText(text)
    }

    /// The selectors of the controls: AirTypeSettings is not an NSObject.
    private final class Target: NSObject {
        weak var owner: AirTypeSettings?

        @objc func sizeChosen() {
            guard let owner = owner, owner.sizeControl.selectedIndex >= 0 else {
                return
            }
            owner.choose { $0.messageSize = KQTypeScale.preset(owner.sizeControl.selectedIndex) }
        }

        @objc func exactChosen() {
            guard let owner = owner else {
                return
            }
            let factor = KQTypeScale.size(CGFloat(owner.exactStepper.value) / 100, .message)
            owner.choose { $0.messageSize = factor }
        }

        @objc func interfaceChosen() {
            guard let owner = owner, owner.interfaceControl.selectedIndex >= 0 else {
                return
            }
            owner.choose { $0.interfaceSize = KQTypeScale.preset(owner.interfaceControl.selectedIndex) }
        }

        @objc func interfaceExactChosen() {
            guard let owner = owner else {
                return
            }
            let factor = KQTypeScale.size(CGFloat(owner.interfaceStepper.value) / 100, .interface)
            owner.choose { $0.interfaceSize = factor }
        }

        @objc func spacingChosen() {
            guard let owner = owner else {
                return
            }
            owner.choose { $0.spacing = AirTypeSettings.spacings[owner.spacingControl.selectedIndex] }
        }

        @objc func latinChosen() {
            guard let owner = owner, owner.latinControl.selectedIndex >= 0 else {
                return
            }
            owner.choose { $0.latin = AppearanceText.latinFaces[owner.latinControl.selectedIndex] }
        }

        @objc func arabicChosen() {
            guard let owner = owner, owner.arabicControl.selectedIndex >= 0 else {
                return
            }
            owner.choose { $0.arabic = AppearanceText.arabicFaces[owner.arabicControl.selectedIndex] }
        }

        @objc func densityChosen() {
            guard let owner = owner, owner.densityControl.selectedIndex >= 0 else {
                return
            }
            ThemeAppearance.chooseDensity(AirTypeSettings.densities[owner.densityControl.selectedIndex])
        }

        @objc func defaultChosen() {
            ThemeAppearance.chooseText(AppearanceText())
        }
    }
}

/// A short conversation in the person's text settings, drawn by the real bubbles: Amina's line in Arabic with its
/// marks, the sample of that script and of its face whatever the interface's language, then our answer with its quote
/// and our next message in the interface's language, the times and the statuses (design/DESIGN.md, "Font settings").
/// Since 19.12.2026 the words of the site's chat scene, everyday and in every language of the apps; before, a greeting
/// with an English tail and lines that mixed English and Russian. Android's AirTextPreview has the same.
final class AirTypePreview: UIView {
    /// Amina's line, "I will send the packing list tonight" in Arabic with its marks, as the site's chat scene has it
    /// in Arabic: alone in its bubble, in every language of the interface.
    static let arabic = "سَأُرْسِلُ قَائِمَةَ الأَغْرَاضِ مَسَاءً"

    /// KHANDAQ (19.12.2026, the RTL audit): a time of the conversation, `hour`:`minute` today, as the log writes the time
    /// of a message (DateFormatter(type: .time), MSG-31): the system's clock of 12 or 24 hours, in the app's language and
    /// digits, "١٠:٠٢ ص" in Arabic, as Android's preview writes it (AirTextPreview). It was "10:02" in every language.
    static func time(_ hour: Int, _ minute: Int, calendar: Calendar = Calendar.current) -> String {
        let date = calendar.date(bySettingHour: hour, minute: minute, second: 0, of: Date()) ?? Date()
        let clock = DateFormatter(type: .time)
        clock.timeZone = calendar.timeZone
        return clock.string(from: date)
    }

    private let bubbles: [BubbleView] = [BubbleView(), BubbleView(), BubbleView()]
    private let metas: [AirEntryMeta] = [AirEntryMeta(), AirEntryMeta(), AirEntryMeta()]

    init() {
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.text-preview"
        accessibilityLabel = String(localized: "settings_text_preview")
        bubbles.forEach { addSubview($0) }
        fill()
    }

    /// The words of the conversation in the settings in force and the traits of this view; again when the system's
    /// text size changes.
    func fill() {
        let theme = try? ThemeAppearance.loadTheme()
        let lines: [(side: AirBubbleSide, text: String, time: String, status: AirEntryStatus)] = [
            (.other, AirTypePreview.arabic, AirTypePreview.time(10, 2), .none),
            (.own, String(localized: "settings_text_preview_reply"), AirTypePreview.time(10, 3), .seen),
            (.own, String(localized: "settings_text_preview_ask"), AirTypePreview.time(10, 4), .seen),
        ]
        for (index, line) in lines.enumerated() {
            let bubble = bubbles[index]
            let fill: AirBubbleFill = line.side == .own ? .own : .other
            bubble.show(side: line.side, runPlace: .alone, fill: fill)
            if index == 1, let theme = theme {
                var quoted = MessageReplyHelper.ReplyMeta()
                quoted.senderName = "Amina"
                quoted.previewText = lines[0].text
                bubble.bindReplyQuote(quoted, theme: theme)
            }
            bubble.showText(line.text)
            let meta = metas[index]
            meta.ground = .bubble(fill)
            meta.mark.set(line.status, animated: false)
            meta.show(time: line.time, edited: false)
            bubble.showTrailingMeta(meta, gap: AirBubbleMetrics.metaGap)
            bubble.commitText()
        }
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// A direction forced on this view (the language picked in the app, a test) lays the bubbles out again too.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                bubbles.forEach { $0.semanticContentAttribute = semanticContentAttribute }
                fill()
            }
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // A new text size, or the direction of the window it now stands in, lays the bubbles out again (their meta
        // takes its room by the direction).
        if traitCollection.preferredContentSizeCategory != previousTraitCollection?.preferredContentSizeCategory
            || traitCollection.layoutDirection != previousTraitCollection?.layoutDirection {
            fill()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private func layout(width: CGFloat) -> [CGRect] {
        let widest = width * 0.8
        var frames: [CGRect] = []
        var y: CGFloat = KQSpace.x8
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        for bubble in bubbles {
            let size = bubble.layout(widest: widest).size
            let atRight = bubble.side.standsAtRight(rightToLeft: rightToLeft)
            let x = atRight ? width - size.width : 0
            frames.append(CGRect(x: x, y: y, width: size.width, height: size.height))
            y += size.height + AirBubbleMetrics.gapBetweenRuns
        }
        return frames
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let frames = layout(width: bounds.width)
        for (bubble, frame) in zip(bubbles, frames) {
            bubble.frame = frame
        }
        // Measured before it stood in its window, the height may have been that of the other direction.
        if let last = frames.last, abs(last.maxY + KQSpace.x8 - bounds.height) > 0.5 {
            invalidateIntrinsicContentSize()
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let frames = layout(width: size.width)
        return CGSize(width: size.width, height: (frames.last?.maxY ?? 0) + KQSpace.x8)
    }

    override var intrinsicContentSize: CGSize {
        let width = bounds.width > 0 ? bounds.width : UIScreen.main.bounds.width - 2 * KQSpace.x16
        return sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude))
    }
}
