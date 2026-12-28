// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 A deleted message stayed readable in the quote of every reply to it (inbox #10, 27.11), in a group and in Saved
 Messages: a message was answered, then deleted, and the reply still showed its words. A reply
 carries the words it quotes; objcTox now remembers each message it removes by the marks a reply header names its
 message by, the local id and the date, in the same write, and the quote of a reply to it says it was deleted. The
 rule is Android's (ReplyTargetTombstonesTest), case for case.
 */
final class ReplyTargetDeletionTests: XCTestCase {
    private let t: Int64 = 1_764_244_800_000
    /// KHANDAQ (27.12.2026): when a late message below was sent, and when it came here, three hours on.
    private let written: TimeInterval = 1_764_244_800
    private let came: TimeInterval = 1_764_244_800 + 3 * 60 * 60
    /// The key of the member of the group who wrote the late messages below.
    private let memberKey = String(repeating: "5D", count: 32)
    private var directories = [URL]()
    private var kept = [AnyObject]()

    override func tearDown() {
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories.removeAll()
        kept.removeAll()
        super.tearDown()
    }

    private func reply(_ localId: Int64, _ dateMs: Int64) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = localId
        meta.sortTimestampMs = dateMs
        meta.senderName = "Tester"
        meta.previewText = "Lunch at one?"
        return meta
    }

    private func mark(_ localId: Int64, _ dateMs: Int64) -> MessageReplyHelper.ReplyTargetMark {
        return MessageReplyHelper.ReplyTargetMark(localId: localId, dateMs: dateMs)
    }

    private func deleted(_ meta: MessageReplyHelper.ReplyMeta,
                         _ marks: [MessageReplyHelper.ReplyTargetMark],
                         reply replyLocalId: Int64 = 42,
                         live: [MessageReplyHelper.ReplyTargetMark]?) -> Bool {
        return MessageReplyHelper.isTargetDeleted(meta, deleted: marks, replyLocalId: replyLocalId) { _ in live }
    }

    // MARK: - The rule

    func testAReplyWrittenHereSaysItsMessageWasDeleted() {
        // The message was 41, the reply to it is 42 a second later.
        XCTAssertTrue(deleted(reply(41, t), [mark(41, t)], live: [mark(42, t + 1000)]))
        // By its id, even when another message has the very same date.
        XCTAssertTrue(deleted(reply(41, t), [mark(41, t)], live: [mark(40, t)]))
    }

    func testAMessageStillHereWithTheIdIsTheOneQuoted() {
        XCTAssertFalse(deleted(reply(40, t), [mark(41, t)], live: [mark(40, t + 900)]))
    }

    func testAReplyFromAnotherDeviceNamesItsMessageByTheDateAndTheNearestWins() {
        // Another device's ids mean nothing here: 7 is no message of ours.
        XCTAssertTrue(deleted(reply(7, t + 300), [mark(41, t)], reply: 50, live: [mark(43, t + 2000)]))
        XCTAssertFalse(deleted(reply(7, t + 2100), [mark(41, t)], reply: 50, live: [mark(43, t + 2000)]))
        // As far from both: the quote stays as it came.
        XCTAssertFalse(deleted(reply(7, t + 1000), [mark(41, t)], reply: 50, live: [mark(43, t + 2000)]))
    }

    func testTheReplyItselfAndARowBeingDeletedAreNoCandidates() {
        XCTAssertTrue(deleted(reply(7, t + 1500), [mark(41, t)], live: [mark(42, t + 1600)]))
        XCTAssertTrue(deleted(reply(41, t), [mark(41, t)], live: [mark(41, t)]))
    }

    func testWithTheChatUnknownOnlyTheIdTells() {
        XCTAssertTrue(deleted(reply(41, t), [mark(41, t)], live: nil))
        XCTAssertFalse(deleted(reply(7, t), [mark(41, t)], live: nil))
    }

    func testAQuoteWithoutADateOrFarFromEveryDeletionStays() {
        let notAsked: (Int64) -> [MessageReplyHelper.ReplyTargetMark]? = { _ in
            XCTFail("the messages of the chat are read only when a deletion is near the date")
            return []
        }
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(reply(41, 0), deleted: [mark(41, t)], replyLocalId: 42, live: notAsked))
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(reply(41, -5), deleted: [mark(41, t)], replyLocalId: 42, live: notAsked))
        var legacy = reply(41, t)
        legacy.legacyQuote = true
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(legacy, deleted: [mark(41, t)], replyLocalId: 42, live: notAsked))
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(reply(41, t + MessageReplyHelper.replyTargetWindowMs + 1),
                                                          deleted: [mark(41, t)], replyLocalId: 42, live: notAsked))
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(reply(41, t), deleted: [], replyLocalId: 42, live: notAsked))
        // A header from elsewhere may carry any number: the far end of the range is no crash.
        XCTAssertFalse(MessageReplyHelper.isTargetDeleted(reply(41, Int64.max), deleted: [mark(41, t)], replyLocalId: 42,
                                                          live: notAsked))
    }

    // MARK: - What the reply keeps and says

    func testADraftKeptBeforeReadsAsBeforeAndTheFlagIsNeverKept() throws {
        let earlier = #"{"localMessageId":41,"senderPubkeyTail":"AB12AB12","sortTimestampMs":1764244800000,"senderName":"Tester","previewText":"Lunch at one?","legacyQuote":false}"#
        let meta = try JSONDecoder().decode(MessageReplyHelper.ReplyMeta.self, from: Data(earlier.utf8))
        XCTAssertEqual(meta.localMessageId, 41)
        XCTAssertEqual(meta.previewText, "Lunch at one?")
        XCTAssertFalse(meta.targetDeleted)

        var marked = meta
        marked.targetDeleted = true
        let json = String(decoding: try JSONEncoder().encode(marked), as: UTF8.self)
        XCTAssertFalse(json.contains("targetDeleted"))
        XCTAssertEqual(MessageReplyHelper.encode(marked, bodyText: "Sure"), MessageReplyHelper.encode(meta, bodyText: "Sure"))
    }

    func testTheQuoteOfADeletedMessageIsHeardAsItIsShown() {
        var meta = reply(41, t)
        meta.targetDeleted = true
        let spoken = MessageReplyHelper.spokenQuote(meta)
        XCTAssertEqual(spoken, String(localized: "chat_reply_header", NameDisplay.isolate("Tester")) + ", "
                       + String(localized: "chat_reply_deleted"))
        XCTAssertFalse(spoken?.contains("Lunch at one?") ?? true)
        XCTAssertNotEqual(String(localized: "chat_reply_deleted"), "chat_reply_deleted")
    }

    func testTheMarksObjcToxKeepsAreReadAndOneItCannotReadIsLeftOut() {
        let uniqueIdentifier = "1F0B8E2C-5D3A-4C61-9E0A-6B2D7C4E8F10"
        let marks = MessageReplyHelper.replyTargetMarks(fromLines: ["\(t) \(uniqueIdentifier)", "x y", "0 abc", "\(t)", "", "-4 abc"])
        XCTAssertEqual(marks, [mark(MessageReplyHelper.stableLocalId(uniqueIdentifier), t)])
    }

    // MARK: - objcTox and the chat

    func testARemovedMessageIsRememberedInTheSameWriteAndTheReplyToItSaysSo() throws {
        let (chat, realmManager) = try makeChat()
        let question = try store("Lunch at one?", at: 1_764_244_800.25, in: chat, realmManager)
        let other = try store("Another one", at: 1_764_244_830, in: chat, realmManager)
        let answer = try store("Sure", at: 1_764_244_801.5, in: chat, realmManager)
        let questionMeta = reply(MessageReplyHelper.stableLocalId(question.uniqueIdentifier),
                                   try XCTUnwrap(MessageReplyHelper.replyDateMs(question.dateInterval)))
        let otherMeta = reply(MessageReplyHelper.stableLocalId(other.uniqueIdentifier),
                              try XCTUnwrap(MessageReplyHelper.replyDateMs(other.dateInterval)))
        let questionLine = "\(questionMeta.sortTimestampMs) \(question.uniqueIdentifier!)"
        let chatId: String = chat.uniqueIdentifier
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)

        XCTAssertEqual(targets.marked(questionMeta, of: answer, in: messages)?.targetDeleted, false)

        realmManager.removeMessages([question])
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId), [questionLine])
        // Read once until the chat's messages change.
        XCTAssertEqual(targets.marked(questionMeta, of: answer, in: messages)?.targetDeleted, false)
        targets.reset()
        XCTAssertEqual(targets.marked(questionMeta, of: answer, in: messages)?.targetDeleted, true)
        XCTAssertEqual(targets.marked(otherMeta, of: answer, in: messages)?.targetDeleted, false)
        XCTAssertNil(targets.marked(nil, of: answer, in: messages))

        // Another chat has deletions of its own.
        let (elsewhere, _) = try makeChat(realmManager)
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: elsewhere.uniqueIdentifier), [])

        // A removal of the whole conversation takes them with the replies.
        realmManager.removeAllMessages(in: chat, removeChat: false)
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId), [])
    }

    func testAReplyFromAnotherDeviceIsWeighedAgainstTheMessagesStillInTheChat() throws {
        let (chat, realmManager) = try makeChat()
        let question = try store("Lunch at one?", at: 1_764_244_800, in: chat, realmManager)
        let nextQuestion = try store("Or at two?", at: 1_764_244_802, in: chat, realmManager)
        let answer = try store("Sure", at: 1_764_244_812, in: chat, realmManager)
        let deletedMs = try XCTUnwrap(MessageReplyHelper.replyDateMs(question.dateInterval))
        let liveMs = try XCTUnwrap(MessageReplyHelper.replyDateMs(nextQuestion.dateInterval))
        let chatId: String = chat.uniqueIdentifier
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)
        realmManager.removeMessages([question])

        // The query of the chat finds the message still there within the window, its edge included, and no further.
        XCTAssertEqual(ChatDeletedReplyTargets.messages(near: liveMs, in: messages).map { $0.dateMs }, [liveMs])
        let window = MessageReplyHelper.replyTargetWindowMs
        XCTAssertEqual(ChatDeletedReplyTargets.messages(near: liveMs - window, in: messages).map { $0.dateMs }, [liveMs])
        XCTAssertEqual(ChatDeletedReplyTargets.messages(near: liveMs - window - 1, in: messages).count, 0)

        // Another device's ids mean nothing here (7); its date of a message is ours give or take.
        XCTAssertEqual(targets.marked(reply(7, deletedMs + 300), of: answer, in: messages)?.targetDeleted, true)
        XCTAssertEqual(targets.marked(reply(7, liveMs - 200), of: answer, in: messages)?.targetDeleted, false)
    }

    func testAChatKeepsItsNewestRemovals() throws {
        let (chat, realmManager) = try makeChat()
        var rows = [OCTMessageAbstract]()
        // One write for them all: a write of its own for each takes seconds.
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for i in 0..<503 {
            rows.append(try store("m\(i)", at: 1_764_244_800 + TimeInterval(i * 60), in: chat, realmManager))
        }
        try realm.commitWriteTransaction()
        let lines = rows.map { "\(MessageReplyHelper.replyDateMs($0.dateInterval)!) \($0.uniqueIdentifier!)" }
        realmManager.removeMessages(Array(rows[0..<3]))
        realmManager.removeMessages(Array(rows[3...]))
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chat.uniqueIdentifier),
                       Array(lines[3...]))
    }

    // MARK: - A message that came late (docs/MESSAGE-TIME-AND-EDITS.md section 2.4)

    // KHANDAQ (27.12.2026): a message that came late is shown by when it was sent, and the head of a reply written here
    // names it by that moment. Its mark kept when it came, hours from the head: the quote of a reply to it went on
    // saying its words, and a tap said it was not on this device. Android keeps a deletion by the time of the head
    // (HelperReply.replyDate) and reads the rows near a head by both their times.

    func testATextOfAMemberThatWaitedIsMarkedByTheMomentItIsShown() throws {
        // Written on its author's device three hours before it came (MSG-35, 02 69).
        let (chat, realmManager) = try makeChat()
        let waited = try theirs("The meeting moved to six", sentAt: written, in: chat, realmManager)
        XCTAssertEqual(try assertMarkedAsTheHeadNamesIt(waited, in: chat, realmManager), Int64(written * 1000))
    }

    func testALateFileOfAMemberIsMarkedByTheMomentItIsShown() throws {
        // Its packets say when it was sent (`created`, GRP-24); it came three hours later.
        let (chat, realmManager) = try makeChat()
        let file = try theirs(file: "notes.pdf", sentAt: written, in: chat, realmManager)
        XCTAssertEqual(try assertMarkedAsTheHeadNamesIt(file, in: chat, realmManager), Int64(written * 1000))
    }

    func testALateTextOfAPersonIsMarkedByTheMomentItIsShown() throws {
        // Its trailer says when it was sent; it came three hours later (inbox #198).
        let (chat, person, realmManager) = try makePersonChat()
        let late = try theirs("The meeting moved to six", sentAt: written, from: person, in: chat, realmManager)
        XCTAssertEqual(try assertMarkedAsTheHeadNamesIt(late, in: chat, realmManager, friend: person),
                       Int64(written * 1000))
    }

    func testALiveTextThatWaitedIsNotTakenForTheDeletedOneBesideIt() throws {
        // A text of a member that came at once and was deleted here, and one written a second after it that waited on
        // its author's device and came three hours later. A reply from another device names the second by when it was
        // written: it is still here, nearer than the deletion, and the quote stays as it came. Read by when it came,
        // it was not near, and the deletion beside it made the quote say "Deleted message".
        let (chat, realmManager) = try makeChat()
        let gone = try theirs("Is the hall free?", sentAt: 0, cameAt: written - 1, in: chat, realmManager)
        try theirs("The meeting moved to six", sentAt: written, in: chat, realmManager)
        let answer = try store("Fine", at: came + 60, in: chat, realmManager)
        let goneMs = try XCTUnwrap(MessageReplyHelper.replyDateMs(gone.dateInterval))
        let chatId: String = chat.uniqueIdentifier
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)
        realmManager.removeMessages([gone])

        XCTAssertEqual(targets.marked(reply(7, Int64(written * 1000)), of: answer, in: messages)?.targetDeleted, false)
        // A head nearer the deleted one says it was deleted.
        XCTAssertEqual(targets.marked(reply(7, goneMs + 200), of: answer, in: messages)?.targetDeleted, true)
    }

    func testTheMessagesNearAHeadAreThoseShownNearIt() throws {
        let (chat, realmManager) = try makeChat()
        let waited = try theirs("The meeting moved to six", sentAt: written, in: chat, realmManager)
        let messages = try results(of: chat, realmManager)
        let writtenMs = Int64(written * 1000)

        XCTAssertEqual(ChatDeletedReplyTargets.messages(near: writtenMs, in: messages),
                       [mark(MessageReplyHelper.stableLocalId(waited.uniqueIdentifier), writtenMs)])
        // Not near when it came: it is shown three hours before.
        XCTAssertEqual(ChatDeletedReplyTargets.messages(near: Int64(came * 1000), in: messages), [])
    }

    func testTheCaptionOfALatePictureSavedEmptyNamesThePicture() throws {
        // A member's photo that came three hours after it was sent (GRP-24), and its caption, which the group's
        // history brought dated a second after the photo. The caption is saved empty, which goes as the delete of its
        // text: a reply from another device that quotes the caption names the photo now, a message having been
        // deleted here in the while of its caption. Dated by when it came, the photo stood three hours from that
        // deletion, and the quote kept the old words.
        let (chat, realmManager) = try makeChat()
        try theirs(file: "photo.jpg", sentAt: written, in: chat, realmManager)
        let caption = try theirs("Look at this", sentAt: 0, cameAt: written + 1, historyRow: true,
                                 in: chat, realmManager)
        let answer = try store("Nice", at: came + 60, in: chat, realmManager)
        realmManager.removeMessages([caption])
        let chatId: String = chat.uniqueIdentifier
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId).count, 1)
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)
        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = 7
        head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(memberKey)
        head.sortTimestampMs = Int64(written * 1000)
        head.previewText = "Look at this"
        let ownTail = MessageReplyHelper.pubkeyTail(String(repeating: "1E", count: 32))
        let headsChat = ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: messages) },
                                        reply: answer,
                                        authors: .group(ownTail: ownTail),
                                        names: ReplyAuthorNames([]),
                                        ownTail: ownTail,
                                        isGroup: true,
                                        withholds: { _ in false },
                                        deletedWithin: { targets.deleted(fromMs: $0, toMs: $1) })

        XCTAssertEqual(ReplyHeads.words(of: head, in: headsChat), .pictureName(String(localized: "media_label_photo")))
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG near the head of a reply is no picture, as on every
    /// client: a quote of its caption deleted here names no photo. A photo beside it stays one.
    func testAnSVGNearTheHeadOfAReplyIsNoPicture() throws {
        let (chat, realmManager) = try makeChat()
        let drawing = try theirs(file: "drawing.svg", sentAt: written, in: chat, realmManager)
        let photo = try theirs(file: "photo.jpg", sentAt: written, in: chat, realmManager)
        func picture(_ message: OCTMessageAbstract) -> String? {
            return ReplyHeads.near(message, authors: .group(ownTail: nil), isGroup: true, names: ReplyAuthorNames([]),
                                   withholds: { _ in false }).picture?.name
        }

        XCTAssertNil(picture(drawing), "an SVG is a photo")
        XCTAssertEqual(picture(photo), String(localized: "media_label_photo"))
    }

    func testATextOfAPersonWhoseClockIsAheadIsMarkedByTheSecondItSays() throws {
        // KHANDAQ (MSG-47, version 11): its trailer says a minute after it came; it came live and stands where it came,
        // shown when it came, and the head of a reply written here names it by the second it says (2.4.3). Kept by the
        // moment it is shown, its mark stood a minute from that head, and the quote went on saying its words.
        let (chat, person, realmManager) = try makePersonChat()
        let ahead = try theirs("The meeting moved to six", sentAt: written + 60, cameAt: written, from: person,
                               in: chat, realmManager)
        XCTAssertEqual(try assertMarkedAsTheHeadNamesIt(ahead, in: chat, realmManager, friend: person),
                       Int64((written + 60) * 1000))
    }

    func testALiveTextOfAPersonThatWaitedIsNotTakenForTheDeletedOneBesideIt() throws {
        // KHANDAQ (MSG-47, version 11): a text of the person that came at once and was deleted here, and one written a
        // second after it that waited on their device and came three hours later, live: it stands where it came, shown
        // 2 s before it came, and a reply names it by the second it says. Still here and nearer than the deletion, the
        // quote stays as it came. Dated by the moment it is shown, it was not near, and the deletion beside it made the
        // quote say "Deleted message".
        let (chat, person, realmManager) = try makePersonChat()
        let gone = try theirs("Is the hall free?", sentAt: 0, cameAt: written - 1, from: person, in: chat, realmManager)
        try theirs("The meeting moved to six", sentAt: written, from: person, in: chat, realmManager)
        let answer = try store("Fine", at: came + 60, in: chat, realmManager)
        let goneMs = try XCTUnwrap(MessageReplyHelper.replyDateMs(gone.dateInterval))
        let chatId: String = chat.uniqueIdentifier
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)
        realmManager.removeMessages([gone])

        XCTAssertEqual(targets.marked(reply(7, Int64(written * 1000)), of: answer, in: messages)?.targetDeleted, false)
        // A head nearer the deleted one says it was deleted.
        XCTAssertEqual(targets.marked(reply(7, goneMs + 200), of: answer, in: messages)?.targetDeleted, true)
    }

    /// `message` is answered here, then deleted here: its mark keeps the time the head of the reply names it by, and
    /// the quote says it was deleted. That time, in ms.
    private func assertMarkedAsTheHeadNamesIt(_ message: OCTMessageAbstract,
                                              in chat: OCTChat,
                                              _ realmManager: OCTRealmManager,
                                              friend: OCTFriend? = nil,
                                              file: StaticString = #filePath,
                                              line: UInt = #line) throws -> Int64 {
        let own = ChatReplyController.OwnAuthor(name: nil, publicKey: nil)
        let author = { (uniqueIdentifier: String) in uniqueIdentifier == friend?.uniqueIdentifier ? friend : nil }
        let head = try XCTUnwrap(ChatReplyController.replyMeta(for: message, own: own, friend: author),
                                 file: file, line: line)
        let id: String = message.uniqueIdentifier
        let answer = try store("Fine", at: message.dateInterval + 60, in: chat, realmManager)
        let chatId: String = chat.uniqueIdentifier
        let targets = ChatDeletedReplyTargets { realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId) }
        let messages = try results(of: chat, realmManager)

        realmManager.removeMessages([message])
        XCTAssertEqual(realmManager.deletedReplyTargets(inChatWithUniqueIdentifier: chatId),
                       ["\(head.sortTimestampMs) \(id)"], file: file, line: line)
        XCTAssertEqual(targets.marked(head, of: answer, in: messages)?.targetDeleted, true, file: file, line: line)
        return head.sortTimestampMs
    }

    // MARK: - A profile of its own

    private func makeChat(_ existing: OCTRealmManager? = nil) throws -> (OCTChat, OCTRealmManager) {
        let realmManager: OCTRealmManager
        if let existing = existing {
            realmManager = existing
        }
        else {
            let directory = FileManager.default.temporaryDirectory
                .appendingPathComponent("reply-targets-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
            directories.append(directory)
            let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
            kept.append(realmManager)
        }
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        realmManager.add(chat)
        return (chat, realmManager)
    }

    @discardableResult
    private func store(_ text: String,
                       at date: TimeInterval,
                       in chat: OCTChat,
                       _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageText = messageText
        let realm: RLMRealm = realmManager.realm
        if realm.inWriteTransaction {
            realm.add(message)
        }
        else {
            realmManager.add(message)
        }
        return message
    }

    /// A chat with one person, in a profile of its own (makeChat's, whose group these tests leave alone).
    private func makePersonChat() throws -> (OCTChat, OCTFriend, OCTRealmManager) {
        let (_, realmManager) = try makeChat()
        let person = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        person.nickname = ""
        person.publicKey = String(repeating: "7A", count: 32)
        person.capabilities2 = ""
        realmManager.add(person)
        return (try XCTUnwrap(realmManager.getOrCreateChat(with: person)), person, realmManager)
    }

    /// A message from someone else as objcTox keeps it: when it came (`cameAt`, `came` unless given: dateInterval and
    /// sortTimestamp, where it stands) and when it says it was sent (`sentAt`, tssent, 0 for nothing): a member's text
    /// that waited (MSG-35), a member's file by its `created` (GRP-24), a person's text by its trailer (inbox #198).
    /// From `person` in a chat with one; else from the member of `memberKey`, or a row the group's history brought
    /// (`historyRow`). A file named `name` when one is given, else the text `words`.
    @discardableResult
    private func theirs(_ words: String = "",
                        file name: String? = nil,
                        sentAt: TimeInterval,
                        cameAt: TimeInterval? = nil,
                        from person: OCTFriend? = nil,
                        historyRow: Bool = false,
                        in chat: OCTChat,
                        _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = cameAt ?? came
        message.sortTimestamp = message.dateInterval
        message.tssent = sentAt
        if let person = person {
            message.senderUniqueIdentifier = person.uniqueIdentifier
        }
        else if historyRow {
            message.groupHistorySync = true
        }
        else {
            message.groupSenderPeerId = 9
        }
        if let name = name {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = name
            file.internalFilePath = "Documents/reply-targets/\(name)"
            file.fileType = .ready
            if person == nil {
                file.groupSenderPubkey = memberKey.lowercased()
            }
            message.messageFile = file
        }
        else {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = words
            text.isDelivered = true
            if person == nil {
                text.groupSenderPubkey = memberKey
            }
            message.messageText = text
        }
        realmManager.add(message)
        XCTAssertFalse(message.isOutgoing())
        return message
    }

    /// The chat's messages as the chat controllers hold them.
    private func results(of chat: OCTChat, _ realmManager: OCTRealmManager) throws -> Results<OCTMessageAbstract> {
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        let rows = realmManager.objects(with: messageClass,
                                        predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
        return Results<OCTMessageAbstract>(results: try XCTUnwrap(rows))
    }
}
