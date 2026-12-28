// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// The parts every screen of stage 3 is built from, drawn as design/system/index.html draws them: text
// in the roles of the type scale, section headings, rows with a value on the trailing side, a scrolling
// column on the page colour, and the toast. Colours, sizes and durations come from DesignTokens.swift.

enum AirKit {
    static func label(_ role: KQFontRole, weight: Int? = nil, color: UIColor = KQColor.ink, lines: Int = 1) -> UILabel {
        let label = UILabel()
        label.font = weight.map { KQFont.font(role, weight: $0) } ?? KQFont.font(role)
        label.adjustsFontForContentSizeCategory = true
        label.textColor = color
        label.numberOfLines = lines
        return label
    }

    /// KHANDAQ (redesign v2): a label in a use of the kit's type (KQTypeUse: a person's name, a day mark, a counter):
    /// the role and the weight the tokens give the use, so neither is written by hand at the label. It follows the
    /// system's text size while the sizes are not fixed; off M (KQTypeScale.sizesAreFixed) a new text size makes the
    /// session again, as it does for every use.
    static func label(use: KQTypeUse, color: UIColor = KQColor.ink, lines: Int = 1) -> UILabel {
        let label = UILabel()
        label.font = KQTypeScale.font(use)
        label.adjustsFontForContentSizeCategory = !KQTypeScale.sizesAreFixed()
        label.textColor = color
        label.numberOfLines = lines
        return label
    }

    /// Running text under a heading: label size, regular weight, second ink.
    static func body(_ text: String) -> UILabel {
        let label = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
        label.text = text
        return label
    }

    /// The quiet line under a control or a section (.kq-why). KHANDAQ (redesign v2): the kit's quiet paragraph, label
    /// size, regular, ink-2 (it was caption, third ink).
    static func note(_ text: String) -> UILabel {
        let label = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
        label.text = text
        return label
    }

    /// KHANDAQ (redesign v2): the heading of a section, the kit's strong label (heading role, ink).
    static func heading(_ text: String) -> UILabel {
        let label = AirKit.label(.heading, color: KQColor.ink, lines: 0)
        label.text = text
        label.accessibilityTraits = UIAccessibilityTraitHeader
        return label
    }

    /// KHANDAQ (redesign v2): a card of the kit: paper, the corners of a phone card, clipped.
    static func card() -> UIView {
        let card = UIView()
        card.backgroundColor = KQColor.surface
        card.layer.cornerRadius = KQRadius.cardPhone
        card.layer.cornerCurve = .continuous
        card.clipsToBounds = true
        return card
    }

    /// The hairline the kit draws between the rows of a card, the full width of the card, at the top of every row
    /// after the first: a row that hides takes its line with it.
    static let rowHairlineIdentifier = "air.card.hairline"

    static func addRowHairlines(_ rows: [UIView]) {
        for row in rows.dropFirst() {
            AirRowHairline.rule(row)
        }
    }

    /// KHANDAQ (redesign v2): whether `view` stands on paper (a surface or a raised plate), by the nearest view behind
    /// it that has a colour; with none it stands on the page. A plate one step off its ground asks it (a tinted
    /// button, the search field).
    static func standsOnPaper(_ view: UIView) -> Bool {
        var behind = view.superview
        while let current = behind {
            if let color = current.backgroundColor {
                let traits = view.traitCollection
                let ground = color.resolvedColor(with: traits)
                if ground.cgColor.alpha > 0 {
                    return [KQColor.surface, KQColor.raised].contains { $0.resolvedColor(with: traits) == ground }
                }
            }
            behind = current.superview
        }
        return false
    }

    /// Keeps a control at its own width on the leading side of a column.
    static func leading(_ view: UIView) -> UIView {
        let wrapper = UIView()
        wrapper.addSubview(view)
        view.snp.makeConstraints {
            $0.top.bottom.leading.equalToSuperview()
            $0.trailing.lessThanOrEqualToSuperview()
        }
        return wrapper
    }

    /// Buttons side by side, one above the other at the accessibility text sizes.
    static func buttonRow(_ buttons: [UIView], traits: UITraitCollection) -> UIStackView {
        let row = UIStackView(arrangedSubviews: buttons)
        row.axis = traits.preferredContentSizeCategory.isAccessibilityCategory ? .vertical : .horizontal
        row.distribution = .fillEqually
        row.spacing = KQSpace.x8
        return row
    }

    static func column(_ views: [UIView], spacing: CGFloat) -> UIStackView {
        let stack = UIStackView(arrangedSubviews: views)
        stack.axis = .vertical
        stack.spacing = spacing
        return stack
    }
}

// MARK: - The rule between rows

/// KHANDAQ (redesign v2, shared; on Android AirRowHairline): the kit's rule between two rows of a list (.row+.row): a
/// hairline in the line colour at the top of a row, on every row but the first, so none stands over the first row or
/// after the last. `insetStart` keeps it that far from the leading side (0 for the kit's rows, which rule the whole
/// width), on the right from right to left. A row that is reused (the cell of a table or a collection) shows or hides
/// its rule by its place with `show(at:)`; AirKit.addRowHairlines rules the rows of a card with it.
final class AirRowHairline: UIView {
    private var start: Constraint?

    /// The rule of `row` (a cell's content view), made at its top the first time and found again after that.
    @discardableResult
    static func rule(_ row: UIView, insetStart: CGFloat = 0) -> AirRowHairline {
        if let line = row.subviews.compactMap({ $0 as? AirRowHairline }).first {
            line.start?.update(offset: insetStart)
            return line
        }
        let line = AirRowHairline()
        row.addSubview(line)
        line.snp.makeConstraints {
            $0.top.trailing.equalToSuperview()
            line.start = $0.leading.equalToSuperview().offset(insetStart).constraint
            $0.height.equalTo(KQStroke.hairline)
        }
        return line
    }

    private init() {
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        backgroundColor = KQColor.line
        accessibilityIdentifier = AirKit.rowHairlineIdentifier
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Shown over every row of a list but the first (`index` 0).
    func show(at index: Int) {
        isHidden = index == 0
    }
}

// MARK: - The bar's title

/// KHANDAQ (redesign v2): the title of a page's bar at its leading side, as the kit draws it (.toolbar .bartext). It
/// asks the bar for all the room between its items and holds the words at its own leading edge, so they stand next to
/// the back chevron, left to right and right to left alike. The words take the bar's own title look (font and colour
/// of ThemeChrome's appearance), one line, cut at the end; VoiceOver hears them as the screen's header.
///
/// KHANDAQ (iOS 26 and 27, 19.12.2026, redesign registry ios-C06): the title is as tall as its line (BarTitleHeight). A
/// title view with no height of its own stood in the bar 0 points tall, its words drawn outside it: VoiceOver and the
/// tree of the UI tests skipped it and all it holds, and heard the bar's buttons alone. A plain label, which has a
/// height, was heard; a view of the same width with a height was heard too (a probe of twelve kinds of title, 26.5 and
/// 27.2).
final class AirBarTitle: UIView {
    static let identifier = "air.bar.title"
    let label: UILabel = BarTitleLabel()

