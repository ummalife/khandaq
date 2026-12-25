// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (owner, 01.12.2026, #102): the rules of the bubbles (design/DESIGN.md, "Bubbles: the conversation on every
/// client") as plain values: whose a bubble is and what fills it, its corners, its column, how wide it may be, where its
/// parts stand.
final class AirBubbleTests: XCTestCase {
    /// KHANDAQ (redesign v2, C03 chat; on Android 17.12.2026): the day and the unread mark over a message are the kit's
    /// plain words, no plate; the day that floats over a scrolled log keeps it, bubbles passing under it.
    func testTheDayOverAMessageIsPlainWordsAndTheFloatingDayKeepsItsPlate() {
        let floating = AirServicePlateView.day()
        XCTAssertTrue(floating.showsPlate)
        XCTAssertEqual(floating.backgroundColor, KQColor.servicePlate)
        let overAMessage = AirServicePlateView.day()
        overAMessage.showsPlate = false
        XCTAssertEqual(overAMessage.backgroundColor, .clear)
        XCTAssertEqual(overAMessage.label.font, AirServicePlateView.dayFont)
    }

    /// KHANDAQ (redesign v2, C03, client only): the jump button is the round plate of 44 on the surface with a hairline;
    /// the jumps to a mention or a reaction are round too, their counts on the action colour.
    func testTheJumpButtonsAreRoundPlatesWithTheirCountsOnTheAccent() {
        let jump = AirJumpButton()
        jump.frame = CGRect(x: 0, y: 0, width: KQSize.targetIos, height: KQSize.targetIos)
        XCTAssertEqual(jump.layer.cornerRadius, KQSize.targetIos / 2)
        XCTAssertEqual(jump.backgroundColor, KQColor.surface)
        XCTAssertEqual(jump.layer.borderWidth, KQStroke.hairline)
        let mention = ChatBadgeJumpButton(kind: .mention)
        mention.configure(count: 3, emoji: nil)
        XCTAssertEqual(mention.layer.cornerRadius, KQSize.targetIos / 2)
        XCTAssertEqual(mention.backgroundColor, KQColor.surface)
        XCTAssertEqual(mention.countBadge.backgroundColor, KQColor.accent)
        XCTAssertEqual(ResumePlaceTable.addCountBadge(to: UIView()).backgroundColor, KQColor.accent)
    }

    // MARK: - Sides and fills

    func testOursStandAtTheEndOfTheInterfaceAndTheirsAtItsStart() {
        XCTAssertTrue(AirBubbleSide.own.standsAtRight(rightToLeft: false))
        XCTAssertFalse(AirBubbleSide.other.standsAtRight(rightToLeft: false))
        XCTAssertFalse(AirBubbleSide.own.standsAtRight(rightToLeft: true))
        XCTAssertTrue(AirBubbleSide.other.standsAtRight(rightToLeft: true))
    }

    func testAPrivateMessageKeepsItsFillOnEitherSideAndAMentionIsOfAnothersMessageOnly() {
        XCTAssertEqual(AirBubbleFill.of(side: .own, isPrivate: false, mentionsYou: false), .own)
        XCTAssertEqual(AirBubbleFill.of(side: .other, isPrivate: false, mentionsYou: false), .other)
        XCTAssertEqual(AirBubbleFill.of(side: .other, isPrivate: false, mentionsYou: true), .mention)
        XCTAssertEqual(AirBubbleFill.of(side: .own, isPrivate: false, mentionsYou: true), .own)
        XCTAssertEqual(AirBubbleFill.of(side: .own, isPrivate: true, mentionsYou: false), .privateMessage)
        XCTAssertEqual(AirBubbleFill.of(side: .other, isPrivate: true, mentionsYou: true), .privateMessage)
    }

    func testEveryFillHasItsGroundItsInksAndItsPlate() {
        XCTAssertTrue(AirBubbleFill.own.ground === KQColor.bubbleOwn)
        XCTAssertTrue(AirBubbleFill.other.ground === KQColor.bubbleOther)
        XCTAssertTrue(AirBubbleFill.mention.ground === KQColor.selected)
        XCTAssertTrue(AirBubbleFill.privateMessage.ground === KQColor.privateSoft)

        XCTAssertTrue(AirBubbleFill.own.ink === KQColor.bubbleOwnInk)
        XCTAssertTrue(AirBubbleFill.own.meta === KQColor.bubbleOwnMeta)
        XCTAssertTrue(AirBubbleFill.own.link === KQColor.bubbleOwnLink)
        XCTAssertTrue(AirBubbleFill.own.plate === KQColor.bubbleOwnPlate)
        XCTAssertTrue(AirBubbleFill.own.selectedGround === KQColor.bubbleOwnSelected)
        for fill in [AirBubbleFill.other, .mention, .privateMessage] {
            XCTAssertTrue(fill.ink === KQColor.bubbleOtherInk, "\(fill)")
            XCTAssertTrue(fill.meta === KQColor.bubbleOtherMeta, "\(fill)")
            XCTAssertTrue(fill.link === KQColor.bubbleOtherLink, "\(fill)")
            XCTAssertTrue(fill.selectedGround === KQColor.bubbleOtherSelected, "\(fill)")
        }
        XCTAssertTrue(AirBubbleFill.other.plate === KQColor.bubbleOtherPlate)
        XCTAssertTrue(AirBubbleFill.mention.plate === KQColor.bubbleOther)
        XCTAssertTrue(AirBubbleFill.privateMessage.plate === KQColor.bubbleOther)
    }

    // MARK: - Corners

