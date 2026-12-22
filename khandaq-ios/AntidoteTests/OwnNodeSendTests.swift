// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (UX-1, NET-01, head-and-field "Our own node is off or connecting"): Send lets nothing go while our own node is not
 online. toxcore keeps a friend's link, and a group's confirmed peers, for a while after the network goes, and took a text
 into a connection that was gone: it showed as sent under "No network". The text waits on this device, in transit, and
 goes by itself once our node is back: a person's with the delivery watchdog, a group's once the count of its confirmed
 peers has not grown for the quiet time (3 s in the app), the limit after our node came back at the most (15 s).

 The texts go through objcTox's own submanagers into a Realm of the test's own, with stand-ins for Tox that say what
 toxcore took (OwnCaptionOrderTests says why every objcTox object is of the app's class).
 */
final class OwnNodePersonSendTests: XCTestCase {
    private var directory: URL?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        directory.map { try? FileManager.default.removeItem(at: $0) }
        directory = nil
        super.tearDown()
    }

    func testATextWaitsWhileOurNodeIsNotOnlineAndGoesByItselfOnceItIs() throws {
        let (chats, dataSource, tox, chat) = try conversation()
        // toxcore still counts her link: only our own node says that nothing gets through.
        dataSource.ownNodeOnline = false
        let stored = expectation(description: "the text is stored")
        var message: OCTMessageAbstract?
        chats.sendMessage(to: chat, text: "Salam", type: .normal, successBlock: {
            message = $0
            stored.fulfill()
        }, failureBlock: { error in
            XCTFail("the text was refused: \(String(describing: error))")
            stored.fulfill()
        })
        wait(for: [stored], timeout: 5)
        let waiting = try XCTUnwrap(message)
        XCTAssertEqual(tox.sentTexts, [], "toxcore took a text while our own node was not online")
        XCTAssertEqual(waiting.messageText?.messageId, -1, "the text has a message id of toxcore")
        XCTAssertEqual(waiting.messageText?.isDelivered, false)
        XCTAssertEqual(AirEntryStatus.ofOutgoingText(isSaved: false, isDelivered: false, messageId: -1,
                                                     personOnline: AirReach.direct.known(ownNode: .offline).isLive),
                       .transit)

        // The watchdog's tick while our node is still off sends nothing either.
        chats.tickDeliveryWatchdog()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(tox.sentTexts, [])

        // Our node is back: the next tick of the watchdog (every 5 s in the app) sends it, once.
        dataSource.ownNodeOnline = true
        chats.tickDeliveryWatchdog()
        let deadline = Date(timeIntervalSinceNow: 5)
        while (tox.sentTexts.isEmpty || waiting.messageText?.messageId == -1) && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertEqual(tox.sentTexts, ["Salam"])
        XCTAssertEqual(waiting.messageText?.messageId, ImmediateCountingTox.messageId)
    }

    // MARK: - Helpers

    private func conversation() throws -> (OCTSubmanagerChats, OwnNodeChatsDataSource, ImmediateCountingTox, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-node-send-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("chat.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "0E7A", count: 16)
        friend.capabilities2 = ""
        friend.connectionStatus = .UDP
        friend.isConnected = true
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let tox = ImmediateCountingTox()
        let dataSource = OwnNodeChatsDataSource(tox: tox, realmManager: realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        kept += [realmManager, dataSource, impl]
        let chats = try XCTUnwrap(impl as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl sends no chats")
        return (chats, dataSource, tox, chat)
    }
}

/// Stands in for OCTTox: every text goes out at once, and the texts it took are counted. Read from the send queue: locked.
private final class ImmediateCountingTox: NSObject {
    static let messageId: OCTToxMessageId = 7
    private let lock = NSLock()
    private var texts: [String] = []

    var sentTexts: [String] {
        lock.lock()
        defer { lock.unlock() }
        return texts
    }

    @objc(sendMessageWithFriendNumber:type:message:msgv3HashHex:msgv3tssec:error:)
    func sendMessage(friendNumber: OCTToxFriendNumber, type: OCTToxMessageType, message: String, msgv3HashHex: String?,
                     msgv3tssec: UInt32, error: NSErrorPointer) -> OCTToxMessageId {
        lock.lock()
        texts.append(message)
        lock.unlock()
        return ImmediateCountingTox.messageId
    }

    /// What the watchdog sends besides the texts (the deletes, edits and receipts kept for a friend) is not this test's:
    /// toxcore has no number for the friend then, and it stays kept.
    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return kOCTToxFriendNumberFailure
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it sends, stores and resends a text; our own node is online when
/// the test says so.
private final class OwnNodeChatsDataSource: NSObject {
    var ownNodeOnline = true
    private let tox: ImmediateCountingTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: ImmediateCountingTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return ownNodeOnline
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }
}

/**
 A group's text while our own node is not online, and after it came back while the members confirm one by one: toxcore
 sends a group text only to the peers it has confirmed at that moment, and a member who confirmed a second later never got
 it (Android, 2 December: the text went 2 seconds after our node was back). The quiet time and the limit are shortened.
 */
final class OwnNodeGroupSendTests: XCTestCase {
    private var bed: GroupTestBed?
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    /// Off: the text waits and toxcore takes nothing, though it counts 5 confirmed peers still. Back: the members confirm
    /// one every 0.3 s up to 4 peers with you; the text goes once the count has not grown for the quiet time, 0.6 s, and
    /// not before.
    func testAGroupTextWaitsForOurNodeAndThenForTheMembersToConfirm() throws {
        let (groups, impl, dataSource, tox, chat) = try group()
        impl.groupResendSettleQuiet = 0.6
        impl.groupResendSettleLimit = 10
        tox.confirmed = 5
        dataSource.ownNodeOnline = false
        let waiting = try send("Salam", to: chat, in: groups)
        XCTAssertTrue(waiting.groupPendingSend, "the text did not wait")
        XCTAssertEqual(tox.sentTexts, [], "toxcore took a group text while our own node was not online")
        groups.flushAllPendingGroupMessagesIfNeeded()
        XCTAssertEqual(tox.sentTexts, [])

        // Back: you alone are confirmed, then the others one by one.
        tox.confirmed = 1
        dataSource.ownNodeOnline = true
        let back = Date()
        impl.selfConnectionBecameOnline(nil)
        for step in 1...3 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3 * Double(step)) {
                tox.confirmed = 1 + UInt32(step)
            }
        }
        // As the watchdog of the app, at once.
        groups.flushAllPendingGroupMessagesIfNeeded()
        XCTAssertEqual(tox.sentTexts, [], "the text went before the members confirmed")

        let went = waitForTheText(of: tox, timeout: 5)
        let after = try XCTUnwrap(went, "the text never went").timeIntervalSince(back)
        XCTAssertEqual(tox.sentTexts, ["Salam"])
        XCTAssertEqual(tox.confirmedAtSend, [4], "the text went before every member had confirmed")
        // The last member confirmed 0.9 s after our node was back; the count was quiet 0.6 s after that.
        XCTAssertGreaterThanOrEqual(after, 1.45)
        XCTAssertLessThan(after, 3)
        XCTAssertFalse(waiting.isInvalidated ? false : waiting.groupPendingSend, "the text that went still waits")

        // Once it went the group is let go: the next text goes at once, while a member still confirms.
        tox.confirmed = 5
        let next = try send("Wa alaykum salam", to: chat, in: groups)
        XCTAssertFalse(next.groupPendingSend)
        XCTAssertEqual(tox.sentTexts, ["Salam", "Wa alaykum salam"])
    }

    /// The members keep confirming: the text goes at the limit after our node came back, whoever is still to confirm.
    func testAGroupTextGoesAtTheLimitWhileTheMembersKeepConfirming() throws {
        let (groups, impl, dataSource, tox, chat) = try group()
        impl.groupResendSettleQuiet = 0.6
        impl.groupResendSettleLimit = 1.5
        dataSource.ownNodeOnline = false
        tox.confirmed = 1
        _ = try send("Salam", to: chat, in: groups)

        dataSource.ownNodeOnline = true
        let back = Date()
        impl.selfConnectionBecameOnline(nil)
        for step in 1...12 {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.25 * Double(step)) {
                tox.confirmed = 1 + UInt32(step)
            }
        }
        groups.flushAllPendingGroupMessagesIfNeeded()

        let went = waitForTheText(of: tox, timeout: 5)
        let after = try XCTUnwrap(went, "the text never went").timeIntervalSince(back)
        XCTAssertEqual(tox.sentTexts, ["Salam"])
        XCTAssertGreaterThanOrEqual(after, 1.45)
        XCTAssertLessThan(after, 2.5)
    }

    // MARK: - Helpers

    /// The bed's group, its submanager over a stand-in for Tox; our own node online.
    private func group() throws -> (OCTSubmanagerGroups, OCTSubmanagerGroupsImpl, OwnNodeGroupsDataSource, ConfirmingTox, OCTChat) {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = ConfirmingTox(real: bed.tox)
        let dataSource = OwnNodeGroupsDataSource(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, impl]
        let groups = impl as AnyObject as! OCTSubmanagerGroups
        return (groups, impl, dataSource, tox, bed.chat)
    }

    private func send(_ text: String, to chat: OCTChat, in groups: OCTSubmanagerGroups) throws -> OCTMessageAbstract {
        var stored: OCTMessageAbstract?
        var failure: Error?
        groups.sendMessage(to: chat, text: text, type: .normal, successBlock: { stored = $0 }, failureBlock: { failure = $0 })
        if let failure = failure {
            throw failure
        }
        return try XCTUnwrap(stored, "\(text) was neither sent nor kept")
    }

    /// When toxcore took the first text, within `timeout`; nil when it took none.
    private func waitForTheText(of tox: ConfirmingTox, timeout: TimeInterval) -> Date? {
        let deadline = Date(timeIntervalSinceNow: timeout)
        while tox.sentTexts.isEmpty && Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        return tox.sentTexts.isEmpty ? nil : Date()
    }
}

