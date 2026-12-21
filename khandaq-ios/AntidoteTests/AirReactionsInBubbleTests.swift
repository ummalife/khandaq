// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, C03; design/DESIGN.md, "Reactions inside the bubble"): on the phones the chips are the first
/// piece of the meta, inside the bubble, as the kit's `.km-heart` stands in `.km-msg` before `.km-clock`: [chips]
/// [edited][time][mark], 4 apart. The pair of Android's AirEntryMetaLayoutTest (770abe001): the order, the last line,
/// a line of its own, the wrapping, a right-to-left row and the exceptions.
final class AirReactionsInBubbleTests: CellSnapshotTest {
    private let heart = AirReactionChip(emoji: "❤️", count: 2, own: true)
    private let thumb = AirReactionChip(emoji: "👍", count: 1, own: false)

    // MARK: Order

    func testTheChipsComeFirstInTheMetaBeforeEditedTheTimeAndOurMark() throws {
        let model = entry("Yes", time: "9:53", status: .seen, chips: [heart, thumb])
        model.edited = true
        let cell = textCell(model)
        let bubbleView = try XCTUnwrap(cell.bubbleView)
        let chips = bubbleView.reactionsView
        XCTAssertFalse(bubbleView.reactionsStandUnder)
        XCTAssertTrue(chips.superview === cell.meta, "the chips stand under the bubble")
        XCTAssertTrue(chips.inside)

        let plates = chips.shownPlates.map { frame(of: $0, in: cell) }
        XCTAssertEqual(plates.count, 2)
        XCTAssertEqual(plates[1].minX, plates[0].maxX + 4, accuracy: 0.5, "the chips stand 4 apart")
        let time = frame(of: cell.meta.timeLabel, in: cell)
        XCTAssertEqual(cell.meta.timeLabel.text, String(localized: "message_edited_marker") + " 9:53")
        XCTAssertEqual(time.minX, frame(of: chips, in: cell).maxX + 4, accuracy: 0.5,
                       "edited and the time follow the chips")
        XCTAssertEqual(frame(of: cell.mark, in: cell).minX, time.maxX + 4, accuracy: 0.5, "our mark ends the meta")

        let bubble = frame(of: bubbleView, in: cell)
        XCTAssertTrue(bubble.contains(frame(of: chips, in: cell)), "the chips stand out of the bubble")
        XCTAssertEqual(frame(of: cell.meta, in: cell).maxX, bubble.maxX - AirBubbleMetrics.paddingX, accuracy: 0.5)
        let below = AirBubbleMetrics.rowInsets(bubbleView.runPlace).bottom
        XCTAssertEqual(cell.contentView.bounds.height, bubble.maxY + below, accuracy: 1,
                       "the row keeps room for chips under its bubble")
    }

    /// In a right-to-left row the same order from the end edge, mirrored: our mark at the left edge, then the time,
    /// then the chips, the first of them at the right.
    func testARightToLeftRowMirrorsTheMeta() throws {
        let cell = textCell(entry("نعم", time: "9:53", status: .seen, chips: [heart, thumb]), rightToLeft: true)
        let bubbleView = try XCTUnwrap(cell.bubbleView)
        let chips = bubbleView.reactionsView
        XCTAssertTrue(chips.superview === cell.meta)
        let bubble = frame(of: bubbleView, in: cell)
        let mark = frame(of: cell.mark, in: cell)
        let time = frame(of: cell.meta.timeLabel, in: cell)
        XCTAssertEqual(mark.minX, bubble.minX + AirBubbleMetrics.paddingX, accuracy: 0.5,
                       "our mark stands at the left edge")
        XCTAssertEqual(time.minX, mark.maxX + 4, accuracy: 0.5)
        XCTAssertEqual(frame(of: chips, in: cell).minX, time.maxX + 4, accuracy: 0.5)
        let plates = chips.shownPlates.map { frame(of: $0, in: cell) }
        XCTAssertEqual(plates[0].minX, plates[1].maxX + 4, accuracy: 0.5, "the first chip stands at the right")
    }

    // MARK: Where the meta goes

