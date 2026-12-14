// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (NOT-03, docs/WAKE.md W1 and W6): what a profile reads for its wakes from its own Realm
 (OCTSubmanagerChatsImpl wakeFactsWithKeys:) and Wait and call by its chat, over a Realm of the test's own in a folder
 of its own: the newest text of ours that waits in each chat with one friend and never a group's texts, a contact of
 Wait and call without a text, and nothing read of a chat or a contact Realm deleted (a contact removed while the wait
 went on). The objects are objcTox's of the app (GroupTestBed.appClass); the facts and the service are read by key.
 */
final class WakeFactsTests: XCTestCase {
    private static let t0: Int64 = 1_765_700_000_000
    private static let address = "https://push.khandaq.org/wake?r=0123456789abcdef0123456789abcdef"
        + "&cap=Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0"
    private static let phoneKey = String(repeating: "A1", count: 32)
    private static let otherKey = String(repeating: "B2", count: 32)
    private static let nobodyKey = String(repeating: "C3", count: 32)
    private static let hash = String(repeating: "AB", count: 32)

    /// What the chats submanager asks of OCTManager here: the Realm for its facts, and the notification center its
    /// dealloc leaves.
    private final class FactsDataSource: NSObject {
        private let realmManager: OCTRealmManager
        private let notificationCenter = NotificationCenter()

        init(realmManager: OCTRealmManager) {
            self.realmManager = realmManager
            super.init()
        }

        @objc func managerGetRealmManager() -> OCTRealmManager {
            return realmManager
        }

        @objc func managerGetNotificationCenter() -> NotificationCenter {
            return notificationCenter
        }
    }

    private var directory: URL?
    private var realmManager: OCTRealmManager!
    private var chats: OCTSubmanagerChatsImpl!
    // The data source is weak: the test keeps it.
    private var dataSource: FactsDataSource?

    override func setUpWithError() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("wake-facts-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("wake.realm"), encryptionKey: nil))
        let dataSource = FactsDataSource(realmManager: realmManager)
        chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
    }

    override func tearDownWithError() throws {
        chats = nil
        realmManager = nil
        dataSource = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
    }

    func testTheFactsAreTheNewestTextOfOursInEachChatWithOneFriend() throws {
        let phone = try friend(Self.phoneKey, number: 1, address: Self.address)
        _ = try friend(Self.otherKey, number: 2, address: nil)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: phone))
        try text("older", in: chat, from: nil, at: Self.t0, delivered: false)
        try text("the newest of ours", in: chat, from: nil, at: Self.t0 + 2_000, delivered: false, hash: Self.hash)
        try text("delivered", in: chat, from: nil, at: Self.t0 + 3_000, delivered: true)
        try text("theirs", in: chat, from: phone, at: Self.t0 + 4_000, delivered: false)
        // A member's text in a group, as objcTox stores one: no sender, not delivered, newer than all of these.
        let group = try groupChat()
        try text("a member's", in: group, from: nil, at: Self.t0 + 5_000, delivered: false)

        let read = facts([Self.otherKey, Self.nobodyKey])
        XCTAssertEqual(Set(read.keys), [Self.phoneKey, Self.otherKey], "a key of nobody is no contact")
        let phoneFact = try XCTUnwrap(read[Self.phoneKey])
        XCTAssertEqual((phoneFact["waitingSince"] as? NSNumber)?.int64Value, Self.t0 + 2_000)
        XCTAssertEqual(phoneFact["waitingText"] as? String, "the newest of ours")
        XCTAssertEqual(phoneFact["waitingHash"] as? String, Self.hash)
        XCTAssertEqual(phoneFact["address"] as? String, Self.address)
        XCTAssertEqual((phoneFact["online"] as? NSNumber)?.boolValue, false)
        let otherFact = try XCTUnwrap(read[Self.otherKey], "a contact of Wait and call without a text")
        XCTAssertEqual((otherFact["waitingSince"] as? NSNumber)?.int64Value, 0)
        XCTAssertNil(otherFact["waitingText"])
        XCTAssertNil(otherFact["address"])

        // Delivered, the newest waits no more: the one before it is the newest that waits.
        let newest = try XCTUnwrap(try chatMessages(chat).first { $0.messageText?.text == "the newest of ours" })
        realmManager.update(newest, with: { ($0 as AnyObject).setValue(true, forKeyPath: "messageText.isDelivered") })
        XCTAssertEqual((facts([])[Self.phoneKey]?["waitingSince"] as? NSNumber)?.int64Value, Self.t0)
        XCTAssertEqual(facts([])[Self.phoneKey]?["waitingText"] as? String, "older")
    }

    /// A contact removed while Wait and call waited for them: their chat goes with them. Ending the wait, starting one
    /// and the words of the screens read nothing of what Realm deleted (an exception that ended the app).
    func testWaitAndCallReadsNothingOfAContactRealmDeleted() throws {
        let phone = try friend(Self.phoneKey, number: 1, address: Self.address)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: phone))
        chats.startWakingForCall(in: chat)
        let service = chats.wakeService as AnyObject
        XCTAssertEqual((service.value(forKey: "calls") as? NSDictionary)?.allKeys as? [String], [Self.phoneKey])
        XCTAssertTrue(chats.friendHasWakeAddress(phone))

        realmManager.delete(chat)
        realmManager.delete(phone)
        XCTAssertTrue(chat.isInvalidated)
        XCTAssertTrue(phone.isInvalidated)
        chats.stopWakingForCall(in: chat)
        chats.startWakingForCall(in: chat)
        XCTAssertFalse(chats.canWake(phone))
        XCTAssertFalse(chats.friendHasWakeAddress(phone))
        // The wait itself ends at the service's next check, which finds no such contact (WakeServiceTests).
        XCTAssertEqual((service.value(forKey: "calls") as? NSDictionary)?.allKeys as? [String], [Self.phoneKey])
    }

    // MARK: - Helpers

    private func friend(_ key: String, number: OCTToxFriendNumber, address: String?) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Wake Phone"
        friend.publicKey = key
        friend.friendNumber = number
        friend.capabilities2 = ""
        friend.pushToken = address
        realmManager.add(friend)
        return friend
    }

    private func groupChat() throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        realmManager.add(chat)
        return chat
    }

    /// A text as objcTox stores one: ours without a sender, theirs with them.
    private func text(_ text: String, in chat: OCTChat, from sender: OCTFriend?, at ms: Int64, delivered: Bool,
                      hash: String? = nil) throws {
        let body = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        body.isDelivered = delivered
        body.msgv3HashHex = hash
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = body
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = sender?.uniqueIdentifier
        message.dateInterval = TimeInterval(ms) / 1000
        realmManager.add(message)
    }

    /// The rows of a chat, of the app's copy of the class, taken as they are (AutoDeleteEngineTests rows()).
    private func chatMessages(_ chat: OCTChat) throws -> [OCTMessageAbstract] {
        let results = try XCTUnwrap(realmManager.objects(with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
                                                         predicate: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                                                chat.uniqueIdentifier)))
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The facts by contact key, each read by key (they are objcTox's of the app).
    private func facts(_ keys: Set<String>) -> [String: [String: Any]] {
        var out: [String: [String: Any]] = [:]
        for fact in chats.wakeFacts(withKeys: keys) {
            let object = fact as AnyObject
            guard let key = object.value(forKey: "key") as? String else {
                continue
            }
            var fields: [String: Any] = [:]
            for name in ["online", "waitingSince", "waitingText", "waitingHash", "address"] {
                fields[name] = object.value(forKey: name)
            }
            out[key] = fields
        }
        return out
    }
}
