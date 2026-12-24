// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): which rows of a change of the messages the notifications look at. The coordinator heard every
 message sorted by date, the whole history sorted again at each write, and read the rows of a change a turn later, when
 the profile may have moved on and their places were another row's. Now it hears every message unsorted, reads the rows
 a change inserted in Realm's own call, and takes as new those dated after the newest message it knew before the change
 (NotificationCoordinator.freshRows): the moment it began to listen, then the newest row a change inserted. A live row
 is dated when it came, in objcTox as here (a late text of a group, MSG-35, too: its 02 69 only sets tssent); a synced
 row, our own text relayed back or one restored has an older date.

 The tests' own profile in a folder of its own, objcTox's classes as the app has them (GroupTestBed.appClass), and the
 coordinator over it as the app makes it, at the level Off: a change still picks the row it tells of (messagesHeard),
 and nothing is shown or rung. The level is set through the raw key of the app's defaults and put back afterwards, as
 NotifyLevelTests does.
 */
final class NotificationFreshRowsTests: XCTestCase {
    private static let levelKey = "user-info/notification-level"
    private var keptLevel: Any?
    private var folder: URL?
    /// What the coordinator reads, kept by the test: the coordinator holds it weakly, as the app's manager keeps its own.
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?
    private var notifications: NotificationCoordinator?
    private var friend: OCTFriend?
    private var chat: OCTChat?
    /// What the coordinator made of each change of the messages, in order.
    private var heard: [NotificationCoordinator.MessagesHeard] = []

