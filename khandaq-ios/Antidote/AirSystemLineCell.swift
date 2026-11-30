// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// KHANDAQ (owner, 30.11.2026, system rows): the row of a system line in a group's log (AirSystemLine). The words are in
// the service ink, centred; a member it names is in that member's tone and a step bolder, as the name over their entries,
// and a tap on the name, or VoiceOver's button for it, opens that member as the name over their entries does
// (ChatGroupController.openMember). The owner found three such lines in a row an empty screen apart: the row is as tall as
// its words with the room of an entry above and below, and two lines in a row stand close.

/// How a name of a system line is drawn and whether it opens the member.
enum AirSystemLineNameStyle: Equatable {
    /// Another member, by their key: in their tone, and it opens them.
    case member(tone: Int)
    /// You: in the tone of "You" over your own entries, and it opens nothing, as your own name there.
    case you
    /// A name the row kept no key of: words of the line.
    case plain

    /// The style of `name` for you, whose key in the group is `selfKey`.
    static func of(_ name: AirSystemLine.Name, selfKey: String?) -> AirSystemLineNameStyle {
        guard !name.key.isEmpty else {
            return .plain
        }
        if let own = selfKey, !own.isEmpty, own.uppercased() == name.key {
            return .you
        }
        return .member(tone: AirTone.index(for: name.key))
    }

    /// Whether a tap on the name opens a member.
    var opens: Bool {
        if case .member = self {
            return true
        }
        return false
    }
}

/// The type, the inks and the room of the system lines.
enum AirSystemLineMetrics {
    /// The words of the line: 14 points at the default text size (the label role, regular), scaled with the person's.
    static func font() -> UIFont {
        return KQFont.font(.label, weight: 400)
    }

    /// A name, a step bolder than the words around it, as the name over an entry.
    static func nameFont() -> UIFont {
        return KQFont.font(.label, weight: 600)
    }

    /// The ink of the words: the service ink of the log, as before (5.8:1 on the log in both themes).
    static let ink = KQColor.ink3

    /// The ink of a name drawn as `style`.
    static func ink(_ style: AirSystemLineNameStyle) -> UIColor {
        switch style {
            case .member(let tone):
                return AirTone.color(at: tone)
            case .you:
                return AirTone.you
            case .plain:
                return ink
        }
    }

    /// The margin at each side, as the entries of the log have it.
    static let side: CGFloat = AirEntryMetrics.logStart

    /// The room of a line toward an entry of the log or its end: an entry's own (AirEntryMetrics.entryInset), so an entry
    /// and a line stand as far apart as two entries do.
    static let entryGap: CGFloat = AirEntryMetrics.entryInset
    /// The room of a line toward another system line: two lines in a row stand KQSpace.x4 apart.
    static let lineGap: CGFloat = KQSpace.x2

    /// The room above and below a line, by what stands next to it on the screen.
    static func insets(systemAbove: Bool, systemBelow: Bool) -> UIEdgeInsets {
        return UIEdgeInsets(top: systemAbove ? lineGap : entryGap,
                            left: side,
                            bottom: systemBelow ? lineGap : entryGap,
                            right: side)
    }

    /// How many lines the words may take before the names are shortened: two; as many as they need at the
    /// accessibility text sizes (0), where two lines hold a few words and the names would be cut to nothing.
    static func maximumLines(_ category: UIContentSizeCategory = UIApplication.shared.preferredContentSizeCategory) -> Int {
        return category.isAccessibilityCategory ? 0 : 2
    }
}

/// The words of a system line laid out at a width, as AirSystemLineView draws them.
enum AirSystemLineLayout {
    /// The line's words with their type and inks; a name in `styles` at the same index as in `line.names`.
    static func attributed(_ line: AirSystemLine, styles: [AirSystemLineNameStyle]) -> NSAttributedString {
        let paragraph = NSMutableParagraphStyle()
        paragraph.alignment = .center
        paragraph.lineBreakMode = .byWordWrapping
        if let rightToLeft = line.rightToLeft {
            paragraph.baseWritingDirection = rightToLeft ? .rightToLeft : .leftToRight
        }
        let text = NSMutableAttributedString(string: line.text, attributes: [
            .font: AirSystemLineMetrics.font(),
            .foregroundColor: AirSystemLineMetrics.ink,
            .paragraphStyle: paragraph,
        ])
        for (index, name) in line.names.enumerated() where NSMaxRange(name.range) <= text.length {
            let style = index < styles.count ? styles[index] : .plain
            guard style != .plain else {
                continue
            }
            text.addAttributes([
                .font: AirSystemLineMetrics.nameFont(),
                .foregroundColor: AirSystemLineMetrics.ink(style),
            ], range: name.range)
        }
        return text
    }

