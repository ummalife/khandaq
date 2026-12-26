// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026): the chats pinned at the top of the list, as in Telegram (owner: "Saved Messages can be
 pinned at the very top too, rather than at the end"). Saved Messages is pinned unless the person unpinned it; any
 other chat the person pins stands under it, the one pinned last first, up to five; Khandaq Community, pinned by the
 app, stands last of them and has neither Pin nor Unpin. The pins stay on the device over a restart, and a deleted chat
 drops out of them. AirListModelTests checks the sections the pins make; these check the store, the phone's list, its
 rows and the iPad's list.
 */
final class ChatPinsStoreTests: XCTestCase {
    private static let storedKeys = ["user-info/pinned-chat-keys", "user-info/saved-unpinned"]
    private var stored: [String: Any] = [:]
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        for key in ChatPinsStoreTests.storedKeys {
            stored[key] = UserDefaults.standard.object(forKey: key)
            UserDefaults.standard.removeObject(forKey: key)
        }
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        kept = []
        for key in ChatPinsStoreTests.storedKeys {
            UserDefaults.standard.set(stored[key], forKey: key)
        }
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The store

    func testAChatPinnedLastStandsFirstAndAnUnpinnedOneLeaves() throws {
        let first = try chat("first")
        let second = try chat("second", group: true)
        let live = keys(first, second)

        XCTAssertEqual(ChatPinsStore.toggle(chat: first, liveChatKeys: live), .pinned)
        XCTAssertEqual(ChatPinsStore.toggle(chat: second, liveChatKeys: live), .pinned)
        XCTAssertEqual(ChatPinsStore.current.order(of: second), 1, "the chat pinned last is not first under Saved Messages")
        XCTAssertEqual(ChatPinsStore.current.order(of: first), 2)
        XCTAssertTrue(ChatPinsStore.isPinned(chat: first))

        XCTAssertEqual(ChatPinsStore.toggle(chat: second, liveChatKeys: live), .unpinned)
        XCTAssertNil(ChatPinsStore.current.order(of: second))
        XCTAssertEqual(ChatPinsStore.current.order(of: first), 1)
    }

    func testSavedMessagesIsPinnedUntilUnpinnedAndCanBePinnedAgain() throws {
        let saved = try chat("saved")
        saved.isSavedMessages = true

        XCTAssertEqual(ChatPinsStore.current.order(of: saved), 0, "Saved Messages is not pinned at first")
        XCTAssertEqual(ChatPinsStore.toggle(chat: saved, liveChatKeys: []), .unpinned)
        XCTAssertNil(ChatPinsStore.current.order(of: saved))
        XCTAssertEqual(ChatPinsStore.toggle(chat: saved, liveChatKeys: []), .pinned)
        XCTAssertEqual(ChatPinsStore.current.order(of: saved), 0)
    }

    /// Five chats are pinned and the sixth is refused; Saved Messages and Khandaq Community are not counted, nor a
    /// chat of another profile, whose pin stays stored.
    func testFiveChatsArePinnedAndTheSixthIsRefused() throws {
        let chats = try (0..<6).map { try chat("chat-\($0)", group: $0 % 2 == 1) }
        let saved = try chat("saved")
        saved.isSavedMessages = true
        let community = try chat("community", group: true)
        community.groupChatIdHex = KhandaqCommunity.chatIdHex
        let live = keys(chats + [saved, community])

        for chat in chats.prefix(5) {
            XCTAssertEqual(ChatPinsStore.toggle(chat: chat, liveChatKeys: live), .pinned)
        }
        XCTAssertEqual(ChatPinsStore.limit, 5)
        XCTAssertEqual(ChatPinsStore.toggle(chat: chats[5], liveChatKeys: live), .limitReached)
        // The toast says the number: the key formatted with it, not with nothing.
        XCTAssertTrue(ChatPinsStore.limitText.contains("5"), ChatPinsStore.limitText)
        XCTAssertFalse(ChatPinsStore.limitText.contains("%"), ChatPinsStore.limitText)
        XCTAssertNil(ChatPinsStore.current.order(of: chats[5]))
        XCTAssertEqual(ChatPinsStore.current.order(of: saved), 0)

        XCTAssertFalse(ChatPinsStore.canToggle(chat: community), "Khandaq Community offers Pin")
        XCTAssertTrue(ChatPinsStore.canToggle(chat: saved))
        XCTAssertNil(ChatPinsStore.current.order(of: community), "Khandaq Community has a place among the person's pins")

        // One of the five is a chat this profile does not have (another profile's): it does not count.
        XCTAssertEqual(ChatPinsStore.toggle(chat: chats[5], liveChatKeys: live.subtracting(keys(chats[0]))), .pinned)
        XCTAssertEqual(ChatPinsStore.current.order(of: chats[0]), 6, "the other profile's pin was dropped")

        // Unpinning makes room again.
        XCTAssertEqual(ChatPinsStore.toggle(chat: chats[0], liveChatKeys: live), .unpinned)
        XCTAssertEqual(ChatPinsStore.toggle(chat: chats[1], liveChatKeys: live), .unpinned)
        XCTAssertEqual(ChatPinsStore.toggle(chat: chats[1], liveChatKeys: live), .pinned)
    }