/// Stands in for OCTTox: a group that is connected, the count of its confirmed peers (you included) as the test sets it,
/// and the texts toxcore takes with the count at that moment. Everything else goes to the bed's Tox. Read from the tox
/// queue: locked.
private final class ConfirmingTox: NSObject {
    private let real: OCTTox
    private let lock = NSLock()
    private var confirmedPeers: UInt32 = 1
    private var texts: [(text: String, confirmed: UInt32)] = []
    private var lastMessageId: UInt32 = 0xBEEF_0000

    init(real: OCTTox) {
        self.real = real
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    var confirmed: UInt32 {
        get { return locked { confirmedPeers } }
        set { locked { confirmedPeers = newValue } }
    }

    var sentTexts: [String] {
        return locked { texts.map { $0.text } }
    }

    var confirmedAtSend: [UInt32] {
        return locked { texts.map { $0.confirmed } }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return confirmed
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let id: UInt32 = locked {
            lastMessageId += 1
            texts.append((message, confirmedPeers))
            return lastMessageId
        }
        messageId?.pointee = id
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox; our own node is
/// online when the test says so.
private final class OwnNodeGroupsDataSource: NSObject {
    var ownNodeOnline = true
    private let tox: ConfirmingTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: ConfirmingTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return ownNodeOnline
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }
}

/**
 The chat list while our own node goes off and comes back, on its own: no presence on a row, every conversation not
 pinned in Chats in the usual order, and the texts to a person in transit; the presence back once the first reports
 settle. KHANDAQ (PRS-03, O5, 22.12.2026): the sections stay the same whatever our node and anybody's presence.
 */
final class OwnNodeListTests: XCTestCase {
    private var directory: URL?
    private var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting
    private var window: UIWindow?
    private var realm: RLMRealm?
    private var friend: OCTFriend?

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        AirSelfNetwork.update(ownNode)
        window?.isHidden = true
        window = nil
        realm = nil
        friend = nil
        kept = []
        directory.map { try? FileManager.default.removeItem(at: $0) }
        directory = nil
        super.tearDown()
    }

    func testTheListFollowsOurOwnNode() throws {
        let (list, table, person, group) = try listOfAPersonAndAGroup()
        showAgain(list) { self.entry(person, in: list)?.reach == .direct }
        XCTAssertEqual(kinds(list), [.chats])
        XCTAssertEqual(ids(list), [person, group])
        XCTAssertEqual(entry(person, in: list)?.reach, .direct)
        XCTAssertEqual(entry(group, in: list)?.reach, .group(online: 1))
        XCTAssertEqual(entry(person, in: list)?.transitCount, 0, "a text toxcore took waits for nothing while she is online")

        for own in [AirNetworkState.offline, .connecting, .restricted] {
            AirSelfNetwork.update(own)
            showAgain(list) { self.entry(person, in: list)?.reach == .ownNode(own) }
            XCTAssertEqual(kinds(list), [.chats], "\(own)")
            XCTAssertEqual(ids(list), [person, group], "\(own)")
            XCTAssertEqual(entry(person, in: list)?.reach, .ownNode(own))
            XCTAssertEqual(entry(group, in: list)?.reach, .ownNode(own))
            XCTAssertEqual(entry(person, in: list).map { AirRowCell.reachText($0.reach) }, "")
            XCTAssertEqual(entry(group, in: list).map { AirRowCell.reachText($0.reach) }, "", "a group row says who is online")
            XCTAssertEqual(entry(person, in: list)?.transitCount, 1, "\(own)")
            let header = list.tableView(table, viewForHeaderInSection: 0) as? AirSectionHeaderView
            XCTAssertEqual(header?.accessibilityLabel, "Chats, 2")
            XCTAssertEqual(header?.accessibilityIdentifier, "air.section.chats")
        }

        AirSelfNetwork.update(.direct)
        showAgain(list) { self.entry(person, in: list)?.reach == .direct }
        XCTAssertEqual(kinds(list), [.chats])
        XCTAssertEqual(ids(list), [person, group])
        XCTAssertEqual(entry(person, in: list)?.reach, .direct)
        XCTAssertEqual(entry(group, in: list)?.reach, .group(online: 1))
        let header = list.tableView(table, viewForHeaderInSection: 0) as? AirSectionHeaderView
        XCTAssertEqual(header?.accessibilityIdentifier, "air.section.chats")
    }

    /// KHANDAQ (PRS-03, O5, the owner's task 36): on screen, our own node going off and coming back and Amina going off
    /// and coming back move no row, add or take none and reload nothing: her dot changes in place and no row changes
    /// its height. Once our node is back, the dots wait for the first reports of the contacts to settle
    /// (AirPresenceSettling) and come together.
    func testPresenceChangesOnlyTheDotsOfTheRowsOnScreen() throws {
        let table = CountingTableView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        let window = UIWindow(frame: table.frame)
        window.addSubview(table)
        window.isHidden = false
        self.window = window
        let (list, _, person, group) = try listOfAPersonAndAGroup(table: table)
        waitUntil { self.entry(person, in: list)?.reach == .direct }
        table.layoutIfNeeded()
        let rows = [IndexPath(row: 0, section: 0), IndexPath(row: 1, section: 0)]
        let frames = rows.map { table.rectForRow(at: $0) }
        XCTAssertEqual(dotShown(in: table, at: rows[0]), true)
        table.updates = []

        AirSelfNetwork.update(.connecting)
        waitUntil { self.entry(person, in: list)?.reach == .ownNode(.connecting) }
        XCTAssertEqual(entry(person, in: list)?.reach, .ownNode(.connecting))
        XCTAssertEqual(dotShown(in: table, at: rows[0]), false)

        AirSelfNetwork.update(.direct)
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(entry(person, in: list)?.reach, .ownNode(.connecting), "a dot came before the first reports settled")
        waitUntil { self.entry(person, in: list)?.reach == .direct }
        XCTAssertEqual(entry(person, in: list)?.reach, .direct)
        XCTAssertEqual(dotShown(in: table, at: rows[0]), true)

        try connect(.none)
        waitUntil { self.entry(person, in: list)?.reach.isLive == false }
        XCTAssertEqual(entry(person, in: list)?.reach.isLive, false)
        XCTAssertEqual(dotShown(in: table, at: rows[0]), false)
        try connect(.TCP)
        waitUntil { self.entry(person, in: list)?.reach == .relay }
        XCTAssertEqual(entry(person, in: list)?.reach, .relay)
        XCTAssertEqual(dotShown(in: table, at: rows[0]), true)

        XCTAssertEqual(table.updates, [], "the list moved, added, took or reloaded rows for presence")
        XCTAssertEqual(kinds(list), [.chats])
        XCTAssertEqual(ids(list), [person, group])
        table.layoutIfNeeded()
        XCTAssertEqual(rows.map { table.rectForRow(at: $0) }, frames, "a row changed its place or its height")
    }

    // MARK: - Helpers

    /// A profile with Amina online, a text of ours toxcore took and her receipt not come, and a group with a member
    /// online; the phone's list over it and its table (`table`), and the identifiers of the two chats, Amina's the newer.
    private func listOfAPersonAndAGroup(table: UITableView = UITableView()) throws
        -> (AirListDataSource, UITableView, String, String) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-node-list-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "6E", count: 32)
        friend.capabilities2 = ""
        friend.connectionStatus = .UDP
        friend.isConnected = true
        friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 2 * 86400
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 12
        group.groupName = "Book club"
        group.groupPeerCount = 2
        group.lastActivityDateInterval = 1_800_000_000
        realmManager.add(group)

        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = 1_800_000_100
        message.sortTimestamp = message.dateInterval
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.isDelivered = false
        messageText.messageId = 5
        message.messageText = messageText
        realm.add(message)
        chat.lastMessage = message
        chat.lastActivityDateInterval = message.dateInterval
        try realm.commitWriteTransaction()
        self.realm = realm
        self.friend = friend

