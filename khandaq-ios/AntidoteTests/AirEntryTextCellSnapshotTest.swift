// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
@testable import Antidote

/// KHANDAQ (owner, 01.12.2026, bubbles): a text message of a conversation as the log draws it: the bubble on its author's
/// side, its corners by its place in the run, the parts in it, and at the end of its last line the time and the status mark
/// of our own messages. Each in the light and in the dark, in a left-to-right row and in a right-to-left one.
class AirEntryTextCellSnapshotTest: CellSnapshotTest {
    func testIncomingRunStartUnderTheDayMark() {
        let model = entry("Salam! Are we still on for tonight?", time: "9:41")
        model.dateSeparator = String(localized: "air_day_today")
        model.runPlace = AirBubbleRunPlace(joinsAbove: false, joinsBelow: true)
        verify(model)
    }

    func testIncomingUnderTheDayAndTheUnreadMark() {
        let model = entry("The gate opens at noon.", time: "9:41")
        model.dateSeparator = String(localized: "air_day_today")
        model.unreadSeparator = true
        verify(model)
    }

    func testIncomingInTheMiddleOfItsRun() {
        let model = entry("I can bring the map of the route.", time: "9:42")
        model.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)
        verify(model)
    }

    func testOutgoingAtTheEndOfItsRun() {
        let model = entry("And the tea.", time: "9:43", status: .seen)
        model.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)
        verify(model)
    }

    func testOutgoingInTransit() {
        verify(entry("See you at the gate at 19:30.", time: "9:44", status: .transit))
    }

    func testOutgoingSent() {
        verify(entry("I will bring tea.", time: "9:45", status: .sent))
    }

    func testOutgoingDelivered() {
        verify(entry("Done.", time: "9:46", status: .delivered))
    }

    func testLongEditedMessageWrapsInItsColumn() {
        let text = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris."
        let model = entry(text, time: "12:22", status: .delivered)
        model.edited = true
        verify(model)
    }

    func testOutgoingNotSent() {
        verify(entry("Done.", time: "9:46", status: .failed))
    }

    /// KHANDAQ (tester 21.11, 8255): an entry of another member of a group, alone in its run: the name in its bubble and
    /// the member's tile beside it, level with its bottom, as in Telegram.
    func testGroupEntryOfAnotherMemberAloneInItsRun() {
        let model = groupEntry("Salam! Are we still on?", time: "9:41", showsTile: true)
        model.authorText = "Amina"
        model.authorColor = AirTone.color(at: 2)
        verify(model)
    }

    /// The entries of a run before its last keep the column of the tile empty: the bubbles of the run stand in one line.
    func testGroupEntryInsideARunKeepsTheColumnOfTheTile() {
        let model = groupEntry("I can bring the map of the route.", time: "9:42", showsTile: false)
        model.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)
        verify(model)
    }

    /// The last entry of a run of several: the tile without the name, level with the bottom of its bubble.
    func testGroupEntryClosingARunHasTheTileBesideItsLastLine() {
        let text = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore."
        let model = groupEntry(text, time: "9:43", showsTile: true)
        model.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)
        verify(model)
    }

    /// Another member's message that mentions you has a fill of its own, the name it mentions a step bolder.
    func testAMessageThatMentionsYouHasTheFillOfAMention() {
        let model = groupEntry("@Isa, can you open the gate?", time: "9:43", showsTile: true)
        model.authorText = "Amina"
        model.authorColor = AirTone.color(at: 2)
        model.mentionsYou = true
        model.mentions = [GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "Isa")]
        verify(model)
    }

    /// A private message in the feed of a group: the private fill, the lock and who sees it, on either side.
    func testPrivateMessagesOfAGroup() {
        let theirs = groupEntry("Meet at the back door.", time: "9:44", showsTile: true)
        theirs.authorText = "Amina"
        theirs.authorColor = AirTone.color(at: 2)
        theirs.privateNote = "Only you and Amina see this"
        verify(theirs, named: "theirs")
        let ours = entry("I will be there.", time: "9:45", status: .delivered)
        ours.privateNote = "Only you and Amina see this"
        verify(ours, named: "ours")
    }

    /// One to three emoji stand without a bubble, the time on a service plate under them; in a group with the name over
    /// them and the tile beside.
    func testLargeEmoji() {
        verify(entry("👍🏽🎉", time: "9:46", status: .seen), named: "ours")
        let theirs = groupEntry("🕋", time: "9:47", showsTile: true)
        theirs.authorText = "Amina"
        theirs.authorColor = AirTone.color(at: 2)
        verify(theirs, named: "theirs")
    }

    /// A forwarded message: "Forwarded from" on a line of its own over the words.
    func testAForwardedMessage() {
        verify(entry(MessageReplyHelper.forwardMark + "Forwarded from Amina\nThe gate opens at noon.", time: "9:48"))
    }

    /// What a search found is lit in the bubble.
    func testWhatASearchFoundIsLit() {
        let model = entry("The gate opens at noon.", time: "9:49", status: .delivered)
        model.searchHighlight = "gate"
        verify(model)
    }

    /// An entry whose author's signing key went stale (KQ-03): not named, with the tile of an author nobody confirmed,
    /// a question mark in a dashed frame (it was an empty square, owner 28.11). KHANDAQ (owner, 28.11.2026): no line
    /// under the text says so any more.
    func testGroupEntryOfAnUnconfirmedAuthorHasTheQuestionTile() {
        let model = groupEntry("The gate is open now.", time: "9:44", showsTile: true, style: .unconfirmed)
        model.authorText = String(localized: "air_group_author_unconfirmed")
        model.authorColor = KQColor.ink2
        verify(model)
    }

    /// KHANDAQ (owner, 28.11.2026): two lines whose last one is short: the time ends it at the far edge.
    func testATwoLineTextEndsItsShortLastLineWithTheTime() {
        verify(entry("We will meet at the old gate of the city, by the fountain, as before.", time: "9:48"))
    }

    /// A last line the words fill: the time takes a line of its own under it, at the far edge.
    func testATextWhoseLastLineIsFullHasTheTimeOnALineOfItsOwn() {
        verify(entry(AirEntryMetaTests.fullLine(), time: "9:49"))
    }

    /// Arabic in a left-to-right row ends at the right edge, so its time stands on a line of its own; in a
    /// right-to-left row (the second image) it ends at the left, beside its time.
    func testArabicTextEndsWithItsTimeOnTheSideItEnds() {
        verify(entry("السلام عليكم، هل ما زلنا على موعد الليلة؟", time: "9:50"))
    }

    func testAReplyQuotesItsMessageOverTheText() {
        let model = entry("Yes, after maghrib.", time: "9:51", status: .delivered)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Are we still on for Thursday?"
        model.replyMeta = meta
        verify(model)
    }

    /// KHANDAQ (28.11.2026, groups-2811 SPEC item 1): a reply of ours, edited: the quote stays over the new words, and
    /// "edited" stands before the time.
    func testAnEditedReplyKeepsItsQuoteOverTheNewWords() {
        let model = entry("At the gate, by the old tree.", time: "9:53", status: .delivered)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Where do we meet after maghrib?"
        model.replyMeta = meta
        model.edited = true
        verify(model)
    }

    /// A reply to your own message is named in the tone of "You", one to a person whose key is known in their tone, one to
    /// nobody known in the meta ink of the bubble.
    func testAReplyToYourOwnMessageIsNamedInYourTone() {
        let model = entry("Thank you!", time: "9:52")
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Isa"
        meta.localSenderName = String(localized: "air_you")
        meta.previewText = "I will bring the map of the route."
        model.replyMeta = meta
        verify(model)
    }

    /// KHANDAQ (28.11.2026, the tap on a quote): the message a tap on a quote brings up lights up: its bubble has the
    /// selected fill (owner, 01.12.2026, bubbles; it was a layer of the accent over the row); here as it stands for its
    /// 1.2 s when motion is reduced.
    func testTheMessageATapOnAQuoteBringsUpLightsUp() {
        verify(entry("Are we still on for Thursday?", time: "9:50", status: .delivered)) { cell in
            UIView.performWithoutAnimation {
                AirBubbleLight.glow(on: cell)
            }
        }
    }

    /// KHANDAQ (redesign v2, C03): the reactions stand inside the bubble, the first piece of its meta, before the time
    /// and our mark (AirReactionsInBubbleTests).
    func testTheReactionsStandInTheBubbleBeforeTheTime() {
        let chips = [AirReactionChip(emoji: "❤️", count: 2, own: true), AirReactionChip(emoji: "👍", count: 1, own: false)]
        let theirs = entry("The tickets are booked.", time: "9:52")
        theirs.reactionChips = chips
        verify(theirs, named: "theirs")
        let ours = entry("Yes", time: "9:53", status: .seen)
        ours.reactionChips = chips
        verify(ours, named: "ours")
    }

    /// A place another member sent: its map with the pin on the place, and its coordinates under the map in grey
    /// caption type, the map's caption (they stood in body type like a message, owner 28.11).
    func testGroupLocationHasItsPinnedMapAndItsCoordinatesUnderIt() {
        // A place of its own: a map MapKit makes for a place another test shows would stand in for its map there.
        let model = groupEntry("39.92077, 32.85411", time: "9:47", showsTile: true)
        model.authorText = "Bilal"
        model.authorColor = AirTone.color(at: 4)
        model.locationLatitude = 39.92077
        model.locationLongitude = 32.85411
        let key = ChatBaseTextCell.mapSnapshotKey(latitude: 39.92077, longitude: 32.85411)
        verify(model) { cell in
            cell.applyLocationMapSnapshot(self.pinnedMap(), forKey: key)
        }
    }
}

