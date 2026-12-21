// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

// KHANDAQ (inbox #185, 21.12.2026; design/DESIGN.md, "The history of an edit"): the mark "edited" and the sheet it opens,
// over models and messages of the tests' own. What an edit keeps is EditHistoryTests'; the mark in a chat with a person and
// in a group is PersonEditHistoryTests' and GroupEditHistoryTests' (AirConversationModelTests.swift).

/// "edited" in the meta of an entry as a button (AirEditedMark): where it stands and where a finger takes it, what has a
/// tap of its own there and keeps it, and what VoiceOver reads.
final class AirEditedMarkTests: CellSnapshotTest {
    private let screen = EditedTaps()

    /// The frame of the word is where its letters are drawn, whichever way the language and the interface run: the time
    /// beside it is not the word's.
    func testTheWordStandsWhereTheMetaDrawsIt() throws {
        let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:))
        defer {
            Bundle.setLanguageBundle(english)
        }
        for language in ["en", "ru", "ar", "fa", "zh"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            for rightToLeft in [false, true] {
                let cell = text("Ok")
                if rightToLeft {
                    cell.forceRightToLeft()
                }
                layoutAsTheLogDoes(cell)
                let what = "\(language), right to left: \(rightToLeft)"
                let meta = cell.meta
                let word = meta.convert(try XCTUnwrap(meta.editedFrame, what), to: meta.timeLabel)
                let edited = String(localized: "message_edited_marker") as NSString
                let whole = try XCTUnwrap(meta.timeLabel.text) as NSString
                XCTAssertEqual(whole.range(of: edited as String).location, 0, what)
                let ofWord = NSRange(location: 0, length: edited.length)
                let inkOfWord = try XCTUnwrap(inkColumns(of: ofWord, in: meta.timeLabel), what)
                let inkOfTime = try XCTUnwrap(inkColumns(of: whole.range(of: "9:41"), in: meta.timeLabel), what)
                XCTAssertGreaterThanOrEqual(inkOfWord.lowerBound, word.minX - 1, what)
                XCTAssertLessThanOrEqual(inkOfWord.upperBound, word.maxX + 1, what)
                XCTAssertFalse(inkOfTime.overlaps((word.minX + 1)...(word.maxX - 1)),
                               "\(what): the time stands in the word")
            }
        }
    }

    /// The target holds the word, is as large as the platform's or as the row has, and stays within the row; a finger
    /// beside it takes nothing.
    func testAFingerTakesTheWordInATouchTargetWithinItsRow() throws {
        let entries: [(name: String, cell: ChatMovableDateCell)] = [
            ("a word of ours", text("Ok")),
            ("a word of theirs", text("Ok", isOutgoing: false)),
            ("two lines", text("I will bring the dates and the tea, and Yusuf brings the big carpet.")),
            ("a large emoji", text("👍")),
            ("Arabic", text("سأحضر التمر")),
            ("the caption of a photo", photo(caption: "At the lake")),
            ("the caption of an album", album(caption: "At the lake")),
        ]
        for (name, cell) in entries {
            for rightToLeft in [false, true] {
                if rightToLeft {
                    cell.forceRightToLeft()
                    layoutAsTheLogDoes(cell)
                }
                let what = "\(name), right to left: \(rightToLeft)"
                let row = cell.contentView
                let mark = try XCTUnwrap(cell.editedMark, what)
                let meta = try XCTUnwrap(cell.shownMeta, what)
                let word = meta.convert(try XCTUnwrap(meta.editedFrame, what), to: row)
                let touch = try XCTUnwrap(mark.touchRect, what)
                XCTAssertTrue(row.bounds.insetBy(dx: -0.01, dy: -0.01).contains(touch),
                              "\(what): \(touch) in \(row.bounds)")
                XCTAssertTrue(touch.insetBy(dx: -0.01, dy: -0.01).contains(word), "\(what): \(word) in \(touch)")
                XCTAssertGreaterThanOrEqual(touch.width, KQSize.targetIos - 0.01, what)
                XCTAssertEqual(touch.height, min(KQSize.targetIos, row.bounds.height), accuracy: 0.01, what)
                XCTAssertTrue(taken(CGPoint(x: word.midX, y: word.midY), by: mark, in: cell), "\(what): the word itself")
                XCTAssertFalse(taken(CGPoint(x: touch.minX - 2, y: word.midY), by: mark, in: cell), "\(what): before it")
                XCTAssertFalse(taken(CGPoint(x: word.midX, y: touch.minY - 2), by: mark, in: cell), "\(what): over it")
            }
        }
    }

    func testTheTargetMovesIntoARowItWouldLeaveAndIsCutByASmallerOneAlone() {
        let row = CGRect(x: 0, y: 0, width: 320, height: 60)
        let side = KQSize.targetIos
        func grown(_ word: CGRect, _ row: CGRect) -> CGRect {
            return AirEditedMark.grown(word, within: row)
        }
        XCTAssertEqual(grown(CGRect(x: 100, y: 23, width: 30, height: 14), row),
                       CGRect(x: 115 - side / 2, y: 30 - side / 2, width: side, height: side))
        XCTAssertEqual(grown(CGRect(x: 288, y: 40, width: 30, height: 14), row),
                       CGRect(x: 320 - side, y: 60 - side, width: side, height: side), "the far corner of the row")
        XCTAssertEqual(grown(CGRect(x: 2, y: 2, width: 30, height: 14), row), CGRect(x: 0, y: 0, width: side, height: side))
        XCTAssertEqual(grown(CGRect(x: 100, y: 23, width: 90, height: 14), row),
                       CGRect(x: 100, y: 30 - side / 2, width: 90, height: side), "a long word is as wide as it is")
        let low = CGRect(x: 0, y: 0, width: 320, height: 30)
        XCTAssertEqual(grown(CGRect(x: 100, y: 10, width: 30, height: 14), low),
                       CGRect(x: 115 - side / 2, y: 0, width: side, height: 30))
    }

    /// What has a tap of its own under the target keeps it wherever a finger lands on it; the rest of the target is the
    /// mark's. Every point of the target is tried, on what a touch there lands on.
    func testWhatHasATapOfItsOwnKeepsItWithinTheTarget() throws {
        let link = text("https://khandaq.org/u#1A5A1A5A")
        let mention = try textEnding(in: "@Amina") {
            $0.mentions = [GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "Amina")]
            $0.onMentionTap = { _, _ in }
        }
        let author = text("Ok", isOutgoing: false) {
            $0.authorText = "Muhammad the son of Yusuf"
            $0.onAuthorTap = { _ in }
        }
        let quote = text("Ok") {
            var meta = MessageReplyHelper.ReplyMeta()
            meta.senderName = "Amina"
            meta.previewText = "Are we still on for Thursday, after the prayer, at the gate?"
            $0.replyMeta = meta
            $0.onReplyQuoteTap = {}
        }
        let reacted = text("👍") {
            $0.reactionChips = ["❤️", "🔥", "🎉", "👏"].map { AirReactionChip(emoji: $0, count: 12, own: false) }
        }

        try assertKept(try glyphs(of: "https://khandaq.org/u#1A5A1A5A", in: link), in: link, "a link")
        try assertKept(try glyphs(of: "@Amina", in: mention), in: mention, "a member the words name")
        let label = author.bubbleView.authorLabel
        try assertKept([author.contentView.convert(label.touchRect, from: label)], in: author, "the author")
        let quoted = quote.bubbleView.replyQuoteView
        try assertKept([quote.contentView.convert(quoted.bounds, from: quoted)], in: quote, "a quote")
        let plates = reacted.bubbleView.reactionsView.shownPlates
        try assertKept(plates.map { reacted.contentView.convert($0.bounds, from: $0) }, in: reacted, "a reaction")
    }

    /// A photo and a photo of an album keep a touch that comes down on them, though at this size of the text the target
    /// ends where they do.
    func testAPictureKeepsATouchThatComesDownOnIt() throws {
        let photo = self.photo(caption: "At the lake")
        let album = self.album(caption: "At the lake")
        let picture = try XCTUnwrap(photo.bubbleView.pictureView)
        let entries: [(what: String, cell: ChatMovableDateCell, pieces: [UIView])] = [
            ("a photo", photo, [picture]),
            ("a photo of an album", album, album.gridView.tiles.filter { !$0.isHidden }),
        ]
        for (what, cell, pieces) in entries {
            let mark = try XCTUnwrap(cell.editedMark, what)
            let point = try XCTUnwrap(mark.touchRect, what).middle
            XCTAssertFalse(pieces.isEmpty, what)
            for piece in pieces {
                let touched = try XCTUnwrap(cell.hitTest(cell.convert(piece.bounds.middle, from: piece), with: nil), what)
                XCTAssertTrue(touched.isDescendant(of: piece), "\(what): \(touched)")
                XCTAssertFalse(mark.takes(point, on: touched), what)
            }
            XCTAssertTrue(mark.takes(point, on: cell.contentView), "\(what): the target itself")
        }
    }

    /// The mark is there only for an entry that says "edited", on a screen that opens the history, while the log is not
    /// selecting: a tap then picks the row, as on any other part of it.
    func testTheMarkIsAButtonOnlyWhereItOpensTheHistory() throws {
        let cell = text("Ok")
        let mark = try XCTUnwrap(cell.editedMark)
        let point = try XCTUnwrap(mark.touchRect).middle
        XCTAssertTrue(mark.opens)
        XCTAssertTrue(taken(point, by: mark, in: cell))

        cell.setEditing(true, animated: false)
        cell.layoutIfNeeded()
        XCTAssertFalse(taken(try XCTUnwrap(mark.touchRect).middle, by: mark, in: cell), "while the log selects")
        XCTAssertFalse(mark.open())
        cell.setEditing(false, animated: false)
        cell.layoutIfNeeded()
        XCTAssertTrue(taken(try XCTUnwrap(mark.touchRect).middle, by: mark, in: cell))

        // The same row for an entry nobody edited.
        cell.setupWithTheme(theme, model: textModel("Ok", isOutgoing: true, isEdited: false))
        layoutAsTheLogDoes(cell)
        XCTAssertNil(mark.touchRect)
        XCTAssertFalse(taken(point, by: mark, in: cell))
        XCTAssertFalse(mark.open())
        XCTAssertTrue(screen.cells.isEmpty)

        // A row no screen hears.
        let mute = text("Ok")
        mute.delegate = nil
        let unheard = try XCTUnwrap(mute.editedMark)
        XCTAssertFalse(taken(try XCTUnwrap(unheard.touchRect).middle, by: unheard, in: mute))
    }

    /// VoiceOver reads the entry, then "edited" as a button with the hint Edit history, over the word; a double tap opens
    /// the history. Under an attachment the button comes after its parts, as it stands.
    func testVoiceOverReadsEditedAsAButtonAfterTheEntry() throws {
        let member = text("Ok", isOutgoing: false) {
            $0.authorText = "Amina"
            $0.spokenAuthor = "Amina"
            $0.onAuthorTap = { _ in }
        }
        for (name, cell, elements) in [("a text", text("Ok") as ChatMovableDateCell, 2), ("a text of a member", member, 3),
                                       ("a photo", photo(caption: "At the lake"), 2),
                                       ("an album", album(caption: "At the lake"), 4)] {
            XCTAssertFalse(cell.isAccessibilityElement, name)
            let read = try XCTUnwrap(cell.accessibilityElements, name)
            XCTAssertEqual(read.count, elements, name)
            let spoken = try XCTUnwrap(read.first as? UIAccessibilityElement, name)
            let says = spoken.accessibilityLabel ?? "nothing"
            XCTAssertTrue(says.contains("9:41"), "\(name): \(says)")
            let edited = try XCTUnwrap(read.last as? UIAccessibilityElement, name)
            XCTAssertEqual(edited.accessibilityIdentifier, "air.entry.edited", name)
            XCTAssertEqual(edited.accessibilityLabel, String(localized: "message_edited_marker"), name)
            XCTAssertEqual(edited.accessibilityHint, String(localized: "air_edit_history_title"), name)
            XCTAssertTrue(edited.accessibilityTraits & UIAccessibilityTraitButton != 0, name)
            let touch = cell.convert(try XCTUnwrap(cell.editedMark?.touchRect, name), from: cell.contentView)
            XCTAssertEqual(edited.accessibilityFrameInContainerSpace, touch, name)

            let heard = screen.cells.count
            XCTAssertTrue(edited.accessibilityActivate(), name)
            XCTAssertEqual(screen.cells.count, heard + 1, name)
            XCTAssertTrue(screen.cells.last === cell, name)
        }

        let plain = text("Ok", isEdited: false)
        XCTAssertTrue(plain.isAccessibilityElement)
        XCTAssertNil(plain.accessibilityElements)
        let untouched = photo(caption: "At the lake", isEdited: false)
        XCTAssertEqual(untouched.accessibilityElements?.count, 1)
    }

    /// A tap on the mark waits for nothing of its bubble: the taps of the text view under it wait for the mark's, which
    /// takes only a touch no word has. The recognizers of the log do not wait for it.
    func testTheTapsOfTheWordsWaitForTheMarkAndThoseOfTheLogDoNot() throws {
        let cell = text("Ok")
        let mark = try XCTUnwrap(cell.editedMark)
        let tap = try XCTUnwrap(cell.contentView.gestureRecognizers?.first { $0.delegate === mark })
        let words = try XCTUnwrap(textView(in: cell))
        let ofWords = UITapGestureRecognizer()
        words.addGestureRecognizer(ofWords)
        XCTAssertTrue(mark.gestureRecognizer(tap, shouldBeRequiredToFailBy: ofWords))
        let table = UITableView()
        let ofLog = UITapGestureRecognizer()
        table.addGestureRecognizer(ofLog)
        XCTAssertFalse(mark.gestureRecognizer(tap, shouldBeRequiredToFailBy: ofLog))
        withExtendedLifetime(table) {}
    }

    // MARK: - Helpers

    private func textModel(_ words: String, isOutgoing: Bool, isEdited: Bool) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = words
        model.timeText = "9:41"
        model.isOutgoing = isOutgoing
        model.status = isOutgoing ? .delivered : .none
        model.edited = isEdited
        return model
    }

    private func text(_ words: String, isOutgoing: Bool = true, isEdited: Bool = true,
                      _ fill: (AirEntryTextCellModel) -> Void = { _ in }) -> AirEntryTextCell {
        let model = textModel(words, isOutgoing: isOutgoing, isEdited: isEdited)
        fill(model)
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        cell.delegate = screen
        layoutAsTheLogDoes(cell)
        return cell
    }

    /// A text of theirs whose last word is `ending` and stands over "edited": once a line is too long for the meta beside
    /// it, the meta goes under its end.
    private func textEnding(in ending: String, _ fill: (AirEntryTextCellModel) -> Void) throws -> AirEntryTextCell {
        for count in 1...80 {
            let cell = text(String(repeating: "i", count: count) + " " + ending, isOutgoing: false, fill)
            let touch = try XCTUnwrap(cell.editedMark?.touchRect)
            let under = try glyphs(of: ending, in: cell).map { $0.intersection(touch) }
            if under.contains(where: { $0.width > 8 && $0.height > 8 }) {
                return cell
            }
        }
        return try XCTUnwrap(nil, "\(ending) stands over \"edited\" at no length of the line")
    }

    private func photo(caption: String, isEdited: Bool = true) -> ChatOutgoingFileCell {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.jpg", bytes: 3_140, uti: "public.jpeg")
        model.delivered = true
        model.previewSize = CGSize(width: 400, height: 300)
        model.caption = caption
        model.captionEdited = isEdited
        let cell = ChatOutgoingFileCell()
        cell.setupWithTheme(theme, model: model)
        cell.delegate = screen
        layoutAsTheLogDoes(cell)
        return cell
    }

    private func album(caption: String) -> ChatAlbumCell {
        let model = fileEntry(ChatAlbumCellModel(), state: .done, name: "IMG_1.jpg", bytes: 2_400_000, uti: "public.jpeg")
        model.incoming = false
        model.tiles = (0..<2).map { index in
            var tile = MediaAlbumTileModel()
            tile.messageId = "item-\(index)"
            tile.state = .done
            tile.openHandle = {}
            return tile
        }
        model.holds = MediaAlbum.title(count: 2, videos: 0, language: "en")
        model.count = 2
        model.caption = caption
        model.captionEdited = true
        let cell = ChatAlbumCell()
        cell.setupWithTheme(theme, model: model)
        cell.delegate = screen
        layoutAsTheLogDoes(cell)
        return cell
    }

    /// Whether the mark takes a touch that comes down at `point` of the row, on what is there.
    private func taken(_ point: CGPoint, by mark: AirEditedMark, in cell: UITableViewCell) -> Bool {
        return mark.takes(point, on: cell.hitTest(cell.convert(point, from: cell.contentView), with: nil))
    }

    /// Of the points of the mark's target, those in `areas` of the row are not the mark's, and the others are; near an edge
    /// of an area (6 points, the room a link and a chip keep around them) it may go either way.
    private func assertKept(_ areas: [CGRect], in cell: ChatMovableDateCell, _ what: String,
                            file: StaticString = #filePath, line: UInt = #line) throws {
        let mark = try XCTUnwrap(cell.editedMark, what, file: file, line: line)
        let touch = try XCTUnwrap(mark.touchRect, what, file: file, line: line)
        var kept = 0
        var taken = 0
        for x in stride(from: touch.minX + 0.5, to: touch.maxX, by: 2) {
            for y in stride(from: touch.minY + 0.5, to: touch.maxY, by: 2) {
                let point = CGPoint(x: x, y: y)
                let isTaken = self.taken(point, by: mark, in: cell)
                if areas.contains(where: { $0.insetBy(dx: 1, dy: 1).contains(point) }) {
                    XCTAssertFalse(isTaken, "\(what) gave its tap at \(point) to the mark", file: file, line: line)
                    kept += 1
                }
                else if !areas.contains(where: { $0.insetBy(dx: -6, dy: -6).contains(point) }) {
                    XCTAssertTrue(isTaken, "\(what) took the tap of the mark at \(point)", file: file, line: line)
                    taken += 1
                }
            }
        }
        XCTAssertGreaterThan(kept, 0, "\(what) does not stand under the target: \(areas), \(touch)", file: file, line: line)
        XCTAssertGreaterThan(taken, 0, "\(what) covers the target", file: file, line: line)
    }

    /// Where `words` of the entry are drawn, a rectangle a line, in the row.
    private func glyphs(of words: String, in cell: AirEntryTextCell) throws -> [CGRect] {
        let view = try XCTUnwrap(textView(in: cell))
        let place = ((view.text ?? "") as NSString).range(of: words)
        let start = try XCTUnwrap(view.position(from: view.beginningOfDocument, offset: place.location))
        let end = try XCTUnwrap(view.position(from: start, offset: place.length))
        return view.selectionRects(for: try XCTUnwrap(view.textRange(from: start, to: end)))
            .compactMap { ($0 as? UITextSelectionRect)?.rect }
            .filter { $0.width > 1 }
            .map { cell.contentView.convert($0, from: view) }
    }

    private func textView(in cell: AirEntryTextCell) -> UITextView? {
        return cell.bubbleView.subviews.lazy.compactMap { $0 as? UITextView }.first
    }

    /// The columns where `label` draws the characters of `range`, in its own coordinates: they alone are drawn.
    private func inkColumns(of range: NSRange, in label: UILabel) -> ClosedRange<CGFloat>? {
        let whole = label.attributedText
        defer {
            label.attributedText = whole
        }
        let words = NSMutableAttributedString(string: label.text ?? "",
                                              attributes: [.font: label.font, .foregroundColor: UIColor.clear])
        words.addAttribute(.foregroundColor, value: UIColor.black, range: range)
        label.attributedText = words
        return drawnColumns(label.bounds) { _ in label.drawText(in: label.bounds) }
    }
}

