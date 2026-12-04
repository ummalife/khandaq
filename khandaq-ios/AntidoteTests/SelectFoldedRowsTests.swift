// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #111, videos of the testers): Select in a group and in a chat with a person. A caption folded into
/// its photo has no row of its own, and the mark of its empty row stood out of it, half a circle under the photo; in a
/// group the bar of the messages picked stood over the field, on the newest rows of the log and their marks.
final class SelectFoldedRowsTests: XCTestCase {
    private static let ownKey = String(repeating: "A1", count: 28) + "AAAA0001"
    private static let friendKey = String(repeating: "B2", count: 28) + "BBBB0002"
    private static let groupSelf = String(repeating: "F6", count: 28) + "FFFF0006"
    private let start: TimeInterval = 1_800_000_000

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        close()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// The row of a folded caption shows no mark and takes no part in Select; its photo has the mark, and is picked.
    func testAFoldedCaptionTakesNoMarkAndItsPhotoDoesInAGroup() throws {
        try checkTheMarks(group: true)
    }

    func testAFoldedCaptionTakesNoMarkAndItsPhotoDoesWithAPerson() throws {
        try checkTheMarks(group: false)
    }

    /// The bar of the messages picked stands where the field was, under the log: no row of the log is behind it.
    func testTheBarOfThePickedCoversNoRowOfTheLogInAGroup() throws {
        try checkTheBar(group: true)
    }

    func testTheBarOfThePickedCoversNoRowOfTheLogWithAPerson() throws {
        try checkTheBar(group: false)
    }

    private func checkTheMarks(group: Bool) throws {
        let says = group ? "a group" : "a chat with a person"
        let screen = try open(group: group)
        let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view), says)
        select(on: screen)
        let source = try XCTUnwrap(table.dataSource, says)

        let caption = try XCTUnwrap(row(of: "3", in: table, of: screen), "\(says): no row of the caption")
        let photo = try XCTUnwrap(row(of: "photo-1", in: table, of: screen), "\(says): no row of the photo")
        XCTAssertEqual(table.rectForRow(at: caption).height, 0, "\(says): the caption is not folded into its photo")
        XCTAssertFalse(source.tableView?(table, canEditRowAt: caption) ?? true,
                       "\(says): the row of the folded caption takes part in Select")
        XCTAssertTrue(source.tableView?(table, canEditRowAt: photo) ?? true,
                      "\(says): the photo takes no part in Select")
        if let cell = table.cellForRow(at: caption) {
            XCTAssertTrue(Self.marks(in: cell).isEmpty, "\(says): the row of the folded caption shows a mark")
        }
        let photoCell = try XCTUnwrap(table.cellForRow(at: photo), "\(says): the photo is not on the screen")
        XCTAssertFalse(Self.marks(in: photoCell).isEmpty, "\(says): the photo shows no mark")
    }

    private func checkTheBar(group: Bool) throws {
        let says = group ? "a group" : "a chat with a person"
        let screen = try open(group: group)
        let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view), says)
        let window = try XCTUnwrap(self.window)
        select(on: screen)

        let shown = Self.all(UIToolbar.self, in: screen.view).first { !$0.isHidden && $0.window != nil }
        let bar = try XCTUnwrap(shown, "\(says): Select shows no bar")
        let barFrame = bar.convert(bar.bounds, to: window)
        for path in table.indexPathsForVisibleRows ?? [] {
            let rowFrame = table.convert(table.rectForRow(at: path), to: window)
            guard rowFrame.height > 0 else {
                continue
            }
            let covered = rowFrame.intersection(barFrame)
            XCTAssertFalse(!covered.isNull && covered.height > 1,
                           "\(says): row \(path.row) at \(rowFrame) is behind the bar at \(barFrame)")
        }
    }

    // MARK: - The screen

    /// Select, as the menu of a message begins it: on the row of the last line, that line picked.
    private func select(on screen: UIViewController) {
        if let group = screen as? ChatGroupController {
            group.toggleTableViewEditing(true, animated: false)
        }
        else if let person = screen as? ChatPrivateController,
                let table = Self.find(UITableView.self, in: screen.view),
                let last = row(of: "After it", in: table, of: screen),
                let cell = table.cellForRow(at: last) as? ChatMovableDateCell {
            person.chatMovableDateCellMorePressed(cell)
        }
        else {
            XCTFail("Select did not begin")
        }
        settle(for: 0.6)
        screen.view.layoutIfNeeded()
        Self.find(UITableView.self, in: screen.view)?.layoutIfNeeded()
    }

    /// The row of the message with `text`, or of the photo with the file `name`.
    private func row(of text: String, in table: UITableView, of screen: UIViewController) -> IndexPath? {
        for row in 0..<table.numberOfRows(inSection: 0) {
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
            if message.messageText?.text == text || message.messageFile?.fileName == "\(text).png" {
                return IndexPath(row: row, section: 0)
            }
        }
        return nil
    }

    /// The marks of Select a row shows: UIKit's control of a row in editing, in view and not see-through.
    private static func marks(in cell: UITableViewCell) -> [UIView] {
        return all(UIView.self, in: cell).filter {
            String(describing: type(of: $0)).contains("EditControl") && !$0.isHidden && $0.alpha > 0.01
        }
    }

    // MARK: - The conversation

    /// A conversation of a profile of the test's own in a window of the size of a phone: some lines, a photo of ours
    /// with a caption folded into it, and a line after it.
    private func open(group: Bool) throws -> UIViewController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("select-folded-rows-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        let chat: OCTChat
        if group {
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 4
            realmManager.add(chat)
        }
        else {
            let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            person.nickname = "Amina"
            person.publicKey = Self.friendKey
            person.capabilities2 = ""
            realmManager.add(person)
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: person))
        }

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = start + 1_000_000
        for line in 1...4 {
            realm.add(try text("Line \(line)", at: start + TimeInterval(line * 60), in: chat))
        }
        let sent = start + 3_600
        realm.add(try photo("photo-1", at: sent, in: chat, directory: directory))
        realm.add(try text("3", at: sent + 1, in: chat))
        realm.add(try text("After it", at: sent + 600, in: chat))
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

    /// A photo of ours, 600 by 900 pixels, in `directory`.
    private func photo(_ name: String, at date: TimeInterval, in chat: OCTChat,
                       directory: URL) throws -> OCTMessageAbstract {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let data = UIGraphicsImageRenderer(size: CGSize(width: 600, height: 900), format: format).pngData { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 600, height: 900))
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
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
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