private extension AirEntryTextCellSnapshotTest {
    /// A stand-in for the snapshot of the map (MapKit draws none here): two streets on a plain ground, the pin on
    /// its middle as ChatBaseTextCell.makeMapSnapshot draws it on the place.
    func pinnedMap() -> UIImage {
        let size = CGSize(width: 260, height: 120)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 3
        let ground = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(red: 0.90, green: 0.91, blue: 0.87, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 72, width: size.width, height: 9))
            context.fill(CGRect(x: 152, y: 0, width: 9, height: size.height))
        }
        return ChatBaseTextCell.drawPin(on: ground, at: CGPoint(x: size.width / 2, y: size.height / 2))
    }

    func entry(_ text: String, time: String, status: AirEntryStatus = .none) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = time
        model.status = status
        model.isOutgoing = status != .none
        return model
    }

    /// The entry in a left-to-right row, then in a right-to-left one, in the light and in the dark, each laid out as the log
    /// lays it out, on the ground of the log. The row turns before its setup, as an Arabic phone has it (AppLanguage): where
    /// the bubble and the time go depends on the direction.
    func verify(_ model: AirEntryTextCellModel, named name: String = "", after setup: (AirEntryTextCell) -> Void = { _ in }) {
        for (style, rightToLeft) in [(UIUserInterfaceStyle.light, false), (.light, true), (.dark, false), (.dark, true)] {
            let cell = AirEntryTextCell()
            if rightToLeft {
                cell.forceRightToLeft()
            }
            cell.setupWithTheme(theme, model: model)
            setup(cell)
            let words = [name, rightToLeft ? "right-to-left" : "normal", style == .dark ? "dark" : ""].filter { !$0.isEmpty }
            verifyOnTheLog(cell, style: style, identifier: words.joined(separator: "-"))
        }
    }

    /// An entry of another member as the group controllers make it (ChatGroupController.configureGroupEntry).
    func groupEntry(_ text: String, time: String, showsTile: Bool,
                    style: AirTileView.Style = .person(initials: "A", tone: 2)) -> AirEntryTextCellModel {
        let model = entry(text, time: time)
        model.authorTile = AirAuthorTile(style: style, shows: showsTile, onTap: nil)
        return model
    }
}

/// KHANDAQ (owner, 28.11.2026, and 01.12.2026, bubbles): the time, with the mark of our own entries, ends the last line of
/// a text at the end edge of its bubble when that line leaves room for it, or stands on a line of its own under the text, at
/// the same edge. The bubble hugs its words and its time. A file or a call has its time beside the bottom of its body.
class AirEntryMetaTests: CellSnapshotTest {
    static let rowWidth: CGFloat = 320
    /// The widest bubble of a row of 320 points, and its words.
    static let widest = AirBubbleMetrics.widestBubble(column: rowWidth, margin: AirBubbleMetrics.margin(tablet: false), category: .large)
    static let widestWords = widest - 2 * AirBubbleMetrics.paddingX

    /// One line of words, nearly as wide as the words of a bubble in a row of 320 points may be, that leaves less room after
    /// it than the time ("9:49") and its gap need: the time cannot end it.
    static func fullLine(time: String = "9:49") -> String {
        let column = widestWords
        let meta = AirEntryMeta()
        meta.show(time: time, edited: false)
        let room = AirBubbleMetrics.metaGap + meta.intrinsicContentSize.width
        let font = KQFont.font(.body)
        func width(_ text: String) -> CGFloat {
            return (text as NSString).size(withAttributes: [.font: font]).width
        }
        let words = ["Salam,", "we", "are", "at", "the", "old", "gate", "by", "the", "fountain", "of", "the", "city"]
        var line = ""
        for word in words {
            let longer = line.isEmpty ? word : line + " " + word
            guard width(longer) <= column - 1 else {
                break
            }
            line = longer
        }
        // The last word grows until the room after the line is too small for the time.
        while column - width(line) >= room - 1 && width(line + "s") <= column - 1 {
            line += "s"
        }
        return line
    }

    /// Another's bubble stands at the start margin, ours at the end margin, each as wide as its words and its time.
    func testABubbleStandsAtItsSideAsWideAsItsWordsAndItsTime() throws {
        let theirs = textCell(entry("Done.", time: "9:46"))
        let theirBubble = frame(of: try XCTUnwrap(theirs.bubbleView), in: theirs)
        XCTAssertEqual(theirBubble.minX, AirBubbleMetrics.margin(tablet: false), accuracy: 0.5)
        let words = ("Done." as NSString).size(withAttributes: [.font: KQFont.font(.body)]).width
        let room = AirBubbleMetrics.metaGap + theirs.meta.intrinsicContentSize.width
        XCTAssertEqual(theirBubble.width, words + room + 24, accuracy: 2, "the bubble does not hug its words and its time")

        let ours = textCell(entry("Done.", time: "9:46", status: .delivered))
        let ourBubble = frame(of: try XCTUnwrap(ours.bubbleView), in: ours)
        XCTAssertEqual(ourBubble.maxX, AirEntryMetaTests.rowWidth - AirBubbleMetrics.margin(tablet: false), accuracy: 0.5)
        XCTAssertEqual(ourBubble.width - theirBubble.width, KQSpace.x4 + KQSize.mark, accuracy: 1, "our mark")

        let arabic = textCell(entry("مرحبا", time: "9:46", status: .delivered), rightToLeft: true)
        XCTAssertEqual(frame(of: try XCTUnwrap(arabic.bubbleView), in: arabic).minX, AirBubbleMetrics.margin(tablet: false),
                       accuracy: 0.5)
    }