    /// The line as it stands at `width`: whole when it takes at most `maximumLines` (0: any number), else with its
    /// names shortened as little as it takes, an ellipsis inside each name. The words are never cut at the end of the
    /// line: the words of an older row, whose names are not known apart, and a line whose names would have to go
    /// altogether take the lines they need, as every system line did before.
    static func fit(_ line: AirSystemLine,
                    styles: [AirSystemLineNameStyle],
                    width: CGFloat,
                    maximumLines: Int) -> (line: AirSystemLine, text: NSAttributedString) {
        let whole = attributed(line, styles: styles)
        guard maximumLines > 0, line.longestName > 1, lineCount(whole, width: width) > maximumLines else {
            return (line, whole)
        }
        var low = 1
        var high = line.longestName - 1
        var best: (line: AirSystemLine, text: NSAttributedString)?
        while low <= high {
            let limit = (low + high) / 2
            let shorter = line.shortened(toCharacters: limit)
            let text = attributed(shorter, styles: styles)
            if lineCount(text, width: width) <= maximumLines {
                best = (shorter, text)
                low = limit + 1
            }
            else {
                high = limit - 1
            }
        }
        if let best = best {
            return best
        }
        let shortest = line.shortened(toCharacters: 1)
        return (shortest, attributed(shortest, styles: styles))
    }

    /// How many lines `text` takes at `width`.
    static func lineCount(_ text: NSAttributedString, width: CGFloat) -> Int {
        let stack = Stack(text, width: width)
        var lines = 0
        let glyphs = stack.layoutManager.glyphRange(for: stack.container)
        stack.layoutManager.enumerateLineFragments(forGlyphRange: glyphs) { _, _, _, _, _ in
            lines += 1
        }
        return lines
    }

    /// The text system of one line at one width: what the view draws and what it is measured and hit by.
    final class Stack {
        let storage: NSTextStorage
        let layoutManager = NSLayoutManager()
        let container: NSTextContainer

        init(_ text: NSAttributedString, width: CGFloat) {
            storage = NSTextStorage(attributedString: text)
            container = NSTextContainer(size: CGSize(width: max(0, width), height: CGFloat.greatestFiniteMagnitude))
            container.lineFragmentPadding = 0
            container.maximumNumberOfLines = 0
            container.lineBreakMode = .byWordWrapping
            layoutManager.addTextContainer(container)
            storage.addLayoutManager(layoutManager)
            layoutManager.ensureLayout(for: container)
        }

        /// The height the words take.
        var height: CGFloat {
            return storage.length == 0 ? 0 : ceil(layoutManager.usedRect(for: container).height)
        }

        /// Where the characters of `range` stand: a rectangle on each line they are on.
        func rects(of range: NSRange) -> [CGRect] {
            guard NSMaxRange(range) <= storage.length, range.length > 0 else {
                return []
            }
            let glyphs = layoutManager.glyphRange(forCharacterRange: range, actualCharacterRange: nil)
            var rects: [CGRect] = []
            layoutManager.enumerateEnclosingRects(forGlyphRange: glyphs,
                                                  withinSelectedGlyphRange: NSRange(location: NSNotFound, length: 0),
                                                  in: container) { rect, _ in
                if rect.width > 0 {
                    rects.append(rect)
                }
            }
            return rects
        }
    }
}