    /// The meta with its chips ends the last line of the text when the line leaves 8 and all of it free; the chip is
    /// centred on the line of the time, whose baseline is the text's.
    func testTheMetaWithItsChipsEndsAShortLastLine() throws {
        let cell = textCell(entry("Done.", time: "9:46", chips: [thumb]))
        XCTAssertEqual(try lineRects(in: cell).count, 1, "the meta took a line of its own beside a short word")
        XCTAssertEqual(try timeBaseline(in: cell), try lastBaseline(in: cell), accuracy: 1,
                       "the time stands on the line of the text")
        let chips = try XCTUnwrap(cell.bubbleView).reactionsView
        let plate = frame(of: try XCTUnwrap(chips.shownPlates.first), in: cell)
        XCTAssertEqual(plate.midY, frame(of: cell.meta.timeLabel, in: cell).midY, accuracy: 1,
                       "the chip is centred on the line of the time")
        XCTAssertEqual(plate.height, chips.lineHeight, accuracy: 0.5)
    }

    /// A last line that leaves the time its room but not the chips with it: the meta, chips and all, takes a line of
    /// its own under the text, at the end edge.
    func testChipsThatLeaveTheLastLineNoRoomTakeTheMetaToALineOfItsOwn() throws {
        let chips = [thumb]
        let line = self.line(leavingRoomFor: "9:49", butNot: chips)
        let plain = textCell(entry(line, time: "9:49"))
        XCTAssertEqual(try lineRects(in: plain).count, 1, "the time alone does not end the line: \(line)")

        let cell = textCell(entry(line, time: "9:49", chips: chips))
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2, "the words and a line of the meta under them")
        let meta = frame(of: cell.meta, in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, lines[0].maxY - 0.5, "the meta stands under the words")
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(meta.maxX, bubble.maxX - AirBubbleMetrics.paddingX, accuracy: 0.5)
        XCTAssertLessThanOrEqual(meta.maxY, bubble.maxY - AirBubbleMetrics.paddingY + 0.5,
                                 "the row is measured with it")
    }

    /// Chips too many for one line with the rest of the meta wrap, 4 apart, in the width the widest bubble leaves
    /// before the rest; their last line stands on the line of the time, the lines before it go up, and such a meta
    /// never shares a line with words.
    func testChipsTooManyForOneLineWrapOverTheTimeOnALineOfTheirOwn() throws {
        let faces = ["😀", "😁", "😂", "😃", "😄", "😅", "😆", "😇", "😉", "😊", "😋", "😌"]
        let many = faces.map { AirReactionChip(emoji: $0, count: 12, own: false) }
        let cell = textCell(entry("Ok", time: "9:41", status: .sent, chips: many))
        XCTAssertTrue(cell.meta.spansLines)
        let chips = try XCTUnwrap(cell.bubbleView).reactionsView
        let plates = chips.shownPlates.map { frame(of: $0, in: cell) }
        XCTAssertEqual(plates.count, many.count, "a chip was left out")
        let time = frame(of: cell.meta.timeLabel, in: cell)
        let last = try XCTUnwrap(plates.last)
        XCTAssertEqual(last.midY, time.midY, accuracy: 1, "the last line of chips stands on the line of the time")
        XCTAssertLessThan(plates[0].maxY, time.minY, "the lines before it go up")
        let second = try XCTUnwrap(plates.first { $0.minY > plates[0].minY })
        XCTAssertEqual(second.minY, plates[0].maxY + 4, accuracy: 0.5, "the lines stand 4 apart")
        XCTAssertEqual(time.minX, frame(of: chips, in: cell).maxX + 4, accuracy: 0.5)

        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2, "the words and a line of its own for the meta")
        let meta = frame(of: cell.meta, in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, lines[0].maxY - 0.5, "the chips climb into the words")
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertLessThanOrEqual(bubble.width, AirEntryMetaTests.widest + 0.5)
        let inner = bubble.insetBy(dx: AirBubbleMetrics.paddingX - 0.5, dy: AirBubbleMetrics.paddingY - 0.5)
        XCTAssertTrue(inner.contains(meta), "the meta stands out of the bubble's paddings")
    }

    /// A file's meta with its chips stands beside its lowest line where they fit, before its time.
    func testTheReactionsOfAFileStandBeforeItsTime() {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done)
        model.reactionChips = [thumb]
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        XCTAssertTrue(cell.reactionsView.superview === cell.entry.meta)
        let chips = frame(of: cell.reactionsView, in: cell)
        XCTAssertEqual(frame(of: cell.entry.timeLabel, in: cell).minX, chips.maxX + 4, accuracy: 0.5)
        let bubble = frame(of: cell.bubbleView, in: cell)
        XCTAssertTrue(bubble.contains(chips))
        let below = AirBubbleMetrics.rowInsets(cell.bubbleView.runPlace).bottom
        XCTAssertEqual(cell.contentView.bounds.height, bubble.maxY + below, accuracy: 1)
    }

    /// Reactions that come to a file already shown find their place in its meta, and leave it when they are gone.
    func testReactionsThatComeLaterStandInTheMeta() {
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: fileEntry(ChatIncomingFileCellModel(), state: .done))
        layoutAsTheLogDoes(cell)
        let bare = cell.entry.meta.intrinsicContentSize.width

        cell.bindReactions([thumb])
        cell.layoutIfNeeded()
        XCTAssertTrue(cell.reactionsView.superview === cell.entry.meta)
        let chips = cell.reactionsView.intrinsicContentSize.width
        XCTAssertEqual(cell.entry.meta.frame.width, bare + 4 + chips, accuracy: 1)
        XCTAssertEqual(frame(of: cell.entry.timeLabel, in: cell).minX, frame(of: cell.reactionsView, in: cell).maxX + 4,
                       accuracy: 0.5)

        cell.bindReactions([])
        cell.layoutIfNeeded()
        XCTAssertEqual(cell.entry.meta.frame.width, bare, accuracy: 0.5, "the meta kept room for chips that are gone")
    }

    // MARK: Exceptions

    /// A photo, a video or an album without a caption and a large emoji keep the chips under the bubble, 4 below, on
    /// the fill of the bubbles as before; with a caption they stand inside.
    func testAPictureWithoutACaptionAndALargeEmojiKeepTheChipsUnder() throws {
        let bare = photoCell(caption: nil, chips: [heart, thumb])
        assertUnder(bare, bubble: bare.bubbleView)
        let plates = bare.reactionsView.shownPlates
        XCTAssertEqual(plates[0].backgroundColor, KQColor.bubbleOwn)
        XCTAssertEqual(plates[1].backgroundColor, KQColor.bubbleOther)

        let captioned = photoCell(caption: "The old gate", chips: [thumb])
        XCTAssertFalse(captioned.bubbleView.reactionsStandUnder)
        XCTAssertTrue(captioned.reactionsView.superview === captioned.entry.meta, "a caption holds the chips")
        let chips = frame(of: captioned.reactionsView, in: captioned)
        XCTAssertGreaterThanOrEqual(chips.minY, frame(of: captioned.loadingView, in: captioned).maxY,
                                    "the chips stand on the photo")
        XCTAssertEqual(frame(of: captioned.entry.timeLabel, in: captioned).minX, chips.maxX + 4, accuracy: 0.5)

        // The row used again without a caption gives the chips back to the row, under the bubble.
        let model = photo(caption: nil, chips: [thumb])
        captioned.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(captioned)
        assertUnder(captioned, bubble: captioned.bubbleView)

        let emoji = textCell(entry("🎉", time: "9:41", chips: [thumb]))
        assertUnder(emoji, bubble: try XCTUnwrap(emoji.bubbleView))

        // A circle stands without a bubble: its meta is on a plate at its corner, with no room for them.
        let bubble = BubbleView()
        bubble.showText("Ok")
        bubble.showTrailingMeta(AirEntryMeta(), gap: AirBubbleMetrics.metaGap)
        XCTAssertFalse(bubble.reactionsStandUnder)
        bubble.standsBare = true
        XCTAssertTrue(bubble.reactionsStandUnder)
    }

    // MARK: The chip

    /// Inside, a chip that holds our reaction is on `selected` in `accent`, one that does not on `field-fill` in
    /// `bubble-other-meta` (the fill of their bubble would hide it), padded 10 at its sides.
    func testAChipOfTheirsInsideIsOnFieldFillAndOursOnTheTint() throws {
        let cell = textCell(entry("Salam", time: "9:41", chips: [heart, thumb]))
        let chips = try XCTUnwrap(cell.bubbleView).reactionsView
        let plates = chips.shownPlates
        XCTAssertEqual(plates[0].backgroundColor, KQColor.selected)
        XCTAssertEqual(plates[1].backgroundColor, KQColor.fieldFill)
        let labels = try plates.map { try XCTUnwrap($0.subviews.first as? UILabel) }
        XCTAssertEqual(labels[0].textColor, KQColor.accent)
        XCTAssertEqual(labels[1].textColor, KQColor.bubbleOtherMeta)
        XCTAssertEqual(labels[1].frame.minX, AirReactionChipsView.insidePadding, accuracy: 0.5)
        XCTAssertEqual(plates[1].layer.cornerRadius, plates[1].frame.height / 2, accuracy: 0.5)
    }

    /// A tap on a chip inside the bubble is the chips', as under it; the rest of the meta takes no touch of its own.
    func testATapOnAChipInsideIsTheChipsAndTheRestOfTheMetaTakesNone() throws {
        let cell = textCell(entry("Salam", time: "9:41", status: .seen, chips: [thumb]))
        let meta = cell.meta
        let chips = try XCTUnwrap(cell.bubbleView).reactionsView
        let onChip = chips.convert(CGPoint(x: chips.bounds.midX, y: chips.bounds.midY), to: meta)
        XCTAssertTrue(meta.hitTest(onChip, with: nil) === chips)
        XCTAssertNil(meta.hitTest(meta.timeLabel.center, with: nil), "the time takes the bubble's touch")
        XCTAssertNil(meta.hitTest(cell.mark.center, with: nil))

        let bare = textCell(entry("Salam", time: "9:41"))
        XCTAssertNil(bare.meta.hitTest(bare.meta.timeLabel.center, with: nil))
    }
}