    func testTheTimeEndsTheLastLineWhenTheLineLeavesItRoom() throws {
        let cell = textCell(entry("Done.", time: "9:46", status: .delivered))
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 1, "the time took a line of its own beside a short word")
        let meta = frame(of: cell.meta, in: cell)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(meta.maxX, bubble.maxX - 12, accuracy: 0.5, "the time stands at the end edge")
        XCTAssertEqual(try timeBaseline(in: cell), try lastBaseline(in: cell), accuracy: 1, "the time stands on the line of the text")
        XCTAssertFalse(cell.mark.isHidden)
        XCTAssertGreaterThanOrEqual(frame(of: cell.mark, in: cell).minX, frame(of: cell.meta.timeLabel, in: cell).maxX,
                                    "our mark follows the time")
    }

    func testTheTimeTakesALineOfItsOwnUnderAFullLastLine() throws {
        let cell = textCell(entry(AirEntryMetaTests.fullLine(), time: "9:49"))
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2, "the words of a full line and the time on a line under them")
        let meta = frame(of: cell.meta, in: cell)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, lines[0].maxY - 0.5, "the time stands under the words")
        assertMeta(meta, standsIn: lines[1])
        XCTAssertEqual(meta.maxX, bubble.maxX - 12, accuracy: 0.5)
        XCTAssertLessThanOrEqual(meta.maxY, bubble.maxY - 8 + 0.5, "the row is measured with the time")
        XCTAssertLessThanOrEqual(bubble.width, AirEntryMetaTests.widest + 0.5)
    }

    /// A long text wraps at the widest a bubble may be, 0.94 of the row between its margins (redesign v2), and no line
    /// of it is cut.
    func testALongTextWrapsInTheWidestBubble() throws {
        let text = (1...40).map { "word\($0)" }.joined(separator: " ")
        let cell = textCell(entry(text, time: "9:49", status: .sent))
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertLessThanOrEqual(bubble.width, 278)
        XCTAssertGreaterThan(bubble.width, 200)
        let view = try textView(in: cell)
        XCTAssertEqual(view.sizeThatFits(CGSize(width: view.bounds.width, height: CGFloat.greatestFiniteMagnitude)).height,
                       view.bounds.height, accuracy: 1, "the text view is not as tall as its text")
    }

    /// Arabic in a left-to-right row stands at the right of its bubble, where it starts, and ends at its left: the time, at
    /// the right edge, takes the next line.
    func testArabicInALeftToRightRowHasItsTimeOnALineOfItsOwn() throws {
        let cell = textCell(entry("مرحبا بكم جميعا", time: "9:50"))
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(bubble.minX, AirBubbleMetrics.margin(tablet: false), accuracy: 0.5,
                       "the bubble stands by its author, whatever it says")
        XCTAssertEqual(try line(of: "مرحبا بكم جميعا", in: cell).maxX, bubble.maxX - 12, accuracy: 1, "the words stand at the right")
        let meta = frame(of: cell.meta, in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, lines[0].maxY - 0.5)
        assertMeta(meta, standsIn: lines[1])
        XCTAssertEqual(meta.maxX, bubble.maxX - 12, accuracy: 0.5)
    }

    func testArabicInARightToLeftRowEndsWithItsTimeAtTheLeft() throws {
        let cell = textCell(entry("مرحبا", time: "9:50"), rightToLeft: true)
        XCTAssertEqual(try lineRects(in: cell).count, 1)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(bubble.maxX, AirEntryMetaTests.rowWidth - AirBubbleMetrics.margin(tablet: false), accuracy: 0.5,
                       "another's bubble starts at the right")
        XCTAssertEqual(try line(of: "مرحبا", in: cell).maxX, bubble.maxX - 12, accuracy: 1, "the Arabic words start at the right edge")
        XCTAssertEqual(frame(of: cell.meta, in: cell).minX, bubble.minX + 12, accuracy: 0.5, "the time stands at the left edge")
        XCTAssertEqual(try timeBaseline(in: cell), try lastBaseline(in: cell), accuracy: 1)
    }

    func testEnglishInARightToLeftRowHasItsTimeOnALineOfItsOwnAtTheLeft() throws {
        let cell = textCell(entry("Done, thank you.", time: "9:46"), rightToLeft: true)
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(try line(of: "Done, thank you.", in: cell).minX, bubble.minX + 12, accuracy: 1, "English starts at the left edge")
        let meta = frame(of: cell.meta, in: cell)
        XCTAssertEqual(meta.minX, bubble.minX + 12, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(meta.minY, lines[0].maxY - 0.5)
        assertMeta(meta, standsIn: lines[1])
    }

    /// Emoji have no direction of their own: they run as the interface does, and the time ends their line. Four of them are
    /// a message like any other.
    func testEmojiInARightToLeftRowEndWithTheirTimeAtTheLeft() throws {
        let cell = textCell(entry("👍🏽🎉👍🏽🎉", time: "9:53"), rightToLeft: true)
        XCTAssertEqual(try lineRects(in: cell).count, 1)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(try line(of: "👍🏽🎉👍🏽🎉", in: cell).maxX, bubble.maxX - 12, accuracy: 1)
        XCTAssertEqual(frame(of: cell.meta, in: cell).minX, bubble.minX + 12, accuracy: 0.5)
        XCTAssertEqual(try timeBaseline(in: cell), try lastBaseline(in: cell), accuracy: 1)
    }

    /// Figures are read left to right in every language: the coordinates of a place or a phone number keep their
    /// order in an Arabic interface, start at the left and have the time under them, as English does.
    func testFiguresKeepTheirOrderInARightToLeftRow() throws {
        let coordinates = "39.92077, 32.85411"
        let cell = textCell(entry(coordinates, time: "9:56"), rightToLeft: true)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(try line(of: coordinates, in: cell).minX, bubble.minX + 12, accuracy: 1)
        let view = try textView(in: cell)
        let first = view.layoutManager.location(forGlyphAt: view.layoutManager.glyphIndexForCharacter(at: 0)).x
        let last = view.layoutManager.location(forGlyphAt: view.layoutManager.glyphIndexForCharacter(at: coordinates.utf16.count - 1)).x
        XCTAssertLessThan(first, last, "the first figure stands at the left")
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 2)
        assertMeta(frame(of: cell.meta, in: cell), standsIn: lines[1])
        XCTAssertEqual(frame(of: cell.meta, in: cell).minX, bubble.minX + 12, accuracy: 0.5)

        let english = textCell(entry("15:30", time: "9:57"))
        XCTAssertEqual(try lineRects(in: english).count, 1, "in a left-to-right row the time ends the line of figures")
    }

    /// Each paragraph of a message stands by its own direction; the time follows the last one.
    func testEachParagraphStandsByItsOwnDirection() throws {
        let cell = textCell(entry("Salam to all of you\nمرحبا بكم", time: "9:54"))
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(try line(of: "Salam to all of you", in: cell).minX, bubble.minX + 12, accuracy: 1)
        XCTAssertEqual(try line(of: "مرحبا بكم", in: cell).maxX, bubble.maxX - 12, accuracy: 1)
        let lines = try lineRects(in: cell)
        XCTAssertEqual(lines.count, 3, "the English line, the Arabic line and the time under it")
        assertMeta(frame(of: cell.meta, in: cell), standsIn: lines[2])

        let english = textCell(entry("مرحبا\nSee you", time: "9:55"))
        XCTAssertEqual(try lineRects(in: english).count, 2, "the time ends the English line")
        XCTAssertEqual(try timeBaseline(in: english), try lastBaseline(in: english), accuracy: 1)
    }

    /// "edited" left its row under the text: it stands before the time, as Telegram has it.
    func testEditedStandsBeforeTheTime() throws {
        let model = entry("Done.", time: "9:46")
        model.edited = true
        let cell = textCell(model)
        let edited = String(localized: "message_edited_marker")
        XCTAssertEqual(cell.meta.timeLabel.text, edited + " 9:46")
        let bubble = try XCTUnwrap(cell.bubbleView)
        let rows = labels(in: bubble).filter { !$0.isHidden && $0.text == edited }
        XCTAssertTrue(rows.isEmpty, "a row of its own still says edited")
        XCTAssertEqual(try lineRects(in: cell).count, 1)
    }

    /// The room kept for the time is not part of the text: what is copied, said and set again is the message.
    func testTheTextKeepsNoTraceOfTheRoomForTheTime() throws {
        let message = "Salam, see you soon"
        let cell = textCell(entry(message, time: "9:41"))
        let bubble = try XCTUnwrap(cell.bubbleView)
        XCTAssertEqual(bubble.text, message)
        XCTAssertEqual(bubble.attributedText?.string, message)

        // The log draws the row again: one room, not two.
        cell.setupWithTheme(theme, model: entry(message, time: "9:42"))
        layoutAsTheLogDoes(cell)
        XCTAssertEqual(bubble.text, message)
        let raw = try XCTUnwrap(textView(in: cell).attributedText?.string)
        XCTAssertEqual(raw, message + "\u{200B}\u{FFFC}")
        XCTAssertEqual(try lineRects(in: cell).count, 1)
    }

    /// A row of another member of a group: the bubble after the column of the tile, the tile at the margin.
    func testAGroupEntryKeepsTheColumnOfTheTile() throws {
        let model = entry("Salam!", time: "9:41")
        model.authorTile = AirAuthorTile(style: .person(initials: "A", tone: 2), shows: true, onTap: nil)
        let cell = textCell(model)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(frame(of: cell.authorTile, in: cell).minX, 12, accuracy: 0.5)
        XCTAssertEqual(bubble.minX, 12 + KQSize.tileSender + KQSpace.x8, accuracy: 0.5)
        XCTAssertEqual(frame(of: cell.meta, in: cell).maxX, bubble.maxX - 12, accuracy: 0.5)

        let turned = textCell(model, rightToLeft: true)
        XCTAssertEqual(frame(of: turned.authorTile, in: turned).maxX, AirEntryMetaTests.rowWidth - 12, accuracy: 0.5)
        XCTAssertEqual(frame(of: try XCTUnwrap(turned.bubbleView), in: turned).maxX,
                       AirEntryMetaTests.rowWidth - 12 - KQSize.tileSender - KQSpace.x8, accuracy: 0.5)
    }

    /// KHANDAQ (redesign v2, C05, #1826): the time of a file ends the line of its type and size, on that line's baseline
    /// (AirBubbleBodySize.metaLine); it stood level with the bottom of the file.
    func testAFileHasItsTimeBesideItsLowestLine() throws {
        let cell = ChatOutgoingFileCell()
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done)
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        let bubble = frame(of: cell.bubbleView, in: cell)
        let meta = frame(of: cell.entry.meta, in: cell)
        let row = frame(of: cell.fileRow, in: cell)
        XCTAssertEqual(bubble.maxX, AirEntryMetaTests.rowWidth - AirBubbleMetrics.margin(tablet: false), accuracy: 0.5,
                       "ours stands at the end")
        XCTAssertEqual(row.minX, bubble.minX + 12, accuracy: 0.5)
        XCTAssertEqual(meta.maxX, bubble.maxX - 12, accuracy: 0.5)
        // The size as the app writes it (AirByteSize): what it says is not this test's matter.
        let size = try XCTUnwrap(labels(in: cell.fileRow).first { $0.text == model.fileSize && model.fileSize?.isEmpty == false })
        XCTAssertEqual(meta.minY + cell.entry.meta.firstBaselineOffset, AirEntryMetaTests.baseline(of: size, in: cell), accuracy: 1,
                       "the time stands on the line of the type and size")
        XCTAssertLessThanOrEqual(meta.maxY, row.maxY + 0.5)
        XCTAssertLessThanOrEqual(frame(of: size, in: cell).maxX, meta.minX - AirBubbleMetrics.metaGap + 0.5, "the size runs under the time")
        XCTAssertEqual(cell.entry.timeLabel.text, "9:41")
        XCTAssertEqual(cell.entry.meta.ground, .bubble(.own))
    }

    /// A row of actions that leaves the time no room has it on a line of its own.
    func testTheTimeOfAFileThatLeavesItNoRoomStandsUnderIt() throws {
        let cell = ChatOutgoingFileCell()
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .loading)
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell, width: 200)
        let meta = frame(of: cell.entry.meta, in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, frame(of: cell.fileRow, in: cell).maxY - 0.5)
        XCTAssertEqual(meta.maxX, frame(of: cell.bubbleView, in: cell).maxX - 12, accuracy: 0.5)
    }

    /// The time of a picture with nothing under it is on a plate over it; with a caption it ends the caption. KHANDAQ
    /// (redesign v2, docs/MEDIA-BOX.md section 4): the photo stands 4 in from its bubble's edges and the caption 10 in;
    /// the photo filled its bubble and the caption stood 12 in.
    func testTheTimeOfAPictureIsOverItUnlessACaptionHoldsIt() throws {
        let cell = ChatOutgoingFileCell()
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.jpg", bytes: 3_140, uti: "public.jpeg")
        model.delivered = true
        model.previewSize = CGSize(width: 400, height: 300)
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        let bubble = frame(of: cell.bubbleView, in: cell)
        let photo = frame(of: cell.loadingView, in: cell)
        XCTAssertEqual(photo, bubble.insetBy(dx: 4, dy: 4), "a photo stands 4 in from its bubble's edges")
        var meta = frame(of: cell.entry.meta, in: cell)
        XCTAssertEqual(cell.entry.meta.ground, .picture)
        XCTAssertEqual(meta.maxX, photo.maxX - 6, accuracy: 0.5)
        XCTAssertEqual(meta.maxY, photo.maxY - 6, accuracy: 0.5)

        model.caption = "The gate"
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        XCTAssertEqual(cell.entry.meta.ground, .bubble(.own))
        meta = frame(of: cell.entry.meta, in: cell)
        XCTAssertGreaterThanOrEqual(meta.minY, frame(of: cell.loadingView, in: cell).maxY)
        XCTAssertEqual(meta.maxX, frame(of: cell.bubbleView, in: cell).maxX - 10, accuracy: 0.5)

        model.caption = nil
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        XCTAssertEqual(cell.entry.meta.ground, .picture, "the caption of the row before")
        XCTAssertTrue(cell.bubbleView.subviews.compactMap { $0 as? UITextView }.allSatisfy { $0.isHidden }, "an empty caption takes the taps of the photo")
    }

    /// A call stands on the side of who called, with its time beside its words.
    func testACallStandsOnTheSideOfWhoCalled() {
        let ours = ChatOutgoingCallCellModel()
        ours.timeText = "9:41"
        let theirs = ChatIncomingCallCellModel()
        theirs.timeText = "9:42"
        let sides: [(AirCallEntryCell, ChatMovableDateCellModel, Bool)] = [(ChatOutgoingCallCell(), ours, true), (ChatIncomingCallCell(), theirs, false)]
        for (cell, model, atEnd) in sides {
            cell.setupWithTheme(theme, model: model)
            layoutAsTheLogDoes(cell)
            let bubble = frame(of: cell.bubbleView, in: cell)
            XCTAssertEqual(atEnd ? AirEntryMetaTests.rowWidth - bubble.maxX : bubble.minX, AirBubbleMetrics.margin(tablet: false),
                           accuracy: 0.5)
            XCTAssertEqual(cell.bubbleView.fill, atEnd ? .own : .other)
        }
    }

    /// KHANDAQ (redesign v2, C03): the reactions of a file stand in its meta, beside its lowest line where they fit.
    func testTheTimeOfAFileStandsBesideItsLowestLineWithItsReactions() throws {
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done)
        model.reactionChips = [AirReactionChip(emoji: "👍", count: 1, own: false)]
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        let meta = frame(of: cell.entry.meta, in: cell)
        XCTAssertFalse(cell.reactionsView.isHidden)
        XCTAssertTrue(cell.reactionsView.superview === cell.entry.meta)
        // KHANDAQ (#1826): on the line of the type and size, as the time of a file alone; it stood level with the row's
        // bottom.
        let size = try XCTUnwrap(labels(in: cell.fileRow).first { $0.text == model.fileSize && model.fileSize?.isEmpty == false })
        XCTAssertEqual(meta.minY + cell.entry.meta.firstBaselineOffset, AirEntryMetaTests.baseline(of: size, in: cell), accuracy: 1)
        XCTAssertLessThanOrEqual(meta.maxY, frame(of: cell.bubbleView, in: cell).maxY - AirBubbleMetrics.paddingY + 0.5)
    }
}