/// The words of a system line, drawn by the text system that measures them, so a name is hit where it is drawn.
final class AirSystemLineView: UIView {
    /// The line as given, its names whole.
    private(set) var line = AirSystemLine.plain("")
    /// How each name of `line` is drawn.
    private(set) var styles: [AirSystemLineNameStyle] = []
    /// The line as it stands at the view's width.
    private(set) var shown = AirSystemLine.plain("")
    private var stack: AirSystemLineLayout.Stack?
    private var stackWidth: CGFloat = -1

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isOpaque = false
        contentMode = .redraw
        isAccessibilityElement = false
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func show(_ line: AirSystemLine, styles: [AirSystemLineNameStyle]) {
        self.line = line
        self.styles = styles
        stack = nil
        stackWidth = -1
        setNeedsLayout()
        setNeedsDisplay()
    }

    /// The height the line takes at `width`.
    func height(forWidth width: CGFloat) -> CGFloat {
        return makeStack(width: width).height
    }

    /// The rectangles of the name at `index` of the line, in the view's coordinates, at its width now.
    func rects(ofName index: Int) -> [CGRect] {
        let stack = currentStack()
        guard index < shown.names.count else {
            return []
        }
        return stack.rects(of: shown.names[index].range)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        _ = currentStack()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The inks follow the theme as they are drawn; the type is made again for another text size.
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            stack = nil
            stackWidth = -1
        }
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        let stack = currentStack()
        let glyphs = stack.layoutManager.glyphRange(for: stack.container)
        stack.layoutManager.drawBackground(forGlyphRange: glyphs, at: .zero)
        stack.layoutManager.drawGlyphs(forGlyphRange: glyphs, at: .zero)
    }

    private func currentStack() -> AirSystemLineLayout.Stack {
        if let stack = stack, stackWidth == bounds.width {
            return stack
        }
        let made = makeStack(width: bounds.width)
        stack = made
        stackWidth = bounds.width
        setNeedsDisplay()
        return made
    }

    private func makeStack(width: CGFloat) -> AirSystemLineLayout.Stack {
        let fitted = AirSystemLineLayout.fit(line, styles: styles, width: width, maximumLines: AirSystemLineMetrics.maximumLines())
        if width == bounds.width {
            shown = fitted.line
        }
        return AirSystemLineLayout.Stack(fitted.text, width: width)
    }
}

/// The row of a system line in a group's log.
final class AirSystemLineCell: UITableViewCell {
    static let reuseIdentifier = "AirSystemLineCell"

