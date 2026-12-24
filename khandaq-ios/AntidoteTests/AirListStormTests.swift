// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): the chat list in a storm of changes. Every change the database told of built the whole list on the
 next turn and made the unread count of every chat anew, which reads the chat's messages on the main thread: a storm of
 requests or of messages kept the main thread building the list. A change after a quiet while shows at once, as
 before; the rest of a storm is one build more, at the end of the while, with the last change in it; a chat's count is
 made anew only when something it is made of changed: a message of the chat came, a member's private one too, a member
 read theirs, a message went.

 The storms are written as objcTox writes, one change at a time with a turn of the main loop after each. The while is
 long here (stormInterval), so that a storm of 500 fits in it on a slow machine too, and so that a change that shows
 within two seconds shows without waiting for its end.
 */
final class AirListStormTests: XCTestCase {
    /// The while of the list's builds in these tests: a storm of 500 messages, a write each, takes a few seconds.
    private static let stormInterval: TimeInterval = 10
    private var keptInterval: TimeInterval = 0
    private var keptFilter = AirFilter.all
    private var worlds: [StormWorld] = []

    override func setUp() {
        super.setUp()
        keptInterval = AirListDataSource.calmRebuildInterval
        AirListDataSource.calmRebuildInterval = AirListStormTests.stormInterval
        keptFilter = AirFilter.current
        AirFilter.current = .all
    }

    override func tearDown() {
        worlds.forEach { $0.end() }
        worlds = []
        AirListDataSource.calmRebuildInterval = keptInterval
        AirFilter.current = keptFilter
        super.tearDown()
    }

    /// The while the app builds in: 0.3 to 0.5 s.
    func testTheWhileOfTheBuildsIsUnderHalfASecond() {
        XCTAssertTrue((0.3 ... 0.5).contains(keptInterval), "the while is \(keptInterval) s")
    }

    /// A message after a quiet while shows at once, its count with it; no other chat is counted again.
    func testAMessageAfterAQuietWhileShowsAtOnce() throws {
        let world = try start()
        try world.receive("Salam once more", from: world.amina, in: world.aminaChat)

        waitUntil(seconds: 2) { world.entry(world.aminaChat)?.preview == "Salam once more" }
        let row = try XCTUnwrap(world.entry(world.aminaChat), "the list has no row of Amina")
        XCTAssertEqual(row.preview, "Salam once more", "the message waited for the end of the while")
        XCTAssertEqual(row.unreadCount, 3)
        XCTAssertEqual(world.counts(of: world.bilalChat), 0, "Bilal's chat did not change")
        XCTAssertEqual(world.counts(of: world.group), 0, "the group did not change")
    }

    /// A request after a quiet while shows at once, and counts no chat again.
    func testARequestAfterAQuietWhileShowsAtOnce() throws {
        let world = try start()
        let id = try world.request(from: StormWorld.key(1), saying: "Salam, add me")

        waitUntil(seconds: 2) { world.card(id) != nil }
        XCTAssertEqual(world.card(id)?.message, "Salam, add me", "the request waited for the end of the while")
        for chat in world.allChats {
            XCTAssertEqual(world.counts(of: chat), 0, "a request counted \(chat.uniqueIdentifier ?? "") again")
        }
    }

    /// 500 requests, one a write: two builds at most, the last request on the list, no chat counted again.
    func testAStormOfRequestsBuildsTwiceAtMostAndCountsNoChat() throws {
        let world = try start()
        let began = Date()
        var last = ""
        for index in 0 ..< 500 {
            last = try world.request(from: StormWorld.key(index + 1), saying: "Request \(index)")
            _ = RunLoop.main.run(mode: RunLoopMode.defaultRunLoopMode, before: Date())
        }
        let stormTook = Date().timeIntervalSince(began)
        XCTAssertLessThan(stormTook, AirListStormTests.stormInterval, "the storm outlasted its while")

        waitUntil(seconds: AirListStormTests.stormInterval + 3) { world.card(last) != nil }
        settle(0.5)
        print("T48 ios list storm of 500 requests: \(String(format: "%.1f", stormTook)) s,"
              + " \(world.builds.count) builds")
        XCTAssertEqual(world.card(last)?.message, "Request 499", "the last request of the storm is not on the list")
        XCTAssertEqual(world.cards().count, 500)
        XCTAssertLessThanOrEqual(world.builds.count, 2, "a build for each change of the storm")
        for chat in world.allChats {
            XCTAssertEqual(world.counts(of: chat), 0, "the storm counted \(chat.uniqueIdentifier ?? "") again")
        }
    }