    var text: String? {
        get {
            return label.text
        }
        set {
            label.text = newValue
            invalidateIntrinsicContentSize()
        }
    }

    /// The width of the bar the title stands in, 0 out of a bar.
    private var barWidth: CGFloat = 0
    /// The height of its line in the bar's title font (BarTitleHeight), reckoned once, so that its size never changes
    /// while the title comes into the bar's layout: only its width follows the bar (followBarWidth).
    private let lineHeight = BarTitleHeight.of(fonts: [KQFont.unscaled(.title)])

    init() {
        super.init(frame: .zero)
        label.accessibilityIdentifier = AirBarTitle.identifier
        label.textAlignment = .natural
        label.numberOfLines = 1
        label.lineBreakMode = .byTruncatingTail
        label.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        // KHANDAQ (18.12.2026): the bar's items come before the title: it gives way to them and takes the room left.
        setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        setContentHuggingPriority(.defaultLow, for: .horizontal)
        addSubview(label)
        label.snp.makeConstraints {
            $0.leading.equalToSuperview()
            $0.trailing.lessThanOrEqualToSuperview()
            $0.centerY.equalToSuperview()
        }
        applyBarLook()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// As wide as the bar it stands in: a bar gives its title view no more than the room between its items, so the
    /// title gets all of that room. Out of a bar, as wide as its words. KHANDAQ (18.12.2026): not
    /// UILayoutFittingExpandedSize, which put a width of millions of points into the bar's layout engine next to the
    /// bar's own few hundred; the bar's width takes the same room with a number of the bar's own size.
    override var intrinsicContentSize: CGSize {
        return CGSize(width: max(barWidth, ceil(label.intrinsicContentSize.width)), height: lineHeight)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        applyBarLook()
        followBarWidth()
    }

    /// The bar lays the title out again when its own width changes (a turn, a window resized): the title follows it.
    override func layoutSubviews() {
        super.layoutSubviews()
        followBarWidth()
    }

    private var bar: UINavigationBar? {
        var view = superview
        while let current = view, !(current is UINavigationBar) {
            view = current.superview
        }
        return view as? UINavigationBar
    }

    private func followBarWidth() {
        let width = window == nil ? 0 : ceil(bar?.bounds.width ?? 0)
        guard width != barWidth else {
            return
        }
        barWidth = width
        invalidateIntrinsicContentSize()
    }

    private func applyBarLook() {
        let attributes = bar?.standardAppearance.titleTextAttributes ?? [:]
        label.font = attributes[.font] as? UIFont ?? KQFont.unscaled(.title)
        label.textColor = attributes[.foregroundColor] as? UIColor ?? KQColor.ink
    }
}

/// The words of a bar's title: one element for VoiceOver, a header, as the system's title is, whatever is set on them
/// after; the element and the trait are part of the label, not values a later setting may take back (a label is an
/// element only once the system's accessibility has loaded: ThemeChromeTest found it none when run alone).
private final class BarTitleLabel: UILabel {
    override var isAccessibilityElement: Bool {
        get {
            return true
        }
        set {}
    }

