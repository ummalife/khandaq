// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

// KHANDAQ (owner, 01.12.2026, #102): the bubbles of a conversation (design/DESIGN.md, "Bubbles: the conversation on
// every client") as plain values: whose a bubble is and what fills it, its place in a run and the corners that follow
// from it, the column it stands in, how wide it may be, and where its parts stand. Nothing here holds a view or asks
// the screen: the rules are tested on their own (AirBubbleTests), the cells draw what they say.

// MARK: - Whose it is

/// Whose a message is: ours stand at the end edge of the log, theirs at the start edge.
enum AirBubbleSide: Equatable {
    case own
    case other

    /// Whether a bubble of this side stands at the right edge of the screen.
    func standsAtRight(rightToLeft: Bool) -> Bool {
        return (self == .own) != rightToLeft
    }
}

/// What fills a bubble.
enum AirBubbleFill: Equatable {
    case own
    case other
    /// A message of another member of a group that mentions you.
    case mention
    /// A private message in the feed of a group, of either side.
    case privateMessage

    /// A private message has a fill of its own whatever it names: it is yours anyway. A mention of you marks a message
    /// of another member only.
    static func of(side: AirBubbleSide, isPrivate: Bool, mentionsYou: Bool) -> AirBubbleFill {
        if isPrivate {
            return .privateMessage
        }
        switch side {
            case .own:
                return .own
            case .other:
                return mentionsYou ? .mention : .other
        }
    }

    var ground: UIColor {
        switch self {
            case .own:
                return KQColor.bubbleOwn
            case .other:
                return KQColor.bubbleOther
            case .mention:
                return KQColor.selected
            case .privateMessage:
                return KQColor.privateSoft
        }
    }

    /// The ground while the bubble's menu is open, while it is chosen, and as it lights up.
    var selectedGround: UIColor {
        return self == .own ? KQColor.bubbleOwnSelected : KQColor.bubbleOtherSelected
    }

    var ink: UIColor {
        return self == .own ? KQColor.bubbleOwnInk : KQColor.bubbleOtherInk
    }

    var meta: UIColor {
        return self == .own ? KQColor.bubbleOwnMeta : KQColor.bubbleOtherMeta
    }

    var link: UIColor {
        return self == .own ? KQColor.bubbleOwnLink : KQColor.bubbleOtherLink
    }

    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7, the "names" vectors): the ink of a member's name over a run or
    /// over a quote: `tone` (the tone of their key, or that of "You"), the bubble's ink in a group while Colored names in
    /// groups is off, the bubble's meta colour for somebody nobody here knows (no tone).
    func nameColor(tone: UIColor?, inGroup: Bool) -> UIColor {
        switch TextFormat.nameInk(inGroup: inGroup, coloredNames: ChatWordsLook.coloredNamesInGroups, nobody: tone == nil) {
            case .meta:
                return meta
            case .ink:
                return ink
            case .tone:
                return tone ?? meta
        }
    }

    /// What is cut into the bubble: the quote, the file and call glyphs, Play.
    var plate: UIColor {
        switch self {
            case .own:
                return KQColor.bubbleOwnPlate
            case .other:
                return KQColor.bubbleOtherPlate
            case .mention, .privateMessage:
                return KQColor.bubbleOther
        }
    }

    /// The inks of the words in the bubble.
    var textInks: AirTextInks {
        return AirTextInks(ink: ink, quiet: meta, link: link, plate: plate)
    }
}

/// KHANDAQ (inbox #185): what the words of a message are drawn in: their ink, the quieter one of a quote line and of
/// "Emoji hidden", the ink of a link, and the plate under code.
struct AirTextInks {
    let ink: UIColor
    let quiet: UIColor
    let link: UIColor
    let plate: UIColor

    /// The words of a message out of its bubble, on a page or a sheet, as Android's reader of a long text has them.
    static let page = AirTextInks(ink: KQColor.ink, quiet: KQColor.ink2, link: KQColor.accent,
                                  plate: KQColor.bubbleOtherPlate)
}

// MARK: - Runs and shape

/// Where a bubble stands in its run: whether a bubble of the same run stands right above it and right below it.
struct AirBubbleRunPlace: Equatable {
    var joinsAbove: Bool
    var joinsBelow: Bool

    /// A run of one.
    static let alone = AirBubbleRunPlace(joinsAbove: false, joinsBelow: false)
}

/// The four corners of a bubble on the screen.
struct AirBubbleCorners: Hashable {
    var topLeft: CGFloat
    var topRight: CGFloat
    var bottomLeft: CGFloat
    var bottomRight: CGFloat

    init(topLeft: CGFloat, topRight: CGFloat, bottomLeft: CGFloat, bottomRight: CGFloat) {
        self.topLeft = topLeft
        self.topRight = topRight
        self.bottomLeft = bottomLeft
        self.bottomRight = bottomRight
    }

    init(all radius: CGFloat) {
        self.init(topLeft: radius, topRight: radius, bottomLeft: radius, bottomRight: radius)
    }