/// The sheet of the history (AirEditHistoryController) over histories of the tests' own: what its lines say and copy, its
/// links, and when it closes.
final class AirEditHistorySheetTests: SnapshotBaseTest {
    private let now = AirEditHistoryPictures.now
    private var window: UIWindow?
    private var kept: [AnyObject] = []
    private var directories: [URL] = []

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// Each line under its moment, as the line under the menu of a message writes one; the first words say Original; a line
    /// for what was not kept.
    func testEachLineSaysWhenItsWordsWereWritten() throws {
        let today = now.addingTimeInterval(-3_600)
        let yesterday = now.addingTimeInterval(-86_400)
        let sheet = AirEditHistoryController(history: EditHistory(now: "Now", written: today, versions: [
            EditHistory.Version(place: 1, text: "First", written: now.addingTimeInterval(-9 * 86_400), isFirst: true),
            EditHistory.Version(place: 3, text: "Before", written: yesterday, isFirst: false),
        ]), now: now)
        sheet.loadViewIfNeeded()
        XCTAssertEqual(sheet.shownTitle, "Edit history")
        func moment(_ date: Date) -> String {
            return ChatMessageMenuFooter.moment(date, now: now, calendar: Calendar.current, locale: AppLanguage.locale)
        }
        XCTAssertEqual((0..<4).map { sheet.said(at: $0) }, [
            moment(today), moment(yesterday), "Some versions in between were not kept.",
            "Original, " + moment(now.addingTimeInterval(-9 * 86_400)),
        ])
        XCTAssertTrue(sheet.said(at: 0).hasPrefix("today at "), sheet.said(at: 0))
        XCTAssertTrue(sheet.said(at: 1).hasPrefix("yesterday at "), sheet.said(at: 1))

        let kept = AirEditHistoryController(history: EditHistory(now: "Now", written: today, versions: []), now: now)
        kept.loadViewIfNeeded()
        XCTAssertEqual(kept.said(at: 1), "Earlier versions of this message were not kept on this device.")
    }