    override var accessibilityTraits: UIAccessibilityTraits {
        get {
            return super.accessibilityTraits | UIAccessibilityTraitHeader
        }
        set {
            super.accessibilityTraits = newValue
        }
    }
}

/// KHANDAQ (iOS 26 and 27, 19.12.2026): the height a title view of the bar asks for: its lines, one each, by their fonts,
/// whatever words they hold (an empty line keeps its place). With none the bar gave the view 0 points, and VoiceOver
/// skipped the view and its words (AirBarTitle).
enum BarTitleHeight {
    static func of(fonts: [UIFont]) -> CGFloat {
        return ceil(fonts.reduce(0) { $0 + $1.lineHeight })
    }
}

// MARK: - A scrolling screen

/// A screen of sections in one column on the page colour. The column scrolls, keeps 16 points from
/// the edges and moves out of the keyboard's way.
class AirScrollController: UIViewController {
    let scroll = UIScrollView()
    let column = UIStackView()
    /// Off for a screen that keeps its own bar above the keyboard (the keyboard layout guide moves it).
    var adjustsForKeyboard = true
    /// KHANDAQ (task 23): the width of the column (columnWidth(safeWidth:)), kept up to date before each layout.
    private var columnWidth: Constraint?
    /// The field last brought out from under the keyboard, and how far the keyboard reached over the screen then.
    private weak var revealedField: UIView?
    private var revealedOverlap: CGFloat = 0

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        // The screen pushed from here shows only the chevron: a long title would make UIKit fall back
        // to the system "Back", which does not follow the in-app language.
        navigationItem.backButtonDisplayMode = .minimal
        // KHANDAQ (redesign v2): the editor style of iOS 16+, as the references of the kit v2 were drawn (the back
        // chevron alone); the title's place is AirBarTitle's (placeBarTitle).
        if #available(iOS 16.0, *) {
            navigationItem.style = .editor
        }
        placeBarTitle()
        scroll.alwaysBounceVertical = true
        scroll.keyboardDismissMode = .interactive
        view.addSubview(scroll)
        scroll.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        column.axis = .vertical
        column.spacing = KQSpace.x24
        scroll.addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.bottom.equalToSuperview().offset(-KQSpace.x32)
            // KHANDAQ (task 23): 16 in from the safe edges, and no wider than the text measure in the middle of a
            // wider screen (an iPad, a large window; design/DESIGN.md "Air on the phone"). A phone keeps the edges. The
            // width is a required constant set before each layout (viewWillLayoutSubviews): a width the column could
            // leave to its words let a long line widen it and the layout never settled.
            $0.centerX.equalTo(view.safeAreaLayoutGuide)
            columnWidth = $0.width.equalTo(AirScrollController.columnWidth(safeWidth: view.bounds.width)).constraint
        }
        // The content as wide as the screen: pinned to the safe area only, it had no width at all, and a
        // scroll to a view (VoiceOver moving to a field below the fold, scrollRectToVisible) found nothing
        // to show. The column still keeps to the safe area; nothing scrolls sideways.
        scroll.contentLayoutGuide.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor).isActive = true
        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillChangeFrame, object: nil)
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillHide, object: nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        let safe = view.bounds.width - view.safeAreaInsets.left - view.safeAreaInsets.right
        columnWidth?.update(offset: AirScrollController.columnWidth(safeWidth: safe))
    }

    /// KHANDAQ (redesign v2): the title of the bar at its leading side, next to the back chevron, as the kit draws
    /// the bar of a page (.toolbar .bartext). UIKit centres a bar's title (the editor style of iOS 16 did not move it
    /// on the iOS 26 simulator), so the page gives its bar a title view (AirBarTitle) that takes the room between the
    /// bar's items and holds the words at its leading edge. A screen with an item of its own at the leading side
    /// (Cancel, Close) or a title view of its own keeps the system's centred title.
    let barTitle = AirBarTitle()

    override var title: String? {
        didSet {
            barTitle.text = title
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        placeBarTitle()
    }

    private func placeBarTitle() {
        // The stack's back item (StackBack) is not one of the screen's own.
        let ownLeadingItem = !navigationItem.ownLeftItems.isEmpty
        if navigationItem.titleView == nil && !ownLeadingItem {
            barTitle.text = title
            navigationItem.titleView = barTitle
        }
        else if navigationItem.titleView === barTitle && ownLeadingItem {
            navigationItem.titleView = nil
        }
    }

    /// KHANDAQ (task 23): the column of a screen of sections: 16 in from each safe edge, at most the text measure.
    static func columnWidth(safeWidth: CGFloat) -> CGFloat {
        return max(0, min(safeWidth - 2 * KQSpace.x16, KQSize.textMeasure))
    }

    /// A section: its heading, then its views; `rows` sit in a card of the kit (paper, corners of 16), a hairline
    /// between them.
    @discardableResult
    func addSection(_ title: String?, views: [UIView] = [], rows: [UIView] = [], note: String? = nil) -> UIStackView {
        var parts: [UIView] = []
        if let title = title {
            parts.append(AirKit.heading(title))
        }
        parts.append(contentsOf: views)
        if !rows.isEmpty {
            let list = AirKit.column(rows, spacing: 0)
            list.backgroundColor = KQColor.surface
            AirKit.addRowHairlines(rows)
            let plate = AirKit.card()
            plate.addSubview(list)
            list.snp.makeConstraints {
                $0.edges.equalToSuperview()
            }
            parts.append(plate)
        }
        if let note = note {
            parts.append(AirKit.note(note))
        }
        let section = AirKit.column(parts, spacing: KQSpace.x8)
        column.addArrangedSubview(section)
        return section
    }

    @objc private func keyboardChanged(_ note: Notification) {
        guard let frame = (note.userInfo?[UIKeyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue else {
            return
        }
        guard adjustsForKeyboard else {
            return
        }
        let inView = view.convert(frame, from: nil)
        let overlap = note.name == .UIKeyboardWillHide ? 0 : max(0, view.bounds.maxY - inView.minY - view.safeAreaInsets.bottom)
        scroll.contentInset.bottom = overlap
        scroll.scrollIndicatorInsets.bottom = overlap
        guard overlap > 0 else {
            revealedField = nil
            revealedOverlap = 0
            return
        }
        // After this pass, with the new inset in place.
        DispatchQueue.main.async { [weak self] in
            self?.revealFocusedField(overlap: overlap)
        }
    }

    /// The field being typed in comes out from under the keyboard (a name edited where it stands on
    /// You, a field of the group settings): UIKit scrolls only a table to it, so on a short phone, or
    /// at the large text sizes, the field stayed under the keyboard.
    ///
    /// KHANDAQ (inbox #52, 29.11.2026): once for a keyboard over a field, and again when the keyboard grows or another
    /// field takes it. UIKit can tell of the same keyboard again, and the screen went back to the field each time, also
    /// while you had scrolled away from it to read the list under it.
    private func revealFocusedField(overlap: CGFloat) {
        guard let field = AirScrollController.firstResponder(in: column), field.window != nil else {
            return
        }
        let fresh = field !== revealedField || overlap > revealedOverlap + 0.5
        revealedField = field
        revealedOverlap = overlap
        guard fresh else {
            return
        }
        // Worked out by hand, as on the first launch, not left to scrollRectToVisible: a field taller than
        // what the keyboard leaves has to keep its top in sight.
        let rect = field.convert(field.bounds, to: scroll).insetBy(dx: 0, dy: -KQSpace.x12)
        let inset = scroll.adjustedContentInset
        let visible = scroll.bounds.height - inset.top - inset.bottom
        var offset = scroll.contentOffset.y
        if rect.maxY > offset + inset.top + visible {
            offset = rect.maxY - inset.top - visible
        }
        // A field taller than what the keyboard leaves keeps its top in sight.
        if rect.minY < offset + inset.top {
            offset = rect.minY - inset.top
        }
        let lowest = -inset.top
        let highest = max(lowest, scroll.contentSize.height + inset.bottom - scroll.bounds.height)
        offset = min(max(offset, lowest), highest)
        guard abs(offset - scroll.contentOffset.y) > 0.5 else {
            return
        }
        scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: offset), animated: !UIAccessibilityIsReduceMotionEnabled())
    }

    private static func firstResponder(in view: UIView) -> UIView? {
        if view.isFirstResponder {
            return view
        }
        for subview in view.subviews {
            if let found = firstResponder(in: subview) {
                return found
            }
        }
        return nil
    }
}

// MARK: - Row

/// A row of a settings list: the title, a quiet line under it if needed, the value on the trailing
/// side and a chevron when it opens something. KHANDAQ (redesign v2): the kit's row (.id-row), at least
/// `minHeight`, the words `KQSpacing.rowBlock` from its top and bottom, more when the text grows; the whole row is the
/// target. With `icon`, the kit's glyph in the action colour at the leading side, silent for VoiceOver (the title says
/// what the row is).
final class AirSettingRow: UIControl {
    /// The least height of a row of settings, the kit's settings-row (48), never below the touch target; the check row
    /// (AirChoiceRow) and the dossier's Notifications (AirNotifyRow) keep to it too.
    static let minHeight: CGFloat = max(KQSize.targetIos, KQSize.settingsRow)