private extension AirEntryMetaTests {
    /// The baseline of a one-line label as it stands in `view`: its words in the middle of its height.
    static func baseline(of label: UILabel, in view: UIView) -> CGFloat {
        let shown = label.convert(label.bounds, to: view)
        let words = ceil(label.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)).height)
        return shown.minY + (shown.height - words) / 2 + label.font.ascender
    }

    func entry(_ text: String, time: String, status: AirEntryStatus = .none) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = time
        model.status = status
        model.isOutgoing = status != .none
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

    func frame(of view: UIView, in cell: UITableViewCell) -> CGRect {
        return view.convert(view.bounds, to: cell.contentView)
    }

    func labels(in view: UIView) -> [UILabel] {
        return view.subviews.flatMap { ($0 as? UILabel).map { [$0] } ?? labels(in: $0) }
    }

    func textView(in cell: AirEntryTextCell) throws -> UITextView {
        let bubble = try XCTUnwrap(cell.bubbleView)
        return try XCTUnwrap(bubble.subviews.compactMap { $0 as? UITextView }.first)
    }

    /// The lines of the text, in the row, as the text system laid them out.
    func lineRects(in cell: AirEntryTextCell) throws -> [CGRect] {
        let view = try textView(in: cell)
        let layout = view.layoutManager
        layout.ensureLayout(for: view.textContainer)
        var lines = [CGRect]()
        layout.enumerateLineFragments(forGlyphRange: NSRange(location: 0, length: layout.numberOfGlyphs)) { rect, _, _, _, _ in
            let inView = rect.offsetBy(dx: view.textContainerInset.left, dy: view.textContainerInset.top)
            lines.append(view.convert(inView, to: cell.contentView))
        }
        return lines
    }

    /// How far the line of the words `part` of the message goes, its words and marks, in the row. (The bounding rect
    /// of Arabic glyphs is far wider than the glyphs.)
    func line(of part: String, in cell: AirEntryTextCell) throws -> CGRect {
        let view = try textView(in: cell)
        let layout = view.layoutManager
        layout.ensureLayout(for: view.textContainer)
        let message = try XCTUnwrap(cell.bubbleView.text) as NSString
        let range = message.range(of: part)
        XCTAssertNotEqual(range.location, NSNotFound)
        let glyph = layout.glyphIndexForCharacter(at: range.location)
        let used = layout.lineFragmentUsedRect(forGlyphAt: glyph, effectiveRange: nil)
        let inView = used.offsetBy(dx: view.textContainerInset.left, dy: view.textContainerInset.top)
        return view.convert(inView, to: cell.contentView)
    }

    /// The time on a line of its own stands within that line, which the text keeps as tall as the time.
    func assertMeta(_ meta: CGRect, standsIn line: CGRect, file: StaticString = #filePath, line number: UInt = #line) {
        XCTAssertGreaterThanOrEqual(meta.minY, line.minY - 0.5, "the time stands in its line", file: file, line: number)
        XCTAssertLessThanOrEqual(meta.maxY, line.maxY + 0.5, "the time stands in its line", file: file, line: number)
    }

    /// The baseline of the text's last line, in the row: of its last character, not of the room kept after it for
    /// the time (whose location TextKit gives at its bottom).
    func lastBaseline(in cell: AirEntryTextCell) throws -> CGFloat {
        let view = try textView(in: cell)
        let layout = view.layoutManager
        layout.ensureLayout(for: view.textContainer)
        let message = try XCTUnwrap(cell.bubbleView.text) as NSString
        XCTAssertGreaterThan(message.length, 0)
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

/// KHANDAQ (tester 21.11, 8255): the tile of another member beside their entries in a group, Telegram-like. It
/// opens the member as their name does, takes a finger around it to a touch target, never the bubble beside it, and
/// keeps the bubbles of a run in one column whether it shows or not. Your own entries and the conversation with one
/// person have no column for it.
class AirAuthorTileTests: CellSnapshotTest {
    func testTheTileOfAnotherMemberTakesATapAndLeavesTheTextItsOwn() throws {
        var opened: [UIView] = []
        let cell = textCell(entry(showsTile: true) { opened.append($0) })
        let tile = cell.authorTile
        let bounds = tile.bounds

        XCTAssertFalse(tile.isHidden)
        XCTAssertEqual(bounds.size, CGSize(width: KQSize.tileSender, height: KQSize.tileSender))
        XCTAssertTrue(hit(cell, tile, CGPoint(x: bounds.midX, y: bounds.midY)) === tile, "the tile")
        XCTAssertTrue(hit(cell, tile, CGPoint(x: bounds.maxX + 3, y: bounds.midY)) === tile, "the room after the tile")
        let text = try XCTUnwrap(cell.bubbleView)
        let textStart = text.convert(text.bounds, to: tile).minX
        XCTAssertFalse(hit(cell, tile, CGPoint(x: textStart + 1, y: bounds.midY)) === tile, "the text beside the tile")
        XCTAssertGreaterThanOrEqual(tile.touchRect.width, KQSize.targetIos)

        tile.perform(Selector(("tapped")))
        XCTAssertEqual(opened.count, 1, "a tap opens the member")
        XCTAssertTrue(opened.first === tile, "the actions point at the tile")
    }

    func testATileWithoutATapIsAPicture() {
        let cell = textCell(entry(showsTile: true, tap: nil))
        let tile = cell.authorTile
        XCTAssertFalse(tile.isHidden)
        XCTAssertFalse(tile.acts)
        XCTAssertFalse(hit(cell, tile, CGPoint(x: tile.bounds.midX, y: tile.bounds.midY)) === tile)
    }

    /// While the log selects messages a tap on the tile selects its row, as on any other part of it.
    func testWhileTheLogSelectsMessagesTheTileLeavesTheTapToTheRow() {
        var opened = 0
        let cell = textCell(entry(showsTile: true) { _ in opened += 1 })
        let tile = cell.authorTile

        cell.setEditing(true, animated: false)
        cell.layoutIfNeeded()
        XCTAssertFalse(tile.acts)
        XCTAssertFalse(hit(cell, tile, CGPoint(x: tile.bounds.midX, y: tile.bounds.midY)) === tile)
        tile.perform(Selector(("tapped")))
        XCTAssertEqual(opened, 0)

        cell.setEditing(false, animated: false)
        cell.layoutIfNeeded()
        XCTAssertTrue(hit(cell, tile, CGPoint(x: tile.bounds.midX, y: tile.bounds.midY)) === tile)
    }

    /// VoiceOver passes the tile by: the entry says who wrote it, and the name over the first entry is the button.
    func testVoiceOverPassesTheTileBy() throws {
        let cell = textCell(entry(showsTile: true) { _ in })
        XCTAssertFalse(cell.authorTile.isAccessibilityElement)
        XCTAssertTrue(cell.isAccessibilityElement, "an entry without its name is one element, as before")
        XCTAssertEqual(cell.accessibilityLabel, NameDisplay.isolate("Amina") + ", 9:41")
    }

    /// The bubbles of a run stand in one column, whether their entry shows the tile or not; the name in the first one
    /// starts where its text does.
    func testTheBubblesOfARunStandInOneColumnBesideTheTile() throws {
        let first = textCell(entry(showsTile: false, author: "Amina"))
        let last = textCell(entry(showsTile: true, text: "Salam!"))
        let firstText = frame(of: try XCTUnwrap(first.bubbleView), in: first)
        let lastText = frame(of: try XCTUnwrap(last.bubbleView), in: last)
        let column = AirBubbleMetrics.margin(tablet: false) + KQSize.tileSender + KQSpace.x8

        XCTAssertEqual(firstText.minX, column, accuracy: 0.5)
        XCTAssertEqual(lastText.minX, column, accuracy: 0.5)
        XCTAssertTrue(first.authorTile.isHidden, "the first entry of a run of several keeps the column empty")
        let name = try XCTUnwrap(authorLabel(in: first))
        XCTAssertEqual(frame(of: name, in: first).minX, column + AirBubbleMetrics.paddingX, accuracy: 0.5)
        let tile = frame(of: last.authorTile, in: last)
        XCTAssertEqual(tile.maxX, lastText.minX - KQSpace.x8, accuracy: 0.5, "the tile stands before the bubble")
        XCTAssertEqual(tile.maxY, lastText.maxY, accuracy: 0.5, "the tile stands level with the bottom of the bubble")
        XCTAssertGreaterThanOrEqual(tile.minY, lastText.minY - 0.5, "a bubble of one line is lower than its tile")
        XCTAssertLessThanOrEqual(tile.maxY, last.bounds.maxY)
    }

    /// KHANDAQ (redesign v2, C03): the reactions of a bubble stand in it, and the tile stays level with its bottom.
    func testTheTileStandsLevelWithTheBubbleThatHoldsItsReactions() throws {
        let model = entry(showsTile: true)
        model.reactionChips = [AirReactionChip(emoji: "👍", count: 1, own: false)]
        let cell = textCell(model)
        let bubble = frame(of: try XCTUnwrap(cell.bubbleView), in: cell)
        XCTAssertEqual(frame(of: cell.authorTile, in: cell).maxY, bubble.maxY, accuracy: 0.5)
        let chips = frame(of: cell.bubbleView.reactionsView, in: cell)
        XCTAssertTrue(bubble.contains(chips), "the chips stand out of the bubble")
        let below = AirBubbleMetrics.rowInsets(cell.bubbleView.runPlace).bottom
        XCTAssertEqual(cell.contentView.bounds.height, bubble.maxY + below, accuracy: 1)
    }

    /// Your own entries in a group and the entries of a conversation with one person have no tile and no column for
    /// it, and a row drawn again for one of them (the log reuses its rows) loses the tile of the entry before.
    func testOwnAndOneToOneEntriesKeepTheirColumnAndAReusedRowForgetsTheTile() throws {
        var opened = 0
        let cell = textCell(entry(showsTile: true) { _ in opened += 1 })

        let ours = AirEntryTextCellModel()
        ours.message = "See you at the gate at 19:30."
        ours.timeText = "9:44"
        ours.isOutgoing = true
        ours.status = .sent
        cell.setupWithTheme(theme, model: ours)
        layoutAsTheLogDoes(cell)

        let tile = cell.authorTile
        XCTAssertTrue(tile.isHidden)
        XCTAssertFalse(tile.acts)
        XCTAssertFalse(hit(cell, tile, CGPoint(x: tile.bounds.midX, y: tile.bounds.midY)) === tile)
        tile.perform(Selector(("tapped")))
        XCTAssertEqual(opened, 0)
        XCTAssertEqual(frame(of: try XCTUnwrap(cell.bubbleView), in: cell).maxX,
                       AirEntryMetaTests.rowWidth - AirBubbleMetrics.margin(tablet: false), accuracy: 0.5)

        let theirs = AirEntryTextCellModel()
        theirs.message = "See you there."
        theirs.timeText = "9:45"
        cell.setupWithTheme(theme, model: theirs)
        layoutAsTheLogDoes(cell)
        XCTAssertTrue(tile.isHidden)
        XCTAssertEqual(frame(of: try XCTUnwrap(cell.bubbleView), in: cell).minX, AirBubbleMetrics.margin(tablet: false), accuracy: 0.5)
    }

    /// A file of another member keeps the same column and shows the same tile, which opens the member.
    func testAFileOfAnotherMemberHasTheTileToo() throws {
        var opened = 0
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done)
        model.authorText = "Bilal"
        model.authorTile = AirAuthorTile(style: .person(initials: "B", tone: 4), shows: true) { _ in
            opened += 1
        }
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        let tile = cell.entry.authorTile

        XCTAssertFalse(tile.isHidden)
        XCTAssertEqual(tile.style, .person(initials: "B", tone: 4))
        XCTAssertTrue(hit(cell, tile, CGPoint(x: tile.bounds.midX, y: tile.bounds.midY)) === tile)
        tile.perform(Selector(("tapped")))
        XCTAssertEqual(opened, 1)
        let column = AirBubbleMetrics.margin(tablet: false) + KQSize.tileSender + KQSpace.x8
        XCTAssertEqual(frame(of: cell.bubbleView, in: cell).minX, column, accuracy: 0.5)
        XCTAssertEqual(frame(of: cell.entry.authorLabel, in: cell).minX, column + 12, accuracy: 0.5)

        model.authorTile = nil
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        XCTAssertTrue(tile.isHidden, "a file of a conversation with one person has no tile")
        XCTAssertEqual(frame(of: cell.bubbleView, in: cell).minX, AirBubbleMetrics.margin(tablet: false), accuracy: 0.5)
    }

    /// A location of another member keeps its map in the column beside the tile, inside its row, on a narrow phone.
    func testALocationOfAnotherMemberKeepsItsMapBesideTheTile() throws {
        let model = entry(showsTile: true) { _ in }
        model.message = "21.42250, 39.82620"
        model.locationLatitude = 21.4225
        model.locationLongitude = 39.8262
        let cell = textCell(model)
        let bubble = try XCTUnwrap(cell.bubbleView)
        // The map tile is the only image view the bubble holds directly (ChatLocationRowLayoutTest).
        let map = try XCTUnwrap(bubble.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden },
                                "a location shows the place of its map")
        let mapFrame = frame(of: map, in: cell)

        XCTAssertGreaterThan(mapFrame.width, 0)
        XCTAssertGreaterThanOrEqual(mapFrame.minX, frame(of: cell.authorTile, in: cell).maxX + KQSpace.x8 - 0.5,
                                    "the map stands after the tile")
        XCTAssertTrue(cell.bounds.contains(mapFrame), "the map stays inside its row: \(mapFrame) in \(cell.bounds)")
        let bubbleFrame = frame(of: bubble, in: cell)
        // KHANDAQ (redesign v2, docs/MEDIA-BOX.md section 4): 4 in from its bubble's edges; it filled it from edge to edge.
        XCTAssertEqual(mapFrame.minX, bubbleFrame.minX + 4, accuracy: 0.5, "the map stands 4 in from its bubble's edges")
        XCTAssertEqual(mapFrame.maxX, bubbleFrame.maxX - 4, accuracy: 0.5)
        XCTAssertEqual(mapFrame.minY, bubbleFrame.minY + 4, accuracy: 0.5)
    }
}