    /// 500 messages to Amina, one a write: two builds at most, her last message and count on her row; her count made
    /// once a build, no other chat's.
    func testAStormOfMessagesCountsItsChatOnceABuildAndNoOther() throws {
        let world = try start()
        let footprintBefore = T48Probe.footprint()
        let began = Date()
        for index in 0 ..< 500 {
            try world.receive("Storm \(index)", from: world.amina, in: world.aminaChat)
            _ = RunLoop.main.run(mode: RunLoopMode.defaultRunLoopMode, before: Date())
        }
        let stormTook = Date().timeIntervalSince(began)
        XCTAssertLessThan(stormTook, AirListStormTests.stormInterval, "the storm outlasted its while")

        waitUntil(seconds: AirListStormTests.stormInterval + 3) { world.entry(world.aminaChat)?.preview == "Storm 499" }
        settle(0.5)
        let footprintAfter = T48Probe.footprint()
        print("T48 ios list storm of 500 messages: \(String(format: "%.1f", stormTook)) s, \(world.builds.count)"
              + " builds, footprint \(footprintBefore / 1_048_576) MB before, \(footprintAfter / 1_048_576) MB after,"
              + " grew \((Int64(footprintAfter) - Int64(footprintBefore)) / 1024) KB")
        let row = try XCTUnwrap(world.entry(world.aminaChat), "the list has no row of Amina")
        XCTAssertEqual(row.preview, "Storm 499", "the last message of the storm is not on Amina's row")
        // KHANDAQ (task 48, C): 502 unread, the count stops at 100.
        XCTAssertEqual(row.unreadCount, 100, "Amina's count is not the one after the storm")
        XCTAssertLessThanOrEqual(world.builds.count, 2, "a build for each change of the storm")
        XCTAssertGreaterThanOrEqual(world.counts(of: world.aminaChat), 1)
        XCTAssertLessThanOrEqual(world.counts(of: world.aminaChat), 2, "Amina's count made more than once a build")
        XCTAssertEqual(world.counts(of: world.bilalChat), 0, "the storm counted Bilal's chat again")
        XCTAssertEqual(world.counts(of: world.group), 0, "the storm counted the group again")
    }

    /// A member's private message changes nothing of the group's chat itself: its count is made again all the same.
    func testAPrivateMessageOfAMemberCountsTheGroupAgain() throws {
        let world = try start()
        XCTAssertEqual(world.entry(world.group)?.unreadCount, 1)
        world.groups.privateUnread[world.group.uniqueIdentifier] = 3
        try world.receivePrivately("Psst", in: world.group)

        waitUntil(seconds: 2) { world.entry(world.group)?.unreadCount == 3 }
        XCTAssertEqual(world.entry(world.group)?.unreadCount, 3, "the group kept its count after a private message")
        XCTAssertEqual(world.counts(of: world.aminaChat), 0, "a private message of the group counted Amina's chat")
        XCTAssertEqual(world.counts(of: world.bilalChat), 0, "a private message of the group counted Bilal's chat")
    }

    /// A message gone, not the last of its chat, changes nothing of the chat itself: its count is made again.
    func testAMessageGoneCountsAgain() throws {
        let world = try start()
        XCTAssertEqual(world.entry(world.aminaChat)?.unreadCount, 2)
        world.realmManager.removeMessages([world.aminaFirst])

        waitUntil(seconds: 2) { world.entry(world.aminaChat)?.unreadCount == 1 }
        XCTAssertEqual(world.entry(world.aminaChat)?.unreadCount, 1, "Amina's chat kept the count of a message gone")
    }

    /// A member whose private messages were read: the group counts them no more.
    func testAMemberReadCountsTheGroupAgain() throws {
        let world = try start(privateUnread: 2)
        XCTAssertEqual(world.entry(world.group)?.unreadCount, 2)
        world.groups.privateUnread[world.group.uniqueIdentifier] = 0
        let now = Date().timeIntervalSince1970
        world.realmManager.update(world.member, with: {
            ($0 as AnyObject).setValue(now, forKey: "privateLastReadDateInterval")
        })

        waitUntil(seconds: 2) { world.entry(world.group)?.unreadCount == 1 }
        XCTAssertEqual(world.entry(world.group)?.unreadCount, 1, "the group kept the count of private messages read")
        XCTAssertEqual(world.counts(of: world.aminaChat), 0, "a member's read counted Amina's chat")
    }

    // MARK: - Helpers

