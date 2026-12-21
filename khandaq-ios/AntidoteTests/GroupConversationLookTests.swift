// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06, the kit's group conversation; Android since W1): the parts of a group's log after the kit, as
 Android draws them. The pinned line: the pin and the title (at 500) in the action colour, the words after the title on
 its line in the second ink, under it at the accessibility sizes. The quote in a bubble: the radius `field` 8 and the reply
 glyph (16) 4 before the name in the name's colour. The tile of the sender: 32 at 34 %. The name over a run: 4 over the
 words, the name alone shown, the role of a founder or a moderator heard by VoiceOver on the name's button.
 */
final class GroupConversationLookTests: CellSnapshotTest {
    private var windows: [UIWindow] = []

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        super.tearDown()
    }

    func testThePinnedLineIsTheKits() throws {
        let strip = shown(AirPinnedStripView(), width: 390)
        strip.configure(title: "Pinned Message 2 of 3", text: "Gear list")
        strip.layoutIfNeeded()
        let labels = allViews(in: strip).compactMap { $0 as? UILabel }
        let title = try XCTUnwrap(labels.first { $0.text == "Pinned Message 2 of 3" })
        let words = try XCTUnwrap(labels.first { $0.text == "Gear list" })
        XCTAssertEqual(title.textColor, KQColor.accent)
        XCTAssertEqual(title.font, KQFont.font(.caption, weight: 500))
        XCTAssertEqual(words.textColor, KQColor.ink2)
        XCTAssertEqual(words.font, KQFont.font(.caption, weight: 400))
        let pin = try XCTUnwrap(allViews(in: strip).compactMap { $0 as? UIImageView }.first { $0.image != nil && $0.tintColor == KQColor.accent },
                                "no pin in the action colour")
        XCTAssertEqual(pin.bounds.width, KQSize.iconSmall, accuracy: 0.5)
        XCTAssertEqual(pin.convert(pin.bounds, to: strip).minX, KQSpace.x12, accuracy: 0.5)
        XCTAssertEqual(pin.convert(pin.bounds, to: strip).midY, title.convert(title.bounds, to: strip).midY, accuracy: 1,
                       "the pin does not stand level with the title")

        // One line: the words after the title on its baseline, 6 after it.
        let titleFrame = title.convert(title.bounds, to: strip)
        let wordsFrame = words.convert(words.bounds, to: strip)
        XCTAssertEqual(wordsFrame.minX - titleFrame.maxX, KQSpace.x6, accuracy: 0.5)
        XCTAssertEqual(titleFrame.minY + title.font.ascender, wordsFrame.minY + words.font.ascender, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(strip.bounds.height, KQSize.targetIos)
        XCTAssertTrue(strip.closeButton.isDescendant(of: strip), "the cross went")
    }

    func testAtTheAccessibilitySizesTheWordsStandUnderTheTitle() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        let strip = AirPinnedStripView()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        window.traitOverrides.preferredContentSizeCategory = .accessibilityExtraLarge
        window.isHidden = false
        windows.append(window)
        window.addSubview(strip)
        strip.configure(title: "Pinned Message", text: "Gear list for the whole trip")
        lay(strip, width: 390)
        let labels = allViews(in: strip).compactMap { $0 as? UILabel }
        let title = try XCTUnwrap(labels.first { $0.text == "Pinned Message" })
        let words = try XCTUnwrap(labels.first { $0.text == "Gear list for the whole trip" })
        XCTAssertGreaterThanOrEqual(words.convert(words.bounds, to: strip).minY, title.convert(title.bounds, to: strip).maxY - 0.5,
                                    "the words stay beside the title at AX3")
    }

    func testTheQuoteHasTheFieldRadiusAndTheReplyGlyphInTheNamesColour() throws {
        let quote = ChatReplyQuoteView()
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.knownAuthorKey = String(repeating: "A2", count: 32)
        meta.previewText = "Gear list"
        quote.bind(meta: meta, theme: theme, inGroup: true)
        let size = quote.sizeThatFits(CGSize(width: 260, height: CGFloat.greatestFiniteMagnitude))
        quote.frame = CGRect(origin: .zero, size: size)
        quote.layoutIfNeeded()
        XCTAssertEqual(quote.layer.cornerRadius, KQRadius.field)

        let labels = allViews(in: quote).compactMap { $0 as? UILabel }
        let name = try XCTUnwrap(labels.first { $0.text == "Amina" })
        let words = try XCTUnwrap(labels.first { $0.text == "Gear list" })
        let glyph = try XCTUnwrap(allViews(in: quote).compactMap { $0 as? UIImageView }.first { $0.image != nil }, "no reply glyph")
        XCTAssertEqual(glyph.bounds.size, CGSize(width: KQSize.iconSmall, height: KQSize.iconSmall))
        XCTAssertEqual(glyph.tintColor, name.textColor, "the glyph is not in the name's colour")
        let glyphFrame = glyph.convert(glyph.bounds, to: quote)
        let nameFrame = name.convert(name.bounds, to: quote)
        XCTAssertEqual(nameFrame.minX - glyphFrame.maxX, KQSpace.x4, accuracy: 0.5)
        XCTAssertEqual(glyphFrame.midY, nameFrame.midY, accuracy: 0.5)
        // The words start at the plate's padding, under the glyph.
        XCTAssertEqual(words.convert(words.bounds, to: quote).minX, ChatReplyQuoteView.padding.width, accuracy: 0.5)
        XCTAssertLessThanOrEqual(words.convert(words.bounds, to: quote).maxY, quote.bounds.height, "the plate cuts the words")
    }

    /// KHANDAQ (21.12.2026): the plate of a quote is as tall as whole points (sizeThatFits), its two lines are not. The
    /// room left over goes to the line of the name, always. While either of them could take it, UIKit gave it now to the
    /// one, now to the other, and the words of the same quote stood a pixel higher or lower from one run to the next.
    func testTheRoomLeftOverInAQuoteGoesToTheLineOfItsName() throws {
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides of a window need iOS 17")
        }
        var leftOver: CGFloat = 0
        for size in [UIContentSizeCategory.small, .medium, .large, .extraLarge, .extraExtraLarge, .accessibilityLarge] {
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
            window.traitOverrides.preferredContentSizeCategory = size
            window.isHidden = false
            windows.append(window)
            for text in ["Gear list", "Can you bring the second volume on Thursday?", "سأرسل قائمة الأغراض مساء"] {
                let quote = ChatReplyQuoteView()
                window.addSubview(quote)
                var meta = MessageReplyHelper.ReplyMeta()
                meta.senderName = "Amina"
                meta.previewText = text
                quote.bind(meta: meta, theme: theme)
                let room = CGSize(width: 260, height: CGFloat.greatestFiniteMagnitude)
                quote.frame = CGRect(origin: .zero, size: quote.sizeThatFits(room))
                quote.layoutIfNeeded()

                let what = "\(text) at \(size.rawValue)"
                let labels = allViews(in: quote).compactMap { $0 as? UILabel }
                let name = try XCTUnwrap(labels.first { $0.text == "Amina" }, what)
                let words = try XCTUnwrap(labels.first { $0 !== name }, what)
                XCTAssertFalse(name.hasAmbiguousLayout, "\(what): the line of the name may be of more than one height")
                XCTAssertFalse(words.hasAmbiguousLayout, "\(what): the words may stand in more than one place")
                let lines = words.sizeThatFits(CGSize(width: words.bounds.width, height: room.height)).height
                XCTAssertEqual(words.bounds.height, lines, accuracy: 0.01, "\(what): the words have more than their lines")
                leftOver = max(leftOver, name.bounds.height - max(name.intrinsicContentSize.height, KQSize.iconSmall))
            }
        }
        XCTAssertGreaterThan(leftOver, 0.1, "no size leaves room over: this test tells nothing")
    }

    func testTheTileOfTheSenderHasTheCornersOfAFace() throws {
        let tileView = AirAuthorTileView(frame: CGRect(x: 0, y: 0, width: KQSize.tileSender, height: KQSize.tileSender))
        tileView.show(AirAuthorTile(style: .person(initials: "A", tone: 2), shows: true, onTap: nil))
        tileView.layoutIfNeeded()
        let tile = try XCTUnwrap(tileView.subviews.compactMap { $0 as? AirTileView }.first)
        XCTAssertEqual(tile.currentCornerRadius, KQSize.tileSender * KQRatio.avatarCorner, accuracy: 0.01)
    }

    func testTheNameStandsAloneFourOverTheWordsAndVoiceOverHearsTheRole() throws {
        let model = AirEntryTextCellModel()
        model.message = "Salam! Are we still on for tonight?"
        model.timeText = "9:41"
        model.authorText = "Amina"
        let role = AirGroupTranscript.authorLabel(name: "Amina", role: .moderator)
        model.spokenAuthor = role
        model.authorColor = AirTone.color(at: 2)
        model.onAuthorTap = { _ in }
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 600))
        window.addSubview(cell)
        window.isHidden = false
        windows.append(window)
        layoutAsTheLogDoes(cell)

        let name = try XCTUnwrap(allViews(in: cell).compactMap { $0 as? AirAuthorLabel }.first)
        XCTAssertEqual(name.text, "Amina", "the bubble shows the role")
        XCTAssertEqual(name.accessibilityLabel, role, "VoiceOver does not hear the role on the name's button")
        XCTAssertEqual(AirBubbleEntry.spokenLabel(model), role + ", 9:41")
        XCTAssertEqual(AirBubbleMetrics.nameGap, KQSpace.x4)
        let text = try XCTUnwrap(allViews(in: cell).compactMap { $0 as? UITextView }.first { !$0.isHidden })
        let gap = text.convert(text.bounds, to: cell).minY - name.convert(name.bounds, to: cell).maxY
        XCTAssertGreaterThanOrEqual(gap, KQSpace.x4 - 0.5, "the words stand closer than 4 under the name")
    }

    // MARK: - Helpers

    private func shown<View: UIView>(_ view: View, width: CGFloat) -> View {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 300))
        window.isHidden = false
        windows.append(window)
        window.addSubview(view)
        lay(view, width: width)
        return view
    }

    private func lay(_ view: UIView, width: CGFloat) {
        let height = ceil(view.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                       withHorizontalFittingPriority: .required,
                                                       verticalFittingPriority: .fittingSizeLevel).height)
        view.frame = CGRect(x: 0, y: 0, width: width, height: height)
        view.layoutIfNeeded()
    }

    private func allViews(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { allViews(in: $0) }
    }
}
