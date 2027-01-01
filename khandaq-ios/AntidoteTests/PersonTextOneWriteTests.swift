// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): a text of a person goes in with its chat's last message and time in one write transaction. objcTox
 added the text in one and wrote the chat's last message and time in a second, which a text of theirs waited for. A
 text of ours and a file still write their chat in a transaction of its own, and a delivery receipt writes as before.
 The write transactions are counted as RealmWrites counts them; a text of theirs is counted as toxcore hands it over
 and objcTox stores it, before an open chat marks it read.
 */
final class PersonTextOneWriteTests: XCTestCase {
    private static let keys = ["KQSeenMoments", "KQDeliveredMoments"]
    private let friendKey = String(repeating: "D5", count: 32)
    private var stored: [String: Any] = [:]
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var friend: OCTFriend?
    private var chat: OCTChat?
    /// The submanager as toxcore hands it a text and a receipt.
    private var receiver: OCTSubmanagerChatsImpl?
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?

    override func setUpWithError() throws {
        try super.setUpWithError()
        for key in PersonTextOneWriteTests.keys {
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
        friend = nil
        realmManager = nil
        for key in PersonTextOneWriteTests.keys {
            UserDefaults.standard.set(stored[key], forKey: key)
        }
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    /// Each text of the person is one write: the text, and its chat's last message and time with it.
    func testATextOfThePersonIsOneWrite() throws {
        let chat = try XCTUnwrap(self.chat)
        let writes = try counting()

        try received("Salam", hash: hash(1))
        XCTAssertEqual(writes.count, 1, "a text of the person and its chat did not go in in one write")
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the keys it takes, so that a preview
        // of it that comes later puts nothing, went in with it.
        let realmManager = try XCTUnwrap(self.realmManager)
        XCTAssertNotNil(realmManager.ngcValue(forKey: kOCTPushRowMarkKeyPrefix + OCTPushRows.key(hash: hash(1))),
                        "the key of the text did not go in with it")
        let first = try XCTUnwrap(try text("Salam"), "the text of the person is not in the chat")
        XCTAssertEqual(first.senderUniqueIdentifier, try XCTUnwrap(friend).uniqueIdentifier)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, first.uniqueIdentifier,
                       "the chat's last message is not the text")
        XCTAssertEqual(chat.lastActivityDateInterval, first.dateInterval, "the chat's time is not the text's")

        writes.count = 0
        try received("How are you?", hash: hash(2))
        XCTAssertEqual(writes.count, 1, "a second text of the person and its chat did not go in in one write")
        let second = try XCTUnwrap(try text("How are you?"), "the second text of the person is not in the chat")
        XCTAssertEqual(try texts().count, 2)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, second.uniqueIdentifier,
                       "the chat's last message is not the second text")
        XCTAssertEqual(chat.lastActivityDateInterval, second.dateInterval, "the chat's time is not the second text's")
    }

    /// Texts of the person one after another, as a chat that talks gets them: a write each. The time a text takes to
    /// be stored is printed, to set against the two writes each took before.
    func testTextsOfThePersonOneAfterAnotherAreAWriteEach() throws {
        let chat = try XCTUnwrap(self.chat)
        let count = 200
        let writes = try counting()

        let started = CACurrentMediaTime()
        for index in 0 ..< count {
            try received("Text \(index)", hash: hash(100 + index))
        }
        let seconds = CACurrentMediaTime() - started
        print("T48 ios \(count) texts of a person: \(writes.count) writes, "
              + "\(String(format: "%.2f", seconds * 1000 / Double(count))) ms a text")

        XCTAssertEqual(writes.count, count, "the texts of the person did not go in in a write each")
        XCTAssertEqual(try texts().count, count, "not every text of the person is in the chat")
        XCTAssertEqual(chat.lastMessage?.messageText?.text, "Text \(count - 1)",
                       "the chat's last message is not the person's last text")
    }

    /// A text of ours: the text, then its chat, two writes as before.
    func testATextOfOursIsTwoWritesAsBefore() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let writes = try counting()

