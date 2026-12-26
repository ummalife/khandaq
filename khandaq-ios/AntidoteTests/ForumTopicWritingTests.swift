// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 1 to 4 and rule 53, docs/LONG-TEXTS.md 7.1): a text of ours in
 a topic. The block of the topic opens every part of every message, each part holding the 1348 bytes left after it, from
 the field, the location pin and the queue; a text goes into the topic of the message its reply answers, from the feed
 too, else into the place's, and a reply keeps that topic, off the wire. General and a group without topics go as
 before.
 */
final class ForumTopicWritingTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let block = "[KQ|t|91afa260d5159acd]\n"

    private var kept: [AnyObject] = []

    override func tearDown() {
        // What the test made goes before its profile, which the case removes.
        kept = []
        super.tearDown()
    }

    /// Rules 1 and 3: the block of a topic is 24 bytes, and a part of a topic holds the 1348 bytes of the 1372 of a
    /// message of the group it leaves; General writes none. A head of 1348 bytes leaves the first part of a topic no
    /// room for words, as one of 1372 does in General.
    func testAPartOfATopicHoldsWhatAMessageHoldsAfterTheBlock() {
        XCTAssertEqual(ForumTopicWriting.block(of: Bed.lessons), Self.block)
        XCTAssertEqual(ForumTopicWriting.block(of: Bed.lessons).utf8.count, 24)
        XCTAssertEqual(ForumTopicWriting.block(of: nil), "")
        XCTAssertEqual(ForumTopicWriting.block(of: "91AFA260D5159ACD"), "", "an id in capitals is no topic")
        XCTAssertEqual(AirGroupComposeLimit.room(inTopic: Bed.lessons), 1348)
        XCTAssertEqual(AirGroupComposeLimit.room(inTopic: nil), 1372)
        XCTAssertTrue(AirGroupComposeLimit.headFits(String(repeating: "h", count: 1347), topic: Bed.lessons))
        XCTAssertFalse(AirGroupComposeLimit.headFits(String(repeating: "h", count: 1348), topic: Bed.lessons))
        XCTAssertTrue(AirGroupComposeLimit.headFits(String(repeating: "h", count: 1348), topic: nil))
        XCTAssertFalse(AirGroupComposeLimit.headFits(String(repeating: "h", count: 1372), topic: nil))
    }

    /// 1400 characters into a topic: one message in two parts, of 1348 and 52 bytes of words, each opening with the
    /// block, in one hand-over.
    func testATextOfATopicOpensEveryPartWithItsBlock() throws {
        let groups = TopicTextRecorder()
        let chat = try Self.group()
        let text = String(repeating: "x", count: 1400)

        GroupWholeSend.send(text, as: AirTextLimit.groupMessages(of: text, headUnits: 0,
                                                                 room: AirGroupComposeLimit.room(inTopic: Bed.lessons)),
                            to: chat, with: groups, topic: Bed.lessons)

        let x = { (count: Int) in String(repeating: "x", count: count) }
        XCTAssertEqual(groups.texts, [[[Self.block + x(1348), Self.block + x(52)]]])
        XCTAssertTrue(groups.texts.joined().joined().allSatisfy { $0.utf8.count <= AirGroupComposeLimit.bytes })

        // A text the group gets by its words, cut as the sender cuts it: so too.
        GroupWholeSend.send("Here I am", to: chat, with: groups, topic: Bed.lessons)
        XCTAssertEqual(groups.texts.last, [[Self.block + "Here I am"]])
    }

    /// General and a group without topics go as before: no block, parts of 1372 bytes. It passes on the code before
    /// the level, as its witness.
    func testATextOfGeneralGoesAsBefore() throws {
        let groups = TopicTextRecorder()
        let chat = try Self.group()
        let text = String(repeating: "x", count: 1400)

        GroupWholeSend.send(text,
                            as: AirTextLimit.groupMessages(of: text, headUnits: 0, room: AirGroupComposeLimit.bytes),
                            to: chat, with: groups)
        GroupWholeSend.send("Here I am", to: chat, with: groups)

        XCTAssertEqual(groups.texts, [[[String(repeating: "x", count: 1372), String(repeating: "x", count: 28)]],
                                      [["Here I am"]]])
        XCTAssertEqual(AirTextLimit.groupParts(ofWaiting: text), [String(repeating: "x", count: 1372),
                                                                  String(repeating: "x", count: 28)])
    }

    /// 7.1: a text of a topic that waited whole goes in parts cut from its words after the block, each opening with the
    /// block as the text holds it, the head of a reply whole in the first after it; a block alone goes as it is.
    func testATextOfATopicThatWaitedGoesWithItsBlockOnEveryPart() {
        let x = { (count: Int) in String(repeating: "x", count: count) }
        XCTAssertEqual(AirTextLimit.groupParts(ofWaiting: Self.block + x(1400)),
                       [Self.block + x(1348), Self.block + x(52)])

        let head = Bed.reply(Bed.memberB, Bed.t, "A lesson", "")
        let parts = AirTextLimit.groupParts(ofWaiting: Self.block + head + x(1400))
        XCTAssertEqual(parts.count, 2)
        XCTAssertTrue(parts.allSatisfy { $0.hasPrefix(Self.block) && $0.utf8.count <= AirGroupComposeLimit.bytes })
        XCTAssertTrue(parts[0].hasPrefix(Self.block + head), "the head is not whole after the block of the first part")
        XCTAssertEqual(ForumTopicWriting.words(ofParts: parts), Self.block + head + x(1400))

        XCTAssertEqual(AirTextLimit.groupParts(ofWaiting: Self.block), [Self.block])
        XCTAssertEqual(AirTextLimit.groupParts(ofWaiting: ""), [])
    }

    /// 7.1 and 7.4: the words of a message of a topic are its block once, then its parts without theirs: the row it
    /// waits in, which the queue cuts again into the same parts, and its map, which is of the parts without the block.
    /// A part that does not open with the block of the first keeps what it opens with; General's parts go together as
    /// they are.
    func testTheWordsOfAMessageOfATopicAreItsBlockOnceThenItsParts() {
        let parts = ["Peace be ", "upon you ", "all"].map { Self.block + $0 }
        XCTAssertEqual(ForumTopicWriting.words(ofParts: parts), Self.block + "Peace be upon you all")
        XCTAssertEqual(ForumTopicWriting.strip(Self.block, from: parts), ["Peace be ", "upon you ", "all"])
        XCTAssertEqual(ForumTopicWriting.strip(Self.block, from: ["Peace", "[KQ|t|5e36ec6f20716a9c]\nNews"]),
                       ["Peace", "[KQ|t|5e36ec6f20716a9c]\nNews"])
        XCTAssertEqual(ForumTopicWriting.block(openedBy: parts[0]), Self.block)
        XCTAssertEqual(ForumTopicWriting.block(openedBy: "[KQ|t|91afa260d5159acd]A lesson"), "[KQ|t|91afa260d5159acd]")
        XCTAssertEqual(ForumTopicWriting.block(openedBy: "Peace"), "")
        XCTAssertEqual(ForumTopicWriting.words(ofParts: ["Peace be ", "upon you"]), "Peace be upon you")
        XCTAssertEqual(ForumTopicWriting.words(ofParts: []), "")

        let words = Self.block + String(repeating: "word ", count: 600)
        let cut = AirTextLimit.groupParts(ofWaiting: words)
        XCTAssertEqual(cut.count, 3)
        XCTAssertEqual(ForumTopicWriting.words(ofParts: cut), words, "the queue would not take the parts it cut")
    }

    /// 7.1: the app hands the groups submanager both ways of a text that waits for its group whole: how its row is cut
    /// as it goes (partsOfGroupText), and how the parts of a message make its row (textOfGroupParts), the block of a
    /// topic once. Without the second, the row of a text of a topic held the block of every part, and the queue cut it
    /// again by its characters.
    func testTheAppHandsTheGroupsHowThePartsOfAMessageMakeItsWords() throws {
        let bed = try makeBed("waiting-words")
        let groups = OCTSubmanagerGroupsMock()
        let automation = AutomationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: bed.realm),
                                               submanagerFiles: OCTSubmanagerFilesMock(), submanagerGroups: groups)
        let parts = ["Peace be ", "upon you ", "all"].map { Self.block + $0 }
        XCTAssertEqual(groups.textOfGroupParts?(parts), Self.block + "Peace be upon you all",
                       "the app does not tell the groups how the parts of a message make its row")
        XCTAssertEqual(groups.textOfGroupParts?(["Peace be ", "upon you"]), "Peace be upon you")
        let words = Self.block + String(repeating: "word ", count: 600)
        XCTAssertEqual(groups.partsOfGroupText?(words), AirTextLimit.groupParts(ofWaiting: words))
        withExtendedLifetime(automation) {}
    }

    /// Rule 53: a text goes into the topic of the message of the group its reply answers, none for one of General,
    /// wherever it is written; with no reply, or a quote of words alone, into the place's topic, none for General, the
    /// feed and a group without topics. What is no topic id is none.
    func testATextGoesIntoTheTopicOfTheMessageItsReplyAnswersElseIntoThePlaces() {
        var lesson = MessageReplyHelper.ReplyMeta()
        lesson.localMessageId = 77
        lesson.quotedTopic = Bed.lessons
        var general = MessageReplyHelper.ReplyMeta()
        general.localMessageId = 78
        var words = MessageReplyHelper.ReplyMeta()
        words.quotedTopic = Bed.lessons
        var capitals = lesson
        capitals.quotedTopic = "91AFA260D5159ACD"

        XCTAssertEqual(ForumTopicPlace.feed.sendsInto(lesson), Bed.lessons)
        XCTAssertNil(ForumTopicPlace.feed.sendsInto(general))
        XCTAssertNil(ForumTopicPlace.feed.sendsInto(nil))
        XCTAssertEqual(ForumTopicPlace.general.sendsInto(lesson), Bed.lessons, "rule 59: a reply General keeps")
        XCTAssertNil(ForumTopicPlace.general.sendsInto(nil))
        XCTAssertEqual(ForumTopicPlace.topic(Bed.lessons).sendsInto(nil), Bed.lessons)
        XCTAssertEqual(ForumTopicPlace.topic(Bed.news).sendsInto(words), Bed.news, "a quote of words alone")
        XCTAssertNil(ForumTopicPlace.topic(Bed.news).sendsInto(general))
        XCTAssertNil(ForumTopicPlace.group.sendsInto(nil))
        XCTAssertNil(ForumTopicPlace.feed.sendsInto(capitals))
    }

    /// Rule 53: a reply begun keeps the topic of the message it answers, a reply kept with the place too, and none for
    /// a message of General; the topic never goes on the wire, and a reply kept before this version names none.
    func testAReplyKeepsTheTopicOfTheMessageItAnswersOffTheWire() throws {
        let bed = try makeBed("reply-topic")
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "A lesson")))
        let first = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, "First of General"))
        let own = ChatReplyController.OwnAuthor(name: "Me", publicKey: nil)

        let toLesson = try XCTUnwrap(ChatReplyController.replyMeta(for: lesson, own: own, friend: { _ in nil }))
        XCTAssertEqual(toLesson.quotedTopic, Bed.lessons)
        XCTAssertEqual(toLesson.previewText, "A lesson")
        let toFirst = try XCTUnwrap(ChatReplyController.replyMeta(for: first, own: own, friend: { _ in nil }))
        XCTAssertNil(toFirst.quotedTopic)

        let restored = try XCTUnwrap(ChatReplyController.restoredMeta(from: try JSONEncoder().encode(toLesson)))
        XCTAssertEqual(restored.quotedTopic, Bed.lessons)
        var offTheWire = toLesson
        offTheWire.quotedTopic = nil
        XCTAssertEqual(MessageReplyHelper.encode(toLesson, bodyText: "An answer"),
                       MessageReplyHelper.encode(offTheWire, bodyText: "An answer"))
        let before = try XCTUnwrap(ChatReplyController.restoredMeta(from: try JSONEncoder().encode(offTheWire)))
        XCTAssertNil(before.quotedTopic)
    }

    /// The field sends into the topic it is given, each part with the block in the room left after it, and the
    /// location pin into the place on screen; with none given, as before.
    func testTheFieldSendsIntoTheTopicItIsGivenAndThePinIntoThePlace() throws {
        let bed = try makeBed("field-topic")
        let groups = TopicTextRecorder()
        let (manager, input) = field(of: bed, over: groups)

        input.text = "Peace"
        manager.chatInputViewSendButtonPressed(input)
        manager.outgoingTopic = { Bed.lessons }
        input.text = String(repeating: "x", count: 1400)
        manager.chatInputViewSendButtonPressed(input)
        input.text = "  Peace  "
        manager.chatInputViewSendButtonPressed(input)

        let x = { (count: Int) in String(repeating: "x", count: count) }
        XCTAssertEqual(groups.texts, [[["Peace"]], [[Self.block + x(1348), Self.block + x(52)]],
                                      [[Self.block + "Peace"]]])

        let payload = LocationMessage.payload(latitude: 41.0082, longitude: 28.9784)
        manager.sendLocationMessage(payload)
        manager.placeTopic = { Bed.news }
        manager.sendLocationMessage(payload)
        XCTAssertEqual(Array(groups.texts.suffix(2)), [[[payload]], [["[KQ|t|5e36ec6f20716a9c]\n" + payload]]])
        drainMainQueue()
    }

    /// Rule 53 on the screens: on the feed a reply to a message of a topic goes into that topic, its block before the
    /// head of the reply, and one to a message of General into General; General's field writes no block.
    func testTheFeedSendsAReplyIntoTheTopicOfTheMessageItAnswers() throws {
        let bed = try makeBed("feed-reply")
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "A lesson")))
        let first = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, "First of General"))
        let groups = TopicTextRecorder()
        groups.realm = bed.realm
        let own = ChatReplyController.OwnAuthor(name: "Me", publicKey: nil)

        let feed = try screen(of: .feed, on: bed, groups: groups)
        feed.replyController.startReply(to: lesson, submanagerObjects: feed.submanagerObjects, own: own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "An answer"
        feed.chatInputView.sendButtonPressed()
        feed.replyController.startReply(to: first, submanagerObjects: feed.submanagerObjects, own: own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "Another answer"
        feed.chatInputView.sendButtonPressed()
        let general = try screen(of: .general, on: bed, groups: groups)
        general.chatInputView.text = "Plain words"
        general.chatInputView.sendButtonPressed()

        let sent = groups.texts.map { $0.joined().joined() }
        XCTAssertEqual(sent.count, 3)
        let toLesson = try XCTUnwrap(sent.first)
        XCTAssertTrue(toLesson.hasPrefix(Self.block), "the reply to a lesson went without the block of its topic")
        let read = MessageReplyHelper.parse(toLesson)
        XCTAssertEqual(read.bodyText, "An answer")
        XCTAssertEqual(read.reply?.previewText, "A lesson")
        XCTAssertFalse(sent[1].hasPrefix("[KQ|t|"), "the reply to General went into a topic")
        XCTAssertEqual(MessageReplyHelper.parse(sent[1]).bodyText, "Another answer")
        XCTAssertEqual(sent[2], "Plain words")
        drainMainQueue()
    }

    /// 7.1 and rule 3: the block of mentions Send puts before the words is left out where the head would fill the
    /// room of a part of the topic the text goes into, as in General at 1372 bytes; and the screen gives its field the
    /// place's topic for the location pin.
    func testTheMentionsOfATextLeaveRoomInThePartOfItsTopic() throws {
        let source = try ForumTopicWiringTests.source("Antidote/AirMentionPicker.swift")
        let start = try XCTUnwrap(source.range(of: "func sentMentionBlock(for text: String) -> String {"))
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound..<source.endIndex))
        let body = String(source[start.upperBound..<end.lowerBound])
        try ForumTopicWiringTests.assertInOrder(body, ["let topic = place.sendsInto(replyController.pendingMeta)",
                                                       "AirGroupComposeLimit.headFits(header + block, topic: topic)"])
        let screen = try ForumTopicWiringTests.source("Antidote/ChatGroupController.swift")
        try ForumTopicWiringTests.assertInOrder(screen, ["inputViewManager?.placeTopic = { [weak self] in",
                                                         "return self?.place.topicId"])
    }

    // MARK: - Helpers

    private static func chatId() -> String {
        return (0 ..< 32).map { _ in String(format: "%02X", UInt8.random(in: 0 ... 255)) }.joined()
    }

    /// A group of the app's classes, held by no profile.
    private static func group() throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 5
        chat.groupName = "Lessons"
        chat.groupChatIdHex = chatId()
        return chat
    }

    /// Lets what a send put on the main queue run while the test holds what it touches: the field is cleared, and its
    /// draft written, once a text was taken.
    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 30)
    }

    /// The field of the group of `bed` over `groups`, as the group's screen makes it; the test keeps it.
    private func field(of bed: ForumTopicBed,
                       over groups: OCTSubmanagerGroupsMock) -> (ChatGroupInputViewManager, ChatInputView) {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        let manager = ChatGroupInputViewManager(inputView: input,
                                                chat: bed.chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects,
                                                presentingViewController: presenter)
        kept += [objects, groups, input, presenter, manager]
        return (manager, input)
    }

    /// The screen of `place` of the group of `bed`, its view loaded out of any window, on mocks of the managers; the
    /// test keeps them.
    private func screen(of place: ForumTopicPlace, on bed: ForumTopicBed,
                        groups: OCTSubmanagerGroupsMock) throws -> ChatGroupController {
        let realm: RLMRealm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietWritingScreen()
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: bed.chat,
                                         submanagerGroups: groups, submanagerObjects: objects,
                                         submanagerFriends: friends, submanagerChats: chats, submanagerUser: user,
                                         delegate: delegate, place: place)
        let navigation = UINavigationController(rootViewController: screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        // The stack first, so it goes before the managers its screens hold weakly.
        kept += [navigation, groups, objects, friends, chats, user, delegate]
        return screen
    }
}

/// The groups of the mock profile with the messages of each text handed over, its parts as they went.
private final class TopicTextRecorder: OCTSubmanagerGroupsMock {
    private(set) var texts: [[[String]]] = []

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        successBlock?([])
    }
}

private final class QuietWritingScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
