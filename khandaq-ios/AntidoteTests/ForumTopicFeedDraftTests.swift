// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): the field of the feed keeps its text and the reply
 over it in the draft of exactly one place, for each opening of the feed: General's, the feed's own, or, for a reply to
 a message of a topic T, T's while the draft of T is empty or holds the text this field saved there last; else
 General's, the reply with it. A save into another place moves the text whole. What was typed in T stays. A reply of
 the feed that did not go comes back by rule 58, into the field of the feed only when General's draft took it. The cases
 of Android's ForumTopicFeedDraftTest, then the screen of the feed as it goes, sends and is refused.
 */
final class ForumTopicFeedDraftTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let lessons = ForumTopicPlace.topic(Bed.lessons)
    private static let news = ForumTopicPlace.topic(Bed.news)
    private static let own = ChatReplyController.OwnAuthor(name: "Me", publicKey: nil)

    private var kept: [AnyObject] = []
    private var chatIds: [String] = []
    /// The group of a test of the drafts alone, its drafts of General in its profile and the rest in `defaults`.
    private var bed: ForumTopicBed!
    private var objects: KeptDraftObjects!
    private var defaults: FeedKeyValues!

    override func tearDown() {
        // What the screens kept for the places of the groups of the test goes with them (rule 50), General's reply too.
        chatIds.forEach { Self.forgetKept(ofChat: $0) }
        chatIds = []
        bed = nil
        objects = nil
        defaults = nil
        // What the test made goes before its profile, which the case removes.
        kept = []
        super.tearDown()
    }

    // MARK: - The drafts of the feed (Android's ForumTopicFeedDraftTest)

    /// Rule 57: a reply on the feed to a message of a topic is kept by the topic, the reply with it; more typed goes on
    /// into it; another address moves the text whole, the draft that held it cleared.
    func testAReplyOnTheFeedToAMessageOfATopicIsKeptByTheTopicAndMovesWhole() throws {
        try open("feed-moves")
        keepDraft("See you", of: .general)
        let feed = self.feed("See you")
        feed.save("See you at", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "See you at", Bed.lessons)
        assertDraft(.general, nil, nil)
        feed.save("See you at five", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "See you at five", Bed.lessons)
        // A reply to a message of another topic.
        feed.save("See you at five", reply: Self.reply(9, Bed.news))
        assertDraft(Self.news, "See you at five", Bed.news)
        assertDraft(Self.lessons, nil, nil)
        // The reply cancelled.
        feed.save("See you at five", reply: nil)
        assertDraft(.general, "See you at five", nil)
        assertDraft(Self.news, nil, nil)
        // A reply to a message of General, and a quote of words alone, are General's.
        feed.save("Yes", reply: Self.reply(8, nil))
        assertDraft(.general, "Yes", "")
        feed.save("Yes", reply: Self.reply(0, Bed.lessons))
        XCTAssertEqual(draft(of: .general), "Yes")
        XCTAssertNil(draft(of: Self.lessons))
        XCTAssertEqual(feed.into(nil), .general)
        XCTAssertFalse(ForumTopicFeedDraft.answersTopic(nil))
        XCTAssertFalse(ForumTopicFeedDraft.answersTopic(Self.reply(8, nil)))
        XCTAssertFalse(ForumTopicFeedDraft.answersTopic(Self.reply(0, Bed.lessons)))
        XCTAssertTrue(ForumTopicFeedDraft.answersTopic(Self.reply(7, Bed.lessons)))
    }

    /// Rule 58: a draft of T with a text of its own stays; the feed keeps its reply to T in General's draft, the reply
    /// with it, whose send still goes to T by its block, on the feed and on General's own screen (rule 59).
    func testWhatWasTypedInATopicStaysAndTheFeedKeepsItsReplyInGeneralsDraft() throws {
        try open("feed-mine")
        keepDraft("Mine", of: Self.lessons)
        let feed = self.feed(nil)
        feed.save("Yours", reply: Self.reply(7, Bed.lessons))
        assertDraft(.general, "Yours", Bed.lessons)
        XCTAssertEqual(draft(of: Self.lessons), "Mine")
        let kept = try XCTUnwrap(Self.keptReply(of: .general, in: bed.chat, defaults))
        XCTAssertEqual(ForumTopicPlace.feed.sendsInto(kept), Bed.lessons)
        XCTAssertEqual(ForumTopicPlace.general.sendsInto(kept), Bed.lessons)
        // The text of T sent from T's screen: the field writes into T's draft again, and the text moves whole.
        clear(Self.lessons)
        feed.save("Yours", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "Yours", Bed.lessons)
        assertDraft(.general, nil, nil)
    }

    /// Rule 58: a new opening of the feed starts from General's draft; a draft of T saved by the feed is T's own.
    func testADraftOfATopicTheFeedSavedInAnOpeningBeforeIsTheTopicsOwn() throws {
        try open("feed-opening")
        feed(nil).save("First", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "First", Bed.lessons)
        let again = feed(nil)
        XCTAssertEqual(again.into(Self.reply(7, Bed.lessons)), .general)
        // The same words in the draft of General, which the field holds, are not the field's in the topic.
        XCTAssertEqual(feed("First").into(Self.reply(7, Bed.lessons)), .general)
        again.save("Second", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "First", Bed.lessons)
        assertDraft(.general, "Second", Bed.lessons)
        // The field took the text of General's draft, one of its own that did not go: it holds that one.
        keepDraft("Back", of: .general)
        keepReply(nil, of: .general)
        let back = feed(nil)
        back.took()
        clear(Self.lessons)
        back.save("Back", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "Back", Bed.lessons)
        assertDraft(.general, nil, nil)
        // One the field does not hold, written there since by another, is not the field's text: it stays.
        keepDraft("Unread", of: .general)
        clear(Self.lessons)
        feed(nil).save("Typed", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "Typed", Bed.lessons)
        XCTAssertEqual(draft(of: .general), "Unread")
    }

    /// Rule 58: a text typed in T over what the feed saved there is T's own since: it stays, and the feed's moves.
    func testATextTypedInTheTopicOverWhatTheFeedSavedThereStays() throws {
        try open("feed-theirs")
        let feed = self.feed(nil)
        feed.save("Ours", reply: Self.reply(7, Bed.lessons))
        assertDraft(Self.lessons, "Ours", Bed.lessons)
        keepDraft("Theirs", of: Self.lessons)
        feed.save("Ours again", reply: Self.reply(7, Bed.lessons))
        XCTAssertEqual(draft(of: Self.lessons), "Theirs")
        assertDraft(.general, "Ours again", Bed.lessons)
    }

    /// Rule 57: after a send the draft that held the text is cleared, and General's; a text of T's own stays.
    func testASendOnTheFeedEmptiesTheDraftThatHeldItsTextAndGenerals() throws {
        try open("feed-sent")
        let feed = self.feed(nil)
        feed.save("Half of it", reply: Self.reply(7, Bed.lessons))
        feed.sent()
        assertDraft(Self.lessons, nil, nil)
        assertDraft(.general, nil, nil)
        keepDraft("Mine", of: Self.lessons)
        feed.save("Whole", reply: Self.reply(7, Bed.lessons))
        assertDraft(.general, "Whole", Bed.lessons)
        feed.sent()
        assertDraft(.general, nil, nil)
        XCTAssertEqual(draft(of: Self.lessons), "Mine")
        // The empty field after it saves into General.
        feed.save("", reply: nil)
        XCTAssertEqual(draft(of: Self.lessons), "Mine")
    }

    /// Rules 47 and 58: a reply of the feed to a message of T that did not go comes back to T's draft with its reply,
    /// or, with a text of T's own there, to General's with its reply, and the text of T stays; any other text of the
    /// feed to General's, as before, its reply untouched.
    func testAReplyOfTheFeedThatDidNotGoComesBackByRule58() throws {
        try open("feed-refused")
        let feed = self.feed(nil)
        feed.sent()
        XCTAssertEqual(feed.refused("Back", reply: Self.reply(7, Bed.lessons)), Self.lessons)
        assertDraft(Self.lessons, "Back", Bed.lessons)
        keepDraft("Mine", of: Self.lessons)
        XCTAssertEqual(feed.refused("Again", reply: Self.reply(7, Bed.lessons)), .general)
        assertDraft(.general, "Again", Bed.lessons)
        XCTAssertEqual(draft(of: Self.lessons), "Mine")
        clear(.general)
        keepReply(Self.reply(8, nil), of: .general)
        XCTAssertEqual(feed.refused("Plain", reply: nil), .general)
        assertDraft(.general, "Plain", "")
    }

    // MARK: - The screen of the feed (rules 57 to 59)

    /// Rule 57 on the screen of the feed: as it goes, a reply to a message of a topic and the text typed over it go to
    /// the draft of the topic, General's keeping neither; the screen of the topic shows them, its reply on the bar, and
    /// a new opening of the feed starts from General's draft, now empty.
    func testTheFeedKeepsAReplyToAMessageOfATopicInTheTopicsDraftAsItGoes() throws {
        let (bed, lesson, objects) = try screenBed("feed-goes")
        objects.change(bed.chat, enteredText: "See you")
        let feed = try screen(of: .feed, on: bed, objects: objects)
        XCTAssertEqual(feed.chatInputView.text, "See you")

        feed.replyController.startReply(to: lesson, submanagerObjects: objects, own: Self.own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "See you at five"
        feed.viewWillDisappear(false)

        assertKept(Self.lessons, "See you at five", Bed.lessons, in: bed)
        assertKept(.general, nil, nil, in: bed)
        let topic = try screen(of: Self.lessons, on: bed, objects: objects)
        XCTAssertEqual(topic.chatInputView.text, "See you at five")
        XCTAssertEqual(topic.replyController.pendingMeta?.previewText, "A lesson", "the bar of the topic")
        let again = try screen(of: .feed, on: bed, objects: objects)
        XCTAssertEqual(again.chatInputView.text, "")
        XCTAssertNil(again.replyController.pendingMeta, "the bar of a new opening of the feed")
    }

    /// Rule 57 on the screen of the feed: once a reply to a message of a topic went, the draft of the topic that held
    /// its text is empty, its reply too, and General's.
    func testASendOfTheFeedEmptiesTheDraftOfTheTopicThatHeldItsText() throws {
        let (bed, lesson, objects) = try screenBed("feed-send")
        let groups = FeedGroups()
        groups.realm = bed.realm
        let feed = try screen(of: .feed, on: bed, objects: objects, groups: groups)
        feed.replyController.startReply(to: lesson, submanagerObjects: objects, own: Self.own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "An answer"
        // The screen goes, another chat over it, and comes back.
        feed.viewWillDisappear(false)
        assertKept(Self.lessons, "An answer", Bed.lessons, in: bed)

        feed.chatInputView.sendButtonPressed()
        drainMainQueue()

        XCTAssertEqual(groups.texts.count, 1, "the text did not go")
        XCTAssertEqual(feed.chatInputView.text, "")
        assertKept(Self.lessons, nil, nil, in: bed)
        assertKept(.general, nil, nil, in: bed)
    }

    /// Rules 57 and 58 on the screen of the feed: a reply to a message of a topic whose text the group refused goes to
    /// the draft of the topic with its reply, and the field of the feed is empty; with a text of the topic's own there,
    /// it stays in the field of the feed with its reply on the bar, kept by General's draft, and the text of the topic
    /// stays.
    func testAReplyOfTheFeedTheGroupRefusedComesBackByRule58() throws {
        let (bed, lesson, objects) = try screenBed("feed-refused")
        let groups = FeedGroups()
        groups.realm = bed.realm
        groups.refusing = true
        let feed = try screen(of: .feed, on: bed, objects: objects, groups: groups)
        feed.replyController.startReply(to: lesson, submanagerObjects: objects, own: Self.own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "An answer"
        // Saved into the topic before it went.
        feed.viewWillDisappear(false)

        feed.chatInputView.sendButtonPressed()
        drainMainQueue()

        XCTAssertEqual(groups.texts.count, 1, "the text was not handed to the group")
        assertKept(Self.lessons, "An answer", Bed.lessons, in: bed)
        assertKept(.general, nil, nil, in: bed)
        XCTAssertEqual(feed.chatInputView.text, "", "the field of the feed kept a text of the topic")
        XCTAssertNil(feed.replyController.pendingMeta, "the bar of the feed kept a reply of the topic")

        // With a text of the topic's own.
        ForumTopicScreens.keepDraft("Mine", of: Self.lessons, in: bed.chat, objects: objects)
        feed.replyController.startReply(to: lesson, submanagerObjects: objects, own: Self.own,
                                        theme: ThemeAppearance.resolvedTheme())
        feed.chatInputView.text = "Again"
        feed.chatInputView.sendButtonPressed()
        drainMainQueue()

        XCTAssertEqual(groups.texts.count, 2, "the text was not handed to the group")
        XCTAssertEqual(feed.chatInputView.text, "Again")
        XCTAssertEqual(feed.replyController.pendingMeta?.quotedTopic, Bed.lessons, "the reply did not come back")
        assertKept(.general, "Again", Bed.lessons, in: bed)
        XCTAssertEqual(ForumTopicScreens.draft(of: Self.lessons, in: bed.chat), "Mine")
    }

    // MARK: - Helpers

    /// A group of the test's own for the drafts alone: its draft of General in its profile, the rest in memory.
    private func open(_ name: String) throws {
        let bed = try makeBed(name)
        let objects = KeptDraftObjects(realm: bed.realm)
        kept.append(objects)
        self.bed = bed
        self.objects = objects
        defaults = FeedKeyValues()
    }

    /// The feed of the group opening, its field holding `opened`.
    private func feed(_ opened: String?) -> ForumTopicFeedDraft {
        return ForumTopicFeedDraft(chat: bed.chat, opened: opened, objects: objects, defaults: defaults)
    }

    /// The text of the draft of `place`, as its screen reads it.
    private func draft(of place: ForumTopicPlace) -> String? {
        return ForumTopicScreens.draft(of: place, in: bed.chat, defaults: defaults)
    }

    /// `text` as the draft of `place`, as its own screen keeps it.
    private func keepDraft(_ text: String?, of place: ForumTopicPlace) {
        ForumTopicScreens.keepDraft(text, of: place, in: bed.chat, objects: objects, defaults: defaults)
    }

    /// `reply` as the reply begun of `place`, as its own screen keeps it; none for nil.
    private func keepReply(_ reply: MessageReplyHelper.ReplyMeta?, of place: ForumTopicPlace) {
        let key = "khandaqPendingReply_" + place.chatKey(bed.chat.uniqueIdentifier)
        guard let reply = reply, let data = try? JSONEncoder().encode(reply) else {
            defaults.removeObject(forKey: key)
            return
        }
        defaults.set(data, forKey: key)
    }

    /// The draft of `place` cleared, its reply with it.
    private func clear(_ place: ForumTopicPlace) {
        keepDraft(nil, of: place)
        keepReply(nil, of: place)
    }

    /// The text of the draft of `place` and the topic of its reply: "" for a reply to General, nil for none.
    private func assertDraft(_ place: ForumTopicPlace, _ text: String?, _ topic: String?,
                             file: StaticString = #filePath, line: UInt = #line) {
        Self.assertDraft(place, text, topic, of: bed.chat, in: defaults, file: file, line: line)
    }

    /// As above, of the group of `bed` as its screens keep it in the profile open now.
    private func assertKept(_ place: ForumTopicPlace, _ text: String?, _ topic: String?, in bed: ForumTopicBed,
                            file: StaticString = #filePath, line: UInt = #line) {
        Self.assertDraft(place, text, topic, of: bed.chat, in: SpaceDefaults.current, file: file, line: line)
    }

    private static func assertDraft(_ place: ForumTopicPlace, _ text: String?, _ topic: String?, of chat: OCTChat,
                                    in defaults: ProfileKeyValues, file: StaticString, line: UInt) {
        XCTAssertEqual(ForumTopicScreens.draft(of: place, in: chat, defaults: defaults), text, "the text of \(place)",
                       file: file, line: line)
        XCTAssertEqual(keptReply(of: place, in: chat, defaults).map { $0.quotedTopic ?? "" }, topic,
                       "the reply of \(place)", file: file, line: line)
    }

    /// The reply begun kept with the draft of `place`; nil for none.
    private static func keptReply(of place: ForumTopicPlace, in chat: OCTChat,
                                  _ defaults: ProfileKeyValues) -> MessageReplyHelper.ReplyMeta? {
        let key = "khandaqPendingReply_" + place.chatKey(chat.uniqueIdentifier)
        return defaults.data(forKey: key).flatMap { ChatReplyController.restoredMeta(from: $0) }
    }

    /// A reply to the row `rowId` of the group, a message of `topic` (nil: General); 0 for a quote of words alone.
    private static func reply(_ rowId: Int64, _ topic: String?) -> MessageReplyHelper.ReplyMeta {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = rowId
        meta.quotedTopic = topic
        meta.senderPubkeyTail = "ABCDEF12"
        meta.sortTimestampMs = 1_731_370_000_000
        meta.senderName = "Ample"
        meta.previewText = "the time of the meeting"
        return meta
    }

    /// A group of the test's own for its screens, with a message of Lessons, and its objects, which keep the draft of
    /// General in its profile; what its screens keep in the profile open now goes with the test.
    private func screenBed(_ name: String) throws -> (ForumTopicBed, OCTMessageAbstract, KeptDraftObjects) {
        let bed = try makeBed(name)
        let chatId: String = bed.chat.uniqueIdentifier
        Self.forgetKept(ofChat: chatId)
        chatIds.append(chatId)
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "A lesson")))
        let objects = KeptDraftObjects(realm: bed.realm)
        kept.append(objects)
        return (bed, lesson, objects)
    }

    /// What the screens of the group `chatId` keep in the profile open now, its topics' and General's reply begun.
    private static func forgetKept(ofChat chatId: String) {
        for topic in [Bed.lessons, Bed.news] {
            ForumTopicScreens.keeps(.topic(topic), ofChat: chatId)
        }
        ForumTopicScreens.groupGone(chatId)
        ChatReplyController.forgetPending(forChatId: chatId)
    }

    /// The screen of `place` of the group of `bed`, its view loaded out of any window, on `objects` and mocks of the
    /// other managers; the test keeps them.
    private func screen(of place: ForumTopicPlace, on bed: ForumTopicBed, objects: OCTSubmanagerObjectsMock,
                        groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock()) throws -> ChatGroupController {
        let realm: RLMRealm = bed.realm
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietFeedScreen()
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

    /// Lets what a send put on the main queue run while the test holds what it touches.
    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 30)
    }
}

