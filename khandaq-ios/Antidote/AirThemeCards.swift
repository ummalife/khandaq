// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (task 16, stage 2b): the conversation of a theme card (design/DESIGN.md, "The card, measured"): the theme's
/// `chat-ground` with a bubble of theirs at the top, at the start of the reading direction, and one of ours under it at
/// the end with the seen mark, each holding "Aa". They are the real bubbles at the default text settings, drawn at
/// three quarters of their size in the card's palette: the palette in force is that theme's for as long as the picture
/// is drawn, on the main thread, and back before anything else is drawn.
enum AirThemeCardArt {
    /// The bubbles are drawn at this part of their size.
    static let scale: CGFloat = 0.75
    /// The sample of type in each bubble; not a word, so not translated.
    static let sample = "Aa"

    /// KHANDAQ (19.12.2026, main): the sample as the card of a right-to-left interface runs it: a right-to-left mark
    /// before it, so its paragraph runs as the interface does and the card is the mirror of a left-to-right one. A
    /// Latin "Aa" alone ran against the interface, and a bubble gives the meta of such a paragraph a line of its own
    /// (BubbleView.appendRoom): our bubble grew a line and the card cut it, the mark under the words.
    static func sample(rightToLeft: Bool) -> String {
        return rightToLeft ? "\u{200F}" + sample : sample
    }

    /// The conversation of `theme` on its light side, its dark side, or the black one when `black`, `rightToLeft` or
    /// not, `KQSize.themeCard` by `KQSize.themeCardHeight`, cut by the `card` radius.
    static func image(theme: String, black: Bool, dark: Bool, rightToLeft: Bool) -> UIImage {
        let saved = KQPalette.current
        // The side asked on both sides of the palette: a view outside a window does not resolve its colours in the
        // style it is given, so the traits must not decide.
        KQPalette.current = KQPalette(theme: theme, black: black).onlySide(dark: dark)
        defer {
            KQPalette.current = saved
        }
        let card = CGSize(width: KQSize.themeCard, height: KQSize.themeCardHeight)
        let stage = conversation(dark: dark, rightToLeft: rightToLeft).stage

        // The words of the bubbles drawn as the copy a menu lifts draws them (TextKit 1 in the traits of the stage).
        let drawn = ChatReactionPopup.drawing(of: stage, rect: stage.bounds)
        let format = UIGraphicsImageRendererFormat.preferred()
        format.opaque = false
        return UIGraphicsImageRenderer(size: card, format: format).image { _ in
            let rect = CGRect(origin: .zero, size: card)
            UIBezierPath(roundedRect: rect, cornerRadius: KQRadius.card).addClip()
            drawn.draw(in: rect)
        }
    }

    /// The conversation of a card laid out at its full size, the size of the card over `scale`, in the colours of
    /// the palette in force: theirs at the top at the start, ours under it at the end with the seen mark.
    static func conversation(dark: Bool, rightToLeft: Bool) -> (stage: UIView, theirs: BubbleView, ours: BubbleView) {
        let style: UIUserInterfaceStyle = dark ? .dark : .light
        let direction: UISemanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        let card = CGSize(width: KQSize.themeCard, height: KQSize.themeCardHeight)
        let stage = UIView(frame: CGRect(x: 0, y: 0, width: card.width / scale, height: card.height / scale))
        stage.overrideUserInterfaceStyle = style
        stage.semanticContentAttribute = direction
        stage.backgroundColor = KQColor.chatGround

        let words = sample(rightToLeft: rightToLeft)
        let theirs = bubble(side: .other, words: words, style: style, direction: direction)
        let ours = bubble(side: .own, words: words, style: style, direction: direction)
        stage.addSubview(theirs)
        stage.addSubview(ours)
        let meta = AirEntryMeta()
        meta.overrideUserInterfaceStyle = style
        meta.ground = .bubble(.own)
        meta.mark.set(.seen, animated: false)
        meta.show(time: "", edited: false)
        ours.showTrailingMeta(meta, gap: AirBubbleMetrics.metaGap)
        theirs.commitText()
        ours.commitText()

        let inset = KQSpace.x8 / scale
        let widest = stage.bounds.width - 2 * inset
        var top = inset
        for bubble in [theirs, ours] {
            let size = bubble.layout(widest: widest).size
            let atRight = bubble.side.standsAtRight(rightToLeft: rightToLeft)
            let x = atRight ? stage.bounds.width - inset - size.width : inset
            bubble.frame = CGRect(x: x, y: top, width: size.width, height: size.height)
            top += size.height + KQSpace.x4 / scale
        }
        stage.setNeedsLayout()
        stage.layoutIfNeeded()
        return (stage, theirs, ours)
    }