    /// The corners of a bubble: round at `KQRadius.bubble`, at most half its height. On its author's side the
    /// corners that face a neighbour of the run take `KQRadius.tail`, and so does the bottom one of the last bubble
    /// of a run and of a bubble alone, so a run ends pointing at its author (redesign v2, design/DESIGN.md Bubbles;
    /// no tail is drawn). A service line and a large emoji have no shape of their own here.
    static func of(side: AirBubbleSide, place: AirBubbleRunPlace, rightToLeft: Bool, height: CGFloat) -> AirBubbleCorners {
        let round = min(KQRadius.bubble, max(0, height) / 2)
        let tail = min(KQRadius.tail, round)
        let top = place.joinsAbove ? tail : round
        let bottom = tail
        if side.standsAtRight(rightToLeft: rightToLeft) {
            return AirBubbleCorners(topLeft: round, topRight: top, bottomLeft: round, bottomRight: bottom)
        }
        return AirBubbleCorners(topLeft: top, topRight: round, bottomLeft: bottom, bottomRight: round)
    }

    /// The largest of the four: how far the ends of a stretched bubble reach in.
    var largest: CGFloat {
        return max(max(topLeft, topRight), max(bottomLeft, bottomRight))
    }

    /// The shape in `rect`.
    func path(in rect: CGRect) -> UIBezierPath {
        let path = UIBezierPath()
        path.move(to: CGPoint(x: rect.minX + topLeft, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - topRight, y: rect.minY))
        path.addArc(withCenter: CGPoint(x: rect.maxX - topRight, y: rect.minY + topRight), radius: topRight,
                    startAngle: -.pi / 2, endAngle: 0, clockwise: true)
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY - bottomRight))
        path.addArc(withCenter: CGPoint(x: rect.maxX - bottomRight, y: rect.maxY - bottomRight), radius: bottomRight,
                    startAngle: 0, endAngle: .pi / 2, clockwise: true)
        path.addLine(to: CGPoint(x: rect.minX + bottomLeft, y: rect.maxY))
        path.addArc(withCenter: CGPoint(x: rect.minX + bottomLeft, y: rect.maxY - bottomLeft), radius: bottomLeft,
                    startAngle: .pi / 2, endAngle: .pi, clockwise: true)
        path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + topLeft))
        path.addArc(withCenter: CGPoint(x: rect.minX + topLeft, y: rect.minY + topLeft), radius: topLeft,
                    startAngle: .pi, endAngle: 1.5 * .pi, clockwise: true)
        path.close()
        return path
    }
}

// MARK: - Room

/// KHANDAQ (17.12.2026): a jump of the log to one of its rows (Show in chat, a search hit, a message to go to).
enum AirLogJump {
    /// How many times a jump puts its row in place at most: each time the rows it passed are measured and the next
    /// place is nearer; a group's rows, a name and a tile over the words, are far taller than the estimate.
    static let passes = 3

    /// Brings the row at `indexPath` to the middle of `tableView`. A row within a screen of what is shown is scrolled
    /// to, animated; one farther off is put there at once, and again while it is out of sight: a scroll goes by the
    /// estimated heights of the rows it has not laid out, and far off it lands short (release 1.4.42, a group taken
    /// back to its fifth message of sixty). A row the log no longer has is left.
    static func bring(_ tableView: UITableView, to indexPath: IndexPath, animated: Bool) {
        guard holds(tableView, indexPath) else {
            return
        }
        let shown = tableView.indexPathsForVisibleRows ?? []
        let near = shown.contains { abs($0.row - indexPath.row) <= max(shown.count, 1) }
        if animated && near {
            tableView.scrollToRow(at: indexPath, at: .middle, animated: true)
            return
        }
        place(tableView, on: indexPath)
    }

    /// Puts the row at `indexPath` in the middle of `tableView` again when it is out of sight after a jump: the rows
    /// the jump passed are measured now. A row the log no longer has, or one in sight, is left as it is.
    static func settle(_ tableView: UITableView, on indexPath: IndexPath) {
        guard holds(tableView, indexPath), !inSight(tableView, indexPath) else {
            return
        }
        place(tableView, on: indexPath)
    }

    private static func place(_ tableView: UITableView, on indexPath: IndexPath) {
        for _ in 0..<passes {
            tableView.scrollToRow(at: indexPath, at: .middle, animated: false)
            tableView.layoutIfNeeded()
            if inSight(tableView, indexPath) {
                return
            }
        }
    }

    private static func holds(_ tableView: UITableView, _ indexPath: IndexPath) -> Bool {
        return indexPath.section < tableView.numberOfSections
            && indexPath.row < tableView.numberOfRows(inSection: indexPath.section)
    }

    private static func inSight(_ tableView: UITableView, _ indexPath: IndexPath) -> Bool {
        return (tableView.indexPathsForVisibleRows ?? []).contains(indexPath)
    }
}

/// KHANDAQ (task 48): the heights a log guesses for its rows before it lays them out. A row shown keeps the height it
/// stood at, by the id of its message, so a log read again does not guess it anew and stands still as it is scrolled
/// back; another is guessed by the length of its words, which are never laid out for it: the characters a line of its
/// bubble takes, its line breaks and the paddings. With one guess for every row, the table laid out and drew fifteen
/// rows of long texts and more as a chat opened, each as tall as its words, though one or two filled the screen; and
/// a jump far up, to a quote or to the first unread message, landed short of its row.
final class AirRowHeights {
    /// The rows from the newest that are guessed by their words: the table asks the guess of every row of the log as
    /// it reads it, and a log loaded far back holds thousands of them. A row past these is not read: it takes the guess
    /// of a line of text.
    static let guessedRows = 1_000
    /// The heights kept at most: past it they all go, and are kept again as the rows are guessed and shown.
    static let keptAtMost = AirKeptRowHeights.keptAtMost
    /// The share of the characters that fit a line that a line of words is guessed to hold: a word that does not fit
    /// goes on the next line, and leaves the end of its own empty.
    static let filledShare: CGFloat = 0.9