private extension AirReactionsInBubbleTests {
    func entry(_ text: String, time: String, status: AirEntryStatus = .none,
               chips: [AirReactionChip] = []) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = time
        model.status = status
        model.isOutgoing = status != .none
        model.reactionChips = chips
        return model
    }

    func textCell(_ model: AirEntryTextCellModel, rightToLeft: Bool = false) -> AirEntryTextCell {
        let cell = AirEntryTextCell()
        if rightToLeft {
            cell.forceRightToLeft()
        }
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        return cell
    }

    func photo(caption: String?, chips: [AirReactionChip]) -> ChatOutgoingFileCellModel {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.jpg", bytes: 3_140,
                              uti: "public.jpeg")
        model.previewSize = CGSize(width: 400, height: 300)
        model.caption = caption
        model.reactionChips = chips
        return model
    }

    func photoCell(caption: String?, chips: [AirReactionChip]) -> ChatOutgoingFileCell {
        let cell = ChatOutgoingFileCell()
        cell.setupWithTheme(theme, model: photo(caption: caption, chips: chips))
        layoutAsTheLogDoes(cell)
        return cell
    }

    func frame(of view: UIView, in cell: UITableViewCell) -> CGRect {
        return view.convert(view.bounds, to: cell.contentView)
    }

    func assertUnder(_ cell: UITableViewCell, bubble: BubbleView, file: StaticString = #filePath, line: UInt = #line) {
        let chips = bubble.reactionsView
        XCTAssertTrue(bubble.reactionsStandUnder, file: file, line: line)
        XCTAssertTrue(chips.superview === cell.contentView, "the chips left the row", file: file, line: line)
        XCTAssertFalse(chips.inside, file: file, line: line)
        let below = frame(of: bubble, in: cell).maxY + AirBubbleMetrics.reactionsGap
        XCTAssertEqual(frame(of: chips, in: cell).minY, below, accuracy: 0.5, file: file, line: line)
    }

    /// One line of words that leaves the meta of `time` its room after it, but not `chips` before that meta.
    func line(leavingRoomFor time: String, butNot chips: [AirReactionChip]) -> String {
        let column = AirEntryMetaTests.widestWords
        let meta = AirEntryMeta()
        meta.show(time: time, edited: false)
        let bare = AirBubbleMetrics.metaGap + meta.intrinsicContentSize.width
        let view = AirReactionChipsView()
        view.inside = true
        view.bind(chips)
        let reacted = bare + AirEntryMeta.gap + view.intrinsicContentSize.width
        let font = KQFont.font(.body)
        func width(_ text: String) -> CGFloat {
            return (text as NSString).size(withAttributes: [.font: font]).width
        }
        let words = ["Salam,", "we", "are", "at", "the", "old", "gate", "by", "the", "fountain", "of", "the", "city"]
        var line = ""
        for word in words {
            let longer = line.isEmpty ? word : line + " " + word
            guard width(longer) <= column - bare - 2 else {
                break
            }
            line = longer
        }
        // The last word grows until the chips have no room after it, the time still has.
        while column - width(line) >= reacted - 2 && width(line + "s") <= column - bare - 2 {
            line += "s"
        }
        return line
    }

    func textView(in cell: AirEntryTextCell) throws -> UITextView {
        return try XCTUnwrap(try XCTUnwrap(cell.bubbleView).subviews.compactMap { $0 as? UITextView }.first)
    }

    /// The lines of the text, in the row, as the text system laid them out.
    func lineRects(in cell: AirEntryTextCell) throws -> [CGRect] {
        let view = try textView(in: cell)
        let layout = view.layoutManager
        layout.ensureLayout(for: view.textContainer)
        var lines = [CGRect]()
        let glyphs = NSRange(location: 0, length: layout.numberOfGlyphs)
        layout.enumerateLineFragments(forGlyphRange: glyphs) { rect, _, _, _, _ in
            let inView = rect.offsetBy(dx: view.textContainerInset.left, dy: view.textContainerInset.top)
            lines.append(view.convert(inView, to: cell.contentView))
        }
        return lines
    }

    /// The baseline of the text's last character, in the row.
    func lastBaseline(in cell: AirEntryTextCell) throws -> CGFloat {
        let view = try textView(in: cell)
        let layout = view.layoutManager
        layout.ensureLayout(for: view.textContainer)
        let message = try XCTUnwrap(try XCTUnwrap(cell.bubbleView).text) as NSString
        let glyph = layout.glyphIndexForCharacter(at: message.length - 1)
        let line = layout.lineFragmentRect(forGlyphAt: glyph, effectiveRange: nil)
        let y = line.minY + layout.location(forGlyphAt: glyph).y + view.textContainerInset.top
        return view.convert(CGPoint(x: 0, y: y), to: cell.contentView).y
    }

    /// The baseline of the words of the time, in the row.
    func timeBaseline(in cell: AirEntryTextCell) throws -> CGFloat {
        let label = cell.meta.timeLabel
        let font = try XCTUnwrap(label.font)
        let y = (label.bounds.height - font.lineHeight) / 2 + font.ascender
        return label.convert(CGPoint(x: 0, y: y), to: cell.contentView).y
    }
}

