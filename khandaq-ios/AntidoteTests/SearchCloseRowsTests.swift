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