    /// What the heights kept were taken at: the width of the log, the text size of the system and the text settings.
    private struct Frame: Equatable {
        let width: CGFloat
        let category: UIContentSizeCategory
        let text: AppearanceText
        let bold: Bool
    }

    /// Whether the bubbles of others leave room for the tiles of their authors (a group).
    private let tiles: Bool
    private var frame: Frame?
    /// KHANDAQ (task 48): by the ids of their messages, above zero only (AirKeptRowHeights).
    private var heights = AirKeptRowHeights()
    /// At `frame`: how wide the words of a bubble of ours and of one of another may be, the height of their line and
    /// the width of a character of them.
    private var ownWidth: CGFloat = 0
    private var otherWidth: CGFloat = 0
    private var line: CGFloat = 0
    private var character: CGFloat = 0

    init(tiles: Bool) {
        self.tiles = tiles
    }

    /// The height to guess for the row `row` of `tableView`, which shows `message`; asked for a row of `guessedRows`
    /// only.
    func height(ofRow row: Int, in tableView: UITableView, message messageOfRow: () -> OCTMessageAbstract?) -> CGFloat {
        guard row >= 0, row < AirRowHeights.guessedRows else {
            return AirBubbleMetrics.estimatedRowHeight
        }
        return autoreleasepool {
            self.take(tableView)
            guard let message = messageOfRow(), !message.isInvalidated, let id = message.uniqueIdentifier else {
                return AirBubbleMetrics.estimatedRowHeight
            }
            if let known = self.heights.height(of: id) {
                return known
            }
            let guess = self.guess(message)
            self.heights.keep(guess, of: id)
            return guess
        }
    }

    /// The row of the message `id` stands `height` tall in `tableView`: as it is shown, or as it goes off the screen.
    /// A row that stands no height keeps none (AirKeptRowHeights).
    func note(_ height: CGFloat, of id: String?, in tableView: UITableView) {
        guard let id = id else {
            return
        }
        take(tableView)
        heights.keep(height, of: id)
    }

    /// How many lines `words` take at `perLine` characters a line, each of its paragraphs one at least.
    static func lines(of words: String, perLine: Int) -> Int {
        let perLine = max(perLine, 1)
        var lines = 0
        var paragraph = 0
        for unit in words.utf16 {
            if unit == 0x0A {
                lines += max(1, (paragraph + perLine - 1) / perLine)
                paragraph = 0
            }
            else {
                paragraph += 1
            }
        }
        return lines + max(1, (paragraph + perLine - 1) / perLine)
    }

    /// The guess for a row of `lines` lines `line` tall: the guess of a line of text, and a line more for each other.
    static func height(lines: Int, line: CGFloat) -> CGFloat {
        return AirBubbleMetrics.estimatedRowHeight + CGFloat(max(lines, 1) - 1) * line
    }

    private func guess(_ message: OCTMessageAbstract) -> CGFloat {
        guard let words = message.messageText?.text, !words.isEmpty, character > 0 else {
            return AirBubbleMetrics.estimatedRowHeight
        }
        let width = message.isOutgoing() ? ownWidth : otherWidth
        let perLine = Int((width / character * AirRowHeights.filledShare).rounded(.down))
        guard perLine > 0 else {
            return AirBubbleMetrics.estimatedRowHeight
        }
        return AirRowHeights.height(lines: AirRowHeights.lines(of: words, perLine: perLine), line: line)
    }

    /// The heights kept go once the log is of another width, or its text of another size or type.
    private func take(_ tableView: UITableView) {
        let shown = tableView.bounds.width
        // Before the log has its width: the window's, or the screen's before it is in a window.
        let width = shown > 0 ? shown : (tableView.window?.bounds.width ?? UIScreen.main.bounds.width)
        let now = Frame(width: width, category: UIApplication.shared.preferredContentSizeCategory,
                        text: ThemeAppearance.text, bold: KQTypeScale.boldText())
        guard now != frame else {
            return
        }
        frame = now
        heights.removeAll()
        let font = KQTypeScale.messageFont(now.text, traits: tableView.traitCollection)
        line = font.lineHeight * (now.text.spacing == .normal ? 1 : KQTypeScale.lineMultiple(now.text.spacing))
        character = AirRowHeights.characterWidth(of: font)
        let tablet = UIDevice.current.userInterfaceIdiom == .pad
        let wordsWidth = { (side: AirBubbleSide) -> CGFloat in
            let row = AirBubbleRow(logWidth: width, side: side, hasTile: self.tiles, rightToLeft: false, tablet: tablet,
                                   category: now.category)
            return max(0, row.widest - 2 * AirBubbleMetrics.paddingX)
        }
        ownWidth = wordsWidth(.own)
        otherWidth = wordsWidth(.other)
    }

    /// The width of a character of `font` on average, over a line of words and the spaces between them; measured once
    /// for a frame.
    private static func characterWidth(of font: UIFont) -> CGFloat {
        let sample = "The quick brown fox jumps over the lazy dog, and the dog sleeps on in the sun. " as NSString
        return sample.size(withAttributes: [.font: font]).width / CGFloat(sample.length)
    }
}