private extension AirAuthorTileTests {
    func entry(showsTile: Bool, author: String? = nil, text: String = "Salam! Are we still on for tonight?",
               tap: ((UIView) -> Void)?) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = "9:41"
        model.authorText = author
        model.spokenAuthor = "Amina"
        model.authorColor = AirTone.color(at: 2)
        model.onAuthorTap = author == nil ? nil : tap
        model.authorTile = AirAuthorTile(style: .person(initials: "A", tone: 2), shows: showsTile, onTap: tap)
        return model
    }

    func entry(showsTile: Bool, author: String? = nil, text: String = "Salam! Are we still on for tonight?") -> AirEntryTextCellModel {
        return entry(showsTile: showsTile, author: author, text: text, tap: { _ in })
    }

    func textCell(_ model: AirEntryTextCellModel) -> AirEntryTextCell {
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        return cell
    }

    func authorLabel(in view: UIView) -> AirAuthorLabel? {
        for subview in view.subviews {
            if let label = subview as? AirAuthorLabel {
                return label
            }
            if let label = authorLabel(in: subview) {
                return label
            }
        }
        return nil
    }

    /// Where `view` stands in the row.
    func frame(of view: UIView, in cell: UITableViewCell) -> CGRect {
        return view.convert(view.bounds, to: cell.contentView)
    }

    /// What a finger at `point` of `view` touches in `cell`.
    func hit(_ cell: UITableViewCell, _ view: UIView, _ point: CGPoint) -> UIView? {
        return cell.hitTest(view.convert(point, to: cell), with: nil)
    }
}