    /// The words of a version are drawn as a bubble draws them: the same faces, sizes and styles, letter by letter, with
    /// their links; without the emoji the rules hide.
    func testTheWordsAreDrawnAsTheirBubbleDrewThem() throws {
        let words = "**Bring** the `map`, _not_ ~the old~ one: https://khandaq.org/map "
            + "\u{1F3F3}\u{FE0F}\u{200D}\u{1F308}ok\n> as agreed"
        let model = AirEntryTextCellModel()
        model.message = words
        model.timeText = "9:41"
        let bubble = AirEntryTextCell()
        bubble.setupWithTheme(theme, model: model)
        let drawn = try XCTUnwrap(bubble.bubbleView.subviews.lazy.compactMap { $0 as? UITextView }.first?.attributedText)

        let sheet = try open(EditHistory(now: words, written: now, versions: []))
        let shown = try XCTUnwrap(try cell(at: 0, of: sheet).wordsView.attributedText)
        XCTAssertFalse(shown.string.contains("\u{1F308}"))
        XCTAssertTrue(drawn.string.hasPrefix(shown.string), "\(drawn.string)\n\(shown.string)")
        for at in 0..<shown.length {
            let ours = shown.attributes(at: at, effectiveRange: nil)
            let theirs = drawn.attributes(at: at, effectiveRange: nil)
            XCTAssertEqual((ours[.font] as? UIFont)?.fontName, (theirs[.font] as? UIFont)?.fontName, "\(at)")
            XCTAssertEqual((ours[.font] as? UIFont)?.pointSize, (theirs[.font] as? UIFont)?.pointSize, "\(at)")
            for style in [NSAttributedString.Key.obliqueness, .strikethroughStyle] {
                XCTAssertEqual(ours[style] as? NSNumber, theirs[style] as? NSNumber, "\(at)")
            }
            XCTAssertEqual(ours[.link] as? URL, theirs[.link] as? URL, "\(at)")
        }
        let link = (shown.string as NSString).range(of: "https://khandaq.org/map")
        XCTAssertNotNil(shown.attribute(.link, at: link.location, effectiveRange: nil))

        let hidden = try open(EditHistory(now: "\u{1F3F3}\u{FE0F}\u{200D}\u{1F308}", written: now, versions: []))
        XCTAssertEqual(try cell(at: 0, of: hidden).wordsView.text, String(localized: "air_emoji_hidden"))
    }