    override func setUp() {
        super.setUp()
        keptLevel = UserDefaults.standard.object(forKey: NotificationFreshRowsTests.levelKey)
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: NotificationFreshRowsTests.levelKey)
    }

    override func tearDown() {
        notifications?.messagesHeard = nil
        notifications = nil
        heard = []
        chat = nil
        friend = nil
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        if let level = keptLevel {
            UserDefaults.standard.set(level, forKey: NotificationFreshRowsTests.levelKey)
        } else {
            UserDefaults.standard.removeObject(forKey: NotificationFreshRowsTests.levelKey)
        }
        super.tearDown()
    }

    // MARK: The rule

    /// N1: the new rows of a change, newest first by their dates, on a tie in the order the change lists them: only
    /// those newer than the newest known, not one of its date; none of none, none of older ones only.
    func testTheNewRowsOfAChangeAreThoseNewerThanTheNewestKnownNewestFirst() {
        let known: TimeInterval = 1_000
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [1_001, 1_003, 1_002], after: known), [1, 2, 0])
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [1_002, 1_005, 1_002], after: known), [1, 0, 2],
                       "a tie in the order the change lists the rows")
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [known, known + 0.001], after: known), [1],
                       "a row of the date of the newest known is not newer than it")
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [], after: known), [])
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [999, 1, 0], after: known), [], "older rows only")
        XCTAssertEqual(NotificationCoordinator.newestFirst([5, 9, 5, 7]), [1, 3, 0, 2])
    }

    // MARK: The coordinator

    /// N2: two writes, one after the other, before the main loop turns: each change tells of its own row. Read a turn
    /// later in every message sorted by date, the first change took the row of the second, the newest by then, and the
    /// second took it again.
    func testEachChangeTellsOfItsOwnRowWhenTwoComeBeforeATurn() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let first = try write(incoming("first", at: start + 10))
        let second = try write(incoming("second", at: start + 20))
        let changes = try hear(2)
        XCTAssertEqual(changes.map { $0.notified?.uniqueIdentifier }, [first, second])
        XCTAssertEqual(changes.map { $0.fresh.map { $0.uniqueIdentifier } }, [[first], [second]])
    }

    /// N3: a row of the first change dated before the coordinator began to listen, a synced row or one restored, is not
    /// new and tells of nothing, though nothing stored stood over it; a push wake still hears of it (inserted).
    func testARowOlderThanTheStartIsNotNewThoughNothingIsStored() throws {
        let start = Date().timeIntervalSince1970
        try makeCoordinator()
        let old = try write(incoming("an hour ago", at: start - 3_600))
        let change = try XCTUnwrap(hear(1).first)
        XCTAssertEqual(change.inserted.map { $0.uniqueIdentifier }, [old])
        XCTAssertTrue(change.fresh.isEmpty, "a row older than the start was taken for new")
        XCTAssertNil(change.notified)
    }

    /// N4: the newest known moves on with each change: a row dated after the start but before the newest row of an
    /// earlier change is not new.
    func testTheNewestKnownMovesOnWithTheRowsOfAChange() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let newer = try write(incoming("newer", at: start + 100))
        let between = try write(incoming("between", at: start + 50))
        let changes = try hear(2)
        XCTAssertEqual(changes.map { $0.notified?.uniqueIdentifier }, [newer, nil])
        XCTAssertEqual(changes.last?.inserted.map { $0.uniqueIdentifier }, [between])
        XCTAssertEqual(changes.last?.fresh.count, 0, "a row older than one heard before was taken for new")
    }

    /// N5: two new rows in one change: the newer tells, though the change lists the older first.
    func testOfTwoNewRowsInOneChangeTheNewerTells() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let ids = try write([incoming("older", at: start + 10), incoming("newer", at: start + 20)])
        let change = try XCTUnwrap(hear(1).first)
        XCTAssertEqual(change.fresh.map { $0.uniqueIdentifier }, [ids[1], ids[0]])
        XCTAssertEqual(change.notified?.uniqueIdentifier, ids[1])
    }

    /// N6: a row of ours with an old date, our own text relayed back or one restored, is not new, and still ours: the
    /// retries of the delivery watchdog start over (MessageDeliveryWatchdog.noteOutgoing) for every row a change
    /// inserted, new or not.
    func testARowOfOursWithAnOldDateIsStillOurs() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let ours = try write(outgoing("relayed back", at: start - 600))
        let change = try XCTUnwrap(hear(1).first)
        XCTAssertTrue(change.anyOutgoing, "a row of ours with an old date was not taken for ours")
        XCTAssertEqual(change.inserted.map { $0.uniqueIdentifier }, [ours])
        XCTAssertNil(change.notified)
    }

    // MARK: The bed

    /// A profile of the test's own with a contact and its chat, and the coordinator over it, past the first call of
    /// each of its observers.
    private func makeCoordinator() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("fresh-rows-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "C3", count: 28) + "CCCC0003"
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.friend = friend
        chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.objects = objects
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.messagesHeard = { [weak self] change in
            self?.heard.append(change)
        }
        self.notifications = notifications
        settle(0.3)
    }

    /// A text of the contact, dated `date`, not yet written.
    private func incoming(_ words: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let message = try row(words, at: date)
        message.senderUniqueIdentifier = try XCTUnwrap(friend).uniqueIdentifier
        return message
    }

    /// A text of ours, dated `date`, not yet written.
    private func outgoing(_ words: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        return try row(words, at: date)
    }

    private func row(_ words: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageText = text
        return message
    }

    /// The messages in one write of the main thread, in their order; their ids come back.
    private func write(_ messages: [OCTMessageAbstract]) throws -> [String] {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let ids = messages.map { $0.uniqueIdentifier ?? "" }
        realm.beginWriteTransaction()
        for message in messages {
            realm.add(message)
        }
        try realm.commitWriteTransaction()
        return ids
    }

    private func write(_ message: OCTMessageAbstract) throws -> String {
        return try write([message])[0]
    }

    /// The changes the coordinator made something of, once `count` have come (within 10 s) and nothing more in 0.3 s.
    private func hear(_ count: Int, file: StaticString = #filePath, line: UInt = #line) throws
        -> [NotificationCoordinator.MessagesHeard] {
        let started = CACurrentMediaTime()
        while heard.count < count && CACurrentMediaTime() - started < 10 {
            settle(0.05)
        }
        settle(0.3)
        XCTAssertEqual(heard.count, count, "the changes of the messages the coordinator heard", file: file, line: line)
        return heard
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}
