// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// What a bubble holds between its paddings over a text or instead of it: a file, a voice note, a call. It is placed by
/// its frame, as the rest of the bubble is.
protocol AirBubbleBody: class {
    /// The room it takes in a bubble `width` wide between its paddings, where a meta of `meta` may stand beside its lowest
    /// line (zero when a text under it holds the meta).
    func bodySize(width: CGFloat, meta: CGSize) -> AirBubbleBodySize
    /// The inks and the plates of what it stands on.
    func show(on fill: AirBubbleFill)
}

/// KHANDAQ (owner, 01.12.2026, #102): the bubble of a row, its meta, its reactions and its author's tile, placed by frames:
/// what the rows of texts, files, albums and calls share. The cell shows its model (show), what the bubble holds, and last
/// the meta (showMeta); then it asks how tall the row is (height) and puts everything in its place (place).
final class AirBubbleEntry {
    let bubble: BubbleView
    /// KHANDAQ (owner, 28.11.2026): "edited", the time and the status mark of our own entries.
    let meta = AirEntryMeta()
    /// KHANDAQ (tester 21.11, 8255): the author's tile of another member's entry in a group (AirAuthorTile).
    let authorTile = AirAuthorTileView()
    /// KHANDAQ (inbox #185): "edited" as a button, whose tap opens the history of the entry's words.
    private(set) lazy var editedMark = AirEditedMark(entry: self)
    /// The cell whose content view holds the row.
    private weak var cell: ChatMovableDateCell?
    private var model = ChatMovableDateCellModel()
    private var fill = AirBubbleFill.other
    private var known: (logWidth: CGFloat, rightToLeft: Bool, category: UIContentSizeCategory, layout: AirEntryLayout)?

    init(bubble: BubbleView = BubbleView()) {
        self.bubble = bubble
    }

    /// The status mark of our own entries, in the meta.
    var mark: AirStatusMarkView {
        return meta.mark
    }

    /// The time, in the meta.
    var timeLabel: UILabel {
        return meta.timeLabel
    }

    /// The author in the first bubble of a run, the member's button.
    var authorLabel: AirAuthorLabel {
        return bubble.authorLabel
    }

    /// Puts the row in the content view of `cell`, and not in what slides aside to reveal the time: an entry shows it.
    func install(in cell: ChatMovableDateCell) {
        self.cell = cell
        [bubble, bubble.reactionsView, authorTile].forEach { cell.contentView.addSubview($0) }
        editedMark.install(in: cell)
    }

    /// The pieces of the entry that are buttons of their own to VoiceOver now: the author's name while it opens the
    /// member, "edited" while it opens the history.
    var spokenButtons: [Any] {
        let author: [Any] = authorLabel.opensMember ? [authorLabel] : []
        return author + (editedMark.opens ? [editedMark.element] : [])
    }

    /// Whose the entry is and who wrote it.
    func show(_ model: ChatMovableDateCellModel, fill: AirBubbleFill) {
        self.model = model
        self.fill = fill
        bubble.show(side: model.side, runPlace: model.runPlace, fill: fill)
        bubble.showAuthor(model.authorText, spoken: model.spokenAuthor, color: model.authorColor, opens: model.onAuthorTap)
        bubble.reactionsView.endAligned = model.side == .own
        authorTile.show(AirEntryMetrics.authorTileColumn(model.authorTile) > 0 ? model.authorTile : nil)
        contentChanged()
    }

    /// The time at the end of the entry; the cell sets the mark first (mark).
    func showMeta(time: String, edited: Bool = false) {
        meta.show(time: time, edited: edited)
        bubble.showTrailingMeta(meta, gap: AirBubbleMetrics.metaGap)
        // The last step of showing a row: the text view takes the text once for all of it, before the row is laid out.
        bubble.commitText()
        contentChanged()
    }

    /// What the bubble or its reactions hold, or their place, has changed: the row is measured again when it is next asked
    /// for, and the cell puts everything in its place again, though its height may not change (a bubble that was the last
    /// of its run and is now the first).
    func contentChanged() {
        known = nil
        cell?.setNeedsLayout()
    }

    /// The bubble goes to `place` in its run; false when it stands there already.
    func move(to place: AirBubbleRunPlace) -> Bool {
        guard place != model.runPlace else {
            return false
        }
        model.runPlace = place
        bubble.show(side: model.side, runPlace: place, fill: fill)
        contentChanged()
        return true
    }