/// KHANDAQ (inbox #172; design/DESIGN.md, "Who reacted, in a group"): in a group a chip that at most three chose shows
/// their faces in place of its count, you first, the first face over the others, each on a ring of the chip's fill, and
/// a screen reader hears their names; from four on it shows its count. The chips keep who chose them, in the order they
/// did, for the list of who reacted, which puts you on top; a chip read from a message has no faces (a chat with a
/// person shows none).
final class AirReactionFacesTests: XCTestCase {
    private let amina = String(repeating: "A1", count: 32)
    private let bilal = String(repeating: "B2", count: 32)
    private let yusuf = String(repeating: "C3", count: 32)
    private let omar = String(repeating: "D4", count: 32)
    private let own = ChatReactionsFormat.ownActor

    func testTheChipsKeepWhoChoseThemInTheOrderTheyDid() {
        let json = #"[{"e":"👍","p":["\#(bilal)","-OWN-","\#(amina)"]},{"e":"❤️","p":["\#(yusuf)"]},"#
            + #"{"e":"","p":[],"t":{"\#(amina)":1795867300}}]"#
        let chips = ChatReactionsFormat.chips(from: json)
        XCTAssertEqual(chips.map { $0.actors }, [[bilal, own, amina], [yusuf]])
        XCTAssertEqual(chips.map { $0.count }, [3, 1])
        XCTAssertTrue(chips.allSatisfy { $0.faces.isEmpty }, "a chip read from a message has faces")
        XCTAssertEqual(chips.map { $0.shownText }, ["👍 3", "❤️"])

        // A member hidden here (GRP-09) is neither counted nor listed.
        let hiding = ChatReactionsFormat.chips(from: json, hiding: [bilal.lowercased()])
        XCTAssertEqual(hiding.first?.actors, [own, amina])
        XCTAssertEqual(hiding.first?.count, 2)
    }

