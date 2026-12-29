// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16 on iOS, docs/DESIGN-group-topics.md 12.8 rule 33): a row the history of a group brings stands where
/// it came, as on Android and the desktop: in the order of the chat at the moment it came here (sortTimestamp, and
/// tsrcvd, which says it came then), with the time it says shown on it and kept for its copies (dateInterval and
/// groupSyncDedupTimestamp). The chat's last message is the row that came last, the chat was active when it came, and
/// what a row says decides what is unread, as before. A row of the history made ours goes to the time of ours, a text
/// of ours the history brings back stands at its own time, the rows of before keep their places, and a chat with a
/// person keeps its order. Such a row stood by the time it said: under rows that came long after it, not the chat's
/// last message when it came last, and words under a photo of the history no caption of it when a row of another
/// member said a time between theirs.
final class GroupHistoryArrivalTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    /// The member that relayed the rows of the history, and our key in the group.
    private static let relayer = String(repeating: "44", count: 32)
    private static let ours = String(repeating: "66", count: 32)
    /// What a coordinator or a list reads, held by the test: they hold their managers weakly.
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        super.tearDown()
    }

    // MARK: - Where a row of the history stands

    /// A text and a file of the history dated an hour before: each stands at the moment it came, in the order they came
    /// in, and says the time it was sent; its copies are known by that time.
    func testATextAndAFileOfTheHistoryStandWhereTheyCameAndSayTheirOwnTime() throws {
        let bed = try makeBed("came")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        let textFrom = Date().timeIntervalSince1970
        let text = history(bed, "Before you came", said: said)
        let textBy = Date().timeIntervalSince1970
        let file = historyFile(bed, said: said - 60)
        let fileBy = Date().timeIntervalSince1970
        assertCame(text, from: textFrom, by: textBy, saying: said)
        assertCame(file, from: textBy, by: fileBy, saying: said - 60)
        XCTAssertEqual(try idsInTheOrderOfTheChat(bed), [text.uniqueIdentifier, file.uniqueIdentifier],
                       "in the order they came in, whatever they say")
    }

    /// A row of the history that came after the chat's last message is its last, whatever time it says, and the chat
    /// was active when it came: the list shows it with the time it says and orders the chat by when it came. A file of
    /// the history after it, the same.
    func testARowOfTheHistoryThatCameLastIsTheLastOfTheChat() throws {
        let bed = try makeBed("last")
        live(bed, "Hello")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        let from = Date().timeIntervalSince1970
        let text = history(bed, "Before you came", said: said)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, text.uniqueIdentifier, "the last message of the chat")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, text.tsrcvd, "the chat was active when it came")
        XCTAssertGreaterThanOrEqual(bed.chat.lastActivityDateInterval, from, "the chat was active when it came")
        XCTAssertEqual(ChatListContent.shownLastMessage(in: bed.chat)?.uniqueIdentifier, text.uniqueIdentifier,
                       "the line of the list")
        XCTAssertEqual(try XCTUnwrap(AirListDataSource.shownDate(of: bed.chat)).timeIntervalSince1970, said,
                       accuracy: 0.001, "the time the list says")

        let file = historyFile(bed, said: said - 60)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, file.uniqueIdentifier, "a file of the history")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, file.tsrcvd, "a file of the history")
    }

    /// The last row of a group removed: the row that came last before it is the last, and the chat was active when
    /// that one came. A chat with a person keeps its rule: its last is the message that came last, wherever it stands.
    func testARemovedLastRowLeavesTheRowThatCameBeforeIt() throws {
        let bed = try makeBed("removed")
        live(bed, "Hello")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        let first = history(bed, "First of the history", said: said, messageId: 41)
        let second = history(bed, "Second of the history", said: said - 60, messageId: 42)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, second.uniqueIdentifier, "the row that came last")
        bed.realmManager.removeMessages([second])
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, first.uniqueIdentifier, "the row that came before it")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, first.tsrcvd, "the chat was active when that one came")

        // A text of a person that came an hour after it was written stands at that hour, and is the last all the same.
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Contact"
        friend.publicKey = String(repeating: "C3", count: 32)
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        let person = try XCTUnwrap(bed.realmManager.getOrCreateChat(with: friend))
        let now = UInt32(Date().timeIntervalSince1970)
        try personText(bed, "Came live", in: person, from: friend, written: now)
        let late = try personText(bed, "Written an hour before", in: person, from: friend, written: now - 3_600)
        let last = try personText(bed, "And now", in: person, from: friend, written: now)
        XCTAssertLessThan(late.sortTimestamp, late.dateInterval - 3_000,
                          "a text that came late stands where it was written")
        bed.realmManager.removeMessages([last])
        XCTAssertEqual(person.lastMessage?.uniqueIdentifier, late.uniqueIdentifier, "the text that came last")
        XCTAssertEqual(person.lastActivityDateInterval, late.dateInterval, "the chat was active when it came")
    }

    /// A text of ours the history brings back stands at its own time, not where it came, and says it came nowhere: it
    /// takes the place of the chat's last only where it stands last. Among the rows of its second it goes after them,
    /// never past its last millisecond.
    func testATextOfOursTheHistoryBringsBackStandsAtItsOwnTime() throws {
        let bed = try makeBed("ours")
        live(bed, "Hello")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        let theirs = history(bed, "Before you came", said: said)
        let ours = bed.realmManager.addGroupOwnRelayedMessage(withText: "Mine", type: .normal, chat: bed.chat,
                                                              authorPubkeyHex: Self.ours, messageId: 19,
                                                              dateInterval: said + 1_800)
        XCTAssertEqual(ours.sortTimestamp, said + 1_800, "it stands at its own time")
        XCTAssertEqual(ours.tsrcvd, 0, "it says it came nowhere")
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, theirs.uniqueIdentifier, "the row that came last")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, theirs.tsrcvd, "the chat was active when that one came")

        let other = try makeBed("ours in a second")
        let second = said - 3_600
        _ = other.realmManager.addOwnGroupTexts(["Ours, in the last millisecond of its second"], type: .normal,
                                                chat: other.chat, messageIds: [21],
                                                firstMs: Int64(second) * 1_000 + 999)
        let back = other.realmManager.addGroupOwnRelayedMessage(withText: "Mine", type: .normal, chat: other.chat,
                                                                authorPubkeyHex: Self.ours, messageId: 19,
                                                                dateInterval: second)
        XCTAssertEqual(back.sortTimestamp, second + 0.999, accuracy: 0.000_5, "after the rows of its second, in it")
        XCTAssertEqual(back.dateInterval, second)
    }

    /// A row of the history made ours (a text of ours another device sent, inbox #74) goes to the time of ours, in its
    /// second, says it came nowhere, and gives the chat the row last then. A row of the history of before made ours
    /// within its own second keeps its place.
    func testARowOfTheHistoryMadeOursGoesToItsOwnTime() throws {
        let bed = try makeBed("made ours")
        let hello = live(bed, "Hello")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        let row = history(bed, "Mine, from another device", said: said)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, row.uniqueIdentifier, "the row that came last")
        bed.realmManager.makeGroupSyncedMessageOwn(row, authorPubkeyHex: Self.ours, dateInterval: said + 0.1)
        XCTAssertGreaterThanOrEqual(row.sortTimestamp, said, "in the second of its own time")
        XCTAssertLessThan(row.sortTimestamp, said + 1, "in the second of its own time")
        XCTAssertEqual(row.tsrcvd, 0, "it says it came nowhere")
        XCTAssertEqual(row.dateInterval, said + 0.1, accuracy: 0.000_1)
        XCTAssertEqual(bed.chat.lastMessage?.uniqueIdentifier, hello.uniqueIdentifier, "the row last now")
        XCTAssertEqual(bed.chat.lastActivityDateInterval, hello.dateInterval, "the chat was active when that one came")

        let before = try bed.text(Bed.memberA, Int64(said - 600) * 1_000, "Mine, kept from before")
        before.groupHistorySync = true
        before.tssent = 0
        before.sortTimestamp = said - 600 + 0.002
        try bed.store(before)
        bed.realmManager.makeGroupSyncedMessageOwn(before, authorPubkeyHex: Self.ours, dateInterval: said - 600 + 0.5)
        XCTAssertEqual(before.sortTimestamp, said - 600 + 0.002, accuracy: 0.000_1, "a row of before keeps its place")
    }

    // MARK: - What is unread

    /// The last row of a group came after the chat was read but says a time before: what came unread before it still
    /// counts on the badges and puts the dot on the row of the iPad's list, and the row itself counts for nothing.
    func testAChatWhoseLastRowSaysATimeReadStillCountsWhatIsUnreadUnderIt() throws {
        let bed = try makeBed("unread under")
        let read = floor(Date().timeIntervalSince1970) - 600
        try bed.store(try bed.text(Bed.memberB, Int64(read + 100) * 1_000, "Unread"))
        try setLast(try historyRow(bed, "Said before the read", said: read - 300, came: read + 200), readAt: read,
                    in: bed)
        let (notifications, list, objects) = lists(bed)
        XCTAssertGreaterThanOrEqual(objects.chats(predicate: NotificationCoordinator.unreadChatsPredicate)
                                        .indexOfObject(bed.chat), 0, "the badges leave the chat out")
        XCTAssertTrue(notifications.holdsShownUnread(bed.chat), "the badges count what is unread under it")
        XCTAssertTrue(list.chatShowsUnreadIndicator(for: bed.chat), "the dot of the iPad's list")
        XCTAssertEqual(ChatListContent.unreadCount(for: bed.chat, submanagerGroups: OCTSubmanagerGroupsMock(),
                                                   submanagerObjects: objects), 1, "the row of the history counts")
    }

    /// The last row of a group came after the chat was read and says a time before, with nothing unread under it: the
    /// badges count nothing, and the row of the iPad's list has no dot.
    func testAChatWhoseLastRowSaysATimeReadHoldsNothingUnreadWhenNothingUnderItIs() throws {
        let bed = try makeBed("read under")
        let read = floor(Date().timeIntervalSince1970) - 600
        try bed.store(try bed.text(Bed.memberB, Int64(read - 900) * 1_000, "Read"))
        try setLast(try historyRow(bed, "Said before the read", said: read - 300, came: read + 200), readAt: read,
                    in: bed)
        let (notifications, list, objects) = lists(bed)
        XCTAssertFalse(notifications.holdsShownUnread(bed.chat), "the badges count a row read")
        XCTAssertFalse(list.chatShowsUnreadIndicator(for: bed.chat), "the dot of the iPad's list")
        XCTAssertEqual(ChatListContent.unreadCount(for: bed.chat, submanagerGroups: OCTSubmanagerGroupsMock(),
                                                   submanagerObjects: objects), 0)
    }

    /// The last row of a group is a row of the history that names nobody (no key, a legacy record) and came after the
    /// read: it counts for nothing, and what came unread before it still counts on the badges and on the iPad's list.
    func testALastRowOfTheHistoryThatNamesNobodyLeavesWhatIsUnreadUnderItCounted() throws {
        let bed = try makeBed("nobody")
        let read = floor(Date().timeIntervalSince1970) - 600
        try bed.store(try bed.text(Bed.memberB, Int64(read + 100) * 1_000, "Unread"))
        try setLast(try historyRow(bed, "Of nobody", said: read + 50, came: read + 200, named: false), readAt: read,
                    in: bed)
        let (notifications, list, objects) = lists(bed)
        XCTAssertGreaterThanOrEqual(objects.chats(predicate: NotificationCoordinator.unreadChatsPredicate)
                                        .indexOfObject(bed.chat), 0, "the badges leave the chat out")
        XCTAssertTrue(notifications.holdsShownUnread(bed.chat), "the badges count what is unread under it")
        XCTAssertTrue(list.chatShowsUnreadIndicator(for: bed.chat), "the dot of the iPad's list")
        XCTAssertEqual(ChatListContent.unreadCount(for: bed.chat, submanagerGroups: OCTSubmanagerGroupsMock(),
                                                   submanagerObjects: objects), 1, "the row that names nobody counts")
    }

    /// The band of what is unread goes on the oldest row that came after the read and says a time after it, under rows
    /// of the history that came later: one of them that says a time read is read, and the band looks past it.
    func testTheBandOfWhatIsUnreadLooksPastARowOfTheHistoryThatSaysATimeRead() throws {
        let bed = try makeBed("band")
        let read = floor(Date().timeIntervalSince1970) - 6_000
        try bed.store(try bed.text(Bed.memberB, Int64(read - 600) * 1_000, "Read"))
        let unread = try bed.store(try bed.text(Bed.memberB, Int64(read + 100) * 1_000, "Unread"))
        try historyRow(bed, "Said before the read", said: read - 300, came: read + 200)
        try historyRow(bed, "Said after the read", said: read + 50, came: read + 300)
        XCTAssertEqual(band(bed, read: read).messageId, unread.uniqueIdentifier)
    }

    /// Past the rows the band reads one by one (AirUnreadBand.messagesWalked), the log says which row came first by the
    /// read, by when it came: not a row of the history that came after the read and says a time before it, and the
    /// band goes on the unread row under that one.
    func testPastTheRowsItReadsTheBandAsksTheLogWhichRowCameFirstByTheRead() throws {
        let bed = try makeBed("band far")
        let read = floor(Date().timeIntervalSince1970) - 6_000
        try bed.store(try bed.text(Bed.memberB, Int64(read - 600) * 1_000, "Read"))
        let oldest = try bed.store(try bed.text(Bed.memberB, Int64(read + 50) * 1_000, "Unread first"))
        try historyRow(bed, "Said before the read", said: read - 300, came: read + 100)
        for index in 0..<(AirUnreadBand.messagesWalked + 6) {
            try bed.store(try bed.text(Bed.memberB, Int64(read + 200 + Double(index) * 10) * 1_000, "Unread \(index)"))
        }
        XCTAssertEqual(band(bed, read: read).messageId, oldest.uniqueIdentifier)
    }

    // MARK: - What goes with a photo

    /// Words of the history right after a photo of the history of the same author, through the same member, are its
    /// caption and stand where it stands, though a row of another member says a time between theirs: that row came an
    /// hour before them, and the rows are in the order they came in (rule 33). Read by the times the profile keeps once
    /// the walk of the group ended, with no groups of the session, so that no author of the history is proved here.
    func testWordsOfTheHistoryRightAfterAPhotoOfTheHistoryAreItsCaption() throws {
        let bed = try makeBed("caption")
        let groupsBefore = ForumTopicPlacer.shared.groups
        ForumTopicPlacer.shared.groups = nil
        defer { ForumTopicPlacer.shared.groups = groupsBefore }
        live(bed, Bed.topic(Bed.lessons, "Hello"))
        XCTAssertTrue(try bed.waitForTheWalk(), "the walk ends")
        let said = floor(Date().timeIntervalSince1970) - 3_600
        try bed.store(try bed.text(Bed.memberB, Int64(said + 2) * 1_000, "Between them, an hour ago"))
        let photo = historyFile(bed, said: said, id: Bed.photoOfQA)
        let words = history(bed, Bed.topic(Bed.lessons, "The sea this morning"), said: said + 3)
        XCTAssertEqual(photo.forumTopic, Bed.qa)
        XCTAssertEqual(words.forumTopic, Bed.qa, "the caption of the photo it came right after")
    }

    // MARK: - A backup

    /// A row of the history goes into a backup with the time it says (t), and comes back dated and standing at that
    /// time; a row of the history of before keeps the time it stood at, within the second it says.
    func testARowOfTheHistoryGoesIntoABackupWithTheTimeItSays() throws {
        let bed = try makeBed("backup")
        let manager = BackupManager(objects: OCTSubmanagerObjectsMock(realm: bed.realm))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Before you came"
        text.isDelivered = true
        text.groupSenderPubkey = Bed.memberA.uppercased()
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = 7
        message.groupHistorySync = true
        message.dateInterval = 1_765_505_400
        message.sortTimestamp = 1_765_509_000
        message.tsrcvd = 1_765_509_000
        message.messageText = text
        let row = try XCTUnwrap(ProfileBackupExport.row(of: message, chat: chat, kind: .group, friend: nil,
                                                        manager: manager))
        XCTAssertEqual(row.timeMs, 1_765_505_400_000, "the time it says")
        XCTAssertTrue(row.synced)
        let back = try XCTUnwrap(ProfileBackup.row(of: ProfileBackup.line(of: row, chat: .group)))
        let made = ProfileBackupRestore.messageObject(of: back, chat: chat, kind: .group, friend: nil,
                                                      keyOfHash: { _ in nil })
        XCTAssertEqual(made.dateInterval, 1_765_505_400, accuracy: 0.001)
        XCTAssertEqual(made.sortTimestamp, 1_765_505_400, accuracy: 0.001, "it stands at the time it says")
        XCTAssertEqual(made.tsrcvd, 0, "a row restored says it came nowhere")
        XCTAssertEqual(made.shownDate().timeIntervalSince1970, 1_765_505_400, accuracy: 0.001)

        message.sortTimestamp = 1_765_505_400.002
        message.tsrcvd = 0
        XCTAssertEqual(try XCTUnwrap(ProfileBackupExport.row(of: message, chat: chat, kind: .group, friend: nil,
                                                             manager: manager)).timeMs, 1_765_505_400_002,
                       "a row of the history of before")
    }

    /// The lines of a chat in a backup go in the order of their times (docs/PROFILE-BACKUP.md 4.7): a row of the
    /// history by the time it says, after the lines of the same time, a file with its file; the other rows keep theirs.
    func testTheRowsOfTheHistoryGoIntoABackupInTheOrderOfTheTimesTheySay() throws {
        let bed = try makeBed("backup order")
        let at: TimeInterval = 1_765_505_400
        try bed.store(try bed.text(Bed.memberB, Int64(at) * 1_000, "Came first"))
        try historyRow(bed, "Said ten minutes before", said: at - 600, came: at + 300)
        let path = bed.directory.appendingPathComponent("sea.jpg")
        try Data([1, 2, 3, 4, 5]).write(to: path)
        let photo = try bed.file(Bed.memberA, Int64(at - 300) * 1_000, Bed.photoOfGeneral, "sea.jpg")
        photo.messageFile?.internalFilePath = path.path
        photo.groupHistorySync = true
        photo.tssent = 0
        photo.sortTimestamp = at + 350
        photo.tsrcvd = at + 350
        try bed.store(photo)
        try historyRow(bed, "Said with the first", said: at, came: at + 400)
        try bed.store(try bed.text(Bed.memberB, Int64(at + 600) * 1_000, "Came last"))

        let manager = BackupManager(objects: OCTSubmanagerObjectsMock(realm: bed.realm))
        let snapshot = try XCTUnwrap(ProfileBackupExport.gather(manager: manager, choice: ProfileBackupExport.Choice()))
        let group = try XCTUnwrap(snapshot.chats.first { $0.kind == .group })
        XCTAssertEqual(group.rows.map { $0.timeMs }, [at - 600, at - 300, at, at, at + 600].map { Int64($0) * 1_000 })
        XCTAssertEqual(group.rows.map { Self.words(of: $0) },
                       ["Said ten minutes before", "sea.jpg", "Came first", "Said with the first", "Came last"])
        let fileAt = try XCTUnwrap(group.rows.firstIndex { Self.words(of: $0) == "sea.jpg" })
        XCTAssertEqual(group.files, [fileAt: ProfileBackupExport.FileRef(path: path.path, size: 5)], "its file with it")
    }

    // MARK: - Helpers

    /// A text of the history of the member `author` dated `said`, relayed, as objcTox stores one.
    @discardableResult
    private func history(_ bed: ForumTopicBed, _ words: String, said: TimeInterval, author: String = Bed.memberA,
                         messageId: OCTToxMessageId = 41) -> OCTMessageAbstract {
        return bed.realmManager.addGroupSyncedMessage(withText: words, type: .normal, chat: bed.chat, peerId: 7,
                                                      peerName: "Member", senderPubkeyHex: author,
                                                      messageId: messageId, dateInterval: said,
                                                      relayerPubkeyHex: Self.relayer)
    }

    /// A photo of the history of the member `author` with the id `id` dated `said`, relayed, as objcTox stores one.
    @discardableResult
    private func historyFile(_ bed: ForumTopicBed, said: TimeInterval, id: String = Bed.photoOfGeneral,
                             author: String = Bed.memberA) -> OCTMessageAbstract {
        return bed.realmManager.addGroupSyncedMessage(withFileName: "sea.jpg", fileSize: 120_000, filePath: "",
                                                      fileType: .ready, chat: bed.chat, peerId: 7, peerName: "Member",
                                                      senderPubkeyHex: author, fileUTI: nil, groupMsgIdHashHex: id,
                                                      dateInterval: said, relayerPubkeyHex: Self.relayer)
    }

    /// A text of the member `author` that came live now, as objcTox stores one.
    @discardableResult
    private func live(_ bed: ForumTopicBed, _ words: String, author: String = Bed.memberB) -> OCTMessageAbstract {
        return bed.realmManager.addGroupMessage(withText: words, type: .normal, chat: bed.chat, peerId: 8,
                                                peerName: "Member", messageId: 31, authorKeyHex: author.lowercased())
    }

    /// A text of the history as this version stores one, written straight: dated by the time it says, `said`,
    /// standing where it came, `came`, and saying it came then; of `Bed.memberA`, or of nobody (a legacy record with
    /// no key) when not `named`.
    @discardableResult
    private func historyRow(_ bed: ForumTopicBed, _ words: String, said: TimeInterval, came: TimeInterval,
                            named: Bool = true) throws -> OCTMessageAbstract {
        let row = try bed.text(Bed.memberA, Int64((said * 1_000).rounded()), words)
        row.groupHistorySync = true
        row.groupRelayerPubkey = Self.relayer
        row.tssent = 0
        row.sortTimestamp = came
        row.tsrcvd = came
        if !named {
            row.groupSenderPeerId = 0
            row.messageText?.groupSenderPubkey = nil
        }
        return try bed.store(row)
    }

    /// A text of a person written in the second `written`, as objcTox stores one that comes.
    @discardableResult
    private func personText(_ bed: ForumTopicBed, _ words: String, in chat: OCTChat, from friend: OCTFriend,
                            written: UInt32) throws -> OCTMessageAbstract {
        return try XCTUnwrap(bed.realmManager.addMessage(withText: words, type: .normal, chat: chat, sender: friend,
                                                         messageId: 0, msgv3HashHex: nil, sentPush: false,
                                                         tssent: written, tsrcvd: 0))
    }

    /// `row` stands where it came, between `from` and `by`, says so, and says `said`: shown so, its copies known by it.
    private func assertCame(_ row: OCTMessageAbstract, from: TimeInterval, by: TimeInterval, saying said: TimeInterval,
                            file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertGreaterThanOrEqual(row.sortTimestamp, from, "it stands before it came", file: file, line: line)
        XCTAssertLessThanOrEqual(row.sortTimestamp, by, "it stands after it came", file: file, line: line)
        XCTAssertEqual(row.tsrcvd, row.sortTimestamp, "it says it came elsewhere", file: file, line: line)
        XCTAssertEqual(row.dateInterval, said, "the time it says", file: file, line: line)
        XCTAssertEqual(row.groupSyncDedupTimestamp, said, "the time its copies are known by", file: file, line: line)
        XCTAssertEqual(row.shownDate().timeIntervalSince1970, said, accuracy: 0.001, "the time it shows", file: file,
                       line: line)
    }

    /// The ids of the rows of the group of `bed` in the order of its chat, oldest first.
    private func idsInTheOrderOfTheChat(_ bed: ForumTopicBed) throws -> [String] {
        let rows = try bed.rowsOfTheGroup()
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        return (rows.value(forKey: "uniqueIdentifier") as? [String]) ?? []
    }

    /// `row` the last message of the chat of `bed`, read until `read`, the chat active when the row came.
    private func setLast(_ row: OCTMessageAbstract, readAt read: TimeInterval, in bed: ForumTopicBed) throws {
        let realm = bed.realm
        realm.beginWriteTransaction()
        bed.chat.lastReadDateInterval = read
        bed.chat.lastMessage = row
        bed.chat.lastActivityDateInterval = row.tsrcvd
        try realm.commitWriteTransaction()
    }

    /// The coordinator of the badges and the iPad's list of chats over the profile of `bed`, with what they read; the
    /// test keeps them.
    private func lists(_ bed: ForumTopicBed)
        -> (NotificationCoordinator, ChatListTableManager, OCTSubmanagerObjectsMock) {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.submanagerGroups = groups
        let chats = OCTSubmanagerChatsMock(realm: bed.realm)
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 420, height: 600))
        table.register(ChatListCell.self, forCellReuseIdentifier: ChatListCell.staticReuseIdentifier)
        let list = ChatListTableManager(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                        submanagerChats: chats, submanagerGroups: groups, submanagerObjects: objects)
        kept += [objects, groups, notifications, chats, table, list]
        settle(0.3)
        return (notifications, list, objects)
    }

    /// The band of what is unread over the rows of the group of `bed`, newest first, as its conversation reads them.
    private func band(_ bed: ForumTopicBed, read: TimeInterval) -> AirUnreadBand {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept.append(objects)
        let messages = objects.messages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                               bed.chat.uniqueIdentifier))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        return AirUnreadBand(messages: messages, lastRead: read)
    }

    /// The words of a line of a backup, or the name of its file.
    private static func words(of row: ProfileBackupRow) -> String {
        switch row.content {
            case .text(let words, _):
                return words
            case .file(let name, _, _, _, _):
                return name
            case .call:
                return "a call"
        }
    }

    /// Lets the main loop run for `seconds`.
    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// The manager of a profile of the test's own as Export profile reads one: its rows through the managers of the
/// tests, and a save that is one by its header. Nothing of it runs.
private final class BackupManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats = OCTSubmanagerChatsMock()
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups = OCTSubmanagerGroupsMock()
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(objects: OCTSubmanagerObjects) {
        self.objects = objects
        super.init()
    }

    func plainToxSaveData() -> Data {
        return ProfileBackup.saveHeader + Data(repeating: 0, count: 8)
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}