    /// A long press on the words of a line copies them whole, as they are written, and a toast says so; so does Copy
    /// Text of a screen reader. A press beside the words, or on a line without any, copies nothing.
    func testALongPressCopiesTheWordsOfItsLineWhole() throws {
        let long = String(repeating: "**The** tenth line of a long story. ", count: 60) + "The end"
        let sheet = try open(EditHistory(now: "Short now", written: now, versions: [
            EditHistory.Version(place: 1, text: long, written: now, isFirst: false),
        ]))
        let name = UIPasteboard.Name("khandaq.tests.edit-history.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: name, create: true))
        let before = AppPasteboard.current
        AppPasteboard.current = pasteboard
        defer {
            AppPasteboard.current = before
            UIPasteboard.remove(withName: pasteboard.name)
        }
        func press(_ row: Int, at place: (AirEditHistoryCell) -> CGPoint) throws {
            pasteboard.string = "untouched"
            let line = try cell(at: row, of: sheet)
            let point = sheet.list.convert(place(line), from: line.contentView)
            sheet.perform(NSSelectorFromString("pressed:"), with: SheetPress(at: point))
        }
        XCTAssertTrue((sheet.list.gestureRecognizers ?? []).contains {
            ($0 as? UILongPressGestureRecognizer)?.minimumPressDuration == 0.4 && $0.isEnabled
        }, "the lines take no long press")

        try press(1) { CGPoint(x: $0.wordsView.frame.midX, y: $0.wordsView.frame.minY + 30) }
        XCTAssertEqual(pasteboard.string, long)
        XCTAssertNotNil(label("Copied to clipboard", in: sheet.view), "nothing says that the words were copied")
        try press(0) { CGPoint(x: $0.wordsView.frame.midX, y: $0.wordsView.frame.midY) }
        XCTAssertEqual(pasteboard.string, "Short now")
        try press(0) { CGPoint(x: $0.saidLabel.frame.midX, y: $0.saidLabel.frame.midY) }
        XCTAssertEqual(pasteboard.string, "untouched", "a press on the moment copied")
        try press(2) { CGPoint(x: $0.saidLabel.frame.midX, y: $0.saidLabel.frame.midY) }
        XCTAssertEqual(pasteboard.string, "untouched", "a press on a line without words copied")

        let action = try XCTUnwrap(try cell(at: 1, of: sheet).wordsView.accessibilityCustomActions?.first)
        XCTAssertEqual(action.name, String(localized: "chat_copy_text_action"))
        XCTAssertTrue(action.actionHandler?(action) ?? false)
        XCTAssertEqual(pasteboard.string, long)
    }

    /// Every version stands whole, however long, and the list scrolls to its end under the title.
    func testALongHistoryIsWholeAndScrolls() throws {
        let versions = (1...20).map {
            EditHistory.Version(place: $0, text: String(repeating: "Line \($0) of the story. ", count: 40), written: now,
                                isFirst: $0 == 1)
        }
        let sheet = try open(EditHistory(now: "Now", written: now, versions: versions))
        XCTAssertEqual(sheet.list.numberOfRows(inSection: 0), 21)
        sheet.list.scrollToRow(at: IndexPath(row: 20, section: 0), at: .bottom, animated: false)
        sheet.list.layoutIfNeeded()
        let last = try cell(at: 20, of: sheet)
        XCTAssertTrue(last.saidLabel.text?.hasPrefix("Original, ") ?? false)
        let words = last.wordsView
        let needed = words.sizeThatFits(CGSize(width: words.bounds.width, height: .greatestFiniteMagnitude)).height
        XCTAssertGreaterThanOrEqual(words.bounds.height, needed - 0.5, "the words are cut")
        XCTAssertGreaterThanOrEqual(last.contentView.bounds.height, words.frame.maxY - 0.5)
        let bottom = sheet.list.convert(words.bounds, from: words).maxY - sheet.list.contentOffset.y
        XCTAssertLessThanOrEqual(bottom, sheet.list.bounds.height + 0.5, "the end of the list does not come into view")
    }

    /// The size of the text changes while the sheet is up: the words are drawn anew in it, and no line is cut.
    func testTheLinesFollowTheSizeOfTheText() throws {
        let words = "Bring the big carpet, the dates and the tea. We meet at the old gate, by the tree."
        let sheet = AirEditHistoryController(history: EditHistory(now: words, written: now, versions: []), now: now)
        let root = try show(UIViewController())
        root.addChildViewController(sheet)
        sheet.view.frame = root.view.bounds
        root.view.addSubview(sheet.view)
        sheet.didMove(toParentViewController: root)
        root.view.layoutIfNeeded()
        let usual = try cell(at: 0, of: sheet)
        let height = usual.bounds.height
        let size = try XCTUnwrap(font(of: usual.wordsView)).pointSize

        let largest = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
        root.setOverrideTraitCollection(largest, forChildViewController: sheet)
        root.view.layoutIfNeeded()
        let large = try cell(at: 0, of: sheet)
        XCTAssertGreaterThan(try XCTUnwrap(font(of: large.wordsView)).pointSize, size * 1.5)
        XCTAssertGreaterThan(large.bounds.height, height * 2)
        let needed = large.wordsView.sizeThatFits(CGSize(width: large.wordsView.bounds.width,
                                                         height: .greatestFiniteMagnitude)).height
        XCTAssertGreaterThanOrEqual(large.wordsView.bounds.height, needed - 0.5, "the words are cut")
    }

    /// The title stands where the reading starts, here and in the other sheets as tall as what they hold: who reacted
    /// with its names, Create with its rows, and the note under the card of a question. Each measures its words before
    /// it comes into its window. With Arabic picked in the app on a phone in English UIKit gives the views their
    /// direction only there, and leaves a label measured before at the left. The hand of the tests that gives the
    /// direction in UIKit's place (TestViewDirection) turns such a label too, so the side it says is asked as well.
    func testTheTitleOfASheetStandsWhereTheReadingStarts() throws {
        let before = [TestViewDirection.views, TestViewDirection.tables]
        defer {
            TestViewDirection.views = before[0]
            TestViewDirection.tables = before[1]
        }
        let face = AirReactionFace(actor: "1A5A", name: "Amina", isYou: false, style: .person(initials: "A", tone: 1),
                                   photo: nil)
        for rightToLeft in [true, false] {
            TestViewDirection.views = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            TestViewDirection.tables = TestViewDirection.views
            let create = AirCreateSheetController(actions: [
                AirCreateSheetController.Action(title: "New contact", icon: "user-plus", identifier: "contact") {},
                AirCreateSheetController.Action(title: "New group", icon: "users", identifier: "group") {},
            ])
            let block = AirConfirm.card(title: "Block Yusuf?", message: nil, verb: "Block", note: "Yusuf is not told.") {}
            let sheets: [([String], UIViewController)] = [
                (["Edit history"], AirEditHistoryController(history: AirEditHistoryPictures.english, now: now)),
                (["Who reacted", "Amina"], AirWhoReactedController(rows: [AirWhoReactedController.Row(face: face, emoji: "👍")])),
                (["Create", "New contact", "New group"], create),
                (["Yusuf is not told."], block),
            ]
            for (lines, sheet) in sheets {
                let root = try show(UIViewController())
                root.present(sheet, animated: false)
                waitFor("\(lines) is up") { sheet.view.window != nil && !sheet.isBeingPresented }
                sheet.view.layoutIfNeeded()
                for words in lines {
                    let line = try XCTUnwrap(label(words, in: sheet.view), words)
                    XCTAssertEqual(line.textAlignment, rightToLeft ? .right : .left, words)
                    let drawn = try XCTUnwrap(drawnColumns(line.bounds) { line.layer.render(in: $0) }, words)
                    XCTAssertGreaterThan(line.bounds.width, drawn.upperBound - drawn.lowerBound + 100, words)
                    if rightToLeft {
                        XCTAssertEqual(drawn.upperBound, line.bounds.maxX, accuracy: 3, words)
                    }
                    else {
                        XCTAssertEqual(drawn.lowerBound, line.bounds.minX, accuracy: 3, words)
                    }
                }
                root.dismiss(animated: false)
                waitFor("\(lines) is closed") { root.presentedViewController == nil }
            }
        }
    }

    /// A link opens as it does from a bubble; one the app itself opens takes the sheet away first, or the sheet would
    /// stand over what it opens. A long press on a link is a copy, never the menu of the link.
    func testALinkOpensAsItDoesFromABubble() throws {
        let root = try show(UIViewController())
        let sheet = AirEditHistoryController(history: EditHistory(now: "tox:1A5A https://khandaq.org", written: now,
                                                                  versions: []), now: now)
        var opened: [URL] = []
        sheet.openURL = {
            XCTAssertNil(root.presentedViewController, "the sheet stands over what the link opens")
            opened.append($0)
        }
        root.present(sheet, animated: false)
        waitFor("the sheet is up") { sheet.view.window != nil && !sheet.isBeingPresented }
        let view = try cell(at: 0, of: sheet).wordsView
        func taps(_ address: String, _ interaction: UITextItemInteraction) throws -> Bool {
            return sheet.textView(view, shouldInteractWith: try XCTUnwrap(URL(string: address)),
                                  in: NSRange(location: 0, length: 1), interaction: interaction)
        }
        XCTAssertTrue(try taps("https://khandaq.org", .invokeDefaultAction))
        for address in ["https://khandaq.org", "tox:1A5A", "khandaq://u/1A5A"] {
            XCTAssertFalse(try taps(address, .preview), address)
        }
        run(for: 0.3)
        XCTAssertTrue(root.presentedViewController === sheet)
        XCTAssertTrue(opened.isEmpty)

        XCTAssertFalse(try taps("tox:1A5A", .invokeDefaultAction))
        waitFor("the link opens once the sheet went") { !opened.isEmpty }
        XCTAssertEqual(opened.map { $0.absoluteString }, ["tox:1A5A"])
    }

    /// The sheet closes when its message goes, with whatever stands over it, and one whose message went before the sheet
    /// was up closes once it is.
    func testTheSheetClosesWhenItsMessageGoes() throws {
        let (realmManager, message) = try storedMessage()
        let other = try storedText("Another", in: realmManager)
        let root = try show(UIViewController())
        let sheet = try XCTUnwrap(AirEditHistoryController(message: message))
        root.present(sheet, animated: false)
        waitFor("the sheet is up") { sheet.view.window != nil && !sheet.isBeingPresented }

        delete(other, in: realmManager)
        run(for: 0.3)
        XCTAssertTrue(root.presentedViewController === sheet, "the sheet closed with another message")
        delete(message, in: realmManager)
        waitFor("the sheet closes") { root.presentedViewController == nil }

        let gone = try storedText("Gone already", in: realmManager)
        try write(in: realmManager) {
            gone.applyEdit(withText: "Gone", editedAt: 60)
        }
        let late = try XCTUnwrap(AirEditHistoryController(message: gone))
        delete(gone, in: realmManager)
        run(for: 0.3)
        XCTAssertNil(AirEditHistoryController(message: gone), "a message that is gone has no history")
        root.present(late, animated: false)
        waitFor("the late sheet closes") { root.presentedViewController == nil && late.view.window == nil }
    }

    func testAMessageNobodyEditedHasNoSheet() throws {
        let (realmManager, _) = try storedMessage()
        XCTAssertNil(AirEditHistoryController(message: try storedText("As it was", in: realmManager)))
    }

    // MARK: - Helpers

    /// The sheet of `history` over a screen, laid out.
    private func open(_ history: EditHistory) throws -> AirEditHistoryController {
        let sheet = AirEditHistoryController(history: history, now: now)
        kept.append(sheet)
        try show(sheet)
        return sheet
    }

    @discardableResult
    private func show<Screen: UIViewController>(_ screen: Screen) throws -> Screen {
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        self.window?.isHidden = true
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 700)
        window.rootViewController = screen
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        return screen
    }