    func testTheListPutsYouFirstThenTheOthersInTheOrderOfTheChips() {
        let chips = [AirReactionChip(emoji: "👍", count: 3, own: true, actors: [bilal, own, amina]),
                     AirReactionChip(emoji: "❤️", count: 2, own: false, actors: [yusuf, omar])]
        let rows = ChatReactionsFormat.whoReacted(chips, isYou: { $0 == self.own })
        XCTAssertEqual(rows.map { $0.actor }, [own, bilal, amina, yusuf, omar])
        XCTAssertEqual(rows.map { $0.emoji }, ["👍", "👍", "👍", "❤️", "❤️"])

        // Your key in the group is you as well; you under one emoji by the marker and by the key are one row.
        let mine = String(repeating: "E5", count: 32)
        let twice = [AirReactionChip(emoji: "👍", count: 3, own: true, actors: [amina, mine, own])]
        let isYou: (String) -> Bool = { $0 == self.own || $0.caseInsensitiveCompare(mine) == .orderedSame }
        XCTAssertEqual(ChatReactionsFormat.whoReacted(twice, isYou: isYou).map { $0.actor }, [mine, amina])
    }

    /// An album's chip counts each person once for its emoji and lists them in the order they first chose it.
    func testAnAlbumKeepsEachPersonOnceInTheOrderTheyFirstChose() {
        let first = #"[{"e":"👍","p":["\#(amina)","-OWN-"]}]"#
        let second = #"[{"e":"👍","p":["\#(bilal)","\#(amina)"]},{"e":"❤️","p":["\#(yusuf)"]}]"#
        let chips = MediaAlbum.mergedChips([first, nil, second])
        XCTAssertEqual(chips.map { $0.emoji }, ["👍", "❤️"])
        XCTAssertEqual(chips.map { $0.actors }, [[amina, own, bilal], [yusuf]])
        XCTAssertEqual(chips.map { $0.count }, [3, 1])
        XCTAssertEqual(chips.map { $0.own }, [true, false])
    }