    private let first = AirBubbleRunPlace(joinsAbove: false, joinsBelow: true)
    private let middle = AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)
    private let last = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)

    /// Round at 16; the corners on the author's side that face a neighbour of the run take the tail, 4, and so does
    /// the author's bottom corner of the last bubble of a run and of a bubble alone (redesign v2; it was 6 and 16).
    func testOnlyTheCornersOnTheAuthorsSideThatFaceTheRunAreInner() {
        func corners(_ side: AirBubbleSide, _ place: AirBubbleRunPlace, _ rightToLeft: Bool = false) -> [CGFloat] {
            let made = AirBubbleCorners.of(side: side, place: place, rightToLeft: rightToLeft, height: 80)
            return [made.topLeft, made.topRight, made.bottomLeft, made.bottomRight]
        }
        // Redesign v2: the author's corners inside a run and the author's bottom corner of the last bubble of a run
        // and of a bubble alone take the tail, 4, so a run ends pointing at its author.
        XCTAssertEqual(corners(.own, .alone), [16, 16, 16, 4])
        XCTAssertEqual(corners(.own, first), [16, 16, 16, 4])
        XCTAssertEqual(corners(.own, middle), [16, 4, 16, 4])
        XCTAssertEqual(corners(.own, last), [16, 4, 16, 4])
        XCTAssertEqual(corners(.other, .alone), [16, 16, 4, 16])
        XCTAssertEqual(corners(.other, first), [16, 16, 4, 16])
        XCTAssertEqual(corners(.other, middle), [4, 16, 4, 16])
        XCTAssertEqual(corners(.other, last), [4, 16, 4, 16])
        // Mirrored in a right-to-left interface.
        XCTAssertEqual(corners(.own, middle, true), corners(.other, middle))
        XCTAssertEqual(corners(.other, first, true), corners(.own, first))
    }

    func testACornerIsAtMostHalfOfTheBubble() {
        let low = AirBubbleCorners.of(side: .own, place: middle, rightToLeft: false, height: 20)
        XCTAssertEqual(low, AirBubbleCorners(topLeft: 10, topRight: 4, bottomLeft: 10, bottomRight: 4))
        let lowest = AirBubbleCorners.of(side: .own, place: middle, rightToLeft: false, height: 8)
        XCTAssertEqual(lowest, AirBubbleCorners(all: 4))
        XCTAssertEqual(AirBubbleCorners.of(side: .own, place: .alone, rightToLeft: false, height: 0), AirBubbleCorners(all: 0))
    }

    func testThePathIsCutAtEachCornerByItsRadius() {
        let corners = AirBubbleCorners(topLeft: 16, topRight: 6, bottomLeft: 0, bottomRight: 10)
        let rect = CGRect(x: 10, y: 20, width: 100, height: 60)
        let path = corners.path(in: rect)
        /// A point on the diagonal of a corner, `inside` of the arc or outside.
        func at(_ corner: CGPoint, _ dx: CGFloat, _ dy: CGFloat, _ radius: CGFloat, inside: Bool) -> CGPoint {
            // The arc meets the diagonal 0.293 of the radius in.
            let step = radius * 0.293 + (inside ? 0.7 : -0.7)
            return CGPoint(x: corner.x + dx * step, y: corner.y + dy * step)
        }
        let cases: [(CGPoint, CGFloat, CGFloat, CGFloat)] = [
            (CGPoint(x: rect.minX, y: rect.minY), 1, 1, 16),
            (CGPoint(x: rect.maxX, y: rect.minY), -1, 1, 6),
            (CGPoint(x: rect.maxX, y: rect.maxY), -1, -1, 10),
        ]
        for (corner, dx, dy, radius) in cases {
            XCTAssertTrue(path.contains(at(corner, dx, dy, radius, inside: true)), "\(radius)")
            XCTAssertFalse(path.contains(at(corner, dx, dy, radius, inside: false)), "\(radius)")
        }
        XCTAssertTrue(path.contains(CGPoint(x: rect.minX + 0.2, y: rect.maxY - 0.2)), "a square corner is cut")
        XCTAssertTrue(path.contains(CGPoint(x: rect.midX, y: rect.midY)))
    }

    // MARK: - Room

    /// Redesign v2: `spacing.related` (4) inside a run, `spacing.between` (10) between runs; they were 2 and 8.
    func testTwoBubblesOfARunStandFourApartAndTwoRunsTen() {
        func gap(_ upper: AirBubbleRunPlace, _ lower: AirBubbleRunPlace) -> CGFloat {
            return AirBubbleMetrics.rowInsets(upper).bottom + AirBubbleMetrics.rowInsets(lower).top
        }
        XCTAssertEqual(gap(first, middle), 4)
        XCTAssertEqual(gap(middle, last), 4)
        XCTAssertEqual(gap(last, first), 10)
        XCTAssertEqual(gap(.alone, .alone), 10)
        XCTAssertEqual(AirBubbleMetrics.paddingY, 9, "spacing.bubble-block")
        XCTAssertEqual(AirBubbleMetrics.paddingX, 12, "spacing.bubble-inline")
        // The logs guess a row they have not laid out at the height of a one-line text: 20, 2 x 9, 2 x 5.
        XCTAssertEqual(AirBubbleMetrics.estimatedRowHeight, 48)
    }

    /// The smaller of 0.94 of the column between its margins (`ratio.bubble-width`, redesign v2, as the kit's 94% of
    /// the log inside its padding and Android; it was 0.8 of the whole column), rounded down, and 520; the whole
    /// column between its margins at the accessibility text sizes.
    func testTheWidestBubble() {
        func widest(_ column: CGFloat, _ margin: CGFloat = 12, _ category: UIContentSizeCategory = .large) -> CGFloat {
            return AirBubbleMetrics.widestBubble(column: column, margin: margin, category: category)
        }
        XCTAssertEqual(widest(320), 278)
        XCTAssertEqual(widest(360), 315, "Android's (360 - 24) * 0.94")
        XCTAssertEqual(widest(374), 329, "350 * 0.94 is whole, and stays so")
        XCTAssertEqual(widest(375), 329)
        XCTAssertEqual(widest(390), 344)
        XCTAssertEqual(widest(402), 355)
        XCTAssertEqual(widest(760, 16), 520)
        XCTAssertEqual(widest(320, 12, .accessibilityMedium), 296)
        XCTAssertEqual(widest(760, 16, .accessibilityExtraExtraExtraLarge), 728)
        XCTAssertGreaterThan(widest(760, 16, .extraExtraExtraLarge), 520, "the measure does not follow the message size")
        XCTAssertLessThan(widest(760, 16, .extraSmall), 520)
        XCTAssertEqual(widest(0), 0)
    }

    /// The whole log at any width (inbox #138): a column of 760 in the middle of an iPad put both sides in the middle.
    func testTheColumnIsTheWholeLog() {
        for width: CGFloat in [390, 760, 844, 1024, 1366] {
            XCTAssertEqual(AirBubbleMetrics.column(logWidth: width).x, 0)
            XCTAssertEqual(AirBubbleMetrics.column(logWidth: width).width, width)
        }
        XCTAssertEqual(AirBubbleMetrics.column(logWidth: -1).width, 0)
    }

    private func row(_ width: CGFloat, _ side: AirBubbleSide, tile: Bool = false, rightToLeft: Bool = false, tablet: Bool = false,
                     category: UIContentSizeCategory = .large) -> AirBubbleRow {
        return AirBubbleRow(logWidth: width, side: side, hasTile: tile, rightToLeft: rightToLeft, tablet: tablet, category: category)
    }

    func testABubbleStandsAtTheMarginOfItsSide() {
        // Redesign v2: 12 on a phone (`spacing.chat`, it was 8).
        XCTAssertEqual(row(390, .other).x(width: 100), 12)
        XCTAssertEqual(row(390, .own).x(width: 100), 390 - 12 - 100)
        XCTAssertEqual(row(390, .other, rightToLeft: true).x(width: 100), 390 - 12 - 100)
        XCTAssertEqual(row(390, .own, rightToLeft: true).x(width: 100), 12)
        // An iPad: at the edges of the log, as in Telegram, right to left too.
        XCTAssertEqual(row(1024, .other, tablet: true).x(width: 100), 16)
        XCTAssertEqual(row(1024, .own, tablet: true).x(width: 100), 1024 - 16 - 100)
        XCTAssertEqual(row(1024, .other, rightToLeft: true, tablet: true).x(width: 100), 1024 - 16 - 100)
        XCTAssertEqual(row(1024, .own, rightToLeft: true, tablet: true).x(width: 100), 16)
    }

    /// The tile of another member takes a column of its own at the start edge: the sender's tile and 8 after the
    /// margin (redesign v2: KQSize.tileSender, 32; it was tileCompact, 28).
    func testTheTileHasAColumnBesideAnothersBubbles() {
        XCTAssertEqual(KQSize.tileSender, 32)
        XCTAssertEqual(row(390, .other, tile: true).tileX, 12)
        XCTAssertEqual(row(390, .other, tile: true).x(width: 100), 12 + 32 + 8)
        XCTAssertEqual(row(390, .other, tile: true, rightToLeft: true).tileX, 390 - 12 - 32)
        XCTAssertEqual(row(390, .other, tile: true, rightToLeft: true).x(width: 100), 390 - 12 - 32 - 8 - 100)
        XCTAssertEqual(row(390, .own, tile: true).x(width: 100), 390 - 12 - 100, "our bubble keeps a column for a tile")
        XCTAssertEqual(row(390, .other, tile: true, category: .accessibilityLarge).x(width: 100), 12, "a column at the accessibility sizes")
        // The tile is not counted in the share; beside it the bubble keeps to the room the tile's column leaves.
        XCTAssertEqual(row(390, .other, tile: true).widest, 390 - 24 - 40)
        XCTAssertEqual(row(390, .own).widest, 344)
        XCTAssertEqual(row(1024, .other, tile: true, tablet: true).widest, 520, "the measure, the tile beside it")
        // Where the two do not fit, the bubble gives way.
        XCTAssertEqual(row(160, .other, tile: true).widest, 160 - 24 - 40)
    }

    // MARK: - Parts

    /// The name, the note, the forwarded line, the quote and the text, 9 from the top and the bottom and 12 from the sides,
    /// with 4 under each (under the name since the redesign v2, the kit's `.km-author`; it was 2). The bubble is as wide
    /// as its widest part.
    func testThePartsStandOneUnderAnother() {
        var parts = AirBubbleParts()
        parts.name = CGSize(width: 80, height: 16)
        parts.note = CGSize(width: 90, height: 18)
        parts.forwarded = CGSize(width: 70, height: 16)
        parts.quote = CGSize(width: 100, height: 40)
        parts.text = CGSize(width: 60.4, height: 20.3)
        let layout = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(layout.name, CGRect(x: 12, y: 9, width: 80, height: 16))
        XCTAssertEqual(layout.note, CGRect(x: 12, y: 29, width: 90, height: 18))
        XCTAssertEqual(layout.forwarded, CGRect(x: 12, y: 51, width: 70, height: 16))
        XCTAssertEqual(layout.quote, CGRect(x: 12, y: 71, width: 100, height: 40))
        XCTAssertEqual(layout.text, CGRect(x: 12, y: 115, width: 100, height: 21), "the text takes the whole width")
        XCTAssertEqual(layout.size, CGSize(width: 124, height: 145))

        let turned = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true)
        XCTAssertEqual(turned.name?.maxX, 112, "in a right-to-left interface the name starts at the right")
        XCTAssertEqual(turned.text, layout.text)
        XCTAssertEqual(turned.size, layout.size)
    }

    func testABubbleHugsItsTextAndNeverPassesTheWidest() {
        var parts = AirBubbleParts()
        parts.text = CGSize(width: 40.2, height: 20)
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false).size, CGSize(width: 65, height: 38))
        parts.text = CGSize(width: 400, height: 20)
        let layout = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(layout.size.width, 256)
        XCTAssertEqual(layout.text?.width, 232)
    }

    /// KHANDAQ (redesign v2, docs/MEDIA-BOX.md version 2 section 4): a map or a photo stands 4 in from the edges of its
    /// bubble (from its top and its bottom where nothing stands there), what stands over it keeps its padding of 12 and a
    /// caption under it stands 10 in. It filled its bubble from edge to edge, its caption 12 in.
    func testAPictureStandsInItsBubble() {
        XCTAssertEqual(AirBubbleMetrics.pictureInset, 4)
        XCTAssertEqual(AirBubbleMetrics.pictureRadius, 12)
        XCTAssertEqual(AirBubbleMetrics.sideUnderPicture, 10)
        var parts = AirBubbleParts()
        parts.picture = CGSize(width: 248, height: 120)
        let alone = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(alone.picture, CGRect(x: 4, y: 4, width: 248, height: 120))
        XCTAssertEqual(alone.size, CGSize(width: 256, height: 128))
        parts.text = CGSize(width: 90, height: 16)
        let captioned = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(captioned.picture, CGRect(x: 4, y: 4, width: 248, height: 120))
        XCTAssertEqual(captioned.text, CGRect(x: 10, y: 133, width: 236, height: 16))
        XCTAssertEqual(captioned.size, CGSize(width: 256, height: 158))
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true).text?.minX, 10)

        parts.name = CGSize(width: 80, height: 16)
        let named = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(named.name, CGRect(x: 12, y: 9, width: 80, height: 16))
        XCTAssertEqual(named.picture?.minY, 29)
        XCTAssertEqual(named.picture?.minX, 4)

        // A picture wider than its room keeps its height and stands within the insets.
        var wide = AirBubbleParts()
        wide.picture = CGSize(width: 300, height: 120)
        XCTAssertEqual(AirBubbleLayout(parts: wide, widest: 256, rightToLeft: false).picture, CGRect(x: 4, y: 4, width: 248, height: 120))

        // A narrow one stands in the middle of the narrowest bubble.
        var narrow = AirBubbleParts()
        narrow.picture = CGSize(width: 60, height: 100)
        let small = AirBubbleLayout(parts: narrow, widest: 256, rightToLeft: false)
        XCTAssertEqual(small.size.width, 120)
        XCTAssertEqual(small.picture?.minX, 30)
        XCTAssertEqual(AirBubbleLayout.inner(widest: 256, picture: 60), 100)
        XCTAssertEqual(AirBubbleLayout.inner(widest: 256, picture: 300), 236)
        XCTAssertEqual(AirBubbleLayout.inner(widest: 256, picture: nil), 232)
        XCTAssertEqual(AirBubbleLayout.innerOver(widest: 256, picture: 60), 96)
        XCTAssertEqual(AirBubbleLayout.innerOver(widest: 256, picture: 300), 232)
        XCTAssertEqual(AirBubbleLayout.pictureRoom(256), 248)
        XCTAssertEqual(BubbleView.pictureRound(CGSize(width: 248, height: 120)), AirBubbleCorners(all: 12))
        XCTAssertEqual(BubbleView.pictureRound(CGSize(width: 248, height: 16)), AirBubbleCorners(all: 8))
    }

    /// The strip of a picture narrower than its room goes from inset to inset.
    func testANarrowPictureHasAStripOfThePlate() {
        var parts = AirBubbleParts()
        parts.picture = CGSize(width: 60, height: 100)
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false).pictureGround, CGRect(x: 4, y: 4, width: 112, height: 100))
        parts.picture = CGSize(width: 240, height: 100)
        XCTAssertNil(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false).pictureGround)
    }

    /// With nothing under a picture its meta stands over it, 6 from its bottom and its end edge; the picture 4 in from the
    /// bubble's edges (MEDIA-BOX.md section 4).
    func testTheMetaStandsOverAPictureWithNothingUnderIt() {
        var parts = AirBubbleParts()
        parts.picture = CGSize(width: 240, height: 180)
        parts.meta = CGSize(width: 70, height: 22)
        let over = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(over.size, CGSize(width: 248, height: 188))
        XCTAssertEqual(over.picture, CGRect(x: 4, y: 4, width: 240, height: 180))
        XCTAssertEqual(over.meta, CGRect(x: 168, y: 156, width: 70, height: 22))
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true).meta, CGRect(x: 10, y: 156, width: 70, height: 22))

        // A picture narrower than the plate and its room gives it the strip it stands on, and the bubble its width.
        parts.picture = CGSize(width: 60, height: 100)
        parts.meta = CGSize(width: 130, height: 22)
        let narrow = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(narrow.size.width, 150)
        XCTAssertEqual(narrow.pictureGround, CGRect(x: 4, y: 4, width: 142, height: 100))
        XCTAssertEqual(narrow.meta, CGRect(x: 10, y: 76, width: 130, height: 22))
        XCTAssertEqual(narrow.picture?.midX, 75)

        // A transfer under the picture takes the meta, 10 in from the bubble's edges as a caption.
        parts.picture = CGSize(width: 240, height: 180)
        parts.meta = CGSize(width: 70, height: 18)
        parts.body = AirBubbleBodySize(size: CGSize(width: 200, height: 60), lastLine: 90)
        let moving = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(moving.body, CGRect(x: 10, y: 193, width: 200, height: 60))
        XCTAssertEqual(moving.meta, CGRect(x: 168, y: 235, width: 70, height: 18))
        XCTAssertEqual(moving.size, CGSize(width: 248, height: 262))
    }

    /// The meta stands beside the lowest line of a file or a call where that leaves 8, level with its bottom; the bubble
    /// grows for it. Otherwise it takes a line of its own, at the end edge.
    func testTheMetaStandsBesideTheLowestLineOfABody() {
        var parts = AirBubbleParts()
        parts.body = AirBubbleBodySize(size: CGSize(width: 100, height: 36), lastLine: 80)
        parts.meta = CGSize(width: 60.2, height: 18)
        let beside = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(beside.size, CGSize(width: 24 + 80 + 8 + 61, height: 54))
        XCTAssertEqual(beside.body, CGRect(x: 12, y: 9, width: 100, height: 36))
        XCTAssertEqual(beside.meta, CGRect(x: 100, y: 27, width: 61, height: 18))
        let turned = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true)
        XCTAssertEqual(turned.meta?.minX, 12)
        XCTAssertEqual(turned.body?.maxX, turned.size.width - 12)

        // The body is wider than its lowest line and the meta: the bubble is the body's.
        parts.body = AirBubbleBodySize(size: CGSize(width: 232, height: 36), lastLine: 163)
        let name = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(name.size, CGSize(width: 256, height: 54))
        XCTAssertEqual(name.meta, CGRect(x: 183, y: 27, width: 61, height: 18))

        // One point less, and the meta goes under it.
        parts.body = AirBubbleBodySize(size: CGSize(width: 232, height: 36), lastLine: 164)
        let under = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(under.meta, CGRect(x: 183, y: 47, width: 61, height: 18))
        XCTAssertEqual(under.size, CGSize(width: 256, height: 74))
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true).meta?.minX, 12)

        // A caption under the body holds the meta: it takes the whole width.
        parts.meta = nil
        parts.text = CGSize(width: 50, height: 20)
        let captioned = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertNil(captioned.meta)
        XCTAssertEqual(captioned.text, CGRect(x: 12, y: 49, width: 232, height: 20))

        // A body lower than the meta goes down to it.
        var low = AirBubbleParts()
        low.body = AirBubbleBodySize(size: CGSize(width: 40, height: 12), lastLine: 40)
        low.meta = CGSize(width: 30, height: 18)
        let lowered = AirBubbleLayout(parts: low, widest: 256, rightToLeft: false)
        XCTAssertEqual(lowered.body?.maxY, lowered.meta?.maxY)
        XCTAssertEqual(lowered.size.height, 36)
    }

    /// Redesign v2 (dsg-ios-media's file head, as Android's AirEntryMetaLayout.setMetaAnchor): a body may name a line
    /// the meta ends; the meta stands at the bubble's end edge, its baseline on the line's, where the line leaves the
    /// gap and the meta, the bubble growing for it up to the widest. Without the room it stands as before.
    func testTheMetaEndsTheLineABodyNames() {
        var parts = AirBubbleParts()
        parts.meta = CGSize(width: 60.2, height: 18)
        parts.metaBaseline = 13
        parts.body = AirBubbleBodySize(size: CGSize(width: 200, height: 40), lastLine: 120,
                                       metaLine: AirBubbleMetaLine(end: 100, baseline: 16))
        let named = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(named.size, CGSize(width: 224, height: 58), "the body's own width, the meta inside its height")
        XCTAssertEqual(named.body, CGRect(x: 12, y: 9, width: 200, height: 40))
        XCTAssertEqual(named.meta, CGRect(x: 224 - 12 - 61, y: 9 + 16 - 13, width: 61, height: 18))
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: true).meta?.minX, 12)

        // A line nearly as wide as the body: the bubble grows for the meta.
        parts.body = AirBubbleBodySize(size: CGSize(width: 120, height: 40), lastLine: 60,
                                       metaLine: AirBubbleMetaLine(end: 110, baseline: 16))
        let grown = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(grown.size.width, 12 + 110 + 8 + 61 + 12)
        XCTAssertEqual(grown.meta, CGRect(x: 12 + 110 + 8, y: 12, width: 61, height: 18))

        // No room on the line in the widest bubble: beside the lowest line, level with the body's bottom, as before.
        parts.body = AirBubbleBodySize(size: CGSize(width: 200, height: 40), lastLine: 120,
                                       metaLine: AirBubbleMetaLine(end: 200, baseline: 16))
        let beside = AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false)
        XCTAssertEqual(beside.meta, CGRect(x: beside.size.width - 12 - 61, y: 9 + 40 - 18, width: 61, height: 18))

        // A meta taller above its baseline than the line never rises over the body.
        parts.metaBaseline = 30
        parts.body = AirBubbleBodySize(size: CGSize(width: 200, height: 40), lastLine: 120,
                                       metaLine: AirBubbleMetaLine(end: 100, baseline: 16))
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false).meta?.minY, 9)

        // Without a line named nothing changes.
        parts.body = AirBubbleBodySize(size: CGSize(width: 200, height: 40), lastLine: 120)
        XCTAssertEqual(AirBubbleLayout(parts: parts, widest: 256, rightToLeft: false).meta?.minY, 9 + 40 - 18)
    }

    func testTheMetaOfALargeEmojiStandsUnderItAtItsEnd() {
        let wide = AirBubbleLayout(emoji: CGSize(width: 100.2, height: 58), name: CGSize(width: 40, height: 16),
                                   meta: CGSize(width: 60, height: 26), atRight: false, rightToLeft: false)
        XCTAssertEqual(wide.name, CGRect(x: 0, y: 0, width: 40, height: 16))
        XCTAssertEqual(wide.text, CGRect(x: 0, y: 20, width: 101, height: 58))
        XCTAssertEqual(wide.meta, CGRect(x: 41, y: 80, width: 60, height: 26))
        XCTAssertEqual(wide.size, CGSize(width: 101, height: 106))

        // One emoji narrower than the plate: the plate keeps inside, the emoji on its side.
        let theirs = AirBubbleLayout(emoji: CGSize(width: 48, height: 58), name: nil, meta: CGSize(width: 60, height: 26),
                                     atRight: false, rightToLeft: false)
        XCTAssertEqual(theirs.text?.minX, 0)
        XCTAssertEqual(theirs.meta?.minX, 0)
        let ours = AirBubbleLayout(emoji: CGSize(width: 48, height: 58), name: nil, meta: CGSize(width: 60, height: 26),
                                   atRight: true, rightToLeft: false)
        XCTAssertEqual(ours.text?.maxX, 60)
        XCTAssertEqual(ours.meta?.maxX, 60)
        // In a right-to-left interface its end is the left.
        let arabic = AirBubbleLayout(emoji: CGSize(width: 100, height: 58), name: nil, meta: CGSize(width: 60, height: 26),
                                     atRight: true, rightToLeft: true)
        XCTAssertEqual(arabic.meta?.minX, 0)
    }

    // MARK: - Reactions

    func testTheChipsWrapAndStandAtTheirSide() {
        let sizes = [CGSize](repeating: CGSize(width: 40, height: 26), count: 5)
        let start = AirReactionFlow.layout(sizes, width: 120, gap: 4, endAligned: false, rightToLeft: false)
        XCTAssertEqual(start.frames.map { $0.origin }, [CGPoint(x: 0, y: 0), CGPoint(x: 44, y: 0), CGPoint(x: 0, y: 30),
                                                        CGPoint(x: 44, y: 30), CGPoint(x: 0, y: 60)])
        XCTAssertEqual(start.size, CGSize(width: 84, height: 86))
        let end = AirReactionFlow.layout(sizes, width: 120, gap: 4, endAligned: true, rightToLeft: false)
        XCTAssertEqual(end.frames[4].minX, 44)
        let arabic = AirReactionFlow.layout(sizes, width: 120, gap: 4, endAligned: false, rightToLeft: true)
        XCTAssertEqual(arabic.frames[0].minX, 44, "the first chip of an Arabic row is at the right")
        XCTAssertEqual(arabic.frames[4].minX, 44)
        let exact = AirReactionFlow.layout(sizes, width: 84, gap: 4, endAligned: false, rightToLeft: false)
        XCTAssertEqual(exact.frames[1].minY, 0, "a chip that just fits goes to the next line")
        let wide = AirReactionFlow.layout([CGSize(width: 200, height: 26)], width: 120, gap: 4, endAligned: false, rightToLeft: false)
        XCTAssertEqual(wide.frames, [CGRect(x: 0, y: 0, width: 120, height: 26)])
        XCTAssertEqual(AirReactionFlow.layout([], width: 120, gap: 4, endAligned: false, rightToLeft: false).size, .zero)
    }

    // MARK: - Large emoji

    func testOneToThreeEmojiAndNothingElseStandAlone() {
        for text in ["👍", "👍🏽🎉", "🎉🎉🎉", "👨‍👩‍👧‍👦", "🇹🇷", "❤️", "1️⃣", "🏳️‍🌈", "☝🏽", " 🕋\n"] {
            XCTAssertNotNil(AirLargeEmoji.emoji(of: text), text)
        }
        XCTAssertEqual(AirLargeEmoji.emoji(of: " 🕋\n"), "🕋")
        for text in ["", "  ", "1", "#", "12", "☺", "☺\u{FE0E}", "🎉🎉🎉🎉", "👍 ok", "👍 👍", "a", "🇹", "©", "\u{200D}", String(repeating: "👍", count: 40)] {
            XCTAssertNil(AirLargeEmoji.emoji(of: text), text)
        }
    }

    // MARK: - Measuring

    /// The meter measures what the text view of a bubble draws, at the widest and at the width the bubble hugs.
    func testTheMeterMeasuresWhatTheTextViewDraws() {
        let view: UITextView
        if #available(iOS 16.0, *) {
            view = UITextView(usingTextLayoutManager: false)
        }
        else {
            view = UITextView()
        }
        view.isScrollEnabled = false
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        let texts = [
            "Salam",
            "We will meet at the old gate of the city, by the fountain, as before, and then walk to the market together.",
            "السلام عليكم ورحمة الله وبركاته، هل ما زلنا على موعد الليلة عند البوابة القديمة؟",
            "Salam \u{200F}السلام عليكم, see https://khandaq.org/download and 👍🏽🎉",
            "One\n\nTwo\n",
            "words with spaces at the end     ",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "你好，我们在老城门口见面，然后一起去市场买东西。",
        ]
        for text in texts {
            for width in [CGFloat(232), 160, 60] {
                let words = BubbleView.aligned(text, font: KQFont.font(.body), color: KQColor.ink, rightToLeftInterface: false)
                let measured = AirBubbleTextMeter.shared.measure(words, width: width)
                view.attributedText = words
                let whole = view.sizeThatFits(CGSize(width: width, height: CGFloat.greatestFiniteMagnitude)).height
                XCTAssertEqual(measured.height, whole, accuracy: 1, "\(text) at \(width)")
                let hugged = view.sizeThatFits(CGSize(width: measured.width, height: CGFloat.greatestFiniteMagnitude)).height
                XCTAssertEqual(measured.height, hugged, accuracy: 1, "\(text) at the width of its words, \(measured.width)")
                XCTAssertLessThanOrEqual(measured.width, width)
            }
        }
        XCTAssertEqual(AirBubbleTextMeter.shared.measure(NSAttributedString(), width: 100), .zero)
        XCTAssertEqual(AirBubbleTextMeter.shared.measure(NSAttributedString(string: "a"), width: 0), .zero)
    }

    /// The space a line is broken at is no part of its width.
    func testTheWidthOfALineIsOfItsWords() {
        let font = KQFont.font(.body)
        let words = NSAttributedString(string: "Salam   ", attributes: [.font: font])
        let measured = AirBubbleTextMeter.shared.measure(words, width: 232)
        XCTAssertEqual(measured.width, ceil(("Salam" as NSString).size(withAttributes: [.font: font]).width), accuracy: 1)
        XCTAssertEqual(measured.lines, 1)
    }

    // MARK: - Service plate

    /// Redesign v2: the gap between runs is 10 (`spacing.between`, it was 8), half of it above and below the marks.
    func testTheMarksOverARowStandOneUnderAnotherInTheMiddle() {
        let marks = AirServiceMarks(day: CGSize(width: 60, height: 24), unread: CGSize(width: 120, height: 24), logWidth: 320)
        XCTAssertEqual(marks.day, CGRect(x: 130, y: 5, width: 60, height: 24))
        XCTAssertEqual(marks.unread, CGRect(x: 100, y: 39, width: 120, height: 24))
        XCTAssertEqual(marks.height, 68)
        let unread = AirServiceMarks(day: nil, unread: CGSize(width: 120, height: 24), logWidth: 320)
        XCTAssertEqual(unread.unread?.minY, 5)
        XCTAssertEqual(unread.height, 34)
        XCTAssertEqual(AirServiceMarks(day: nil, unread: nil, logWidth: 320).height, 0)
    }

    func testAPlateIsRoundAroundItsWords() {
        XCTAssertEqual(AirServicePlate.size(words: CGSize(width: 40.2, height: 15.5)), CGSize(width: 61, height: 24))
        XCTAssertEqual(AirServicePlate.radius(height: 24), 12)
        XCTAssertEqual(AirServicePlate.radius(height: 60), 16)
        XCTAssertEqual(AirServicePlate.widestWords(256), 236)
    }

    // MARK: - Forwarded

    /// The line of a forwarded message is told apart from its words; one without words keeps its text.
    func testTheLineOfAForwardedMessageStandsApart() {
        let parts = MessageReplyHelper.forwardedParts("\u{21AA} Forwarded from Amina\nThe gate\nopens at noon")
        XCTAssertEqual(parts.line, "Forwarded from Amina")
        XCTAssertEqual(parts.body, "The gate\nopens at noon")
        for text in ["The gate", "\u{21AA} Forwarded from Amina", "\u{21AA} Forwarded from Amina\n", "\u{21AA}  \nThe gate", ""] {
            XCTAssertNil(MessageReplyHelper.forwardedParts(text).line, text)
            XCTAssertEqual(MessageReplyHelper.forwardedParts(text).body, text)
        }
    }
}

