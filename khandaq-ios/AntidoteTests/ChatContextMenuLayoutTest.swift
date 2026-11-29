// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #56, 29.11.2026): where the long-press menu of a message puts its parts (ChatContextMenuLayout) on the
 screen of an iPhone 17 Pro: the reaction bar, the message on its plate, the card of the actions, one under another
 between the navigation bar and the field. A long message was squeezed between the bar and the card, and the rest of
 it ran on under the field (tester, iOS 1.4.34).
 */
class ChatContextMenuLayoutTest: XCTestCase {
    private typealias Layout = ChatContextMenuLayout

    /// The view of a conversation on an iPhone 17 Pro: the status and navigation bars over the log, the home indicator.
    private static let bounds = CGRect(x: 0, y: 0, width: 402, height: 874)
    private static let safeArea = UIEdgeInsets(top: 62 + 44, left: 0, bottom: 34, right: 0)
    /// The top of the field, the bottom of the log.
    private static let fieldTop: CGFloat = 784
    /// The top of the field raised onto the keyboard.
    private static let fieldTopOverTheKeyboard: CGFloat = 482
    private static let barSize = CGSize(width: 340, height: ChatReactionBar.barHeight)
    /// Reply, copy, edit, pin, forward, select and delete.
    private static let cardSize = CGSize(width: 250, height: 7 * 48)

    /// The room of the menu: under the navigation bar, over the field.
    private let top = ChatContextMenuLayoutTest.safeArea.top + Layout.margin
    private let bottom = ChatContextMenuLayoutTest.fieldTop - Layout.margin
    private let barRoom = ChatReactionBar.barHeight + Layout.spacing

    func testAShortMessageWithRoomAroundItKeepsItsPlace() throws {
        let message = CGRect(x: 16, y: 300, width: 370, height: 30)
        let layout = menu(over: message)

        XCTAssertEqual(layout.contentFrame, message)
        XCTAssertFalse(layout.isClipped)
        XCTAssertEqual(layout.plateFrame, message.insetBy(dx: -Layout.platePadding, dy: -Layout.platePadding))
        XCTAssertEqual(try XCTUnwrap(layout.barFrame).maxY + Layout.spacing, layout.plateFrame.minY)
        XCTAssertEqual(layout.cardFrame.minY, layout.plateFrame.maxY + Layout.spacing)
        XCTAssertEqual(layout.cardFrame.size, ChatContextMenuLayoutTest.cardSize)
        XCTAssertEqual(problems(of: layout, over: message), [])
    }

    /// The newest message stands just over the field: the menu rises for the card to stay over the field too.
    func testTheNewestMessageRisesForTheCardToStayOverTheField() {
        let message = CGRect(x: 16, y: 744, width: 370, height: 30)
        let layout = menu(over: message)

        XCTAssertEqual(layout.cardFrame.maxY, bottom)
        XCTAssertEqual(layout.cardFrame.size, ChatContextMenuLayoutTest.cardSize)
        XCTAssertLessThan(layout.contentFrame.minY, message.minY)
        XCTAssertEqual(layout.contentFrame.size, message.size)
        XCTAssertFalse(layout.isClipped)
        XCTAssertEqual(problems(of: layout, over: message), [])
    }

    func testAMessageUnderTheNavigationBarMovesDownForTheBar() throws {
        let message = CGRect(x: 16, y: 110, width: 370, height: 30)
        let layout = menu(over: message)

        XCTAssertEqual(try XCTUnwrap(layout.barFrame).minY, top)
        XCTAssertEqual(layout.contentFrame.minY, top + barRoom + Layout.platePadding)
        XCTAssertEqual(layout.contentFrame.size, message.size)
        XCTAssertEqual(problems(of: layout, over: message), [])
    }

    /// The case of the tester: a message far taller than the screen, its beginning out of sight over the log. Its
    /// beginning stands at the top of the plate at the width of the message, the rest is cut and fades out, and the
    /// whole card stays over the field.
    func testAVeryLongMessageShowsItsBeginningAtTheTopOfThePlate() throws {
        let message = CGRect(x: 16, y: -708, width: 370, height: 1456)
        let layout = menu(over: message)

        XCTAssertEqual(try XCTUnwrap(layout.barFrame).minY, top)
        XCTAssertEqual(layout.plateFrame.minY, top + barRoom)
        XCTAssertEqual(layout.contentFrame.minY, layout.plateFrame.minY + Layout.platePadding)
        XCTAssertEqual(layout.contentFrame.minX, message.minX)
        XCTAssertEqual(layout.contentFrame.width, message.width)
        // Every point between the bar and the card that is not the padding of the plate or the spacing under it.
        XCTAssertEqual(layout.contentFrame.height,
                       bottom - ChatContextMenuLayoutTest.cardSize.height - Layout.spacing - Layout.platePadding
                           - layout.contentFrame.minY)
        XCTAssertTrue(layout.isClipped)
        XCTAssertEqual(layout.cardFrame.maxY, bottom)
        XCTAssertEqual(layout.cardFrame.size, ChatContextMenuLayoutTest.cardSize)
        XCTAssertEqual(problems(of: layout, over: message), [])
    }

