// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 4): the words of the line under a chat's name, by the vectors of
/// tools/chatlist-line, which the tests of Android and the desktop read too.
final class ChatListLineVectorsTests: XCTestCase {
    private static let path = "tools/chatlist-line/line_vectors.json"

    func testTheSetsOfTheLineAreThoseOfTheVectors() throws {
        let vectors = try AppearanceCascadeTests.json(Self.path)
        XCTAssertEqual(vectors["contract"] as? String, "docs/CHATLIST-LINE.md")
        XCTAssertEqual(vectors["version"] as? Int, 1)
        XCTAssertEqual(vectors["unicode"] as? String, "15.1.0")
        let lineBreaks = try XCTUnwrap(vectors["lineBreaks"] as? [Int]).map { UInt32($0) }
        XCTAssertEqual(Set(lineBreaks), ChatListContent.lineBreaks)
        XCTAssertEqual(lineBreaks.count, ChatListContent.lineBreaks.count)
        XCTAssertEqual(try ranges(vectors["noWords"]), bounds(ChatListContent.noWordRanges))
        XCTAssertEqual(try ranges(vectors["joining"]), bounds(ChatListContent.joiningRanges))
        XCTAssertEqual(try ranges(vectors["direction"]), bounds(ChatListContent.directionRanges))
    }

    func testEachTextHasTheLineOfTheVectors() throws {
        let vectors = try AppearanceCascadeTests.json(Self.path)
        let cases = try XCTUnwrap(vectors["line"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 42)
        for item in cases {
            let name = item["name"] as? String ?? "a case without a name"
            let text = try XCTUnwrap(item["text"] as? String, name)
            // JSON's null is NSNull: the text has no words.
            let expected = item["line"] as? String
            // Scalar by scalar: String's == takes canonically equivalent texts for one.
            XCTAssertEqual(ChatListContent.lineWords(of: text).map { Array($0.unicodeScalars) },
                           expected.map { Array($0.unicodeScalars) }, name)
        }
    }

    private func ranges(_ value: Any?) throws -> [[UInt32]] {
        return try XCTUnwrap(value as? [[Int]]).map { $0.map { UInt32($0) } }
    }

    private func bounds(_ ranges: [ClosedRange<UInt32>]) -> [[UInt32]] {
        return ranges.map { [$0.lowerBound, $0.upperBound] }
    }
}

/// KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 3, 6 and 7): what the line says of a text with no words, of a draft
/// with none and of a chat with no message. A row showed an empty line beside its time and an unread count of 1.
final class ChatListLineTests: XCTestCase {
    func testATextWithNoVisibleWordSaysMessage() throws {
        for text in ["\u{3164}", "\u{2800}", "\u{115F}\u{1160}\u{FFA0}", "\u{3164}\u{200B}\n\u{2800}", "\u{FE0F}"] {
            XCTAssertEqual(ChatListContent.preview(in: try chatEnding(with: text), friend: nil),
                           ChatListContent.Preview(text: String(localized: "chat_list_preview_empty"), kind: .message),
                           text.unicodeScalars.map { String($0.value, radix: 16) }.joined(separator: " "))
        }
    }

    func testTheWordsOfATextStandOnOneLineWithoutWhatIsNoWordsAtTheirEnds() throws {
        let broken = try chatEnding(with: "\u{3164} See you\nat one \u{2800}")
        XCTAssertEqual(ChatListContent.preview(in: broken, friend: nil),
                       ChatListContent.Preview(text: "See you at one", kind: .message))
        XCTAssertEqual(ChatListContent.preview(in: try chatEnding(with: "\u{200F}\u{3164}Salam"), friend: nil).text,
                       "\u{200F}Salam", "the mark of direction went with the filler")
    }

    func testADraftWithNoWordsLeavesTheLineToTheLastMessage() throws {
        let chat = try chatEnding(with: "See you at one")
        for draft in ["", "   ", "\u{3164}", "\u{2800}\u{200B}\n"] {
            chat.enteredText = draft
            XCTAssertEqual(ChatListContent.preview(in: chat, friend: nil),
                           ChatListContent.Preview(text: "See you at one", kind: .message),
                           draft.unicodeScalars.map { String($0.value, radix: 16) }.joined(separator: " "))
        }
        chat.enteredText = "\u{2800} Lunch?\n"
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: nil),
                       ChatListContent.Preview(text: String(localized: "chat_draft_prefix", "Lunch?"), kind: .draft))
    }

    func testAChatWithNoMessageSaysNoMessagesYet() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: nil),
                       ChatListContent.Preview(text: String(localized: "air_hint_no_messages"), kind: .hint))
    }

    // MARK: - Helpers

    /// A chat outside any Realm whose last message is the text `text`, made from the app's classes.
    private func chatEnding(with text: String) throws -> OCTChat {
        let body = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = body
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.lastMessage = message
        return chat
    }
}

/// KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 3, 7 and 8): the line and the time of a row whose messages went, were
/// past their end before the sweep took them, or were cleared, and the line of an album whose caption has no words, in
/// a profile of the test's own.
/// KHANDAQ (inbox #285, rule 8, version 3): the line, the time and the mark of the row of a chat with a person whose
/// last message is a text of theirs that came late, by the order of the conversation; the place of the row, its count
/// and the badge of the app by when that text came.
final class ChatListLineTimeTests: XCTestCase {
    private var directory: URL?
    /// What the lists hold weakly, kept for the test.
    private var kept: [AnyObject] = []
    private var savedFilter = AirFilter.all

    override func setUp() {
        super.setUp()
        // Every row of the phone's list.
        savedFilter = AirFilter.current
        AirFilter.current = .all
    }

    override func tearDown() {
        kept = []
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        AirFilter.current = savedFilter
        super.tearDown()
    }

    func testTheOnlyMessageDeletedLeavesNoMessagesYetAndNoTime() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let only = try send("See you at one", in: chat, from: friend, realmManager)
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend).text, "See you at one")
        XCTAssertNotNil(AirListDataSource.shownDate(of: chat))

        realmManager.removeMessages([only])
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend), noMessagesYet)
        XCTAssertNil(AirListDataSource.shownDate(of: chat))
    }

    func testEveryMessagePastItsEndBeforeTheSweepLeavesNoMessagesYetAndNoTime() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let first = try send("Lunch at one?", in: chat, from: friend, realmManager)
        let last = try send("See you there", in: chat, from: nil, realmManager)
        for message in [first, last] {
            end(message, realmManager)
        }
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, last.uniqueIdentifier,
                       "the chat no longer names its last message")
        XCTAssertGreaterThan(chat.lastActivityDateInterval, 0)

        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend), noMessagesYet)
        XCTAssertNil(AirListDataSource.shownDate(of: chat), "the row said the time of a message past its end")
    }

    func testTheRowSaysTheTimeOfTheMessageItShows() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let now = Date().timeIntervalSince1970
        let shown = try send("Lunch at one?", in: chat, from: nil, realmManager)
        let gone = try send("See you there", in: chat, from: nil, realmManager)
        place(shown, at: now - 3_600, realmManager)
        place(gone, at: now - 60, realmManager)
        end(gone, realmManager)

        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend).text, "Lunch at one?")
        let date = try XCTUnwrap(AirListDataSource.shownDate(of: chat), "the row says no time")
        XCTAssertEqual(date.timeIntervalSince1970, shown.shownDate().timeIntervalSince1970, accuracy: 0.001)
        XCTAssertNotEqual(date.timeIntervalSince1970, gone.shownDate().timeIntervalSince1970, accuracy: 1,
                          "the row said the time of the message past its end")
    }

    /// The iPad's list (ChatListTableManager) says the time the phone's does: that of the message its line shows, and
    /// none when it shows none. The message it shows is days older than the one past its end, so that the two times
    /// differ at any hour.
    func testTheIpadRowSaysTheTimeOfTheMessageItShowsAndNoneOverNoMessage() throws {
        let realmManager = try makeRealmManager()
        let (chat, _) = try makeChat(realmManager)
        let now = Date().timeIntervalSince1970
        let shown = try send("Lunch at one?", in: chat, from: nil, realmManager)
        let gone = try send("See you there", in: chat, from: nil, realmManager)
        place(shown, at: now - 3 * 86_400, realmManager)
        place(gone, at: now - 60, realmManager)
        end(gone, realmManager)
        let (list, table) = try ipadList(realmManager)
        let shownTime = timeText(shown.shownDate())
        let goneTime = timeText(gone.shownDate())
        XCTAssertNotEqual(shownTime, goneTime)

        XCTAssertEqual(list.dateText(for: chat), shownTime)
        let row = try ipadRow(of: chat, in: list, table)
        XCTAssertTrue(says(row, shownTime), "the row does not say the time of the message it shows")
        XCTAssertFalse(says(row, goneTime), "the row said the time of the message past its end")

        end(shown, realmManager)
        XCTAssertEqual(list.dateText(for: chat), "", "the row said a time over no message")
        let quiet = try ipadRow(of: chat, in: list, table)
        XCTAssertFalse(says(quiet, shownTime) || says(quiet, goneTime),
                       "the row said the time of a message past its end")
    }

    func testAClearedHistorySaysNoMessagesYetAndNoTime() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        try send("See you at one", in: chat, from: friend, realmManager)

        realmManager.removeAllMessages(in: chat, removeChat: false)
        XCTAssertNil(chat.lastMessage)
        XCTAssertGreaterThan(chat.lastActivityDateInterval, 0, "the chat lost its place in the list")
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend), noMessagesYet)
        XCTAssertNil(AirListDataSource.shownDate(of: chat), "the row said the time of the clearing")
    }

    func testAnAlbumWhoseCaptionHasNoWordsSaysWhatItHoldsWhicheverOfItsMessagesCameLast() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: true))
        let holds = MediaAlbum.title(count: 3, videos: 1)
        let start = Date().timeIntervalSince1970 - 60
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        var items = [OCTMessageAbstract]()
        for (index, id) in plan.itemIds.enumerated() {
            let item = try row(in: chat, from: friend, at: start + TimeInterval(index))
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.uniqueIdentifier = UUID().uuidString
            file.fileIdHex = id
            file.fileName = index == 1 ? "clip.mp4" : "photo.jpg"
            item.messageFile = file
            realm.add(item)
            items.append(item)
        }
        let caption = try row(in: chat, from: friend, at: start + 3)
        let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        words.uniqueIdentifier = UUID().uuidString
        words.text = "\u{3164}\n\u{2800}"
        words.msgv3HashHex = plan.captionId
        caption.messageText = words
        realm.add(caption)
        chat.lastMessage = caption
        try realm.commitWriteTransaction()

        // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 11): after the glyph of an album.
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend),
                       ChatListContent.Preview(text: holds, kind: .message, glyph: .images), "the caption came last")
        realm.beginWriteTransaction()
        chat.lastMessage = items[2]
        try realm.commitWriteTransaction()
        XCTAssertEqual(ChatListContent.preview(in: chat, friend: friend),
                       ChatListContent.Preview(text: holds, kind: .message, glyph: .images), "an item came last")
    }

    // MARK: - A text of the person that came late

    /// A text of the person comes now and says a second a month back, after our text of an hour ago: the conversation
    /// shows it at that second, before ours, and the row says on the phone and on the iPad what it said before the text
    /// came: our text, its time and its mark. The chat keeps the text as its last message and its place by when it
    /// came. A row showed a text of 29.11 that came again in late December, with its time, over our text after it.
    func testALateTextOfThePersonLeavesTheRowToOurTextThatStandsAfterIt() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let now = Date().timeIntervalSince1970
        let ours = try sendOurs("See you at one", at: now - 3_600, in: chat, realmManager)
        let (list, table) = try ipadList(realmManager)
        let before = try phoneEntry(of: chat, realmManager)
        XCTAssertEqual(before.preview, "See you at one")
        XCTAssertEqual(before.lastDelivery, .delivered)
        let ipadBefore = try ipadRow(of: chat, in: list, table)
        XCTAssertTrue(says(ipadBefore, "See you at one"), "the iPad's row does not show our text")
        let ipadTime = list.dateText(for: chat)
        XCTAssertEqual(ipadTime, timeText(ours.shownDate()))

        let late = try receive("Are you coming?", writtenAt: now - 30 * 86_400, in: chat, from: friend, realmManager)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, late.uniqueIdentifier,
                       "the chat's last message is not the one that came last")
        XCTAssertLessThan(late.sortTimestamp, ours.sortTimestamp, "the text does not stand at the second it says")
        let after = try phoneEntry(of: chat, realmManager)
        XCTAssertEqual(after.activity, late.dateInterval, accuracy: 0.001, "the row lost the place the text gave it")

        XCTAssertEqual(after.preview, before.preview, "the line of the phone")
        XCTAssertEqual(after.timeText, before.timeText, "the time of the phone")
        XCTAssertEqual(after.lastDelivery, before.lastDelivery, "the mark of the phone")
        let ipadAfter = try ipadRow(of: chat, in: list, table)
        XCTAssertTrue(says(ipadAfter, "See you at one"), "the line of the iPad")
        XCTAssertEqual(list.dateText(for: chat), ipadTime, "the time of the iPad")
    }

    /// A text of the person that came late and says a second after our text stands after it, the last in the
    /// conversation: the row shows it, with its time and no mark, on the phone and on the iPad.
    func testALateTextOfThePersonThatStandsAfterOursIsTheLine() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let now = Date().timeIntervalSince1970
        let ours = try sendOurs("See you at one", at: now - 3_600, in: chat, realmManager)
        let late = try receive("On my way", writtenAt: now - 600, in: chat, from: friend, realmManager)
        XCTAssertLessThan(late.sortTimestamp, late.dateInterval - 60, "the text came live")
        XCTAssertGreaterThan(late.sortTimestamp, ours.sortTimestamp)

        let entry = try phoneEntry(of: chat, realmManager)
        let time = timeText(late.shownDate())
        XCTAssertEqual(entry.preview, "On my way")
        XCTAssertEqual(entry.timeText, time)
        XCTAssertNil(entry.lastDelivery)
        let (list, table) = try ipadList(realmManager)
        let ipad = try ipadRow(of: chat, in: list, table)
        XCTAssertTrue(says(ipad, "On my way"), "the line of the iPad")
        XCTAssertEqual(list.dateText(for: chat), time)
    }

    /// The text that came late is unread and lifts its chat, as any message that comes does: its row counts it, the
    /// badge of the app counts the chat, the iPad's row shows its dot, and the chat goes over one whose last message
    /// came after our text and before the late one.
    func testALateTextOfThePersonIsUnreadAndLiftsItsChat() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(realmManager)
        let (other, _) = try makeChat(realmManager, key: String(repeating: "D", count: 64))
        let now = Date().timeIntervalSince1970
        try sendOurs("See you at one", at: now - 3_600, in: chat, realmManager)
        try sendOurs("Thank you", at: now - 600, in: other, realmManager)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = now - 1_800
        try realm.commitWriteTransaction()
        let ids: [String] = [chat.uniqueIdentifier, other.uniqueIdentifier]
        XCTAssertEqual(phoneEntries(realmManager).map { $0.id }.filter { ids.contains($0) },
                       [other.uniqueIdentifier, chat.uniqueIdentifier])

        try receive("Are you coming?", writtenAt: now - 30 * 86_400, in: chat, from: friend, realmManager)
        let entries = phoneEntries(realmManager).filter { ids.contains($0.id) }
        XCTAssertEqual(entries.map { $0.id }, ids, "the text did not lift its chat")
        XCTAssertEqual(entries.first?.unreadCount, 1, "the row does not count the text")
        XCTAssertTrue(try countsForTheBadge(chat, realmManager), "the badge of the app does not count the chat")
        let (list, _) = try ipadList(realmManager)
        XCTAssertTrue(list.chatShowsUnreadIndicator(for: chat), "the iPad's row shows no dot")
    }

    // MARK: - A profile of its own

    private var noMessagesYet: ChatListContent.Preview {
        return ChatListContent.Preview(text: String(localized: "air_hint_no_messages"), kind: .hint)
    }

    private func makeRealmManager() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-line-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                    encryptionKey: nil))
    }

    private func makeChat(_ realmManager: OCTRealmManager,
                          key: String = String(repeating: "C", count: 64)) throws -> (OCTChat, OCTFriend) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA L"
        friend.publicKey = key
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (try XCTUnwrap(realmManager.getOrCreateChat(with: friend)), friend)
    }

    /// A text as objcTox stores one: ours without a sender, the friend's with them.
    @discardableResult
    private func send(_ text: String, in chat: OCTChat, from sender: OCTFriend?, _ realmManager: OCTRealmManager) throws
        -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: sender,
                                                     messageId: 0, msgv3HashHex: nil, sentPush: false, tssent: 0,
                                                     tsrcvd: 0))
    }

    /// A text of ours as objcTox stores one, sent at `time` and standing there, delivered: the chat's last message, and
    /// its place in the list since then.
    @discardableResult
    private func sendOurs(_ text: String, at time: TimeInterval, in chat: OCTChat,
                          _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let message = try send(text, in: chat, from: nil, realmManager)
        place(message, at: time, realmManager)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.messageText?.isDelivered = true
        chat.lastActivityDateInterval = time
        try realm.commitWriteTransaction()
        return message
    }

    /// A text of `friend` that comes now and says it was written in the whole second of `time`, as
    /// OCTSubmanagerChatsImpl stores one of theirs.
    @discardableResult
    private func receive(_ text: String, writtenAt time: TimeInterval, in chat: OCTChat, from friend: OCTFriend,
                         _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: friend,
                                                     messageId: 0, msgv3HashHex: nil, sentPush: false,
                                                     tssent: UInt32(time.rounded(.down)), tsrcvd: 0))
    }

    /// A message of `sender` in `chat` at `time`, outside the Realm until it is added.
    private func row(in chat: OCTChat, from sender: OCTFriend, at time: TimeInterval) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = sender.uniqueIdentifier
        message.dateInterval = time
        message.sortTimestamp = time
        return message
    }

    /// `message` past its end long ago, before the sweep took it.
    private func end(_ message: OCTMessageAbstract, _ realmManager: OCTRealmManager) {
        realmManager.update(message, with: {
            ($0 as AnyObject).setValue(NSNumber(value: 1), forKey: "autoDeleteExpires")
        })
    }

    /// The iPad's list over the profile of `realmManager`, and its table.
    private func ipadList(_ realmManager: OCTRealmManager) throws -> (ChatListTableManager, UITableView) {
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept += [chats, groups, objects]
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 420, height: 600))
        table.register(ChatListCell.self, forCellReuseIdentifier: ChatListCell.staticReuseIdentifier)
        let list = ChatListTableManager(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                        submanagerChats: chats, submanagerGroups: groups, submanagerObjects: objects)
        list.reloadRows()
        return (list, table)
    }

    /// The rows of the phone's list of chats over the profile of `realmManager`, in their order, as it builds them now.
    private func phoneEntries(_ realmManager: OCTRealmManager) -> [AirEntry] {
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(),
                                     submanagerChats: chats, submanagerGroups: groups,
                                     submanagerObjects: objects, submanagerFriends: friends)
        kept += [chats, groups, objects, friends, list]
        var entries: [AirEntry] = []
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)) {
                    entries.append(entry)
                }
            }
        }
        return entries
    }

    /// The row of `chat` in the phone's list of chats over the profile of `realmManager`.
    private func phoneEntry(of chat: OCTChat, _ realmManager: OCTRealmManager) throws -> AirEntry {
        return try XCTUnwrap(phoneEntries(realmManager).first { $0.id == chat.uniqueIdentifier },
                             "the phone's list has no row of the chat")
    }

    /// Whether the badge of the app counts `chat` (NotificationCoordinator.unreadChatsPredicate).
    private func countsForTheBadge(_ chat: OCTChat, _ realmManager: OCTRealmManager) throws -> Bool {
        let chatClass = try GroupTestBed.appClass("OCTChat", as: AnyClass.self)
        let predicate = NSCompoundPredicate(andPredicateWithSubpredicates: [
            NotificationCoordinator.unreadChatsPredicate,
            NSPredicate(format: "uniqueIdentifier == %@", chat.uniqueIdentifier),
        ])
        return (realmManager.objects(with: chatClass, predicate: predicate)?.count ?? 0) > 0
    }

    /// The row of `chat` in the iPad's `list`, as the table asks for it.
    private func ipadRow(of chat: OCTChat, in list: ChatListTableManager,
                         _ table: UITableView) throws -> UITableViewCell {
        let at = try XCTUnwrap(list.row(ofChat: chat.uniqueIdentifier), "the iPad's list has no row of the chat")
        let row = list.tableView(table, cellForRowAt: at)
        row.frame = CGRect(x: 0, y: 0, width: 420, height: 72)
        row.layoutIfNeeded()
        return row
    }

    /// The time a row of a list says for `date`.
    private func timeText(_ date: Date) -> String {
        return ChatListContent.timeText(for: date, timeFormatter: DateFormatter(type: .time),
                                        dateFormatter: DateFormatter(type: .relativeDate))
    }

    /// Whether a label in `view` says `text`.
    private func says(_ view: UIView, _ text: String) -> Bool {
        return (view as? UILabel)?.text == text || view.subviews.contains { says($0, text) }
    }

    /// `message` sent at `time` and standing there.
    private func place(_ message: OCTMessageAbstract, at time: TimeInterval, _ realmManager: OCTRealmManager) {
        realmManager.update(message, with: {
            ($0 as AnyObject).setValue(NSNumber(value: time), forKey: "dateInterval")
            ($0 as AnyObject).setValue(NSNumber(value: time), forKey: "sortTimestamp")
        })
    }
}