    private func cell(at row: Int, of sheet: AirEditHistoryController) throws -> AirEditHistoryCell {
        let indexPath = IndexPath(row: row, section: 0)
        if sheet.list.cellForRow(at: indexPath) == nil {
            sheet.list.scrollToRow(at: indexPath, at: .top, animated: false)
            sheet.list.layoutIfNeeded()
        }
        let cell = try XCTUnwrap(sheet.list.cellForRow(at: indexPath) as? AirEditHistoryCell, "no line at \(row)")
        cell.layoutIfNeeded()
        return cell
    }

    private func font(of view: UITextView) -> UIFont? {
        return view.attributedText.attribute(.font, at: 0, effectiveRange: nil) as? UIFont
    }

    private func label(_ text: String, in view: UIView) -> UILabel? {
        if let label = view as? UILabel, label.text == text {
            return label
        }
        return view.subviews.lazy.compactMap { self.label(text, in: $0) }.first
    }

    /// A database of the test's own with an edited text.
    private func storedMessage() throws -> (OCTRealmManager, OCTMessageAbstract) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("edit-sheet-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        kept.append(realmManager)
        let message = try storedText("The words before", in: realmManager)
        try write(in: realmManager) {
            message.applyEdit(withText: "The words now", editedAt: 60)
        }
        return (realmManager, message)
    }