    func testAChipWithFacesShowsThemInPlaceOfItsCountTheFirstOverTheOthers() throws {
        let view = chipsView([faced, counted])
        let plates = view.shownPlates
        let labels = try plates.map { try XCTUnwrap($0.subviews.first as? UILabel) }
        XCTAssertEqual(labels.map { $0.text }, ["👍", "❤️ 4"], "the faces stand in place of the count")
        let names = [String(localized: "air_you"), NameDisplay.spokenName("Amina"), NameDisplay.spokenName("Bilal Hasan")]
        XCTAssertEqual(view.spokenText, (["👍"] + names).joined(separator: ", ") + "  ❤️ 4",
                       "a screen reader does not hear the names of the faces, yours as You, nor the count past three")
        XCTAssertEqual(view.shownFaces.map { $0.count }, [3, 0])
        XCTAssertEqual(view.shownFaces[0].map { $0.bounds.width }, [16, 16, 16], "a face is not 16 (icon-small)")

        // A face is its ring less the ring's width all round.
        let ring = AirReactionChipsView.faceRing
        let faces = view.shownRings[0].map { $0.frame.insetBy(dx: ring, dy: ring) }
        XCTAssertEqual(faces[0].minX, labels[0].frame.maxX + 4, accuracy: 0.5, "the faces do not stand 4 after the emoji")
        XCTAssertEqual(faces[1].minX - faces[0].minX, 12, accuracy: 0.5, "a face is not 4 under the one before it")
        XCTAssertEqual(faces[2].minX - faces[1].minX, 12, accuracy: 0.5)
        XCTAssertEqual(plates[0].bounds.maxX - faces[2].maxX, AirReactionChipsView.insidePadding, accuracy: 0.5,
                       "the chip's padding does not follow the last face")
        XCTAssertTrue(faces.allSatisfy { abs($0.midY - plates[0].bounds.midY) <= 0.5 }, "the faces are not on the line")
        XCTAssertTrue(plates[0].subviews.last === view.shownRings[0][0], "the first face is not over the others")
        XCTAssertEqual(view.shownRings[0][0].frame.width, 16 + 2 * ring, accuracy: 0.1)
        XCTAssertTrue(view.shownRings[0].allSatisfy { $0.backgroundColor == KQColor.selected },
                      "a ring is not the fill of its chip")
        XCTAssertEqual(plates[0].frame.height, plates[1].frame.height, accuracy: 0.5, "the faces made the chip taller")
    }

