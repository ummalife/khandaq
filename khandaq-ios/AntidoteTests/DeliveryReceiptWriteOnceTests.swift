// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): a delivery receipt for a text delivered before writes nothing. The receipts of msgV3
 (tox:friendHighLevelACK:friendNumber:msgv3HashHex:sendTimestamp:) and the low level receipts of a friend without msgV3
 (tox:messageDelivered:friendNumber:) wrote the text's isDelivered at every receipt, each row in a write transaction
 of its own; a receipt now writes the rows it delivers alone. The write transactions are counted as RealmWrites counts
 them.
 */
final class DeliveryReceiptWriteOnceTests: XCTestCase {
    private static let keys = ["KQSeenMoments", "KQDeliveredMoments"]
    private let friendKey = String(repeating: "C4", count: 32)
    private var stored: [String: Any] = [:]
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chat: OCTChat?
    /// The submanager as toxcore hands it the receipts.
    private var receiver: OCTSubmanagerChatsImpl?
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?

    override func setUpWithError() throws {
        try super.setUpWithError()
        for key in DeliveryReceiptWriteOnceTests.keys {
            stored[key] = UserDefaults.standard.object(forKey: key)
        }
        try makeProfile()
    }

    override func tearDown() {
        writes?.remove()
        writes = nil
        receiver = nil
        kept = []
        chat = nil
        realmManager = nil
        for key in DeliveryReceiptWriteOnceTests.keys {
            UserDefaults.standard.set(stored[key], forKey: key)
        }
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    /// A receipt of msgV3 writes the text it delivers once; the same receipt again writes nothing.
    func testAReceiptAgainWritesNothing() throws {
        let message = try storeOwnText(hash: hash(1), messageId: 1)
        let writes = try counting()

        try delivered(hash(1))
        XCTAssertEqual(writes.count, 1, "the receipt did not write the text it delivered, once")
        XCTAssertEqual(message.messageText?.isDelivered, true)

        writes.count = 0
        try delivered(hash(1))
        try delivered(hash(1))
        XCTAssertEqual(writes.count, 0, "a receipt for a text delivered before wrote it again")
        XCTAssertEqual(message.messageText?.isDelivered, true)
    }

    /// Of two rows of one hash (a text sent again), a receipt writes the one still waiting alone, and nothing once
    /// both are delivered.
    func testAReceiptWritesTheRowOfItsHashStillWaitingAlone() throws {
        let first = try storeOwnText(hash: hash(2), messageId: 2, sentAt: 1_000, delivered: true)
        let second = try storeOwnText(hash: hash(2), messageId: 3, sentAt: 1_010)
        let writes = try counting()

        try delivered(hash(2))
        XCTAssertEqual(writes.count, 1, "the receipt wrote the row delivered before, or not the row waiting")
        XCTAssertEqual(first.messageText?.isDelivered, true)
        XCTAssertEqual(second.messageText?.isDelivered, true)

        writes.count = 0
        try delivered(hash(2))
        XCTAssertEqual(writes.count, 0, "a receipt for rows delivered before wrote them again")
    }

    /// A friend without msgV3: the low level receipt writes the text once, and nothing when it comes again.
    func testALowLevelReceiptAgainWritesNothing() throws {
        let message = try storeOwnText(hash: hash(3), messageId: 7)
        let writes = try counting()

        try XCTUnwrap(receiver).tox(nil, messageDelivered: 7, friendNumber: 5)
        XCTAssertEqual(writes.count, 1, "the low level receipt did not write the text it delivered, once")
        XCTAssertEqual(message.messageText?.isDelivered, true)

        writes.count = 0
        try XCTUnwrap(receiver).tox(nil, messageDelivered: 7, friendNumber: 5)
        XCTAssertEqual(writes.count, 0, "a low level receipt for a text delivered before wrote it again")
        XCTAssertEqual(message.messageText?.isDelivered, true)
    }

    // MARK: - Helpers

    private func hash(_ index: Int) -> String {
        return String(format: "%064X", index)
    }

    /// The write transactions of every profile from now on.
    private func counting() throws -> RealmWrites {
        let writes = try XCTUnwrap(RealmWrites(), "no write transaction to count")
        self.writes = writes
        return writes
    }

    /// The friend's delivery receipt of our text with `hash` (msgV3), as toxcore hands it.
    private func delivered(_ hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendHighLevelACK: "", friendNumber: 5, msgv3HashHex: hash, sendTimestamp: 0)
    }

    private func write(_ body: () throws -> Void) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        try body()
        try realm.commitWriteTransaction()
    }

    private func storeOwnText(hash: String, messageId: OCTToxMessageId, sentAt: TimeInterval = 1_000,
                              delivered: Bool = false) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let message = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: try XCTUnwrap(chat),
                                                            sender: nil, messageId: messageId, msgv3HashHex: hash,
                                                            sentPush: false, tssent: 0, tsrcvd: 0))
        try write {
            message.dateInterval = sentAt
            message.sortTimestamp = sentAt
            message.messageText?.isDelivered = delivered
        }
        return message
    }

    /// A profile of the test's own with friend 5, who has no msgV3, made from the app's classes.
    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("receipt-writes-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.realmManager = realmManager

        let tox = ReceiptTox(friendKey: friendKey)
        let dataSource = ReceiptDataSource(tox: tox, realmManager: realmManager)
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, chats]
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        self.receiver = unsafeBitCast(chats as AnyObject, to: OCTSubmanagerChatsImpl.self)
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test.
private final class ReceiptTox: NSObject {
    private let friendKey: String

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == 5 ? friendKey : nil
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it takes a receipt.
private final class ReceiptDataSource: NSObject {
    private let tox: ReceiptTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: ReceiptTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}