    private func storedText(_ words: String, in realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = 1
        message.messageText = text
        realmManager.add(message)
        return message
    }

    private func write(in realmManager: OCTRealmManager, _ change: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    private func delete(_ message: OCTMessageAbstract, in realmManager: OCTRealmManager) {
        realmManager.delete(message)
    }

    private func run(for seconds: TimeInterval) {
        let ran = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            ran.fulfill()
        }
        wait(for: [ran], timeout: seconds + 30)
    }

    private func waitFor(_ what: String, _ condition: () -> Bool, file: StaticString = #filePath, line: UInt = #line) {
        let bound = Date().addingTimeInterval(15)
        while !condition(), Date() < bound {
            run(for: 0.02)
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }
}

/// The pictures of the sheet: a history with formatted words, a link and a gap in the light and in the dark, one in Arabic
/// from the right, and one whose first words were not kept.
final class AirEditHistorySnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        super.tearDown()
    }

    func testAHistory() {
        verify(AirEditHistoryPictures.english, style: .light, identifier: "light")
        verify(AirEditHistoryPictures.english, style: .dark, identifier: "dark")
    }

    func testAHistoryInArabic() {
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)))
        verify(AirEditHistoryPictures.arabic, style: .light, rightToLeft: true, height: 276, identifier: "right-to-left")
    }

    func testAMessageEditedBeforeThisVersion() {
        verify(AirEditHistoryPictures.notKept, style: .light, height: 156, identifier: "light")
    }

    private func verify(_ history: EditHistory, style: UIUserInterfaceStyle, rightToLeft: Bool = false,
                        height: CGFloat = 424, identifier: String,
                        file: StaticString = #filePath, line: UInt = #line) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: height))
        window.overrideUserInterfaceStyle = style
        windows.append(window)
        let sheet = AirEditHistoryController(history: history, now: AirEditHistoryPictures.now)
        window.rootViewController = sheet
        window.isHidden = false
        let view: UIView = sheet.view
        view.frame = window.bounds
        // The screen of the simulator gives the window its insets, or none, by the window's size and the system; a sheet
        // has none on top.
        for _ in 0..<2 {
            view.layoutIfNeeded()
            let given = view.safeAreaInsets
            let extra = sheet.additionalSafeAreaInsets
            sheet.additionalSafeAreaInsets = UIEdgeInsets(top: extra.top - given.top, left: extra.left - given.left,
                                                          bottom: extra.bottom - given.bottom,
                                                          right: extra.right - given.right)
        }
        XCTAssertEqual(view.safeAreaInsets, .zero, identifier, file: file, line: line)
        if rightToLeft {
            // The list first, for the side its words start from, then the lines it made.
            view.forceRightToLeft()
            view.layoutIfNeeded()
            view.forceRightToLeft()
            sheet.list.reloadData()
        }
        view.setNeedsLayout()
        view.layoutIfNeeded()
        FBSnapshotVerifyView(view, identifier: identifier, file: file, line: line)
    }
}

