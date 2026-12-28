// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 4 and 5): a text of a topic is read as the text after its
/// block by every reader of a text: what its bubble shows, the head of its reply and its mentions
/// (GroupMentionHelper.parse, MessageReplyHelper.parse, which the head over a quote reads its time from), what is copied,
/// quoted and forwarded and what the list of chats shows (MessageReplyHelper.plainBody), the notification and the b and
/// the m of a push preview (GroupMentionHelper.notificationPreviewText, OCTPushPreview.mentionedMemberKeys), the search
/// in a chat (MessageSearchHighlighter.shownWords) and in all chats (GlobalChatSearch.messageRows), a large emoji
/// (AirLargeEmoji), and an edit, which keeps the block as the markup before the words. The texts are the vectors
/// "blocks" of tools/topics/topic_vectors.json whose block reads; the block itself is never shown.
final class ForumTopicReadersTests: XCTestCase {
    private struct Case {
        let id: String
        let text: String
        let topic: String
        let rest: String
    }

    private var directories: [URL] = []

    override func tearDown() {
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    private func cases() throws -> [Case] {
        let vectors = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        let blocks = try XCTUnwrap(vectors["blocks"] as? [[String: Any]])
        let read: [Case] = blocks.compactMap { one in
            guard let expect = one["expect"] as? [String: Any], let topic = expect["topic"] as? String,
                  let id = one["id"] as? String, let text = one["text"] as? String,
                  let rest = expect["rest"] as? String else {
                return nil
            }
            return Case(id: id, text: text, topic: topic, rest: rest)
        }
        XCTAssertGreaterThanOrEqual(read.count, 10)
        return read
    }

    /// A text of a member of a group, as the app's objcTox makes its row.
    private func row(_ text: String) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = 7
        message.dateInterval = 1_798_106_400
        message.sortTimestamp = message.dateInterval
        message.messageText = messageText
        return message
    }

    private func keys(_ parsed: GroupMentionHelper.ParsedGroupText) -> [String] {
        return parsed.mentions.map { $0.pubkey.uppercased() + ":" + $0.handle }
    }

    private var unknownFormat: String {
        return String(localized: "air_message_unknown_format")
    }

    func testEveryReaderReadsATextOfATopicAsTheTextAfterItsBlock() throws {
        var replies = 0
        for one in try cases() {
            let id = one.id
            let read = GroupMentionHelper.parse(one.text)
            if one.rest.isEmpty {
                // Rule 4: a block with nothing after it says so, as markup with nothing after it does.
                XCTAssertEqual(read.bodyText, unknownFormat, id)
                XCTAssertNil(read.reply, id)
                XCTAssertTrue(read.mentions.isEmpty, id)
                XCTAssertEqual(MessageReplyHelper.plainBody(for: try row(one.text)), unknownFormat, id)
                XCTAssertEqual(GroupMentionHelper.notificationPreviewText(one.text), unknownFormat, id)
                continue
            }
            let rest = GroupMentionHelper.parse(one.rest)
            XCTAssertEqual(read.bodyText, rest.bodyText, "\(id): the words")
            XCTAssertFalse(read.bodyText.contains("[KQ|t|"), "\(id): no block shown")
            XCTAssertEqual(keys(read), keys(rest), "\(id): the mentions")
            XCTAssertEqual(read.reply != nil, rest.reply != nil, "\(id): a reply")
            if let expected = rest.reply {
                replies += 1
                XCTAssertEqual(read.reply?.senderPubkeyTail, expected.senderPubkeyTail, id)
                XCTAssertEqual(read.reply?.sortTimestampMs, expected.sortTimestampMs, id)
                XCTAssertEqual(read.reply?.senderName, expected.senderName, id)
                XCTAssertEqual(read.reply?.previewText, expected.previewText, id)
                XCTAssertEqual(read.reply?.legacyQuote, expected.legacyQuote, id)
            }
            let head = MessageReplyHelper.parse(one.text)
            XCTAssertEqual(head.bodyText, MessageReplyHelper.parse(one.rest).bodyText, "\(id): the body")
            XCTAssertEqual(head.reply?.sortTimestampMs, MessageReplyHelper.parse(one.rest).reply?.sortTimestampMs,
                           "\(id): the time of its reply head")
            XCTAssertEqual(MessageReplyHelper.plainBody(for: try row(one.text)),
                           MessageReplyHelper.plainBody(for: try row(one.rest)), "\(id): copied, quoted, the list of chats")
            XCTAssertEqual(GroupMentionHelper.notificationPreviewText(one.text),
                           GroupMentionHelper.notificationPreviewText(one.rest), "\(id): the notification, the b of a push")
            XCTAssertEqual(OCTPushPreview.mentionedMemberKeys(inText: one.text),
                           OCTPushPreview.mentionedMemberKeys(inText: one.rest), "\(id): the m of a push")
            XCTAssertEqual(MessageSearchHighlighter.shownWords(ofText: one.text),
                           MessageSearchHighlighter.shownWords(ofText: one.rest), "\(id): the search in the chat")
        }
        XCTAssertGreaterThanOrEqual(replies, 2, "the vectors hold replies of a topic")
    }