    /// The pins are what the device keeps, read again as the next start of the app reads them.
    func testThePinsSurviveARestart() throws {
        let group = try chat("group", group: true)
        let person = try chat("person")
        let saved = try chat("saved")
        saved.isSavedMessages = true
        ChatPinsStore.toggle(chat: person, liveChatKeys: keys(group, person))
        ChatPinsStore.toggle(chat: group, liveChatKeys: keys(group, person))
        ChatPinsStore.toggle(chat: saved, liveChatKeys: [])

        XCTAssertEqual(UserDefaults.standard.stringArray(forKey: "user-info/pinned-chat-keys"), ["group:group", "chat:person"])
        XCTAssertEqual(UserDefaults.standard.object(forKey: "user-info/saved-unpinned") as? Bool, true)

        // What an earlier run of the app left.
        UserDefaults.standard.set(["chat:person", "group:group"], forKey: "user-info/pinned-chat-keys")
        UserDefaults.standard.set(false, forKey: "user-info/saved-unpinned")
        let pins = ChatPinsStore.current
        XCTAssertEqual(pins.order(of: person), 1)
        XCTAssertEqual(pins.order(of: group), 2)
        XCTAssertEqual(pins.order(of: saved), 0)
    }

    func testADeletedChatDropsOutOfThePins() throws {
        let group = try chat("group", group: true)
        let person = try chat("person")
        let other = try chat("other")
        ChatPinsStore.toggle(chat: group, liveChatKeys: keys(group, person, other))
        ChatPinsStore.toggle(chat: person, liveChatKeys: keys(group, person, other))
        ChatPinsStore.toggle(chat: other, liveChatKeys: keys(group, person, other))

        ChatPinsStore.forgetChats(withIdentifiers: ["group", "person"])

        XCTAssertEqual(UserDefaultsManager().pinnedChatKeys, ["chat:other"])
    }

    // MARK: - The phone's list

    /// The list reads the pins into its rows: Saved Messages first, then the pinned group, then Khandaq Community. A
    /// pinned chat deleted from the profile drops out of the pins at the next update of the list.
    func testTheListPinsItsRowsAndForgetsADeletedChat() throws {
        let (realmManager, list, table, group) = try listWithChats()
        let key = ChatFavoritesStore.favoriteKey(for: group)
        try swipe("Pin", on: "book", in: list, table: table)
        showAgain(list) { rowIds(of: list, in: .pinned) == ["saved", "book", "community"] }

        XCTAssertEqual(rowIds(of: list, in: .pinned), ["saved", "book", "community"])
        XCTAssertEqual(rowIds(of: list, in: .saved), [])
        XCTAssertEqual(UserDefaultsManager().pinnedChatKeys, [key])

        realmManager.removeAllMessages(in: group, removeChat: true)
        showAgain(list) { rowIds(of: list, in: .pinned) == ["saved", "community"] }

        XCTAssertFalse(UserDefaultsManager().pinnedChatKeys.contains(key), "the deleted chat is still pinned")
        XCTAssertEqual(rowIds(of: list, in: .pinned), ["saved", "community"])
    }

    /// Pin and Unpin stand among the swipe actions of a row, next to Favorites; Khandaq Community has neither.
    func testTheSwipeOfARowPinsAndUnpinsButNotKhandaqCommunity() throws {
        let (_, list, table, _) = try listWithChats()

        XCTAssertEqual(swipeTitles(of: "book", in: list, table: table).last, "Pin")
        XCTAssertEqual(swipeTitles(of: "saved", in: list, table: table).last, "Unpin")
        XCTAssertFalse(swipeTitles(of: "community", in: list, table: table).contains("Pin"))
        XCTAssertFalse(swipeTitles(of: "community", in: list, table: table).contains("Unpin"))

        try swipe("Pin", on: "book", in: list, table: table)
        showAgain(list) { rowIds(of: list, in: .pinned) == ["saved", "book", "community"] }
        XCTAssertEqual(swipeTitles(of: "book", in: list, table: table).last, "Unpin")
        XCTAssertEqual(rowIds(of: list, in: .pinned), ["saved", "book", "community"])

        try swipe("Unpin", on: "book", in: list, table: table)
        showAgain(list) { rowIds(of: list, in: .pinned) == ["saved", "community"] }
        XCTAssertEqual(swipeTitles(of: "book", in: list, table: table).last, "Pin")
        XCTAssertEqual(rowIds(of: list, in: .pinned), ["saved", "community"])
    }