    let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    let detailLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 0)
    let valueLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 2)
    /// The leading glyph of a row made with `icon`; nil for any other.
    private(set) var iconView: UIImageView?
    private let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    private var accessory: UIView?
    /// The count before the chevron (setCount); nil until a row is given one.
    private(set) var counter: AirCountBadge?
    /// The switch of a row made by `toggle`; nil for any other.
    var accessorySwitch: UISwitch? {
        return accessory as? UISwitch
    }
    private let stack = UIStackView()

    /// `inset`: the side margin of the row's words, the kit's 14 in a list (KQSpacing.rowInline); 0 where the row runs
    /// flush with a column that has its own (the contact dossier).
    init(title: String, detail: String? = nil, value: String? = nil, opens: Bool = true, danger: Bool = false,
         inset: CGFloat = KQSpacing.rowInline, icon: String? = nil) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        titleLabel.text = title
        titleLabel.textColor = danger ? KQColor.danger : KQColor.ink
        detailLabel.text = detail
        detailLabel.isHidden = (detail ?? "").isEmpty
        valueLabel.text = value
        valueLabel.isHidden = (value ?? "").isEmpty
        valueLabel.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        // The value keeps to its words on the trailing side, next to the chevron; the title takes the
        // rest of the row.
        valueLabel.setContentHuggingPriority(.defaultHigh, for: .horizontal)
        for label in [titleLabel, detailLabel] {
            label.setContentHuggingPriority(UILayoutPriority(rawValue: UILayoutPriority.defaultLow.rawValue - 1), for: .horizontal)
        }
        chevron.tintColor = KQColor.ink2
        chevron.contentMode = .scaleAspectFit
        chevron.isHidden = !opens

        if let icon = icon {
            let glyph = UIImageView(image: AirIcon.image(icon))
            glyph.tintColor = danger ? KQColor.danger : KQColor.accent
            glyph.contentMode = .scaleAspectFit
            glyph.isAccessibilityElement = false
            glyph.setContentHuggingPriority(.required, for: .horizontal)
            glyph.setContentCompressionResistancePriority(.required, for: .horizontal)
            glyph.snp.makeConstraints {
                $0.size.equalTo(KQSize.icon)
            }
            stack.addArrangedSubview(glyph)
            iconView = glyph
        }
        let texts = AirKit.column([titleLabel, detailLabel], spacing: KQSpace.x2)
        texts.isUserInteractionEnabled = false
        stack.addArrangedSubview(texts)
        stack.addArrangedSubview(valueLabel)
        stack.addArrangedSubview(chevron)
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(inset)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        arrangeValue()
        applyAccessibilityText()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeValue()
        }
        if previousTraitCollection?.layoutDirection != traitCollection.layoutDirection {
            applyDirection()
        }
    }

    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            applyDirection()
        }
    }

    /// The chevron of the icon set points down; a row that opens a screen points it to the trailing
    /// side, and a value beside the title keeps to that side too, whichever way the row reads now.
    private func applyDirection() {
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        chevron.transform = CGAffineTransform(rotationAngle: (rightToLeft ? 1 : -1) * .pi / 2)
        let under = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        valueLabel.textAlignment = under ? .natural : (rightToLeft ? .left : .right)
    }

    /// At the accessibility text sizes the value goes under the title, as in the system Settings: side
    /// by side, a long title would break in the middle of a word.
    private func arrangeValue() {
        guard let texts = stack.arrangedSubviews.first(where: { $0 is UIStackView }) as? UIStackView,
              let textsIndex = stack.arrangedSubviews.firstIndex(of: texts) else {
            return
        }
        let under = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        valueLabel.removeFromSuperview()
        if under {
            texts.insertArrangedSubview(valueLabel, at: 1)
        }
        else {
            stack.insertArrangedSubview(valueLabel, at: textsIndex + 1)
        }
        valueLabel.numberOfLines = under ? 0 : 2
        applyDirection()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// A trailing control instead of the value and chevron (a switch); the row then does not act as a
    /// button itself.
    func setAccessory(_ view: UIView) {
        accessory?.removeFromSuperview()
        accessory = view
        valueLabel.isHidden = true
        chevron.isHidden = true
        stack.addArrangedSubview(view)
        stack.isUserInteractionEnabled = true
        isAccessibilityElement = false
        // A switch that says the row's title (and its note as the hint) is read once, not after the
        // same words read out of the labels.
        titleLabel.isAccessibilityElement = view.accessibilityLabel != titleLabel.text
        detailLabel.isAccessibilityElement = view.accessibilityHint == nil || view.accessibilityHint != detailLabel.text
    }

    func setValue(_ value: String?) {
        valueLabel.text = value
        valueLabel.isHidden = (value ?? "").isEmpty || accessory != nil
        applyAccessibilityText()
    }

    /// KHANDAQ (redesign v2, C08 `contacts`; on Android AirSettingRow.setCount): a count before the chevron, the kit's
    /// counter on the accent (Requests on the Contacts page), hidden at zero; VoiceOver hears it as the row's value.
    func setCount(_ count: Int) {
        let badge: AirCountBadge
        if let counter = counter {
            badge = counter
        }
        else {
            badge = AirCountBadge()
            badge.apply(.counter)
            let place = stack.arrangedSubviews.firstIndex(of: chevron) ?? stack.arrangedSubviews.count
            stack.insertArrangedSubview(badge, at: place)
            counter = badge
        }
        badge.setCount(count, animated: false)
        applyAccessibilityText()
    }

    /// The title, for a row whose name follows a state (Change the PIN, or the lock password).
    func setTitle(_ title: String) {
        titleLabel.text = title
        applyAccessibilityText()
    }

    /// The quiet line under the title, for a row whose state changes while it is on screen (Check for updates).
    func setDetail(_ detail: String?) {
        detailLabel.text = detail
        detailLabel.isHidden = (detail ?? "").isEmpty
        applyAccessibilityText()
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        applyDirection()
    }

    private func applyAccessibilityText() {
        accessibilityLabel = titleLabel.text
        let count = counter?.countText
        accessibilityValue = [valueLabel.text, count, detailLabel.text].compactMap { $0 }.filter { !$0.isEmpty }
            .joined(separator: SpokenJoin.current.parts)
    }
}

// MARK: - Segment

/// A choice of a few short options side by side (.kq-seg): a sunken track, the chosen option raised
/// with a hairline. The track keeps to its words on the leading side; when they do not fit the width
/// (a long translation, the accessibility text sizes) the options stand one under another, each the
/// full width. Choosing an option sends .valueChanged.
final class AirSegmentedControl: UIControl {
    private let track = UIView()
    private let stack = UIStackView()
    private var segments: [AirSegment] = []
    private var hugTrailing: Constraint?
    private var fillTrailing: Constraint?

    private(set) var selectedIndex: Int

    /// `label` names the choice for VoiceOver; `identifiers` name the options, one per title.
    /// `spokenTitles`, when given, are what VoiceOver says of each option instead of its title (a short title such
    /// as "XS" said in full).
    init(label: String, titles: [String], identifiers: [String], selectedIndex: Int, spokenTitles: [String]? = nil) {
        self.selectedIndex = selectedIndex
        super.init(frame: .zero)
        // The options are the elements; VoiceOver hears them as one group under `label`.
        isAccessibilityElement = false
        accessibilityLabel = label
        accessibilityContainerType = .semanticGroup

        track.backgroundColor = KQColor.sunken
        track.layer.cornerRadius = KQRadius.field
        addSubview(track)
        stack.axis = .horizontal
        stack.alignment = .fill
        stack.distribution = .fill
        track.addSubview(stack)
        for (index, title) in titles.enumerated() {
            let segment = AirSegment(title: title)
            segment.accessibilityIdentifier = index < identifiers.count ? identifiers[index] : nil
            if let spoken = spokenTitles, index < spoken.count {
                segment.accessibilityLabel = spoken[index]
            }
            segment.addTarget(self, action: #selector(segmentTapped(_:)), for: .touchUpInside)
            segments.append(segment)
            stack.addArrangedSubview(segment)
        }
        track.snp.makeConstraints {
            $0.top.bottom.leading.equalToSuperview()
            hugTrailing = $0.trailing.lessThanOrEqualToSuperview().constraint
            fillTrailing = $0.trailing.equalToSuperview().constraint
        }
        fillTrailing?.deactivate()
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x2)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Whether the options stand one under another, for the tests.
    var isStacked: Bool {
        return stack.axis == .vertical
    }

    /// Shows `index` as chosen without sending .valueChanged: the value changed somewhere else.
    func select(_ index: Int) {
        guard segments.indices.contains(index) else {
            return
        }
        selectedIndex = index
        apply()
    }

    /// KHANDAQ (task 55): the option `index` stands off (Full HD where the camera cannot give it): in ink-3, it takes no
    /// tap and VoiceOver says it dimmed; or on again. Every option stands on until told.
    func setOption(_ index: Int, enabled: Bool) {
        guard segments.indices.contains(index) else {
            return
        }
        segments[index].isEnabled = enabled
    }

    /// Whether the option `index` takes a tap; no for an option there is not.
    func isOptionEnabled(_ index: Int) -> Bool {
        return segments.indices.contains(index) && segments[index].isEnabled
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0 else {
            return
        }
        // Side by side only while every option keeps its words on one line.
        let needed = segments.reduce(2 * KQSpace.x2) { $0 + $1.intrinsicContentSize.width }
        let axis: UILayoutConstraintAxis = needed <= bounds.width ? .horizontal : .vertical
        guard stack.axis != axis else {
            return
        }
        stack.axis = axis
        if axis == .horizontal {
            fillTrailing?.deactivate()
            hugTrailing?.activate()
        }
        else {
            hugTrailing?.deactivate()
            fillTrailing?.activate()
        }
        setNeedsLayout()
    }

    @objc private func segmentTapped(_ sender: AirSegment) {
        guard sender.isEnabled, let index = segments.firstIndex(where: { $0 === sender }), index != selectedIndex else {
            return
        }
        selectedIndex = index
        UIView.transition(with: track, duration: KQMotion.duration(KQMotion.state), options: [.transitionCrossDissolve],
                          animations: { self.apply() }, completion: nil)
        sendActions(for: .valueChanged)
    }

    private func apply() {
        for (index, segment) in segments.enumerated() {
            segment.isSelected = index == selectedIndex
        }
    }
}

/// One option of AirSegmentedControl: its words, raised with a hairline while chosen.
private final class AirSegment: UIControl {
    private let titleLabel = AirKit.label(.label, color: KQColor.ink2, lines: 0)