    /// Rule 2: every edit carries the block again: it is the markup before the words, kept byte for byte.
    func testAnEditOfATextOfATopicKeepsItsBlock() throws {
        for one in try cases() where !one.rest.isEmpty {
            let block = String(String.UnicodeScalarView(one.text.unicodeScalars.dropLast(one.rest.unicodeScalars.count)))
            XCTAssertTrue(block.hasPrefix("[KQ|t|\(one.topic)]"), one.id)
            let edited = GroupMentionHelper.editableParts(one.text)
            let alone = GroupMentionHelper.editableParts(one.rest)
            XCTAssertEqual(edited.markup, block + alone.markup, "\(one.id): the markup")
            XCTAssertEqual(edited.body, alone.body, "\(one.id): the words")
            let direct = MessageReplyHelper.editableParts(one.text)
            let directAlone = MessageReplyHelper.editableParts(one.rest)
            XCTAssertEqual(direct.markup, block + directAlone.markup, "\(one.id): the markup between two people")
            XCTAssertEqual(direct.body, directAlone.body, "\(one.id): the words between two people")
        }
    }

    /// A large emoji of a topic is drawn as one of General: large, and in a run of its own.
    func testALargeEmojiOfATopicStandsAloneAsOneOfGeneral() throws {
        let heart = "\u{2764}\u{FE0F}"
        XCTAssertTrue(AirLargeEmoji.stands(in: try row(heart)))
        XCTAssertTrue(AirLargeEmoji.stands(in: try row("[KQ|t|91afa260d5159acd]\n" + heart)))
        // Words after the block are words, as words are.
        XCTAssertFalse(AirLargeEmoji.stands(in: try row("[KQ|t|91afa260d5159acd]\nHello")))
        // A block that does not read is no block: the text is read whole, as today.
        XCTAssertFalse(AirLargeEmoji.stands(in: try row("[KQ|t|91AFA260D5159ACD]\n" + heart)))
    }

    /// A block that does not read is no block: a reply after it is not read as one, as on every client today.
    func testAReplyAfterABlockThatDoesNotReadIsNoReply() {
        let head = "[KQ|5|AB12CD34|1798106400000|Amina]\nquoted words\n[KQ/end]\nmy reply"
        XCTAssertEqual(MessageReplyHelper.parse(head).reply?.sortTimestampMs, 1_798_106_400_000)
        for block in ["[KQ|t|91AFA260D5159ACD]\n", "[KQ|t|0000000000000000]\n", "[KQ|t|91afa260d5159ac]\n"] {
            XCTAssertNil(GroupMentionHelper.parse(block + head).reply, block)
            XCTAssertNil(MessageReplyHelper.parse(block + head).reply, block)
        }
    }