    private static func bubble(side: AirBubbleSide, words: String, style: UIUserInterfaceStyle,
                               direction: UISemanticContentAttribute) -> BubbleView {
        let bubble = BubbleView()
        bubble.overrideUserInterfaceStyle = style
        bubble.semanticContentAttribute = direction
        bubble.drawsAtDefaultText = true
        bubble.isUserInteractionEnabled = false
        bubble.show(side: side, runPlace: .alone, fill: side == .own ? .own : .other)
        bubble.showText(words)
        return bubble
    }
}

/// KHANDAQ (task 16, stage 2b): a theme card of Settings > Appearance: the conversation of the theme on the side on the
/// screen and its name under it, one button "Theme: <name>". The card of the theme on the screen (the one in force, or
/// the one previewed) has a ring of 2 in `ink`, 2 outside its conversation, and is said selected.
final class AirThemeCard: UIControl {
    let theme: String
    private let picture = UIImageView()
    private let nameLabel = AirKit.label(.label, weight: 500, color: KQColor.ink2)
    private let ring = CAShapeLayer()
    /// What the picture shows, to draw it again only when that changes.
    private var drawn: (black: Bool, dark: Bool, rightToLeft: Bool)?

    var isMarked = false {
        didSet {
            if isMarked != oldValue {
                showMark()
            }
        }
    }