/// The paddings and the gaps of the bubbles.
enum AirBubbleMetrics {
    /// From the sides of a bubble to what it holds.
    static let paddingX: CGFloat = KQSpace.x12
    /// From the top and the bottom of a bubble to what it holds (redesign v2: `spacing.bubble-block`, it was 8).
    static let paddingY: CGFloat = KQSpacing.bubbleBlock
    /// Between two bubbles of one run (redesign v2: `spacing.related`, it was 2).
    static let gapInRun: CGFloat = KQSpacing.related
    /// Between two runs, and around a day, the unread mark and a service line (redesign v2: `spacing.between`, it
    /// was 8).
    static let gapBetweenRuns: CGFloat = KQSpacing.between
    /// From a bubble to its reactions.
    static let reactionsGap: CGFloat = KQSpace.x4
    /// Under the name. KHANDAQ (redesign v2, C06, the kit's `.km-author`; Android since W1, 43bb62e49): 4, it was 2.
    static let nameGap: CGFloat = KQSpace.x4
    /// Under a quote, a note and a forwarded line.
    static let partGap: CGFloat = KQSpace.x4
    /// Between the end of a text, or the side of a file or a call, and the meta.
    static let metaGap: CGFloat = KQSpace.x8
    /// From a large emoji to the plate of its meta, and from a file or a call to the meta on a line of its own.
    static let emojiMetaGap: CGFloat = KQSpace.x2
    static let metaLineGap: CGFloat = KQSpace.x2
    /// From the bottom and the end edge of a picture to the plate of its meta, and from its top and start edge to the
    /// length of a video.
    static let mediaInset: CGFloat = KQSpace.x6
    /// KHANDAQ (redesign v2, docs/MEDIA-BOX.md version 2 section 4, as Android's AirBubbleLayout.PICTURE_INSET_DP): how far
    /// a picture or a map stands in from the sides of its bubble, from its top where nothing stands over it and from its
    /// bottom where nothing stands under it; the bubble's fill shows around it. It filled the bubble from edge to edge.
    static let pictureInset: CGFloat = KQSpace.x4
    /// The corners of a picture in its bubble: the bubble's less the inset, so its round follows the bubble's.
    static let pictureRadius: CGFloat = KQRadius.bubble - pictureInset
    /// From the sides of a bubble with a picture to what stands under it, a caption or a file's transfer: 6 in from the
    /// picture's edges (MEDIA-BOX.md section 4). What stands over it keeps the padding.
    static let sideUnderPicture: CGFloat = KQSpace.x10
    /// Between two service lines one after another (redesign v2: `spacing.related`, it was 2).
    static let gapBetweenLines: CGFloat = KQSpacing.related
    /// The share of the column a bubble takes at most (redesign v2: `ratio.bubble-width`, it was 0.8).
    static let widestShare: CGFloat = KQRatio.bubbleWidth
    /// The height the log guesses for a row it has not laid out yet: a one-line text at the default size, its line
    /// (about 20), the padding above and below it and half the gap between runs on each side (20 + 2 x 9 + 2 x 5; the
    /// old shell's 44 was 20 + 2 x 8 + 2 x 4). Far from the rows' heights, a jump to the newest message by its offset
    /// lands where the rows laid out on the way push it, short of that message.
    static let estimatedRowHeight: CGFloat = 20 + 2 * paddingY + gapBetweenRuns

    /// From a bubble to the edge of its column: on a phone `spacing.chat` (redesign v2, main 17.12.2026: the kit's 12,
    /// it was 8), on a tablet 16.
    static func margin(tablet: Bool) -> CGFloat {
        return tablet ? KQSpace.x16 : KQSpacing.chat
    }

    /// The room a row keeps above and below its bubble: half of the gap to the next one.
    static func rowInsets(_ place: AirBubbleRunPlace) -> (top: CGFloat, bottom: CGFloat) {
        return (top: (place.joinsAbove ? gapInRun : gapBetweenRuns) / 2,
                bottom: (place.joinsBelow ? gapInRun : gapBetweenRuns) / 2)
    }

    /// `KQSize.bubbleMeasure` in proportion with the message size.
    static func measure(_ category: UIContentSizeCategory) -> CGFloat {
        let traits = UITraitCollection(preferredContentSizeCategory: category)
        return UIFontMetrics(forTextStyle: .body).scaledValue(for: KQSize.bubbleMeasure, compatibleWith: traits)
    }

    /// The widest bubble of a column `column` wide: `widestShare` of the column between its margins (the kit's
    /// `.log .bubble { max-width: 94% }` inside the log's padding, as Android's AirBubbleWidth), rounded down, at most
    /// the measure; the whole column between its margins at the accessibility text sizes. The share is taken in
    /// thousandths, as Android's integer one, so a product that is whole is not floored a point short.
    static func widestBubble(column: CGFloat, margin: CGFloat, category: UIContentSizeCategory) -> CGFloat {
        let between = max(0, column - 2 * margin)
        if category.isAccessibilityCategory {
            return between
        }
        let perMille = (widestShare * 1000).rounded()
        return min((between * perMille / 1000).rounded(.down), measure(category).rounded(.down))
    }

    /// The column of a log `width` wide: the whole of it, at any width (inbox #138, owner 04.12.2026), so on an
    /// iPad and a phone on its side ours stand at its end edge and theirs at its start edge, as in Telegram. It
    /// stopped at `KQSize.textMeasure` in the middle of the log, and both sides stood in the middle there.
    static func column(logWidth width: CGFloat) -> (x: CGFloat, width: CGFloat) {
        return (x: 0, width: max(0, width))
    }
}

/// Where the bubble of one row stands across the log.
struct AirBubbleRow: Equatable {
    let side: AirBubbleSide
    let rightToLeft: Bool
    /// The column on the screen.
    let columnX: CGFloat
    let columnWidth: CGFloat
    let margin: CGFloat
    /// The tile of the author and the gap after it, in a group; 0 without one.
    let tileColumn: CGFloat
    /// The widest bubble the row takes.
    let widest: CGFloat

