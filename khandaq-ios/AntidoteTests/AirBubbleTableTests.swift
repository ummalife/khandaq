// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// The rows of a conversation in a real table: each is as tall as what it shows in the width it gets, whatever the table's
/// editing and the safe area take of it and however the device turns; and a reused cell shows nothing of its last row.
final class AirBubbleTableTests: CellSnapshotTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    // MARK: Rows

    private static let long = (1...60).map { "word\($0)" }.joined(separator: " ")
    private static let arabic = "السلام عليكم ورحمة الله وبركاته هل ما زلنا على موعد الليلة عند البوابة القديمة"

    private func text(_ message: String, outgoing: Bool = false, change: (AirEntryTextCellModel) -> Void = { _ in }) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = message
        model.timeText = "9:41"
        model.isOutgoing = outgoing
        model.status = outgoing ? .seen : .none
        change(model)
        return model
    }

    /// Every kind of a text row, each with something no other has.
    private func texts() -> [AirEntryTextCellModel] {
        var reply = MessageReplyHelper.ReplyMeta()
        reply.senderName = "Amina"
        reply.previewText = "Are we still on for Thursday?"
        return [
            text("Salam"),
            text(AirBubbleTableTests.long, outgoing: true) { $0.edited = true },
            text(AirBubbleTableTests.arabic),
            text("🎉🎉", outgoing: true),
            text("Yes, after maghrib") {
                $0.replyMeta = reply
                $0.searchHighlight = "maghrib"
            },
            text("The tickets are booked", outgoing: true) {
                $0.reactionChips = [AirReactionChip(emoji: "❤️", count: 2, own: true), AirReactionChip(emoji: "👍", count: 1, own: false)]
            },
            text("See you at the gate") {
                $0.dateSeparator = "Today"
                $0.unreadSeparator = true
                $0.runPlace = AirBubbleRunPlace(joinsAbove: false, joinsBelow: true)
            },
            text("The keys are with me") {
                $0.authorText = "Amina"
                $0.authorColor = AirTone.color(at: 2)
                $0.authorTile = AirAuthorTile(style: .person(initials: "A", tone: 2), shows: true, onTap: nil)
                $0.mentionsYou = true
            },
            text("Only you see this one", outgoing: true) { $0.privateNote = "Privately to Amina" },
        ]
    }

    private func photo(_ caption: String?) -> ChatOutgoingFileCellModel {
        let model = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "gate.jpg", bytes: 3_140, uti: "public.jpeg")
        model.previewSize = CGSize(width: 400, height: 300)
        model.caption = caption
        model.delivered = true
        model.seen = true
        return model
    }

    /// Every kind of a row of a file.
    private func files() -> [ChatOutgoingFileCellModel] {
        let reacted = photo(nil)
        reacted.reactionChips = [AirReactionChip(emoji: "👍", count: 1, own: false)]
        reacted.dateSeparator = "Today"
        let waiting = fileEntry(ChatOutgoingFileCellModel(), state: .waitingConfirmation)
        waiting.personName = "Amina"
        // A search found it by its name (MSG-13): the places of the query are marked in it.
        let found = fileEntry(ChatOutgoingFileCellModel(), state: .done, name: "Route to the gate.pdf")
        found.searchHighlight = "gate"
        return [
            photo(nil),
            photo("The old gate by the fountain, as we left it"),
            reacted,
            fileEntry(ChatOutgoingFileCellModel(), state: .done, name: AirBubbleTableTests.long + ".pdf"),
            waiting,
            voiceEntry(ChatOutgoingFileCellModel()),
            found,
        ]
    }

    private func call() -> ChatIncomingCallCellModel {
        let model = ChatIncomingCallCellModel()
        model.answered = true
        model.callDuration = 252
        model.timeText = "9:41"
        return model
    }

    // MARK: Table

    /// A conversation `width` wide in a window of the app's scene.
    private func table(_ log: TableLog, width: CGFloat = 390) throws -> UITableView {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: width, height: 844)
        let host = TableHost(log: log)
        window.rootViewController = host
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        return host.tableView
    }

    /// The rows on the screen where the table stands, as the change before left them; then every row, from one end of
    /// the table to the other: each is as tall as what it holds, and holds it in its width.
    private func checkRows(_ table: UITableView, _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        table.layoutIfNeeded()
        _ = checkShownRows(table, "\(what), where it stood", file: file, line: line)
        // The table keeps in place the rows it shows while it measures the rows it had estimated: back to the start until
        // it stays there.
        var tries = 0
        repeat {
            table.contentOffset = .zero
            table.layoutIfNeeded()
            tries += 1
        } while table.contentOffset.y > 0.5 && tries < 10
        var seen = Set<Int>()
        var guardian = 0
        while guardian < 400 {
            guardian += 1
            seen.formUnion(checkShownRows(table, what, file: file, line: line))
            let end = table.contentSize.height - table.bounds.height
            guard table.contentOffset.y < end - 0.5 else {
                break
            }
            table.contentOffset.y = min(table.contentOffset.y + 300, end)
            table.layoutIfNeeded()
        }
        XCTAssertEqual(seen.count, table.numberOfRows(inSection: 0),
                       "\(what): not every row was shown: \(seen.sorted()) in \(guardian) steps, \(table.contentSize.height) tall, at \(table.contentOffset.y)",
                       file: file, line: line)
    }

    /// Every row on the screen is as tall as what it holds and holds it in its width; the rows checked.
    private func checkShownRows(_ table: UITableView, _ what: String, file: StaticString, line: UInt) -> Set<Int> {
        var shown = Set<Int>()
        for case let cell as ChatMovableDateCell in table.visibleCells {
            guard let bubble = cell.bubble, let row = table.indexPath(for: cell)?.row else {
                continue
            }
            shown.insert(row)
            // KHANDAQ (redesign v2, C03): chips in the meta stand inside the bubble.
            let reactions = bubble.reactionsView
            let bottom = reactions.isHidden || !bubble.reactionsStandUnder ? bubble.frame.maxY : reactions.frame.maxY
            let insets = AirBubbleMetrics.rowInsets(bubble.runPlace)
            XCTAssertEqual(cell.contentView.bounds.height, bottom + insets.bottom, accuracy: 1,
                           "\(what): row \(row), \(cell.bounds.width) wide, its content \(cell.contentView.bounds.width)", file: file, line: line)
            XCTAssertGreaterThanOrEqual(bubble.frame.minX, 0, "\(what): row \(row)", file: file, line: line)
            XCTAssertLessThanOrEqual(bubble.frame.maxX, cell.contentView.bounds.width + 0.5, "\(what): row \(row)", file: file, line: line)
        }
        return shown
    }

    func testARowIsAsTallAsWhatItShowsInTheWidthItGets() throws {
        var models = [ChatMovableDateCellModel]()
        for _ in 0..<3 {
            models += texts() as [ChatMovableDateCellModel]
            models += files() as [ChatMovableDateCellModel]
            models.append(call())
        }
        let log = TableLog(theme: theme, models: models)
        let table = try self.table(log)
        let host = try XCTUnwrap(window?.rootViewController as? TableHost)
        checkRows(table, "upright")

        table.airSetEditing(true, animated: false)
        table.layoutIfNeeded()
        checkRows(table, "Select")
        table.reloadData()
        checkRows(table, "Select, loaded anew")
        table.airSetEditing(false, animated: false)
        table.layoutIfNeeded()
        checkRows(table, "after Select")

        // A phone on its side, with its notch, and a tablet turned from one side to the other.
        for (size, notch) in [(CGSize(width: 844, height: 390), CGFloat(47)), (CGSize(width: 390, height: 844), 0),
                              (CGSize(width: 1024, height: 768), 0), (CGSize(width: 768, height: 1024), 0), (CGSize(width: 320, height: 1024), 0)] {
            host.additionalSafeAreaInsets = UIEdgeInsets(top: 0, left: notch, bottom: 0, right: notch)
            window?.frame = CGRect(origin: .zero, size: size)
            window?.layoutIfNeeded()
            checkRows(table, "\(size.width) wide")
            table.airSetEditing(true, animated: false)
            table.reloadData()
            checkRows(table, "Select, \(size.width) wide")
            table.airSetEditing(false, animated: false)
            table.reloadData()
            checkRows(table, "\(size.width) wide, after Select")
        }
    }

    /// A long text and a voice note, ours and theirs, are as tall as they are laid out in a log 320, 375 and 430 wide,
    /// upright, in Select and after it: the height and the layout are worked out in the width the content view gets, so the
    /// log does not jump and a voice note is not cut. The run at XL sets the simulator's text size (KQ_CONTENT_SIZE).
    func testALongTextAndAVoiceNoteAreAsTallAsTheyAreLaidOut() throws {
        let sizes: [String: UIContentSizeCategory] = ["large": .large, "extra-large": .extraLarge,
                                                      "accessibility-extra-large": .accessibilityExtraLarge]
        let category = UIApplication.shared.preferredContentSizeCategory
        if let size = ProcessInfo.processInfo.environment["KQ_CONTENT_SIZE"], !size.isEmpty {
            XCTAssertEqual(category, sizes[size], "the app has the text size the run set")
        }
        func rows() -> [ChatMovableDateCellModel] {
            var models = [ChatMovableDateCellModel]()
            for _ in 0..<4 {
                models.append(text(AirBubbleTableTests.long, outgoing: true) { $0.edited = true })
                models.append(text(AirBubbleTableTests.long))
                models.append(voiceEntry(ChatOutgoingFileCellModel()))
                models.append(text(AirBubbleTableTests.arabic, outgoing: true))
            }
            return models
        }
        for width in [CGFloat(320), 375, 430] {
            let table = try self.table(TableLog(theme: theme, models: rows()), width: width)
            let what = "\(width) wide at \(category.rawValue)"
            checkRows(table, what)
            table.airSetEditing(true, animated: false)
            table.layoutIfNeeded()
            checkRows(table, "Select, \(what)")
            table.reloadData()
            checkRows(table, "Select, loaded anew, \(what)")
            table.airSetEditing(false, animated: false)
            table.layoutIfNeeded()
            checkRows(table, "after Select, \(what)")
            window?.isHidden = true
            window = nil
        }
    }

    /// A chosen row is lit when it comes back to the screen, and no row it lent its cell to.
    func testAChosenRowIsLitWhenItComesBack() throws {
        let log = TableLog(theme: theme, models: (0..<120).map { text("Message \($0)") })
        let table = try self.table(log)
        table.airSetEditing(true, animated: false)
        table.layoutIfNeeded()
        table.selectRow(at: IndexPath(row: 1, section: 0), animated: false, scrollPosition: .none)
        func lit() -> [Int] {
            return table.visibleCells.compactMap { cell in
                (cell as? ChatMovableDateCell)?.bubble?.light.isOn == true ? table.indexPath(for: cell)?.row : nil
            }
        }
        XCTAssertEqual(lit(), [1])
        for _ in 0..<12 {
            table.contentOffset.y += 300
            table.layoutIfNeeded()
        }
        XCTAssertEqual(lit(), [])
        table.contentOffset = .zero
        table.layoutIfNeeded()
        XCTAssertEqual(lit(), [1])
        table.airSetEditing(false, animated: false)
        table.layoutIfNeeded()
        XCTAssertEqual(lit(), [])
    }

    /// From the last of its run to its first a row stays as tall as it is: its bubble moves in it all the same.
    func testABubbleMovesInARowThatStaysAsTall() {
        let shown = AirEntryTextCell()
        shown.setupWithTheme(theme, model: text("Salam") { $0.runPlace = AirBubbleRunPlace(joinsAbove: true, joinsBelow: false) })
        layoutAsTheLogDoes(shown)
        let height = shown.frame.height
        XCTAssertEqual(shown.bubbleView.frame.minY, AirBubbleMetrics.gapInRun / 2)

        XCTAssertTrue(shown.move(to: AirBubbleRunPlace(joinsAbove: false, joinsBelow: true)))
        shown.layoutIfNeeded()
        XCTAssertEqual(shown.bubbleView.frame.minY, AirBubbleMetrics.gapBetweenRuns / 2)
        XCTAssertEqual(shown.systemLayoutSizeFitting(CGSize(width: 320, height: 0),
                                                     withHorizontalFittingPriority: .required,
                                                     verticalFittingPriority: .fittingSizeLevel).height, height, accuracy: 1)
    }

    /// Reactions that come to a file already shown find their place under it.
    func testReactionsThatComeLaterFindTheirPlace() {
        let shown = ChatOutgoingFileCell()
        shown.setupWithTheme(theme, model: photo(nil))
        layoutAsTheLogDoes(shown)
        shown.bindReactions([AirReactionChip(emoji: "👍", count: 1, own: false)])
        shown.layoutIfNeeded()
        XCTAssertEqual(shown.bubbleView.reactionsView.frame.minY, shown.bubbleView.frame.maxY + AirBubbleMetrics.reactionsGap, accuracy: 0.5)
    }

    // MARK: Reuse

    func testAReusedTextShowsNothingOfItsLastRow() throws {
        try checkReuse(texts()) { AirEntryTextCell() }
    }

    func testAReusedFileShowsNothingOfItsLastRow() throws {
        try checkReuse(files()) { ChatOutgoingFileCell() }
    }

    /// Every row after every other on one cell looks and reads as it does on a cell of its own.
    private func checkReuse(_ models: [ChatMovableDateCellModel], file: StaticString = #filePath, line: UInt = #line,
                            make: () -> ChatMovableDateCell) throws {
        func show(_ index: Int, on cell: ChatMovableDateCell) {
            cell.setupWithTheme(theme, model: models[index])
            if let cell = cell as? ChatGenericFileCell, (models[index] as? ChatGenericFileCellModel)?.previewSize != nil {
                cell.setButtonImage(AirBubbleTableTests.preview)
                if index == 0 {
                    cell.setVideoPlayOverlay()
                    cell.setVideoDurationLabel("0:14")
                }
            }
            layoutAsTheLogDoes(cell)
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 900))
        window.backgroundColor = KQColor.bg
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        func look(_ cell: ChatMovableDateCell) throws -> Data {
            let image = UIGraphicsImageRenderer(size: cell.bounds.size).image { cell.layer.render(in: $0.cgContext) }
            return try XCTUnwrap(UIImagePNGRepresentation(image))
        }
        var fresh = [(look: Data, label: String?, value: String?)]()
        for index in models.indices {
            let cell = make()
            window.addSubview(cell)
            show(index, on: cell)
            fresh.append((try look(cell), cell.accessibilityLabel, cell.accessibilityValue))
            cell.removeFromSuperview()
        }
        for first in models.indices {
            for second in models.indices {
                let cell = make()
                window.addSubview(cell)
                show(first, on: cell)
                cell.bubble?.light.showMenu(true, animated: false)
                cell.prepareForReuse()
                show(second, on: cell)
                XCTAssertTrue(try look(cell) == fresh[second].look, "row \(second) after row \(first) looks like it", file: file, line: line)
                XCTAssertEqual(cell.accessibilityLabel, fresh[second].label, "row \(second) after row \(first)", file: file, line: line)
                XCTAssertEqual(cell.accessibilityValue, fresh[second].value, "row \(second) after row \(first)", file: file, line: line)
                cell.removeFromSuperview()
            }
        }
    }

    private static let preview: UIImage = {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
        }
    }()
}