/// The histories the tests of the sheet show, at moments of the device's own clock and time zone.
private enum AirEditHistoryPictures {
    /// 15:32 on 21 December 2026.
    static let now = at(day: 21, 15, 32)

    static let english = EditHistory(
        now: "**Bring the big carpet**, the dates and the tea. The way is here: https://khandaq.org/map",
        written: at(day: 21, 15, 20), versions: [
            EditHistory.Version(place: 1, text: "Bring the carpet", written: at(day: 19, 9, 5), isFirst: true),
            EditHistory.Version(place: 4, text: "Bring the carpet and the dates\n> as last year",
                                written: at(day: 20, 18, 41), isFirst: false),
            EditHistory.Version(place: 5, text: "Bring the big carpet, the dates and the tea. We meet at the old gate, "
                                    + "by the tree, and go from there together once everybody has come.",
                                written: at(day: 21, 7, 0), isFirst: false),
        ])

    static let arabic = EditHistory(
        now: "أحضروا **السجادة الكبيرة** والتمر والشاي", written: at(day: 21, 15, 20), versions: [
            EditHistory.Version(place: 1, text: "أحضروا السجادة", written: at(day: 20, 9, 5), isFirst: true),
            EditHistory.Version(place: 3, text: "Bring the carpet", written: at(day: 20, 18, 41), isFirst: false),
        ])

