// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): the chat list reads our messages in transit when they change, not at every build. Every build
 counted them, and Realm counts results nobody read by running their query again, on the main thread: a pass over every
 message of ours in the profile at every letter of a search, every message that came and every change of presence. The
 list keeps the count of each chat's until the notifier of the transit tells of a change, and then reads them as rows,
 which takes what the notifier ran in the background. It keeps counts, not rows: a row of ours deleted before the
 notifier tells of it is never touched.

 A person's chat counts every message of ours in transit, while the person is away; a group's those waiting to be sent
 alone (AirListDataSource.transitPredicate).
 */
final class AirListTransitTests: XCTestCase {
    private var world: TransitWorld?
    private var ownNode: AirNetworkState = .connecting
    private var keptFilter = AirFilter.all

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        keptFilter = AirFilter.current
        AirFilter.current = .all
    }

    override func tearDown() {
        GlobalChatSearch.cancelSearch()
        GlobalChatSearch.queue.sync {}
        world?.end()
        world = nil
        AirSelfNetwork.update(ownNode)
        AirFilter.current = keptFilter
        super.tearDown()
    }

    /// Letters of a search, another filter and a text of the person build the list without reading the transit.
    func testBuildsThatChangeNoTransitDoNotReadIt() throws {
        let world = try start()
        let reads = world.list.transitReads

        world.list.setQuery("Am")
        world.list.setQuery("Ami")
        world.list.setQuery("")
        world.list.setFilter(.favorites)
        world.list.setFilter(.all)
        try world.receive("Salam once more")
        waitUntil { world.entry(world.personChat)?.preview == "Salam once more" }

        XCTAssertEqual(world.entry(world.personChat)?.preview, "Salam once more", "the text of the person did not show")
        XCTAssertEqual(world.list.transitReads, reads, "a build that changed no transit read it")
    }

    /// A text of ours that waits while the person is away is in transit, after the person's answer too; the receipt
    /// takes it out, though only the transit tells of it: the text is no longer the chat's last message.
    func testATextOfOursIsInTransitUntilHerReceipt() throws {
        let world = try start()

        let text = try world.send("Are you there?")
        waitUntil { world.entry(world.personChat)?.transitCount == 1 }
        XCTAssertEqual(world.entry(world.personChat)?.transitCount, 1, "the text that waits is not in transit")

        try world.receive("Yes, here")
        waitUntil { world.entry(world.personChat)?.preview == "Yes, here" }
        XCTAssertEqual(world.entry(world.personChat)?.preview, "Yes, here")
        XCTAssertEqual(world.entry(world.personChat)?.transitCount, 1, "the answer took the text out of transit")

        world.deliver(text)
        waitUntil { world.entry(world.personChat)?.transitCount == 0 }
        XCTAssertEqual(world.entry(world.personChat)?.transitCount, 0, "the delivered text stayed in transit")
    }

    /// A group counts the texts of ours waiting to be sent alone: one the group took and nobody confirmed yet is not in
    /// transit; the one that waits goes once it is sent.
    func testAGroupCountsTheTextsWaitingToBeSentAlone() throws {
        let world = try start()

        try world.sendToGroupUnconfirmed("Taken, not confirmed")
        let waiting = try world.sendToGroupWaiting("Waits for the group")
        waitUntil { world.entry(world.group)?.preview == "Waits for the group" }
        settle(0.6)
        XCTAssertEqual(world.entry(world.group)?.preview, "Waits for the group")
        XCTAssertEqual(world.entry(world.group)?.transitCount, 1, "the group counted a text it took, or none")

        world.markSent(waiting)
        waitUntil { world.entry(world.group)?.transitCount == 0 }
        XCTAssertEqual(world.entry(world.group)?.transitCount, 0, "the text sent stayed in transit")
    }

    /// A text of ours in transit deleted on the main thread: a build at once, before the notifier tells of it, takes
    /// what was read and touches no row; once the notifier tells, the chat has none in transit.
    func testATextOfOursDeletedBeforeTheNotifierTellsIsNeverTouched() throws {
        let world = try start()
        let text = try world.send("Wait for me")
        waitUntil { world.entry(world.personChat)?.transitCount == 1 }
        XCTAssertEqual(world.entry(world.personChat)?.transitCount, 1)
        let reads = world.list.transitReads

        world.realmManager.removeMessages([text])
        XCTAssertTrue(text.isInvalidated)
        world.list.setFilter(.favorites)
        world.list.setFilter(.all)
        XCTAssertEqual(world.list.transitReads, reads,
                       "a build read the transit before its notifier told of the change")

        waitUntil { world.entry(world.personChat)?.transitCount == 0 }
        XCTAssertEqual(world.entry(world.personChat)?.transitCount, 0, "the deleted text stayed in transit")
        XCTAssertEqual(world.list.transitReads, reads + 1)
    }

    // MARK: - Helpers

    /// The world with its list on screen, past the first word of the transit's notifier: the first build read the
    /// transit, that word lets it go, and the next build reads it again. From then on only a change of it is read.
    private func start() throws -> TransitWorld {
        let world = try TransitWorld()
        self.world = world
        world.start()
        let deadline = Date().addingTimeInterval(5)
        while world.list.transitReads < 2 && Date() < deadline {
            settle(0.05)
            world.list.setFilter(.favorites)
            world.list.setFilter(.all)
        }
        XCTAssertGreaterThanOrEqual(world.list.transitReads, 2, "the first word of the transit's notifier never came")
        return world
    }

    /// Runs the main loop until `done` holds, 3 s at most.
    private func waitUntil(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(3)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }
}