        let message = try XCTUnwrap(realmManager.addMessage(withText: "Wa alaykum salam", type: .normal, chat: chat,
                                                            sender: nil, messageId: 1, msgv3HashHex: hash(3),
                                                            sentPush: false, tssent: 0, tsrcvd: 0))
        XCTAssertEqual(writes.count, 2, "a text of ours did not write the text and then its chat")
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, message.uniqueIdentifier)
        XCTAssertEqual(chat.lastActivityDateInterval, message.dateInterval)
    }

    /// A file, of the person's and of ours: the file, then its chat, two writes each as before.
    func testAFileIsTwoWritesAsBefore() throws {
        let chat = try XCTUnwrap(self.chat)
        let writes = try counting()

        let theirs = try storeFile("photo.jpg", from: try XCTUnwrap(friend))
        XCTAssertEqual(writes.count, 2, "a file of the person did not write the file and then its chat")
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, theirs.uniqueIdentifier)

        writes.count = 0
        let ours = try storeFile("plan.pdf", from: nil)
        XCTAssertEqual(writes.count, 2, "a file of ours did not write the file and then its chat")
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, ours.uniqueIdentifier)
    }

    /// A receipt of msgV3 for a text of ours that waits: one write, as before.
    func testAReceiptIsOneWriteAsBefore() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let message = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: try XCTUnwrap(chat),
                                                            sender: nil, messageId: 1, msgv3HashHex: hash(4),
                                                            sentPush: false, tssent: 0, tsrcvd: 0))
        let writes = try counting()

        try XCTUnwrap(receiver).tox(nil, friendHighLevelACK: "", friendNumber: 5, msgv3HashHex: hash(4),
                                    sendTimestamp: 0)
        XCTAssertEqual(writes.count, 1, "the receipt did not write the text it delivered, once")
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

    /// A text of the person (friend 5) with `hash`, as toxcore hands it over.
    private func received(_ words: String, hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendMessage: words, type: .normal, friendNumber: 5, msgv3HashHex: hash,
                                    sendTimestamp: UInt32(Date().timeIntervalSince1970))
    }

    /// The text of the chat with `words`.
    private func text(_ words: String) throws -> OCTMessageAbstract? {
        return try texts().first { $0.messageText?.text == words }
    }

    /// The texts of the chat, in the order they came.
    private func texts() throws -> [OCTMessageAbstract] {
        let chat = try XCTUnwrap(self.chat)
        let found = try XCTUnwrap(try XCTUnwrap(realmManager).objects(
            with: try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self),
            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText != nil", chat.uniqueIdentifier)))
        let rows = (0 ..< found.count).map {
            unsafeBitCast(found.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
        }
        return rows.sorted { $0.dateInterval < $1.dateInterval }
    }

    private func storeFile(_ name: String, from sender: OCTFriend?) throws -> OCTMessageAbstract {
        let path = try XCTUnwrap(directory).appendingPathComponent("\(UUID().uuidString)-\(name)").path
        return try XCTUnwrap(try XCTUnwrap(realmManager).addMessage(withFileNumber: 0, fileType: .ready, fileSize: 3,
                                                                    fileName: name, filePath: path, fileUTI: nil,
                                                                    chat: try XCTUnwrap(chat), sender: sender))
    }

    /// A profile of the test's own with friend 5, who has no msgV3, made from the app's classes.
    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-text-writes-\(UUID().uuidString)", isDirectory: true)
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
        self.friend = friend
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.realmManager = realmManager

        let tox = PersonTox(friendKey: friendKey)
        let dataSource = PersonDataSource(tox: tox, realmManager: realmManager, friends: PersonFriends(friend: friend))
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, chats]
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        self.receiver = unsafeBitCast(chats as AnyObject, to: OCTSubmanagerChatsImpl.self)
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test.
private final class PersonTox: NSObject {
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

/// Stands in for objcTox's friends submanager: a text that comes is from the friend of the test.
private final class PersonFriends: NSObject {
    private let friend: OCTFriend

    init(friend: OCTFriend) {
        self.friend = friend
        super.init()
    }

    @objc(ensureFriendForFriendNumber:)
    func ensureFriend(forFriendNumber number: OCTToxFriendNumber) -> OCTFriend? {
        return number == 5 ? friend : nil
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it stores a text that came and takes a receipt.
private final class PersonDataSource: NSObject {
    private let tox: PersonTox
    private let realmManager: OCTRealmManager
    private let friends: PersonFriends
    private let notificationCenter = NotificationCenter()

    init(tox: PersonTox, realmManager: OCTRealmManager, friends: PersonFriends) {
        self.tox = tox
        self.realmManager = realmManager
        self.friends = friends
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetFriends() -> NSObject {
        return friends
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}
