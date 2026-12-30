// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): what the app makes of the rows of a caption that came in the fields of the
 BEGIN of a member's file. objcTox writes them right after the row of the file, in the same call on the main thread
 (OCTRealmManager addBeginCaptionTexts:...), and they tell of nothing of their own: the file does, as a mention when
 the caption mentions us while only mentions are told of. Such a row has no Edit, on any device: an edit goes to the
 whole group, the caption only to the members the file went to.

 The coordinator over a profile of the test's own and a group's chat in it, as GroupWholeNotifyTests makes one, at the
 level Off, which still picks the row it tells of (messagesHeard); the level and the switch of mentions are set through
 the raw keys of the app's defaults and put back afterwards. On the same bed, an album of the member while only mentions
 are told of (DESIGN-media-albums.md 5.5), its caption in the fields of the BEGIN of its last item or as a text.
 */
final class BeginCaptionRowsTests: XCTestCase {
    private static let levelKey = "user-info/notification-level"
    private static let mentionsOnlyKey = "user-info/group-mentions-only"
    /// Our key in the group, and the key of the member whose file it is.
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let authorKey = String(repeating: "A17A", count: 16)
    /// A message of a caption that mentions us, as a client writes it: the block with our key, then the words.
    private static var mention: String {
        return GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: selfKey, handle: "Karim")])
            + "@Karim look"
    }

    private var keptLevel: Any?
    private var keptMentionsOnly: Any?
    private var folder: URL?
    /// What the coordinator reads, kept by the test: the coordinator holds it weakly, as the app's manager keeps its
    /// own.
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?
    private var notifications: NotificationCoordinator?
    private var chat: OCTChat?
    /// What the coordinator made of each change of the messages, in order.
    private var heard: [NotificationCoordinator.MessagesHeard] = []

    override func setUp() {
        super.setUp()
        keptLevel = UserDefaults.standard.object(forKey: BeginCaptionRowsTests.levelKey)
        keptMentionsOnly = UserDefaults.standard.object(forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: BeginCaptionRowsTests.levelKey)
        UserDefaults.standard.removeObject(forKey: BeginCaptionRowsTests.mentionsOnlyKey)
    }

    override func tearDown() {
        notifications?.messagesHeard = nil
        notifications = nil
        heard = []
        chat = nil
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        for (key, value) in [(BeginCaptionRowsTests.levelKey, keptLevel),
                             (BeginCaptionRowsTests.mentionsOnlyKey, keptMentionsOnly)] {
            if let value = value {
                UserDefaults.standard.set(value, forKey: key)
            } else {
                UserDefaults.standard.removeObject(forKey: key)
            }
        }
        super.tearDown()
    }

    // MARK: - Notifications

    /// A member's file and the rows of its caption, written as objcTox writes them, tell of the file alone: no row of
    /// the caption is the one told of, though each is new and of someone else.
    func testAFileAndTheRowsOfItsCaptionTellOfTheFileAlone() throws {
        try makeCoordinator()
        let file = try writeFile(at: Date().timeIntervalSince1970 + 10, idTag: 0x21)
        let rows = try caption(["The sea this morning", "Look"], of: file)
        XCTAssertEqual(rows.count, 2)

        let changes = try hearAll()
        XCTAssertEqual(changes.compactMap { $0.notified?.uniqueIdentifier }, [file.uniqueIdentifier],
                       "a row of the caption told of itself, or the file of nothing")
        let fresh = Set(changes.flatMap { $0.fresh.map { $0.uniqueIdentifier ?? "" } })
        XCTAssertTrue(fresh.isSuperset(of: rows.map { $0.uniqueIdentifier ?? "" }), "a row of the caption was not new")
    }

    /// While only mentions are told of, the file whose caption mentions us is told of; a file whose caption does not is
    /// not, nor is any row of a caption.
    func testWhileOnlyMentionsAreAFileWhoseCaptionMentionsUsIsToldOf() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let mention = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: Self.selfKey,
                                                                                     handle: "Karim")])
            + "@Karim look"
        let mentioning = try writeFile(at: start + 10, idTag: 0x22)
        _ = try caption(["The sea this morning", mention], of: mentioning)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [mentioning.uniqueIdentifier],
                       "the file of a caption that mentions us was held back")

        heard = []
        let plain = try writeFile(at: start + 20, idTag: 0x23)
        _ = try caption(["The sea this morning"], of: plain)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [],
                       "the file of a caption that does not mention us was told of")
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): while only mentions are told of, a file whose
    /// caption came without a block is told of by a row whose own words name us by our handle, as a text is.
    func testWhileOnlyMentionsAFileWhoseCaptionNamesUsInItsWordsAloneIsToldOf() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let file = try writeFile(at: Date().timeIntervalSince1970 + 10, idTag: 0x24)
        _ = try caption(["The sea this morning", "@Karim look"], of: file)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [file.uniqueIdentifier],
                       "the file of a caption that names us in its words was held back")
    }

    // MARK: - An album while only mentions are told of

    /// While only mentions are told of, an album of three whose caption came in the fields of the BEGIN of its last
    /// item and mentions us is told of once, for that item: the items before it, which the switch keeps quiet, pass no
    /// gate of the album's one notification.
    func testWhileOnlyMentionsAnAlbumWhoseLastItemCaptionMentionsUsIsToldOfOnce() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let items = try albumOfThree()
        let start = Date().timeIntervalSince1970
        _ = try writeFile(at: start + 10, id: items[0])
        _ = try hearAll()
        _ = try writeFile(at: start + 11, id: items[1])
        _ = try hearAll()
        let last = try writeFile(at: start + 12, id: items[2])
        _ = try caption(["The sea this morning", Self.mention], of: last)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [last.uniqueIdentifier],
                       "the album was not told of once, for the item whose caption mentions us")
    }

    /// While only mentions are told of, an album of three whose caption came as a text of its author right after its
    /// last item and mentions us is told of once, by that text: no item the switch keeps quiet took the album's one
    /// notification before it.
    func testWhileOnlyMentionsAnAlbumWhoseCaptionTextMentionsUsIsToldOfOnce() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let items = try albumOfThree()
        let start = Date().timeIntervalSince1970
        for (index, id) in items.enumerated() {
            _ = try writeFile(at: start + 10 + TimeInterval(index), id: id)
            _ = try hearAll()
        }
        let words = try writeText(Self.mention, at: start + 13)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [words.uniqueIdentifier],
                       "the album was not told of once, by the text of its caption that mentions us")
    }

    /// With the switch off, an album whose caption mentions us is told of once, by its first item, its caption in the
    /// fields of the BEGIN of its last item or as a text: the rows after the first change nothing.
    func testWithTheSwitchOffAnAlbumWhoseCaptionMentionsUsIsToldOfOnceByItsFirstItem() throws {
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        let fields = try albumOfThree()
        let first = try writeFile(at: start + 10, id: fields[0])
        _ = try hearAll()
        _ = try writeFile(at: start + 11, id: fields[1])
        _ = try hearAll()
        let last = try writeFile(at: start + 12, id: fields[2])
        _ = try caption(["The sea this morning", Self.mention], of: last)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [first.uniqueIdentifier],
                       "the album with its caption in the fields was not told of once, by its first item")

        heard = []
        let texts = try albumOfThree()
        let opening = try writeFile(at: start + 20, id: texts[0])
        _ = try hearAll()
        for (index, id) in texts.dropFirst().enumerated() {
            _ = try writeFile(at: start + 21 + TimeInterval(index), id: id)
            _ = try hearAll()
        }
        _ = try writeText(Self.mention, at: start + 23)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [opening.uniqueIdentifier],
                       "the album with its caption as a text was not told of once, by its first item")
    }

    /// While only mentions are told of, an album that mentions nobody is never told of, its caption in the fields of
    /// the BEGIN of its last item or as a text.
    func testWhileOnlyMentionsAnAlbumThatMentionsNobodyIsNeverToldOf() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let start = Date().timeIntervalSince1970
        for (index, id) in try albumOfThree().enumerated() {
            let item = try writeFile(at: start + 10 + TimeInterval(index), id: id)
            if index == 2 {
                _ = try caption(["The sea this morning"], of: item)
            }
            _ = try hearAll()
        }
        for (index, id) in try albumOfThree().enumerated() {
            _ = try writeFile(at: start + 20 + TimeInterval(index), id: id)
            _ = try hearAll()
        }
        _ = try writeText("The sea this morning", at: start + 23)
        XCTAssertEqual(try hearAll().compactMap { $0.notified?.uniqueIdentifier }, [],
                       "an album that mentions nobody was told of")
    }

    /// In the chat on the screen, which the switch leaves as it is (docs/DESIGN-group-mentions-hidden.md section 2 rule
    /// 5), the items of an album pass its gate while only mentions are told of: the first rings, the later ones come
    /// back silent. The three are passed as one change hands them over, newest first, before the coordinator hears
    /// them (ForwardVectorsTests).
    func testInTheChatOnTheScreenTheItemsOfAnAlbumPassItsGate() throws {
        UserDefaults.standard.set(true, forKey: BeginCaptionRowsTests.mentionsOnlyKey)
        try makeCoordinator()
        let notifications = try XCTUnwrap(self.notifications)
        notifications.inFront = { true }
        notifications.banNotificationsForChat(try XCTUnwrap(chat))
        let start = Date().timeIntervalSince1970
        let items = try albumOfThree().enumerated().map {
            try writeFile(at: start + 10 + TimeInterval($0.offset), id: $0.element)
        }
        XCTAssertEqual(notifications.passAlbumGate(Array(items.reversed())), [0, 1],
                       "an item of the album in the chat on the screen passed no gate, or the first was kept silent")
    }

    // MARK: - Edit

    /// A text of ours that went has an Edit; the same as a row of a caption that came in the fields of its file's BEGIN
    /// has none, nor while it waits.
    func testARowOfACaptionHasNoEdit() throws {
        let now = Date()
        let went = try ownText(id: 0x0A0B_0C0D, waits: false, at: now.timeIntervalSince1970 - 60)
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: went, now: now), .packet)
        went.beginCaptionOf = UUID().uuidString
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: went, now: now), "a row of a caption that went has an Edit")

        let waits = try ownText(id: 0, waits: true, at: now.timeIntervalSince1970 - 60)
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: waits, now: now), .inPlace)
        waits.beginCaptionOf = UUID().uuidString
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: waits, now: now), "a row of a caption that waits has an Edit")
    }

    // MARK: - The bed

    /// A profile of the test's own with a group's chat, and the coordinator over it, past the first call of each of its
    /// observers; we are Karim in the group.
    private func makeCoordinator() throws {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("caption-notify-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 0,
                                                               chatIdHex: String(repeating: "6E", count: 32),
                                                               groupName: "Caption", privacyState: .private))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.objects = objects
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.messagesHeard = { [weak self] change in
            self?.heard.append(change)
        }
        notifications.groupSelfIdentity = { _ in
            return (key: BeginCaptionRowsTests.selfKey, name: "Karim")
        }
        self.notifications = notifications
        settle(0.3)
    }

    /// A photo of the member to the group, dated `date`, as the row of its BEGIN is written: it waits for a tap.
    private func writeFile(at date: TimeInterval, idTag: UInt8) throws -> OCTMessageAbstract {
        return try writeFile(at: date, id: String(format: "%02X", idTag) + String(repeating: "C4", count: 31))
    }

    /// The same with `id` the id of its packets: an item of an album by its tag.
    private func writeFile(at date: TimeInterval, id: String) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "IMG_2041.jpg"
        file.fileType = .waitingConfirmation
        file.groupMsgIdHashHex = id
        file.groupSenderPubkey = Self.authorKey
        file.groupPeerName = "Lina"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 9
        message.messageFile = file
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        realm.add(message)
        try realm.commitWriteTransaction()
        return message
    }

    /// The rows of the caption `texts` of `file`, written by the profile right after it, in the same call on the main
    /// thread, as the member's BEGIN brought them.
    private func caption(_ texts: [String], of file: OCTMessageAbstract) throws -> [OCTMessageAbstract] {
        let written = try XCTUnwrap(realmManager).addBeginCaption(texts: texts, ofFileRow: file,
                                                                  in: try XCTUnwrap(chat),
                                                                  tailSha256: Data(repeating: 0x5A, count: 32),
                                                                  authorKeyHex: Self.authorKey,
                                                                  relayerKeyHex: nil) as NSArray
        // Rows of the app's copy of the class, read as the NSArray they come in (OwnCaptionOrderTests).
        return written.map { unsafeBitCast($0 as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// The ids of the three items of an album with a caption, as its author's client makes them.
    private func albumOfThree() throws -> [String] {
        return try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true)).itemIds
    }

    /// A text of the member to the group, `words`, dated `date`, as it comes live.
    private func writeText(_ words: String, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.groupSenderPubkey = Self.authorKey
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = try XCTUnwrap(chat).uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = 9
        message.messageText = text
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        realm.add(message)
        try realm.commitWriteTransaction()
        return message
    }

    /// A text of ours to the group, dated `date`: one toxcore took with `id`, or one that waits.
    private func ownText(id: OCTToxMessageId, waits: Bool, at date: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "The sea this morning"
        text.messageId = id
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupPendingSend = waits
        message.messageText = text
        return message
    }

    /// The changes the coordinator made something of, once one has come (within 10 s) and nothing more in 0.5 s.
    private func hearAll(file: StaticString = #filePath, line: UInt = #line) throws
        -> [NotificationCoordinator.MessagesHeard] {
        let started = CACurrentMediaTime()
        while heard.isEmpty && CACurrentMediaTime() - started < 10 {
            settle(0.05)
        }
        var count = -1
        while count != heard.count {
            count = heard.count
            settle(0.5)
        }
        XCTAssertFalse(heard.isEmpty, "the coordinator heard no change of the messages", file: file, line: line)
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