private final class TableHost: UIViewController {
    let tableView = UITableView(frame: .zero, style: .plain)
    private let log: TableLog

    init(log: TableLog) {
        self.log = log
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        tableView.separatorStyle = .none
        tableView.contentInsetAdjustmentBehavior = .never
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = 44
        tableView.allowsMultipleSelectionDuringEditing = true
        tableView.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        tableView.register(ChatOutgoingFileCell.self, forCellReuseIdentifier: ChatOutgoingFileCell.staticReuseIdentifier)
        tableView.register(ChatIncomingCallCell.self, forCellReuseIdentifier: ChatIncomingCallCell.staticReuseIdentifier)
        tableView.dataSource = log
        tableView.delegate = log
        view.addSubview(tableView)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        tableView.bounds.size = view.bounds.size
        tableView.center = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
    }
}

private final class TableLog: NSObject, UITableViewDataSource, UITableViewDelegate {
    private let theme: Theme
    private let models: [ChatMovableDateCellModel]

    init(theme: Theme, models: [ChatMovableDateCellModel]) {
        self.theme = theme
        self.models = models
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return models.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let model = models[indexPath.row]
        let identifier: String
        switch model {
            case is AirEntryTextCellModel:
                identifier = AirEntryTextCell.staticReuseIdentifier
            case is ChatOutgoingFileCellModel:
                identifier = ChatOutgoingFileCell.staticReuseIdentifier
            default:
                identifier = ChatIncomingCallCell.staticReuseIdentifier
        }
        let cell = tableView.dequeueReusableCell(withIdentifier: identifier, for: indexPath)
        (cell as? ChatMovableDateCell)?.setupWithTheme(theme, model: model)
        return cell
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        cell.transform = tableView.transform
    }
}
