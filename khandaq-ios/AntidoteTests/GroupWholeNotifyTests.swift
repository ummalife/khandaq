// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): what the app tells of the texts of a group a map of a whole takes.
 A text a map holds, and a part of a whole made already, tell of nothing as they come (hear passes them over). The
 notice of a whole (kOCTGroupWholeNoticeNotification, which the bridge of the manager's events passes on) tells of it
 once, as its first part with the words of the whole, when any part would have told of itself; one whose words mention
 us is told of while only mentions are, though no part alone mentions us. A text a map gives back is told of then,
 once: by the notice when hear passed it over, by hear when it had not heard it yet.

 The coordinator over a profile of the test's own and a group's chat in it, as NotificationFreshRowsTests makes one,
 at the level Off, which still picks the row it tells of (messagesHeard, wholeNoticesHeard); the levels and the switch
 of mentions are set through the raw keys of the app's defaults and put back afterwards.
 */
final class GroupWholeNotifyTests: XCTestCase {
    private static let levelKey = "user-info/notification-level"
    private static let mentionsOnlyKey = "user-info/group-mentions-only"
    /// Our key in the group, and Amina's, who writes.
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let aminaKey = String(repeating: "A1B2", count: 16)

    private var keptLevel: Any?
    private var keptMentionsOnly: Any?
    private var folder: URL?
    /// What the coordinator reads, kept by the test: the coordinator holds it weakly, as the app's manager keeps its
    /// own.
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?
    private var notifications: NotificationCoordinator?
    private var chat: OCTChat?
    /// What the coordinator made of each change of the messages and of each notice of the wholes, in order.
    private var heard: [NotificationCoordinator.MessagesHeard] = []
    private var noticesHeard: [NotificationCoordinator.WholeNoticeHeard] = []
    /// The rows a map that waits holds, as the groups submanager says (groupWholeHolds).
    private var held = Set<String>()

    override func setUp() {
        super.setUp()
        keptLevel = UserDefaults.standard.object(forKey: GroupWholeNotifyTests.levelKey)
        keptMentionsOnly = UserDefaults.standard.object(forKey: GroupWholeNotifyTests.mentionsOnlyKey)
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: GroupWholeNotifyTests.levelKey)
        UserDefaults.standard.removeObject(forKey: GroupWholeNotifyTests.mentionsOnlyKey)
    }

    override func tearDown() {
        notifications?.messagesHeard = nil
        notifications?.wholeNoticesHeard = nil
        notifications?.groupWholeHolds = nil
        notifications = nil
        heard = []
        noticesHeard = []
        held = []
        chat = nil
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        for (key, value) in [(GroupWholeNotifyTests.levelKey, keptLevel),
                             (GroupWholeNotifyTests.mentionsOnlyKey, keptMentionsOnly)] {
            if let value = value {
                UserDefaults.standard.set(value, forKey: key)
            } else {
                UserDefaults.standard.removeObject(forKey: key)
            }
        }
        super.tearDown()
    }

    /// A text a map holds and a part of a whole made already, its first too, tell of nothing as they come, though they
    /// are new; a text of its own tells of itself. The app hears the notices of the manager (ToxNotificationBridge).
    func testATextAMapHoldsAndAPartOfAWholeTellOfNothingAsTheyCome() throws {
        XCTAssertTrue(ToxNotificationBridge.names.contains(.octGroupWholeNotice), "the app does not hear the notices")
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let taken = try text("Peace be ", at: start + 10)
        held.insert(taken.uniqueIdentifier ?? "")
        let takenId = try write(taken)
        let first = try text("Salam ", at: start + 20)
        first.groupWholeFirst = first.uniqueIdentifier
        first.groupWholeIndex = 1
        let firstId = try write(first)
        let part = try text("alaykum", at: start + 30)
        part.groupWholeFirst = firstId
        part.groupWholeIndex = 2
        let partId = try write(part)
        let own = try write(try text("How are you?", at: start + 40))

        let changes = try hear(4)
        XCTAssertEqual(changes.map { $0.notified?.uniqueIdentifier }, [nil, nil, nil, own])
        XCTAssertEqual(changes.map { $0.fresh.map { $0.uniqueIdentifier } }, [[takenId], [firstId], [partId], [own]],
                       "a row passed over was not new")
    }

    /// The notice of a whole tells of it once, as its first part, and the notification says the words of the whole.
    func testANoticeOfAWholeTellsOfItsFirstPartWithTheWordsOfTheWhole() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let rows = try ["Peace be ", "upon you ", "all"].enumerated().map {
            try text($0.element, at: start + 10 + Double($0.offset))
        }
        for row in rows {
            held.insert(row.uniqueIdentifier ?? "")
        }
        _ = try write(rows)
        XCTAssertNil(try hear(1).first?.notified, "a text a map holds told of itself")
        try bind(rows, words: "Peace be upon you all")
        held.removeAll()

        notice(rows, whole: true)
        XCTAssertEqual(noticesHeard.count, 1)
        XCTAssertEqual(noticesHeard.first?.notified?.uniqueIdentifier, rows[0].uniqueIdentifier,
                       "the whole was not told of as its first part")
        settle(0.3)
        XCTAssertEqual(heard.count, 1, "the binding of the whole told of something more")

        UserDefaults.standard.set(NotifyLevel.noSender.rawValue, forKey: GroupWholeNotifyTests.levelKey)
        XCTAssertEqual(try XCTUnwrap(notifications).shownObject(message: rows[0]).body, "Peace be upon you all",
                       "the notification does not say the words of the whole")
    }

    /// A text a map gives back is told of once: by the notice when hear passed it over; by hear when the notice came
    /// before hear heard it, the map holding it no more.
    func testATextAMapGivesBackIsToldOfOnce() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let taken = try text("Peace be ", at: start + 10)
        held.insert(taken.uniqueIdentifier ?? "")
        let takenId = try write(taken)
        XCTAssertNil(try hear(1).first?.notified)
        held.removeAll()
        notice([taken], whole: false)
        XCTAssertEqual(noticesHeard.last?.notified?.uniqueIdentifier, takenId, "a text given back was not told of")
        XCTAssertEqual(noticesHeard.last?.whole, false)

        let late = try text("upon you ", at: start + 20)
        let lateId = try write(late)
        notice([late], whole: false)
        XCTAssertNil(noticesHeard.last?.notified, "a text hear had not heard yet was told of by the notice")
        let changes = try hear(2)
        XCTAssertEqual(changes.last?.notified?.uniqueIdentifier, lateId, "hear did not tell of the text given back")

        notice([taken], whole: false)
        XCTAssertNil(noticesHeard.last?.notified, "a text given back was told of twice")
    }

    /// While only mentions are told of, a whole whose words mention us is told of, though no part alone mentions us;
    /// given back, neither part is. The block of the mention runs over the two parts here, which a sender never does
    /// (it keeps the block whole in the first part or leaves it out, docs/LONG-TEXTS.md 7.1): only so do the whole's
    /// words mention us and those of its first part not.
    func testAWholeThatMentionsUsIsToldOfWhileOnlyMentionsAreThoughNoPartAloneDoes() throws {
        UserDefaults.standard.set(true, forKey: GroupWholeNotifyTests.mentionsOnlyKey)
        try makeCoordinator()
        let head = GroupMentionHelper.mentionBlockPrefix + String(Self.selfKey.prefix(32))
        let rest = String(Self.selfKey.suffix(32)) + ":Karim" + GroupMentionHelper.mentionBlockSuffix + "\nSalam Karim"
        let start = Date().timeIntervalSince1970
        let whole = try [text(head, at: start + 10), text(rest, at: start + 11)]
        let alone = try [text(head, at: start + 20), text(rest, at: start + 21)]
        for row in whole + alone {
            held.insert(row.uniqueIdentifier ?? "")
        }
        _ = try write(whole + alone)
        XCTAssertNil(try hear(1).first?.notified)
        try bind(whole, words: head + rest)
        held.removeAll()

        notice(whole, whole: true)
        XCTAssertEqual(noticesHeard.last?.notified?.uniqueIdentifier, whole[0].uniqueIdentifier,
                       "a whole that mentions us was held back")
        notice([alone[0]], whole: false)
        notice([alone[1]], whole: false)
        XCTAssertEqual(noticesHeard.count, 3)
        XCTAssertEqual(noticesHeard.dropFirst().map { $0.notified?.uniqueIdentifier }, [nil, nil],
                       "a part that does not mention us alone was told of")
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): while only mentions are told of, a whole whose
    /// words name us by our handle with no block is told of, though no part alone does: the token runs over the two
    /// parts here.
    func testAWholeWhoseWordsNameUsWithoutABlockIsToldOfWhileOnlyMentionsAre() throws {
        UserDefaults.standard.set(true, forKey: GroupWholeNotifyTests.mentionsOnlyKey)
        try makeCoordinator()
        let head = "Salam @Ka"
        let rest = "rim, look"
        let start = Date().timeIntervalSince1970
        let whole = try [text(head, at: start + 10), text(rest, at: start + 11)]
        let alone = try [text(head, at: start + 20), text(rest, at: start + 21)]
        for row in whole + alone {
            held.insert(row.uniqueIdentifier ?? "")
        }
        _ = try write(whole + alone)
        XCTAssertNil(try hear(1).first?.notified)
        try bind(whole, words: head + rest)
        held.removeAll()

        notice(whole, whole: true)
        XCTAssertEqual(noticesHeard.last?.notified?.uniqueIdentifier, whole[0].uniqueIdentifier,
                       "a whole that names us in its words was held back")
        notice([alone[0]], whole: false)
        notice([alone[1]], whole: false)
        XCTAssertEqual(noticesHeard.count, 3)
        XCTAssertEqual(noticesHeard.dropFirst().map { $0.notified?.uniqueIdentifier }, [nil, nil],
                       "a part that does not name us alone was told of")
    }

    // MARK: - The bed

    /// A profile of the test's own with a group's chat, and the coordinator over it, past the first call of each of its
    /// observers; we are Karim in the group.
    private func makeCoordinator() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("whole-notify-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 0,
                                                               chatIdHex: String(repeating: "6E", count: 32),
                                                               groupName: "Tester 21.11", privacyState: .private))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.objects = objects
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.messagesHeard = { [weak self] change in
            self?.heard.append(change)
        }
        notifications.wholeNoticesHeard = { [weak self] notice in
            self?.noticesHeard.append(notice)
        }
        notifications.groupWholeHolds = { [weak self] message in
            return self?.held.contains(message.uniqueIdentifier ?? "") ?? false
        }
        notifications.groupSelfIdentity = { _ in
            return (key: GroupWholeNotifyTests.selfKey, name: "Karim")
        }
        self.notifications = notifications
        settle(0.3)
    }

    /// A text of Amina to the group, dated `date`, not yet written.
    private func text(_ words: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = words
        text.groupPeerName = "Amina"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 9
        message.groupPrivatePeerPubkey = Self.aminaKey.lowercased()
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

    /// The rows one whole, as the profile binds them: each its first and its place, the first the words.
    private func bind(_ rows: [OCTMessageAbstract], words: String) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        for (place, row) in rows.enumerated() {
            row.groupWholeFirst = rows[0].uniqueIdentifier
            row.groupWholeIndex = place + 1
        }
        rows[0].messageText?.groupWholeWords = words
        rows[0].messageText?.groupWholeMap = Data([0x6E])
        try realm.commitWriteTransaction()
    }

    /// A notice of the wholes as the bridge passes it on from the manager's center.
    private func notice(_ rows: [OCTMessageAbstract], whole: Bool) {
        NotificationCenter.default.post(name: .octGroupWholeNotice, object: nil, userInfo: [
            kOCTGroupWholeNoticeRowsKey: rows.map { $0.uniqueIdentifier ?? "" },
            kOCTGroupWholeNoticeWholeKey: NSNumber(value: whole),
        ])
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
