// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #53, 29.11.2026): the search of a conversation with one person and of a group, open, on the screen of an
 iPhone 17 Pro with the keyboard up, in the light and in the dark. Its field stands at the top, in the place of the
 header, and the steps through the matches stand on the keyboard, in the place of the field of the message: the counter,
 and the buttons up and down at the end where the thumb is. The log shows the matches with the words found marked, and
 the match the steps stand at glows. In the design of iOS 26, the system had put the field of the search at the bottom,
 under the field of the message (TestFlight 143021). KHANDAQ (inbox #181, 21.12.2026): the button at the start of the
 steps shows what the search found as a list in the place of the log; the search of a group with its list shown.
 */
final class ChatSearchSnapshotTest: SnapshotBaseTest {
    fileprivate struct Entry {
        let text: String
        let isOutgoing: Bool
        /// The member of the group who wrote it; nil in a conversation with one person and for ours.
        let author: String?
    }

    /// An open search on the screen: its field at the top, the log, and the steps on the keyboard.
    private struct Screen {
        let window: UIWindow
        let field: UISearchBar
        let table: UITableView
        let steps: ChatSearchStepperBar
        let keyboard: UIView
        let style: UIUserInterfaceStyle
    }

    private static let screenBounds = CGRect(x: 0, y: 0, width: 402, height: 874)
    /// The status bar over the field of the search, which takes the place of the navigation bar while it is open.
    private static let statusBar: CGFloat = 62
    /// The keyboard of an iPhone 17 Pro with its row of suggestions.
    private static let keyboardHeight: CGFloat = 336
    private static let query = "tea"

    /// The matches of a conversation with one person, the newest first.
    private static let personMatches = [
        Entry(text: "I will bring the tea.", isOutgoing: true, author: nil),
        Entry(text: "Green tea or black?", isOutgoing: false, author: nil),
        Entry(text: "Shall we have tea after maghrib?", isOutgoing: false, author: nil),
    ]
    /// The matches of a group, the newest first.
    private static let groupMatches = [
        Entry(text: "Tea is ready in the hall.", isOutgoing: false, author: "Maryam"),
        Entry(text: "Who brings the tea tonight?", isOutgoing: false, author: "Yusuf"),
        Entry(text: "I can bring tea and dates.", isOutgoing: true, author: nil),
        Entry(text: "Loose tea, not bags, please.", isOutgoing: false, author: "Maryam"),
    ]

    private var window: UIWindow?
    private var log: ChatSearchLog?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        log = nil
        super.tearDown()
    }

    /// The steps stand at the second match of three, older than the newest one: both buttons go.
    func testTheSearchOfAConversationWithOnePerson() {
        runChecks {
            let screen = try searching(ChatSearchSnapshotTest.personMatches,
                                       steps: ChatSearchSteps(count: 3, current: 1, mayFindOlder: false), style: .light)
            XCTAssertEqual(screen.steps.counterLabel.text, "2 of 3")
            XCTAssertTrue(screen.steps.olderButton.isEnabled)
            XCTAssertTrue(screen.steps.newerButton.isEnabled)
            verify(screen)
        }
    }

    /// At the oldest match, with no history left to look through: up is off.
    func testTheSearchOfAConversationWithOnePersonInTheDark() {
        runChecks {
            let screen = try searching(ChatSearchSnapshotTest.personMatches,
                                       steps: ChatSearchSteps(count: 3, current: 2, mayFindOlder: false), style: .dark)
            XCTAssertEqual(screen.steps.counterLabel.text, "3 of 3")
            XCTAssertFalse(screen.steps.olderButton.isEnabled)
            XCTAssertTrue(screen.steps.newerButton.isEnabled)
            verify(screen)
        }
    }

    /// At the newest match, with older history still to look through: down is off.
    func testTheSearchOfAGroup() {
        runChecks {
            let screen = try searching(ChatSearchSnapshotTest.groupMatches,
                                       steps: ChatSearchSteps(count: 4, current: 0, mayFindOlder: true), style: .light)
            XCTAssertEqual(screen.steps.counterLabel.text, "1 of 4")
            XCTAssertTrue(screen.steps.olderButton.isEnabled)
            XCTAssertFalse(screen.steps.newerButton.isEnabled)
            verify(screen)
        }
    }

    func testTheSearchOfAGroupInTheDark() {
        runChecks {
            let screen = try searching(ChatSearchSnapshotTest.groupMatches,
                                       steps: ChatSearchSteps(count: 4, current: 1, mayFindOlder: true), style: .dark)
            XCTAssertEqual(screen.steps.counterLabel.text, "2 of 4")
            verify(screen)
        }
    }

    /// KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): what the search of a group
    /// found, as a list in the place of the log, the newest first: each row the tile and the name of who wrote it ("You"
    /// for ours), the moment its bubble shows and one line of its words with the query marked; the line of a match that
    /// stands far in starts at a word before it, after an ellipsis. The row the steps stand at is on selected, and the
    /// button at the start of the steps offers the chat again.
    func testTheListOfWhatTheSearchOfAGroupFound() {
        runChecks {
            let screen = try listing(steps: ChatSearchSteps(count: 4, current: 1, mayFindOlder: false), style: .light)
            XCTAssertEqual(screen.steps.listButton.accessibilityLabel, "Show in chat")
            verify(screen)
        }
    }

    func testTheListOfWhatTheSearchOfAGroupFoundInTheDark() {
        runChecks {
            let screen = try listing(steps: ChatSearchSteps(count: 4, current: 0, mayFindOlder: false), style: .dark)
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

    /// The search open over `matches`, the newest first, with the steps at `steps`, as the conversation lays it out: the
    /// field of the search under the status bar, the log under it, and the steps on the keyboard.
    private func searching(_ matches: [Entry], steps: ChatSearchSteps, style: UIUserInterfaceStyle) throws -> Screen {
        let scene = try appScene()
        let window = UIWindow(windowScene: scene)
        window.frame = ChatSearchSnapshotTest.screenBounds
        window.overrideUserInterfaceStyle = style
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        let host: UIView = controller.view
        host.frame = window.bounds
        host.backgroundColor = KQColor.surface
        let width = host.bounds.width

        let field = UISearchBar()
        field.searchBarStyle = .minimal
        field.placeholder = String(localized: "group_messages_search_placeholder")
        field.text = ChatSearchSnapshotTest.query
        field.showsCancelButton = true
        let fieldHeight = field.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        field.frame = CGRect(x: 0, y: ChatSearchSnapshotTest.statusBar, width: width, height: fieldHeight)
        host.addSubview(field)
        let line = UIView(frame: CGRect(x: 0, y: field.frame.maxY, width: width, height: KQStroke.hairline))
        line.backgroundColor = KQColor.line
        host.addSubview(line)

        let keyboard = UIView(frame: CGRect(x: 0, y: host.bounds.maxY - ChatSearchSnapshotTest.keyboardHeight,
                                            width: width, height: ChatSearchSnapshotTest.keyboardHeight))
        keyboard.backgroundColor = KQColor.sunken
        host.addSubview(keyboard)

        // Across the screen right on the keyboard, as tall as it asks, as the conversation stands it on the keyboard
        // layout guide. The bar lays itself out with constraints, so a frame given to it would not hold.
        let bar = ChatSearchStepperBar()
        bar.show(steps)
        host.addSubview(bar)
        bar.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            bar.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            bar.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            bar.bottomAnchor.constraint(equalTo: keyboard.topAnchor),
        ])
        host.layoutIfNeeded()

        let theme = try style == .dark ? darkTheme() : self.theme!
        let log = ChatSearchLog(theme: theme, entries: matches)
        self.log = log
        let table = UITableView(frame: CGRect(x: 0, y: line.frame.maxY, width: width, height: bar.frame.minY - line.frame.maxY),
                                style: .plain)
        // Flipped, the newest match at the bottom, as the log of the conversation.
        table.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        table.backgroundColor = KQColor.bg
        table.separatorStyle = .none
        table.contentInsetAdjustmentBehavior = .never
        table.rowHeight = UITableViewAutomaticDimension
        table.estimatedRowHeight = 44
        table.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        table.dataSource = log
        host.insertSubview(table, belowSubview: bar)
        table.reloadData()
        host.layoutIfNeeded()
        table.layoutIfNeeded()
        // The rows measure themselves and the text views draw the lines on the screen.
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        table.layoutIfNeeded()

        if let current = steps.current {
            let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: current, section: 0)), "the current match is not on the screen")
            UIView.performWithoutAnimation {
                AirBubbleLight.glow(on: cell)
            }
        }

        let screen = Screen(window: window, field: field, table: table, steps: bar, keyboard: keyboard, style: style)
        assertTheFieldIsAtTheTopAndTheStepsOnTheKeyboard(screen)
        return screen
    }

    /// The rows of the list of what the search of a group found, the newest first.
    private static let listRows: [ChatSearchList.Row] = [
        listRow("Maryam", time: "9:41", words: "Tea is ready in the hall."),
        listRow("Yusuf", time: "9:12",
                words: "After the lesson we can all stay a little longer and drink some tea together, then walk home."),
        listRow(nil, time: "Yesterday", words: "I can bring tea and dates."),
        listRow("Maryam", time: "Sat", words: "Loose tea, not bags, please."),
    ]

    /// A row of the list: a member's, in their tone, or ours (nil) on our own tile.
    private static func listRow(_ author: String?, time: String, words: String) -> ChatSearchList.Row {
        guard let author = author else {
            return ChatSearchList.Row(name: String(localized: "air_you"), tile: .me(initials: "N"), photo: nil, time: time,
                                      words: words)
        }
        return ChatSearchList.Row(name: author, tile: .person(initials: AirInitials.from(author), tone: AirTone.index(for: author)),
                                  photo: nil, time: time, words: words)
    }

    /// The search of a group open with its list shown, the steps at `steps`: the list in the place of the log, which is
    /// not drawn under it, and the button at the start of the steps offering the chat.
    private func listing(steps: ChatSearchSteps, style: UIUserInterfaceStyle) throws -> Screen {
        let screen = try searching(ChatSearchSnapshotTest.groupMatches, steps: steps, style: style)
        let host = try XCTUnwrap(screen.table.superview)
        let list = ChatSearchList(frame: screen.table.frame)
        let rows = ChatSearchSnapshotTest.listRows
        list.row = { rows[$0] }
        host.insertSubview(list, belowSubview: screen.steps)
        screen.table.isHidden = true
        list.isHidden = false
        screen.steps.showsList(true)
        list.reload(count: rows.count, query: ChatSearchSnapshotTest.query, current: steps.current, scrollingToCurrent: true)
        host.layoutIfNeeded()
        // The rows measure themselves.
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        list.table.layoutIfNeeded()
        XCTAssertEqual(list.table.visibleCells.count, rows.count, "a row of the list is off the screen")
        return screen
    }

    /// The field of the search under the status bar, the steps right on the keyboard, the log between them.
    private func assertTheFieldIsAtTheTopAndTheStepsOnTheKeyboard(_ screen: Screen, file: StaticString = #file, line: UInt = #line) {
        XCTAssertEqual(screen.field.frame.minY, ChatSearchSnapshotTest.statusBar, file: file, line: line)
        XCTAssertLessThan(screen.field.frame.maxY, screen.table.frame.minY + 1, file: file, line: line)
        XCTAssertEqual(screen.steps.frame.maxY, screen.keyboard.frame.minY, accuracy: 0.5, file: file, line: line)
        XCTAssertEqual(screen.steps.frame.width, screen.window.bounds.width, accuracy: 0.5, "the steps do not span the screen",
                       file: file, line: line)
        XCTAssertEqual(screen.table.frame.maxY, screen.steps.frame.minY, accuracy: 0.5, file: file, line: line)
        XCTAssertGreaterThanOrEqual(screen.steps.frame.height, KQSize.targetIos, "the buttons are no 44 point targets",
                                    file: file, line: line)
    }

    private func verify(_ screen: Screen, file: StaticString = #file, line: UInt = #line) {
        FBSnapshotVerifyView(screen.window, identifier: screen.style == .dark ? "dark" : "light", file: file, line: line)
    }

    /// The window scene of the app, which the window needs to show. The app connects it once it has launched, and a busy
    /// machine can start the tests before that.
    private func appScene() throws -> UIWindowScene {
        let deadline = Date().addingTimeInterval(30)
        while !UIApplication.shared.connectedScenes.contains(where: { $0 is UIWindowScene }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        return try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                             "the app has no window scene")
    }

    /// The theme the app loads in the dark (ThemeAppearance.loadTheme).
    private func darkTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "dark-theme", ofType: "yaml"))
        return try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
    }
}