    // MARK: - The row

    /// A pinned row shows its pin among the flags, in the secondary colour, and says it; Khandaq Community keeps its
    /// row as before.
    func testAPinnedRowShowsItsPin() {
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        func pins() -> Int {
            return imageViews(in: cell.contentView).filter { !$0.isHidden && $0.tintColor === KQColor.ink2 }.count
        }

        cell.configure(with: entry("plain"), photo: nil)
        let unpinned = pins()
        XCTAssertFalse(cell.accessibilityLabel?.contains("Pinned") == true, cell.accessibilityLabel ?? "")

        var pinned = entry("pinned")
        pinned.pinOrder = 1
        cell.configure(with: pinned, photo: nil)
        XCTAssertEqual(pins(), unpinned + 1, "the pinned row shows no pin")
        XCTAssertTrue(cell.accessibilityLabel?.contains("Pinned") == true, cell.accessibilityLabel ?? "")

        var community = entry("community", kind: .group)
        community.isPinned = true
        cell.configure(with: community, photo: nil)
        XCTAssertEqual(pins(), unpinned)
    }

    // MARK: - The iPad's list

    /// The iPad's list keeps the order of the phone's: Saved Messages, the chats the person pinned (the one pinned
    /// last first), Khandaq Community, the rest; unpinned, Saved Messages stands last.
    func testTheIPadListKeepsThePinnedOrder() throws {
        let direct = try chat("direct")
        let saved = try chat("saved")
        saved.isSavedMessages = true
        let community = try chat("community", group: true)
        community.groupChatIdHex = KhandaqCommunity.chatIdHex
        let book = try chat("book", group: true)
        let quiet = try chat("quiet")
        // Newest activity first, as the list sorts them.
        let chats = [direct, book, community, saved, quiet]
        let everything: (OCTChat) -> Bool = { _ in true }

        let pins = ChatPinsStore.Pins(keys: ["chat:quiet", "group:book"], savedUnpinned: false)
        XCTAssertEqual(iPadRows(chats, everything, pins), ["saved", "quiet", "book", "community", "direct"])
        XCTAssertEqual(iPadRows(chats, { $0.isGroup }, pins), ["book", "community"], "the Groups tab")

        let unpinned = ChatPinsStore.Pins(keys: ["group:book"], savedUnpinned: true)
        XCTAssertEqual(iPadRows(chats, everything, unpinned), ["book", "community", "direct", "quiet", "saved"])
    }

    // MARK: - Helpers