/// KHANDAQ (0.2.58): the name in the first bubble of a run of another member of a group opens that member, as the
/// member's row in the dossier does. The touch takes the name, a margin to each side and the padding of the
/// bubble above it, never the message under it; VoiceOver has the name as a button after its entry.
class AirAuthorTapTests: CellSnapshotTest {
    func testTheNameOfAnotherMemberTakesATapAndLeavesTheMessageItsOwn() throws {
        var opened: [UIView] = []
        let cell = textCell(author: "Amina") { opened.append($0) }
        let label = try XCTUnwrap(authorLabel(in: cell))
        let name = label.nameRect

        XCTAssertTrue(hit(cell, label, CGPoint(x: name.midX, y: name.midY)) === label, "the name")
        XCTAssertTrue(hit(cell, label, CGPoint(x: name.midX, y: 1 - AirBubbleMetrics.paddingY)) === label, "the room above the name")
        XCTAssertTrue(hit(cell, label, CGPoint(x: name.maxX + AirAuthorLabel.touchMargin - 1, y: name.midY)) === label,
                      "the margin after the name")
        XCTAssertFalse(hit(cell, label, CGPoint(x: name.midX, y: label.bounds.maxY + 1)) === label, "the message under the name")
        XCTAssertFalse(hit(cell, label, CGPoint(x: label.touchRect.maxX + 4, y: name.midY)) === label, "the line after the name")
        XCTAssertGreaterThanOrEqual(label.touchRect.width, KQSize.targetIos)

        XCTAssertTrue(label.accessibilityActivate(), "a double tap on the name does nothing")
        XCTAssertEqual(opened.count, 1)
        XCTAssertTrue(opened.first === label, "the actions point at the name")
    }

