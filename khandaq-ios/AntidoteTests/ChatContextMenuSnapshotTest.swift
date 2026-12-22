// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #56, 29.11.2026): the long-press menu of a message over the log of a conversation with one person, on
 the screen of an iPhone 17 Pro. A long message was squeezed, and the rest of it ran on under the field (tester, iOS
 1.4.34). Now the reaction bar, the message lifted at its own width and the card of the actions stand one
 under another over the field and the keyboard, and a message taller than the room shows its beginning and fades out
 at its bottom. Short, medium and very long messages, the other person's and ours, with the keyboard down
 and up, in the light and in the dark. Where each part goes is ChatContextMenuLayoutTest's. KHANDAQ (inbox #186,
 21.12.2026): the screen under the dim is blurred, and only the message, the bar and the card are clear
 (ChatMenuBlurTests).
 */
final class ChatContextMenuSnapshotTest: SnapshotBaseTest {
    fileprivate struct Entry {
        let text: String
        let isOutgoing: Bool
    }

    /// A conversation on the screen: the log over the field, as ChatPrivateController lays them out.
    private struct Screen {
        let window: UIWindow
        let host: UIView
        let table: UITableView
        let field: UIView
        let style: UIUserInterfaceStyle
    }

    private static let screenBounds = CGRect(x: 0, y: 0, width: 402, height: 874)
    /// The status and navigation bars over the log, the home indicator under the field.
    private static let safeArea = UIEdgeInsets(top: 62 + 44, left: 0, bottom: 34, right: 0)
    private static let fieldHeight: CGFloat = 56
    /// The keyboard of an iPhone 17 Pro with its row of suggestions.
    private static let keyboardHeight: CGFloat = 336

    private static let shortText = "See you at the gate at 19:30."
    private static let mediumText = "Salam! Here is the plan for tomorrow: we meet at the gate at 19:30, then walk to the "
        + "old bridge together. Bring water and a warm jacket, it gets cold near the river after maghrib. If you are "
        + "late, write here and we will wait for you at the bridge."
    private static let veryLongText = (1...70).map { String(format: "%02d. A line of a very long message, every word kept.", $0) }
        .joined(separator: "\n")
    /// What the conversation said before, over the message of each picture.
    private static let earlier = [
        Entry(text: "Where do we meet?", isOutgoing: true),
        Entry(text: "Salam! Are we still on for tonight?", isOutgoing: false),
    ]
    /// What the conversation said after a message, under it, enough for the menu to stand around it.
    private static let later = [
        Entry(text: "Only water.", isOutgoing: true),
        Entry(text: "Should I bring anything?", isOutgoing: false),
        Entry(text: "Then we walk together.", isOutgoing: true),
        Entry(text: "Ten minutes on foot.", isOutgoing: true),
        Entry(text: "Is the bridge far from the gate?", isOutgoing: false),
        Entry(text: "Great, see you there.", isOutgoing: false),
        Entry(text: "I will bring tea.", isOutgoing: true),
        Entry(text: "Done.", isOutgoing: true),
        // KHANDAQ (wave 1, 30.11.2026): the card has a row more (ChatMessageMenu), and the room under the message with it.
        Entry(text: "Okay.", isOutgoing: false),
        // KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2): Save to Saved Messages, one more row, and its room.
        Entry(text: "Inshallah.", isOutgoing: true),
    ]
    /// KHANDAQ (inbox #96, 01.12.2026): messages with a link, as in the tester's video.
    private static let inviteText = "https://t.me/+2Mq8Om-abc"
    private static let profileText = "Here is my profile: https://khandaq.org/u#1A5A1A5A"

    private var window: UIWindow?
    private var log: ChatContextMenuLog?
    private var popup: ChatReactionPopup?

    override func tearDown() {
        popup?.dismiss(animated: false)
        popup = nil
        window?.isHidden = true
        window = nil
        log = nil
        super.tearDown()
    }

    /// A message with room around it: the menu stands around it where the log shows it.
    func testAShortIncomingMessageKeepsItsPlace() {
        runChecks {
            let later = ChatContextMenuSnapshotTest.later
            let screen = try conversation(later + [Entry(text: ChatContextMenuSnapshotTest.shortText, isOutgoing: false)],
                                          style: .light)
            let message = try openMenu(onEntry: later.count, of: screen)
            let lifted = try XCTUnwrap(menuParts(of: screen)).message
            XCTAssertEqual(lifted.frame.minY, message.minY, accuracy: 0.5)
            XCTAssertEqual(lifted.frame.size, message.size)
            verify(screen)
        }
    }

