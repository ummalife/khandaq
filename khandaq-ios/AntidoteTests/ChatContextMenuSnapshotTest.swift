// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #56, 29.11.2026): the long-press menu of a message over the log of a conversation with one person, on
 the screen of an iPhone 17 Pro. A long message was squeezed, and the rest of it ran on under the field (tester, iOS
 1.4.34). Now the reaction bar, the message lifted on its plate at its own width and the card of the actions stand one
 under another over the field and the keyboard, and a message taller than the room shows its beginning and fades out
 at the bottom of its plate. Short, medium and very long messages, the other person's and ours, with the keyboard down
 and up, in the light and in the dark. Where each part goes is ChatContextMenuLayoutTest's.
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
    ]
    private static let padding = ChatContextMenuLayout.platePadding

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
            let plate = try XCTUnwrap(menuParts(of: screen)).plate
            XCTAssertEqual(plate.frame.minY, message.minY - ChatContextMenuSnapshotTest.padding, accuracy: 0.5)
            XCTAssertEqual(plate.frame.height, message.height + 2 * ChatContextMenuSnapshotTest.padding, accuracy: 0.5)
            verify(screen)
        }
    }

    /// The newest message, just over the field: the menu rises for its card to stay over the field.
    func testTheNewestOutgoingMessageRisesOverTheFieldInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.shortText, isOutgoing: true)], style: .dark)
            let message = try openMenu(onEntry: 0, of: screen)
            let plate = try XCTUnwrap(menuParts(of: screen)).plate
            XCTAssertLessThan(plate.frame.minY, message.minY - ChatContextMenuSnapshotTest.padding - 100)
            XCTAssertEqual(plate.frame.height, message.height + 2 * ChatContextMenuSnapshotTest.padding, accuracy: 0.5)
            verify(screen)
        }
    }

    func testAMediumIncomingMessageIsShownWhole() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.mediumText, isOutgoing: false)], style: .light)
            let message = try openMenu(onEntry: 0, of: screen)
            let plate = try XCTUnwrap(menuParts(of: screen)).plate
            XCTAssertEqual(plate.frame.height, message.height + 2 * ChatContextMenuSnapshotTest.padding, accuracy: 0.5)
            verify(screen)
        }
    }

    /// The case of the tester: the beginning of the message, out of sight over the log, at the top of the plate under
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
            XCTAssertLessThan(parts.plate.frame.height, message.height)
            XCTAssertEqual(parts.card.frame.height, 6 * 48, "the whole card, without Edit")
            verify(screen)
        }
    }

    func testAVeryLongOutgoingMessageInTheDark() {
        runChecks {
            let screen = try conversation([Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: true)], style: .dark)
            let message = try openMenu(onEntry: 0, of: screen)
            let parts = try XCTUnwrap(menuParts(of: screen))
            XCTAssertLessThan(parts.plate.frame.height, message.height)
            XCTAssertEqual(parts.card.frame.height, 7 * 48, "the whole card, with Edit")
            verify(screen)
        }
    }

    /// The keyboard of any emoji comes up behind the expand button of the bar, and the field rises onto it: the menu
    /// rises with the field, the card gives way and scrolls, and the message keeps two lines.
    func testTheMenuOfAVeryLongMessageRisesOverTheKeyboard() {
        runChecks {
            let screen = try conversation([Entry(text: "Thank you, I will read it tonight.", isOutgoing: true),
                                           Entry(text: ChatContextMenuSnapshotTest.veryLongText, isOutgoing: false)],
                                          style: .light)
            try openMenu(onEntry: 1, of: screen)
            raiseTheKeyboard(over: screen)
            let parts = try XCTUnwrap(menuParts(of: screen))
            XCTAssertLessThan(parts.card.frame.height, 6 * 48)
            XCTAssertEqual(parts.plate.frame.height,
                           ChatContextMenuLayout.minimumContentHeight + 2 * ChatContextMenuSnapshotTest.padding, "two lines")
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
        table.backgroundColor = .clear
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
    private func openMenu(onEntry row: Int, of screen: Screen) throws -> CGRect {
        let cell = try XCTUnwrap(screen.table.cellForRow(at: IndexPath(row: row, section: 0)) as? AirEntryTextCell)
        let isOutgoing = try XCTUnwrap(log).entries[row].isOutgoing
        // The rows of the conversation's menu; only our own message can be edited.
        let items: [(title: String, glyph: String)] = [("chat_reply_action", "arrowshape.turn.up.left"),
                                                       ("chat_copy_action", "doc.on.doc"),
                                                       ("chat_edit_action", "pencil"),
                                                       ("chat_pin_action", "pin"),
                                                       ("chat_forward_action", "arrowshape.turn.up.right"),
                                                       ("chat_select_action", "checkmark.circle"),
                                                       ("alert_delete", "trash")]
        let actions = items.filter { isOutgoing || $0.title != "chat_edit_action" }.map { item in
            ChatContextMenuAction(title: String(localized: item.title), systemImageName: item.glyph,
                                  destructive: item.title == "alert_delete") {}
        }

        let rectInCell = cell.menuTargetRect()
        let rect = cell.convert(rectInCell, to: screen.host)
        let snapshot = ChatReactionPopup.messageSnapshot(of: cell, rect: rectInCell, maxHeight: screen.host.bounds.height)
        XCTAssertEqual(snapshot?.bounds.width, rect.width, "the message is lifted at its own width")
        let logBottom = screen.host.convert(screen.table.bounds, from: screen.table).maxY
        let popup = ChatReactionPopup()
        popup.presentMenu(in: screen.host, aroundRect: rect, currentEmoji: "👍", dark: screen.style == .dark,
                          actions: actions, bubbleSnapshot: snapshot, keepingAbove: logBottom, onPick: { _ in })
        self.popup = popup
        assertTheMenuStandsOverTheField(of: screen)
        return rect
    }

    /// The keyboard comes up, the field rises onto it (keyboardLayoutGuide), and the menu hears of it as it does from
    /// the system. The keyboard stands over the dim in a window of its own; here it stands over the screen.
    private func raiseTheKeyboard(over screen: Screen) {
        let bounds = screen.window.bounds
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
        assertTheMenuStandsOverTheField(of: screen)
    }

    /// The plate, the bar and the card, in the order the menu adds them over its dim; nil without them.
    private func menuParts(of screen: Screen) -> (plate: UIView, bar: UIView, card: UIView)? {
        guard let backdrop = screen.host.subviews.last, backdrop !== screen.table, backdrop !== screen.field else {
            return nil
        }
        let parts = backdrop.subviews.filter { !$0.isHidden }
        return parts.count == 3 ? (parts[0], parts[1], parts[2]) : nil
    }

    /// Every part of the menu stands between the navigation bar and the field, wherever the field is, one under another.
    private func assertTheMenuStandsOverTheField(of screen: Screen, file: StaticString = #file, line: UInt = #line) {
        guard let parts = menuParts(of: screen) else {
            XCTFail("no menu of a plate, a bar and a card", file: file, line: line)
            return
        }
        XCTAssertGreaterThanOrEqual(parts.bar.frame.minY, ChatContextMenuSnapshotTest.safeArea.top, file: file, line: line)
        XCTAssertLessThanOrEqual(parts.bar.frame.maxY, parts.plate.frame.minY, file: file, line: line)
        XCTAssertLessThanOrEqual(parts.plate.frame.maxY, parts.card.frame.minY, file: file, line: line)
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

/// The entries of the log, the newest first, as ChatPrivateController fills them: the author over the first entry of a
/// run, the status of our own.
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
        model.takesReadReceipts = true
        model.status = entry.isOutgoing ? .delivered : .none
        let older = indexPath.row + 1 < entries.count ? entries[indexPath.row + 1] : nil
        if older?.isOutgoing != entry.isOutgoing {
            model.authorText = entry.isOutgoing ? String(localized: "air_you") : "Amina"
            model.authorColor = entry.isOutgoing ? AirTone.you : AirTone.color(at: 2)
        }
        let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier,
                                                 for: indexPath) as! AirEntryTextCell
        cell.setupWithTheme(theme, model: model)
        cell.transform = tableView.transform
        return cell
    }
}