/// How the bubbles are drawn: one layer from a shared image, in the colours of the theme, dimmed by nothing.
final class AirBubbleShapeTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    private func host(_ view: UIView, style: UIUserInterfaceStyle = .light) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        window.overrideUserInterfaceStyle = style
        window.addSubview(view)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
    }

    /// The colour of `view` at `point`, as 0xRRGGBBAA.
    private func pixel(of view: UIView, at point: CGPoint) -> UInt32 {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        var bytes = [UInt8](repeating: 0, count: 4)
        let space = CGColorSpace(name: CGColorSpace.sRGB)!
        let context = CGContext(data: &bytes, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let height = CGFloat(image.cgImage!.height)
        context.draw(image.cgImage!, in: CGRect(x: -point.x, y: -(height - 1 - point.y), width: CGFloat(image.cgImage!.width), height: height))
        return bytes.reduce(0) { $0 << 8 | UInt32($1) }
    }

    private func value(_ color: UIColor, _ style: UIUserInterfaceStyle = .light) -> UInt32 {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.resolvedColor(with: UITraitCollection(userInterfaceStyle: style)).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha].reduce(0) { $0 << 8 | UInt32(($1 * 255).rounded()) }
    }

    func testAShapeIsDrawnOnceForEachColourAndShape() {
        let corners = AirBubbleCorners(topLeft: 16, topRight: 6, bottomLeft: 16, bottomRight: 16)
        let light = KQColor.bubbleOwn.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light))
        let dark = KQColor.bubbleOwn.resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark))
        let image = AirBubbleImages.fill(light, corners: corners, scale: 3)
        XCTAssertTrue(AirBubbleImages.fill(light, corners: corners, scale: 3) === image)
        XCTAssertFalse(AirBubbleImages.fill(dark, corners: corners, scale: 3) === image)
        XCTAssertFalse(AirBubbleImages.cover(light, corners: corners, scale: 3) === image)
        XCTAssertFalse(AirBubbleImages.fill(light, corners: AirBubbleCorners(all: 16), scale: 3) === image)
        XCTAssertFalse(AirBubbleImages.fill(light, corners: corners, scale: 2) === image)
        XCTAssertEqual(image.size, CGSize(width: 33, height: 33))
    }

    func testTheFillIsInTheColourOfItsThemeAndCutAtItsCorners() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let view = AirBubbleFillView(frame: CGRect(x: 0, y: 0, width: 100, height: 60))
            view.show(KQColor.bubbleOwn, corners: AirBubbleCorners(all: 16))
            host(view, style: style)
            XCTAssertEqual(pixel(of: view, at: CGPoint(x: 50, y: 30)), value(KQColor.bubbleOwn, style))
            XCTAssertEqual(pixel(of: view, at: CGPoint(x: 0, y: 0)) & 0xFF, 0, "the corner is filled")
            XCTAssertEqual(pixel(of: view, at: CGPoint(x: 50, y: 0)), value(KQColor.bubbleOwn, style), "the edge is not filled")
        }
    }

    /// A sheet or an alert over the conversation dims every tinted image: the fill is none. The screen under the sheet is
    /// dimmed, and the fill in it takes that from its superview, as every view does; a window of a test without a scene
    /// did not pass its own dimming down, and the fill was never dimmed.
    func testADimmedScreenLeavesTheFillAlone() {
        let screen = UIView(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        let view = AirBubbleFillView(frame: CGRect(x: 0, y: 0, width: 100, height: 60))
        view.show(KQColor.bubbleOwn, corners: AirBubbleCorners(all: 16))
        screen.addSubview(view)
        host(screen)
        let normal = pixel(of: view, at: CGPoint(x: 50, y: 30))
        screen.tintAdjustmentMode = .dimmed
        screen.layoutIfNeeded()
        XCTAssertEqual(view.tintAdjustmentMode, .dimmed, "the fill is under the dimmed screen")
        XCTAssertEqual(pixel(of: view, at: CGPoint(x: 50, y: 30)), normal)
        XCTAssertEqual(normal, value(KQColor.bubbleOwn))
    }

    /// The cover is the corners alone, in the colour of the log.
    func testTheCoverIsTheCornersAlone() {
        let view = AirBubbleCoverView(frame: CGRect(x: 0, y: 0, width: 100, height: 60))
        view.show(KQColor.bg, corners: AirBubbleCorners(topLeft: 16, topRight: 16, bottomLeft: 0, bottomRight: 0))
        host(view)
        XCTAssertEqual(pixel(of: view, at: CGPoint(x: 0, y: 0)), value(KQColor.bg))
        XCTAssertEqual(pixel(of: view, at: CGPoint(x: 99, y: 0)), value(KQColor.bg))
        XCTAssertEqual(pixel(of: view, at: CGPoint(x: 50, y: 30)), 0)
        XCTAssertEqual(pixel(of: view, at: CGPoint(x: 0, y: 59)), 0, "a square corner is covered")
    }
}