    static let notKept = EditHistory(now: "See you at eight", written: at(day: 20, 18, 41), versions: [])

    private static func at(day: Int, _ hour: Int, _ minute: Int) -> Date {
        let parts = DateComponents(year: 2026, month: 12, day: day, hour: hour, minute: minute)
        return Calendar.current.date(from: parts) ?? Date(timeIntervalSince1970: 0)
    }
}

/// The columns of `area` that `draw` puts anything in; nil when it draws nothing.
private func drawnColumns(_ area: CGRect, _ draw: (CGContext) -> Void) -> ClosedRange<CGFloat>? {
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    format.opaque = false
    let image = UIGraphicsImageRenderer(bounds: area, format: format).image { draw($0.cgContext) }
    guard let picture = image.cgImage, let data = picture.dataProvider?.data, let bytes = CFDataGetBytePtr(data) else {
        return nil
    }
    let bytesPerPixel = picture.bitsPerPixel / 8
    let columns = (0..<picture.width).filter { x in
        (0..<picture.height).contains { y in
            let pixel = bytes + y * picture.bytesPerRow + x * bytesPerPixel
            return (0..<bytesPerPixel).contains { pixel[$0] != 0 }
        }
    }
    guard let first = columns.first, let last = columns.last else {
        return nil
    }
    return CGFloat(first)...CGFloat(last + 1)
}

// MARK: - Stand-ins

/// A screen that keeps the entries whose "edited" was tapped.
private final class EditedTaps: ChatMovableDateCellDelegate {
    private(set) var cells: [ChatMovableDateCell] = []

    func chatMovableDateCellEditedTapped(_ cell: ChatMovableDateCell) {
        cells.append(cell)
    }

    func chatMovableDateCellCopyPressed(_ cell: ChatMovableDateCell) {}
    func chatMovableDateCellDeletePressed(_ cell: ChatMovableDateCell) {}
    func chatMovableDateCellMorePressed(_ cell: ChatMovableDateCell) {}
    func chatMovableDateCellReplyPressed(_ cell: ChatMovableDateCell) {}
}

/// A long press held down at a point of the list, as its recognizer hands it to the sheet.
private final class SheetPress: UILongPressGestureRecognizer {
    private let point: CGPoint

    init(at point: CGPoint) {
        self.point = point
        super.init(target: nil, action: nil)
    }

    override var state: UIGestureRecognizer.State {
        get {
            return .began
        }
        set {}
    }

    override func location(in view: UIView?) -> CGPoint {
        return point
    }
}

extension ChatMovableDateCell {
    /// The mark "edited" of the entry, found by the tap it has on the row (AirEditedMark.install).
    var editedMark: AirEditedMark? {
        return (contentView.gestureRecognizers ?? []).lazy.compactMap { $0.delegate as? AirEditedMark }.first
    }

    /// The meta of a text, a file or an album.
    fileprivate var shownMeta: AirEntryMeta? {
        return (self as? AirEntryTextCell)?.meta ?? (self as? ChatGenericFileCell)?.entry.meta
    }
}

private extension CGRect {
    var middle: CGPoint {
        return CGPoint(x: midX, y: midY)
    }
}