    let lineView = AirSystemLineView()
    /// What a tap on a name opens: the name, the view it is drawn in and where in it.
    private var onOpen: ((AirSystemLine.Name, UIView, CGRect) -> Void)?
    private var insets = AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)
    private let tap = UITapGestureRecognizer()
    private lazy var lineElement = UIAccessibilityElement(accessibilityContainer: self)
    private var nameElements: [AirSystemLineNameElement] = []

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear
        contentView.backgroundColor = .clear
        selectionStyle = .none
        contentView.addSubview(lineView)
        tap.addTarget(self, action: #selector(tapped(_:)))
        tap.delegate = self
        contentView.addGestureRecognizer(tap)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Shows `line` for you, whose key in the group is `selfKey`; `onOpen` opens the member a name names.
    func show(_ line: AirSystemLine,
              selfKey: String?,
              insets: UIEdgeInsets,
              onOpen: ((AirSystemLine.Name, UIView, CGRect) -> Void)?) {
        self.insets = insets
        self.onOpen = onOpen
        lineView.show(line, styles: line.names.map { AirSystemLineNameStyle.of($0, selfKey: selfKey) })
        nameElements = []
        setNeedsLayout()
    }

    /// The names a tap opens, by their index in the line.
    var openingNames: [Int] {
        guard onOpen != nil else {
            return []
        }
        return lineView.styles.indices.filter { lineView.styles[$0].opens }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let bounds = contentView.bounds
        lineView.frame = CGRect(x: insets.left,
                                y: insets.top,
                                width: max(0, bounds.width - insets.left - insets.right),
                                height: max(0, bounds.height - insets.top - insets.bottom))
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        // What the table's editing takes of the row's width is the content view's no longer.
        let chrome = bounds.width > 0 ? max(0, bounds.width - contentView.bounds.width) : 0
        let width = max(0, targetSize.width - chrome - insets.left - insets.right)
        return CGSize(width: targetSize.width, height: insets.top + lineView.height(forWidth: width) + insets.bottom)
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        onOpen = nil
        nameElements = []
    }

    // MARK: Taps

    /// The name a touch at `point` of the cell opens: the words of the name, a margin to each side and at least a touch
    /// target's width, over the whole height of the row.
    func openingName(at point: CGPoint) -> Int? {
        var best: (index: Int, distance: CGFloat)?
        for index in openingNames {
            for rect in lineView.rects(ofName: index) {
                let frame = touchRect(lineView.convert(rect, to: self))
                guard frame.contains(point) else {
                    continue
                }
                let distance = abs(frame.midX - point.x)
                if best == nil || distance < best!.distance {
                    best = (index, distance)
                }
            }
        }
        return best?.index
    }

    /// Opens the name at `index` as a tap on it does; false when it opens nothing.
    @discardableResult
    func open(nameAt index: Int) -> Bool {
        guard !isEditing, openingNames.contains(index), let onOpen = onOpen, index < lineView.line.names.count else {
            return false
        }
        let rects = lineView.rects(ofName: index)
        let rect = rects.dropFirst().reduce(rects.first ?? lineView.bounds) { $0.union($1) }
        onOpen(lineView.line.names[index], lineView, rect)
        return true
    }

    private func touchRect(_ rect: CGRect) -> CGRect {
        var touch = rect.insetBy(dx: -AirAuthorLabel.touchMargin, dy: 0)
        if touch.width < KQSize.targetIos {
            touch = touch.insetBy(dx: -(KQSize.targetIos - touch.width) / 2, dy: 0)
        }
        touch.origin.y = 0
        touch.size.height = bounds.height
        return touch
    }

    @objc private func tapped(_ recognizer: UITapGestureRecognizer) {
        if let index = openingName(at: recognizer.location(in: self)) {
            open(nameAt: index)
        }
    }

    /// Only a touch on a name that opens a member is the row's: anything else goes to the log as before.
    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard gestureRecognizer === tap else {
            return super.gestureRecognizerShouldBegin(gestureRecognizer)
        }
        return !isEditing && !UIAccessibilityIsVoiceOverRunning() && openingName(at: gestureRecognizer.location(in: self)) != nil
    }

    // MARK: Accessibility

    /// The line is one element; a name that opens a member is a button of its own after it.
    override var isAccessibilityElement: Bool {
        get {
            return openingNames.isEmpty
        }
        set {}
    }

    override var accessibilityLabel: String? {
        get {
            return lineView.line.spokenText
        }
        set {}
    }

    override var accessibilityTraits: UIAccessibilityTraits {
        get {
            return UIAccessibilityTraitStaticText
        }
        set {}
    }

    override var accessibilityElements: [Any]? {
        get {
            let opening = openingNames
            guard !opening.isEmpty else {
                return nil
            }
            lineElement.accessibilityLabel = lineView.line.spokenText
            lineElement.accessibilityTraits = UIAccessibilityTraitStaticText
            lineElement.accessibilityFrameInContainerSpace = bounds
            // Made once for the line shown, so VoiceOver keeps its place on a button while the row is laid out again.
            if nameElements.map({ $0.index }) != opening {
                let names = lineView.line.names
                nameElements = opening.map { index in
                    let element = AirSystemLineNameElement(accessibilityContainer: self)
                    element.index = index
                    element.accessibilityLabel = String(localized: "air_system_line_open_member_format", names[index].name)
                    element.accessibilityHint = String(localized: "air_group_member_hint")
                    element.accessibilityTraits = UIAccessibilityTraitButton
                    element.onActivate = { [weak self] in
                        self?.open(nameAt: index) ?? false
                    }
                    return element
                }
            }
            for element in nameElements {
                let rects = lineView.rects(ofName: element.index).map { touchRect(lineView.convert($0, to: self)) }
                element.accessibilityFrameInContainerSpace = rects.dropFirst().reduce(rects.first ?? bounds) { $0.union($1) }
            }
            return [lineElement] + nameElements
        }
        set {}
    }
}

/// VoiceOver's button for a name of a system line: a double tap opens the member.
final class AirSystemLineNameElement: UIAccessibilityElement {
    /// The name's index in the line.
    var index = 0
    var onActivate: (() -> Bool)?

    override func accessibilityActivate() -> Bool {
        return onActivate?() ?? false
    }
}