    init(logWidth: CGFloat, side: AirBubbleSide, hasTile: Bool, rightToLeft: Bool, tablet: Bool, category: UIContentSizeCategory) {
        let column = AirBubbleMetrics.column(logWidth: logWidth)
        self.side = side
        self.rightToLeft = rightToLeft
        columnX = column.x
        columnWidth = column.width
        margin = AirBubbleMetrics.margin(tablet: tablet)
        // At the accessibility text sizes the bubble takes the whole column, and the name in it says whose it is.
        tileColumn = hasTile && side == .other && !category.isAccessibilityCategory ? KQSize.tileSender + KQSpace.x8 : 0
        let widestBubble = AirBubbleMetrics.widestBubble(column: column.width, margin: margin, category: category)
        widest = min(widestBubble, max(0, column.width - 2 * margin - tileColumn))
    }

    /// The left edge of something `width` wide that stands on the row's side, after the tile's column.
    func x(width: CGFloat) -> CGFloat {
        if side.standsAtRight(rightToLeft: rightToLeft) {
            return columnX + columnWidth - margin - (rightToLeft ? tileColumn : 0) - width
        }
        return columnX + margin + (rightToLeft ? 0 : tileColumn)
    }

    /// The left edge of the author's tile.
    var tileX: CGFloat {
        return rightToLeft ? columnX + columnWidth - margin - KQSize.tileSender : columnX + margin
    }
}

// MARK: - Inside a bubble

/// What a file, a voice note or a call takes of its bubble.
struct AirBubbleBodySize: Equatable {
    var size: CGSize
    /// How wide its lowest line is: the meta stands beside it.
    var lastLine: CGFloat
    /// A line of the body the meta ends where it has the room, nil for none (redesign v2, as Android's
    /// AirEntryMetaLayout.setMetaAnchor): a file's head, whose time stands at the end of the line of its name.
    var metaLine: AirBubbleMetaLine? = nil
}

/// A line inside a body that its meta may end, as the meta ends the last line of a text.
struct AirBubbleMetaLine: Equatable {
    /// From the body's start edge to the end of the line's words.
    var end: CGFloat
    /// From the top of the body to the line's baseline: the meta's baseline stands on it.
    var baseline: CGFloat
}

/// The size of each part of a bubble, nil for a part it does not have. The text's holds the meta: the room for it ends
/// the text (BubbleView.showTrailingMeta).
struct AirBubbleParts: Equatable {
    var name: CGSize?
    var note: CGSize?
    var forwarded: CGSize?
    var quote: CGSize?
    /// A map, a photo, a video or an album, 4 in from the bubble's edges (AirBubbleMetrics.pictureInset).
    var picture: CGSize?
    /// A file, a voice note or a call; under a picture its transfer.
    var body: AirBubbleBodySize?
    var text: CGSize?
    /// The meta where no text holds it: beside a body, or over a picture with nothing under it.
    var meta: CGSize?
    /// From the top of the meta to its baseline, for the line of a body it ends (AirBubbleBodySize.metaLine).
    var metaBaseline: CGFloat?
    /// KHANDAQ (redesign v2, C03): the meta's chips take more than one line (AirEntryMeta.spansLines): it never
    /// shares a line with the words of a body, and takes a line of its own under it.
    var metaWraps = false
}

/// Where the parts of a bubble stand in it, and its size.
struct AirBubbleLayout: Equatable {
    var size = CGSize.zero
    var name: CGRect?
    var note: CGRect?
    var forwarded: CGRect?
    var quote: CGRect?
    var picture: CGRect?
    /// The strip of a picture narrower than its room, from inset to inset.
    var pictureGround: CGRect?
    var body: CGRect?
    var text: CGRect?
    /// The meta that does not end a text: the plate under a large emoji or over a picture, the words beside a body.
    var meta: CGRect?

    /// How wide the parts inside a bubble at most `widest` wide may be, under a picture `picture` wide (its caption, its
    /// transfer; MEDIA-BOX.md section 4: the box less 12).
    static func inner(widest: CGFloat, picture: CGFloat?) -> CGFloat {
        guard let picture = picture else {
            return max(0, widest - 2 * AirBubbleMetrics.paddingX)
        }
        return max(0, bubbleWidth(widest: widest, picture: picture) - 2 * AirBubbleMetrics.sideUnderPicture)
    }

    /// How wide what stands over a picture `picture` wide may be (a name, a forwarded line, a quote): between the
    /// bubble's paddings.
    static func innerOver(widest: CGFloat, picture: CGFloat?) -> CGFloat {
        let bubble = picture.map { bubbleWidth(widest: widest, picture: $0) } ?? widest
        return max(0, bubble - 2 * AirBubbleMetrics.paddingX)
    }

    /// The room a picture has in a bubble at most `widest` wide: between its insets.
    static func pictureRoom(_ widest: CGFloat) -> CGFloat {
        return max(0, widest - 2 * AirBubbleMetrics.pictureInset)
    }

    /// The bubble of a picture `picture` wide: the picture and its inset at each side, at least the narrowest bubble.
    static func bubbleWidth(widest: CGFloat, picture: CGFloat) -> CGFloat {
        return min(max(picture + 2 * AirBubbleMetrics.pictureInset, KQSize.bubbleMin), widest)
    }