        // The list holds its submanagers weakly: the test keeps them.
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.onlinePeers[group.groupNumber] = [3]
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(),
                                     tableView: table,
                                     submanagerChats: chats,
                                     submanagerGroups: groups,
                                     submanagerObjects: objects,
                                     submanagerFriends: friends)
        kept += [realmManager, table, chats, groups, objects, friends, list]
        return (list, table, chat.uniqueIdentifier, group.uniqueIdentifier)
    }

    private func kinds(_ list: AirListDataSource) -> [AirSectionKind] {
        return list.snapshot.sections.map { $0.kind }
    }

    /// Amina's link as toxcore reports it.
    private func connect(_ status: OCTToxConnectionStatus) throws {
        let realm = try XCTUnwrap(self.realm)
        let friend = try XCTUnwrap(self.friend)
        realm.beginWriteTransaction()
        friend.connectionStatus = status
        friend.isConnected = status != .none
        try realm.commitWriteTransaction()
    }

    /// Whether the row at `indexPath` on screen shows the dot of presence.
    private func dotShown(in table: UITableView, at indexPath: IndexPath) -> Bool? {
        table.layoutIfNeeded()
        let cell = table.cellForRow(at: indexPath)
        return cell?.contentView.subviews.compactMap { $0 as? AirOnlineDot }.first?.isShown
    }

    /// Runs the main loop until `done` holds, 8 s at the most: the hold of the first seconds online lasts up to 6.
    private func waitUntil(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(8)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private func ids(_ list: AirListDataSource) -> [String] {
        return list.snapshot.sections.flatMap { $0.items }.compactMap { item -> String? in
            if case .entry(let entry) = item {
                return entry.id
            }
            return nil
        }
    }

    private func entry(_ id: String, in list: AirListDataSource) -> AirEntry? {
        for section in list.snapshot.sections {
            for case .entry(let entry) in section.items where entry.id == id {
                return entry
            }
        }
        return nil
    }

    /// The list as it shows once on screen again: its table is in no window, so it holds its updates until then. Until
    /// `done` holds, 5 s at the most (ChatPinsTests).
    private func showAgain(_ list: AirListDataSource, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        repeat {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
            list.willAppear()
        } while !done() && Date() < deadline
    }
}

/// A table that writes down every change of its rows the list asks for: a reload, a section or a row added, taken or
/// moved.
final class CountingTableView: UITableView {
    var updates: [String] = []

    override func reloadData() {
        updates.append("reloadData")
        super.reloadData()
    }

    override func insertSections(_ sections: IndexSet, with animation: UITableViewRowAnimation) {
        updates.append("insertSections")
        super.insertSections(sections, with: animation)
    }

    override func deleteSections(_ sections: IndexSet, with animation: UITableViewRowAnimation) {
        updates.append("deleteSections")
        super.deleteSections(sections, with: animation)
    }

    override func insertRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        updates.append("insertRows")
        super.insertRows(at: indexPaths, with: animation)
    }

    override func deleteRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        updates.append("deleteRows")
        super.deleteRows(at: indexPaths, with: animation)
    }

    override func reloadRows(at indexPaths: [IndexPath], with animation: UITableViewRowAnimation) {
        updates.append("reloadRows")
        super.reloadRows(at: indexPaths, with: animation)
    }

    override func moveRow(at indexPath: IndexPath, to newIndexPath: IndexPath) {
        updates.append("moveRow")
        super.moveRow(at: indexPath, to: newIndexPath)
    }
}