    /// A world with its list built and at rest, the counts of what it read before forgotten.
    private func start(privateUnread: Int32 = 0) throws -> StormWorld {
        let world = try StormWorld()
        worlds.append(world)
        world.groups.privateUnread[world.group.uniqueIdentifier] = privateUnread
        world.start()
        settle(0.5)
        world.forgetCounts()
        return world
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }

    private func waitUntil(seconds: TimeInterval, _ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// A profile of the test's own: Amina with two unread messages, Bilal with one, a group with a member's text and the
/// member, and the phone's list over it in a window, its submanagers counting what it reads.
private final class StormWorld {
    let directory: URL
    let realmManager: OCTRealmManager
    let objects: CountingObjects
    let groups = CountingGroups()
    let chats: OCTSubmanagerChatsMock
    let friends = OCTSubmanagerFriendsMock()
    let builds = BuildCount()
    let table = UITableView()
    let window: UIWindow
    let amina: OCTFriend
    let aminaChat: OCTChat
    /// The first of Amina's two unread messages.
    let aminaFirst: OCTMessageAbstract
    let bilalChat: OCTChat
    let group: OCTChat
    let member: OCTGroupPeer
    private(set) var list: AirListDataSource?

    var allChats: [OCTChat] {
        return [aminaChat, bilalChat, group]
    }

    init() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("list-storm-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let realm: RLMRealm = realmManager.realm

        let amina = try StormWorld.contact("Amina", key: String(repeating: "A", count: 64), realmManager)
        let bilal = try StormWorld.contact("Bilal", key: String(repeating: "B", count: 64), realmManager)
        let aminaFirst = try StormWorld.receive("Salam", from: amina.friend, in: amina.chat, realmManager)
        try StormWorld.receive("How are you?", from: amina.friend, in: amina.chat, realmManager)
        try StormWorld.receive("Salam alaykum", from: bilal.friend, in: bilal.chat, realmManager)

        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 4
        group.groupName = "Book club"
        group.groupChatIdHex = String(repeating: "C", count: 64)
        group.lastActivityDateInterval = Date().timeIntervalSince1970 - 60
        realmManager.add(group)
        let groupKey: String = group.uniqueIdentifier
        let member = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        member.uniqueIdentifier = "\(groupKey):7"
        member.chatUniqueIdentifier = groupKey
        member.peerId = 7
        member.peerName = "Chen"
        member.peerPublicKeyHex = String(repeating: "d", count: 64)
        realmManager.add(member)
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Salam to all"
        text.isDelivered = true
        text.groupSenderPubkey = String(repeating: "d", count: 64)
        text.groupPeerName = "Chen"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = groupKey
        message.dateInterval = Date().timeIntervalSince1970 - 30
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = 7
        message.messageText = text
        realmManager.add(message)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "no scene to show the list in")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)

        self.directory = directory
        self.realmManager = realmManager
        self.objects = CountingObjects(realm: realm)
        self.chats = OCTSubmanagerChatsMock(realm: realm)
        self.window = window
        self.amina = amina.friend
        self.aminaChat = amina.chat
        self.aminaFirst = aminaFirst
        self.bilalChat = bilal.chat
        self.group = group
        self.member = member
        groups.realm = realm
    }

    /// The list over the profile, in the window, so that what the database tells of builds it.
    func start() {
        let holder = UIViewController()
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        holder.view.addSubview(table)
        window.rootViewController = holder
        window.isHidden = false
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        list.delegate = builds
        self.list = list
    }

    func end() {
        window.isHidden = true
        list = nil
        try? FileManager.default.removeItem(at: directory)
    }

    func forgetCounts() {
        objects.unreadReads = [:]
        groups.privateReads = [:]
        builds.count = 0
    }

    /// How many times the list made the unread count of `chat` since the counts were last forgotten: a group's begins
    /// with its private messages, a person's is the read of their messages after the read date.
    func counts(of chat: OCTChat) -> Int {
        let id: String = chat.uniqueIdentifier
        return chat.isGroup ? groups.privateReads[id] ?? 0 : objects.unreadReads[id] ?? 0
    }

    func entry(_ chat: OCTChat) -> AirEntry? {
        let id: String = chat.uniqueIdentifier
        for section in list?.snapshot.sections ?? [] {
            for item in section.items {
                if case .entry(let entry) = item, entry.id == id {
                    return entry
                }
            }
        }
        return nil
    }

    func cards() -> [AirRequest] {
        return (list?.snapshot.sections ?? []).flatMap { $0.items }.compactMap { item -> AirRequest? in
            if case .request(let request) = item {
                return request
            }
            return nil
        }
    }