    /// The newest message, just over the field: the menu rises for its card to stay over the field.
    func testTheNewestOutgoingMessageRisesOverTheFieldInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.shortText, isOutgoing: true)], style: .dark)
            let message = try openMenu(onEntry: 0, of: screen)
            let lifted = try XCTUnwrap(menuParts(of: screen)).message
            XCTAssertLessThan(lifted.frame.minY, message.minY - 100)
            XCTAssertEqual(lifted.frame.size, message.size)
            verify(screen)
        }
    }

    func testAMediumIncomingMessageIsShownWhole() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.mediumText, isOutgoing: false)], style: .light)
            let message = try openMenu(onEntry: 0, of: screen)
            let lifted = try XCTUnwrap(menuParts(of: screen)).message
            XCTAssertEqual(lifted.frame.size, message.size)
            verify(screen)
        }
    }

    /// The case of the tester: the beginning of the message, out of sight over the log, under
    /// the bar at the top of the room, the rest cut and faded out over the whole card.
    func testAVeryLongIncomingMessageShowsItsBeginningAndFades() {
        runChecks {
            let screen = try conversation([Entry(text: "Thank you, I will read it tonight.", isOutgoing: true),
                                           Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: false)],
                                          style: .light)
            let message = try openMenu(onEntry: 1, of: screen)
            XCTAssertLessThan(message.minY, 0, "the beginning of the message is out of sight")
            let parts = try XCTUnwrap(menuParts(of: screen))
            XCTAssertEqual(parts.bar.frame.minY, ChatContextMenuSnapshotTest.safeArea.top + ChatContextMenuLayout.margin)
            XCTAssertLessThan(parts.message.frame.height, message.height)
            // Redesign v2: a row of the card is the kit's menu row (KQSize.menuRow, 54; it was 48).
            XCTAssertEqual(parts.card.frame.height, 8 * ChatReactionPopup.menuRowHeight, "the whole card, without Edit")
            verify(screen)
        }
    }

    func testAVeryLongOutgoingMessageInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: true)], style: .dark)
            let message = try openMenu(onEntry: 0, of: screen)
            let parts = try XCTUnwrap(menuParts(of: screen))
            XCTAssertLessThan(parts.message.frame.height, message.height)
            XCTAssertEqual(parts.card.frame.height,
                           9 * ChatReactionPopup.menuRowHeight + ChatReactionPopup.menuFooterHeight,
                           "the whole card, with Edit and the footer")
            verify(screen)
        }
    }

    /// A keyboard comes up while the menu is open, and the field rises onto it: the menu rises with the field, the card
    /// gives way and scrolls, and the message keeps two lines. (The expand button of the bar raised such a keyboard, the
    /// one of any emoji, until B2: its list takes the place of the bar and the card now.)
    func testTheMenuOfAVeryLongMessageRisesOverTheKeyboard() {
        runChecks {
            let screen = try conversation([Entry(text: "Thank you, I will read it tonight.", isOutgoing: true),
                                           Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: false)],
                                          style: .light)
            try openMenu(onEntry: 1, of: screen)
            raiseTheKeyboard(over: screen)
            let parts = try XCTUnwrap(menuParts(of: screen))
            XCTAssertLessThan(parts.card.frame.height, 7 * ChatReactionPopup.menuRowHeight)
            XCTAssertEqual(parts.message.frame.height, ChatContextMenuLayout.minimumContentHeight, "two lines")
            verify(screen)
        }
    }

    func testTheMenuOfAMediumOutgoingMessageRisesOverTheKeyboardInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.mediumText, isOutgoing: true)], style: .dark)
            try openMenu(onEntry: 0, of: screen)
            raiseTheKeyboard(over: screen)
            verify(screen)
        }
    }

    /// KHANDAQ (inbox #96, 01.12.2026): a long press on a message with a link opened the menu of the system over a white
    /// block (ChatLinkLongPressTests); the menu of the message stands around it as around any other, the message lifted
    /// whole, its link as the log shows it, with nothing white at the end of it. Since 01.12.2026 the card has Copy Link
    /// under Copy Text.
    func testTheMenuOfAMessageWithALink() {
        runChecks {
            let later = ChatContextMenuSnapshotTest.later
            let screen = try conversation(later + [Entry(text: ChatContextMenuSnapshotTest.inviteText, isOutgoing: false)],
                                          style: .light)
            try waitForLinks(in: screen)
            try openMenu(onEntry: later.count, of: screen)
            verify(screen)
        }
    }

    func testTheMenuOfOurMessageWithALinkInTheDark() {
        runChecks {
            let later = ChatContextMenuSnapshotTest.later
            let screen = try conversation(later + [Entry(text: ChatContextMenuSnapshotTest.profileText, isOutgoing: true)],
                                          style: .dark)
            try waitForLinks(in: screen)
            try openMenu(onEntry: later.count, of: screen)
            verify(screen)
        }
    }

    // MARK: B2, the full list of emoji

    /// KHANDAQ (B2, tester 11.12.2026): the expand button of the bar opened the full list of emoji as a keyboard while
    /// the bar, the message and the card stayed: the menu and the list stood one under another over the chat. Now the
    /// list takes the place of the bar and the card, under the message, over the same dim. A long message whose
    /// beginning is near the top of the screen.
    func testTheFullListTakesThePlaceOfTheBarAndTheCard() {
        runChecks {
            let screen = try conversation([Entry(text: "Thank you, I will read it tonight.", isOutgoing: true),
                                           Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: false)],
                                          style: .light)
            try openMenu(onEntry: 1, of: screen)
            try expandTheBar(of: screen)
            let parts = try assertOneSurface(of: screen)
            XCTAssertEqual(parts.list.frame.height, ChatReactionPopup.fullListHeight, "the whole list, the message cut")
            verify(screen)
        }
    }

    /// The newest message of ours, just over the field, in the dark: the message rises for the list to stay over it.
    func testTheFullListUnderTheNewestMessageInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.shortText, isOutgoing: true)], style: .dark)
            let message = try openMenu(onEntry: 0, of: screen)
            try expandTheBar(of: screen)
            let parts = try assertOneSurface(of: screen)
            XCTAssertEqual(parts.message.frame.size, message.size, "the message whole")
            XCTAssertEqual(parts.list.frame.height, ChatReactionPopup.fullListHeight)
            verify(screen)
        }
    }

    /// An emoji of the list is the reaction, and the menu goes with the list.
    func testAnEmojiOfTheFullListIsTheReactionAndTheMenuCloses() {
        runChecks {
            let later = ChatContextMenuSnapshotTest.later
            let screen = try conversation(later + [Entry(text: ChatContextMenuSnapshotTest.shortText, isOutgoing: false)],
                                          style: .light)
            var picked: [String] = []
            try openMenu(onEntry: later.count, of: screen, onPick: { picked.append($0) })
            try expandTheBar(of: screen)
            let panel = try XCTUnwrap(ChatContextMenuSnapshotTest.views(of: EmojiKeyboardView.self, in: screen.host).first,
                                      "no list")
            // 22.12.2026: the rose on the page of its category, as a tab and a tap give it.
            panel.show(.animalsAndNature)
            let grid = panel.grid(of: .animalsAndNature)
            let rose = try XCTUnwrap(panel.pages[EmojiCategory.animalsAndNature.rawValue].firstIndex(of: "🌹"))
            grid.delegate?.collectionView?(grid, didSelectItemAt: IndexPath(item: rose, section: 0))
            XCTAssertEqual(picked, ["🌹"])
            RunLoop.current.run(until: Date().addingTimeInterval(0.6))
            XCTAssertNil(menuBackdrop(of: screen), "the dim, the message and the list are gone")
        }
    }

    /// Taps the expand button at the end of the bar, and waits for the motion of the menu to end: the bar and the card
    /// fade out and leave (on a busy machine their fade can take longer than it says), 5 s at most.
    private func expandTheBar(of screen: Screen) throws {
        let bar = try XCTUnwrap(ChatContextMenuSnapshotTest.views(of: ChatReactionBar.self, in: screen.host).first, "no bar")
        let expand = try XCTUnwrap(ChatContextMenuSnapshotTest.views(of: UIButton.self, in: bar).last)
        expand.sendActions(for: .touchUpInside)
        RunLoop.current.run(until: Date().addingTimeInterval(0.6))
        let deadline = Date().addingTimeInterval(5)
        while bar.superview != nil, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
    }

    /// One surface over the dim: the message and under it the list, between the navigation bar and the field; no bar,
    /// no card, no field for a keyboard.
    @discardableResult
    private func assertOneSurface(of screen: Screen) throws -> (message: UIView, list: UIView) {
        let backdrop = try XCTUnwrap(menuBackdrop(of: screen), "no menu")
        let parts = backdrop.subviews.filter { !$0.isHidden && $0.alpha > 0.01 }
        // What is still drawn: a part fading out has left once it is transparent.
        XCTAssertEqual(ChatContextMenuSnapshotTest.views(of: ChatReactionBar.self, in: screen.host).filter { $0.alpha > 0.01 }.count,
                       0, "the bar stayed")
        XCTAssertEqual(ChatContextMenuSnapshotTest.views(of: UIView.self, in: screen.host)
                        .filter { $0.accessibilityIdentifier == "chat.menu.card" && $0.alpha > 0.01 }.count, 0, "the card stayed")
        XCTAssertEqual(ChatContextMenuSnapshotTest.views(of: UITextField.self, in: screen.host).count, 0,
                       "a field for a keyboard")
        XCTAssertEqual(parts.count, 2, "the message and the list alone: \(parts)")
        let list = try XCTUnwrap(parts.last)
        XCTAssertEqual(list.accessibilityIdentifier, "chat.reaction.list")
        XCTAssertEqual(ChatContextMenuSnapshotTest.views(of: EmojiKeyboardView.self, in: list).count, 1)
        let message = try XCTUnwrap(parts.first)
        XCTAssertGreaterThanOrEqual(message.frame.minY, ChatContextMenuSnapshotTest.safeArea.top)
        XCTAssertLessThanOrEqual(message.frame.maxY, list.frame.minY)
        XCTAssertLessThanOrEqual(list.frame.maxY, screen.field.frame.minY)
        return (message, list)
    }

    /// The dim of the menu over the log and the field; nil once the menu is gone.
    private func menuBackdrop(of screen: Screen) -> UIView? {
        guard let backdrop = screen.host.subviews.last, backdrop !== screen.table, backdrop !== screen.field else {
            return nil
        }
        return backdrop
    }

    private static func views<T: UIView>(of type: T.Type, in view: UIView) -> [T] {
        var found: [T] = []
        for subview in view.subviews {
            if let match = subview as? T {
                found.append(match)
            }
            found.append(contentsOf: views(of: type, in: subview))
        }
        return found
    }

    /// The text views of the log find their links a moment after their text is set (data detectors); a picture taken
    /// before would show the link as plain text. `piece` is the start of what becomes a link, an address. KHANDAQ
    /// (decision X-4, 10.12.2026): a time ("19:30") is no link any more, so the medium message has none to wait for.
    private func waitForLinks(in screen: Screen, of piece: String = "https://", within seconds: TimeInterval = 5) throws {
        let deadline = Date().addingTimeInterval(seconds)
        func unlinked() -> [String] {
            return ChatLinkLongPressTests.textViews(in: screen.table).compactMap { textView in
                let link = (textView.text as NSString).range(of: piece)
                guard link.location != NSNotFound else {
                    return nil
                }
                return textView.attributedText.attribute(.link, at: link.location, effectiveRange: nil) == nil ? textView.text : nil
            }
        }
        while !unlinked().isEmpty, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        XCTAssertEqual(unlinked(), [], "links not found in time")
    }

    /// Runs the checks of a test and fails it on what they throw. Not a throwing test: its name names the reference
    /// images, and a throwing one ends in "AndReturnError:" (ChatEditingBarSnapshotTest).
    private func runChecks(file: StaticString = #file, line: UInt = #line, _ checks: () throws -> Void) {
        do {
            try checks()
        }
        catch {
            XCTFail("\(error)", file: file, line: line)
        }
    }

    /// The log of `entries`, the newest first, over the field, on the screen of an iPhone 17 Pro.
    private func conversation(_ entries: [Entry], style: UIUserInterfaceStyle) throws -> Screen {
        let scene = try appScene()
        let window = UIWindow(windowScene: scene)
        window.frame = ChatContextMenuSnapshotTest.screenBounds
        window.overrideUserInterfaceStyle = style
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        let host: UIView = controller.view
        host.frame = window.bounds
        host.backgroundColor = KQColor.surface
        // The simulator's own screen gives the window its insets; the phone's, with the navigation bar, take their place.
        let insets = ChatContextMenuSnapshotTest.safeArea
        for _ in 0..<2 {
            host.layoutIfNeeded()
            let actual = host.safeAreaInsets
            let extra = controller.additionalSafeAreaInsets
            controller.additionalSafeAreaInsets = UIEdgeInsets(top: extra.top + insets.top - actual.top,
                                                               left: extra.left + insets.left - actual.left,
                                                               bottom: extra.bottom + insets.bottom - actual.bottom,
                                                               right: extra.right + insets.right - actual.right)
        }
        host.layoutIfNeeded()
        XCTAssertEqual(host.safeAreaInsets, insets)

        let fieldTop = host.bounds.maxY - insets.bottom - ChatContextMenuSnapshotTest.fieldHeight
        let field = fieldStandIn(frame: CGRect(x: 0, y: fieldTop, width: host.bounds.width, height: host.bounds.maxY - fieldTop))
        host.addSubview(field)

        let theme = try style == .dark ? darkTheme() : self.theme!
        let log = ChatContextMenuLog(theme: theme, entries: entries + ChatContextMenuSnapshotTest.earlier)
        self.log = log
        let table = UITableView(frame: CGRect(x: 0, y: insets.top, width: host.bounds.width, height: fieldTop - insets.top),
                                style: .plain)
        // Flipped, the newest entry at the bottom, as the log of ChatPrivateController.
        table.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        table.backgroundColor = KQColor.bg
        table.separatorStyle = .none
        table.rowHeight = UITableViewAutomaticDimension
        table.estimatedRowHeight = 44
        table.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        table.dataSource = log
        host.addSubview(table)
        table.reloadData()
        host.layoutIfNeeded()
        table.layoutIfNeeded()
        // The rows measure themselves and the text views draw the lines on the screen.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        table.layoutIfNeeded()
        return Screen(window: window, host: host, table: table, field: field, style: style)
    }

    /// The window scene of the app, which the keyboard's frame on its screen needs. The app connects it once it has
    /// launched, and a busy machine can start the tests before that.
    private func appScene() throws -> UIWindowScene {
        let deadline = Date().addingTimeInterval(30)
        while !UIApplication.shared.connectedScenes.contains(where: { $0 is UIWindowScene }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        return try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                             "the app has no window scene")
    }

    /// Opens the menu of the entry at `row` as ChatPrivateController.presentContextPopup does, with its actions, and
    /// gives where the log shows the message.
    @discardableResult
    private func openMenu(onEntry row: Int, of screen: Screen,
                          onPick: @escaping (String) -> Void = { _ in }) throws -> CGRect {
        let cell = try XCTUnwrap(screen.table.cellForRow(at: IndexPath(row: row, section: 0)) as? AirEntryTextCell)
        let entry = try XCTUnwrap(log).entries[row]
        let isOutgoing = entry.isOutgoing
        // KHANDAQ (wave 1, 30.11.2026): the rows of the conversation's menu (ChatMessageMenu); only our own message can be
        // edited, and only ours has the footer, read today at 15:32.
        var facts = ChatMessageMenuFacts()
        facts.canEdit = isOutgoing
        facts.copied = .text(entry.text)
        // KHANDAQ (01.12.2026): Copy Link under Copy Text for words with a link, the first when none was pressed.
        facts.link = facts.copied.link(pressed: nil)
        facts.canTranslate = true
        let actions = ChatMessageMenu.actions(for: ChatMessageMenu.items(for: facts)) { _ in }
        let footer = isOutgoing ? ChatMessageMenuFooter(status: .seen, text: String(localized: "chat_menu_today_at", "15:32"))
                                : nil

        let rectInCell = cell.menuTargetRect()
        let rect = cell.convert(rectInCell, to: screen.host)
        let snapshot = ChatReactionPopup.messageSnapshot(of: cell, rect: rectInCell, maxHeight: screen.host.bounds.height)
        XCTAssertEqual(snapshot?.bounds.width, rect.width, "the message is lifted at its own width")
        let logBottom = screen.host.convert(screen.table.bounds, from: screen.table).maxY
        let popup = ChatReactionPopup()
        cell.willShowMenu()
        popup.presentMenu(in: screen.host, aroundRect: rect, currentEmoji: "👍", dark: screen.style == .dark,
                          actions: actions, bubbleSnapshot: snapshot, keepingAbove: logBottom, footer: footer, onPick: onPick)
        self.popup = popup
        assertTheMenuStandsOverTheField(of: screen)
        return rect
    }

    /// The keyboard comes up, the field rises onto it (keyboardLayoutGuide), and the menu hears of it as it does from
    /// the system. The keyboard stands over the dim in a window of its own; here it stands over the screen.
    private func raiseTheKeyboard(over screen: Screen) {
        let bounds = screen.window.bounds
        let blur = screen.host.subviews.compactMap { $0 as? AirMenuBlurView }.first
        let blurred = blur?.blurred
        let height = ChatContextMenuSnapshotTest.keyboardHeight
        let keyboard = CGRect(x: 0, y: bounds.maxY - height, width: bounds.width, height: height)
        screen.field.frame = CGRect(x: 0, y: keyboard.minY - ChatContextMenuSnapshotTest.fieldHeight, width: bounds.width,
                                    height: ChatContextMenuSnapshotTest.fieldHeight)
        let keys = UIView(frame: keyboard)
        keys.backgroundColor = KQColor.sunken
        screen.window.addSubview(keys)

        let down = CGRect(x: 0, y: bounds.maxY, width: bounds.width, height: height)
        popup?.keyboardWillChangeFrame(Notification(name: NSNotification.Name.UIKeyboardWillChangeFrame, object: nil, userInfo: [
            UIKeyboardFrameBeginUserInfoKey: NSValue(cgRect: down),
            UIKeyboardFrameEndUserInfoKey: NSValue(cgRect: keyboard),
            UIKeyboardAnimationDurationUserInfoKey: NSNumber(value: 0.25),
        ]))
        // The field moved under the blur, and the blur is drawn again.
        let end = Date().addingTimeInterval(5)
        while blur?.blurred === blurred, Date() < end {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertFalse(blur?.blurred === blurred, "the field moved under a blur of it as it was")
        assertTheMenuStandsOverTheField(of: screen)
    }

    /// The message, the bar and the card, in the order the menu adds them over its dim; nil without them.
    private func menuParts(of screen: Screen) -> (message: UIView, bar: UIView, card: UIView)? {
        guard let backdrop = screen.host.subviews.last, backdrop !== screen.table, backdrop !== screen.field else {
            return nil
        }
        let parts = backdrop.subviews.filter { !$0.isHidden }
        return parts.count == 3 ? (parts[0], parts[1], parts[2]) : nil
    }

    /// Every part of the menu stands between the navigation bar and the field, wherever the field is, one under another.
    private func assertTheMenuStandsOverTheField(of screen: Screen, file: StaticString = #file, line: UInt = #line) {
        guard let parts = menuParts(of: screen) else {
            XCTFail("no menu of a message, a bar and a card", file: file, line: line)
            return
        }
        XCTAssertTrue(screen.host.subviews.suffix(2).first is AirMenuBlurView, "the screen under the dim is not blurred",
                      file: file, line: line)
        XCTAssertGreaterThanOrEqual(parts.bar.frame.minY, ChatContextMenuSnapshotTest.safeArea.top, file: file, line: line)
        XCTAssertLessThanOrEqual(parts.bar.frame.maxY, parts.message.frame.minY, file: file, line: line)
        XCTAssertLessThanOrEqual(parts.message.frame.maxY, parts.card.frame.minY, file: file, line: line)
        XCTAssertLessThanOrEqual(parts.card.frame.maxY, screen.field.frame.minY, file: file, line: line)
    }

    private func verify(_ screen: Screen, file: StaticString = #file, line: UInt = #line) {
        FBSnapshotVerifyView(screen.window, identifier: screen.style == .dark ? "dark" : "light", file: file, line: line)
    }

    /// The field of a conversation, under the log: the line over it and the box to type in.
    private func fieldStandIn(frame: CGRect) -> UIView {
        let field = UIView(frame: frame)
        field.backgroundColor = KQColor.surface
        let line = UIView(frame: CGRect(x: 0, y: 0, width: frame.width, height: 1))
        line.backgroundColor = KQColor.line
        field.addSubview(line)
        let box = UIView(frame: CGRect(x: KQSpace.x12, y: KQSpace.x8, width: frame.width - 2 * KQSpace.x12,
                                       height: ChatContextMenuSnapshotTest.fieldHeight - 2 * KQSpace.x8))
        box.backgroundColor = KQColor.sunken
        box.layer.cornerRadius = box.bounds.height / 2
        field.addSubview(box)
        return field
    }

    /// The theme the app loads in the dark (ThemeAppearance.loadTheme).
    private func darkTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "dark-theme", ofType: "yaml"))
        return try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
    }
}

