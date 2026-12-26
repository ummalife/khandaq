// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #114, a video of the testers, a build of 01.12.2026): a search closed in a conversation gives the log
/// back as it was. In Saved Messages the row of a photo with its caption under it had the height of a line of text once
/// the search closed, and the picture lay over the newer messages below it. The log as in the video, in Saved Messages, a
/// chat with a person and a group as the app opens them, keeps every row as it was on master (04.12.2026): this guards
/// it. A run that does not show the photo on the screen checks nothing, and fails.
final class SearchCloseRowsTests: XCTestCase {
    private static let ownKey = String(repeating: "A1", count: 28) + "AAAA0001"
    private static let friendKey = String(repeating: "B2", count: 28) + "BBBB0002"
    private static let groupSelf = String(repeating: "F6", count: 28) + "FFFF0006"
    /// Lines of history before the photos, more than the log loads at once.
    private static let historyLines = 120
    private let start: TimeInterval = 1_800_000_000

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        if let search = (window?.rootViewController as? UINavigationController)?.topViewController?
            .navigationItem.searchController, search.isActive {
            search.isActive = false
            settle(for: 0.6)
        }
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UIView.setAnimationsEnabled(true)
        super.tearDown()
    }

    private enum Kind: CaseIterable {
        case person, saved, group
    }

    /// The search closed with its Cancel, and with its query wiped out first: each row keeps the height it had. The
    /// query is typed a letter at a time, as a person types it.
    func testEveryRowKeepsItsHeightOnceTheSearchCloses() throws {
        var differ: [String] = []
        for kind in Kind.allCases {
            for wipedFirst in [false, true] {
                let says = ["\(kind)", wipedFirst ? "the query wiped out first" : "closed at once"].joined(separator: ", ")
                let screen = try open(kind)
                let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view), says)
                // The log as it stands once it has come to rest after the screen opened.
                waitUntilStill(table, says)
                let before = heights(in: table, of: screen)
                let noteBefore = layoutNote(table, of: screen)
                let frameBefore = table.frame
                let insetsBefore = table.adjustedContentInset
                guard before["photo-2"] != nil else {
                    // Nothing to compare: a run that saw no photo checks nothing.
                    differ.append("\(says): the photo with its caption is not on the screen, rows \(before.keys.sorted())")
                    close()
                    continue
                }

                let search = try openSearch(on: screen, says: says)
                for query in ["t", "te", "tea"] {
                    search.searchBar.text = query
                    (screen as? UISearchResultsUpdating)?.updateSearchResults(for: search)
                    settle(for: 0.3)
                }
                XCTAssertGreaterThan(table.numberOfRows(inSection: 0), 0, "\(says): the search found nothing")
                if wipedFirst {
                    search.searchBar.text = ""
                    (screen as? UISearchResultsUpdating)?.updateSearchResults(for: search)
                    settle(for: 0.3)
                }
                search.isActive = false
                // KHANDAQ (04.12.2026): the search goes in steps on the main loop (the field leaves the header, the
                // steps give the field its place back, the keyboard goes): its end is waited for by what the screen
                // shows, then a pass of layout. A fixed 0.8 s was too short in a whole run of the tests, and the rows
                // were measured while the log still moved.
                waitUntil("\(says): the search did not close") {
                    !search.isActive && screen.navigationItem.searchController == nil && table.frame == frameBefore
                        && table.adjustedContentInset == insetsBefore
                }
                screen.view.layoutIfNeeded()
                table.layoutIfNeeded()

                let after = heights(in: table, of: screen)
                for (row, height) in before.sorted(by: { $0.key < $1.key }) {
                    guard let now = after[row] else {
                        differ.append("\(says): \(row) is off the screen once the search closed; before \(noteBefore); "
                                      + "after \(layoutNote(table, of: screen)); search active \(search.isActive), "
                                      + "field in the header \(screen.navigationItem.searchController != nil), "
                                      + "animations \(UIView.areAnimationsEnabled)")
                        continue
                    }
                    if abs(now - height) > 1 {
                        differ.append("\(says): \(row) was \(height) high and is \(now)")
                    }
                }
                differ += overflows(in: table, of: screen).map { "\(says): \($0)" }
                close()
            }
        }
        XCTAssertTrue(differ.isEmpty, "\(differ.count) differ:\n" + differ.joined(separator: "\n"))
    }

    /// KHANDAQ (MSG-13, the owner's word of 15.12.2026, as Telegram): Reply chosen while the search is open closes it,
    /// and the field comes back at once with the bar of the reply over it. Under the steps of the search the bar stood
    /// out of sight and the field took the keyboard unseen: the one who chose Reply saw nothing happen.
    func testReplyChosenUnderTheSearchClosesItAndTheFieldComesBackWithTheBar() throws {
        var wrong: [String] = []
        for kind in Kind.allCases {
            let says = "\(kind)"
            let screen = try open(kind)
            let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view), says)
            waitUntilStill(table, says)
            let search = try openSearch(on: screen, says: says)
            search.searchBar.text = "tea"
            (screen as? UISearchResultsUpdating)?.updateSearchResults(for: search)
            settle(for: 0.3)
            guard let row = (0..<table.numberOfRows(inSection: 0)).last(where: {
                name(ofRow: $0, of: screen) == "Tea is ready"
            }) else {
                wrong.append("\(says): no row says \"Tea is ready\"")
                close()
                continue
            }
            let reply: ChatReplyController
            if let group = screen as? ChatGroupController {
                group.startReply(to: group.messageEntry(atDisplayIndex: row).message)
                reply = group.replyController
            }
            else {
                let person = try XCTUnwrap(screen as? ChatPrivateController, says)
                let path = IndexPath(row: row, section: 0)
                table.scrollToRow(at: path, at: .middle, animated: false)
                table.layoutIfNeeded()
                guard let cell = table.cellForRow(at: path) as? ChatMovableDateCell else {
                    wrong.append("\(says): the row of \"Tea is ready\" has no cell on the screen")
                    close()
                    continue
                }
                person.chatMovableDateCellReplyPressed(cell)
                reply = person.replyController
            }
            waitUntil("\(says): Reply left the search open") {
                !search.isActive && screen.navigationItem.searchController == nil
            }
            let bar = reply.previewView
            let field = Self.find(ChatInputView.self, in: screen.view)
            waitUntil("\(says): the field and the bar of the reply did not come back in sight") {
                !bar.isHidden && bar.alpha > 0.99 && (field?.alpha ?? 0) > 0.99
            }
            if reply.pendingMeta?.previewText != "Tea is ready" {
                wrong.append("\(says): the bar quotes \(reply.pendingMeta?.previewText ?? "nothing")")
            }
            if let steps = Self.find(ChatSearchStepperBar.self, in: screen.view), !steps.isHidden, steps.alpha > 0.01 {
                wrong.append("\(says): the steps of the search stayed in sight")
            }
            close()
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) wrong:\n" + wrong.joined(separator: "\n"))
    }

    /// KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the list of what the search
    /// of a conversation with one person and of Saved Messages found, the newest first, in the place of the log, which
    /// is not drawn under it. Ours is "You" on our own tile, and in Saved Messages every row is; the person's by their
    /// name, in their tone. Cancel closes the search and the list together.
    func testTheListOfWhatTheSearchFoundSaysWhoWroteEachRow() throws {
        for kind in [Kind.person, .saved] {
            let says = "\(kind)"
            let screen = try open(kind)
            let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view), says)
            let search = try openSearch(on: screen, says: says)
            search.searchBar.text = "tea"
            (screen as? UISearchResultsUpdating)?.updateSearchResults(for: search)
            let steps = try XCTUnwrap(Self.find(ChatSearchStepperBar.self, in: screen.view), says)
            XCTAssertNil(Self.find(ChatSearchList.self, in: screen.view), "\(says): a second table while the log shows")
            waitUntil("\(says): the steps do not stand at the newest of four") {
                steps.counterLabel.text == String(localized: "chat_search_counter_format", 1, 4)
            }

            steps.listButton.sendActions(for: .touchUpInside)
            let list = try XCTUnwrap(Self.find(ChatSearchList.self, in: screen.view), "\(says): the button shows no list")
            XCTAssertFalse(list.isHidden, "\(says): the button shows no list")
            XCTAssertTrue(table.isHidden, "\(says): the log is still drawn under the list")
            XCTAssertEqual(list.frame, table.frame, "\(says): the list does not stand in the place of the log")
            let rows = (0..<list.count).compactMap { list.row?($0) }
            XCTAssertEqual(rows.map { $0.words ?? "" }, ["Tea is ready", "Tea at 120", "Tea at 80", "Tea at 40"], says)
            XCTAssertEqual(rows.map { $0.name }, Array(repeating: String(localized: "air_you"), count: 4), says)
            XCTAssertTrue(rows.allSatisfy { if case .me = $0.tile { return true } else { return false } },
                          "\(says): ours is not on our own tile")

            // Theirs: the person by their name and tone; in Saved Messages still ours.
            let person = try XCTUnwrap(screen as? ChatPrivateController, says)
            let theirs = try message(at: start, in: person.chat) {
                $0.senderUniqueIdentifier = "their-friend"
            }
            let host: ChatSearchStepperHost = person
            let author = host.searchAuthor(of: theirs)
            if kind == .saved {
                XCTAssertEqual(author.name, String(localized: "air_you"), says)
            }
            else {
                XCTAssertEqual(author.name, "Amina", says)
                XCTAssertEqual(author.tile, .person(initials: AirInitials.from("Amina"), tone: AirTone.index(for: Self.friendKey)),
                               says)
            }

            search.isActive = false
            waitUntil("\(says): Cancel did not close the search") {
                !search.isActive && screen.navigationItem.searchController == nil
            }
            XCTAssertTrue(list.isHidden, "\(says): Cancel left the list")
            XCTAssertNil(list.superview, "\(says): the list stays in the screen after Cancel")
            XCTAssertFalse(table.isHidden, "\(says): the log is not drawn once the search closed")
            XCTAssertNil(screen.view.accessibilityElements, "\(says): VoiceOver still reaches only the list")
            close()
        }
    }

    /// KHANDAQ (APP-13 i20, docs/SPOKEN.md section 4): in a chat with a person, as in a group, the query as typed
    /// brings its newest match up and moves no focus, and Up takes VoiceOver's focus to the match it brings up.
    func testInAChatWithAPersonTheQueryAsTypedMovesNoFocusAndUpTakesIt() throws {
        let reader = listenToTheLog()
        let screen = try open(.person)
        let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view))
        waitUntilStill(table, "person")
        // Each bring-up lays its row out at once, so its glow and its move come on the next turn of the main loop.
        UIView.setAnimationsEnabled(false)
        let search = try openSearch(on: screen, says: "person")
        search.searchBar.text = "tea"
        (screen as? UISearchResultsUpdating)?.updateSearchResults(for: search)
        let steps = try XCTUnwrap(Self.find(ChatSearchStepperBar.self, in: screen.view))
        waitUntil("the steps do not stand at the newest of four") {
            steps.counterLabel.text == String(localized: "chat_search_counter_format", 1, 4)
        }
        waitUntil("the newest match does not glow") {
            table.visibleCells.contains { AirBubbleLight.glows(on: $0) }
        }
        settle(for: 0.3)
        XCTAssertEqual(reader.moves.count, 0, "the query as typed moved VoiceOver's focus")

        steps.olderButton.sendActions(for: .touchUpInside)
        waitUntil("up does not take VoiceOver's focus to its match") { reader.moves.count == 1 }
        let cell = try XCTUnwrap(reader.moves.first.flatMap { $0 } as? UITableViewCell, "up took the focus to no row")
        let row = try XCTUnwrap(table.indexPath(for: cell)?.row, "up took the focus to a row not in the log")
        XCTAssertEqual(name(ofRow: row, of: screen), "Tea at 120", "up took the focus elsewhere than to its match")
        XCTAssertEqual(reader.others, [])
        close()
    }

    /// KHANDAQ (MSG-13, 15.12.2026): every way into a reply and into an edit closes an open search before the bar
    /// shows, in a chat with a person, Saved Messages and a group: the menu, the swipe, a quote, a caption and the tray
    /// come through these. An edit is not chosen in the test above: its rules ask for a message the screen of the test
    /// has none of, so its way is read here.
    func testEveryReplyAndEditClosesAnOpenSearchBeforeItsBarShows() throws {
        let app = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent("Antidote")
        let person = try String(contentsOf: app.appendingPathComponent("ChatPrivateController.swift"), encoding: .utf8)
        let group = try String(contentsOf: app.appendingPathComponent("ChatGroupController+MessageTools.swift"),
                               encoding: .utf8)
        let ways: [(String, String, String, String)] = [
            ("ChatPrivateController", person, "func chatMovableDateCellReplyPressed(", "replyController.startReply("),
            ("ChatPrivateController", person, "fileprivate func presentMessageEditor(", "messageEditor.begin("),
            ("ChatGroupController", group, "func startReply(to message: OCTMessageAbstract, quoting: String? = nil)",
             "replyController.startReply("),
            ("ChatGroupController", group, "func presentGroupMessageEditor(", "messageEditor.begin("),
        ]
        for (screen, source, head, begins) in ways {
            let body = try XCTUnwrap(Self.body(of: head, in: source), "\(screen): no \(head)")
            let closes = try XCTUnwrap(body.range(of: "closeSearchForTheField()"), "\(screen) \(head) closes no search")
            let starts = try XCTUnwrap(body.range(of: begins), "\(screen) \(head) has no \(begins)")
            XCTAssertLessThan(closes.lowerBound, starts.lowerBound,
                              "\(screen) \(head): the bar shows before the search closes")
        }
        for (screen, source) in [("ChatPrivateController", person), ("ChatGroupController", group)] {
            let body = try XCTUnwrap(Self.body(of: "func closeSearchForTheField()", in: source), screen)
            XCTAssertTrue(body.contains("guard let search = messageSearchController, search.isActive else"), screen)
            XCTAssertTrue(body.contains("search.isActive = false"), screen)
        }
    }

    /// The body of the function whose declaration starts with `head`: from its first brace to the one that closes it.
    private static func body(of head: String, in source: String) -> String? {
        guard let at = source.range(of: head), let open = source[at.upperBound...].firstIndex(of: "{") else {
            return nil
        }
        var depth = 0
        var index = open
        while index < source.endIndex {
            if source[index] == "{" {
                depth += 1
            }
            else if source[index] == "}" {
                depth -= 1
                if depth == 0 {
                    return String(source[open...index])
                }
            }
            index = source.index(after: index)
        }
        return nil
    }

    // MARK: - The screen

    /// What the log shows: its frame, its offset and insets, and each row on the screen with its place.
    private func layoutNote(_ table: UITableView, of screen: UIViewController) -> String {
        let rows = (table.indexPathsForVisibleRows ?? []).map { path -> String in
            let rect = table.rectForRow(at: path)
            return "\(name(ofRow: path.row, of: screen)?.prefix(12) ?? "?")@\(Int(rect.minY))+\(Int(rect.height))"
        }
        return "frame \(table.frame.integral), offset \(Int(table.contentOffset.y)), insets "
            + "\(Int(table.adjustedContentInset.top))/\(Int(table.adjustedContentInset.bottom)), content "
            + "\(Int(table.contentSize.height)), rows [\(rows.joined(separator: " "))]"
    }

    /// The rows on the screen by the words or the file of their message, and their heights.
    private func heights(in table: UITableView, of screen: UIViewController) -> [String: CGFloat] {
        table.layoutIfNeeded()
        var found: [String: CGFloat] = [:]
        for path in table.indexPathsForVisibleRows ?? [] {
            let rect = table.rectForRow(at: path)
            guard rect.height > 0, let name = name(ofRow: path.row, of: screen) else {
                continue
            }
            found[name] = rect.height
        }
        return found
    }

    /// The pictures of the rows on the screen that reach past their row, into the rows next to it.
    private func overflows(in table: UITableView, of screen: UIViewController) -> [String] {
        var found: [String] = []
        for cell in table.visibleCells {
            guard let path = table.indexPath(for: cell), let name = name(ofRow: path.row, of: screen) else {
                continue
            }
            let row = table.rectForRow(at: path)
            for picture in Self.all(UIImageView.self, in: cell) where !picture.isHidden && picture.alpha > 0.01
                && picture.bounds.height > 40 && picture.window != nil {
                let frame = picture.convert(picture.bounds, to: table)
                if frame.minY < row.minY - 1 || frame.maxY > row.maxY + 1 {
                    found.append("the picture of \(name) stands at \(frame.minY)...\(frame.maxY), its row at "
                                 + "\(row.minY)...\(row.maxY)")
                }
            }
        }
        return found
    }

    private func name(ofRow row: Int, of screen: UIViewController) -> String? {
        let message: OCTMessageAbstract
        if let group = screen as? ChatGroupController {
            message = group.messageEntry(atDisplayIndex: row).message
        }
        else if let person = screen as? ChatPrivateController {
            message = person.messageEntry(atDisplayIndex: row).message
        }
        else {
            return nil
        }
        guard !message.isInvalidated else {
            return nil
        }
        if let file = message.messageFile {
            return (file.fileName ?? "file").replacingOccurrences(of: ".png", with: "")
        }
        return message.messageText?.text
    }

    /// Opens the search as the button in the header does.
    private func openSearch(on screen: UIViewController, says: String) throws -> UISearchController {
        if let group = screen as? ChatGroupController {
            group.groupSearchButtonPressed()
        }
        else {
            screen.perform(NSSelectorFromString("searchButtonPressed"))
        }
        settle(for: 0.8)
        let search = try XCTUnwrap(screen.navigationItem.searchController, "\(says): the button opened no search")
        XCTAssertTrue(search.isActive, "\(says): the search did not open")
        return search
    }

    // MARK: - The conversation

    /// A conversation of a profile of the test's own, in a window of the size of a phone, as in the video of the testers:
    /// a long history with a few matches of "tea", then three photos of ours, the first and the last with a caption, a
    /// reply to the last caption, and some lines after them.
    private func open(_ kind: Kind) throws -> UIViewController {
        let group = kind == .group
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("search-close-rows-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat: OCTChat
        switch kind {
        case .group:
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 4
            realmManager.add(chat)
        case .saved:
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isSavedMessages = true
            realmManager.add(chat)
        case .person:
            let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            person.nickname = "Amina"
            person.publicKey = Self.friendKey
            person.capabilities2 = ""
            realmManager.add(person)
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: person))
        }

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        // Read to its end, as in the video: the conversation opens at its newest message, not at an unread one.
        chat.lastReadDateInterval = start + 1_000_000
        var at = start
        for line in 1...Self.historyLines {
            at += 60
            realm.add(try text(line % 40 == 0 ? "Tea at \(line)" : "Line \(line)", at: at, in: chat))
        }
        at += 3_600
        realm.add(try photo("photo-0", at: at, in: chat, directory: directory, height: 1_000))
        realm.add(try text("1", at: at + 1, in: chat))
        at += 60
        realm.add(try photo("photo-1", at: at, in: chat, directory: directory, height: 1_300))
        at += 1
        realm.add(try photo("photo-2", at: at, in: chat, directory: directory, height: 1_300))
        let caption = try text("3", at: at + 1, in: chat)
        realm.add(caption)
        // A day on, a reply to the caption, then today's lines.
        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = MessageReplyHelper.stableLocalId(caption.uniqueIdentifier)
        head.sortTimestampMs = Int64((at + 1) * 1000)
        head.previewText = "3"
        realm.add(try text(MessageReplyHelper.encode(head, bodyText: "O"), at: at + 86_400, in: chat))
        // Few lines under them, as in the video: the photo with its caption stays on the screen above them.
        for (index, words) in ["Test", "Tea is ready"].enumerated() {
            realm.add(try text(words, at: at + 2 * 86_400 + TimeInterval(index * 60), in: chat))
        }
        try realm.commitWriteTransaction()

        let screen: UIViewController
        if group {
            let groups = OCTSubmanagerGroupsMock()
            groups.realm = realm
            groups.selfPublicKey = Self.groupSelf
            let objects = OCTSubmanagerObjectsMock(realm: realm)
            let friends = OCTSubmanagerFriendsMock()
            let chats = OCTSubmanagerChatsMock(realm: realm)
            let user = OCTSubmanagerUserMock()
            let delegate = QuietGroup()
            kept += [groups, objects, friends, chats, user, delegate]
            screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        }
        else {
            let chats = OCTSubmanagerChatsMock(realm: realm)
            let objects = OCTSubmanagerObjectsMock(realm: realm)
            let files = OCTSubmanagerFilesMock()
            let user = OCTSubmanagerUserMock()
            user.publicKey = Self.ownKey
            let delegate = QuietPerson()
            kept += [chats, objects, files, user, delegate]
            screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.8)
        return screen
    }

    /// A text of ours, delivered.
    private func text(_ words: String, at date: TimeInterval, in chat: OCTChat) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        return try message(at: date, in: chat) { $0.messageText = text }
    }

    /// A photo of ours, `height` pixels high and 600 wide, in `directory`.
    private func photo(_ name: String, at date: TimeInterval, in chat: OCTChat, directory: URL,
                       height: CGFloat) throws -> OCTMessageAbstract {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let data = UIGraphicsImageRenderer(size: CGSize(width: 600, height: height), format: format).pngData { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 600, height: height))
            UIColor.red.setFill()
            context.fill(CGRect(x: 40, y: height / 2, width: 520, height: 60))
        }
        let path = directory.appendingPathComponent("\(name).png")
        try data.write(to: path)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "\(name).png"
        file.fileSize = OCTToxFileSize(data.count)
        file.fileType = .ready
        file.internalFilePath = path.path
        return try message(at: date, in: chat) { $0.messageFile = file }
    }

    private func message(at date: TimeInterval, in chat: OCTChat,
                         _ fill: (OCTMessageAbstract) -> Void) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        fill(message)
        return message
    }

    private func close() {
        if let search = (window?.rootViewController as? UINavigationController)?.topViewController?
            .navigationItem.searchController, search.isActive {
            search.isActive = false
            settle(for: 0.6)
        }
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
    }

    /// Lets the main loop run until the log stands still: its frame, offset and content the same on two looks in a row.
    private func waitUntilStill(_ table: UITableView, _ says: String) {
        var last = ""
        waitUntil("\(says): the log did not come to rest") {
            table.layoutIfNeeded()
            let now = "\(table.frame) \(table.contentOffset) \(table.contentSize) \(table.adjustedContentInset)"
            defer {
                last = now
            }
            return now == last
        }
    }

    /// Lets the main loop run until `condition` holds; `within` only bounds a state that never comes.
    private func waitUntil(_ what: String, within seconds: TimeInterval = 15, _ condition: () -> Bool) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            settle(for: 0.05)
        }
        XCTAssertTrue(condition(), what)
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    private static func find<T: UIView>(_ type: T.Type, in view: UIView?) -> T? {
        guard let view = view else {
            return nil
        }
        if let found = view as? T {
            return found
        }
        for child in view.subviews {
            if let found = find(type, in: child) {
                return found
            }
        }
        return nil
    }

    private static func all<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        return ((view as? T).map { [$0] } ?? []) + view.subviews.flatMap { all(type, in: $0) }
    }
}

private final class QuietGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class QuietPerson: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