    init(theme: String) {
        self.theme = theme
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityIdentifier = "settings.theme-card.\(theme)"
        let name = KQPalette.name(theme, language: AppLanguage.current)
        // The name goes in with the words: formatted twice, the words alone gave "Theme: (null)".
        accessibilityLabel = String(localized: "settings_theme_card", name)
        picture.isUserInteractionEnabled = false
        picture.contentMode = .scaleToFill
        nameLabel.text = name
        nameLabel.textAlignment = .center
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.isUserInteractionEnabled = false
        ring.fillColor = UIColor.clear.cgColor
        ring.lineWidth = KQStroke.focus
        layer.addSublayer(ring)
        addSubview(picture)
        addSubview(nameLabel)
        picture.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.width.equalTo(KQSize.themeCard)
            $0.height.equalTo(KQSize.themeCardHeight)
        }
        nameLabel.snp.makeConstraints {
            $0.top.equalTo(picture.snp.bottom).offset(KQSpace.x4)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        showMark()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The conversation drawn again when what it shows changed: black, the side, the direction. Only in a window,
    /// whose traits tell the side.
    func refresh() {
        guard window != nil else {
            return
        }
        let now = (black: ThemeAppearance.black, dark: traitCollection.userInterfaceStyle == .dark,
                   rightToLeft: effectiveUserInterfaceLayoutDirection == .rightToLeft)
        if let drawn = drawn, drawn == now {
            return
        }
        drawn = now
        picture.image = AirThemeCardArt.image(theme: theme, black: now.black, dark: now.dark,
                                              rightToLeft: now.rightToLeft)
    }

    private func showMark() {
        nameLabel.font = KQFont.font(.label, weight: isMarked ? 600 : 500)
        nameLabel.textColor = isMarked ? KQColor.ink : KQColor.ink2
        ring.isHidden = !isMarked
        accessibilityTraits = isMarked ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                                       : UIAccessibilityTraitButton
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // The middle of the ring's stroke stands 3 outside the conversation: 2 apart, then 2 wide.
        let away = KQSpace.x2 + KQStroke.focus / 2
        // The ring follows the card at once: a layer's path, frame and colour set here would otherwise each run Core
        // Animation's implicit fade of a quarter second at every layout pass.
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        ring.frame = bounds
        ring.path = UIBezierPath(roundedRect: picture.frame.insetBy(dx: -away, dy: -away),
                                 cornerRadius: KQRadius.card + away).cgPath
        ring.strokeColor = KQColor.ink.resolvedColor(with: traitCollection).cgColor
        CATransaction.commit()
        refresh()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        ring.strokeColor = KQColor.ink.resolvedColor(with: traitCollection).cgColor
        refresh()
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }
}

/// KHANDAQ (task 16, stage 2b): the six theme cards in the order of tokens.json.
///
/// KHANDAQ (redesign v2, C11 `appearance`; Android fdc432f09): the kit's grid under their heading, with no card under
/// them, in place of a row that scrolled sideways: as many cards to a row as fit 8 apart (three on a phone of the kit,
/// so 3 x 2; two on a narrow one), the first at the start and the last at the end of a row with the spare width shared
/// between them, a shorter last row in the same columns, the rows 8 apart, mirrored right to left. The cards keep
/// their measures, the ring of the one on the screen, their names and what a tap does (the preview).
final class AirThemeCardRow: UIView {
    let cards: [AirThemeCard] = KQPalette.themes.map { AirThemeCard(theme: $0) }
    /// A tap on a card, with its theme.
    var onChoose: ((String) -> Void)?
    /// The room the ring of a card takes outside it, over the first row.
    private static let ringRoom = KQSpace.x2 + KQStroke.focus
    /// The height the grid takes at the width it was last laid out in.
    private var gridHeight: CGFloat = 0
    private(set) var columns = 0