/// The entries of the log, the newest first, as ChatPrivateController fills them: the place of each bubble in its run, the
/// status of our own.
private final class ChatContextMenuLog: NSObject, UITableViewDataSource {
    let theme: Theme
    let entries: [ChatContextMenuSnapshotTest.Entry]

    init(theme: Theme, entries: [ChatContextMenuSnapshotTest.Entry]) {
        self.theme = theme
        self.entries = entries
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return entries.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let entry = entries[indexPath.row]
        let model = AirEntryTextCellModel()
        model.message = entry.text
        model.timeText = "9:41"
        model.isOutgoing = entry.isOutgoing
        model.status = entry.isOutgoing ? .delivered : .none
        let older = indexPath.row + 1 < entries.count ? entries[indexPath.row + 1] : nil
        let newer = indexPath.row > 0 ? entries[indexPath.row - 1] : nil
        model.runPlace = AirBubbleRunPlace(joinsAbove: older?.isOutgoing == entry.isOutgoing,
                                           joinsBelow: newer?.isOutgoing == entry.isOutgoing)
        let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier,
                                                 for: indexPath) as! AirEntryTextCell
        cell.setupWithTheme(theme, model: model)
        cell.transform = tableView.transform
        return cell
    }
}

/// KHANDAQ (inbox #96, 01.12.2026): a long press on a message with a link (an invitation to a Telegram group in the
/// tester's video) opened the menu of the system, "Copy Image / Save to Photos", over a white block, not the menu of the
/// message. The text view of an entry made its link and the room kept for the time at the end of its text (an attachment
/// with an empty image, BubbleView.showTrailingMeta) items with menus of their own. Now neither has one, so the long
/// press of the log opens the menu of the message; a tap on a link still opens it.
final class ChatLinkLongPressTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The links of the tester and of everyday use, alone and among words, and a text without one: neither the link
    /// nor the end of the text, where the time stands, has a menu of the system. On #467 the link had the preview and
    /// the actions of the system, and the end of every entry the menu of an image.
    func testALongPressOnALinkOrOnTheTimeOfAnEntryOpensNoMenuOfTheSystem() throws {
        let texts = ["https://t.me/+2Mq8Om-abc", "https://khandaq.org/u#1A5A1A5A", "https://example.com",
                     "The plan is here https://example.com/plan see you", "Just words, no link"]
        for text in texts {
            let textView = try entryTextView(text)
            let link = (text as NSString).range(of: "https://")
            if link.location != NSNotFound {
                let point = center(of: NSRange(location: link.location + 3, length: 1), in: textView)
                XCTAssertFalse(try systemMenu(at: point, of: textView), "\(text): the system has a menu of the link")
            }
            let end = NSRange(location: textView.attributedText.length - 1, length: 1)
            XCTAssertNotNil(textView.attributedText.attribute(.attachment, at: end.location, effectiveRange: nil),
                            "\(text): no room for the time at the end")
            XCTAssertFalse(try systemMenu(at: center(of: end, in: textView), of: textView),
                           "\(text): the system has a menu of the end, where the time stands")
        }
    }

    /// A tap on a link opens it, as the text view does by itself; a tap on the room for the time does nothing.
    func testATapOnALinkOpensIt() throws {
        let text = "https://t.me/+2Mq8Om-abc"
        let textView = try entryTextView(text)
        let delegate = try XCTUnwrap(textView.delegate, "the text view has no delegate")
        let url = try XCTUnwrap(URL(string: text))
        let linkRange = NSRange(location: 0, length: (text as NSString).length)
        let roomRange = NSRange(location: textView.attributedText.length - 1, length: 1)
        if #available(iOS 17.0, *) {
            let open = UIAction(title: "Open") { _ in }
            let link = try textItem("_itemWithLink:range:", url as NSURL, linkRange)
            XCTAssertTrue(delegate.textView?(textView, primaryActionFor: link, defaultAction: open) === open,
                          "a tap on the link does not open it")
            let room = try textItem("_itemWithTextAttachment:range:", NSTextAttachment(), roomRange)
            XCTAssertNil(delegate.textView?(textView, primaryActionFor: room, defaultAction: open),
                         "a tap on the room for the time does something")
        }
        // Before iOS 17 the text view asks by the kind of the interaction.
        XCTAssertEqual(delegate.textView?(textView, shouldInteractWith: url, in: linkRange, interaction: .invokeDefaultAction), true)
        XCTAssertEqual(delegate.textView?(textView, shouldInteractWith: url, in: linkRange, interaction: .presentActions), false)
        XCTAssertEqual(delegate.textView?(textView, shouldInteractWith: url, in: linkRange, interaction: .preview), false)
        XCTAssertEqual(delegate.textView?(textView, shouldInteractWith: NSTextAttachment(), in: roomRange,
                                          interaction: .presentActions), false)
    }

    /// KHANDAQ (MSG-17): the bubble draws a web address where docs/LINKS.md section 16 ends it, as Copy Link copies it:
    /// without the sign of the sentence after it, from right after a quotation mark, and none glued to a word before
    /// it. KHANDAQ (decision X-4, 10.12.2026): and nothing the section does not link: the system's data detectors are
    /// off, so a time, a telephone, a date and a domain without a scheme stay words, as on Android and the desktop; an
    /// e-mail address is still a link. It linked them all (every type of detector was on, 10.12.2026, since without the
    /// type of links iOS 26 found no time in words that carry a link).
    func testTheBubbleLinksAWebAddressWhereTheSentenceGoesOn() throws {
        let text = "See https://example.com/page: and \u{00AB}https://example.org/news\u{00BB}, not "
            + "lookhttps://example.net/x. Meet at 19:30 on 12 December, call +1 555 010 0199, shop.example.com, "
            + "amina@example.com"
        let textView = try entryTextView(text)
        let words = text as NSString
        XCTAssertEqual(textView.dataDetectorTypes, [], "the system's data detectors are on")
        // The system's detectors worked after the layout, in the run loop: give them the time they had.
        let settled = Date().addingTimeInterval(2)
        while Date() < settled {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        // With TEST_RUNNER_X4_SHOTS set to a folder, the entry's picture for the eyes.
        if let shots = ProcessInfo.processInfo.environment["X4_SHOTS"].flatMap({ $0.isEmpty ? nil : URL(fileURLWithPath: $0) }),
           let cell = textView.superview.flatMap({ view -> UIView? in
               var cell: UIView? = view
               while let current = cell, !(current is UITableViewCell) {
                   cell = current.superview
               }
               return cell
           }) {
            try FileManager.default.createDirectory(at: shots, withIntermediateDirectories: true)
            let image = UIGraphicsImageRenderer(bounds: cell.bounds).image { _ in
                _ = cell.drawHierarchy(in: cell.bounds, afterScreenUpdates: true)
            }
            try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: shots.appendingPathComponent("ios-x4-entry.png"))
        }
        func linked(at location: Int) -> String? {
            var range = NSRange(location: 0, length: 0)
            guard textView.attributedText.attribute(.link, at: location, effectiveRange: &range) != nil else {
                return nil
            }
            return (textView.attributedText.string as NSString).substring(with: range)
        }
        XCTAssertEqual(linked(at: words.range(of: "https://example.com").location), "https://example.com/page")
        XCTAssertEqual(linked(at: words.range(of: "https://example.org").location), "https://example.org/news")
        XCTAssertNil(linked(at: words.range(of: "lookhttps").location), "an address glued to a word is a link")
        XCTAssertNil(linked(at: words.range(of: "example.net").location), "an address glued to a word is a link")
        XCTAssertEqual((textView.attributedText.attribute(.link, at: words.range(of: "https://example.com").location,
                                                          effectiveRange: nil) as? URL)?.absoluteString,
                       "https://example.com/page")
        XCTAssertNil(linked(at: words.range(of: "19:30").location), "a time is a link")
        XCTAssertNil(linked(at: words.range(of: "12 December").location), "a date is a link")
        XCTAssertNil(linked(at: words.range(of: "555 010").location), "a telephone is a link")
        XCTAssertNil(linked(at: words.range(of: "shop.example.com").location), "a domain without a scheme is a link")
        XCTAssertEqual(linked(at: words.range(of: "amina@").location), "amina@example.com")
        XCTAssertEqual((textView.attributedText.attribute(.link, at: words.range(of: "amina@").location,
                                                          effectiveRange: nil) as? URL)?.absoluteString,
                       "mailto:amina@example.com")
    }

    /// KHANDAQ (01.12.2026): Copy Link of the menu takes the link the long press was on: the cell finds it under the
    /// finger, among several, on a line of its own or wrapped, and the address of a Markdown link under its label; off
    /// a link (the words, the time) it finds none, and the menu copies the first.
    func testTheCellFindsTheLinkUnderTheFinger() throws {
        let text = "Old site https://example.com/old, the new one https://khandaq.org/u#1A5A1A5A and "
            + "[the plan](https://example.org/plan) for today"
        let cell = try entryCell(text)
        let textView = try XCTUnwrap(ChatLinkLongPressTests.textViews(in: cell).first, "the entry has no text view")
        func press(_ words: String) -> String? {
            let range = (text as NSString).range(of: words)
            XCTAssertNotEqual(range.location, NSNotFound, words)
            return cell.link(at: textView.convert(center(of: range, in: textView), to: cell))
        }

        XCTAssertEqual(press("example.com/old"), "https://example.com/old")
        XCTAssertEqual(press("khandaq.org/u#1A5A"), "https://khandaq.org/u#1A5A1A5A")
        XCTAssertEqual(press("the plan"), "https://example.org/plan")
        XCTAssertNil(press("Old site"))
        XCTAssertNil(press("for today"))
        let end = NSRange(location: textView.attributedText.length - 1, length: 1)
        XCTAssertNil(cell.link(at: textView.convert(center(of: end, in: textView), to: cell)), "the time has a link")
    }

    /// KHANDAQ (MSG-17, docs/LINKS.md section 16): every case of tools/links/url_end_vectors.json, in a text, in a
    /// forwarded text (the words under its line), in a text the search of the chat marks its query in, and in the
    /// caption of a photo, is drawn with its links where the case ends them (.link of the words its text view holds),
    /// and a long press in the middle of each finds that link (ChatPressedLinkFinding), the one Copy Link then takes;
    /// so does one on a link right under or over another link of the line above or below, within the 4 points the
    /// finger is given around that one.
    func testEveryCaseOfTheVectorsIsDrawnAndFoundUnderTheFingerInEveryRowWithWords() throws {
        let cases = try ChatLinkLongPressTests.addressCases()
        XCTAssertEqual(cases.count, 126)
        var failures: [String] = []
        for one in cases {
            let id = one["id"] as? String ?? ""
            let text = one["text"] as? String ?? ""
            let expected = one["links"] as? [String] ?? []
            let rows: [(name: String, make: () throws -> UITableViewCell)] = [
                ("text", { try self.entryCell(text) }),
                ("forwarded", { try self.entryCell(MessageReplyHelper.forwardMark + "Bilal\n" + text) }),
                ("searched", { try self.entryCell(text, searched: "e") }),
                ("caption", { try self.captionCell(text) }),
            ]
            for row in rows {
                let cell = try row.make()
                guard let textView = ChatLinkLongPressTests.textViews(in: cell).first else {
                    failures.append("\(row.name) \(id): no text view")
                    continue
                }
                let drawn = ChatLinkLongPressTests.drawnLinks(in: textView, count: expected.count)
                if drawn.map({ $0.address }) != expected {
                    failures.append("\(row.name) \(id): drawn \(drawn.map { $0.address }), not \(expected)")
                    continue
                }
                let piecesOfLinks = drawn.map { pieces(of: $0.range, in: textView) }
                for (index, link) in drawn.enumerated() {
                    var presses = [("middle", center(of: link.range, in: textView))]
                    let others = piecesOfLinks.enumerated().filter { $0.offset != index }.flatMap { $0.element }
                    for (line, piece) in piecesOfLinks[index].enumerated() {
                        // Right under the links of the lines above and right over those of the lines below: on this
                        // link and off every other, within the 4 points the finger is given around the nearest.
                        let around = others.filter { $0.minX <= piece.midX && piece.midX <= $0.maxX }
                        if let above = around.filter({ $0.midY < piece.midY }).map({ $0.maxY }).max(),
                           max(above, piece.minY) + 1 < piece.maxY {
                            presses.append(("under the link above, line \(line + 1)",
                                            CGPoint(x: piece.midX, y: max(above, piece.minY) + 1)))
                        }
                        if let below = around.filter({ $0.midY > piece.midY }).map({ $0.minY }).min(),
                           min(below, piece.maxY) - 1 > piece.minY {
                            presses.append(("over the link below, line \(line + 1)",
                                            CGPoint(x: piece.midX, y: min(below, piece.maxY) - 1)))
                        }
                    }
                    for (place, point) in presses {
                        let pressed = (cell as? ChatPressedLinkFinding)?.link(at: textView.convert(point, to: cell))
                        if pressed != link.address {
                            failures.append("\(row.name) \(id): pressed \(pressed ?? "nothing") on \(link.address), "
                                + place)
                        }
                    }
                }
            }
        }
        XCTAssertEqual(failures, [])
    }

    /// KHANDAQ (MSG-17): a long press on a link of the caption of a photo finds that link, as on a text, so Copy Link
    /// takes it; the menu asked a text alone (ChatBaseTextCell), and of a caption with several links took the first.
    func testALongPressOnTheCaptionOfAPhotoFindsTheLinkItIsOn() throws {
        let caption = "Old site https://example.com/old, the new one https://khandaq.org/u#1A5A1A5A today"
        let cell = try captionCell(caption)
        let textView = try XCTUnwrap(ChatLinkLongPressTests.textViews(in: cell).first, "the caption has no text view")
        XCTAssertEqual(ChatLinkLongPressTests.drawnLinks(in: textView, count: 2).map { $0.address },
                       ["https://example.com/old", "https://khandaq.org/u#1A5A1A5A"])
        let finding = try XCTUnwrap(cell as Any as? ChatPressedLinkFinding,
                                    "the menu asks the caption of a photo nothing")
        func press(_ words: String) -> String? {
            let range = (caption as NSString).range(of: words)
            XCTAssertNotEqual(range.location, NSNotFound, words)
            return finding.link(at: textView.convert(center(of: range, in: textView), to: cell))
        }
        XCTAssertEqual(press("khandaq.org/u#1A5A"), "https://khandaq.org/u#1A5A1A5A")
        XCTAssertEqual(press("example.com/old"), "https://example.com/old")
        XCTAssertNil(press("the new one"))
        XCTAssertEqual(ChatMessageCopy.text(caption).link(pressed: press("khandaq.org/u#1A5A")),
                       "https://khandaq.org/u#1A5A1A5A", "Copy Link took another link than the one pressed")
        // Within the 4 points the finger is given past the end of a link, that link; further off, the words after it.
        let end = (caption as NSString).range(of: "1A5A1A5A")
        let last = try XCTUnwrap(pieces(of: end, in: textView).max(by: { $0.maxX < $1.maxX }), "the link has no end")
        XCTAssertEqual(finding.link(at: textView.convert(CGPoint(x: last.maxX + 2, y: last.midY), to: cell)),
                       "https://khandaq.org/u#1A5A1A5A", "2 points past the end of the link")
        XCTAssertNil(finding.link(at: textView.convert(CGPoint(x: last.maxX + 9, y: last.midY), to: cell)),
                     "9 points past the end of the link")
    }

    /// KHANDAQ (MSG-17): the long press of a person's chat and of a group's asks the row for the link under the finger
    /// by ChatPressedLinkFinding, a caption's too; they asked a text (ChatBaseTextCell) alone.
    func testBothChatsAskEveryRowThatCanHoldALinkForThePressedOne() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let asks = "let pressedLink = (cell as? ChatPressedLinkFinding)?.link(at: gesture.location(in: cell))"
        for file in ["Antidote/ChatPrivateController.swift", "Antidote/ChatGroupController+MessageTools.swift"] {
            let source = try String(contentsOf: root.appendingPathComponent(file), encoding: .utf8)
            XCTAssertTrue(source.contains(asks), file)
            XCTAssertFalse(source.contains("(cell as? ChatBaseTextCell)?.link(at:"), file)
        }
    }

    // MARK: - Helpers

    static func textViews(in view: UIView) -> [UITextView] {
        return view.subviews.flatMap { subview -> [UITextView] in
            (subview as? UITextView).map { [$0] } ?? textViews(in: subview)
        }
    }

    /// The text view of our entry with `text`, its time and its mark, in a window of the app's scene, once it has found
    /// its links.
    private func entryTextView(_ text: String) throws -> UITextView {
        let cell = try entryCell(text)
        let textView = try XCTUnwrap(ChatLinkLongPressTests.textViews(in: cell).first, "the entry has no text view")
        let link = (text as NSString).range(of: "https://")
        let deadline = Date().addingTimeInterval(5)
        repeat {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        } while link.location != NSNotFound
            && textView.attributedText.attribute(.link, at: link.location, effectiveRange: nil) == nil
            && Date() < deadline
        if link.location != NSNotFound {
            XCTAssertNotNil(textView.attributedText.attribute(.link, at: link.location, effectiveRange: nil),
                            "\(text): the link was not found in time")
        }
        return textView
    }

    /// Our entry with `text`, its time and its mark, laid out in a window of the app's scene; `searched`, the query the
    /// search of the chat marks in it.
    private func entryCell(_ text: String, searched: String? = nil) throws -> AirEntryTextCell {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = "9:41"
        model.isOutgoing = true
        model.status = .delivered
        model.searchHighlight = searched
        let cell = AirEntryTextCell(style: .default, reuseIdentifier: nil)
        cell.setupWithTheme(ThemeAppearance.resolvedTheme(), model: model)
        try lay(cell)
        return cell
    }

    /// KHANDAQ (MSG-17): a photo of ours with `caption` under it, laid out as entryCell lays out a text.
    private func captionCell(_ caption: String) throws -> ChatOutgoingFileCell {
        let model = ChatOutgoingFileCellModel()
        model.state = .done
        model.fileName = "photo.jpg"
        model.fileSizeBytes = 6_000
        model.fileSize = AirByteSize.text(6_000, locale: Locale(identifier: "en_US"))
        model.fileUTI = "public.jpeg"
        model.timeText = "9:41"
        model.caption = caption
        model.startLoadingHandle = {}
        model.cancelHandle = {}
        model.pauseOrResumeHandle = {}
        model.retryHandle = {}
        model.openHandle = {}
        let cell = ChatOutgoingFileCell()
        cell.setupWithTheme(ThemeAppearance.resolvedTheme(), model: model)
        try lay(cell)
        return cell
    }

    /// `cell` alone in a window of the app's scene, as wide as a phone and as tall as it asks.
    private func lay(_ cell: UITableViewCell) throws {
        if window == nil {
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                      "the app has no window scene")
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 402, height: 874)
            window.rootViewController = UIViewController()
            window.isHidden = false
            self.window = window
        }
        let host = try XCTUnwrap(window?.rootViewController?.view)
        host.subviews.forEach { $0.removeFromSuperview() }
        let size = cell.systemLayoutSizeFitting(CGSize(width: 402, height: 1000),
                                                withHorizontalFittingPriority: .required,
                                                verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 200, width: 402, height: ceil(size.height))
        host.addSubview(cell)
        cell.layoutIfNeeded()
    }

    /// KHANDAQ (MSG-17): the links `textView` draws, each its range and its words, in order, once it has drawn `count`
    /// of them (the bubble gives its text view the links at its next layout), or after a moment for none.
    static func drawnLinks(in textView: UITextView, count: Int) -> [(range: NSRange, address: String)] {
        func links() -> [(range: NSRange, address: String)] {
            var found: [(range: NSRange, address: String)] = []
            let words = textView.attributedText ?? NSAttributedString()
            let all = NSRange(location: 0, length: words.length)
            words.enumerateAttribute(.link, in: all, options: []) { value, range, _ in
                if value != nil {
                    found.append((range, (words.string as NSString).substring(with: range)))
                }
            }
            return found
        }
        let deadline = Date().addingTimeInterval(count > 0 ? 5 : 0.1)
        repeat {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        } while links().count < count && Date() < deadline
        return links()
    }

    /// The cases of tools/links/url_end_vectors.json (docs/LINKS.md section 16).
    static func addressCases() throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/links/url_end_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path),
                                 "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try XCTUnwrap(vectors["cases"] as? [[String: Any]])
    }

    /// The middle of the characters in `range`, in the text view; of the widest of their pieces when they wrap
    /// (MSG-17), as the middle of the box around two lines is between them and can be on another link.
    private func center(of range: NSRange, in textView: UITextView) -> CGPoint {
        if let widest = pieces(of: range, in: textView).max(by: { $0.width < $1.width }) {
            return CGPoint(x: widest.midX, y: widest.midY)
        }
        let layout = textView.layoutManager
        let glyphs = layout.glyphRange(forCharacterRange: range, actualCharacterRange: nil)
        let rect = layout.boundingRect(forGlyphRange: glyphs, in: textView.textContainer)
        return CGPoint(x: rect.midX + textView.textContainerInset.left, y: rect.midY + textView.textContainerInset.top)
    }

    /// KHANDAQ (MSG-17): the pieces the text view draws the characters in `range` in, one for each line they sit on,
    /// in the text view (the boxes BubbleView.link(at:) looks the finger up in).
    private func pieces(of range: NSRange, in textView: UITextView) -> [CGRect] {
        guard let start = textView.position(from: textView.beginningOfDocument, offset: range.location),
              let end = textView.position(from: start, offset: range.length),
              let textRange = textView.textRange(from: start, to: end) else {
            return []
        }
        return textView.selectionRects(for: textRange).compactMap { ($0 as? UITextSelectionRect)?.rect }
            .filter { $0.width > 2 && $0.height > 2 }
    }

    /// Whether a long press at `point` brings up a menu of the system: what each context menu interaction of the text
    /// view answers there. The system asks the text view's own interactions by a method of their own that answers later;
    /// the public one throws for them ("We use the async configurationForMenuAtLocation: method instead").
    private func systemMenu(at point: CGPoint, of textView: UITextView) throws -> Bool {
        let asking = NSSelectorFromString("_contextMenuInteraction:configurationForMenuAtLocation:completion:")
        typealias Ask = @convention(c) (AnyObject, Selector, UIContextMenuInteraction, CGPoint,
                                        @escaping @convention(block) (UIContextMenuConfiguration?) -> Void) -> Void
        var menus = 0
        for interaction in textView.interactions.compactMap({ $0 as? UIContextMenuInteraction }) {
            guard let delegate = interaction.delegate as? NSObject else {
                continue
            }
            guard delegate.responds(to: asking) else {
                if interaction.delegate?.contextMenuInteraction(interaction, configurationForMenuAtLocation: point) != nil {
                    menus += 1
                }
                continue
            }
            let ask = unsafeBitCast(delegate.method(for: asking), to: Ask.self)
            var answered = false
            var configuration: UIContextMenuConfiguration?
            ask(delegate, asking, interaction, point) { answer in
                configuration = answer
                answered = true
            }
            let deadline = Date().addingTimeInterval(3)
            while !answered, Date() < deadline {
                RunLoop.current.run(until: Date().addingTimeInterval(0.05))
            }
            XCTAssertTrue(answered, "\(type(of: interaction)) did not answer at \(point)")
            if configuration != nil {
                menus += 1
            }
        }
        return menus > 0
    }

    /// A text item as the text view makes it (UITextItem has no public initializer).
    @available(iOS 17.0, *)
    private func textItem(_ name: String, _ content: AnyObject, _ range: NSRange) throws -> UITextItem {
        let selector = NSSelectorFromString(name)
        let method = try XCTUnwrap(class_getClassMethod(UITextItem.self, selector), "UITextItem has no \(name)")
        typealias Make = @convention(c) (AnyClass, Selector, AnyObject, NSRange) -> Unmanaged<UITextItem>
        let make = unsafeBitCast(method_getImplementation(method), to: Make.self)
        return make(UITextItem.self, selector, content, range).takeUnretainedValue()
    }
}