    init(title: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityLabel = title
        layer.cornerRadius = KQRadius.field - KQSpace.x2
        titleLabel.text = title
        titleLabel.textAlignment = .center
        titleLabel.isUserInteractionEnabled = false
        addSubview(titleLabel)
        titleLabel.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x10)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x6)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x6)
            $0.centerY.equalToSuperview()
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos - 2 * KQSpace.x2)
        }
        apply()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The width the words take on one line, with the padding on both sides. Measured from the text
    /// itself: a wrapping label reports less once it has been laid out narrow.
    override var intrinsicContentSize: CGSize {
        let font: UIFont = titleLabel.font ?? KQFont.font(.label)
        let words = ((titleLabel.text ?? "") as NSString).size(withAttributes: [NSAttributedStringKey.font: font])
        return CGSize(width: ceil(words.width) + 2 * KQSpace.x10, height: UIViewNoIntrinsicMetric)
    }

    override var isSelected: Bool {
        didSet {
            apply()
        }
    }

    override var isHighlighted: Bool {
        didSet {
            apply()
        }
    }

    /// KHANDAQ (task 55): an option the device cannot give stands in ink-3, said dimmed.
    override var isEnabled: Bool {
        didSet {
            apply()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        invalidateIntrinsicContentSize()
        apply()
    }

    private func apply() {
        if isSelected {
            backgroundColor = KQColor.raised
            layer.borderWidth = KQStroke.hairline
            layer.borderColor = airCGColor(KQColor.lineStrong)
        }
        else {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
            layer.borderWidth = 0
        }
        titleLabel.textColor = !isEnabled ? KQColor.ink3 : (isSelected ? KQColor.ink : KQColor.ink2)
        var traits = isSelected ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
        if !isEnabled {
            traits |= UIAccessibilityTraitNotEnabled
        }
        accessibilityTraits = traits
    }
}

// MARK: - Confirmation

/// A confirmation on the phone (redesign stage 3, E21): a sheet from below that says what will happen
/// in one sentence, with the verb on its button and Cancel apart.
enum AirConfirm {
    /// `source` anchors the sheet on an iPad (place). `cancel` runs on Cancel and on a tap beside.
    static func sheet(title: String?,
                      message: String?,
                      verb: String,
                      style: UIAlertActionStyle = .destructive,
                      source: UIView?,
                      cancel: (() -> Void)? = nil,
                      perform: @escaping () -> Void) -> UIAlertController {
        let sheet = UIAlertController(title: title, message: message, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: verb, style: style) { _ in
            perform()
        })
        sheet.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel) { _ in
            cancel?()
        })
        place(sheet, at: source)
        return sheet
    }

    /// Where a question stands. KHANDAQ (TF 143033): on a phone it comes up from below, its verb over Cancel, so it has
    /// no source. iOS 27 shows the iOS 26 design whatever the app asks, and there an action sheet with a source is a
    /// popover at that source on a phone too: by its row the question of Clear history in a group's dossier stood as a
    /// narrow see-through popover over the rows, its title wrapped and no Cancel; with the bounds of a whole screen for
    /// its source it had stood squeezed in the navigation bar over the title (inbox #51, 29.11.2026).
    ///
    /// An iPad shows an action sheet as a popover and must have its source: `barButtonItem`, or `source` at `rect`
    /// (its bounds unless given), or a whole screen (the view of its controller) from below at the middle of its bottom
    /// edge and without an arrow, which would point at nothing.
    static func place(_ sheet: UIViewController,
                      at source: UIView?,
                      rect: CGRect? = nil,
                      barButtonItem: UIBarButtonItem? = nil,
                      idiom: UIUserInterfaceIdiom = UIDevice.current.userInterfaceIdiom) {
        guard pointsAtSource(idiom), let popover = sheet.popoverPresentationController else {
            return
        }
        if let item = barButtonItem {
            popover.barButtonItem = item
        }
        else if let source = source {
            popover.sourceView = source
            if rect == nil && source.next is UIViewController {
                popover.sourceRect = CGRect(x: source.bounds.midX, y: source.bounds.maxY, width: 0, height: 0)
                popover.permittedArrowDirections = []
            }
            else {
                popover.sourceRect = rect ?? source.bounds
            }
        }
    }

    /// KHANDAQ (task 23, 06.12.2026): on an iPad, a sheet that has no source yet takes `host`, the view of the screen
    /// it comes over (place: from below at the middle of its bottom edge). Without one an iPad before iPadOS 26 throws
    /// for an action sheet or a share sheet, and iPadOS 26 stands the question in the middle of the screen as an alert.
    /// One with its source, and every sheet on a phone, is left as it is.
    static func placeIfLoose(_ controller: UIViewController,
                             at host: UIView,
                             idiom: UIUserInterfaceIdiom = UIDevice.current.userInterfaceIdiom) {
        guard pointsAtSource(idiom), let popover = controller.popoverPresentationController,
              popover.sourceView == nil, popover.barButtonItem == nil else {
            return
        }
        if #available(iOS 16.0, *), popover.sourceItem != nil {
            return
        }
        place(controller, at: host, idiom: idiom)
    }

    /// A question points at its source only on an iPad (place).
    static func pointsAtSource(_ idiom: UIUserInterfaceIdiom = UIDevice.current.userInterfaceIdiom) -> Bool {
        return idiom == .pad
    }
}