    init() {
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.theme-cards"
        clipsToBounds = false
        cards.forEach { card in
            addSubview(card)
            card.addTarget(self, action: #selector(chosen(_:)), for: .touchUpInside)
        }
        showMarks()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The cards a row of `width` takes, 8 apart: at least one, at most all six.
    static func columns(width: CGFloat, count: Int) -> Int {
        let fit = Int((width + KQSpace.x8) / (KQSize.themeCard + KQSpace.x8))
        return min(max(1, fit), max(1, count))
    }

    /// The ring on the card of the theme on the screen (none while a person's colours are in force), and each
    /// conversation as it should be drawn now.
    func showMarks() {
        for card in cards {
            card.isMarked = card.theme == ThemeAppearance.markedTheme
            card.refresh()
        }
    }

    /// Kept for its callers: every card of the grid is in sight.
    func reveal(_ theme: String) {
        layoutIfNeeded()
    }

    override var intrinsicContentSize: CGSize {
        return CGSize(width: UIViewNoIntrinsicMetric, height: gridHeight)
    }

    /// A direction forced on the grid (a test, a view mirrored where it stands) lays it out again.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            setNeedsLayout()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let width = bounds.width
        guard width > 0 else {
            return
        }
        let count = AirThemeCardRow.columns(width: width, count: cards.count)
        columns = count
        let spare = width - CGFloat(count) * KQSize.themeCard
        let gap = count > 1 ? spare / CGFloat(count - 1) : 0
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        var top = AirThemeCardRow.ringRoom
        for start in stride(from: 0, to: cards.count, by: count) {
            let row = cards[start..<min(cards.count, start + count)]
            let height = row.map { AirThemeCardRow.height(of: $0) }.max() ?? 0
            for (column, card) in row.enumerated() {
                let fromStart = CGFloat(column) * (KQSize.themeCard + gap)
                let x = rightToLeft ? width - fromStart - KQSize.themeCard : fromStart
                let frame = CGRect(x: x, y: top, width: KQSize.themeCard, height: height)
                // A frame the last pass gave stays as it is: set again with a measure a hair off, it laid the card out
                // again at every pass.
                if !AirThemeCardRow.same(card.frame, frame) {
                    card.frame = frame
                }
            }
            top += height + KQSpace.x8
        }
        let next = top - KQSpace.x8 + AirThemeCardRow.ringRoom
        if abs(next - gridHeight) > 0.5 {
            gridHeight = next
            invalidateIntrinsicContentSize()
        }
    }

    /// Whether two frames are the same but for the hair a measure can be off by.
    private static func same(_ a: CGRect, _ b: CGRect) -> Bool {
        return abs(a.minX - b.minX) < 0.01 && abs(a.minY - b.minY) < 0.01
            && abs(a.width - b.width) < 0.01 && abs(a.height - b.height) < 0.01
    }

    /// The height of a card at its width, its name on as many lines as it takes.
    private static func height(of card: AirThemeCard) -> CGFloat {
        return card.systemLayoutSizeFitting(CGSize(width: KQSize.themeCard, height: UILayoutFittingCompressedSize.height),
                                            withHorizontalFittingPriority: .required,
                                            verticalFittingPriority: .fittingSizeLevel).height
    }

    @objc private func chosen(_ card: AirThemeCard) {
        onChoose?(card.theme)
    }
}

/// KHANDAQ (task 16, stage 2b): the bar of a preview, pinned to the bottom of Appearance on `raised`: Cancel at the
/// start, Apply, the primary button, at the end (design/DESIGN.md, "The preview, in detail"). KHANDAQ (part 3): Your
/// colours says over Apply, on its side, why it waits ("Fix the warning first"). Cancel is the word of the contract
/// (the old "alert_cancel" is "إلغاء الامر" in Arabic, where the desktop and Android say "إلغاء").
final class AirThemePreviewBar: UIView {
    let cancelButton = AirButton(style: .normal, title: String(localized: "settings_preview_cancel"))
    let applyButton: AirButton
    /// Why Apply waits, over it; hidden unless it does (showNote).
    let note = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    /// The line of the note, a line of the bar only while it shows.
    private let noteLine = UIView()

    /// `applyIcon`: the glyph before Apply's words; Your colours has the kit's check (C11, as Android 0352b7409).
    init(applyIcon: String? = nil) {
        applyButton = AirButton(style: .ink, title: String(localized: "settings_theme_apply"), icon: applyIcon)
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.theme-preview-bar"
        backgroundColor = KQColor.raised
        cancelButton.accessibilityIdentifier = "settings.theme-preview.cancel"
        applyButton.accessibilityIdentifier = "settings.theme-preview.apply"
        let line = UIView()
        line.backgroundColor = KQColor.line
        addSubview(line)
        line.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        let row = AirKit.buttonRow([cancelButton, applyButton], traits: traitCollection)
        note.text = String(localized: "settings_colours_fix_first")
        note.accessibilityIdentifier = "settings.theme-preview.note"
        // Said as Apply's own description; not a second time on its own.
        note.isAccessibilityElement = false
        noteLine.addSubview(note)
        showNote(false)
        let column = AirKit.column([noteLine, row], spacing: KQSpace.x8)
        addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.leading.equalTo(safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.bottom.equalTo(safeAreaLayoutGuide).offset(-KQSpace.x8)
        }
        // Over Apply, as wide as it, whichever way the bar reads; the line gives way while it is hidden. Made once both
        // stand in the bar, so the two have an ancestor in common.
        note.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().priority(999.0)
            $0.leading.equalTo(applyButton.snp.leading)
            $0.trailing.equalTo(applyButton.snp.trailing)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// "Fix the warning first" over Apply, or nothing.
    func showNote(_ shown: Bool) {
        noteLine.isHidden = !shown
        note.isHidden = !shown
    }
}