    func card(_ id: String) -> AirRequest? {
        return cards().first { $0.id == id }
    }

    /// A text from `friend`, as objcTox stores one.
    func receive(_ words: String, from friend: OCTFriend, in chat: OCTChat) throws {
        try StormWorld.receive(words, from: friend, in: chat, realmManager)
    }

    /// A private text of the member in the group, as objcTox stores one: the group's chat stays as it was.
    func receivePrivately(_ words: String, in group: OCTChat) throws {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.groupPeerName = "Chen"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = group.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.groupSenderPeerId = 7
        message.groupPrivateMessage = true
        message.groupPrivatePeerId = 7
        message.messageText = text
        realmManager.add(message)
    }

    /// A request from `key`, as objcTox stores one; its id.
    func request(from key: String, saying words: String) throws -> String {
        let request = try GroupTestBed.appClass("OCTFriendRequest", as: OCTFriendRequest.Type.self).init()
        request.publicKey = key
        request.message = words
        request.dateInterval = Date().timeIntervalSince1970
        realmManager.add(request)
        return request.uniqueIdentifier
    }

    /// The key of the n-th one to ask, none a contact's.
    static func key(_ index: Int) -> String {
        return String(format: "E%063lX", index)
    }

    private static func contact(_ name: String, key: String,
                                _ realmManager: OCTRealmManager) throws -> (friend: OCTFriend, chat: OCTChat) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = name
        friend.publicKey = key
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        return (friend, chat)
    }

    @discardableResult
    private static func receive(_ words: String, from friend: OCTFriend, in chat: OCTChat,
                                _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: words, type: .normal, chat: chat, sender: friend,
                                                     messageId: 0, msgv3HashHex: nil, sentPush: false, tssent: 0,
                                                     tsrcvd: 0))
    }
}

/// The profile's objects as OCTSubmanagerObjectsMock hands them over, with the reads of each chat's unread count
/// (ChatListContent.unreadCount) counted.
private final class CountingObjects: OCTSubmanagerObjectsMock {
    var unreadReads: [String: Int] = [:]

    override func objects(for type: OCTFetchRequestType, predicate: NSPredicate!) -> RLMResults<AnyObject>! {
        if type == .messageAbstract, let predicate = predicate, let chat = CountingObjects.unreadChat(of: predicate) {
            unreadReads[chat, default: 0] += 1
        }
        return super.objects(for: type, predicate: predicate)
    }

    /// The chat a read of an unread count is of: `chatUniqueIdentifier == "<chat>" AND dateInterval > <read date>`, or
    /// LIKE for ==, as ChatListContent.namesByLike names a large chat.
    private static func unreadChat(of predicate: NSPredicate) -> String? {
        let format = predicate.predicateFormat
        let heads = ["chatUniqueIdentifier == \"", "chatUniqueIdentifier LIKE \""]
        guard let head = heads.first(where: { format.hasPrefix($0) }),
              let tail = format.range(of: "\" AND dateInterval > ") else {
            return nil
        }
        return String(format[format.index(format.startIndex, offsetBy: head.count) ..< tail.lowerBound])
    }
}

/// The groups with the private messages each holds unread as the test says, the reads of them counted.
private final class CountingGroups: OCTSubmanagerGroupsMock {
    var privateUnread: [String: Int32] = [:]
    var privateReads: [String: Int] = [:]

    override func totalUnreadPrivateMessageCount(for chat: OCTChat!) -> Int32 {
        let id: String = chat.uniqueIdentifier
        privateReads[id, default: 0] += 1
        return privateUnread[id] ?? 0
    }
}

/// How many times the list was built (airListDidUpdate).
private final class BuildCount: AirListDataSourceDelegate {
    var count = 0

    func airList(_ list: AirListDataSource, didSelectChat chat: OCTChat) {
    }

    func airList(_ list: AirListDataSource, didRequestGroupInfo chat: OCTChat) {
    }

    func airList(_ list: AirListDataSource, didRequestPersonInfo chat: OCTChat) {
    }

    func airList(_ list: AirListDataSource, didRequestNewGroupWith friend: OCTFriend) {
    }

    func airList(_ list: AirListDataSource, present controller: UIViewController) {
    }

    func airListDidUpdate(_ list: AirListDataSource) {
        count += 1
    }

    func airListSelectionDidChange(_ list: AirListDataSource) {
    }

    func airList(_ list: AirListDataSource, didRequestSelectionStartingAt indexPath: IndexPath) {
    }
}
