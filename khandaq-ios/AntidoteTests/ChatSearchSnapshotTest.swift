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
 under the field of the message (TestFlight 143021).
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
        table.backgroundColor = .clear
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
                ReplyTargetGlow.show(on: cell, color: ChatReplyQuoteView.accent(in: theme))
            }
        }

        let screen = Screen(window: window, field: field, table: table, steps: bar, keyboard: keyboard, style: style)
        assertTheFieldIsAtTheTopAndTheStepsOnTheKeyboard(screen)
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
        model.takesReadReceipts = !isGroup
        let older = indexPath.row + 1 < entries.count ? entries[indexPath.row + 1] : nil
        let startsRun = older.map { $0.isOutgoing != entry.isOutgoing || $0.author != entry.author } ?? true
        if startsRun {
            if entry.isOutgoing {
                model.authorText = String(localized: "air_you")
                model.authorColor = AirTone.you
            }
            else {
                let name = entry.author ?? "Amina"
                model.authorText = name
                model.authorColor = AirTone.color(at: isGroup ? AirTone.index(for: name) : 2)
            }
        }
        if isGroup, let author = entry.author {
            let newer = indexPath.row > 0 ? entries[indexPath.row - 1] : nil
            let endsRun = newer.map { $0.isOutgoing != entry.isOutgoing || $0.author != entry.author } ?? true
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
