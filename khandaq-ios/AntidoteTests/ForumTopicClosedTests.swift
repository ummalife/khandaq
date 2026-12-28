// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 47, 50, 53 and 60, decision 5): a topic takes what is written
 in it, and one closed takes nothing of a member who is no manager. Each place keeps a draft and a reply begun of its
 own, and the field of a topic shows the topic's. Where a topic is closed to us, the bar "The topic is closed" stands in
 place of its field; Send, the paperclip, a voice note, a circle, a file, a send of media and the location pin send
 nothing into it and say so, a reply into it begun before it closed either, and Send keeps the text with its reply. A
 message of it offers no Reply and a text of ours in it no Edit, and an edit begun before it closed saves nothing. A
 founder and a moderator write in it as before.
 */
final class ForumTopicClosedTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let closedWords = String(localized: "air_forum_topic_closed")
    private static let lessonsBlock = "[KQ|t|91afa260d5159acd]\n"
    private static let newsBlock = "[KQ|t|5e36ec6f20716a9c]\n"

    private var kept: [AnyObject] = []
    private var chatIds: [String] = []
    private var sentFiles: [String] = []
    private var savedKeys: (() -> [String])?

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        // What this device kept for the places of the groups of the test goes with them (rule 50).
        chatIds.forEach { ForumTopicScreens.groupGone($0) }
        chatIds = []
        sentFiles.forEach { try? FileManager.default.removeItem(atPath: $0) }
        sentFiles = []
        // What the test made goes before its profile, which the case removes.
        kept = []
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        super.tearDown()
    }

    // MARK: - Whom a topic closed takes nothing of (§5, rules 53 and 60)

    /// A topic held closed takes nothing of a member and an observer, and all of a founder and a moderator; one held
    /// open, and none, take all of everyone.
    func testATopicClosedTakesNothingOfAMemberAndAnObserverAndAllOfAManager() throws {
        let (open, closed) = try Self.topics()
        let roles: [OCTToxGroupRole] = [.founder, .moderator, .user, .observer]
        XCTAssertEqual(roles.map { ForumTopicScreens.closed(closed, toRole: $0) }, [false, false, true, true])
        XCTAssertEqual(roles.map { ForumTopicScreens.closed(open, toRole: $0) }, [false, false, false, false])
        XCTAssertEqual(roles.map { ForumTopicScreens.closed(nil, toRole: $0) }, [false, false, false, false])
    }

    /// closedToUs reads the topics the group holds and the role toxcore gives us now, the role only of a topic held
    /// closed. General, an id that is no topic, a topic not held or held open, no toxcore and a group toxcore does not
    /// run are never closed.
    func testATopicIsClosedToUsByWhatTheGroupHoldsAndTheRoleWeHave() throws {
        let bed = try makeBed("closed-to-us")
        let groups = try closedNews(in: bed)
        let chat: OCTChat = bed.chat

        XCTAssertFalse(ForumTopicScreens.closedToUs(nil, in: chat, groups: groups), "General")
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.lessons, in: chat, groups: groups), "a topic held open")
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.qa, in: chat, groups: groups), "a topic not held")
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.news.uppercased(), in: chat, groups: groups), "no topic")
        XCTAssertEqual(groups.rolesAsked, 0, "a role was asked of a topic not closed")

        XCTAssertTrue(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: groups), "a member")
        XCTAssertEqual(groups.rolesAsked, 1)
        groups.selfRoles[chat.groupNumber] = .observer
        XCTAssertTrue(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: groups), "an observer")
        groups.selfRoles[chat.groupNumber] = .moderator
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: groups), "a moderator")
        groups.selfRoles[chat.groupNumber] = .founder
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: groups), "a founder")

        groups.selfRoles[chat.groupNumber] = .user
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: nil), "no toxcore")
        let realm: RLMRealm = bed.realm
        realm.beginWriteTransaction()
        chat.groupNumber = -1
        try realm.commitWriteTransaction()
        XCTAssertFalse(ForumTopicScreens.closedToUs(Bed.news, in: chat, groups: groups), "a group toxcore does not run")
    }

    // MARK: - The draft of a place (rules 47 and 50, decision 5)

    /// A topic keeps its draft by the key of its place, and General, the feed and a group without topics keep the
    /// group's, through the profile as before; no words keep none. What a topic kept, its reply begun too, goes with
    /// its group, and another group's stays.
    func testATopicKeepsADraftOfItsOwnAndGeneralTheGroupsAndBothGoWithTheGroup() throws {
        let bed = try makeBed("drafts")
        let objects = DraftObjects(realm: bed.realm)
        kept.append(objects)
        let defaults = DraftKeyValues()
        let chat: OCTChat = bed.chat
        let chatId: String = chat.uniqueIdentifier
        let lessons = ForumTopicPlace.topic(Bed.lessons)

        ForumTopicScreens.keepDraft("Of the lesson", of: lessons, in: chat, objects: objects, defaults: defaults)
        XCTAssertEqual(defaults.string(forKey: "khandaq_topic_draft_" + chatId + "#" + Bed.lessons), "Of the lesson")
        XCTAssertEqual(ForumTopicScreens.draft(of: lessons, in: chat, defaults: defaults), "Of the lesson")
        XCTAssertNil(ForumTopicScreens.draft(of: .topic(Bed.news), in: chat, defaults: defaults))
        XCTAssertEqual(objects.drafts, [], "the draft of a topic went to the group's")
        XCTAssertEqual(ForumTopicScreens.keptTopics(ofChat: chatId, in: defaults), [Bed.lessons])

        for place in [ForumTopicPlace.general, .feed, .group] {
            ForumTopicScreens.keepDraft("Of the group", of: place, in: chat, objects: objects, defaults: defaults)
        }
        ForumTopicScreens.keepDraft("", of: .general, in: chat, objects: objects, defaults: defaults)
        XCTAssertEqual(objects.drafts, ["Of the group", "Of the group", "Of the group", nil])
        let realm: RLMRealm = bed.realm
        realm.beginWriteTransaction()
        chat.enteredText = "Words begun"
        try realm.commitWriteTransaction()
        XCTAssertEqual([ForumTopicPlace.general, .feed, .group].map {
            ForumTopicScreens.draft(of: $0, in: chat, defaults: defaults)
        }, ["Words begun", "Words begun", "Words begun"])
        XCTAssertEqual(ForumTopicScreens.draft(of: lessons, in: chat, defaults: defaults), "Of the lesson")
        ForumTopicScreens.keepDraft(nil, of: lessons, in: chat, objects: objects, defaults: defaults)
        XCTAssertNil(ForumTopicScreens.draft(of: lessons, in: chat, defaults: defaults))

        // Rule 50: the group gone takes the draft and the reply begun of its topics; another group's stay.
        let otherId = "chat-" + UUID().uuidString
        for id in [chatId, otherId] {
            ForumTopicScreens.keeps(lessons, ofChat: id, in: defaults)
            defaults.set("Of the lesson", forKey: "khandaq_topic_draft_" + lessons.chatKey(id))
            defaults.set(Data([1]), forKey: "khandaqPendingReply_" + lessons.chatKey(id))
        }
        ForumTopicScreens.groupGone(chatId, in: defaults)
        XCTAssertNil(defaults.object(forKey: "khandaq_topic_draft_" + lessons.chatKey(chatId)))
        XCTAssertNil(defaults.object(forKey: "khandaqPendingReply_" + lessons.chatKey(chatId)))
        XCTAssertEqual(defaults.string(forKey: "khandaq_topic_draft_" + lessons.chatKey(otherId)), "Of the lesson")
        XCTAssertNotNil(defaults.object(forKey: "khandaqPendingReply_" + lessons.chatKey(otherId)))
    }

    /// The field of a topic shows the topic's draft and keeps what it holds there, never in the group's; the fields of
    /// General and of the feed show the group's and keep it, as before.
    func testTheFieldOfATopicShowsAndKeepsItsOwnDraft() throws {
        let bed = try makeBed("field-draft")
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        let realm: RLMRealm = bed.realm
        realm.beginWriteTransaction()
        chat.enteredText = "Of the group"
        try realm.commitWriteTransaction()
        let objects = DraftObjects(realm: bed.realm)
        kept.append(objects)
        ForumTopicScreens.keepDraft("Of the lesson", of: .topic(Bed.lessons), in: chat, objects: objects)

        let (topic, topicInput) = field(of: bed, place: .topic(Bed.lessons), objects: objects)
        XCTAssertEqual(topicInput.text, "Of the lesson")
        XCTAssertEqual(field(of: bed, place: .topic(Bed.news), objects: objects).1.text, "")
        XCTAssertEqual(field(of: bed, place: .general, objects: objects).1.text, "Of the group")
        XCTAssertEqual(field(of: bed, place: .feed, objects: objects).1.text, "Of the group")

        topicInput.text = "Of the lesson, at five"
        topic.saveEnteredText()
        XCTAssertEqual(ForumTopicScreens.draft(of: .topic(Bed.lessons), in: chat), "Of the lesson, at five")
        XCTAssertEqual(objects.drafts, [], "the field of a topic wrote the group's draft")
        topicInput.text = ""
        topic.saveEnteredText()
        XCTAssertNil(ForumTopicScreens.draft(of: .topic(Bed.lessons), in: chat))

        let (general, generalInput) = field(of: bed, place: .general, objects: objects)
        generalInput.text = "Of the group, at six"
        general.saveEnteredText()
        XCTAssertEqual(objects.drafts, ["Of the group, at six"])
    }

    // MARK: - What is written into a topic closed to us (rules 53 and 60)

    /// Send into a topic closed to us sends nothing, says so and keeps the text with its reply, a reply begun before it
    /// closed too; with the reply taken off, the text goes to the place on screen. A moderator writes in it, and a
    /// member in a topic held open.
    func testSendIntoATopicClosedToUsSaysSoAndKeepsTheTextWithItsReply() throws {
        let bed = try makeBed("send-closed")
        let groups = try closedNews(in: bed)
        let (manager, input) = field(of: bed, place: .feed, groups: groups)
        let hint = try XCTUnwrap(input.hintView, "the field has no line under it")
        var repliesTaken = 0
        manager.outgoingTextComposer = { text in
            repliesTaken += 1
            return text
        }
        manager.outgoingTopic = { Bed.news }
        input.text = "An answer"

        manager.chatInputViewSendButtonPressed(input)
        XCTAssertEqual(groups.texts, [], "a text went into a topic closed to us")
        XCTAssertEqual(hint.notice, Self.closedWords)
        XCTAssertEqual(input.text, "An answer", "the field lost the text")
        XCTAssertEqual(repliesTaken, 0, "the reply went from the bar")

        // The reply taken off: into the place on screen, General for the feed.
        hint.endNotice()
        manager.outgoingTopic = { nil }
        manager.chatInputViewSendButtonPressed(input)
        XCTAssertEqual(groups.texts, [[["An answer"]]])
        XCTAssertNil(hint.notice)

        groups.selfRoles[bed.chat.groupNumber] = .moderator
        manager.outgoingTopic = { Bed.news }
        input.text = "From a moderator"
        manager.chatInputViewSendButtonPressed(input)
        groups.selfRoles[bed.chat.groupNumber] = .user
        manager.outgoingTopic = { Bed.lessons }
        input.text = "Into a topic open"
        manager.chatInputViewSendButtonPressed(input)
        XCTAssertEqual(Array(groups.texts.suffix(2)), [[[Self.newsBlock + "From a moderator"]],
                                                       [[Self.lessonsBlock + "Into a topic open"]]])
        XCTAssertNil(hint.notice)
        drainMainQueue()
    }

    /// The paperclip opens nothing for a topic closed to us, and a send of picked media and the location pin send
    /// nothing into it; each says so, and the reply stays on the bar.
    func testThePaperclipASendOfMediaAndTheLocationPinSayATopicClosedToUsIsClosed() throws {
        let bed = try makeBed("media-closed")
        let groups = try closedNews(in: bed)
        let (manager, input) = field(of: bed, place: .feed, groups: groups)
        let hint = try XCTUnwrap(input.hintView, "the field has no line under it")
        var asked: [String] = []
        manager.outgoingTopic = {
            asked.append("topic")
            return Bed.news
        }
        manager.fileReplyHeaderTaker = {
            asked.append("reply")
            return "a reply"
        }
        manager.placeTopic = { Bed.news }

        manager.chatInputViewCameraButtonPressed(input, cameraView: input)
        XCTAssertEqual(hint.notice, Self.closedWords, "the paperclip")
        hint.endNotice()
        manager.sendConfirmedPreviewItems([Self.picture()], caption: "A caption")
        XCTAssertEqual(hint.notice, Self.closedWords, "a send of media")
        hint.endNotice()
        manager.sendLocationMessage(LocationMessage.payload(latitude: 41.0082, longitude: 28.9784))
        XCTAssertEqual(hint.notice, Self.closedWords, "the location pin")

        runMainLoop(seconds: 2) { !groups.sentFilePaths.isEmpty }
        sentFiles += groups.sentFilePaths
        XCTAssertEqual(asked, ["topic", "topic"], "the reply went from the bar")
        XCTAssertEqual(groups.sentFilePaths, [], "a file went into a topic closed to us")
        XCTAssertEqual(groups.texts, [], "a text went into a topic closed to us")
    }

    /// A voice note, a circle and a file picked with File read their topic and send nothing into one closed to us,
    /// saying so; the recording and the circle go. What is shared to the group waits for the screen of the place it
    /// went into (docs/DESIGN-forward-multi.md section 8): General's, the feed's too, or a topic's.
    func testAVoiceNoteACircleAndAFileSendNothingIntoATopicClosedToUs() throws {
        let source = try ForumTopicWiringTests.source("Antidote/ChatGroupInputViewManager.swift")
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {",
                          in: source),
            ["let topic: String? = self.outgoingTopic?() ?? nil", "guard !self.refusedAsClosed(topic) else {",
             "try? FileManager.default.removeItem(at: url)", "return", "self.sendFileAtPath(url.path"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "fileprivate func sendCircle(_ circle: VideoMessageOutgoing) {", in: source),
            ["let topic: String? = outgoingTopic?() ?? nil", "guard !refusedAsClosed(topic) else {", "circle.discard()",
             "return", "sendFileAtPath(circle.path"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "private func sendPickedFile(at url: URL) {", in: source),
            ["let topic: String? = outgoingTopic?() ?? nil", "guard !refusedAsClosed(topic) else {",
             "let replyHeader = fileReplyHeaderTaker?()"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func presentHandedMedia() {", in: source),
            ["let key = place.chatKey(chatId)", "SharedMediaHandoff.shared.deliver(toChat: key",
             "SharedMediaHandoff.shared.deliverNotice(toChat: key"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "fileprivate func refusedAsClosed(_ topic: String?) -> Bool {", in: source),
            ["ForumTopicScreens.closedToUs(topic, in: chat, groups: submanagerGroups)",
             "inputView?.hintView?.showNotice(String(localized: \"air_forum_topic_closed\"))", "return true"])
        XCTAssertFalse(source.contains("takesText"), "a field that takes nothing")
    }

    // MARK: - The screen (§5, rules 47 and 53)

    /// The screen of a topic closed to us shows the bar "The topic is closed" in place of its field; that of a topic
    /// held open, and that of the closed one to a moderator, show the field.
    func testTheScreenOfATopicClosedToUsShowsItsBarInPlaceOfItsField() throws {
        let bed = try makeBed("screen-closed")
        let groups = try closedNews(in: bed)

        let closed = try screen(of: .topic(Bed.news), on: bed, groups: groups)
        XCTAssertTrue(closed.chatInputView.isHidden, "the field of a topic closed to us")
        XCTAssertFalse(closed.readOnlyBar.isHidden, "no bar in place of the field")
        XCTAssertTrue(Self.words(in: closed.readOnlyBar).contains(Self.closedWords), "the bar does not say so")
        let open = try screen(of: .topic(Bed.lessons), on: bed, groups: groups)
        XCTAssertFalse(open.chatInputView.isHidden, "no field in a topic held open")
        XCTAssertTrue(open.readOnlyBar.isHidden)

        groups.selfRoles[bed.chat.groupNumber] = .moderator
        let managed = try screen(of: .topic(Bed.news), on: bed, groups: groups)
        XCTAssertFalse(managed.chatInputView.isHidden, "no field for a moderator in a topic closed")
        XCTAssertTrue(managed.readOnlyBar.isHidden)
    }

    /// Rule 53: a message of a topic closed to us offers no Reply, in its menu or by a swipe, wherever it shows; one of
    /// a topic held open and one of General do, and a moderator gets it.
    func testAMessageOfATopicClosedToUsOffersNoReply() throws {
        let bed = try makeBed("reply-closed")
        let groups = try closedNews(in: bed)
        let story = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.news, "A story")))
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "A lesson")))
        let first = try bed.store(try bed.text(Bed.memberA, Bed.t + 2_000, "First of General"))
        let feed = try screen(of: .feed, on: bed, groups: groups)

        XCTAssertEqual([story, lesson, first].map { feed.closedToUs(rowOf: $0) }, [true, false, false])
        XCTAssertEqual([story, lesson, first].map { feed.canReply(to: $0) }, [false, true, true])
        groups.selfRoles[bed.chat.groupNumber] = .moderator
        XCTAssertEqual([story, lesson, first].map { feed.canReply(to: $0) }, [true, true, true])
    }

    /// An edit begun before its topic closed to us saves nothing at Save: it ends, says so, and the field keeps the
    /// words.
    func testAnEditBegunBeforeItsTopicClosedSavesNothingAndSaysSo() throws {
        let bed = try makeBed("edit-closed")
        let message = try bed.store(try bed.text(Bed.memberA, Bed.t, Bed.topic(Bed.news, "See you at six")))
        let theme = ThemeAppearance.resolvedTheme()
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        host.addSubview(input)
        let replyController = ChatReplyController()
        replyController.install(in: host, above: input, theme: theme)
        var saved: [String] = []
        var refusals: [String] = []
        var asked: [String] = []
        let editor = ChatMessageEditor(inputView: input, replyController: replyController, theme: theme,
                                       message: { id in id == message.uniqueIdentifier ? message : nil },
                                       rules: .group,
                                       save: { _, text in saved.append(text) })
        editor.onRefused = { words in
            refusals.append(words)
        }
        editor.refusal = { edited in
            asked.append(edited.uniqueIdentifier)
            return Self.closedWords
        }
        kept += [host, input, replyController, editor]
        input.text = "A draft"
        editor.begin(message, parts: MessageReplyHelper.editableParts("See you at six"), isSaved: false)
        input.text = "See you at seven"

        XCTAssertEqual(editor.submit(), .notNow)
        XCTAssertEqual(asked, [message.uniqueIdentifier])
        XCTAssertEqual(refusals, [Self.closedWords])
        XCTAssertEqual(saved, [], "an edit went into a topic closed to us")
        XCTAssertFalse(editor.isEditing)
        XCTAssertEqual(input.text, "See you at seven", "the words went with the edit")
    }

    /// The screen gives its field the place and keeps the reply begun by the key of its place; it shows the bar of a
    /// topic closed to us after those of a group read only, and an edit begun before its topic closed says so. A
    /// message of a topic closed to us offers no Edit, whatever opens it.
    func testTheScreenGivesItsFieldThePlaceAndRefusesWhatATopicClosedToUsTakesNot() throws {
        let screen = try ForumTopicWiringTests.source("Antidote/ChatGroupController.swift")
        try ForumTopicWiringTests.assertInOrder(
            screen, ["replyController.restorePending(forChatId: replyKey, theme: theme)",
                     "inputViewManager = ChatGroupInputViewManager(inputView: chatInputView,", "place: place)",
                     "self.replyController.savePending(forChatId: self.replyKey)",
                     "self.replyController.savePending(forChatId: self.replyKey)",
                     "messageEditor.refusal = { [weak self] message in",
                     "guard let self = self, self.closedToUs(rowOf: message) else {",
                     "return String(localized: \"air_forum_topic_closed\")",
                     "replyController.savePending(forChatId: replyKey)"])
        for gone in ["placeTakesText", "setGroupFieldless", "groupFieldless", "tableToSafeBottomConstraint"] {
            XCTAssertFalse(screen.contains(gone), gone)
        }
        let air = try ForumTopicWiringTests.source("Antidote/ChatGroupController+Air.swift")
        try ForumTopicWiringTests.assertInOrder(
            air, ["else if let text = right.readOnlyText {", "setGroupReadOnly(true)", "else if placeClosedToUs {",
                  "readOnlyBar.configure(text: String(localized: \"air_forum_topic_closed\"),",
                  "askTitle: nil, canAsk: false,",
                  "setGroupReadOnly(true)", "setGroupReadOnly(false)"])
        let tools = try ForumTopicWiringTests.source("Antidote/ChatGroupController+MessageTools.swift")
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func presentGroupMessageEditor(for message: OCTMessageAbstract, "
                          + "isCaption: Bool = false) {", in: tools),
            ["guard groupTakesOurMessages, ChatMessageEditRules.canEditGroupMessage(message),",
             "!closedToUs(rowOf: message),", "let text = message.messageText?.text else {",
             "AirToast.show(String(localized: \"air_tray_edit_unavailable\")"])
        XCTAssertTrue(tools.contains("facts.canEdit = facts.canEdit && !closedToUs(rowOf: message)"))
        XCTAssertFalse(tools.contains("ForumTopicScreens.topicOfRow(message) == nil"), "a topic that takes nothing")
    }

    // MARK: - Helpers

    /// Lessons, held open, and News, held closed since its state came.
    private static func topics() throws -> (open: OCTForumTopicHeld, closed: OCTForumTopicHeld) {
        let open = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                            icon: nil, title: "Lessons", stateAt: 1_798_106_300, closed: false)
        let closed = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000,
                                              icon: nil, title: "News", stateAt: 1_798_106_500, closed: true)
        return (open, closed)
    }

    /// The groups of the mock profile, the group of `bed` holding Lessons open and News closed; our role is a member's
    /// until the test gives another.
    private func closedNews(in bed: ForumTopicBed) throws -> TopicGroups {
        let groups = TopicGroups()
        groups.realm = bed.realm
        kept.append(groups)
        let (open, closed) = try Self.topics()
        groups.setForumTopicsHeld([Bed.lessons: open, Bed.news: closed], in: bed.chat)
        return groups
    }

    /// The field of `place` of the group of `bed` over `groups`, as the group's screen makes it; the test keeps it.
    private func field(of bed: ForumTopicBed, place: ForumTopicPlace,
                       groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock(),
                       objects: OCTSubmanagerObjectsMock? = nil) -> (ChatGroupInputViewManager, ChatInputView) {
        let objects = objects ?? OCTSubmanagerObjectsMock(realm: bed.realm)
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        let manager = ChatGroupInputViewManager(inputView: input,
                                                chat: bed.chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects,
                                                presentingViewController: presenter,
                                                place: place)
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
        let delegate = QuietClosedScreen()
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

    /// The body of the function of `signature` in `source`, to its closing brace at the depth of a member.
    private static func body(of signature: String, in source: String) throws -> String {
        let start = try XCTUnwrap(source.range(of: signature), signature)
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound ..< source.endIndex), signature)
        return String(source[start.upperBound ..< end.lowerBound])
    }

    /// The words of the labels of `view` and under it.
    private static func words(in view: UIView) -> [String] {
        let own = (view as? UILabel)?.text.map { [$0] } ?? []
        return own + view.subviews.flatMap { words(in: $0) }
    }

    /// A photo of the preview, as a send of picked media takes it.
    private static func picture() -> MediaSendPreviewItem {
        let picture = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        return .image(picture, fileName: nil)
    }

    /// Lets what a send put on the main queue run while the test holds what it touches.
    private func drainMainQueue() {
        let drained = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 30)
    }

    private func runMainLoop(seconds: TimeInterval, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// The groups of the mock profile with the messages of each text handed over, its parts as they went, and the times
/// our role is asked.
private final class TopicGroups: OCTSubmanagerGroupsMock {
    private(set) var texts: [[[String]]] = []
    private(set) var rolesAsked = 0

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        successBlock?([])
    }

    override func selfRole(in chat: OCTChat!) -> OCTToxGroupRole {
        rolesAsked += 1
        return super.selfRole(in: chat)
    }
}

/// The objects of the mock profile with each draft of the group it was given, in order.
private final class DraftObjects: OCTSubmanagerObjectsMock {
    private(set) var drafts: [String?] = []

    override func change(_ chat: OCTChat!, enteredText: String!) {
        drafts.append(enteredText)
    }
}

/// The keys of a profile in memory.
private final class DraftKeyValues: ProfileKeyValues {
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

private final class QuietClosedScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