/// The objects of the mock profile, writing the draft of a group into the profile as objcTox does.
private final class KeptDraftObjects: OCTSubmanagerObjectsMock {
    override func change(_ chat: OCTChat!, enteredText: String!) {
        realm.beginWriteTransaction()
        chat.enteredText = enteredText
        try? realm.commitWriteTransaction()
    }
}

/// The keys of a profile in memory.
private final class FeedKeyValues: ProfileKeyValues {
    private var values = [String: Any]()

    func object(forKey defaultName: String) -> Any? {
        return values[defaultName]
    }

    func set(_ value: Any?, forKey defaultName: String) {
        values[defaultName] = value
    }

    func removeObject(forKey defaultName: String) {
        values.removeValue(forKey: defaultName)
    }
}

/// The groups of the mock profile with the messages of each text handed over; `refusing`, the group refuses the first
/// part of each, as toxcore refuses one once the link to the group is down.
private final class FeedGroups: OCTSubmanagerGroupsMock {
    private(set) var texts: [[[String]]] = []
    var refusing = false

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        guard !refusing else {
            let code = OCTToxErrorGroupSendMessage.disconnected.rawValue
            failureBlock?(0, NSError(domain: kOCTToxErrorDomain, code: code, userInfo: nil))
            return
        }
        successBlock?([])
    }
}

private final class QuietFeedScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
