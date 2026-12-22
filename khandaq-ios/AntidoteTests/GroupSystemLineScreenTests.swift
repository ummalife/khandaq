// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (owner, 30.11.2026, system rows): on the group's screen a member a system line names opens as the name over
 their entries does, through the same way (ChatGroupController.openMember): the same sheet with the same actions. By the
 key the row kept and nothing else: a member of the same name with another key is not opened, an older row and your own
 name are no buttons. Lines in a row stand close, and as far from an entry as two entries do.
 */
final class GroupSystemLineScreenTests: XCTestCase {
    private let lastRead = Date().timeIntervalSince1970
    private let amina = String(repeating: "A1", count: 32)
    private let ghost = String(repeating: "C3", count: 32)
    private let you = String(repeating: "5E", count: 32)
    private let relayedWords = "Meet after the maghrib"

    private var directories: [URL] = []
    private var window: UIWindow?
    private var screen: ChatGroupController?
    private var kept: [AnyObject] = []
    private var showedSystemLines = false

    override func setUp() {
        super.setUp()
        showedSystemLines = UserDefaultsManager().groupShowSystemMessages
        UserDefaultsManager().groupShowSystemMessages = true
    }

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UserDefaultsManager().groupShowSystemMessages = showedSystemLines
        super.tearDown()
    }

    /// The name of a member in a system line opens the sheet the name over the member's entry opens: the same member,
    /// the same status and the same actions.
    func testANameInASystemLineOpensTheSheetTheNameOverTheEntryOpens() throws {
        let screen = try openGroup()

        let author = try XCTUnwrap(views(of: AirAuthorLabel.self, in: screen.view).first { $0.opensMember }, "no name over Amina's entry")
        XCTAssertTrue(author.accessibilityActivate())
        let fromEntry = try XCTUnwrap(presentedSheet(of: screen), "the name over the entry opened nothing")
        try dismissSheet(of: screen)

        let line = try systemLine(namedKey: amina, in: screen)
        let button = try XCTUnwrap(line.accessibilityElements?.compactMap { $0 as? UIAccessibilityElement }.dropFirst().first)
        XCTAssertEqual(button.accessibilityLabel,
                       String(localized: "air_system_line_open_member_format", NameDisplay.isolate("Amina")))
        XCTAssertTrue(button.accessibilityActivate())
        let fromLine = try XCTUnwrap(presentedSheet(of: screen), "the name in the system line opened nothing")

        XCTAssertEqual(fromLine.title, "Amina")
        XCTAssertEqual(fromLine.title, fromEntry.title)
        XCTAssertEqual(fromLine.message, fromEntry.message)
        XCTAssertEqual(fromLine.actions.map { $0.title }, fromEntry.actions.map { $0.title })
        XCTAssertEqual(fromLine.preferredStyle, fromEntry.preferredStyle)
    }

    /// A line that names "Amina" under a key the group has no member of opens nobody, not the Amina it has: the toast
    /// says she is not in the group now, as the name over an entry of a member who went says it.
    func testANamesakeUnderAnotherKeyOpensNobody() throws {
        let screen = try openGroup()

        let line = try systemLine(namedKey: ghost, in: screen)
        let button = try XCTUnwrap(line.accessibilityElements?.compactMap { $0 as? UIAccessibilityElement }.dropFirst().first)
        XCTAssertTrue(button.accessibilityActivate())
        settle(for: 0.4)
        XCTAssertNil(screen.presentedViewController, "a line opened the member of the same name under another key")
        XCTAssertTrue(toastTexts(in: screen.view).contains(String(localized: "air_group_author_not_here_format", NameDisplay.isolate("Amina"))))
    }

    /// An older row, which kept no key, and a line that names you are no buttons, and opening their names opens nothing.
    func testAnOlderRowAndYourNameOpenNothing() throws {
        let screen = try openGroup()
        let cells = systemLines(in: screen)
        XCTAssertEqual(cells.count, 4)

        let older = try XCTUnwrap(cells.first { $0.lineView.line.names.isEmpty })
        XCTAssertEqual(older.lineView.line.text, "Bilal joined the group")
        XCTAssertTrue(older.isAccessibilityElement)
        XCTAssertNil(older.accessibilityElements)
        XCTAssertFalse(older.open(nameAt: 0))

        let yours = try systemLine(namedKey: you, in: screen)
        XCTAssertEqual(yours.lineView.styles, [.you])
        XCTAssertTrue(yours.openingNames.isEmpty)
        XCTAssertNil(yours.accessibilityElements)
        XCTAssertFalse(yours.open(nameAt: 0))
        settle(for: 0.3)
        XCTAssertNil(screen.presentedViewController)
    }

    /// The lines in a row stand 2 points apart; the first is as far from the bubble above it, and the last from the end of
    /// the log, as half the gap between two runs.
    func testLinesInARowStandCloseAndAsFarFromAnEntryAsAnEntry() throws {
        let screen = try openGroup()
        // Top to bottom on the screen: Amina's entry, then the four lines.
        let lines = systemLines(in: screen).sorted { $0.convert($0.bounds, to: nil).minY < $1.convert($1.bounds, to: nil).minY }
        XCTAssertEqual(lines.count, 4)
        let entry = AirSystemLineMetrics.entryGap
        let line = AirSystemLineMetrics.lineGap
        let rooms = lines.map { cell -> (CGFloat, CGFloat) in
            (cell.lineView.frame.minY, cell.contentView.bounds.height - cell.lineView.frame.maxY)
        }
        XCTAssertEqual(rooms.map { $0.0 }, [entry, line, line, line], "the room above each line")
        XCTAssertEqual(rooms.map { $0.1 }, [line, line, line, entry], "the room below each line")
        for (cell, room) in zip(lines, rooms) {
            let plate = cell.lineView.plateSize(widest: AirServicePlate.widest(logWidth: cell.contentView.bounds.width))
            XCTAssertEqual(cell.contentView.bounds.height, room.0 + plate.height + room.1, accuracy: 1)
            XCTAssertEqual(cell.lineView.bounds.size, plate)
        }
    }

    /// KHANDAQ (inbox #88, after the system lines): an entry the history brought that nobody confirmed (KQ-03), which
    /// claims Amina's key, still opens nobody: the words over it are no button, and its tile says the author is not
    /// confirmed and opens no sheet. The line that names Amina opens her by the key toxcore gave when she joined (a system
    /// line is written by each client for itself and never comes through the history), not by anything of the entry.
    func testAnEntryNobodyConfirmedOpensNobodyAndTheLineOfItsKeyOpensOnlyTheMember() throws {
        let screen = try openGroup(withUnconfirmedEntry: true)
        let unconfirmed = String(localized: "air_group_author_unconfirmed")

        let words = try XCTUnwrap(views(of: AirAuthorLabel.self, in: screen.view).first { $0.text == unconfirmed },
                                  "the relayed entry is not shown as of an author nobody confirmed")
        XCTAssertFalse(words.opensMember, "the words over an unconfirmed entry open a member")
        XCTAssertFalse(words.accessibilityActivate())
        var cell: UIView? = words
        while let view = cell, !(view is AirEntryTextCell) {
            cell = view.superview
        }
        let tile = try XCTUnwrap((cell as? AirEntryTextCell)?.authorTile, "no cell under the unconfirmed author")
        XCTAssertEqual(tile.style, .unconfirmed)
        tile.perform(Selector(("tapped")))
        settle(for: 0.4)
        XCTAssertNil(screen.presentedViewController, "the tile of an unconfirmed entry opened a member")
        XCTAssertTrue(toastTexts(in: screen.view).contains(String(localized: "group_msg_sender_unverified")),
                      "the tile of an unconfirmed entry did not say so")

        let line = try systemLine(namedKey: amina, in: screen)
        let button = try XCTUnwrap(line.accessibilityElements?.compactMap { $0 as? UIAccessibilityElement }.dropFirst().first)
        XCTAssertTrue(button.accessibilityActivate())
        let sheet = try XCTUnwrap(presentedSheet(of: screen), "the line naming Amina opened nothing")
        XCTAssertEqual(sheet.title, "Amina")
    }

    /// KHANDAQ (22.12.2026, found on the screen of a new group): the newest lines, of our own timer, take two lines each on
    /// a phone 440 points wide. Opened as the app opens a group, pushed over the screen before it, each row is as tall as
    /// its plate with the room of its neighbours, and the newest plate stands whole in the log over the field. The newest
    /// had the height of one line, and the field cut its plate.
    func testTheNewestLinesInTwoLinesStandWholeOverTheField() throws {
        let screen = try openGroup(withOwnTimerLines: true, pushedOnAPhone: CGSize(width: 440, height: 956))
        let table = try XCTUnwrap(screen.tableView)
        let lines = systemLines(in: screen)
        // The six lines over Amina's entry, all on the screen.
        XCTAssertEqual(lines.count, 6)
        let lineRows = Set(lines.compactMap { table.indexPath(for: $0)?.row })
        let newest = try XCTUnwrap(lines.first { table.indexPath(for: $0)?.row == 0 }, "the newest row is no line")
        let oneLine = AirSystemLineView()
        oneLine.show(AirSystemLine.plain("Off"), styles: [])
        XCTAssertGreaterThan(newest.lineView.frame.height, oneLine.plateSize(widest: AirServicePlate.widest(logWidth: 440)).height,
                             "the newest line takes one line: nothing of two lines is checked")

        for cell in lines {
            let row = try XCTUnwrap(table.indexPath(for: cell)?.row)
            // The log is flipped: the row above on the screen is the next one in the list.
            let room = AirSystemLineMetrics.insets(systemAbove: lineRows.contains(row + 1), systemBelow: lineRows.contains(row - 1))
            let content = cell.contentView.bounds
            let plate = cell.lineView.plateSize(widest: AirServicePlate.widest(logWidth: content.width))
            let said = "row \(row), \(cell.lineView.line.text.prefix(24))"
            XCTAssertEqual(content.height, room.top + plate.height + room.bottom, accuracy: 1, said)
            XCTAssertEqual(cell.lineView.frame.minY, room.top, accuracy: 0.5, said)
            XCTAssertGreaterThanOrEqual(content.height - cell.lineView.frame.maxY, room.bottom - 0.5, "\(said): the row cuts its plate")
        }

        let log = table.convert(table.bounds, to: nil)
        let plate = newest.lineView.convert(newest.lineView.bounds, to: nil)
        let field = screen.chatInputView.convert(screen.chatInputView.bounds, to: nil)
        XCTAssertGreaterThanOrEqual(plate.minY, log.minY - 0.5, "the newest plate goes past the top of the log")
        XCTAssertLessThanOrEqual(plate.maxY, log.maxY + 0.5, "the newest plate goes past the bottom of the log")
        XCTAssertLessThanOrEqual(plate.maxY, field.minY + 0.5, "the field covers the newest plate")
    }

    // MARK: - The group

    /// A group with Amina and you, an entry of Amina's, and four lines: Amina joined (by her key), Bilal joined (an older
    /// row, no key), Amina joined (another key, which the group has no member of), you renamed yourself. With
    /// `withUnconfirmedEntry`, last, an entry the history brought under Amina's key that nobody confirmed. With
    /// `withOwnTimerLines`, newest, the lines of our own timer: the default the group began with, then 1 day. On a phone
    /// `pushedOnAPhone` big, the screen is pushed over another one, as the list opens a group; else it is the first screen
    /// of a window 390 points wide.
    private func openGroup(withUnconfirmedEntry: Bool = false, withOwnTimerLines: Bool = false,
                           pushedOnAPhone phone: CGSize? = nil) throws -> ChatGroupController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("system-lines-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        chat.lastReadDateInterval = lastRead
        realmManager.add(chat)

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.add(try peer(7, "Amina", amina, in: chat))
        realm.add(try peer(Int32(bitPattern: OCTSubmanagerGroupsMock.selfPeerId), "AZ iOS", you, in: chat))
        let text = try store("Salam, everyone", at: lastRead - 50, in: chat, realm, peer: 7)
        text.messageText?.groupSenderPubkey = amina
        text.messageText?.groupPeerName = "Amina"
        try store("Amina joined the group", at: lastRead - 40, in: chat, realm, notice: true,
                  payload: payload("group_system_peer_joined", "Amina", amina))
        try store("Bilal joined the group", at: lastRead - 30, in: chat, realm, notice: true)
        try store("Amina joined the group", at: lastRead - 20, in: chat, realm, notice: true,
                  payload: payload("group_system_peer_joined", "Amina", ghost))
        try store("AZ iOS changed their name", at: lastRead - 10, in: chat, realm, notice: true,
                  payload: payload("group_system_peer_renamed", "AZ iOS", you))
        if withUnconfirmedEntry {
            let relayed = try store(relayedWords, at: lastRead - 5, in: chat, realm)
            relayed.groupHistorySync = true
            relayed.messageText?.groupSenderPubkey = amina
            relayed.messageText?.groupPeerName = "Amina"
        }
        if withOwnTimerLines {
            try store("Your default timer applies here: your messages in this group are deleted 1 week after they are sent.",
                      at: lastRead - 4, in: chat, realm, notice: true,
                      payload: timerPayload(kOCTAutoDeleteLineOwnDefault, kOCTAutoDeleteWeek))
            try store("Your messages in this group are deleted 1 day after they are sent.",
                      at: lastRead - 3, in: chat, realm, notice: true,
                      payload: timerPayload(kOCTAutoDeleteLineOwnSet, kOCTAutoDeleteDay))
        }
        try realm.commitWriteTransaction()

        let groups = withUnconfirmedEntry ? UnconfirmingGroups(unconfirmed: relayedWords) : OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfPublicKey = you
        groups.onlinePeers[chat.groupNumber] = [7]
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = SystemLineScreenDelegate()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        if let phone = phone {
            window.frame = CGRect(origin: .zero, size: phone)
            let navigation = UINavigationController(rootViewController: UIViewController())
            window.rootViewController = navigation
            window.isHidden = false
            window.layoutIfNeeded()
            navigation.pushViewController(screen, animated: false)
        }
        else {
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            window.rootViewController = UINavigationController(rootViewController: screen)
            window.isHidden = false
        }
        window.layoutIfNeeded()
        self.window = window
        self.screen = screen
        settle(for: 0.6)
        screen.refreshGroupAir(animated: false)
        screen.tableView?.layoutIfNeeded()
        return screen
    }

    private func peer(_ peerId: Int32, _ name: String, _ key: String, in chat: OCTChat) throws -> OCTGroupPeer {
        let peer = try appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        return peer
    }

    @discardableResult
    private func store(_ text: String, at date: TimeInterval, in chat: OCTChat, _ realm: RLMRealm,
                       peer: Int32 = 0, notice: Bool = false, payload: String? = nil) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.isDelivered = true
        messageText.groupSystemPayload = payload
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peer
        message.groupSystemMessage = notice
        message.messageText = messageText
        realm.add(message)
        return message
    }

    private func payload(_ format: String, _ name: String, _ key: String) -> String {
        let data = try! JSONSerialization.data(withJSONObject: ["v": 1, "format": format, "names": [["name": name, "key": key]]],
                                               options: [.sortedKeys])
        return String(data: data, encoding: .utf8)!
    }

    /// What objcTox keeps with a line of a timer (OCTAutoDeleteBook): which line, and its period.
    private func timerPayload(_ line: String, _ period: Int64) -> String {
        let data = try! JSONSerialization.data(withJSONObject: [kOCTAutoDeleteLinePayloadKey: line, kOCTAutoDeleteLinePeriodKey: period],
                                               options: [.sortedKeys])
        return String(data: data, encoding: .utf8)!
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    // MARK: - The screen

    private func systemLines(in screen: ChatGroupController) -> [AirSystemLineCell] {
        return (screen.tableView?.visibleCells ?? []).compactMap { $0 as? AirSystemLineCell }
    }

    private func systemLine(namedKey key: String, in screen: ChatGroupController) throws -> AirSystemLineCell {
        return try XCTUnwrap(systemLines(in: screen).first { $0.lineView.line.names.first?.key == key }, "no line naming \(key.prefix(4))")
    }

    private func presentedSheet(of screen: ChatGroupController) -> UIAlertController? {
        settle(for: 0.5)
        return screen.presentedViewController as? UIAlertController
    }

    private func dismissSheet(of screen: ChatGroupController) throws {
        let dismissed = expectation(description: "the sheet went")
        screen.dismiss(animated: false) {
            dismissed.fulfill()
        }
        wait(for: [dismissed], timeout: 10)
        settle(for: 0.2)
    }

    private func views<T: UIView>(of type: T.Type, in root: UIView) -> [T] {
        var found: [T] = []
        var queue = [root]
        while !queue.isEmpty {
            let view = queue.removeFirst()
            if let match = view as? T {
                found.append(match)
            }
            queue += view.subviews
        }
        return found
    }

    private func toastTexts(in root: UIView) -> [String] {
        return views(of: AirToast.self, in: root).flatMap { toast in
            views(of: UILabel.self, in: toast).compactMap { $0.text }
        }
    }

    /// Lets the main loop run for `seconds`: the screen appears and hears from its list.
    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// The groups of a world where the entry of `unconfirmed` words is one nobody confirmed (KQ-03), and every other is.
private final class UnconfirmingGroups: OCTSubmanagerGroupsMock {
    private let unconfirmed: String

    init(unconfirmed: String) {
        self.unconfirmed = unconfirmed
        super.init()
    }

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return message?.messageText?.text != unconfirmed
    }
}

private final class SystemLineScreenDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