    /// The entry's words begin with who wrote it.
    func testVoiceOverHasTheEntryThenTheNameAsAButton() throws {
        let cell = textCell(author: "Amina, moderator") { _ in }
        let label = try XCTUnwrap(authorLabel(in: cell))

        XCTAssertFalse(cell.isAccessibilityElement)
        let elements = try XCTUnwrap(cell.accessibilityElements)
        XCTAssertEqual(elements.count, 2)
        let entry = try XCTUnwrap(elements.first as? UIAccessibilityElement)
        XCTAssertEqual(entry.accessibilityLabel, cell.accessibilityLabel, "the entry says what the row said")
        XCTAssertEqual(cell.accessibilityLabel, NameDisplay.isolate("Amina, moderator") + ", 9:41")
        XCTAssertEqual(entry.accessibilityValue, cell.accessibilityValue)
        XCTAssertTrue(elements.last as? AirAuthorLabel === label)
        XCTAssertTrue(label.isAccessibilityElement)
        XCTAssertEqual(label.accessibilityLabel, "Amina, moderator")
        XCTAssertEqual(label.accessibilityHint, String(localized: "air_group_member_hint"))
        XCTAssertTrue(label.accessibilityTraits & UIAccessibilityTraitButton != 0, "the name is not read as a button")
    }