    /// From right to left the emoji starts at the right edge and the faces follow it to the left.
    func testARightToLeftChipMirrorsItsFaces() throws {
        let view = chipsView([faced], rightToLeft: true)
        let plate = try XCTUnwrap(view.shownPlates.first)
        let label = try XCTUnwrap(plate.subviews.first as? UILabel)
        let ring = AirReactionChipsView.faceRing
        let faces = view.shownRings[0].map { $0.frame.insetBy(dx: ring, dy: ring) }
        XCTAssertEqual(label.frame.maxX, plate.bounds.maxX - AirReactionChipsView.insidePadding, accuracy: 0.5)
        XCTAssertEqual(faces[0].maxX, label.frame.minX - 4, accuracy: 0.5)
        XCTAssertEqual(faces[0].minX - faces[1].minX, 12, accuracy: 0.5, "the faces go to the right")
        XCTAssertEqual(faces[2].minX, AirReactionChipsView.insidePadding, accuracy: 0.5)
        XCTAssertTrue(plate.subviews.last === view.shownRings[0][0])
    }

    /// A long press finds the chips under its point, or the gap between two of them; nothing beside them, nor hidden ones.
    func testAPressFindsTheChipsUnderItsPointAndNoneBesideThem() throws {
        let row = UIView(frame: CGRect(x: 0, y: 0, width: 320, height: 120))
        let holder = UIView(frame: CGRect(x: 20, y: 30, width: 260, height: 60))
        row.addSubview(holder)
        let view = chipsView([faced, counted])
        view.frame.origin = CGPoint(x: 10, y: 8)
        holder.addSubview(view)
        let plate = try XCTUnwrap(view.shownPlates.last)
        let onPlate = plate.convert(CGPoint(x: plate.bounds.midX, y: plate.bounds.midY), to: row)
        XCTAssertEqual(AirReactionChipsView.pressed(in: row, at: onPlate), [faced, counted])
        let between = view.convert(CGPoint(x: plate.frame.minX - AirReactionChipsView.gap / 2, y: plate.frame.midY), to: row)
        XCTAssertNotNil(AirReactionChipsView.pressed(in: row, at: between), "the gap between two chips is not theirs")
        XCTAssertNil(AirReactionChipsView.pressed(in: row, at: CGPoint(x: 310, y: 110)))
        view.isHidden = true
        XCTAssertNil(AirReactionChipsView.pressed(in: row, at: onPlate), "hidden chips were pressed")
    }

    // MARK: - Helpers

    /// Three chose it, you among them: their faces, yours first.
    private var faced: AirReactionChip {
        var chip = AirReactionChip(emoji: "👍", count: 3, own: true, actors: [amina, own, bilal])
        chip.faces = [face(own, "Nadia", you: true), face(amina, "Amina"), face(bilal, "Bilal Hasan")]
        return chip
    }

    /// Four chose it: its count.
    private var counted: AirReactionChip {
        return AirReactionChip(emoji: "❤️", count: 4, own: false, actors: [amina, bilal, yusuf, omar])
    }

    private func face(_ actor: String, _ name: String, you: Bool = false) -> AirReactionFace {
        let initials = AirInitials.from(name)
        return AirReactionFace(actor: actor, name: name, isYou: you,
                               style: you ? .me(initials: initials) : .person(initials: initials, tone: AirTone.index(for: actor)),
                               photo: nil)
    }

