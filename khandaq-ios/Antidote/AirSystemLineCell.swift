// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// KHANDAQ (owner, 30.11.2026, system rows): the row of a system line in a group's log (AirSystemLine): centred words on a
// service plate (owner, 01.12.2026, bubbles; AirServicePlate). A member it names is in that member's tone and a step
// bolder, as the name over their entries, and a tap on the name, or VoiceOver's button for it, opens that member as the
// name over their entries does (ChatGroupController.openMember). The owner found three such lines in a row an empty screen
// apart: the row is as tall as its plate with the room of a bubble above and below, and two lines in a row stand close.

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
    /// The words of the line, in the caption type.
    static func font() -> UIFont {
        return KQFont.font(.caption)
    }

    /// A name, a step bolder than the words around it, as the name over an entry.
    static func nameFont() -> UIFont {
        return KQFont.font(.caption, weight: 600)
    }

    /// The ink of the words on the plate.
    static let ink = KQColor.ink2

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

    /// The room of a line toward a bubble, a mark or the end of the log: half of what stands between two runs.
    static let entryGap: CGFloat = AirBubbleMetrics.gapBetweenRuns / 2
    /// The room of a line toward another system line.
    static let lineGap: CGFloat = AirBubbleMetrics.gapBetweenLines / 2

    /// The room above and below a line, by what stands next to it on the screen.
    static func insets(systemAbove: Bool, systemBelow: Bool) -> UIEdgeInsets {
        return UIEdgeInsets(top: systemAbove ? lineGap : entryGap, left: 0, bottom: systemBelow ? lineGap : entryGap, right: 0)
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

        /// The width of the longest line.
        var width: CGFloat {
            return storage.length == 0 ? 0 : min(container.size.width, ceil(layoutManager.usedRect(for: container).width))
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

/// The words of a system line on their plate, drawn by the text system that measures them, so a name is hit where it is
/// drawn.
final class AirSystemLineView: UIView {
    /// The line as given, its names whole.
    private(set) var line = AirSystemLine.plain("")
    /// How each name of `line` is drawn.
    private(set) var styles: [AirSystemLineNameStyle] = []
    /// The words as they stand on a plate at most `widest` wide.
    private var known: (widest: CGFloat, shown: AirSystemLine, stack: AirSystemLineLayout.Stack)?
    /// The widest the plate was last asked to be.
    private var widest: CGFloat = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.servicePlate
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
        known = nil
        setNeedsLayout()
        setNeedsDisplay()
    }

    /// The plate in a log whose widest bubble is `widest` wide: around the words, which wrap where they are longer.
    func plateSize(widest: CGFloat) -> CGSize {
        let stack = words(widest: widest).stack
        return AirServicePlate.size(words: CGSize(width: stack.container.size.width, height: stack.height))
    }

    /// The line as it stands on its plate, its names shortened where they must be.
    var shown: AirSystemLine {
        return words(widest: widest).shown
    }

    /// The rectangles of the name at `index` of the line, in the view's coordinates, at its width now.
    func rects(ofName index: Int) -> [CGRect] {
        let words = self.words(widest: widest)
        guard index < words.shown.names.count else {
            return []
        }
        return words.stack.rects(of: words.shown.names[index].range).map { $0.offsetBy(dx: origin.x, dy: origin.y) }
    }

    /// Where the words start on the plate.
    private var origin: CGPoint {
        return CGPoint(x: AirServicePlate.paddingX, y: AirServicePlate.paddingY)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        // A plain fill with a radius and nothing to clip: drawn in one pass.
        layer.cornerRadius = AirServicePlate.radius(height: bounds.height)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // The inks follow the theme as they are drawn; the type is made again for another text size.
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            known = nil
        }
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        let stack = words(widest: widest).stack
        let glyphs = stack.layoutManager.glyphRange(for: stack.container)
        stack.layoutManager.drawBackground(forGlyphRange: glyphs, at: origin)
        stack.layoutManager.drawGlyphs(forGlyphRange: glyphs, at: origin)
    }

    private func words(widest: CGFloat) -> (shown: AirSystemLine, stack: AirSystemLineLayout.Stack) {
        self.widest = widest
        if let known = known, known.widest == widest {
            return (known.shown, known.stack)
        }
        let room = AirServicePlate.widestWords(widest)
        let fitted = AirSystemLineLayout.fit(line, styles: styles, width: room, maximumLines: AirSystemLineMetrics.maximumLines())
        // The plate hugs the words: at the width of their longest line they break where they did.
        var stack = AirSystemLineLayout.Stack(fitted.text, width: room)
        if stack.width < room {
            stack = AirSystemLineLayout.Stack(fitted.text, width: stack.width)
        }
        known = (widest, fitted.line, stack)
        setNeedsDisplay()
        return (fitted.line, stack)
    }
}

/// The row of a system line in a group's log.
final class AirSystemLineCell: UITableViewCell {
    static let reuseIdentifier = "AirSystemLineCell"

    /// The button of a name in the line for VoiceOver, the name isolated in our words (UX-1, CNT-09).
    static func nameButtonLabel(_ name: String) -> String {
        return String(localized: "air_system_line_open_member_format", NameDisplay.isolate(name))
    }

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
        let size = lineView.plateSize(widest: AirServicePlate.widest(logWidth: contentView.bounds.width))
        lineView.frame = CGRect(x: ((contentView.bounds.width - size.width) / 2).rounded(.down), y: insets.top, width: size.width, height: size.height)
    }

    override func systemLayoutSizeFitting(_ targetSize: CGSize,
                                          withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
                                          verticalFittingPriority: UILayoutPriority) -> CGSize {
        // KHANDAQ (22.12.2026, found on the screen of a new group): in the width the content view gets in a row this wide,
        // as the row of a bubble is measured (logWidth(forRow:)). Measured in the width the content view had last, the
        // newest line of a group, in two lines, had the height of one, and the field cut its plate.
        let plate = lineView.plateSize(widest: AirServicePlate.widest(logWidth: logWidth(forRow: targetSize.width)))
        return CGSize(width: targetSize.width, height: insets.top + plate.height + insets.bottom)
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
                    element.accessibilityLabel = AirSystemLineCell.nameButtonLabel(names[index].name)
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