/// The text message of a conversation as a bubble: what fills it, where it stands, its large emoji, its parts.
final class AirBubbleCellTests: CellSnapshotTest {
    private func entry(_ text: String, outgoing: Bool = false) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = "9:41"
        model.isOutgoing = outgoing
        model.status = outgoing ? .sent : .none
        return model
    }

    private func cell(_ model: AirEntryTextCellModel, rightToLeft: Bool = false) -> AirEntryTextCell {
        let cell = AirEntryTextCell()
        if rightToLeft {
            cell.forceRightToLeft()
        }
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        return cell
    }

    private func textView(_ cell: AirEntryTextCell) throws -> UITextView {
        return try XCTUnwrap(cell.bubbleView.subviews.compactMap { $0 as? UITextView }.first)
    }

    func testTheFillFollowsWhoseTheMessageIsAndWhatItIs() {
        XCTAssertTrue(cell(entry("Salam")).bubbleView.fillView.color === KQColor.bubbleOther)
        XCTAssertTrue(cell(entry("Salam", outgoing: true)).bubbleView.fillView.color === KQColor.bubbleOwn)
        let mention = entry("Salam")
        mention.mentionsYou = true
        XCTAssertTrue(cell(mention).bubbleView.fillView.color === KQColor.selected)
        let privately = entry("Salam", outgoing: true)
        privately.privateNote = "Privately to Amina"
        XCTAssertTrue(cell(privately).bubbleView.fillView.color === KQColor.privateSoft)
    }

    /// The side a conversation decided for a row (ChatPrivateController.rowSide, the one place Saved Messages decides it)
    /// wins over the kind of the entry, for a text and a file alike.
    func testTheSideTheConversationDecidedWins() {
        let ours = entry("Salam", outgoing: true)
        XCTAssertEqual(ours.side, .own)
        ours.decidedSide = .other
        XCTAssertEqual(ours.side, .other)
        let shown = cell(ours)
        XCTAssertEqual(shown.bubbleView.side, .other)
        XCTAssertTrue(shown.bubbleView.fillView.color === KQColor.bubbleOther)

        let file = ChatOutgoingFileCellModel()
        XCTAssertEqual(file.side, .own)
        file.decidedSide = .other
        XCTAssertEqual(file.side, .other)
        XCTAssertEqual(ChatIncomingFileCellModel().side, .other)
    }

    /// An album stands in its bubble as a photo does: its grid is the picture, 4 in from the bubble's edges, its corners
    /// painted by the bubble alone, with no file row; the bubble stands on the side of whose the album is. KHANDAQ
    /// (MED-28): on a phone 320 wide the grid takes the room of its bubble, at the height it has at that width.
    func testAnAlbumIsThePictureOfItsBubble() {
        for incoming in [true, false] {
            let model = fileEntry(ChatAlbumCellModel(), state: .done, name: "IMG_1.jpg", bytes: 2_400_000, uti: "public.jpeg")
            model.incoming = incoming
            model.tiles = (0..<3).map { index in
                var tile = MediaAlbumTileModel()
                tile.messageId = "item-\(index)"
                tile.state = .done
                return tile
            }
            model.holds = "Album: 3 photos"
            let shown = ChatAlbumCell()
            shown.setupWithTheme(theme, model: model)
            layoutAsTheLogDoes(shown)

            XCTAssertEqual(model.side, incoming ? .other : .own)
            XCTAssertEqual(shown.bubbleView.side, model.side)
            XCTAssertTrue(shown.bubbleView.pictureView === shown.gridView)
            XCTAssertFalse(shown.gridView.isHidden)
            // The room of a bubble on a phone 320 wide: 94 % of the column between its margins of 12, less the
            // insets of 4.
            let room = MediaAlbum.drawnCells(3, width: 270, mirrored: false)
            XCTAssertEqual(shown.gridView.frame.size, CGSize(width: 270, height: room.height),
                           "not the room of its bubble")
            XCTAssertEqual(shown.gridView.layer.cornerRadius, 0, "the bubble paints the corners of the grid")
            XCTAssertEqual(shown.gridView.frame.minX, AirBubbleMetrics.pictureInset, accuracy: 0.5)
            XCTAssertEqual(shown.bubbleView.pictureCorners?.frame, shown.gridView.frame)
            XCTAssertTrue(shown.fileRow.isHidden)
            XCTAssertTrue(shown.bubbleView.bounds.insetBy(dx: -0.5, dy: -0.5).contains(shown.gridView.frame))
        }
    }

    /// KHANDAQ (MED-28, DESIGN-media-albums.md 4.1): on a phone of a usual width an album stands as wide as a photo
    /// alone, the 300 of docs/MEDIA-BOX.md, as on Android, at the height its grid has at 300.
    func testAnAlbumStandsAsWideAsAPhotoAlone() {
        let drawn = MediaAlbum.drawnCells(3, width: 300, mirrored: false)
        for incoming in [true, false] {
            let shown = album(Array(repeating: nil, count: 3), incoming: incoming)
            layoutAsTheLogDoes(shown, width: 390)
            XCTAssertEqual(shown.gridView.frame.width, MediaBox.widest, incoming ? "theirs" : "ours")
            XCTAssertEqual(shown.gridView.frame.height, CGFloat(drawn.height), incoming ? "theirs" : "ours")
        }
    }

    /// KHANDAQ (MED-28): an album of every count, square and by the shapes of its pictures, theirs and ours, on a
    /// phone 320 wide and on one 390 wide: its grid is never wider than 300 nor than the room of its bubble, nothing of
    /// a cell stands out of it, and its last cells meet its side and its bottom. So the grid is drawn at the width it
    /// stands at, with the height it has there: never cut, never with a strip under its cells.
    func testAGridIsDrawnAtTheWidthItStandsAt() {
        var albums: [[Int?]] = (MediaAlbum.minCount...MediaAlbum.maxCount).map { Array(repeating: nil, count: $0) }
        albums.append([500, 924])
        let margin = AirBubbleMetrics.margin(tablet: false)
        let category = UIApplication.shared.preferredContentSizeCategory
        for shapes in albums {
            let shaped = shapes.contains(where: { $0 != nil }) ? " by their shapes" : ""
            for width: CGFloat in [320, 390] {
                let widest = AirBubbleMetrics.widestBubble(column: width, margin: margin, category: category)
                let room = min(MediaBox.widest, AirBubbleLayout.pictureRoom(widest))
                for incoming in [true, false] {
                    let what = "\(shapes.count) items\(shaped), \(Int(width)) wide, \(incoming ? "theirs" : "ours")"
                    let shown = album(shapes, incoming: incoming)
                    layoutAsTheLogDoes(shown, width: width)
                    let grid = shown.gridView
                    let cells = grid.tiles.filter { !$0.isHidden }.map { $0.frame }
                    XCTAssertLessThanOrEqual(grid.frame.width, room, "wider than it may be: \(what)")
                    XCTAssertTrue(cells.allSatisfy { grid.bounds.contains($0) }, "a cell stands out: \(what)")
                    XCTAssertEqual(cells.map { $0.maxX }.max(), grid.bounds.width, "they miss its side: \(what)")
                    XCTAssertEqual(cells.map { $0.maxY }.max(), grid.bounds.height, "they miss its bottom: \(what)")
                }
            }
        }
    }

    /// An album of `shapes.count` items that are here, theirs or ours: square cells, or by the shapes of their
    /// pictures.
    private func album(_ shapes: [Int?], incoming: Bool) -> ChatAlbumCell {
        let model = fileEntry(ChatAlbumCellModel(), state: .done, name: "IMG_1.jpg", bytes: 2_400_000,
                              uti: "public.jpeg")
        model.incoming = incoming
        model.tiles = shapes.enumerated().map { index, shape in
            var tile = MediaAlbumTileModel()
            tile.messageId = "item-\(index)"
            tile.state = .done
            tile.shape = shape
            return tile
        }
        model.holds = "Album: \(shapes.count) photos"
        let shown = ChatAlbumCell()
        shown.setupWithTheme(theme, model: model)
        return shown
    }

    /// The bubble goes to its new place in its run without a new set up: its corners and its room follow.
    func testABubbleMovesInItsRun() {
        let shown = cell(entry("Salam", outgoing: true))
        XCTAssertEqual(shown.bubbleView.fillView.corners, AirBubbleCorners(topLeft: 16, topRight: 16, bottomLeft: 16, bottomRight: 4))
        let height = shown.frame.height

        XCTAssertFalse(shown.move(to: .alone))
        XCTAssertTrue(shown.move(to: AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)))
        layoutAsTheLogDoes(shown)
        XCTAssertEqual(shown.bubbleView.fillView.corners, AirBubbleCorners(topLeft: 16, topRight: 4, bottomLeft: 16, bottomRight: 4))
        XCTAssertEqual(shown.frame.height, height - 6, "the room of the row")
        XCTAssertEqual(shown.bubbleView.frame.minY, 2)
    }

    func testTheCornersFollowTheDirectionOfTheInterface() {
        let model = entry("Salam", outgoing: true)
        model.runPlace = AirBubbleRunPlace(joinsAbove: false, joinsBelow: true)
        XCTAssertEqual(cell(model).bubbleView.fillView.corners, AirBubbleCorners(topLeft: 16, topRight: 16, bottomLeft: 16, bottomRight: 4))
        XCTAssertEqual(cell(model, rightToLeft: true).bubbleView.fillView.corners,
                       AirBubbleCorners(topLeft: 16, topRight: 16, bottomLeft: 4, bottomRight: 16))
    }

    /// One to three emoji stand without a bubble, at 48 points, with the time on a service plate 2 under them.
    func testALargeEmojiStandsWithoutABubbleWithItsTimeOnAPlate() throws {
        let shown = cell(entry("🎉", outgoing: true))
        XCTAssertTrue(shown.bubbleView.isLargeEmoji)
        XCTAssertTrue(shown.bubbleView.fillView.isHidden)
        let text = try textView(shown)
        let font = try XCTUnwrap(text.attributedText.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
        XCTAssertEqual(font.pointSize, UIFontMetrics(forTextStyle: .body).scaledValue(for: 48), accuracy: 0.5)
        XCTAssertEqual(text.attributedText.string, "🎉", "the text keeps a room for the time")
        XCTAssertEqual(shown.meta.ground, .service)
        XCTAssertEqual(shown.meta.backgroundColor, KQColor.servicePlate)
        XCTAssertEqual(shown.meta.frame.minY, text.frame.maxY + 2, accuracy: 0.5)
        XCTAssertEqual(shown.bubbleView.frame.maxX, 320 - 12, accuracy: 0.5)
        XCTAssertEqual(shown.meta.frame.maxX, shown.bubbleView.bounds.maxX, accuracy: 0.5)

        // The same row shows a text next (the log reuses its rows).
        shown.setupWithTheme(theme, model: entry("Salam", outgoing: true))
        layoutAsTheLogDoes(shown)
        XCTAssertFalse(shown.bubbleView.fillView.isHidden)
        XCTAssertEqual(shown.meta.ground, .bubble(.own))
        XCTAssertNil(shown.meta.backgroundColor)
        XCTAssertSameFace((try textView(shown)).attributedText.attribute(.font, at: 0, effectiveRange: nil) as? UIFont, KQFont.font(.body))
    }

    /// Emoji that answer a message, that are forwarded or private keep their bubble, which carries what they are.
    func testEmojiOfAReplyAForwardAndAPrivateMessageKeepTheirBubble() {
        XCTAssertTrue(cell(entry("👍👍👍")).bubbleView.isLargeEmoji)
        XCTAssertFalse(cell(entry("👍👍👍👍")).bubbleView.isLargeEmoji)

        let reply = entry("👍")
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Are we still on?"
        reply.replyMeta = meta
        XCTAssertFalse(cell(reply).bubbleView.isLargeEmoji)

        let privately = entry("👍")
        privately.privateNote = "Privately to you"
        XCTAssertFalse(cell(privately).bubbleView.isLargeEmoji)

        let forwarded = cell(entry("\u{21AA} Forwarded from Amina\n👍"))
        XCTAssertFalse(forwarded.bubbleView.isLargeEmoji)
        XCTAssertEqual(forwarded.bubbleView.forwardedLabel.text, "Forwarded from Amina")
        XCTAssertEqual(forwarded.bubbleView.text, "👍")
    }

    /// The quote is a plate of its bubble, without a bar at its edge, the name in the tone of the person it names.
    /// KHANDAQ (redesign v2, C06, the kit's `.km-quote`): at the radius `field` 8, the reply glyph before the name.
    func testAQuoteIsAPlateOfItsBubble() throws {
        let model = entry("Thank you", outgoing: true)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "I will bring the map"
        model.replyMeta = meta
        let shown = cell(model)
        let quote = shown.bubbleView.replyQuoteView
        XCTAssertFalse(quote.isHidden)
        XCTAssertTrue(quote.backgroundColor === KQColor.bubbleOwnPlate)
        XCTAssertEqual(quote.layer.cornerRadius, KQRadius.field)
        XCTAssertTrue(quote.subviews.allSatisfy { $0 is UILabel || $0 is UIImageView }, "a bar at the edge of the quote")
        XCTAssertEqual(quote.frame.minX, 12, accuracy: 0.5)
        XCTAssertEqual(quote.frame.maxX, shown.bubbleView.bounds.maxX - 12, accuracy: 0.5)
        XCTAssertEqual((try textView(shown)).frame.minY, quote.frame.maxY + 4, accuracy: 0.5)

        meta.knownAuthorKey = String(repeating: "A1", count: 32)
        model.replyMeta = meta
        let known = cell(model).bubbleView.replyQuoteView.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertEqual(known?.textColor, AirTone.color(at: AirTone.index(for: String(repeating: "A1", count: 32))))
        meta.knownAuthorKey = nil
        meta.localSenderName = "You"
        model.replyMeta = meta
        let yours = cell(model).bubbleView.replyQuoteView.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertEqual(yours?.textColor, AirTone.you)
        XCTAssertEqual(yours?.text, "You")
    }

    /// The bubble of a conversation with one person has no name, and VoiceOver says who wrote it first.
    func testVoiceOverSaysTheAuthorFirstThoughNoNameIsDrawn() {
        let model = entry("Salam")
        model.spokenAuthor = "Amina"
        let shown = cell(model)
        XCTAssertTrue(shown.bubbleView.authorLabel.isHidden)
        XCTAssertEqual(shown.accessibilityLabel, NameDisplay.isolate("Amina") + ", 9:41")
        XCTAssertEqual(shown.accessibilityValue, "Salam")
        XCTAssertTrue(shown.isAccessibilityElement)
    }

    /// Nothing in a bubble is clipped to round corners, masked or shadowed, so nothing of a row is drawn off screen as the
    /// log scrolls.
    func testNothingOfABubbleIsDrawnOffScreen() {
        let model = entry("Salam, see you at the gate", outgoing: true)
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Are we still on?"
        model.replyMeta = meta
        model.reactionChips = [AirReactionChip(emoji: "❤️", count: 2, own: true)]
        model.dateSeparator = "Today"
        model.unreadSeparator = true
        let place = entry("41.00824, 28.97836")
        place.locationLatitude = 41.00824
        place.locationLongitude = 28.97836
        for shown in [cell(model), cell(entry("🎉")), cell(place)] {
            var layers = [shown.contentView.layer]
            while let layer = layers.popLast() {
                XCTAssertNil(layer.mask, "\(layer)")
                XCTAssertEqual(layer.shadowOpacity, 0, "\(layer)")
                XCTAssertFalse(layer.masksToBounds && layer.cornerRadius > 0, "\(layer)")
                XCTAssertFalse(layer.shouldRasterize, "\(layer)")
                layers.append(contentsOf: layer.sublayers ?? [])
            }
        }
    }

    /// At the largest text size the bubble takes the whole column between its margins, the tile has no column.
    func testTheBubbleOfTheLargestTextTakesTheWholeColumn() {
        let row = AirBubbleRow(logWidth: 320, side: .other, hasTile: true, rightToLeft: false, tablet: false,
                               category: .accessibilityExtraExtraExtraLarge)
        XCTAssertEqual(row.widest, 320 - 2 * 12)
        XCTAssertEqual(row.x(width: 296), 12)
        XCTAssertEqual(row.tileColumn, 0)
    }

    /// The height a row is given is the height its bubble is drawn at.
    func testTheRowIsAsTallAsItsBubble() throws {
        for text in ["Salam", (1...60).map { "word\($0)" }.joined(separator: " "), "السلام عليكم ورحمة الله وبركاته", "One\n\nTwo\n", "🎉🎉"] {
            for outgoing in [false, true] {
                let shown = cell(entry(text, outgoing: outgoing))
                XCTAssertEqual(shown.contentView.bounds.height, shown.bubbleView.frame.maxY + 4, accuracy: 1, text)
                let view = try textView(shown)
                XCTAssertGreaterThanOrEqual(view.bounds.height + 0.5,
                                            view.sizeThatFits(CGSize(width: view.bounds.width, height: CGFloat.greatestFiniteMagnitude)).height, text)
                let meta = shown.meta.frame
                XCTAssertTrue(shown.bubbleView.bounds.insetBy(dx: -0.5, dy: -0.5).contains(meta), "\(text): the time is out of its bubble, \(meta)")
            }
        }
    }
}