    /// The parts from the top: the name, the note, the forwarded line, the quote, the picture, the body, the text with its
    /// meta. The bubble is as wide as they need; the quote and the text take its whole width between the paddings, so a
    /// paragraph at the far side and the meta stand at its edge.
    init(parts: AirBubbleParts, widest: CGFloat, rightToLeft: Bool) {
        let paddingX = AirBubbleMetrics.paddingX
        let paddingY = AirBubbleMetrics.paddingY
        let mediaInset = AirBubbleMetrics.mediaInset
        let pictureInset = AirBubbleMetrics.pictureInset
        // What stands under a picture stands 10 in from the bubble's sides, anything else between the paddings.
        let side = parts.picture == nil ? paddingX : AirBubbleMetrics.sideUnderPicture
        // The meta without a text to end: over a picture alone, beside the lowest line of a body, or on its own line.
        let free = parts.text == nil ? parts.meta : nil
        let overPicture = free != nil && parts.picture != nil && parts.body == nil
        var words = [parts.name, parts.note, parts.forwarded, parts.quote, parts.body?.size, parts.text].compactMap { $0?.width }.max() ?? 0
        let width: CGFloat
        if let picture = parts.picture {
            let plate = overPicture ? (free?.width ?? 0) + 2 * mediaInset : 0
            width = AirBubbleLayout.bubbleWidth(widest: widest, picture: max(picture.width, plate))
        }
        else {
            if let meta = free {
                let room = widest - 2 * paddingX
                // On the line the body names when the widest bubble has the room for it, the bubble growing for it.
                if !parts.metaWraps,
                   let onLine = (parts.body?.metaLine).map({ $0.end + AirBubbleMetrics.metaGap + ceil(meta.width) }),
                   onLine <= room {
                    words = max(words, onLine)
                }
                else {
                    let lastLine = parts.metaWraps ? nil : parts.body?.lastLine
                    let beside = lastLine.map { $0 + AirBubbleMetrics.metaGap + ceil(meta.width) }
                    words = max(words, beside.map { $0 <= room ? $0 : ceil(meta.width) } ?? ceil(meta.width))
                }
            }
            width = min(ceil(words) + 2 * paddingX, widest)
        }
        // The room under a picture, or in a bubble without one.
        let inner = max(0, width - 2 * side)

        func frame(_ size: CGSize, fills: Bool, y: CGFloat, side: CGFloat = paddingX) -> CGRect {
            let room = max(0, width - 2 * side)
            let partWidth = fills ? room : min(ceil(size.width), room)
            return CGRect(x: rightToLeft ? width - side - partWidth : side, y: y, width: partWidth, height: ceil(size.height))
        }

        var y = paddingY
        var gap: CGFloat = 0
        if let size = parts.name {
            let rect = frame(size, fills: false, y: y)
            name = rect
            y = rect.maxY
            gap = AirBubbleMetrics.nameGap
        }
        if let size = parts.note {
            let rect = frame(size, fills: false, y: y + gap)
            note = rect
            y = rect.maxY
            gap = AirBubbleMetrics.partGap
        }
        if let size = parts.forwarded {
            let rect = frame(size, fills: false, y: y + gap)
            forwarded = rect
            y = rect.maxY
            gap = AirBubbleMetrics.partGap
        }
        if let size = parts.quote {
            let rect = frame(size, fills: true, y: y + gap)
            quote = rect
            y = rect.maxY
            gap = AirBubbleMetrics.partGap
        }
        if let size = parts.picture {
            // The inset in from the top of the bubble unless something stands above it, which keeps its padding.
            let above = y > paddingY
            let room = max(0, width - 2 * pictureInset)
            let pictureWidth = min(size.width, room)
            let rect = CGRect(x: ((width - pictureWidth) / 2).rounded(.down),
                              y: above ? y + AirBubbleMetrics.partGap : pictureInset,
                              width: pictureWidth, height: ceil(size.height))
            picture = rect
            if pictureWidth < room {
                pictureGround = CGRect(x: pictureInset, y: rect.minY, width: room, height: rect.height)
            }
            y = rect.maxY
            gap = paddingY
        }
        if let size = parts.body?.size {
            let rect = frame(size, fills: false, y: y + gap, side: side)
            body = rect
            y = rect.maxY
            gap = AirBubbleMetrics.partGap
        }
        if let size = parts.text {
            let rect = frame(size, fills: true, y: y + gap, side: side)
            text = rect
            y = rect.maxY
        }
        if let size = free {
            let metaWidth = ceil(size.width)
            if overPicture, let picture = picture {
                // Over the picture where it has room for the plate, else over the strip the picture stands on.
                let room = metaWidth + 2 * mediaInset <= picture.width ? picture : (pictureGround ?? picture)
                let x = rightToLeft ? room.minX + mediaInset : room.maxX - mediaInset - metaWidth
                meta = CGRect(x: max(0, x), y: room.maxY - mediaInset - size.height, width: metaWidth, height: size.height)
            }
            else {
                let x = rightToLeft ? side : max(side, width - side - metaWidth)
                if !parts.metaWraps, let body = body, let line = parts.body?.metaLine,
                   line.end + AirBubbleMetrics.metaGap + metaWidth <= inner {
                    // At the end of the line the body names, its baseline on the line's, never above the body.
                    let top = max(body.minY, body.minY + line.baseline - (parts.metaBaseline ?? size.height))
                    meta = CGRect(x: x, y: top, width: metaWidth, height: size.height)
                    y = max(body.maxY, top + size.height)
                }
                else if !parts.metaWraps, let body = body, let lastLine = parts.body?.lastLine,
                        lastLine + AirBubbleMetrics.metaGap + metaWidth <= inner {
                    // Level with the bottom of the body; a body shorter than the meta is the one that moves.
                    let lower = max(0, size.height - body.height)
                    self.body = body.offsetBy(dx: 0, dy: lower)
                    meta = CGRect(x: x, y: body.maxY + lower - size.height, width: metaWidth, height: size.height)
                    y = body.maxY + lower
                }
                else {
                    let top = y == paddingY ? y : y + (body == nil ? gap : AirBubbleMetrics.metaLineGap)
                    meta = CGRect(x: x, y: top, width: metaWidth, height: size.height)
                    y = top + size.height
                }
            }
        }
        let endsWithPicture = picture != nil && body == nil && text == nil && (free == nil || overPicture)
        self.size = CGSize(width: width, height: endsWithPicture ? y + pictureInset : y + paddingY)
    }