    /// A message of a few lines near the field is shown whole: the menu rises, nothing is cut.
    func testAMediumMessageIsShownWhole() {
        let message = CGRect(x: 16, y: 500, width: 370, height: 220)
        let layout = menu(over: message)

        XCTAssertEqual(layout.contentFrame.size, message.size)
        XCTAssertFalse(layout.isClipped)
        XCTAssertEqual(layout.cardFrame.maxY, bottom)
        XCTAssertEqual(problems(of: layout, over: message), [])
    }

    /// With the keyboard up the room is short: the card gives way and scrolls, the message keeps two lines, and all of
    /// it stays over the field on the keyboard.
    func testOverTheKeyboardTheCardGivesWayToTwoLinesOfTheMessage() {
        let limit = ChatContextMenuLayoutTest.fieldTopOverTheKeyboard
        let message = CGRect(x: 16, y: -708, width: 370, height: 1456)
        let layout = menu(over: message, bottomLimit: limit)

        XCTAssertEqual(layout.contentFrame.height, Layout.minimumContentHeight)
        XCTAssertTrue(layout.isClipped)
        XCTAssertLessThan(layout.cardFrame.height, ChatContextMenuLayoutTest.cardSize.height)
        XCTAssertGreaterThanOrEqual(layout.cardFrame.height, Layout.minimumCardHeight)
        XCTAssertEqual(layout.cardFrame.maxY, limit - Layout.margin)
        XCTAssertEqual(problems(of: layout, over: message, bottomLimit: limit), [])

        let short = CGRect(x: 16, y: 300, width: 370, height: 30)
        let shortLayout = menu(over: short, bottomLimit: limit)
        XCTAssertEqual(shortLayout.contentFrame.size, short.size, "a short message is shown whole")
        XCTAssertFalse(shortLayout.isClipped)
        XCTAssertEqual(shortLayout.cardFrame.maxY, limit - Layout.margin)
        XCTAssertEqual(problems(of: shortLayout, over: short, bottomLimit: limit), [])
    }

    /// A room without space for two lines of the message (the keyboard of a phone on its side) leaves the plate out,
    /// and the card takes the room under the bar.
    func testInARoomWithoutSpaceForTwoLinesTheCardTakesIt() throws {
        let limit: CGFloat = 300
        let message = CGRect(x: 16, y: 200, width: 370, height: 400)
        let layout = menu(over: message, bottomLimit: limit)

        XCTAssertEqual(layout.plateFrame.height, 0)
        XCTAssertEqual(layout.contentFrame.height, 0)
        XCTAssertEqual(try XCTUnwrap(layout.barFrame).minY, top)
        XCTAssertEqual(layout.cardFrame.minY, top + barRoom)
        XCTAssertEqual(layout.cardFrame.maxY, limit - Layout.margin)
        XCTAssertEqual(problems(of: layout, over: message, bottomLimit: limit), [])
    }

    /// A private message of a group has no bar: the plate stands at the top of the room.
    func testWithoutTheBarThePlateStandsAtTheTopOfTheRoom() {
        let message = CGRect(x: 16, y: -708, width: 370, height: 1456)
        let layout = menu(over: message, bar: false)

        XCTAssertNil(layout.barFrame)
        XCTAssertEqual(layout.plateFrame.minY, top)
        XCTAssertTrue(layout.isClipped)
        XCTAssertEqual(layout.cardFrame.maxY, bottom)
        XCTAssertEqual(problems(of: layout, over: message, bar: false), [])
    }

    /// The card keeps to the start of the message and the bar to its middle, both on the screen, for a message at the
    /// start of the row and one at its end.
    func testTheBarAndTheCardFollowTheMessageAndStayOnTheScreen() throws {
        let left = ChatContextMenuLayoutTest.safeArea.left + Layout.sideMargin
        let right = ChatContextMenuLayoutTest.bounds.maxX - ChatContextMenuLayoutTest.safeArea.right - Layout.sideMargin

        let atTheStart = menu(over: CGRect(x: 16, y: 300, width: 180, height: 30))
        XCTAssertEqual(atTheStart.cardFrame.minX, 16)
        XCTAssertEqual(try XCTUnwrap(atTheStart.barFrame).minX, left)

        let atTheEnd = menu(over: CGRect(x: 206, y: 300, width: 180, height: 30))
        XCTAssertEqual(atTheEnd.cardFrame.maxX, right)
        XCTAssertEqual(try XCTUnwrap(atTheEnd.barFrame).maxX, right)
    }

