// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P3): the delivery watchdog's retries, which now come on a backoff and when our node comes
 online, a push wakes the app or it comes to the front, go to the friends known to take msgV3 alone. Their client keeps
 a text it already has once, by its hash; a client without msgV3 (the desktop) would show a text sent again twice, and
 keeps the retries it had before: when it comes online, and the retry once a bootstrap has found the network.
 */
final class DeliveryWatchdogMsgV3Tests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chats: OCTSubmanagerChats?
    private var files: WatchdogFilesSpy?
    private var kept: [AnyObject] = []

    /// Friend 5 sends msgV3 (Android, iOS); friend 6 does not (the desktop); friend 7 sends it and is offline.
    private let msgV3Key = String(repeating: "A1", count: 32)
    private let plainKey = String(repeating: "B2", count: 32)
    private let offlineKey = String(repeating: "C3", count: 32)

    override func setUp() {
        super.setUp()
        do {
            try makeProfile()
        }
        catch {
            XCTFail("no profile to retry from: \(error)")
        }
    }

    override func tearDown() {
        if let queue = sendQueue() {
            queue.cancelAllOperations()
            queue.isSuspended = false
        }
        MessageDeliveryWatchdog.shared.stop()
        chats = nil
        files = nil
        realmManager = nil
        kept = []
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testTheWatchdogRetriesTheTextsOfTheFriendWithMsgV3Alone() throws {
        try XCTUnwrap(chats).tickDeliveryWatchdogForMsgV3Friends()

        XCTAssertEqual(queuedFriendNumbers(), [5], "a text went again to a friend without msgV3, or not to the one with it")
    }

    func testTheWatchdogRetriesTheFilesOfTheFriendWithMsgV3Alone() throws {
        try XCTUnwrap(chats).tickDeliveryWatchdogForMsgV3Friends()

        XCTAssertEqual(try XCTUnwrap(files).calls, ["files of \(msgV3Key)"])
    }

    func testTheRetryAfterABootstrapStillGoesToEveryConnectedFriend() throws {
        try XCTUnwrap(chats).tickDeliveryWatchdog()

        XCTAssertEqual(queuedFriendNumbers().sorted(), [5, 6])
        XCTAssertEqual(try XCTUnwrap(files).calls, ["every online friend", "every online friend"])
    }

    func testTheAppsWatchdogAsksForTheMsgV3RetryAlone() throws {
        let manager = WatchdogManager(realm: try XCTUnwrap(realmManager).realm)
        MessageDeliveryWatchdog.shared.bind(toxManager: manager)

        MessageDeliveryWatchdog.shared.retryNow()

        XCTAssertEqual(manager.chatsSpy.calls, ["msgV3 friends"])
        XCTAssertEqual(manager.filesSpy.calls, [], "the watchdog retried the files of every online friend")
        XCTAssertEqual(manager.groupsSpy.flushes, 1)
    }

    // MARK: - Helpers

    private func sendQueue() -> OperationQueue? {
        return (chats as? NSObject)?.value(forKey: "sendMessageQueue") as? OperationQueue
    }

    private func queuedFriendNumbers() -> [Int] {
        return (sendQueue()?.operations ?? []).compactMap { ($0.value(forKey: "friendNumber") as? NSNumber)?.intValue }
    }

    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("watchdog-msgv3-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        self.realmManager = realmManager

        try addFriend(key: msgV3Key, number: 5, msgV3: true, connected: true, hash: String(format: "%064X", 1))
        try addFriend(key: plainKey, number: 6, msgV3: false, connected: true, hash: nil)
        try addFriend(key: offlineKey, number: 7, msgV3: true, connected: false, hash: String(format: "%064X", 2))

        let files = WatchdogFilesSpy()
        let tox = WatchdogTox(friendNumbers: [msgV3Key: 5, plainKey: 6, offlineKey: 7])
        let dataSource = WatchdogDataSource(tox: tox, realmManager: realmManager, files: files)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [dataSource, chats]
        self.files = files
        self.chats = try XCTUnwrap(chats as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl is no chats submanager")
        // Held, so that what was queued can be counted before it runs.
        sendQueue()?.isSuspended = true
    }

    /// A friend with one text of ours that is not delivered yet.
    private func addFriend(key: String, number: OCTToxFriendNumber, msgV3: Bool, connected: Bool, hash: String?) throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Friend \(number)"
        friend.publicKey = key
        friend.capabilities2 = ""
        friend.friendNumber = number
        friend.msgv3Capability = msgV3
        friend.isConnected = connected
        friend.connectionStatus = connected ? .UDP : .none
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))

        let message = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: chat, sender: nil,
                                                            messageId: 1, msgv3HashHex: hash, sentPush: false, tssent: 0,
                                                            tsrcvd: 0))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.messageText?.isDelivered = false
        try realm.commitWriteTransaction()
    }

    /// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
    /// (OwnCaptionOrderTests): every objcTox object of the test is made from the class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// Stands in for OCTTox: the friends of the test by key; nothing is sent (the send queue is held, and no deletion,