/// The light on a bubble, of an open menu, of a choice and of a message brought up (AirBubbleLight), and the copy of the
/// bubble a menu lifts (AirLiftedBubbleView).
final class AirBubbleLightTests: CellSnapshotTest {
    private func textCell(_ text: String, outgoing: Bool = false, place: AirBubbleRunPlace = .alone) -> AirEntryTextCell {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = "9:41"
        model.isOutgoing = outgoing
        model.status = outgoing ? .seen : .none
        model.runPlace = place
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        return cell
    }

    private func pictureCell(caption: String? = nil, place: AirBubbleRunPlace = .alone) -> ChatOutgoingFileCell {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.jpg", bytes: 3_140, uti: "public.jpeg")
        model.delivered = true
        model.seen = true
        model.previewSize = CGSize(width: 400, height: 300)
        model.caption = caption
        model.runPlace = place
        let cell = ChatOutgoingFileCell()
        cell.setupWithTheme(theme, model: model)
        cell.setButtonImage(AirBubbleLightTests.plain(.red))
        layoutAsTheLogDoes(cell)
        return cell
    }

    private static func plain(_ color: UIColor) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
            color.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
        }
    }

    /// The colour of `image` at `point`, as 0xRRGGBBAA.
    private func pixel(_ image: UIImage, at point: CGPoint) -> UInt32 {
        let shown = image.cgImage!
        let scale = image.scale
        var bytes = [UInt8](repeating: 0, count: 4)
        let context = CGContext(data: &bytes, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                space: CGColorSpace(name: CGColorSpace.sRGB)!,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(shown, in: CGRect(x: -(point.x * scale).rounded(.down), y: -(CGFloat(shown.height) - 1 - (point.y * scale).rounded(.down)),
                                       width: CGFloat(shown.width), height: CGFloat(shown.height)))
        return bytes.reduce(0) { $0 << 8 | UInt32($1) }
    }

    private func value(_ color: UIColor) -> UInt32 {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha].reduce(0) { $0 << 8 | UInt32(($1 * 255).rounded()) }
    }

    /// Nothing of the light is on a bubble at rest, so a log that scrolls carries nothing of it.
    func testABubbleAtRestHasNoLightLayer() {
        XCTAssertNil(textCell("Salam").bubbleView.light.view)
        XCTAssertNil(pictureCell().bubbleView.light.view)
    }

    /// The selected fill of the side in the bubble's own shape; a mention and a private message take that of another's; a
    /// bubble that is all picture takes the scrim over the picture and the corners the bubble paints on it in its fill,
    /// under the bubble's corners that cut it (MEDIA-BOX.md section 4); a picture with a caption keeps the lit fill around
    /// it, its corners in the light's colour over the fill's; a large emoji the selected fill at the radius of a bubble
    /// under it.
    func testTheLightIsInTheShapeOfItsBubble() throws {
        let place = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)
        for (outgoing, color) in [(true, KQColor.bubbleOwnSelected), (false, KQColor.bubbleOtherSelected)] {
            let cell = textCell("Salam, see you at the gate", outgoing: outgoing, place: place)
            cell.willShowMenu()
            let light = try XCTUnwrap(cell.bubbleView.light.view)
            XCTAssertTrue(light.color === color)
            XCTAssertEqual(light.corners, cell.bubbleView.corners)
            XCTAssertEqual(light.frame, cell.bubbleView.bounds)
            XCTAssertEqual(cell.bubbleView.subviews.index(of: light), 1, "right over the fill, under everything else")
            XCTAssertEqual(light.alpha, 1)
        }

        XCTAssertTrue(AirBubbleFill.mention.selectedGround === KQColor.bubbleOtherSelected)
        XCTAssertTrue(AirBubbleFill.privateMessage.selectedGround === KQColor.bubbleOtherSelected)

        let picture = pictureCell()
        picture.willShowMenu()
        XCTAssertEqual(picture.bubbleView.lightShape, .picture)
        let scrim = try XCTUnwrap(picture.bubbleView.light.view)
        XCTAssertTrue(scrim.color === KQColor.scrim)
        let views = picture.bubbleView.subviews
        let painted = try XCTUnwrap(picture.bubbleView.pictureCorners)
        XCTAssertEqual(views.index(of: painted), views.index(of: picture.loadingView).map { $0 + 1 })
        XCTAssertEqual(views.index(of: scrim), views.index(of: painted).map { $0 + 1 })
        XCTAssertEqual(painted.frame, picture.loadingView.frame, "the painted corners are not those of the picture")
        XCTAssertTrue(painted.color === AirBubbleFill.own.ground)
        XCTAssertNil(picture.bubbleView.light.pictureCorners)
        let cover = try XCTUnwrap(views.last { $0 is AirBubbleCoverView })
        XCTAssertFalse(cover === painted)
        XCTAssertLessThan(try XCTUnwrap(views.index(of: scrim)), try XCTUnwrap(views.index(of: cover)))

        let captioned = pictureCell(caption: "The gate")
        XCTAssertEqual(captioned.bubbleView.lightShape, .fill)
        captioned.willShowMenu()
        let lit = try XCTUnwrap(captioned.bubbleView.light.pictureCorners)
        let underLight = try XCTUnwrap(captioned.bubbleView.pictureCorners)
        XCTAssertTrue(lit.color === KQColor.bubbleOwnSelected)
        XCTAssertEqual(lit.frame, underLight.frame)
        XCTAssertEqual(lit.corners, underLight.corners)
        XCTAssertEqual(lit.alpha, try XCTUnwrap(captioned.bubbleView.light.view).alpha)
        let order = captioned.bubbleView.subviews
        XCTAssertEqual(order.index(of: lit), order.index(of: underLight).map { $0 + 1 })

        let emoji = textCell("🎉", outgoing: true)
        emoji.willShowMenu()
        XCTAssertEqual(emoji.bubbleView.lightShape, .emoji)
        let ground = try XCTUnwrap(emoji.bubbleView.light.view)
        XCTAssertTrue(ground.color === KQColor.bubbleOwnSelected)
        XCTAssertEqual(ground.corners, AirBubbleCorners(all: KQRadius.bubble))
        XCTAssertTrue(emoji.bubbleView.fillView.isHidden)
    }

    /// The light goes with the menu, unless the bubble is chosen; a row that shows another message has none.
    func testTheLightStaysWhileAnythingHoldsIt() throws {
        UIView.setAnimationsEnabled(false)
        defer {
            UIView.setAnimationsEnabled(true)
        }
        let cell = textCell("Salam")
        cell.willShowMenu()
        XCTAssertTrue(cell.bubbleView.light.isOn)
        cell.willHideMenu()
        XCTAssertFalse(cell.bubbleView.light.isOn)
        XCTAssertTrue(try XCTUnwrap(cell.bubbleView.light.view).isHidden)

        cell.setEditing(true, animated: false)
        cell.setSelected(true, animated: false)
        XCTAssertTrue(cell.bubbleView.light.isOn, "a chosen bubble is not lit")
        AirBubbleLight.glow(on: cell)
        XCTAssertFalse(AirBubbleLight.glows(on: cell), "a chosen bubble is lit anyway")
        cell.willShowMenu()
        cell.willHideMenu()
        XCTAssertTrue(cell.bubbleView.light.isOn, "the menu took the light of the choice")
        cell.setSelected(false, animated: false)
        XCTAssertFalse(cell.bubbleView.light.isOn)

        cell.setSelected(true, animated: false)
        cell.setEditing(false, animated: false)
        XCTAssertFalse(cell.bubbleView.light.isOn, "the choice outlived Select")

        cell.setEditing(true, animated: false)
        cell.setSelected(true, animated: false)
        cell.prepareForReuse()
        XCTAssertFalse(cell.bubbleView.light.isOn)
    }

    /// The copy is the bubble cut by its path, its light on it, nothing of the log at its corners.
    func testTheLiftedCopyIsCutByThePathOfItsBubble() throws {
        let cell = textCell("Salam, see you at the gate at seven", outgoing: true, place: AirBubbleRunPlace(joinsAbove: true, joinsBelow: false))
        let bubble = cell.bubbleView!
        let rest = bubble.liftedImage(of: bubble.bounds, lit: false)
        let lit = bubble.liftedImage(of: bubble.bounds, lit: true)
        XCTAssertEqual(rest.size, bubble.bounds.size)
        XCTAssertEqual(pixel(rest, at: CGPoint(x: 6, y: bubble.bounds.midY)), value(KQColor.bubbleOwn))
        XCTAssertEqual(pixel(lit, at: CGPoint(x: 6, y: bubble.bounds.midY)), value(KQColor.bubbleOwnSelected))
        for corner in [CGPoint(x: 0.4, y: 0.4), CGPoint(x: bubble.bounds.maxX - 0.4, y: 0.4), CGPoint(x: 0.4, y: bubble.bounds.maxY - 0.4)] {
            XCTAssertEqual(pixel(lit, at: corner) & 0xFF, 0, "\(corner)")
        }
        // The inner corner of the run is rounder than the point 3 points in, the outer one is not.
        XCTAssertEqual(pixel(lit, at: CGPoint(x: bubble.bounds.maxX - 3, y: 3)) & 0xFF, 0xFF)
        XCTAssertEqual(pixel(lit, at: CGPoint(x: 3, y: 3)) & 0xFF, 0)
        XCTAssertFalse(bubble.light.isOn, "drawing the copy left the bubble lit")
        XCTAssertTrue(try XCTUnwrap(bubble.light.view).isHidden)
    }

    /// A picture fills its copy to its path: the corners of the log's colour that cut it in the log are not in it; the
    /// corners the bubble paints on its picture in its fill are (MEDIA-BOX.md section 4).
    func testTheLiftedCopyOfAPictureHasNoCornersOfTheLog() throws {
        let cell = pictureCell()
        let bubble = cell.bubbleView
        let cover = try XCTUnwrap(bubble.subviews.last { $0 is AirBubbleCoverView })
        let painted = try XCTUnwrap(bubble.pictureCorners)
        for lit in [false, true] {
            let image = bubble.liftedImage(of: bubble.bounds, lit: lit)
            for corner in [CGPoint(x: 0.4, y: 0.4), CGPoint(x: bubble.bounds.maxX - 0.4, y: 0.4),
                           CGPoint(x: 0.4, y: bubble.bounds.maxY - 0.4), CGPoint(x: bubble.bounds.maxX - 0.4, y: bubble.bounds.maxY - 0.4)] {
                XCTAssertEqual(pixel(image, at: corner) & 0xFF, 0, "\(corner)")
            }
            XCTAssertEqual(pixel(image, at: CGPoint(x: bubble.bounds.midX, y: 0.4)) & 0xFF, 0xFF, "the edge is not filled")
        }
        XCTAssertFalse(cover.isHidden, "the log shows the picture without its corners after a menu")
        // In the copy, a corner of the picture is the bubble's fill, not what lies under the bubble.
        let image = bubble.liftedImage(of: bubble.bounds, lit: false)
        // On the diagonal, 14 from the round's centre: inside the bubble's corner of 16, outside the picture's of 12.
        let corner = CGPoint(x: painted.frame.minX + 2.1, y: painted.frame.minY + 2.1)
        XCTAssertEqual(pixel(image, at: corner), value(bubble.fill.ground), "the corner of the picture in its copy")
    }

    /// The beginning of a message taller than the menu shows, and no more of it.
    func testTheLiftedCopyOfALongMessageIsItsBeginning() throws {
        let cell = textCell((1...40).map { "Line \($0)" }.joined(separator: "\n"))
        let copy = try XCTUnwrap(ChatReactionPopup.messageSnapshot(of: cell, rect: cell.menuTargetRect(), maxHeight: 200) as? AirLiftedBubbleView)
        XCTAssertEqual(copy.bounds.size, CGSize(width: cell.bubbleView.bounds.width, height: 200))
        XCTAssertTrue(copy.fadeColor === KQColor.bubbleOtherSelected)
        let picture = try XCTUnwrap(ChatReactionPopup.messageSnapshot(of: pictureCell(), rect: .zero, maxHeight: 800) as? AirLiftedBubbleView)
        XCTAssertNil(picture.fadeColor, "a picture is cut without a fade")
    }

    // MARK: - Pictures of it

    /// A row as Select shows it, chosen; as the finger moves it to answer; and at rest. The picture is cut by the corners
    /// of the log's colour in all three: the log lies under it.
    func testAPictureInSelectAndUnderASwipe() {
        let place = AirBubbleRunPlace(joinsAbove: true, joinsBelow: true)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let name = style == .dark ? "dark" : "light"
            let chosen = pictureCell(place: place)
            UIView.performWithoutAnimation {
                chosen.setEditing(true, animated: false)
                chosen.setSelected(true, animated: false)
            }
            verifyOnTheLog(chosen, style: style, identifier: "chosen-\(name)")

            let moved = pictureCell(place: place)
            moved.bubbleView.transform = CGAffineTransform(translationX: -48, y: 0)
            verifyOnTheLog(moved, style: style, identifier: "moved-\(name)")
        }
    }

    func testAChosenMessage() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            for outgoing in [true, false] {
                let cell = textCell("Salam, see you at the gate", outgoing: outgoing)
                UIView.performWithoutAnimation {
                    cell.setEditing(true, animated: false)
                    cell.setSelected(true, animated: false)
                }
                verifyOnTheLog(cell, style: style, identifier: "\(outgoing ? "ours" : "theirs")-\(style == .dark ? "dark" : "light")")
            }
        }
    }

    /// The copies a menu lifts, over a ground that is not the log's: a text of a run, a picture, a picture with a caption
    /// and a large emoji.
    func testTheLiftedCopies() {
        let place = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)
        let cells: [(String, ChatMovableDateCell)] = [
            ("text", textCell("Salam, see you at the gate at seven", outgoing: true, place: place)),
            ("picture", pictureCell(place: place)),
            ("caption", pictureCell(caption: "The gate", place: place)),
            ("emoji", textCell("🎉", outgoing: true)),
        ]
        for (name, cell) in cells {
            guard let copy = ChatReactionPopup.messageSnapshot(of: cell, rect: cell.menuTargetRect(), maxHeight: 800) else {
                XCTFail("no copy of \(name)")
                continue
            }
            let ground = UIView(frame: copy.bounds.insetBy(dx: -8, dy: -8))
            ground.bounds.origin = .zero
            ground.backgroundColor = .black
            copy.frame.origin = CGPoint(x: 8, y: 8)
            ground.addSubview(copy)
            FBSnapshotVerifyView(ground, identifier: name)
        }
    }
}

