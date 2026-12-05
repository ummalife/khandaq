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
        let style: UIUserInterfaceStyle = dark ? .dark : .light
        let direction: UISemanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        let card = CGSize(width: KQSize.themeCard, height: KQSize.themeCardHeight)
        let stage = UIView(frame: CGRect(x: 0, y: 0, width: card.width / scale, height: card.height / scale))
        stage.overrideUserInterfaceStyle = style
        stage.semanticContentAttribute = direction
        stage.backgroundColor = KQColor.chatGround

        let theirs = bubble(side: .other, style: style, direction: direction)
        let ours = bubble(side: .own, style: style, direction: direction)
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

    private static func bubble(side: AirBubbleSide, style: UIUserInterfaceStyle,
                               direction: UISemanticContentAttribute) -> BubbleView {
        let bubble = BubbleView()
        bubble.overrideUserInterfaceStyle = style
        bubble.semanticContentAttribute = direction
        bubble.drawsAtDefaultText = true
        bubble.isUserInteractionEnabled = false
        bubble.show(side: side, runPlace: .alone, fill: side == .own ? .own : .other)
        bubble.showText(sample)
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
        ring.frame = bounds
        ring.path = UIBezierPath(roundedRect: picture.frame.insetBy(dx: -away, dy: -away),
                                 cornerRadius: KQRadius.card + away).cgPath
        ring.strokeColor = KQColor.ink.resolvedColor(with: traitCollection).cgColor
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

/// KHANDAQ (task 16, stage 2b): the six theme cards in the order of tokens.json, 8 apart, in a row that scrolls
/// sideways from the screen's side inset to its edge (design/DESIGN.md, "The card, measured").
final class AirThemeCardRow: UIView {
    let cards: [AirThemeCard] = KQPalette.themes.map { AirThemeCard(theme: $0) }
    /// A tap on a card, with its theme.
    var onChoose: ((String) -> Void)?
    private let scroll = UIScrollView()
    private let stack = UIStackView()
    /// The direction and the width the row was last brought to its start in.
    private var placed: (rightToLeft: Bool, width: CGFloat)?

    init() {
        super.init(frame: .zero)
        accessibilityIdentifier = "settings.theme-cards"
        clipsToBounds = false
        scroll.showsHorizontalScrollIndicator = false
        scroll.clipsToBounds = true
        stack.axis = .horizontal
        stack.alignment = .top
        stack.spacing = KQSpace.x8
        cards.forEach { card in
            stack.addArrangedSubview(card)
            card.addTarget(self, action: #selector(chosen(_:)), for: .touchUpInside)
        }
        addSubview(scroll)
        scroll.addSubview(stack)
        // The row reaches the screen's edges; its cards start at the side inset of the column it stands in. The ring
        // of a card stands 4 outside it.
        let ringRoom = KQSpace.x2 + KQStroke.focus
        scroll.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.equalToSuperview().offset(-KQSpace.x16)
            $0.trailing.equalToSuperview().offset(KQSpace.x16)
        }
        stack.snp.makeConstraints {
            $0.top.equalTo(scroll.contentLayoutGuide).offset(ringRoom)
            $0.bottom.equalTo(scroll.contentLayoutGuide).offset(-ringRoom)
            $0.leading.equalTo(scroll.contentLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(scroll.contentLayoutGuide).offset(-KQSpace.x16)
            $0.height.equalTo(scroll.frameLayoutGuide).offset(-2 * ringRoom)
        }
        showMarks()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The ring on the card of the theme on the screen (none while a person's colours are in force), and each
    /// conversation as it should be drawn now.
    func showMarks() {
        for card in cards {
            card.isMarked = card.theme == ThemeAppearance.markedTheme
            card.refresh()
        }
    }

    /// The card of `theme`, brought into sight.
    func reveal(_ theme: String) {
        layoutIfNeeded()
        bringIntoSight(theme)
    }

    /// Scrolls the least that shows the card of `theme` with the side inset around it. Counted from the sizes of the
    /// row, not from the frames of the cards, which the first pass of a layout may not have set yet.
    private func bringIntoSight(_ theme: String) {
        guard let index = cards.firstIndex(where: { $0.theme == theme }), scroll.bounds.width > 0 else {
            return
        }
        let width = scroll.bounds.width
        let step = KQSize.themeCard + KQSpace.x8
        let content = 2 * KQSpace.x16 + CGFloat(cards.count) * step - KQSpace.x8
        let fromStart = KQSpace.x16 + CGFloat(index) * step
        let low = effectiveUserInterfaceLayoutDirection == .rightToLeft ? content - fromStart - KQSize.themeCard : fromStart
        let high = low + KQSize.themeCard
        var offset = scroll.contentOffset.x
        if low - KQSpace.x16 < offset {
            offset = low - KQSpace.x16
        }
        if high + KQSpace.x16 > offset + width {
            offset = high + KQSpace.x16 - width
        }
        scroll.contentOffset = CGPoint(x: min(max(0, content - width), max(0, offset)), y: 0)
    }

    /// A direction forced on the row (a test, a view mirrored where it stands) brings it to its start again.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // The row starts where reading starts, at the right in Arabic, with the card on the screen in sight; once per
        // direction and width, so a row the person scrolled stays where it is.
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        guard scroll.bounds.width > 0,
              placed.map({ $0.rightToLeft != rightToLeft || $0.width != scroll.bounds.width }) ?? true else {
            return
        }
        placed = (rightToLeft, scroll.bounds.width)
        let content = 2 * KQSpace.x16 + CGFloat(cards.count) * (KQSize.themeCard + KQSpace.x8) - KQSpace.x8
        scroll.contentOffset = CGPoint(x: rightToLeft ? max(0, content - scroll.bounds.width) : 0, y: 0)
        bringIntoSight(ThemeAppearance.shownTheme)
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
    let applyButton = AirButton(style: .ink, title: String(localized: "settings_theme_apply"))
    /// Why Apply waits, over it; hidden unless it does (showNote).
    let note = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    /// The line of the note, a line of the bar only while it shows.
    private let noteLine = UIView()

    init() {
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