/// The matches of a search, the newest first, as the conversation fills its log while searching: the words found marked,
/// the author's name over the first entry of a run, and in a group the member's tile beside their entries.
private final class ChatSearchLog: NSObject, UITableViewDataSource {
    let theme: Theme
    let entries: [ChatSearchSnapshotTest.Entry]
    /// A group's: its members name their entries.
    let isGroup: Bool

    init(theme: Theme, entries: [ChatSearchSnapshotTest.Entry]) {
        self.theme = theme
        self.entries = entries
        self.isGroup = entries.contains { $0.author != nil }
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return entries.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let entry = entries[indexPath.row]
        let model = AirEntryTextCellModel()
        model.message = entry.text
        model.searchHighlight = "tea"
        model.timeText = "9:41"
        model.isOutgoing = entry.isOutgoing
        model.status = entry.isOutgoing ? .delivered : .none
        let older = indexPath.row + 1 < entries.count ? entries[indexPath.row + 1] : nil
        let newer = indexPath.row > 0 ? entries[indexPath.row - 1] : nil
        let startsRun = older.map { $0.isOutgoing != entry.isOutgoing || $0.author != entry.author } ?? true
        let endsRun = newer.map { $0.isOutgoing != entry.isOutgoing || $0.author != entry.author } ?? true
        model.runPlace = AirBubbleRunPlace(joinsAbove: !startsRun, joinsBelow: !endsRun)
        if isGroup, !entry.isOutgoing, let author = entry.author {
            if startsRun {
                model.authorText = author
                model.authorColor = AirTone.color(at: AirTone.index(for: author))
            }
            model.authorTile = AirAuthorTile(style: .person(initials: AirInitials.from(author), tone: AirTone.index(for: author)),
                                             shows: endsRun, onTap: nil)
        }
        let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier,
                                                 for: indexPath) as! AirEntryTextCell
        cell.setupWithTheme(theme, model: model)
        cell.transform = tableView.transform
        return cell
    }
}