/// How the messages that come in take their places (AirArrivalMotion, AirArrivals).
final class AirArrivalTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheirsRisesAndOursComesOutOfTheField() {
        let theirs = AirArrivalMotion(fromField: false, height: 44, gap: 8, reduceMotion: false)
        XCTAssertEqual(theirs.offset, 8)
        XCTAssertEqual(theirs.duration, KQMotion.state)
        XCTAssertFalse(theirs.movesLog)

        let ours = AirArrivalMotion(fromField: true, height: 44, gap: 8, reduceMotion: false)
        XCTAssertEqual(ours.offset, 52, "its own height and the gap to the field")
        XCTAssertEqual(ours.duration, KQMotion.layout)
        XCTAssertTrue(ours.movesLog)
        XCTAssertEqual(AirArrivalMotion(fromField: true, height: 60, gap: 8, reduceMotion: false).offset, 64, "64 at most")

        for fromField in [true, false] {
            let still = AirArrivalMotion(fromField: fromField, height: 44, gap: 8, reduceMotion: true)
            XCTAssertEqual(still.offset, 0)
            XCTAssertLessThanOrEqual(still.duration, 0.12)
            XCTAssertFalse(still.movesLog)
        }
    }

    /// A flipped log of three rows, as a conversation's, on the screen.
    private func log() throws -> (table: UITableView, rows: ArrivalRows) {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let rows = ArrivalRows()
        let table = UITableView(frame: window.bounds, style: .plain)
        table.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        table.rowHeight = 40
        table.contentInsetAdjustmentBehavior = .never
        table.dataSource = rows
        table.delegate = rows
        window.addSubview(table)
        window.isHidden = false
        table.reloadData()
        table.layoutIfNeeded()
        self.window = window
        return (table, rows)
    }

    private func animations(_ table: UITableView, row: Int) -> [String] {
        return (table.cellForRow(at: IndexPath(row: row, section: 0))?.contentView.layer.animationKeys() ?? []).sorted()
    }

    /// Ours rises from under the log and the rows over it move up by as much as it is tall; theirs rises alone; nothing of
    /// either stays on a row, and no row keeps it once it shows another message.
    func testOursMovesTheLogUpAndTheirsDoesNot() throws {
        try XCTSkipIf(UIAccessibilityIsReduceMotionEnabled())
        let (table, rows) = try log()
        rows.ids.insert("theirs", at: 0)
        rows.arrivals.add(id: "theirs", fromField: false)
        table.reloadData()
        rows.arrivals.moveLog(table, flipped: true) { rows.ids[$0] }
        table.layoutIfNeeded()
        XCTAssertEqual(animations(table, row: 0), ["air.arrival.fade", "air.arrival.rise"])
        XCTAssertEqual(animations(table, row: 1), [])

        rows.ids.insert("ours", at: 0)
        rows.arrivals.add(id: "ours", fromField: true)
        table.reloadData()
        rows.arrivals.moveLog(table, flipped: true) { rows.ids[$0] }
        XCTAssertEqual(animations(table, row: 0), ["air.arrival.fade", "air.arrival.rise"])
        XCTAssertTrue(animations(table, row: 1).contains("air.arrival.shift"), "theirs, which had just come in, stays")
        XCTAssertEqual(animations(table, row: 2), ["air.arrival.shift"])
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 2, section: 0)))
        let shift = try XCTUnwrap(cell.contentView.layer.animation(forKey: "air.arrival.shift") as? CABasicAnimation)
        XCTAssertEqual(shift.fromValue as? CGFloat, 40)
        XCTAssertTrue(shift.isAdditive)
        XCTAssertEqual(shift.duration, KQMotion.layout)
        let rise = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 0, section: 0))?.contentView.layer.animation(forKey: "air.arrival.rise") as? CABasicAnimation)
        XCTAssertEqual(rise.fromValue as? CGFloat, 40, "its own height, the table has no gap under it")

        // A reload under way (a file tells how it goes at once) goes on from where it was.
        table.reloadData()
        table.layoutIfNeeded()
        XCTAssertEqual(animations(table, row: 0), ["air.arrival.fade", "air.arrival.rise"])
        XCTAssertEqual(animations(table, row: 2), ["air.arrival.shift"])
        let again = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 0, section: 0))?.contentView.layer.animation(forKey: "air.arrival.rise"))
        XCTAssertLessThanOrEqual(again.beginTime, rise.beginTime + 0.001, "the motion starts again")

        let over = expectation(description: "the motion is over")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
            over.fulfill()
        }
        wait(for: [over], timeout: 30)
        table.reloadData()
        table.layoutIfNeeded()
        for row in 0..<5 {
            XCTAssertEqual(animations(table, row: row), [], "row \(row)")
            let layer = try XCTUnwrap(table.cellForRow(at: IndexPath(row: row, section: 0))).contentView.layer
            XCTAssertEqual(layer.opacity, 1)
            XCTAssertTrue(CATransform3DIsIdentity(layer.transform))
        }
    }

    /// What leaves the tray rises one by one; a message that was already there stands still.
    func testTheTrayUnloadsOneByOne() throws {
        try XCTSkipIf(UIAccessibilityIsReduceMotionEnabled())
        let (table, rows) = try log()
        rows.ids.insert(contentsOf: ["second", "first"], at: 0)
        rows.arrivals.add(id: "first", fromField: false, delay: 0)
        rows.arrivals.add(id: "second", fromField: false, delay: KQMotion.stagger)
        table.reloadData()
        rows.arrivals.moveLog(table, flipped: true) { rows.ids[$0] }
        table.layoutIfNeeded()
        let layers = (0..<2).compactMap { table.cellForRow(at: IndexPath(row: $0, section: 0))?.contentView.layer }
        let starts = layers.compactMap { $0.animation(forKey: "air.arrival.rise")?.beginTime }
        XCTAssertEqual(starts.count, 2)
        XCTAssertEqual(starts[0] - starts[1], KQMotion.stagger, accuracy: 0.03)
        XCTAssertEqual(animations(table, row: 2), [])
    }
}