    /// Rule 5: the search of all chats finds a text of a topic by what follows its block, never by the block alone.
    func testTheSearchOfAllChatsFindsNoTextByItsBlockAlone() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forum-topic-readers-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let chat = realmManager.getOrCreateGroupChat(withGroupNumber: 3,
                                                     chatIdHex: String(repeating: "AB", count: 32),
                                                     groupName: "Lessons",
                                                     privacyState: .private)
        _ = realmManager.addGroupMessage(withText: "[KQ|t|91afa260d5159acd]\nHello", type: .normal, chat: chat,
                                         peerId: 7, peerName: "Amina", messageId: 11)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        func found(_ query: String) -> [String] {
            let messages = realmManager.objects(with: messageClass, predicate: GlobalChatSearch.messagesPredicate(query))
            return (GlobalChatSearch.messageRows(of: messages, query: query) ?? []).map { $0.snippet }
        }
        // The store finds the text by its block too; the rows the search shows are those its words say.
        XCTAssertEqual(realmManager.objects(with: messageClass,
                                            predicate: GlobalChatSearch.messagesPredicate("91afa260d5159acd")).count, 1)
        XCTAssertEqual(found("Hello"), ["Hello"])
        XCTAssertEqual(found("91afa260d5159acd"), [])
        XCTAssertEqual(found("KQ|t"), [])
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 10; docs/CHAT-SEARCH.md section 2 rule 2, for both searches): an
/// event of a topic taken is a line of the service in this device's words, found by nothing, not by the sentence its
/// writer's client wrote either; one not taken is a text, found by the sentence it shows after its head, never by the
/// head. As Android's ChatSearchWordsTest and AirRepository.findMessages.
final class ForumTopicEventSearchTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    /// The two members of the group of the bed, by their keys.
    private static let first = String(repeating: "22", count: 32)
    private static let second = String(repeating: "33", count: 32)

    /// The search in a chat: what its steps and its list find a message by (MessageSearchHighlighter.searched).
    func testTheSearchInAChatFindsAnEventOfATopicByTheLineItShows() throws {
        let bed = try makeBed("event-search-chat")
        let taken = try bed.text(Self.first, Bed.t, TopicEvents.newLessons())
        taken.forumTopicTaken = true
        try bed.store(taken)
        let notTaken = try bed.store(try bed.text(Self.second, Bed.t + 1_000, TopicEvents.newNews(at: 1_798_106_000)))

        XCTAssertNil(MessageSearchHighlighter.searchedWords(of: taken), "an event taken is a line of the service")
        for word in ["Lessons", "New topic", "KQ"] {
            XCTAssertFalse(MessageSearchHighlighter.messageMatches(taken, query: word), "an event taken by \(word)")
        }
        XCTAssertEqual(MessageSearchHighlighter.searchedWords(of: notTaken), "New topic: \u{00AB}News\u{00BB}")
        for word in ["News", "news", "NEW TOPIC", "c: \u{00AB}N", "\u{00BB}"] {
            XCTAssertTrue(MessageSearchHighlighter.messageMatches(notTaken, query: word), word)
        }
        for head in ["[KQ", "kq|tc", "5e36ec6f", "|new|", "1798106000", "TmV3cw", "]"] {
            XCTAssertFalse(MessageSearchHighlighter.messageMatches(notTaken, query: head), "by its head: \(head)")
        }
    }

    /// The search of the list of chats (GlobalChatSearch): an event taken is left out by its row; one not taken is
    /// found by the sentence after its head alone, which its hit shows, never by the head; one with nothing after its
    /// head by nothing, not by the words that say its form cannot be shown.
    func testTheSearchOfTheChatsFindsAnEventNotTakenByItsSentenceAlone() throws {
        let bed = try makeBed("event-search-list")
        let taken = try bed.text(Self.first, Bed.t, TopicEvents.newLessons())
        taken.forumTopicTaken = true
        try bed.store(taken)
        try bed.store(try bed.text(Self.second, Bed.t + 1_000, TopicEvents.newNews(at: 1_798_106_000)))
        let headAlone = "[KQ|tc|\(Bed.lessons)|close|1798106500||]"
        try bed.store(try bed.text(Self.second, Bed.t + 2_000, headAlone))

        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        func found(_ query: String) -> [String] {
            let messages = bed.realmManager.objects(with: messageClass,
                                                    predicate: GlobalChatSearch.messagesPredicate(query))
            return (GlobalChatSearch.messageRows(of: messages, query: query) ?? []).map { $0.snippet }
        }
        XCTAssertEqual(found("Lessons"), [], "an event taken is found by nothing")
        let news = "New topic: \u{00AB}News\u{00BB}"
        for word in ["News", "news", "NEW TOPIC", "c: \u{00AB}N", "\u{00BB}"] {
            XCTAssertEqual(found(word), [news], word)
        }
        for head in ["[KQ", "kq|tc", "5e36ec6f", "|new|", "1798106000", "TmV3cw", "]"] {
            XCTAssertEqual(found(head), [], "by its head: \(head)")
        }
        // Whatever of its head the store finds it by, the words that stand for a form not shown find nothing.
        let unknown = String(localized: "air_message_unknown_format")
        for letter in Set(headAlone.lowercased().filter { $0.isLetter || $0.isNumber }) {
            XCTAssertFalse(found(String(letter)).contains(unknown), "an event with nothing after its head by \(letter)")
        }
    }
}