    /// The plate is the message with its padding, cut only by the edges of the screen; the message on it keeps its
    /// own width, never narrower.
    func testThePlateIsTheMessageWithItsPadding() {
        let message = CGRect(x: 16, y: 300, width: 370, height: 30)
        XCTAssertEqual(menu(over: message).plateFrame, CGRect(x: 8, y: 292, width: 386, height: 46))

        let wholeRow = CGRect(x: 0, y: 300, width: 402, height: 30)
        let layout = menu(over: wholeRow)
        XCTAssertEqual(layout.plateFrame.minX, 0)
        XCTAssertEqual(layout.plateFrame.maxX, 402)
        XCTAssertEqual(layout.contentFrame.width, 402)
    }

    /// Wherever a message of any height stands, over the screen or past either end of it, with the keyboard down or up,
    /// with the bar or without it: every part of the menu stands in the room, one under another, and the plate shows
    /// the beginning of the message at its own width, two lines of it at the least.
    func testEveryMessageAnywhereGetsAMenuInTheRoom() {
        var found: [String] = []
        for limit in [Optional(ChatContextMenuLayoutTest.fieldTop), ChatContextMenuLayoutTest.fieldTopOverTheKeyboard, nil] {
            for bar in [true, false] {
                for height in [CGFloat(22), 30, 120, 260, 400, 1456, 4000] {
                    for y in stride(from: CGFloat(-4000), through: 900, by: 53) {
                        for (x, width) in [(CGFloat(16), CGFloat(370)), (16, 180), (206, 180)] {
                            let message = CGRect(x: x, y: y, width: width, height: height)
                            let layout = menu(over: message, bottomLimit: limit, bar: bar)
                            var problems = self.problems(of: layout, over: message, bottomLimit: limit, bar: bar)
                            if layout.contentFrame.height < min(height, Layout.minimumContentHeight) {
                                problems.append("less than two lines shown")
                            }
                            found += problems.map { "\($0) (\(message), limit \(String(describing: limit)), bar \(bar))" }
                        }
                    }
                }
            }
        }
        XCTAssertEqual(Array(found.prefix(5)), [], "\(found.count) problems")
    }

    private func menu(over message: CGRect, bottomLimit: CGFloat? = ChatContextMenuLayoutTest.fieldTop,
                      bar: Bool = true) -> Layout {
        return Layout(bounds: ChatContextMenuLayoutTest.bounds, safeArea: ChatContextMenuLayoutTest.safeArea,
                      bottomLimit: bottomLimit, message: message, barSize: bar ? ChatContextMenuLayoutTest.barSize : nil,
                      cardSize: ChatContextMenuLayoutTest.cardSize)
    }

    /// What breaks the rules of every menu: a part out of the room, parts over each other, the message narrower than
    /// itself or not from its beginning.
    private func problems(of layout: Layout, over message: CGRect,
                          bottomLimit: CGFloat? = ChatContextMenuLayoutTest.fieldTop, bar: Bool = true) -> [String] {
        let tolerance: CGFloat = 0.001
        let bounds = ChatContextMenuLayoutTest.bounds
        let safeArea = ChatContextMenuLayoutTest.safeArea
        let top = bounds.minY + safeArea.top + Layout.margin
        let bottom = min(bounds.maxY - safeArea.bottom, bottomLimit ?? .greatestFiniteMagnitude) - Layout.margin
        var problems: [String] = []
        var parts: [(String, CGRect)] = []
        if let barFrame = layout.barFrame {
            parts.append(("bar", barFrame))
        }
        else if bar {
            problems.append("no bar")
        }
        let plate = layout.plateFrame
        if plate.height > 0 {
            parts.append(("plate", plate))
        }
        parts.append(("card", layout.cardFrame))
        for (name, frame) in parts {
            if frame.minY < top - tolerance || frame.maxY > bottom + tolerance {
                problems.append("\(name) out of the room vertically")
            }
            if frame.minX < bounds.minX - tolerance || frame.maxX > bounds.maxX + tolerance {
                problems.append("\(name) off the screen")
            }
        }
        for (upper, lower) in zip(parts, parts.dropFirst()) where upper.1.maxY + Layout.spacing > lower.1.minY + tolerance {
            problems.append("\(upper.0) over \(lower.0)")
        }
        let content = layout.contentFrame
        if content.minX != message.minX || content.width != message.width {
            problems.append("the message is not at its own width")
        }
        if content.height > message.height + tolerance || content.height < 0 {
            problems.append("the message shown is not a part of it")
        }
        if layout.isClipped != (content.height < message.height) {
            problems.append("the fade does not follow the cut")
        }
        if plate.height > 0 {
            if abs(content.minY - (plate.minY + Layout.platePadding)) > tolerance
                || abs(content.maxY - (plate.maxY - Layout.platePadding)) > tolerance {
                problems.append("the message does not fill its plate")
            }
            if plate.minX > content.minX + tolerance || plate.maxX < content.maxX - tolerance {
                problems.append("the plate is narrower than the message")
            }
        }
        else if content.height > 0 {
            problems.append("a message shown without its plate")
        }
        return problems
    }
}