private final class ArrivalRows: NSObject, UITableViewDataSource, UITableViewDelegate {
    let arrivals = AirArrivals()
    var ids = ["c", "b", "a"]

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return ids.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        return tableView.dequeueReusableCell(withIdentifier: "row") ?? UITableViewCell(style: .default, reuseIdentifier: "row")
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        cell.transform = tableView.transform
        arrivals.show(cell, in: tableView, flipped: true, id: ids[indexPath.row])
    }
}

// MARK: - The box of a photo or a video alone in its bubble

/// KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box of a photo or a video alone in its bubble against every
/// case of tools/media-box/media_box_vectors.json, as Android's MediaBoxTest and the desktop's test_airmediabox read
/// them: its size (LoadingImageView.previewBox; before its bytes by the shape of its kind), its size in a narrower
/// bubble (BubbleView), and the caption under it, as wide as the box between the paddings (AirBubbleLayout.inner).
final class MediaBoxTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/media-box/media_box_vectors.json")
    }

    private func size(_ value: Any?) throws -> CGSize {
        let two = try XCTUnwrap(value as? [Int])
        XCTAssertEqual(two.count, 2)
        return CGSize(width: two[0], height: two[1])
    }

    func testTheNumbersAreTheContracts() throws {
        let v = try vectors()
        XCTAssertEqual(v["widest"] as? Int, Int(MediaBox.widest))
        XCTAssertEqual(v["highest"] as? Int, Int(MediaBox.highest))
        XCTAssertEqual(v["padding"] as? Int, Int(AirBubbleMetrics.paddingX))
        // Version 2 (section 4): the picture 4 in from its bubble's edges, its corners 12, a caption 10 in.
        XCTAssertEqual(v["inset"] as? Int, Int(AirBubbleMetrics.pictureInset))
        XCTAssertEqual(v["radius"] as? Int, Int(AirBubbleMetrics.pictureRadius))
        XCTAssertEqual(v["captionInset"] as? Int, Int(AirBubbleMetrics.sideUnderPicture))
        // A picture of no known shape yet takes the shape of its kind (docs/LARGE-FILES.md 11.1).
        let unknown = try XCTUnwrap(v["unknownShape"] as? [String: Any])
        XCTAssertEqual(try size(unknown["photo"]), LargeFileRules.boxBeforeShape(of: .photo))
        XCTAssertEqual(try size(unknown["video"]), LargeFileRules.boxBeforeShape(of: .video))
        // The shapes a picture is held between: a box of each is 300 wide, and a picture beyond them takes it.
        let narrowest = try size(v["narrowestShape"])
        let widestShape = try size(v["widestShape"])
        XCTAssertEqual(LoadingImageView.previewBox(for: narrowest), CGSize(width: 300, height: 400))
        XCTAssertEqual(LoadingImageView.previewBox(for: CGSize(width: 2, height: 4)), CGSize(width: 300, height: 400))
        XCTAssertEqual(LoadingImageView.previewBox(for: widestShape), CGSize(width: 300, height: 169))
        XCTAssertEqual(LoadingImageView.previewBox(for: CGSize(width: 4, height: 1)), CGSize(width: 300, height: 169))
        // A file of no shape keeps the square of a file.
        let side = LoadingImageView.Constants.ImageButtonSize
        XCTAssertEqual(LoadingImageView.previewBox(for: .zero), CGSize(width: side, height: side))
    }

    func testEveryCaseHasItsBoxAndItsCaption() throws {
        let v = try vectors()
        let cases = try XCTUnwrap(v["cases"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 17)
        // The fields iOS would not draw yet: none since it draws version 2 (the insets of section 4).
        let pending = Set(((v["pending"] as? [String: Any])?["ios"] as? [String]) ?? [])
        XCTAssertEqual(pending, [], "iOS draws every field of the vectors")
        for one in cases {
            let name = one["name"] as? String ?? ""
            let picture = try size(one["picture"])
            let kind: LargeFileRules.TheirFileKind = (one["kind"] as? String) == "video" ? .video : .photo
            let shape = picture == .zero ? try XCTUnwrap(LargeFileRules.boxBeforeShape(of: kind)) : picture
            let widest = CGFloat(try XCTUnwrap(one["widest"] as? Int))
            let expect = try XCTUnwrap(one["expect"] as? [String: Any])
            let box = MediaBox.within(LoadingImageView.previewBox(for: shape), room: widest)
            XCTAssertEqual(box, try size(expect["box"]), name)
            // The bubble of the picture alone, as it measures itself at most `widest` and its two insets wide: the box
            // is how wide the picture may be, the bubble the box and its insets.
            let bubble = BubbleView()
            bubble.showPicture(UIView(), size: LoadingImageView.previewBox(for: shape))
            let bubbleWidest = widest + 2 * AirBubbleMetrics.pictureInset
            let laidOut = bubble.layout(widest: bubbleWidest)
            XCTAssertEqual(laidOut.picture?.size, box, name)
            if !pending.contains("bubble") {
                XCTAssertEqual(laidOut.size.width, CGFloat(try XCTUnwrap(expect["bubble"] as? Int)), name)
            }
            if !pending.contains("caption") {
                let caption = CGFloat(try XCTUnwrap(expect["caption"] as? Int))
                XCTAssertEqual(AirBubbleLayout.inner(widest: bubbleWidest, picture: box.width), caption, name)
            }
        }
    }
}

/// KHANDAQ (17.12.2026): a jump of the log to a row far off (Show in chat, a search hit) goes by the estimated heights
/// of the rows it has not laid out; where it lands short, the row is put in sight again, now measured
/// (ResumePlaceChatTests, a group taken back to its fifth message of sixty with a search open).
final class AirLogJumpTests: XCTestCase {
    private final class Rows: NSObject, UITableViewDataSource, UITableViewDelegate {
        func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
            return 100
        }

        func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
            return UITableViewCell()
        }

        func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
            return 80
        }
    }

    /// A row far off is put in sight at once, by passes that measure the rows passed: rows four times taller than
    /// their estimate, as a group's with names and tiles.
    func testAJumpFarOffStandsOnItsRowAtOnce() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        let table = UITableView(frame: window.bounds)
        let rows = Rows()
        table.dataSource = rows
        table.delegate = rows
        table.estimatedRowHeight = 20
        window.addSubview(table)
        window.isHidden = false
        table.reloadData()
        table.layoutIfNeeded()

        for row in [95, 55, 5, 99] {
            let far = IndexPath(row: row, section: 0)
            AirLogJump.bring(table, to: far, animated: true)
            XCTAssertTrue((table.indexPathsForVisibleRows ?? []).contains(far), "row \(row) is not in sight at once")
        }
        AirLogJump.bring(table, to: IndexPath(row: 500, section: 0), animated: true)
        XCTAssertTrue((table.indexPathsForVisibleRows ?? []).contains(IndexPath(row: 99, section: 0)),
                      "a row the log does not have moved it")
        window.isHidden = true
    }

    func testAJumpThatLandedShortIsPutOnItsRow() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        let table = UITableView(frame: window.bounds)
        let rows = Rows()
        table.dataSource = rows
        table.delegate = rows
        table.estimatedRowHeight = 20
        window.addSubview(table)
        window.isHidden = false
        table.reloadData()
        table.layoutIfNeeded()

        let far = IndexPath(row: 90, section: 0)
        XCTAssertFalse((table.indexPathsForVisibleRows ?? []).contains(far))
        AirLogJump.settle(table, on: far)
        XCTAssertTrue((table.indexPathsForVisibleRows ?? []).contains(far), "the row is not in sight")

        // In sight: left where it is; a row the log no longer has: nothing.
        let offset = table.contentOffset
        AirLogJump.settle(table, on: far)
        XCTAssertEqual(table.contentOffset, offset)
        AirLogJump.settle(table, on: IndexPath(row: 500, section: 0))
        XCTAssertEqual(table.contentOffset, offset)
        window.isHidden = true
    }
}