    func testWithoutATapTheNameIsSaidWithItsEntryAndTakesNoTouch() throws {
        let cell = textCell(author: "Amina", tap: nil)
        let label = try XCTUnwrap(authorLabel(in: cell))
        let name = label.nameRect

        XCTAssertFalse(hit(cell, label, CGPoint(x: name.midX, y: name.midY)) === label)
        XCTAssertTrue(cell.isAccessibilityElement)
        XCTAssertNil(cell.accessibilityElements)
        XCTAssertFalse(label.isAccessibilityElement)
        XCTAssertFalse(label.accessibilityActivate())
    }

    /// A row drawn again for another entry (the log reuses its rows) loses the tap of the one before.
    func testAReusedRowForgetsTheTapOfItsLastEntry() throws {
        var opened = 0
        let cell = textCell(author: "Amina") { _ in opened += 1 }
        let ours = entry(author: String(localized: "air_you"), tap: nil)
        ours.isOutgoing = true
        ours.status = .sent
        cell.setupWithTheme(theme, model: ours)
        layoutAsTheLogDoes(cell)
        let label = try XCTUnwrap(authorLabel(in: cell))
        let name = label.nameRect

        XCTAssertFalse(hit(cell, label, CGPoint(x: name.midX, y: name.midY)) === label)
        XCTAssertFalse(label.accessibilityActivate())
        XCTAssertEqual(opened, 0)
        XCTAssertTrue(cell.isAccessibilityElement)
    }

    /// While the log selects messages a tap on the name selects its row, as on any other part of it.
    func testWhileTheLogSelectsMessagesTheNameLeavesTheTapToTheRow() throws {
        var opened = 0
        let cell = textCell(author: "Amina") { _ in opened += 1 }
        let label = try XCTUnwrap(authorLabel(in: cell))

        cell.setEditing(true, animated: false)
        cell.layoutIfNeeded()
        let name = label.nameRect
        XCTAssertFalse(hit(cell, label, CGPoint(x: name.midX, y: name.midY)) === label)
        XCTAssertTrue(cell.isAccessibilityElement)
        XCTAssertFalse(label.accessibilityActivate())
        XCTAssertEqual(opened, 0)

        cell.setEditing(false, animated: false)
        cell.layoutIfNeeded()
        XCTAssertTrue(hit(cell, label, CGPoint(x: label.nameRect.midX, y: label.nameRect.midY)) === label)
    }

    func testTheNameOverAFileOfAnotherMemberIsAButtonToo() throws {
        var opened = 0
        let model = fileEntry(ChatIncomingFileCellModel(), state: .done)
        model.authorText = "Bilal"
        model.onAuthorTap = { _ in
            opened += 1
        }
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        let label = cell.entry.authorLabel
        let name = label.nameRect

        XCTAssertTrue(hit(cell, label, CGPoint(x: name.midX, y: name.midY)) === label)
        XCTAssertFalse(hit(cell, label, CGPoint(x: name.midX, y: label.bounds.maxY + 1)) === label, "the file under the name")
        let elements = try XCTUnwrap(cell.accessibilityElements)
        XCTAssertGreaterThanOrEqual(elements.count, 2)
        XCTAssertTrue(elements[1] as? AirAuthorLabel === label, "the name follows its entry")
        XCTAssertTrue(label.accessibilityActivate())
        XCTAssertEqual(opened, 1)
    }

    /// The touch is on the words wherever the label draws them: at the start of a left-to-right row and of a
    /// right-to-left one (Arabic), a name in either script.
    func testTheTouchCoversTheNameInBothDirections() throws {
        for (rightToLeft, name) in [(false, "Amina"), (false, "أمينة"), (true, "أمينة"), (true, "Amina")] {
            let cell = AirEntryTextCell()
            cell.setupWithTheme(theme, model: entry(author: name) { _ in })
            if rightToLeft {
                mirror(cell)
            }
            layoutAsTheLogDoes(cell)
            let label = try XCTUnwrap(authorLabel(in: cell))
            let ink = try XCTUnwrap(inkColumns(of: label), "\(name) draws nothing")
            let touch = label.touchRect
            let context = "\(name), right to left: \(rightToLeft), words at \(ink), touch at \(touch.minX)...\(touch.maxX)"
            XCTAssertLessThanOrEqual(touch.minX, ink.lowerBound, context)
            XCTAssertGreaterThanOrEqual(touch.maxX, ink.upperBound, context)
            XCTAssertLessThanOrEqual(touch.width, max(KQSize.targetIos, ink.upperBound - ink.lowerBound + 2 * AirAuthorLabel.touchMargin + 4),
                                     "the touch is the name's, not the row's: " + context)
        }
    }
}

private extension AirAuthorTapTests {
    func entry(author: String, text: String = "Salam! Are we still on for tonight?", tap: ((UIView) -> Void)?) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = "9:41"
        model.authorText = author
        model.spokenAuthor = author
        model.authorColor = AirTone.color(at: 2)
        model.onAuthorTap = tap
        return model
    }

    func textCell(author: String, tap: ((UIView) -> Void)?) -> AirEntryTextCell {
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: entry(author: author, tap: tap))
        layoutAsTheLogDoes(cell)
        return cell
    }

    func authorLabel(in view: UIView) -> AirAuthorLabel? {
        for subview in view.subviews {
            if let label = subview as? AirAuthorLabel {
                return label
            }
            if let label = authorLabel(in: subview) {
                return label
            }
        }
        return nil
    }

    /// What a finger at `point` of `label` touches in `cell`.
    func hit(_ cell: UITableViewCell, _ label: UIView, _ point: CGPoint) -> UIView? {
        return cell.hitTest(label.convert(point, to: cell), with: nil)
    }

    /// The row as an Arabic phone lays it out (AppLanguage turns every view right to left).
    func mirror(_ view: UIView) {
        view.semanticContentAttribute = .forceRightToLeft
        view.subviews.forEach { mirror($0) }
    }

    /// The columns where the label draws its words, in its own coordinates.
    func inkColumns(of label: UILabel) -> ClosedRange<CGFloat>? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        let image = UIGraphicsImageRenderer(bounds: label.bounds, format: format).image { _ in
            label.drawText(in: label.bounds)
        }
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
}

/// QA live 0.2.61: VoiceOver reads a transcript entry as one element, so the quote over a reply has to be
/// in what the entry says, or a reply is heard as a message of its own.
class AirEntrySpokenReplyTests: CellSnapshotTest {
    func testAReplySaysWhomAndWhatItAnswersBeforeItsOwnWords() {
        let model = AirEntryTextCellModel()
        model.message = "See you at the gate"
        model.timeText = "9:41"
        model.spokenAuthor = "Amina"
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Yusuf"
        meta.previewText = "Are we still on\nfor tonight?"
        model.replyMeta = meta
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        XCTAssertEqual(cell.accessibilityLabel, NameDisplay.isolate("Amina") + ", 9:41")
        XCTAssertEqual(cell.accessibilityValue,
                       "In reply to \(NameDisplay.isolate("Yusuf")), Are we still on for tonight?, See you at the gate")

        model.replyMeta = nil
        cell.setupWithTheme(theme, model: model)
        XCTAssertEqual(cell.accessibilityValue, "See you at the gate", "a message that answers nothing names no quote")
    }
}
