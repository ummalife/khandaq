// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

private let bilalKey = String(repeating: "B1C2", count: 16)

/// KHANDAQ (14.12.2026, found by hand in task 31): a long press in the private chat with a member of a group
/// (GroupPeerPrivateController) opened no menu on a message of ours and only the system's Report on the member's. It
/// opens the app's menu of docs/MESSAGE-MENU.md section 2.1, as the group's log does: Reply while we may write privately,
/// Pin or Unpin, the copies, Translate, Forward, Delete, Report on the member's; never Edit, and no Select (no choosing of
/// several there), no reactions.
final class GroupPrivateMenuTests: XCTestCase {
    private var directory: URL?
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var screen: GroupPeerPrivateController?

    override func tearDown() {
        screen?.reactionPopup.dismiss(animated: false)
        window?.isHidden = true
        window = nil
        screen = nil
        kept = []
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - The long press

    func testALongPressOnOurMessageOpensTheMenuOfTheApp() throws {
        let (screen, _) = try thread(with: "Wa alaikum salam", ours: true)
        try press(in: screen)
        XCTAssertTrue(screen.reactionPopup.isVisible, "a long press on our private message opened no menu")
    }

    func testALongPressOnTheMembersMessageOpensTheMenuOfTheApp() throws {
        let (screen, _) = try thread(with: "Salam, see https://khandaq.org", ours: false)
        try press(in: screen)
        XCTAssertTrue(screen.reactionPopup.isVisible, "a long press on the member's private message opened no menu")
    }

    // MARK: - The items

    func testTheMembersMessageHasTheItemsOfAPrivateMessageWithReport() throws {
        let (screen, message) = try thread(with: "Salam, see https://khandaq.org", ours: false)
        XCTAssertEqual(try titles(of: message, in: screen),
                       titles([.reply, .pin, .copyText, .copyLink] + translate
                              + [.forward, .saveToSaved, .delete, .report]))
    }

    func testOurMessageHasNoEditAndNoReport() throws {
        let (screen, message) = try thread(with: "Wa alaikum salam", ours: true)
        XCTAssertEqual(try titles(of: message, in: screen), titles([.reply, .pin, .copyText] + translate
                                                                          + [.forward, .saveToSaved, .delete]))
    }

    func testNoReplyWhereWeMayNotWritePrivately() throws {
        let (_, message) = try thread(with: "Only to you", ours: false)
        let facts = GroupPeerPrivateController.menuFacts(of: message, inChat: message.chatUniqueIdentifier, mayWrite: false,
                                                         pressedLink: nil)
        XCTAssertFalse(ChatMessageMenu.items(for: facts).contains(.reply))
    }

    func testAPinnedMessageOffersUnpin() throws {
        let (_, message) = try thread(with: "Pin me", ours: false)
        let chatId: String = message.chatUniqueIdentifier
        let messageId: String = message.uniqueIdentifier
        var pins = ChatPins()
        pins.change(inChat: chatId) { $0.pin(messageId) }
        defer {
            pins.change(inChat: chatId) { $0.unpin(messageId) }
        }
        let facts = GroupPeerPrivateController.menuFacts(of: message, inChat: chatId, mayWrite: true, pressedLink: nil)
        let items = ChatMessageMenu.items(for: facts)
        XCTAssertTrue(items.contains(.unpin))
        XCTAssertFalse(items.contains(.pin))
    }

    /// KHANDAQ (14.12.2026): the line over the thread names the member whole ("only you and AD31 see them" said
    /// the first word of "AD31 Alpha").
    func testTheLineOverTheThreadNamesTheMemberWhole() throws {
        let (screen, _) = try thread(with: "Salam", ours: false, member: "Bilal Safin")
        let intro = try XCTUnwrap(firstView(UIView.self, in: screen.view) { $0.accessibilityIdentifier == "air.group.private.intro" },
                                  "the thread has no line over it")
        let words = try XCTUnwrap(firstView(UILabel.self, in: intro) { $0.text?.contains("Book club") == true }?.text,
                                  "the line over the thread says nothing")
        XCTAssertTrue(words.contains(NameDisplay.isolate("Bilal Safin")), words)
    }

    func testSelectStaysWhereAScreenChoosesSeveral() {
        XCTAssertEqual(ChatMessageMenu.items(for: ChatMessageMenuFacts()).last, .select)
    }

    /// KHANDAQ (inbox #178, design/DESIGN.md "The floating day"): the thread floats the day of its topmost message over
    /// its top while the person moves it, as the group's log does: in the words of its day mark, right over the thread,
    /// 6 under its top edge; opening it gives the plate its day and leaves it away.
    func testTheDayOfTheTopmostMessageFloatsRightOverTheThread() throws {
        let (screen, message) = try thread(with: "Salam", ours: false)
        let table = try table(of: screen)
        let plate = screen.floatingDay.plate
        screen.scrollViewDidScroll(table)
        XCTAssertEqual(plate.label.text, AirDayMark.text(for: message.date(), locale: AppLanguage.locale),
                       "the plate does not say the day of the message as its mark does")
        XCTAssertEqual(plate.alpha, 0, "the day came with a move the person did not make")

        screen.view.layoutIfNeeded()
        let views = screen.view.subviews
        XCTAssertEqual(views.firstIndex(of: plate), views.firstIndex(of: table).map { $0 + 1 },
                       "the plate does not stand right over the thread, under all else over it")
        XCTAssertEqual(plate.frame.minY, table.frame.minY + 6, accuracy: 0.5, "the plate is not 6 under the top of the thread")
        XCTAssertEqual(plate.frame.midX, table.frame.midX, accuracy: 0.5, "the plate is not in the middle of the thread")
    }

    // MARK: - Helpers

    private var translate: [ChatMessageMenuItem] {
        return ChatMessageTranslation.isAvailable ? [.translate] : []
    }

    private func titles(_ items: [ChatMessageMenuItem]) -> [String] {
        return items.map { $0.title }
    }

    private func titles(of message: OCTMessageAbstract, in screen: GroupPeerPrivateController) throws -> [String] {
        let cell = try XCTUnwrap(table(of: screen).cellForRow(at: IndexPath(row: 0, section: 0)), "the row is not drawn")
        return screen.menuActions(for: message, cell: cell, pressedLink: nil).map { $0.title }
    }

    /// The private chat with Bilal in «Book club», in a window, with one text in it.
    private func thread(with words: String, ours: Bool,
                        member: String = "Bilal") throws -> (GroupPeerPrivateController, OCTMessageAbstract) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-private-menu-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        // Of the app's classes: this bundle has copies of its own, which Realm does not mix with them.
        let realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 12,
                                                                   chatIdHex: String(repeating: "AD31", count: 16),
                                                                   groupName: "Book club", privacyState: .public))
        let realm = try XCTUnwrap(realmManager.realm)
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chat.uniqueIdentifier ?? ""):4"
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 4
        peer.peerName = member
        peer.peerPublicKeyHex = bilalKey.lowercased()
        realm.beginWriteTransaction()
        realm.add(peer)
        try realm.commitWriteTransaction()
        let message = try XCTUnwrap(realmManager.addGroupPrivateMessage(withText: words, type: .normal, chat: chat,
                                                                        peerId: ours ? 0 : 4, peerName: ours ? "" : member,
                                                                        counterpartyId: 4, counterpartyPubkey: bilalKey,
                                                                        messageId: 0, isOutgoing: ours))
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept += [realmManager, groups, objects]
        let screen = GroupPeerPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, peer: peer,
                                                submanagerGroups: groups, submanagerObjects: objects)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = screen
        window.isHidden = false
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        self.window = window
        self.screen = screen
        XCTAssertEqual(try table(of: screen).numberOfRows(inSection: 0), 1, "the thread does not show its message")
        return (screen, message)
    }

    private func table(of screen: GroupPeerPrivateController) throws -> UITableView {
        return try XCTUnwrap(firstView(UITableView.self, in: screen.view), "the thread has no table")
    }

    /// The long press the thread listens for on its table, begun at the middle of its row: what the thread does then.
    private func press(in screen: GroupPeerPrivateController) throws {
        let table = try table(of: screen)
        // The table has long presses of its own (UIKit's); the thread's is the one of 0.4 s, which beats the selection of
        // the words.
        let presses = table.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer } ?? []
        XCTAssertTrue(presses.contains { abs($0.minimumPressDuration - 0.4) < 0.001 }, "the thread does not listen for a long press")
        let frame = table.rectForRow(at: IndexPath(row: 0, section: 0))
        screen.longPressOnThread(RowPress(at: CGPoint(x: frame.midX, y: frame.midY), in: table))
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView, where isIt: (T) -> Bool = { _ in true }) -> T? {
        for subview in view.subviews {
            if let match = subview as? T, isIt(match) {
                return match
            }
            if let match = firstView(type, in: subview, where: isIt) {
                return match
            }
        }
        return nil
    }
}

/// A long press that has begun at `spot` of a table.
private final class RowPress: UILongPressGestureRecognizer {
    private let spot: CGPoint
    private weak var table: UITableView?

    init(at spot: CGPoint, in table: UITableView) {
        self.spot = spot
        self.table = table
        super.init(target: nil, action: nil)
    }

    override var state: UIGestureRecognizer.State {
        get { return .began }
        set {}
    }

    override func location(in view: UIView?) -> CGPoint {
        guard let table = table, let view = view else {
            return spot
        }
        return table.convert(spot, to: view)
    }
}