/// KHANDAQ (17.12.2026): a tile laid out with no room has no shape. The inset of its empty bounds was CGRect.null, and
/// a rounded rectangle on it gave CoreGraphics NaN three times a tile: 74 000 lines of a full XCTest log, most of them
/// from the rows of the log, where a row without its author's tile still lays the tile out at no size.
final class AirTileShapeTests: XCTestCase {
    func testATileWithNoRoomHasNoShapeAndOneWithRoomAFiniteOne() throws {
        let half = KQStroke.hairline / 2
        XCTAssertFalse(AirTileView.hasRoom(CGRect.zero.insetBy(dx: half, dy: half)), "the inset of no room is null")
        XCTAssertFalse(AirTileView.hasRoom(.null))
        XCTAssertFalse(AirTileView.hasRoom(.infinite))
        XCTAssertFalse(AirTileView.hasRoom(CGRect(x: 0, y: 0, width: 0, height: 10)))
        XCTAssertTrue(AirTileView.hasRoom(CGRect(x: half, y: half, width: 32 - 2 * half, height: 32 - 2 * half)))

        let tile = AirTileView(side: KQSize.tileSender)
        tile.configure(style: .person(initials: "A", tone: 2), photo: nil)
        let shapes = (tile.layer.sublayers ?? []).compactMap { $0 as? CAShapeLayer }
        XCTAssertEqual(shapes.count, 2, "the fill and the border")
        for size in [CGSize.zero, CGSize(width: 0.4, height: 0.4), CGSize(width: 32, height: 0)] {
            tile.frame = CGRect(origin: .zero, size: size)
            tile.setNeedsLayout()
            tile.layoutIfNeeded()
            XCTAssertTrue(shapes.allSatisfy { $0.path == nil }, "a shape with no room at \(size)")
        }
        tile.frame = CGRect(x: 0, y: 0, width: 32, height: 32)
        tile.setNeedsLayout()
        tile.layoutIfNeeded()
        for shape in shapes {
            let box = try XCTUnwrap(shape.path, "no shape with room").boundingBoxOfPath
            XCTAssertTrue(box.minX.isFinite && box.minY.isFinite && box.width > 0 && box.height > 0, "\(box)")
        }
    }

    /// KHANDAQ (18.12.2026): a tile with corners of 34 % of its side (KQRatio.avatarCorner) is a rounded square as
    /// the kit's, at the size of an author, of a row and of 96 (You, a contact's profile, a group's header):
    /// UIBezierPath drew it a circle past a third of the side. A group's tile is single, as the kit's (X3), with
    /// nothing drawn outside its bounds.
    func testATileIsARoundedSquareAtEverySizeAndAGroupsTileIsSingle() throws {
        for side in [KQSize.tileSender, KQSize.tileRow, KQSize.avatarLarge] {
            let tile = AirTileView(side: side, cornerRadius: side * KQRatio.avatarCorner)
            tile.frame = CGRect(x: 0, y: 0, width: side, height: side)
            tile.configure(style: .group(initials: "BC", tone: 2), photo: nil)
            tile.setNeedsLayout()
            tile.layoutIfNeeded()
            let shapes = (tile.layer.sublayers ?? []).compactMap { $0 as? CAShapeLayer }
            XCTAssertEqual(shapes.count, 2, "\(side): a group's tile is not single")
            for shape in shapes {
                let path = try XCTUnwrap(shape.path, "\(side): no shape")
                XCTAssertTrue(tile.bounds.contains(path.boundingBoxOfPath), "\(side): drawn outside the tile")
                // Inside the corner of a rounded square of 34 %, outside a circle of the side.
                XCTAssertTrue(path.contains(CGPoint(x: side * 0.13, y: side * 0.13)), "\(side): the tile is a circle")
                // The corner itself is still cut.
                XCTAssertFalse(path.contains(CGPoint(x: side * 0.02, y: side * 0.02)), "\(side): the corner is square")
            }
        }
    }

    /// KHANDAQ (21.12.2026, main): a tile whose place names nothing has the kit's corners, 34 % of its side, and the
    /// letters of the rows of that side. The rows that named nothing had the corners of a control (7) and the letters
    /// of a caption, so a message found, a member of a group, a contact to invite, the rows of an ID in the command
    /// line and your card in Settings stood squarer than the list of chats and Contacts.
    func testATileWhosePlaceNamesNothingHasTheKitsCornersAndLetters() throws {
        func letters(_ tile: AirTileView) throws -> CGFloat {
            return try XCTUnwrap(tile.subviews.compactMap { $0 as? UILabel }.first).font.pointSize
        }
        let sizes: [(CGFloat, UIFont)] = [(KQSize.tileSender, KQFont.font(.caption, weight: 600)),
                                          (KQSize.tileHeader, KQFont.font(.label, weight: 600)),
                                          (KQSize.tileRow, KQFont.font(.label, weight: 600)),
                                          (KQSize.tilePhone, KQFont.font(.body, weight: 600))]
        for (side, font) in sizes {
            let tile = AirTileView(side: side)
            XCTAssertEqual(tile.currentCornerRadius, side * KQRatio.avatarCorner, accuracy: 0.001, "\(side)")
            XCTAssertEqual(try letters(tile), font.pointSize, accuracy: 0.001, "\(side)")
        }

        let member = AirGroupMember(peerId: 1, name: "Amina", publicKey: "", role: .user, isOnline: true, lastSeen: 0,
                                    isSelf: false)
        let contact = AirInviteCandidate(friendNumber: 1, publicKey: "A", name: "Amina", isOnline: true,
                                         isMember: false)
        let chat = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        let found = AirMessageCell(style: .default, reuseIdentifier: AirMessageCell.reuseIdentifier)
        let person = AirContactPerson(publicKey: "A", name: "Amina", reach: .away(secondsAgo: 3600), avatarData: nil,
                                      tone: 1)
        // Each row beside the one that named its corners and letters before, of the same side.
        let rows: [(String, UIView, UIView)] = [
            ("a message found", found.contentView, chat.contentView),
            ("a row of an ID", AirCommandIdRow(kind: .member), chat.contentView),
            ("your card in Settings", AirSettingsProfileCard(), chat.contentView),
            ("a member", AirGroupMemberRow(member: member, status: "online", opens: true),
             AirContactRow(person: person, photo: nil)),
            ("a contact to invite", AirInviteRow(candidate: contact), AirContactRow(person: person, photo: nil)),
        ]
        for (name, row, model) in rows {
            let tile = try XCTUnwrap(AirTileShapeTests.tile(in: row), name)
            let like = try XCTUnwrap(AirTileShapeTests.tile(in: model), name)
            XCTAssertEqual(tile.intrinsicContentSize, like.intrinsicContentSize, "\(name): the side")
            XCTAssertEqual(tile.currentCornerRadius, like.currentCornerRadius, accuracy: 0.001, "\(name): the corners")
            XCTAssertEqual(try letters(tile), try letters(like), accuracy: 0.001, "\(name): the letters")
        }
    }

    /// The first tile of a view.
    static func tile(in view: UIView) -> AirTileView? {
        return view.subviews.compactMap { $0 as? AirTileView ?? tile(in: $0) }.first
    }

    /// Photos of every shape: taller than wide, wider than tall, smaller than a point and far larger than any tile.
    static let photosOfEveryShape: [(String, UIImage)] = [
        ("tall", picture(width: 60, height: 900)), ("wide", picture(width: 900, height: 60)),
        ("tiny", picture(width: 2, height: 2)), ("huge", picture(width: 2400, height: 2400)),
    ]

    /// A picture of stripes the size given, at scale 1, so its points are its pixels.
    static func picture(width: CGFloat, height: CGFloat) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor(red: 0.85, green: 0.55, blue: 0.3, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
            UIColor(red: 0.2, green: 0.35, blue: 0.5, alpha: 1).setFill()
            for stripe in stride(from: CGFloat(0), to: max(width, height), by: max(1, max(width, height) / 8)) {
                context.fill(width > height ? CGRect(x: stripe, y: 0, width: max(1, width / 16), height: height)
                                            : CGRect(x: 0, y: stripe, width: width, height: max(1, height / 16)))
            }
        }
    }

    /// KHANDAQ (TestFlight 143044): a photo never sizes its tile: beside its words in a row, as the rows of the app
    /// hold it (centred, its side its own), a tile with a photo of any shape keeps its side; on the Contacts page a
    /// tall photo had stretched it down the screen.
    func testAPhotoOfAnyShapeLeavesATileItsSide() {
        for side in [KQSize.tileSender, KQSize.tileRow, KQSize.tilePhone, KQSize.avatarLarge] {
            for (shape, photo) in AirTileShapeTests.photosOfEveryShape {
                let tile = AirTileView(side: side, cornerRadius: side * KQRatio.avatarCorner)
                tile.configure(style: .person(initials: "AR", tone: 1), photo: photo)
                // Held across as the rows hold it, nothing holding it down: as on the Contacts page.
                tile.setContentHuggingPriority(.required, for: .horizontal)
                let words = UILabel()
                words.text = "AbdurRahman"
                let row = UIStackView(arrangedSubviews: [tile, words])
                row.axis = .horizontal
                row.alignment = .center
                row.spacing = KQSpace.x12
                let size = row.systemLayoutSizeFitting(CGSize(width: 390, height: 0),
                                                       withHorizontalFittingPriority: .required,
                                                       verticalFittingPriority: .fittingSizeLevel)
                row.frame = CGRect(origin: .zero, size: size)
                row.layoutIfNeeded()
                XCTAssertEqual(tile.frame.width, side, accuracy: 0.5, "\(side), \(shape): the width")
                XCTAssertEqual(tile.frame.height, side, accuracy: 0.5, "\(side), \(shape): the height")
                XCTAssertLessThanOrEqual(size.height, max(side, words.intrinsicContentSize.height) + 0.5,
                                         "\(side), \(shape): the row grew with the photo")
            }
        }
    }

    /// The rows that show a person's photo keep their height and their tile's side with a photo of any shape: the
    /// Contacts page, a member of a group, a row of the chat list.
    func testTheRowsWithAPhotoKeepTheirHeightAndTheirTilesSide() throws {
        func laidOut(_ view: UIView) -> CGSize {
            let size = view.systemLayoutSizeFitting(CGSize(width: 390, height: 0),
                                                    withHorizontalFittingPriority: .required,
                                                    verticalFittingPriority: .fittingSizeLevel)
            view.frame = CGRect(origin: .zero, size: size)
            view.layoutIfNeeded()
            return size
        }
        let person = AirContactPerson(publicKey: "A", name: "AbdurRahman", reach: .away(secondsAgo: 3600),
                                      avatarData: nil, tone: 1)
        let member = AirGroupMember(peerId: 1, name: "AbdurRahman", publicKey: "", role: .user, isOnline: true,
                                    lastSeen: 0, isSelf: false)
        let contactHeight = laidOut(AirContactRow(person: person, photo: nil)).height
        let memberHeight = laidOut(AirGroupMemberRow(member: member, status: "online", opens: true)).height
        for (shape, photo) in AirTileShapeTests.photosOfEveryShape {
            let contact = AirContactRow(person: person, photo: photo)
            XCTAssertEqual(laidOut(contact).height, contactHeight, accuracy: 0.5, "Contacts, \(shape): its height")
            let contactTile = try XCTUnwrap(AirTileShapeTests.tile(in: contact))
            XCTAssertEqual(contactTile.frame.size.width, KQSize.tileRow, accuracy: 0.5, "Contacts, \(shape)")
            XCTAssertEqual(contactTile.frame.size.height, KQSize.tileRow, accuracy: 0.5, "Contacts, \(shape)")

            let memberRow = AirGroupMemberRow(member: member, status: "online", opens: true, photo: photo)
            XCTAssertEqual(laidOut(memberRow).height, memberHeight, accuracy: 0.5, "a member, \(shape): its height")
            let memberTile = try XCTUnwrap(AirTileShapeTests.tile(in: memberRow))
            XCTAssertEqual(memberTile.frame.size.height, KQSize.tileRow, accuracy: 0.5, "a member, \(shape)")

            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            let entry = AirEntry(id: "p1", kind: .direct, title: "AbdurRahman", reach: .direct, preview: "Salam",
                                 previewStyle: .message, lastDelivery: nil, timeText: "12:00", activity: 1,
                                 transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil, tone: 1)
            cell.configure(with: entry, photo: photo)
            cell.frame = CGRect(x: 0, y: 0, width: 390, height: 77)
            cell.layoutIfNeeded()
            let cellTile = try XCTUnwrap(AirTileShapeTests.tile(in: cell.contentView))
            XCTAssertEqual(cellTile.frame.size.height, KQSize.tilePhone, accuracy: 0.5, "a chat row, \(shape)")
            XCTAssertEqual(cellTile.frame.size.width, KQSize.tilePhone, accuracy: 0.5, "a chat row, \(shape)")
        }
    }
}