    private func chat(_ id: String, group: Bool = false) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = id
        chat.isGroup = group
        return chat
    }

    private func keys(_ chats: OCTChat...) -> Set<String> {
        return keys(chats)
    }

    private func keys(_ chats: [OCTChat]) -> Set<String> {
        return Set(chats.map { ChatFavoritesStore.favoriteKey(for: $0) })
    }

    private func entry(_ id: String, kind: AirEntry.Kind = .direct) -> AirEntry {
        return AirEntry(id: id, kind: kind, title: id, reach: .direct, preview: "", previewStyle: .message, lastDelivery: nil,
                        timeText: "", activity: 1, transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil, tone: 0)
    }

    private func imageViews(in root: UIView) -> [UIImageView] {
        return ((root as? UIImageView).map { [$0] } ?? []) + root.subviews.flatMap { imageViews(in: $0) }
    }

    /// A profile with Saved Messages, a group and Khandaq Community, the phone's list over it, its table and the group.
    private func listWithChats() throws -> (OCTRealmManager, AirListDataSource, UITableView, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-pins-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let saved = try chat("saved")
        saved.isSavedMessages = true
        saved.lastActivityDateInterval = 1
        let book = try chat("book", group: true)
        book.groupName = "Book club"
        book.lastActivityDateInterval = 3
        let community = try chat("community", group: true)
        community.groupChatIdHex = KhandaqCommunity.chatIdHex
        community.groupName = "Khandaq Community"
        community.lastActivityDateInterval = 2
        for chat in [saved, book, community] {
            realmManager.add(chat)
        }
        let realm: RLMRealm = realmManager.realm
        let table = UITableView()
        // The list holds its submanagers weakly: the test keeps them.
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: table,
                                     submanagerChats: chats,
                                     submanagerGroups: groups,
                                     submanagerObjects: objects,
                                     submanagerFriends: friends)
        kept += [realmManager, table, chats, groups, objects, friends, list]
        return (realmManager, list, table, book)
    }

    private func rowIds(of list: AirListDataSource, in kind: AirSectionKind) -> [String] {
        return list.snapshot.sections.first { $0.kind == kind }?.items.map { $0.id.replacingOccurrences(of: "entry:", with: "") } ?? []
    }

    private func indexPath(of id: String, in list: AirListDataSource) -> IndexPath? {
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices where list.snapshot.entry(at: IndexPath(row: row, section: section))?.id == id {
                return IndexPath(row: row, section: section)
            }
        }
        return nil
    }

    private func swipeTitles(of id: String, in list: AirListDataSource, table: UITableView) -> [String] {
        guard let indexPath = indexPath(of: id, in: list) else {
            XCTFail("the list has no row \(id)")
            return []
        }
        let actions = list.tableView(table, trailingSwipeActionsConfigurationForRowAt: indexPath)?.actions
        return (actions ?? []).map { $0.title ?? "" }
    }

    /// Taps the swipe action titled `title` of the row `id`, as a person would.
    private func swipe(_ title: String, on id: String, in list: AirListDataSource, table: UITableView) throws {
        let indexPath = try XCTUnwrap(self.indexPath(of: id, in: list), "the list has no row \(id)")
        let actions = list.tableView(table, trailingSwipeActionsConfigurationForRowAt: indexPath)?.actions ?? []
        let action = try XCTUnwrap(actions.first { $0.title == title }, "the row \(id) offers no \(title)")
        action.handler(action, UIView()) { _ in }
    }

    /// The list as it shows once on screen again: its table is in no window, so it holds its updates until then. Until
    /// `done` holds, 5 s at the most (a change of the profile reaches the list on a later turn of the main loop).
    private func showAgain(_ list: AirListDataSource, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        repeat {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
            list.willAppear()
        } while !done() && Date() < deadline
    }

    /// The ids of the iPad list's rows, top to bottom, for `chats` in their order, a tab that keeps `matches` and `pins`.
    private func iPadRows(_ chats: [OCTChat], _ matches: (OCTChat) -> Bool, _ pins: ChatPinsStore.Pins) -> [String] {
        let count = chats.filter(matches).count
        return (0..<count).compactMap { row in
            ChatListTableManager.chat(atRow: row, count: chats.count, chatAt: { chats[$0] }, matches: matches,
                                      pinOrder: { pins.order(of: $0) })?.uniqueIdentifier
        }
    }
}

/**
 KHANDAQ (CNT-07 and CNT-12, docs/MESSAGE-MENU.md 5.1): choosing several chats from a row's Select. The iPad's list
 chooses as the iPhone's does: Select of a row's menu starts the choice with that row, the bar counts the chats chosen,
 a row that leaves the list leaves the choice, and taking away the last chat chosen, or the last row chosen leaving the
 list, ends the choice, on the iPhone too.
 */