    /// The chips inside a bubble, in one line, laid out.
    private func chipsView(_ chips: [AirReactionChip], rightToLeft: Bool = false) -> AirReactionChipsView {
        let view = AirReactionChipsView()
        if rightToLeft {
            view.semanticContentAttribute = .forceRightToLeft
        }
        view.inside = true
        view.bind(chips)
        view.frame = CGRect(origin: .zero, size: view.intrinsicContentSize)
        view.layoutIfNeeded()
        return view
    }
}

/// KHANDAQ (21.12.2026; design/DESIGN.md, "Reactions inside the bubble"): a tap is on the chip whose plate holds it,
/// or on the one next to the half of the gap it falls in; off every chip it is on none. The screen toggles ours with
/// the emoji of the chip (PersonChipTapTests, GroupReactionRightTests).
final class AirReactionChipTapTests: XCTestCase {
    func testATapIsOnTheChipUnderItOrNone() throws {
        let thumbs = AirReactionChip(emoji: "👍", count: 2, own: true)
        let heart = AirReactionChip(emoji: "❤️", count: 1, own: false)
        let view = AirReactionChipsView()
        view.inside = true
        view.bind([thumbs, heart])
        view.frame = CGRect(origin: .zero, size: view.intrinsicContentSize)
        view.layoutIfNeeded()
        let plates = view.shownPlates
        XCTAssertEqual(plates.count, 2)
        let line = plates[0].frame.midY
        XCTAssertEqual(view.chip(at: CGPoint(x: plates[0].frame.midX, y: line)), thumbs)
        XCTAssertEqual(view.chip(at: CGPoint(x: plates[1].frame.midX, y: line)), heart)
        XCTAssertEqual(view.chip(at: CGPoint(x: plates[0].frame.maxX + 1, y: line)), thumbs,
                       "the gap's first half is not the first chip's")
        XCTAssertEqual(view.chip(at: CGPoint(x: plates[1].frame.minX - 1, y: line)), heart,
                       "the gap's second half is not the second chip's")
        XCTAssertNil(view.chip(at: CGPoint(x: plates[1].frame.maxX + AirReactionChipsView.gap, y: line)),
                     "a tap past the chips is on one")
    }

    /// The chips take a tap on a chip only, and none on a row being chosen: there the row takes it and is chosen.
    func testTheChipsTakeATapOnAChipOnlyAndNoneOnARowBeingChosen() throws {
        let view = AirReactionChipsView()
        view.inside = true
        view.bind([AirReactionChip(emoji: "👍", count: 2, own: true)])
        let row = UITableViewCell(style: .default, reuseIdentifier: nil)
        row.frame = CGRect(x: 0, y: 0, width: 320, height: 60)
        row.contentView.addSubview(view)
        view.frame = CGRect(origin: CGPoint(x: 8, y: 8), size: view.intrinsicContentSize)
        view.layoutIfNeeded()
        let plate = try XCTUnwrap(view.shownPlates.first)
        let tap = TapAtPoint(target: nil, action: nil)
        view.addGestureRecognizer(tap)

        tap.point = CGPoint(x: plate.frame.midX, y: plate.frame.midY)
        XCTAssertTrue(view.gestureRecognizerShouldBegin(tap), "a tap on a chip is not the chips'")
        tap.point = CGPoint(x: plate.frame.maxX + AirReactionChipsView.gap, y: plate.frame.midY)
        XCTAssertFalse(view.gestureRecognizerShouldBegin(tap), "a tap off every chip is the chips'")

        tap.point = CGPoint(x: plate.frame.midX, y: plate.frame.midY)
        row.setEditing(true, animated: false)
        XCTAssertFalse(view.gestureRecognizerShouldBegin(tap), "a tap on a row being chosen is the chips'")
        row.setEditing(false, animated: false)
        XCTAssertTrue(view.gestureRecognizerShouldBegin(tap))
    }
}

/// A tap at `point`, wherever it is asked.
private final class TapAtPoint: UITapGestureRecognizer {
    var point = CGPoint.zero

    override func location(in view: UIView?) -> CGPoint {
        return point
    }
}