/// reaction or edit waits).
private final class WatchdogTox: NSObject {
    private let friendNumbers: [String: OCTToxFriendNumber]

    init(friendNumbers: [String: OCTToxFriendNumber]) {
        self.friendNumbers = friendNumbers
        super.init()
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return friendNumbers[publicKey] ?? kOCTToxFriendNumberFailure
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        return false
    }
}

/// Records which files objcTox asks to go again.
private final class WatchdogFilesSpy: NSObject {
    private(set) var calls: [String] = []

    @objc func resendPendingOutgoingFilesToAllOnlineFriends() {
        calls.append("every online friend")
    }

    @objc(resendPendingOutgoingFilesToFriend:)
    func resendPendingOutgoingFiles(to friend: NSObject) {
        calls.append("files of \(friend.value(forKey: "publicKey") as? String ?? "?")")
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while the watchdog retries.
private final class WatchdogDataSource: NSObject {
    private let tox: WatchdogTox
    private let realmManager: OCTRealmManager
    private let files: WatchdogFilesSpy
    private let notificationCenter = NotificationCenter()

    init(tox: WatchdogTox, realmManager: OCTRealmManager, files: WatchdogFilesSpy) {
        self.tox = tox
        self.realmManager = realmManager
        self.files = files
        super.init()
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetFiles() -> NSObject {
        return files
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

private final class WatchdogChatsSpy: OCTSubmanagerChatsMock {
    private(set) var calls: [String] = []

    override func tickDeliveryWatchdog() {
        calls.append("every connected friend")
    }

    override func tickDeliveryWatchdogForMsgV3Friends() {
        calls.append("msgV3 friends")
    }
}

private final class WatchdogFilesMockSpy: OCTSubmanagerFilesMock {
    private(set) var calls: [String] = []

    override func resendPendingOutgoingFilesToAllOnlineFriends() {
        calls.append("every online friend")
    }

    override func resendPendingOutgoingFiles(to friend: OCTFriend) {
        calls.append("one friend")
    }
}

private final class WatchdogGroupsSpy: OCTSubmanagerGroupsMock {
    private(set) var flushes = 0

    override func flushAllPendingGroupMessagesIfNeeded() {
        flushes += 1
    }
}

/// The manager the app's watchdog is bound to: only its chats, files and groups are asked anything.
private final class WatchdogManager: NSObject, OCTManager {
    let chatsSpy = WatchdogChatsSpy()
    let filesSpy = WatchdogFilesMockSpy()
    let groupsSpy = WatchdogGroupsSpy()

    let bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    let calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    let friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    let user: OCTSubmanagerUser = OCTSubmanagerUserMock()
    let objects: OCTSubmanagerObjects

    init(realm: RLMRealm) {
        objects = OCTSubmanagerObjectsMock(realm: realm)
        super.init()
    }

    var chats: OCTSubmanagerChats {
        return chatsSpy
    }

    var files: OCTSubmanagerFiles {
        return filesSpy
    }

    var groups: OCTSubmanagerGroups {
        return groupsSpy
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        throw NSError(domain: "DeliveryWatchdogMsgV3Tests", code: 1, userInfo: nil)
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {
    }

    func holdToxcorePace() {
    }
}