final class ChatChoiceTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var savedLanguage: Any?
    private var savedTab: Any?
    private static let tabKey = "user-info/chat-list-filter-tab"

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedTab = UserDefaults.standard.object(forKey: ChatChoiceTests.tabKey)
        AppLanguage.set("en")
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        kept = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedTab, forKey: ChatChoiceTests.tabKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The iPad

    func testSelectOfARowStartsTheIpadsChoiceThatEndsWithItsLastChat() throws {
        let (_, screen, table, manager) = try iPadWithChats()
        XCTAssertTrue(manager.rowMenuSelects, "the iPad's rows offer no Select")

        manager.rowMenuSelect(entryId: "amina")
        XCTAssertTrue(screen.isEditing, "Select did not start the choice")
        XCTAssertEqual(manager.chosenIds, ["amina"])
        XCTAssertEqual(screen.navigationItem.title, "Selected: 1")
        XCTAssertEqual(screen.navigationItem.rightBarButtonItem?.title, "Delete")
        XCTAssertEqual(screen.navigationItem.leftBarButtonItem?.title, "Cancel")

        let yusuf = try XCTUnwrap(row(of: "yusuf", in: manager))
        table.selectRow(at: yusuf, animated: false, scrollPosition: .none)
        manager.tableView(table, didSelectRowAt: yusuf)
        XCTAssertEqual(manager.chosenIds, ["amina", "yusuf"])
        XCTAssertEqual(screen.navigationItem.title, "Selected: 2")
        XCTAssertEqual(manager.chosenChats.compactMap { $0.uniqueIdentifier }, ["amina", "yusuf"], "in the order of the list")

        table.deselectRow(at: yusuf, animated: false)
        manager.tableView(table, didDeselectRowAt: yusuf)
        XCTAssertTrue(screen.isEditing)
        let amina = try XCTUnwrap(row(of: "amina", in: manager))
        table.deselectRow(at: amina, animated: false)
        manager.tableView(table, didDeselectRowAt: amina)
        XCTAssertFalse(screen.isEditing, "the last chat taken away did not end the choice")
        XCTAssertTrue(manager.chosenIds.isEmpty)
        XCTAssertNil(screen.navigationItem.title)
        XCTAssertEqual(screen.navigationItem.rightBarButtonItem?.title, "Settings", "the bar came not back")
    }

    func testARowThatLeavesTheIpadsListLeavesTheChoiceAndTheLastOneEndsIt() throws {
        let (realmManager, screen, table, manager) = try iPadWithChats()
        manager.rowMenuSelect(entryId: "amina")
        let yusuf = try XCTUnwrap(row(of: "yusuf", in: manager))
        table.selectRow(at: yusuf, animated: false, scrollPosition: .none)
        manager.tableView(table, didSelectRowAt: yusuf)
        XCTAssertEqual(manager.chosenIds, ["amina", "yusuf"])

        // An update of the list keeps the choice on the rows it still shows.
        manager.reloadRows()
        XCTAssertEqual(manager.chosenIds, ["amina", "yusuf"])
        XCTAssertEqual(Set((table.indexPathsForSelectedRows ?? []).compactMap { manager.chat(at: $0)?.uniqueIdentifier }),
                       ["amina", "yusuf"], "a reload let the rows chosen go")

        realmManager.removeAllMessages(in: try chat(named: "yusuf", in: manager), removeChat: true)
        waitUntil { !manager.chosenIds.contains("yusuf") }
        XCTAssertEqual(manager.chosenIds, ["amina"], "a deleted chat stayed chosen")
        XCTAssertTrue(screen.isEditing)

        realmManager.removeAllMessages(in: try chat(named: "amina", in: manager), removeChat: true)
        waitUntil { !screen.isEditing }
        XCTAssertFalse(screen.isEditing, "the last row chosen leaving the list did not end the choice")
    }

    func testDeleteTakesTheChatsChosenOnTheIpad() throws {
        let (_, screen, table, manager) = try iPadWithChats()
        manager.rowMenuSelect(entryId: "amina")
        let yusuf = try XCTUnwrap(row(of: "yusuf", in: manager))
        table.selectRow(at: yusuf, animated: false, scrollPosition: .none)
        manager.tableView(table, didSelectRowAt: yusuf)
        manager.deleteChosenChats()
        waitUntil { row(of: "yusuf", in: manager) == nil && row(of: "amina", in: manager) == nil }
        XCTAssertNil(row(of: "yusuf", in: manager), "a chosen chat is still in the list")
        XCTAssertNil(row(of: "amina", in: manager), "a chosen chat is still in the list")
        XCTAssertNotNil(row(of: "saved", in: manager), "a chat not chosen went too")
        withExtendedLifetime(screen) {}
    }

    /// KHANDAQ (G-32, 26.12.2026): the iPad's list has no tabs any more, so it holds every chat, the group beside the
    /// people, as the iPhone's list under All.
    func testTheIpadsListHoldsEveryChat() throws {
        let (realmManager, screen, _, manager) = try iPadWithChats()
        let chats = try XCTUnwrap(realmManager.objects(with: try GroupTestBed.appClass("OCTChat", as: AnyClass.self),
                                                       predicate: nil))
        let ids = (0..<chats.count).compactMap {
            (chats.object(at: $0) as AnyObject).value(forKey: "uniqueIdentifier") as? String
        }
        XCTAssertEqual(ids.count, 4, "the profile has not its four chats")
        for id in ids {
            XCTAssertNotNil(row(of: id, in: manager), "\(id) is not in the iPad's list")
        }
        withExtendedLifetime(screen) {}
    }

    // MARK: - The iPhone

    func testTakingAwayTheLastChatChosenEndsTheIphonesChoice() throws {
        let (_, list, table, source) = try iPhoneWithChats()
        let book = try XCTUnwrap(indexPath(of: "book", in: source))
        list.airList(source, didRequestSelectionStartingAt: book)
        XCTAssertTrue(list.isEditing, "Select did not start the choice")
        XCTAssertEqual(source.selectedChats.compactMap { $0.uniqueIdentifier }, ["book"])

        table.deselectRow(at: book, animated: false)
        source.tableView(table, didDeselectRowAt: book)
        XCTAssertFalse(list.isEditing, "the last chat taken away did not end the choice")
    }

    /// KHANDAQ (redesign v2, C02 Select, client only; Android's choice bar): the bar counts the chats chosen and offers
    /// Delete in danger over the bar's action colour, and the check of a row chosen stands on the switch's colour,
    /// whose white mark keeps its contrast in both themes (on ink it was lost in the dark one).
    func testTheIphonesChoiceCountsInItsBarDeleteInDangerAndTheCheckReadsInBothThemes() throws {
        let (_, list, table, source) = try iPhoneWithChats()
        let book = try XCTUnwrap(indexPath(of: "book", in: source))
        let row = try XCTUnwrap(source.tableView(table, cellForRowAt: book) as? AirRowCell)
        XCTAssertEqual(row.tintColor, KQColor.switchOn, "the check of a row chosen is not on the switch's colour")
        XCTAssertEqual(row.contentView.tintColor, KQColor.ink, "what the row draws left ink")
        list.airList(source, didRequestSelectionStartingAt: book)
        XCTAssertEqual(list.navigationItem.title, String(localized: "air_selected_format", 1))
        let delete = try XCTUnwrap(list.navigationItem.rightBarButtonItem)
        XCTAssertEqual(delete.title, String(localized: "alert_delete"))
        let attributes = delete.titleTextAttributes(for: .normal)
        let words = try XCTUnwrap(attributes?[NSAttributedStringKey.foregroundColor.rawValue] as? UIColor)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            XCTAssertEqual(words.resolvedColor(with: traits), KQColor.danger.resolvedColor(with: traits))
        }
        list.setEditing(false, animated: false)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md sections 1 and 7): the pills of the iPhone's list
    /// stand All, Online, In transit, Requests, Favorites from the start edge; Online says "Online" with no count; a
    /// tap on it shows it, and a tap on it while it shows goes back to All, through the pills' own actions.
    func testThePillsStandInTheirOrderAndTheOneShownTappedAgainGoesBackToAll() throws {
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let (_, list, _, source) = try iPhoneWithChats()
        let pills = pillButtons(in: list.view).sorted {
            $0.convert($0.bounds, to: nil).minX < $1.convert($1.bounds, to: nil).minX
        }
        XCTAssertEqual(pills.map { $0.accessibilityIdentifier ?? "" },
                       ["all", "online", "transit", "requests", "favorites"].map { "air.filter." + $0 })
        let online = try XCTUnwrap(pills.first { $0.filter == .online })
        XCTAssertEqual(online.accessibilityLabel, "Online")
        XCTAssertNil(online.accessibilityValue, "a count on Online")

        online.sendActions(for: .touchUpInside)
        XCTAssertEqual(source.filter, .online)
        XCTAssertEqual(AirFilter.current, .online)
        XCTAssertTrue(online.isSelected)
        online.sendActions(for: .touchUpInside)
        XCTAssertEqual(source.filter, .all)
        XCTAssertEqual(AirFilter.current, .all)
    }

    /// KHANDAQ (17.12.2026, dsg-ios-base's UI window): the sideways swipe walks the filters on an empty one too, as on
    /// Android: from Online, where nobody is, a swipe toward the start shows In transit, through the list's own pan.
    func testASwipeOnAnEmptyFilterStillMovesOn() throws {
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let (_, list, table, source) = try iPhoneWithChats()
        let online = try XCTUnwrap(pillButtons(in: list.view).first { $0.filter == .online })
        online.sendActions(for: .touchUpInside)
        XCTAssertEqual(source.filter, .online)
        XCTAssertTrue(source.snapshot.sections.isEmpty, "somebody is online in the test")

        let pan = SidewaysPan(dx: -240, from: CGPoint(x: table.bounds.width * 0.85, y: table.bounds.height * 0.55))
        for state in [UIGestureRecognizer.State.began, .ended] {
            pan.shownState = state
            list.perform(Selector(("handleFilterPan:")), with: pan)
        }
        XCTAssertEqual(source.filter, .transit, "the swipe stayed on the empty Online")
    }

    /// KHANDAQ (redesign v2, C02; 18.12.2026): the iPhone's list in the kit's look (the band of no network above the
    /// header, the banner of your own name, the command line, the filter tabs with their counts) settles its layout
    /// as it comes into its stack and window and as the band and the banner come and go, left to right and right to
    /// left: two more layout passes after each change break no constraint, and no change breaks more than the first
    /// did. UIKit breaks constraints inside a bar's buttons on the first pass after a change of the bar (as for the
    /// contact profile, ThemeChromeTest); a list whose layout never settled would break them on every pass.
    func testTheIphonesListSettlesItsLayoutInEitherDirection() throws {
        try BrokenConstraintsLog.assertItSeesAConstraintBrokenOnPurpose()
        let start = Date()
        for code in ["en", "ar"] {
            AppLanguage.set(code)
            let (_, list, _, _) = try iPhoneWithChats()
            let band = try XCTUnwrap(views(AirNetworkBandView.self, in: list.view).first, "\(code): no band")
            let banner = try XCTUnwrap(views(OwnNameBannerView.self, in: list.view).first, "\(code): no banner")
            var changes: [Int] = []
            for shown in [true, false, true, false] {
                let before = try BrokenConstraintsLog.count(since: start)
                band.show(shown ? .offline : .hidden, animated: false)
                banner.isHidden = !shown
                layOut(list)
                let settled = try BrokenConstraintsLog.count(since: start)
                changes.append(settled - before)
                let mark = Date()
                layOut(list)
                layOut(list)
                let words = try BrokenConstraintsLog.messages(since: mark).prefix(3).joined(separator: "\n\n")
                XCTAssertEqual(try BrokenConstraintsLog.count(since: start) - settled, 0,
                               "\(code), shown \(shown): the layout does not settle: \(words.prefix(4000))")
            }
            XCTAssertLessThanOrEqual(changes.max() ?? 0, (changes.first ?? 0) + 2,
                                     "\(code): the constraints broken by each change grow: \(changes)")
            window?.isHidden = true
            window = nil
        }
    }

    /// One layout pass of the list's stack and its bar.
    private func layOut(_ list: UIViewController) {
        let root = list.navigationController?.view ?? list.view!
        root.setNeedsLayout()
        root.layoutIfNeeded()
        list.navigationController?.navigationBar.setNeedsLayout()
        list.navigationController?.navigationBar.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
    }

    /// KHANDAQ (main, 18.12.2026): the header walks the filters too. Off the strip of pills a swipe forward shows
    /// the next pill; on the strip, the strip scrolls itself while it can (the filter stays), and a flick past its end
    /// walks on. A row's swipe actions keep a swipe forward on the row (tester 8250): the header is the way forward.
    func testASwipeOnTheHeaderWalksTheFiltersAndTheStripScrollsItselfWhileItCan() throws {
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let (_, list, _, source) = try iPhoneWithChats()
        let header = try XCTUnwrap(views(AirHeaderView.self, in: list.view).first, "the list has no header")
        let strip = try XCTUnwrap(pillButtons(in: list.view).first?.superview?.superview as? UIScrollView,
                                  "the pills have no strip")
        let selfView = header.selfView
        let offStrip = selfView.convert(CGPoint(x: selfView.bounds.midX, y: selfView.bounds.midY), to: header)

        func swipe(from start: CGPoint) {
            let pan = SidewaysPan(dx: -240, from: start)
            for state in [UIGestureRecognizer.State.began, .ended] {
                pan.shownState = state
                list.perform(Selector(("handleHeaderFilterPan:")), with: pan)
            }
        }
        func onStrip() -> CGPoint {
            return strip.convert(CGPoint(x: strip.bounds.midX, y: strip.bounds.midY), to: header)
        }

        swipe(from: offStrip)
        XCTAssertEqual(source.filter, .online, "a swipe forward off the strip did not walk on")
        // The swipe takes the touch from the header's controls: on the line of the network it opened its screen too.
        let headerPan = try XCTUnwrap(header.gestureRecognizers?.first { $0.delegate === list },
                                      "the header has no swipe of the filters")
        XCTAssertTrue(headerPan.cancelsTouchesInView, "a swipe on the header leaves the touch to its controls")

        // The strip scrolls when its pills are wider than the screen; where they fit, the test widens it by hand (no
        // layout pass runs before the swipes) to check the rule.
        if strip.contentSize.width <= strip.bounds.width {
            strip.contentSize.width = strip.bounds.width * 1.5
        }
        let end = strip.contentSize.width - strip.bounds.width
        strip.contentOffset = .zero
        swipe(from: onStrip())
        XCTAssertEqual(source.filter, .online, "a swipe on a strip that can scroll changed the filter")

        strip.contentOffset = CGPoint(x: end, y: 0)
        swipe(from: onStrip())
        XCTAssertEqual(source.filter, .transit, "a flick past the end of the strip did not walk on")
    }

    // MARK: - Helpers

    private func views<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        return [view as? T].compactMap { $0 } + view.subviews.flatMap { views(type, in: $0) }
    }

    private func pillButtons(in view: UIView) -> [AirPillButton] {
        return [view as? AirPillButton].compactMap { $0 } + view.subviews.flatMap { pillButtons(in: $0) }
    }

    private func chat(_ id: String, group: Bool = false) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = id
        chat.isGroup = group
        return chat
    }

    /// A profile with Saved Messages, the people Amina and Yusuf and the group Book club, newest first.
    private func realmWithChats() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-choice-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let saved = try chat("saved")
        saved.isSavedMessages = true
        saved.lastActivityDateInterval = 1
        let book = try chat("book", group: true)
        book.groupName = "Book club"
        book.lastActivityDateInterval = 4
        let amina = try chat("amina")
        amina.lastActivityDateInterval = 3
        let yusuf = try chat("yusuf")
        yusuf.lastActivityDateInterval = 2
        for chat in [saved, book, amina, yusuf] {
            realmManager.add(chat)
        }
        kept.append(realmManager)
        return realmManager
    }

    /// `controller` alone in a window of the app's scene: the iPad's list reloads only in a window.
    private func show(_ controller: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 420, height: 800)
        window.rootViewController = controller
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
    }

    private func tables(in view: UIView) -> [UITableView] {
        return [view as? UITableView].compactMap { $0 } + view.subviews.flatMap { tables(in: $0) }
    }

    private func iPadWithChats() throws -> (OCTRealmManager, PrimaryIpadController, UITableView, ChatListTableManager) {
        let realmManager = try realmWithChats()
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept += [chats, groups, objects]
        let screen = PrimaryIpadController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats,
                                           submanagerGroups: groups, submanagerObjects: objects)
        let navigation = UINavigationController(rootViewController: screen)
        try show(navigation)
        let table = try XCTUnwrap(tables(in: screen.view).first, "the iPad's screen has no list")
        let manager = try XCTUnwrap(table.delegate as? ChatListTableManager, "the list has no manager")
        // The people's tab, where Amina and Yusuf stand.
        manager.filterTab = .direct
        manager.reloadRows()
        return (realmManager, screen, table, manager)
    }

    private func iPhoneWithChats() throws -> (OCTRealmManager, ChatListController, UITableView, AirListDataSource) {
        let realmManager = try realmWithChats()
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [groups, friends, chats, objects, user]
        let list = ChatListController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats, submanagerGroups: groups,
                                      submanagerObjects: objects, submanagerFriends: friends, submanagerUser: user)
        try show(UINavigationController(rootViewController: list))
        let table = try XCTUnwrap(tables(in: list.view).first, "the list has no table")
        let source = try XCTUnwrap(table.delegate as? AirListDataSource, "the list has no data source")
        return (realmManager, list, table, source)
    }

    private func row(of id: String, in manager: ChatListTableManager) -> IndexPath? {
        return manager.row(ofChat: id)
    }

    private func chat(named id: String, in manager: ChatListTableManager) throws -> OCTChat {
        let at = try XCTUnwrap(row(of: id, in: manager), "the list has no row \(id)")
        return try XCTUnwrap(manager.chat(at: at), "the list has no chat at the row of \(id)")
    }

    private func indexPath(of id: String, in list: AirListDataSource) -> IndexPath? {
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices where list.snapshot.entry(at: IndexPath(row: row, section: section))?.id == id {
                return IndexPath(row: row, section: section)
            }
        }
        return nil
    }

    /// Runs the main loop until `done` holds, 5 s at the most: a change of the profile reaches the list on a later turn.
    private func waitUntil(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
    }
}

/// A pan the test moves by hand: its state, how far and how fast it went, where it is, as the list's filter swipe
/// reads them.
private final class SidewaysPan: UIPanGestureRecognizer {
    var shownState: UIGestureRecognizer.State = .possible
    private let moved: CGPoint
    private let start: CGPoint

    init(dx: CGFloat, from start: CGPoint) {
        moved = CGPoint(x: dx, y: 0)
        self.start = start
        super.init(target: nil, action: nil)
    }

    override var state: UIGestureRecognizer.State {
        get { return shownState }
        set { shownState = newValue }
    }

    override func translation(in view: UIView?) -> CGPoint {
        return moved
    }

    override func velocity(in view: UIView?) -> CGPoint {
        return CGPoint(x: moved.x * 5, y: 0)
    }

    override func location(in view: UIView?) -> CGPoint {
        return CGPoint(x: start.x + moved.x, y: start.y)
    }
}