    /// How tall the row is in a table `width` wide.
    func height(rowWidth width: CGFloat) -> CGFloat {
        guard let cell = cell else {
            return 0
        }
        return layout(in: cell, logWidth: cell.logWidth(forRow: width)).height
    }

    /// Puts everything in its place in the cell.
    func place() {
        guard let cell = cell else {
            return
        }
        let layout = self.layout(in: cell, logWidth: cell.contentView.bounds.width)
        bubble.airPlace(layout.bubble)
        if let reactions = layout.reactions {
            bubble.reactionsView.airPlace(reactions)
        }
        if let tile = layout.tile {
            authorTile.airPlace(tile)
        }
    }

    /// Who wrote the entry and when, for the start of what VoiceOver says; the author isolated (UX-1, CNT-09). A text, a
    /// file, an album and a call say it alike.
    static func spokenLabel(_ model: ChatMovableDateCellModel) -> String {
        let time = model.timeText.isEmpty ? model.dateString : model.timeText
        return spokenLabel(author: model.spokenAuthor, time: time)
    }

    static func spokenLabel(author: String, time: String, join: SpokenJoin = .current) -> String {
        return [NameDisplay.spokenName(author), time].filter { !$0.isEmpty }.joined(separator: join.parts)
    }

    /// Where everything stands in a row of a log `logWidth` wide; worked out once for what the row shows.
    private func layout(in cell: ChatMovableDateCell, logWidth: CGFloat) -> AirEntryLayout {
        let rightToLeft = bubble.interfaceRunsRightToLeft
        let category = UIApplication.shared.preferredContentSizeCategory
        if let known = known, known.logWidth == logWidth, known.rightToLeft == rightToLeft, known.category == category {
            return known.layout
        }
        let row = AirBubbleRow(logWidth: logWidth,
                               side: model.side,
                               hasTile: model.authorTile != nil,
                               rightToLeft: rightToLeft,
                               tablet: UIDevice.current.userInterfaceIdiom == .pad,
                               category: category)
        // KHANDAQ (redesign v2, C03): the bubble first, which puts the chips in its meta or leaves them under it
        // (BubbleView.reactionsStandUnder); chips in the meta are measured with it.
        let bubbleSize = bubble.layout(widest: row.widest).size
        let reactions = bubble.reactionsView
        let under = !reactions.isHidden && bubble.reactionsStandUnder
        let room = CGSize(width: row.widest, height: CGFloat.greatestFiniteMagnitude)
        let chips = under ? reactions.sizeThatFits(room) : nil
        let made = AirEntryLayout(row: row,
                                  bubble: bubbleSize,
                                  reactions: chips,
                                  place: model.runPlace,
                                  marks: cell.marksHeight(logWidth: logWidth),
                                  showsTile: !authorTile.isHidden)
        known = (logWidth, rightToLeft, category, made)
        return made
    }
}

/// Where the bubble of a row, its reactions and its author's tile stand in it, and how tall the row is.
struct AirEntryLayout: Equatable {
    var bubble = CGRect.zero
    var reactions: CGRect?
    var tile: CGRect?
    var height: CGFloat = 0

    /// `marks` is the room of the day and the unread mark over the bubble.
    init(row: AirBubbleRow, bubble size: CGSize, reactions chips: CGSize?, place: AirBubbleRunPlace, marks: CGFloat, showsTile: Bool) {
        let insets = AirBubbleMetrics.rowInsets(place)
        bubble = CGRect(x: row.x(width: size.width), y: marks + insets.top, width: size.width, height: size.height)
        var bottom = bubble.maxY
        if let chips = chips {
            let rect = CGRect(x: row.x(width: chips.width), y: bottom + AirBubbleMetrics.reactionsGap, width: chips.width, height: chips.height)
            reactions = rect
            bottom = rect.maxY
        }
        if showsTile, row.tileColumn > 0 {
            // Level with the bottom of the bubble, never with the reactions under it.
            tile = CGRect(x: row.tileX, y: bubble.maxY - KQSize.tileSender, width: KQSize.tileSender, height: KQSize.tileSender)
        }
        height = bottom + insets.bottom
    }
}