    /// A large emoji on no bubble: the name over it in a group, the plate of its meta under it, ending where the emoji
    /// ends. It stands at its author's side of the room they take (`atRight`).
    init(emoji: CGSize, name nameSize: CGSize?, meta metaSize: CGSize?, atRight: Bool, rightToLeft: Bool) {
        let width = ceil(max(emoji.width, max(nameSize?.width ?? 0, metaSize?.width ?? 0)))
        func x(_ part: CGFloat) -> CGFloat {
            return atRight ? width - part : 0
        }
        var y: CGFloat = 0
        if let size = nameSize {
            let rect = CGRect(x: x(ceil(size.width)), y: 0, width: ceil(size.width), height: ceil(size.height))
            name = rect
            y = rect.maxY + AirBubbleMetrics.nameGap
        }
        let emojiRect = CGRect(x: x(ceil(emoji.width)), y: y, width: ceil(emoji.width), height: ceil(emoji.height))
        text = emojiRect
        y = emojiRect.maxY
        if let size = metaSize {
            // At the emoji's end edge, kept inside where the plate is the wider of the two.
            let end = rightToLeft ? emojiRect.minX : emojiRect.maxX - size.width
            let rect = CGRect(x: min(max(0, end), width - size.width), y: y + AirBubbleMetrics.emojiMetaGap,
                              width: size.width, height: size.height)
            meta = rect
            y = rect.maxY
        }
        size = CGSize(width: width, height: y)
    }

    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle on no bubble: the name, the forwarded line and the
    /// quote above it at its author's side, no wider than it; the circle; the plate of its meta at the circle's lower end
    /// corner. As wide as the circle.
    init(bare picture: CGSize, name nameSize: CGSize?, forwarded forwardedSize: CGSize?, quote quoteSize: CGSize?,
         meta metaSize: CGSize?, atRight: Bool, rightToLeft: Bool) {
        let width = ceil(picture.width)
        var y: CGFloat = 0
        func above(_ size: CGSize?) -> CGRect? {
            guard let size = size else {
                return nil
            }
            let partWidth = min(ceil(size.width), width)
            let rect = CGRect(x: atRight ? width - partWidth : 0, y: y, width: partWidth, height: ceil(size.height))
            y = rect.maxY + AirBubbleMetrics.partGap
            return rect
        }
        name = above(nameSize)
        forwarded = above(forwardedSize)
        quote = above(quoteSize)
        let circle = CGRect(x: 0, y: y, width: width, height: ceil(picture.height))
        self.picture = circle
        if let size = metaSize {
            let x = rightToLeft ? circle.minX : circle.maxX - size.width
            meta = CGRect(x: max(0, x), y: circle.maxY - size.height, width: size.width, height: size.height)
        }
        size = CGSize(width: width, height: circle.maxY)
    }

    init() {}
}

/// The measure of a text as the text system lays it out.
struct AirBubbleTextSize: Equatable {
    /// The longest line, without the space it ends with.
    var width: CGFloat
    var height: CGFloat
    var lines: Int

    static let zero = AirBubbleTextSize(width: 0, height: 0, lines: 0)
}

/// Measures a text by the text system that draws it (TextKit 1, as BubbleTextView): the width of its longest line at
/// the widest a bubble allows, so the bubble can hug it, and its height, which stays the same at that width.
final class AirBubbleTextMeter {
    private let storage = NSTextStorage()
    private let layoutManager = NSLayoutManager()
    private let container = NSTextContainer(size: .zero)

    /// One for the main thread; made once, as a layout manager costs more than a layout.
    static let shared = AirBubbleTextMeter()

    init() {
        container.lineFragmentPadding = 0
        layoutManager.addTextContainer(container)
        storage.addLayoutManager(layoutManager)
    }

    func measure(_ text: NSAttributedString, width: CGFloat) -> AirBubbleTextSize {
        guard text.length > 0, width > 0 else {
            return .zero
        }
        container.size = CGSize(width: width, height: CGFloat.greatestFiniteMagnitude)
        storage.setAttributedString(text)
        layoutManager.ensureLayout(for: container)
        let string = text.string as NSString
        let glyphs = layoutManager.glyphRange(for: container)
        var longest: CGFloat = 0
        var bottom: CGFloat = 0
        var lines = 0
        layoutManager.enumerateLineFragments(forGlyphRange: glyphs) { rect, used, _, range, _ in
            lines += 1
            bottom = max(bottom, rect.maxY)
            longest = max(longest, self.width(ofLine: range, used: used, string: string))
        }
        if layoutManager.extraLineFragmentTextContainer === container {
            lines += 1
            bottom = max(bottom, layoutManager.extraLineFragmentRect.maxY)
        }
        // Emptied, so the text of the last message measured is not kept.
        storage.setAttributedString(NSAttributedString())
        return AirBubbleTextSize(width: min(ceil(longest), ceil(width)), height: ceil(bottom), lines: lines)
    }