// MARK: - Kit pieces of the redesign v2

/// KHANDAQ (redesign v2): a field with its label over it, as the kit draws the fields of its pages: the label in the
/// heading role, then the field. VoiceOver reads the label once: it is silent when the field already says it.
final class AirLabelledField: UIView {
    let label = AirKit.label(.heading, color: KQColor.ink, lines: 0)
    let field: UIView

    init(label text: String, field: UIView) {
        self.field = field
        super.init(frame: .zero)
        label.text = text
        let stack = AirKit.column([label, field], spacing: KQSpace.x10)
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        let fieldName = (field as? AirLineField)?.field.accessibilityLabel ?? field.accessibilityLabel
        label.isAccessibilityElement = fieldName != text
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// KHANDAQ (redesign v2): the soft square of a hero: 88 points, corners of 27, the sunken ground, the glyph in the
/// action colour. Silent for VoiceOver: the title next to it says it.
final class AirHeroTile: UIView {
    static let glyphSide: CGFloat = KQSpace.x32
    let iconView = UIImageView()

    init(icon: String, tint: UIColor = KQColor.accent) {
        super.init(frame: .zero)
        isAccessibilityElement = false
        backgroundColor = KQColor.sunken
        layer.cornerRadius = KQRadius.heroDisc
        layer.cornerCurve = .continuous
        iconView.image = AirIcon.image(icon)
        iconView.tintColor = tint
        iconView.contentMode = .scaleAspectFit
        addSubview(iconView)
        iconView.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(AirHeroTile.glyphSide)
        }
        snp.makeConstraints {
            $0.size.equalTo(KQSize.heroDisc)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// KHANDAQ (redesign v2): the hero of a kit page or card, in the middle: a tile or a face, the title, the words
/// under it in ink-2. The title is a header for VoiceOver.
final class AirHeroView: UIView {
    let titleLabel = AirKit.label(.display, color: KQColor.ink, lines: 0)
    let messageLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)

    /// `top`: the tile or the face (a tile of 82 for a person, as the kit's confirmation of Block), or nil.
    init(top: UIView?, title: String?, message: String?) {
        super.init(frame: .zero)
        titleLabel.text = title
        titleLabel.textAlignment = .center
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        titleLabel.isHidden = (title ?? "").isEmpty
        messageLabel.text = message
        messageLabel.textAlignment = .center
        messageLabel.isHidden = (message ?? "").isEmpty
        let stack = AirKit.column([], spacing: KQSpace.x8)
        if let top = top {
            let holder = UIView()
            holder.addSubview(top)
            top.snp.makeConstraints {
                $0.top.bottom.centerX.equalToSuperview()
                $0.leading.greaterThanOrEqualToSuperview()
            }
            stack.addArrangedSubview(holder)
            stack.setCustomSpacing(KQSpace.x8 + KQSpace.x10, after: holder)
        }
        stack.addArrangedSubview(titleLabel)
        stack.addArrangedSubview(messageLabel)
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(top == nil ? KQSpace.x20 : KQSpace.x20 + KQSpace.x10)
            $0.bottom.equalToSuperview().offset(-KQSpace.x8)
            $0.leading.trailing.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// KHANDAQ (redesign v2): the ID card of the kit: a card with its heading and the key in mono, in groups of four,
/// left to right whatever the language. VoiceOver reads the heading and then the groups.
final class AirIdCard: UIView {
    let titleLabel = AirKit.label(.heading, color: KQColor.ink, lines: 0)
    let keyLabel = AirKit.label(.monoEntry, color: KQColor.ink, lines: 0)
    private let head = UIStackView()

    init(title: String, key: String) {
        super.init(frame: .zero)
        let card = AirKit.card()
        addSubview(card)
        card.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        titleLabel.text = title
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        head.axis = .horizontal
        head.alignment = .center
        head.spacing = KQSpace.x10
        head.addArrangedSubview(titleLabel)
        keyLabel.semanticContentAttribute = .forceLeftToRight
        keyLabel.textAlignment = .left
        keyLabel.lineBreakMode = .byWordWrapping
        setKey(key)
        let stack = AirKit.column([head, keyLabel], spacing: KQSpace.x10)
        card.addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x14)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func setKey(_ key: String) {
        keyLabel.text = AirKeyFormat.groups(key).joined(separator: " ")
    }

    /// A control at the trailing side of the heading (Copy, Share), as the kit puts a link there.
    func setHeadAccessory(_ view: UIView) {
        if head.arrangedSubviews.count > 1 {
            head.arrangedSubviews.last?.removeFromSuperview()
        }
        head.addArrangedSubview(view)
    }
}

/// KHANDAQ (redesign v2, COORDINATION 12): the confirmation of a weighty step as the kit draws it, a sheet from below
/// with a card: the hero (a glyph or a face), the title, what follows, the verb (red for a removal), and Cancel as a
/// link; a note may stand under the card. Opt-in: the other questions keep the system sheet (AirConfirm.sheet). The
/// verb closes the sheet first and then acts; Cancel or a swipe only closes it.
final class AirConfirmCardController: UIViewController {
    private let hero: UIView?
    private let titleText: String
    private let message: String?
    private let verb: String
    private let verbIcon: String?
    private let verbStyle: AirButton.Style
    private let note: String?
    private let perform: () -> Void
    private let scroll = UIScrollView()
    private let stack = AirKit.column([], spacing: KQSpace.x14)
    private var noteLabel: UILabel?
    private(set) var verbButton: AirButton!
    private(set) var cancelButton: AirQuietButton!

    init(hero: UIView?, title: String, message: String?, verb: String, verbIcon: String? = nil,
         verbStyle: AirButton.Style = .dangerFill, note: String? = nil, perform: @escaping () -> Void) {
        self.hero = hero
        self.titleText = title
        self.message = message
        self.verb = verb
        self.verbIcon = verbIcon
        self.verbStyle = verbStyle
        self.note = note
        self.perform = perform
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheetPhone
            if #available(iOS 16.0, *) {
                sheet.detents = [.custom { [weak self] context in
                    return min(self?.fittingHeight() ?? context.maximumDetentValue, context.maximumDetentValue)
                }]
            }
            else {
                sheet.detents = [.medium(), .large()]
            }
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "air.confirm.card"

        let card = AirKit.card()
        let inner = AirKit.column([], spacing: KQSpace.x14)
        inner.alignment = .fill
        inner.addArrangedSubview(AirHeroView(top: hero, title: titleText, message: message))
        let verbButton = AirButton(style: verbStyle, title: verb, icon: verbIcon)
        verbButton.accessibilityIdentifier = "air.confirm.verb"
        verbButton.addTarget(self, action: #selector(verbTapped), for: .touchUpInside)
        inner.addArrangedSubview(verbButton)
        let cancelButton = AirQuietButton(title: String(localized: "alert_cancel"))
        cancelButton.accessibilityIdentifier = "air.confirm.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        let cancelRow = UIView()
        cancelRow.addSubview(cancelButton)
        cancelButton.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        inner.addArrangedSubview(cancelRow)
        card.addSubview(inner)
        inner.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x16 + KQSpace.x2)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        stack.addArrangedSubview(card)
        if let note = note, !note.isEmpty {
            let label = AirKit.note(note)
            stack.addArrangedSubview(label)
            noteLabel = label
        }
        self.verbButton = verbButton
        self.cancelButton = cancelButton

        view.addSubview(scroll)
        scroll.alwaysBounceVertical = false
        scroll.snp.makeConstraints {
            $0.edges.equalTo(view.safeAreaLayoutGuide)
        }
        scroll.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x24)
            $0.bottom.equalToSuperview().offset(-KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
            $0.width.equalTo(scroll.frameLayoutGuide).offset(-2 * KQSpace.x16)
        }
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        noteLabel?.airAlignToStart()
    }

    /// The height the sheet asks for: the card and the note with their margins (a detent leaves out the bottom of the
    /// safe area).
    func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let width = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let size = stack.systemLayoutSizeFitting(CGSize(width: width - 2 * KQSpace.x16, height: UILayoutFittingCompressedSize.height),
                                                 withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        return KQSpace.x24 + ceil(size.height) + KQSpace.x16
    }

    @objc private func verbTapped() {
        let perform = self.perform
        dismiss(animated: true) {
            perform()
        }
    }

    @objc private func cancelTapped() {
        dismiss(animated: true)
    }
}

extension AirConfirm {
    /// KHANDAQ (redesign v2, COORDINATION 12): the kit's confirmation card for block, reset link, remove profile and
    /// delete from sign-in; present it with `present(_:animated:)`. `icon` puts the hero tile, `face` a person's tile
    /// (82 points in the kit) instead.
    static func card(title: String,
                     message: String?,
                     verb: String,
                     verbIcon: String? = nil,
                     icon: String? = nil,
                     face: UIView? = nil,
                     style: AirButton.Style = .dangerFill,
                     note: String? = nil,
                     perform: @escaping () -> Void) -> AirConfirmCardController {
        let hero = face ?? icon.map { AirHeroTile(icon: $0) }
        return AirConfirmCardController(hero: hero, title: title, message: message, verb: verb, verbIcon: verbIcon,
                                        verbStyle: style, note: note, perform: perform)
    }
}

// MARK: - Toast

/// A toast (.kq-toast): ink plate, one line of what happened and at most one action, above the bottom
/// edge or above a given view (the composer). It leaves by itself; VoiceOver hears it once it has shown, or under a
/// lock once the lock goes, if it still shows.
final class AirToast: UIView {
    private static weak var current: AirToast?

    /// KHANDAQ (DESIGN-spaces.md 7.1): what a toast tells a screen reader goes through here; the tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    /// The words of the toast that shows, held while a lock was up: said once the last lock goes.
    private static let lockWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: .khandaqLockCoverDidChange, object: nil, queue: nil) { _ in
        AirToast.sayHeldWords()
    }

    private let textLabel = AirKit.label(.label, color: KQColor.onInk, lines: 0)
    private let row = UIStackView()
    private var action: (() -> Void)?
    private var expired: (() -> Void)?
    private var timer: Timer?
    /// The words a screen reader was not told while a lock was up.
    private var heldWords: String?

    /// Shows `text` for `seconds`; `actionTitle` with `action` adds the one underlined button.
    /// `expired` runs once when the toast goes without its action being taken: its time ran out or
    /// another toast took its place. An undo commits there. KHANDAQ (accessibility I-56): `queued`, the words wait for
    /// what the screen reader says (TheirVideosAskedFor.queued), as after a focus moved a moment before. KHANDAQ
    /// (APP-13 i7): every toast's words wait so now, once it has shown (sayShown); `queued` stays for its callers.
    @discardableResult
    static func show(_ text: String, actionTitle: String? = nil, seconds: TimeInterval = 3, in host: UIView,
                     above anchor: UIView? = nil, action: (() -> Void)? = nil, expired: (() -> Void)? = nil,
                     queued: Bool = false) -> AirToast {
        current?.dismiss(animated: false)
        let toast = AirToast(text: text, actionTitle: actionTitle, action: action)
        toast.expired = expired
        host.addSubview(toast)
        toast.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualTo(host.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualTo(host.safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.width.lessThanOrEqualTo(KQSize.dialog)
            if let anchor = anchor, anchor.isDescendant(of: host) {
                $0.bottom.equalTo(anchor.snp.top).offset(-KQSpace.x12)
            }
            else {
                $0.bottom.equalTo(host.safeAreaLayoutGuide).offset(-KQSpace.x20)
            }
        }
        current = toast
        // KHANDAQ (APP-12, docs/SPOKEN.md): the text and its action, two sentences with the language's full stop.
        let words = [text, actionTitle].compactMap { $0 }.joined(separator: SpokenJoin.current.sentences)
        // KHANDAQ (DESIGN-spaces.md 7.1): what the app says while a lock is up stays under it: the words wait for the
        // lock to go, and are said then if the toast still shows.
        if PinAuthorizationCoordinator.isUnderLock(host) {
            _ = lockWatch
            toast.heldWords = words
            toast.present(seconds: seconds, saying: nil)
        } else {
            toast.present(seconds: seconds, saying: words)
        }
        return toast
    }

    /**
     KHANDAQ (APP-13 i7, docs/SPOKEN.md section 6; Android's snackbar, a live region a screen reader reads a moment
     after it comes, from the element as it is then): the words of the toast once it has shown, its fade in done, after
     what VoiceOver says. A toast another took the place of, or that went, on its way says nothing; a lock that came
     meanwhile holds the words as one that was up at show() does. It spoke as it began to come, over what VoiceOver
     said unless its caller asked it to wait.
     */
    private func sayShown(_ words: String) {
        guard timer != nil, SpokenGate.shows(self) else {
            return
        }
        if PinAuthorizationCoordinator.isUnderLock(self) {
            _ = AirToast.lockWatch
            heldWords = words
            return
        }
        AirToast.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    /// The words the toast that shows held under a lock, said once, when no lock is up any more.
    private static func sayHeldWords() {
        guard !PinAuthorizationCoordinator.isLockScreenShown, let toast = current, toast.timer != nil,
              let words = toast.heldWords else {
            return
        }
        toast.heldWords = nil
        post(UIAccessibilityAnnouncementNotification, words)
    }

    private init(text: String, actionTitle: String?, action: (() -> Void)?) {
        self.action = action
        super.init(frame: .zero)
        accessibilityIdentifier = "air.toast"
        backgroundColor = KQColor.ink
        layer.cornerRadius = KQRadius.card
        layer.shadowColor = KQColor.shadow.cgColor
        layer.shadowOpacity = 1
        layer.shadowOffset = CGSize(width: KQElevation.toast.x, height: KQElevation.toast.y)
        layer.shadowRadius = KQElevation.toast.blur / 2

        textLabel.text = text
        row.addArrangedSubview(textLabel)
        arrangeForTextSize(UIApplication.shared.preferredContentSizeCategory)
        if let actionTitle = actionTitle {
            let button = UIButton(type: .system)
            button.setAttributedTitle(NSAttributedString(string: actionTitle, attributes: [
                .font: KQFont.font(.label, weight: 600),
                .foregroundColor: KQColor.onInk,
                .underlineStyle: NSUnderlineStyle.styleSingle.rawValue,
            ]), for: .normal)
            button.titleLabel?.adjustsFontForContentSizeCategory = true
            button.accessibilityIdentifier = "air.toast.action"
            button.addTarget(self, action: #selector(actionTapped), for: .touchUpInside)
            button.setContentCompressionResistancePriority(.required, for: .horizontal)
            button.snp.makeConstraints {
                $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            }
            row.addArrangedSubview(button)
        }
        addSubview(row)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x6)
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.trailing.equalToSuperview().offset(-KQSpace.x12)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos - 2 * KQSpace.x6)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        layer.shadowColor = KQColor.shadow.cgColor
        arrangeForTextSize(traitCollection.preferredContentSizeCategory)
    }

    /// The action beside the words, or under them at the accessibility text sizes: beside an action
    /// that keeps its whole word, "Request declined" had a column a word wide and broke inside its words.
    private func arrangeForTextSize(_ category: UIContentSizeCategory) {
        let stacked = category.isAccessibilityCategory
        row.axis = stacked ? .vertical : .horizontal
        row.alignment = stacked ? .leading : .center
        row.spacing = stacked ? KQSpace.x2 : KQSpace.x16
    }

    /// The fade in, and the time the toast shows; `words` are said once the fade is done (sayShown), by its own
    /// time and not by the animation's end, which a test or a view off the screen may not wait for.
    private func present(seconds: TimeInterval, saying words: String?) {
        alpha = 0
        let reduce = UIAccessibilityIsReduceMotionEnabled()
        transform = reduce ? .identity : CGAffineTransform(translationX: 0, y: KQSpace.x8)
        let fade = KQMotion.duration(KQMotion.state)
        UIView.animate(withDuration: fade, delay: 0, options: [.curveEaseOut], animations: {
            self.alpha = 1
            self.transform = .identity
        }, completion: nil)
        // VoiceOver users get longer: the action has to be found first.
        let shown = UIAccessibilityIsVoiceOverRunning() ? max(seconds, 10) : seconds
        timer = Timer.scheduledTimer(withTimeInterval: shown, repeats: false) { [weak self] _ in
            self?.dismiss(animated: true)
        }
        if let words = words {
            DispatchQueue.main.asyncAfter(deadline: .now() + fade) { [weak self] in
                self?.sayShown(words)
            }
        }
    }

    func dismiss(animated: Bool) {
        timer?.invalidate()
        timer = nil
        let expired = self.expired
        self.expired = nil
        expired?()
        guard animated else {
            removeFromSuperview()
            return
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.state), animations: {
            self.alpha = 0
        }, completion: { _ in
            self.removeFromSuperview()
        })
    }

    @objc private func actionTapped() {
        let action = self.action
        self.action = nil
        expired = nil
        dismiss(animated: true)
        action?()
    }
}

// MARK: - What a screen says by itself

/**
 KHANDAQ (APP-13 i3, docs/DESIGN-spaces.md 7.1; Android's ToastGate.say and ToastGate.later): what a screen of the app
 tells VoiceOver by itself, not as the answer to a touch of the person's, goes through here. It is said at once while no
 lock is up over what says it, and from a lock's own window. Under a lock the words wait, in memory only, and come once
 the last lock goes, after what VoiceOver says there: within ten minutes of when they came, and only if what says them
 still shows and its own check says they are still to the point. The same words wait once; at most three wait, the
 newest. A toast, the in-app band, the band of no network, a note under a field and "Request accepted" hold their own
 words. Main thread.
 */
enum SpokenGate {
    /// How long words held under a lock stay to the point, from when they came (ToastGate.UNTIL_UNLOCK_MS).
    static let keepFor: TimeInterval = 10 * 60
    /// At most this many words wait for the last lock to go: the newest (ToastGate.HELD_MAX).
    static let heldMax = 3

    /// What tells VoiceOver; the tests listen here.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    /// The clock of the wait, in seconds; the tests put their own.
    static var now: () -> TimeInterval = { ProcessInfo.processInfo.systemUptime }

    /// Words waiting for the last lock to go.
    private struct Held {
        let words: String
        weak var source: UIView?
        let came: TimeInterval
        let still: (() -> Bool)?
        let said: (_ afterLock: Bool) -> Void
    }

    /// The words held, the oldest first.
    private static var held: [Held] = []

    /// The words held come once the last lock goes.
    private static let lockWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: .khandaqLockCoverDidChange, object: nil, queue: nil) { _ in
        SpokenGate.sayHeldWords()
    }

    /// `words` told to VoiceOver by itself from `source`: at once, after what VoiceOver says when `queued`; once a lock
    /// held them, always after it, while `still` says they are still to the point.
    static func say(_ words: String?, from source: UIView?, queued: Bool = false, still: (() -> Bool)? = nil) {
        guard let words = words else {
            return
        }
        later(words, from: source, still: still) { afterLock in
            SpokenGate.post(UIAccessibilityAnnouncementNotification,
                            queued || afterLock ? TheirVideosAskedFor.queued(words) : words)
        }
    }

    /// What `said` tells VoiceOver of `words` by itself from `source`: at once while no lock is up over `source`, else
    /// once the last lock goes, as above. `said` learns whether a lock held the words. Words with nothing left to say
    /// them from, as a send that failed after its conversation closed, are said at once with no lock up, as before
    /// the gate, and not at all under one: nothing shows them after it.
    static func later(_ words: String?, from source: UIView?, still: (() -> Bool)? = nil,
                      said: @escaping (_ afterLock: Bool) -> Void) {
        guard let words = words, !words.isEmpty else {
            return
        }
        guard let source = source else {
            if !PinAuthorizationCoordinator.isLockScreenShown {
                said(false)
            }
            return
        }
        guard PinAuthorizationCoordinator.isUnderLock(source) else {
            said(false)
            return
        }
        _ = lockWatch
        held.removeAll { $0.words == words }
        held.append(Held(words: words, source: source, came: now(), still: still, said: said))
        if held.count > heldMax {
            held.removeFirst(held.count - heldMax)
        }
    }

    /// No lock is up any more: the words held are said once each, in the order they came, those of the last ten
    /// minutes whose source still shows and that are still to the point.
    private static func sayHeldWords() {
        guard !PinAuthorizationCoordinator.isLockScreenShown, !held.isEmpty else {
            return
        }
        let due = held
        held = []
        let at = now()
        for one in due where at - one.came <= keepFor {
            guard let source = one.source, shows(source), one.still?() ?? true else {
                continue
            }
            one.said(true)
        }
    }

    /// `view` is on the screen: in a window, and neither it nor a view around it hidden.
    static func shows(_ view: UIView) -> Bool {
        guard view.window != nil else {
            return false
        }
        var next: UIView? = view
        while let one = next {
            if one.isHidden {
                return false
            }
            next = one.superview
        }
        return true
    }
}