/// A profile with the chat of Amina, away for two days, and a group, and the list over it on a screen of its own, so
/// that what the database tells of builds it.
private final class TransitWorld {
    let directory: URL
    let realmManager: OCTRealmManager
    let amina: OCTFriend
    let personChat: OCTChat
    let group: OCTChat
    let chats: OCTSubmanagerChatsMock
    let groups = OCTSubmanagerGroupsMock()
    let objects: OCTSubmanagerObjectsMock
    let friends = OCTSubmanagerFriendsMock()
    let table = UITableView()
    let window: UIWindow
    private(set) var list: AirListDataSource!
    private var sent: OCTToxMessageId = 0

    init() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("list-transit-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))

        let amina = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        amina.nickname = "Amina"
        amina.publicKey = String(repeating: "A", count: 64)
        amina.capabilities2 = ""
        amina.connectionStatus = .none
        amina.isConnected = false
        amina.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 2 * 86400
        realmManager.add(amina)
        let personChat = try XCTUnwrap(realmManager.getOrCreateChat(with: amina))

        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 4
        group.groupName = "Book club"
        group.groupChatIdHex = String(repeating: "C", count: 64)
        group.lastActivityDateInterval = Date().timeIntervalSince1970 - 60
        realmManager.add(group)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "no scene to show the list in")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)

        let realm: RLMRealm = realmManager.realm
        self.directory = directory
        self.realmManager = realmManager
        self.amina = amina
        self.personChat = personChat
        self.group = group
        self.chats = OCTSubmanagerChatsMock(realm: realm)
        self.objects = OCTSubmanagerObjectsMock(realm: realm)
        self.window = window
        groups.realm = realm
        friends.realm = realm
    }

    func start() {
        let holder = UIViewController()
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        holder.view.addSubview(table)
        window.rootViewController = holder
        window.isHidden = false
        list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                 submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
    }

    func end() {
        window.isHidden = true
        list = nil
        try? FileManager.default.removeItem(at: directory)
    }

    func entry(_ chat: OCTChat) -> AirEntry? {
        let id: String = chat.uniqueIdentifier
        for section in list?.snapshot.sections ?? [] {
            for case .entry(let entry) in section.items where entry.id == id {
                return entry
            }
        }
        return nil
    }

    /// A text of ours to Amina as objcTox writes it, waiting for the receipt.
    func send(_ words: String) throws -> OCTMessageAbstract {
        sent += 1
        return try XCTUnwrap(realmManager.addMessage(withText: words, type: .normal, chat: personChat, sender: nil,
                                                     messageId: sent, msgv3HashHex: nil, sentPush: false, tssent: 0,
                                                     tsrcvd: 0))
    }

    /// A text of Amina as objcTox writes it.
    func receive(_ words: String) throws {
        _ = try XCTUnwrap(realmManager.addMessage(withText: words, type: .normal, chat: personChat, sender: amina,
                                                  messageId: 0, msgv3HashHex: nil, sentPush: false, tssent: 0,
                                                  tsrcvd: 0))
    }

    /// The receipt of `text`, as objcTox writes it.
    func deliver(_ text: OCTMessageAbstract) {
        realmManager.update(text, with: { ($0 as AnyObject).setValue(true, forKeyPath: "messageText.isDelivered") })
    }

    /// A text of ours to the group, waiting to be sent, as objcTox writes it.
    func sendToGroupWaiting(_ words: String) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addGroupPendingMessage(withText: words, type: .normal, chat: group))
    }

    /// A text of ours the group took and no member confirmed: not waiting to be sent, not delivered.
    func sendToGroupUnconfirmed(_ words: String) throws {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = false
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = group.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageText = text
        realmManager.add(message)
    }

    /// The group took `message`, as objcTox writes it.
    func markSent(_ message: OCTMessageAbstract) {
        realmManager.markGroupPendingMessageSent(message, messageId: 7)
    }
}