    /// The width of the words of a line: the space a line is broken at is not part of it.
    private func width(ofLine glyphs: NSRange, used: CGRect, string: NSString) -> CGFloat {
        let characters = layoutManager.characterRange(forGlyphRange: glyphs, actualGlyphRange: nil)
        var end = NSMaxRange(characters)
        while end > characters.location, AirBubbleTextMeter.isSpace(string.character(at: end - 1)) {
            end -= 1
        }
        guard end < NSMaxRange(characters) else {
            return used.width
        }
        guard end > characters.location else {
            return 0
        }
        let words = layoutManager.glyphRange(forCharacterRange: NSRange(location: characters.location, length: end - characters.location),
                                             actualCharacterRange: nil)
        return min(used.width, layoutManager.boundingRect(forGlyphRange: words, in: container).width)
    }

    private static func isSpace(_ character: unichar) -> Bool {
        switch character {
            case 0x20, 0x09, 0x0A, 0x0D, 0x85, 0x200B, 0x2028, 0x2029:
                return true
            default:
                return false
        }
    }
}

// MARK: - Under a bubble

/// The chips of the reactions, in lines at most `width` wide.
enum AirReactionFlow {
    /// The frames of chips of `sizes` from the start edge, or with each line at the end edge (`endAligned`), and the
    /// size they take. A chip wider than the line takes a line of its own and is cut to it.
    static func layout(_ sizes: [CGSize], width: CGFloat, gap: CGFloat, endAligned: Bool, rightToLeft: Bool) -> (frames: [CGRect], size: CGSize) {
        guard !sizes.isEmpty, width > 0 else {
            return ([], .zero)
        }
        var lines: [[(index: Int, width: CGFloat)]] = [[]]
        var used: CGFloat = 0
        for (index, size) in sizes.enumerated() {
            let chip = min(size.width, width)
            let needed = lines[lines.count - 1].isEmpty ? chip : used + gap + chip
            if needed > width + 0.01, !lines[lines.count - 1].isEmpty {
                lines.append([])
                used = chip
            }
            else {
                used = needed
            }
            lines[lines.count - 1].append((index, chip))
        }
        let widths = lines.map { line in line.reduce(0) { $0 + $1.width } + gap * CGFloat(line.count - 1) }
        let total = widths.max() ?? 0
        let height = sizes.map { $0.height }.max() ?? 0
        var frames = [CGRect](repeating: .zero, count: sizes.count)
        for (number, line) in lines.enumerated() {
            var x = endAligned ? total - widths[number] : 0
            let y = CGFloat(number) * (height + gap)
            for chip in line {
                let left = rightToLeft ? total - x - chip.width : x
                frames[chip.index] = CGRect(x: left, y: y, width: chip.width, height: height)
                x += chip.width + gap
            }
        }
        return (frames, CGSize(width: total, height: CGFloat(lines.count) * height + CGFloat(lines.count - 1) * gap))
    }
}

// MARK: - Large emoji

/// A text of one to three emoji and nothing else, which stands without a bubble.
enum AirLargeEmoji {
    static let most = 3
    /// No three emoji are longer than this, in UTF-16: a longer text is not looked into.
    private static let longest = 96

    /// The emoji of `text` when it is one to three of them and nothing else, with the spaces around them dropped; nil for
    /// any other text.
    static func emoji(of text: String) -> String? {
        guard text.utf16.count <= longest else {
            return nil
        }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= most, trimmed.allSatisfy(isEmoji) else {
            return nil
        }
        return trimmed
    }

    /// Whether `message` stands as a large emoji: its text as it was sent, which a reply, a forwarded message and a place
    /// begin with more than emoji. KHANDAQ (task 27): as it is drawn, without the emoji the rules hide. KHANDAQ (GRP-16,
    /// docs/DESIGN-group-topics.md 12.2 rule 4): a text of a topic by what follows its block, as one of General.
    static func stands(in message: OCTMessageAbstract) -> Bool {
        guard let text = message.messageText?.text else {
            return false
        }
        return emoji(of: EmojiShown.drawn(OCTForumTopicRules.withoutBlock(text) ?? text)) != nil
    }

    /// Whether `character` is drawn as an emoji: one that is by itself, or one asked to be by a variation selector, a
    /// skin tone, a keycap or a joiner. Figures, signs and letters that only may become one are not, nor half a flag.
    static func isEmoji(_ character: Character) -> Bool {
        let scalars = Array(character.unicodeScalars)
        guard let first = scalars.first else {
            return false
        }
        // A sign kept as text.
        if scalars.contains(where: { $0.value == 0xFE0E }) {
            return false
        }
        if (0x1F1E6...0x1F1FF).contains(first.value) {
            return scalars.count == 2 && (0x1F1E6...0x1F1FF).contains(scalars[1].value)
        }
        if first.properties.isEmojiPresentation {
            return true
        }
        guard first.properties.isEmoji, scalars.count > 1 else {
            return false
        }
        return scalars.dropFirst().contains { $0.value == 0xFE0F || $0.value == 0x20E3 || $0.value == 0x200D || $0.properties.isEmojiModifier }
    }
}
