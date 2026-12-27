// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61 to 65): the notification of each place of a group with
 topics. A message notifies in the place its row stands in, a private message to us in General's, a reaction in the place
 of the message it is on; the title names the group, then the place; a tap opens the place over the list of topics, the
 feed alone with Show as messages on; opening a place takes away its own notifications, the app's and the push
 extension's, and none of another place; the feed takes away those of every place of the group. An event taken notifies
 nothing and is no message to the sounds of a chat; one not taken notifies as a text of the topic it names. A group
 without topics notifies as before.

 The coordinator over a profile of the test's own, as GroupWholeNotifyTests makes one; the level is set through the raw
 key of the app's defaults and put back afterwards.
 */
final class ForumTopicNotifyTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let levelKey = "user-info/notification-level"
    private static let mentionsOnlyKey = "user-info/group-mentions-only"
    private static let general = String(localized: "air_forum_topic_general")
    private static let unnamed = String(localized: "air_forum_topic_unnamed")

    private var keptLevel: Any?
    private var keptMentionsOnly: Any?
    /// What a coordinator reads, held by the test: the coordinator holds its groups weakly, as the session keeps them.
    private var kept: [AnyObject] = []
    /// What the coordinators made of each change of the messages, in order.
    private var heard: [NotificationCoordinator.MessagesHeard] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        keptLevel = UserDefaults.standard.object(forKey: ForumTopicNotifyTests.levelKey)
        keptMentionsOnly = UserDefaults.standard.object(forKey: ForumTopicNotifyTests.mentionsOnlyKey)
        UserDefaults.standard.set(NotifyLevel.normal.rawValue, forKey: ForumTopicNotifyTests.levelKey)
        UserDefaults.standard.removeObject(forKey: ForumTopicNotifyTests.mentionsOnlyKey)
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
    }

    override func tearDown() {
        for case let notifications as NotificationCoordinator in kept {
            notifications.messagesHeard = nil
        }
        kept = []
        heard = []
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        for (key, value) in [(ForumTopicNotifyTests.levelKey, keptLevel),
                             (ForumTopicNotifyTests.mentionsOnlyKey, keptMentionsOnly)] {
            if let value = value {
                UserDefaults.standard.set(value, forKey: key)
            } else {
                UserDefaults.standard.removeObject(forKey: key)
            }
        }
        super.tearDown()
    }

    // MARK: - The place a message notifies in (rule 61)

    /// A text or a file of a topic notifies in that topic's place, a text of no topic and a private message to us in
    /// General's, an event not taken in the topic it names; in a group not known here to have topics as before, and a
    /// tap there opens the chat as before.
    func testAMessageNotifiesInThePlaceItsRowStandsIn() throws {
        let bed = try makeBed("notify-places")
        let notifications = coordinator(bed, groups: OCTSubmanagerGroupsMock())
        let chatId: String = bed.chat.uniqueIdentifier
        let before = try bed.store(try bed.text(Bed.memberA, Bed.t, "Before the topics"))
        XCTAssertEqual(notifications.notifiedPlace(of: before), .group, "a group without topics notifies as before")
        XCTAssertEqual(tap(notifications.shownObject(message: before).action), "chat " + chatId)

        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "A lesson")))
        let ofGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t + 2_000, "Of General"))
        let photo = try bed.store(try bed.file(Bed.memberB, Bed.t + 3_000, Bed.photoOfQA, "photo.jpg"))
        let toUs = try bed.text(Bed.memberA, Bed.t + 4_000, Bed.topic(Bed.lessons, "Only to you"))
        toUs.groupPrivateMessage = true
        try bed.store(toUs)
        let notTaken = try bed.store(try bed.text(Bed.memberB, Bed.t + 5_000, TopicEvents.newNews(at: 1_798_106_000)))
        XCTAssertTrue(ForumTopicScreens.hasTopics(bed.chat, groups: nil), "a row of a topic labelled the group")

        let rows = [lesson, ofGeneral, photo, toUs, notTaken, before]
        XCTAssertEqual(rows.map { notifications.notifiedPlace(of: $0) },
                       [.topic(Bed.lessons), .general, .topic(Bed.qa), .general, .topic(Bed.news), .general])
        XCTAssertEqual(rows.map { tap(notifications.shownObject(message: $0).action) },
                       ["place \(chatId) \(Bed.lessons)", "place \(chatId) General", "place \(chatId) \(Bed.qa)",
                        "place \(chatId) General", "place \(chatId) \(Bed.news)", "place \(chatId) General"])
        XCTAssertEqual(ForumTopicNotify.place(of: lesson, hasTopics: false), .group)
    }

    /// A reaction notifies in the place of the message it is on, titled and opened as that place.
    func testAReactionNotifiesInThePlaceOfTheMessageItIsOn() throws {
        let bed = try makeBed("notify-reaction")
        let notifications = coordinator(bed, groups: try groupsHoldingHomework(bed))
        let chatId: String = bed.chat.uniqueIdentifier
        let lesson = try bed.store(try bed.text(Bed.memberA, Bed.t, Bed.topic(Bed.lessons, "Our lesson")))
        let ofGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, "Ours in General"))

        let onLesson = notifications.shownObject(reactionTo: lesson, emoji: "\u{1F44D}", reactorName: "Member")
        XCTAssertEqual(onLesson.title, "\u{2068}Lessons\u{2069} \u{203A} \u{2068}Homework\u{2069}")
        XCTAssertEqual(tap(onLesson.action), "place \(chatId) \(Bed.lessons)")
        let onGeneral = notifications.shownObject(reactionTo: ofGeneral, emoji: "\u{1F44D}", reactorName: "Member")
        XCTAssertEqual(onGeneral.title, "\u{2068}Lessons\u{2069} \u{203A} \u{2068}" + ForumTopicNotifyTests.general
                       + "\u{2069}")
        XCTAssertEqual(tap(onGeneral.action), "place \(chatId) General")
    }

    // MARK: - The title (rule 63)

    /// The group, then the place, each isolated: a topic held by its title, one not held as Unnamed topic, General by
    /// its word. A private message to us keeps its own title, which names who wrote it. No text names them too, No
    /// sender name says Khandaq alone; a group without topics names the group alone, as before.
    func testTheTitleNamesTheGroupThenThePlace() throws {
        let bed = try makeBed("notify-titles")
        let notifications = coordinator(bed, groups: try groupsHoldingHomework(bed))
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "A lesson")))
        let story = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, Bed.topic(Bed.news, "A story")))
        let ofGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t + 2_000, "Of General"))
        let toUs = try bed.text(Bed.memberB, Bed.t + 3_000, "Only to you")
        toUs.groupPrivateMessage = true
        try bed.store(toUs)
        func title(_ message: OCTMessageAbstract) -> String {
            return notifications.shownObject(message: message).title
        }

        XCTAssertEqual(title(lesson), "\u{2068}Lessons\u{2069} \u{203A} \u{2068}Homework\u{2069}")
        XCTAssertEqual(title(story), "\u{2068}Lessons\u{2069} \u{203A} \u{2068}" + ForumTopicNotifyTests.unnamed
                       + "\u{2069}", "a topic not held")
        XCTAssertEqual(title(ofGeneral), "\u{2068}Lessons\u{2069} \u{203A} \u{2068}" + ForumTopicNotifyTests.general
                       + "\u{2069}")
        XCTAssertFalse(title(toUs).contains("\u{203A}"), "a private message to us keeps its own title")
        XCTAssertTrue(title(toUs).contains(bed.nameB), "it names who wrote it")
        XCTAssertTrue(notifications.shownObject(message: lesson).body.hasSuffix("A lesson"), "the body as before")

        UserDefaults.standard.set(NotifyLevel.noText.rawValue, forKey: ForumTopicNotifyTests.levelKey)
        XCTAssertEqual(title(lesson), "\u{2068}Lessons\u{2069} \u{203A} \u{2068}Homework\u{2069}", "No text names both")
        UserDefaults.standard.set(NotifyLevel.noSender.rawValue, forKey: ForumTopicNotifyTests.levelKey)
        XCTAssertEqual(title(lesson), "Khandaq", "No sender name names neither")
        UserDefaults.standard.set(NotifyLevel.normal.rawValue, forKey: ForumTopicNotifyTests.levelKey)

        let hiking = try bed.otherChat()
        let walk = try bed.store(try bed.text(Bed.memberA, Bed.t + 4_000, "A walk"), in: hiking)
        XCTAssertEqual(title(walk), "Hiking", "a group without topics names the group alone, as before")
        XCTAssertEqual(tap(notifications.shownObject(message: walk).action), "chat " + (hiking.uniqueIdentifier ?? ""))
    }

    // MARK: - A tap (rule 64)

    /// A tap opens the place over the list of topics, General's General, the feed alone with Show as messages on; a
    /// group without topics opens as before. A notification of the app keeps its place through the archive of its
    /// action, a topic that is no id standing for General, and a tap on it opens the place through the coordinator.
    func testATapOpensItsPlaceOverTheListOrTheFeedAlone() throws {
        let bed = try makeBed("notify-tap")
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        let defaults = KeyValuesOfTheTest()
        let chat = bed.chat
        let chatId: String = chat.uniqueIdentifier
        func opens(_ topic: String?) -> [ForumTopicPlace?] {
            let reason = ForumTopicNotify.opening(of: chat, topic: topic, groups: groups, in: defaults)
            return ForumTopicOpening.places(of: chat, for: reason, groups: groups, in: defaults)
        }

        XCTAssertEqual(ForumTopicNotify.opening(of: chat, topic: Bed.lessons, groups: groups, in: defaults), .open)
        XCTAssertEqual(opens(Bed.lessons), [.group], "a group without topics opens as before")
        try bed.knowTopics()
        XCTAssertEqual(opens(Bed.lessons), [nil, .topic(Bed.lessons)], "a topic over the list")
        XCTAssertEqual(opens(nil), [nil, .general], "General over the list")
        XCTAssertEqual(opens("not a topic"), [nil, .general], "a topic that is no id stands for General")
        ForumTopicScreens.setShowsAsMessages(true, chatId: chatId, in: defaults)
        XCTAssertEqual(opens(Bed.lessons), [.feed], "the feed alone with Show as messages on")
        ForumTopicScreens.setShowsAsMessages(false, chatId: chatId, in: defaults)

        XCTAssertEqual([ForumTopicPlace.general, .topic(Bed.lessons), .group, .feed].map {
            tap(ForumTopicNotify.action(chatId: chatId, place: $0))
        }, ["place \(chatId) General", "place \(chatId) \(Bed.lessons)", "chat \(chatId)", "chat \(chatId)"])
        let actions = [NotificationAction.openGroupPlace(chatUniqueIdentifier: chatId, topic: Bed.lessons),
                       .openGroupPlace(chatUniqueIdentifier: chatId, topic: nil),
                       .openChat(chatUniqueIdentifier: chatId)]
        for action in actions {
            let back = try XCTUnwrap(NotificationAction(dictionary: action.archive()), tap(action))
            XCTAssertEqual(tap(back), tap(action), "the archive keeps the place")
            XCTAssertEqual(back.bandHint, NotificationAction.openChat(chatUniqueIdentifier: chatId).bandHint)
        }
        var odd = actions[0].archive()
        odd["TopicKey"] = "0000000000000000"
        XCTAssertEqual(tap(try XCTUnwrap(NotificationAction(dictionary: odd))), "place \(chatId) General")
        odd.removeValue(forKey: "ArgumentKey")
        XCTAssertNil(NotificationAction(dictionary: odd), "a place of no chat")

        let notifications = coordinator(bed, groups: groups)
        let opener = OpenerOfTheTest()
        notifications.delegate = opener
        for action in actions {
            let tapped = UILocalNotification()
            tapped.userInfo = action.archive()
            notifications.handleLocalNotification(tapped)
        }
        notifications.unbanNotificationsForChat(chat)
        XCTAssertEqual(opener.opened, ["place \(chatId) \(Bed.lessons)", "place \(chatId) General", "chat \(chatId)"])
    }

    // MARK: - What opening a place takes away (rule 65)

    /// Opening General or a topic takes away its own notifications, the app's and the push extension's, and none of
    /// another place, another group, a person, a request or a space not open; the feed takes away those of every place
    /// of the group; a group without topics takes away none, as before. What the app posted for the group before it
    /// had topics here is General's, and so is a push whose topic is no id.
    func testOpeningAPlaceTakesAwayItsOwnNotificationsOnly() throws {
        let bed = try makeBed("notify-open")
        let chat = bed.chat
        let chatId: String = chat.uniqueIdentifier
        let otherId = try bed.otherChat().uniqueIdentifier ?? ""
        func local(_ action: NotificationAction) -> [AnyHashable: Any] {
            return action.archive()
        }
        func push(_ group: String, _ topic: String?) -> [AnyHashable: Any] {
            var info: [AnyHashable: Any] = ["aps": ["alert": ["title": "Khandaq", "body": "New message"]],
                                            "sender_pubkey": Bed.memberA, "khq_gid": group]
            info[PushPreviewPresenter.topicKey] = topic
            return info
        }
        var ofAnotherSpace = local(.openGroupPlace(chatUniqueIdentifier: chatId, topic: nil))
        ofAnotherSpace[SpaceNotifications.tagKey] = "a1b2c3d4e5f60718"
        let center = DeliveredOfTheTest()
        center.delivered = [
            ("general", local(.openGroupPlace(chatUniqueIdentifier: chatId, topic: nil))),
            ("lessons", local(.openGroupPlace(chatUniqueIdentifier: chatId, topic: Bed.lessons))),
            ("news", local(.openGroupPlace(chatUniqueIdentifier: chatId, topic: Bed.news))),
            ("before", local(.openChat(chatUniqueIdentifier: chatId))),
            ("push-general", push(Bed.group.lowercased(), nil)),
            ("push-lessons", push(Bed.group, Bed.lessons)),
            ("push-odd", push(Bed.group, "0000000000000000")),
            ("other", local(.openGroupPlace(chatUniqueIdentifier: otherId, topic: Bed.lessons))),
            ("push-other", push(Bed.otherGroup, Bed.lessons)),
            ("person", ["aps": ["alert": "New message"], "sender_pubkey": Bed.memberB]),
            ("request", local(.openRequest(requestUniqueIdentifier: "request-1"))),
            ("space", ofAnotherSpace),
        ]
        func taken(_ place: ForumTopicPlace) -> [String] {
            return ForumTopicNotify.taken(by: place, from: center.delivered, chatId: chatId, groupId: Bed.group,
                                          open: nil)
        }

        XCTAssertEqual(taken(.general), ["general", "before", "push-general", "push-odd"])
        XCTAssertEqual(taken(.topic(Bed.lessons)), ["lessons", "push-lessons"])
        XCTAssertEqual(taken(.topic(Bed.qa)), [])
        XCTAssertEqual(taken(.feed), ["general", "lessons", "news", "before", "push-general", "push-lessons", "push-odd"])
        XCTAssertEqual(taken(.group), [], "a group without topics takes away none, as before")

        ForumTopicNotify.placeOpened(.topic(Bed.lessons), of: chat, center: center)
        XCTAssertEqual(center.removed, [["lessons", "push-lessons"]])
        ForumTopicNotify.placeOpened(.group, of: chat, center: center)
        ForumTopicNotify.placeOpened(.topic(Bed.qa), of: chat, center: center)
        XCTAssertEqual(center.removed, [["lessons", "push-lessons"]], "nothing to take away, nothing asked")
        XCTAssertEqual(center.listed, 2, "a group without topics lists nothing")
    }

    // MARK: - An event (rule 62)

    /// An event taken is a service line: it notifies nothing and is no message to the sounds of a chat, so the chat
    /// open on screen plays nothing for it; one not taken notifies as a text of the topic it names. A text and a file
    /// are messages to the sounds, a line of the group is none.
    func testAnEventTakenNotifiesNothingAndOneNotTakenNotifiesInItsTopic() throws {
        let bed = try makeBed("notify-events")
        let notifications = coordinator(bed, groups: OCTSubmanagerGroupsMock())
        let taken = try bed.text(Bed.memberA, Bed.t, TopicEvents.newLessons())
        taken.forumTopicTaken = true
        try bed.store(taken)
        let notTaken = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, TopicEvents.newNews(at: 1_798_106_000)))
        let lesson = try bed.store(try bed.text(Bed.memberA, Bed.t + 2_000, Bed.topic(Bed.lessons, "A lesson")))
        let photo = try bed.store(try bed.file(Bed.memberB, Bed.t + 3_000, Bed.photoOfQA, "photo.jpg"))
        let line = try bed.store(try bed.line(Bed.t + 4_000, "A member joined"))

        XCTAssertFalse(notifications.tellsOf(message: taken), "an event taken notified")
        XCTAssertTrue(notifications.tellsOf(message: notTaken), "an event not taken notifies")
        XCTAssertTrue(notifications.tellsOf(message: lesson))
        XCTAssertEqual(notifications.notifiedPlace(of: notTaken), .topic(Bed.news), "in the topic it names")
        XCTAssertEqual([taken, notTaken, lesson, photo, line].map { NotificationCoordinator.soundEvent(of: $0) },
                       [.systemLine, .message, .message, .message, .systemLine])
    }

    /// As objcTox stores a live event: the row in one write, its mark in the next, in one call on the main thread. The
    /// coordinator hears the row on a turn of its own after that call, and finds the mark: an event taken notifies
    /// nothing; one not taken notifies.
    func testAnEventTakenInTheCallThatStoresItNotifiesNothing() throws {
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: ForumTopicNotifyTests.levelKey)
        let bed = try makeBed("notify-live-event")
        _ = coordinator(bed, groups: OCTSubmanagerGroupsMock())
        try bed.knowTopics()
        settle(0.3)
        heard = []
        let now = Int64(Date().timeIntervalSince1970 * 1000)

        let taken = try bed.store(try bed.text(Bed.memberA, now + 10_000, TopicEvents.newLessons()))
        bed.realm.beginWriteTransaction()
        taken.forumTopicTaken = true
        try bed.realm.commitWriteTransaction()
        let first = try hear(1)
        XCTAssertEqual(first.last?.fresh.map { $0.uniqueIdentifier }, [taken.uniqueIdentifier], "the event was new")
        XCTAssertNil(first.last?.notified, "an event taken notified")

        let notTaken = try bed.store(try bed.text(Bed.memberB, now + 11_000, TopicEvents.newNews(at: 1_798_106_000)))
        XCTAssertEqual(try hear(2).last?.notified?.uniqueIdentifier, notTaken.uniqueIdentifier, "an event not taken")
    }

    // MARK: - Helpers

    /// The coordinator over the profile of `bed`, `groups` telling the topics held; kept until the test ends.
    private func coordinator(_ bed: ForumTopicBed, groups: OCTSubmanagerGroupsMock) -> NotificationCoordinator {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.submanagerGroups = groups
        notifications.messagesHeard = { [weak self] change in
            self?.heard.append(change)
        }
        kept += [objects, groups, notifications]
        settle(0.3)
        return notifications
    }

    /// Groups holding Lessons of the bed under the title "Homework", News not held.
    private func groupsHoldingHomework(_ bed: ForumTopicBed) throws -> OCTSubmanagerGroupsMock {
        let groups = OCTSubmanagerGroupsMock()
        let homework = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: nil, namedAt: 1_798_106_300, icon: nil,
                                                title: "Homework", stateAt: 0, closed: false)
        groups.setForumTopicsHeld([Bed.lessons: homework], in: bed.chat)
        return groups
    }

    /// What a tap on a notification opens, in words: a place of a group, or a chat as before.
    private func tap(_ action: NotificationAction) -> String {
        switch action {
            case .openGroupPlace(let chat, let topic):
                return "place " + chat + " " + (topic ?? "General")
            case .openChat(let chat):
                return "chat " + chat
            default:
                return "other"
        }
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

/// A notification center of the test's own: the delivered notifications it lists, how often it listed them, and the
/// removals asked of it.
private final class DeliveredOfTheTest: DeliveredCenter {
    var delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = []
    var removed: [[String]] = []
    var listed = 0

    func listDelivered(_ done: @escaping ([(identifier: String, userInfo: [AnyHashable: Any])]) -> Void) {
        listed += 1
        done(delivered)
    }

    func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {
        removed.append(identifiers)
    }
}

/// What the coordinator asked its delegate to open, in words, in order.
private final class OpenerOfTheTest: NotificationCoordinatorDelegate {
    var opened: [String] = []

    func notificationCoordinator(_ coordinator: NotificationCoordinator, showChat chat: OCTChat) {
        opened.append("chat " + (chat.uniqueIdentifier ?? ""))
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, showPlaceOf chat: OCTChat, topic: String?) {
        opened.append("place " + (chat.uniqueIdentifier ?? "") + " " + (topic ?? "General"))
    }

    func notificationCoordinatorShowFriendRequest(_ coordinator: NotificationCoordinator,
                                                  showRequest request: OCTFriendRequest) {
    }

    func notificationCoordinatorShowGroupInvites(_ coordinator: NotificationCoordinator) {
    }

    func notificationCoordinatorAnswerIncomingCall(_ coordinator: NotificationCoordinator, userInfo: String) {
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateFriendsBadge badge: Int) {
    }

    func notificationCoordinator(_ coordinator: NotificationCoordinator, updateChatsBadge badge: Int) {
    }
}

/// The keys of a profile in memory.
private final class KeyValuesOfTheTest: ProfileKeyValues {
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

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 62, 64 and 65): what the notifications of the places stand on, read
 from the source. objcTox stores a live text of a group and takes its event in the same call on the main thread, with
 nothing between them that waits for a later turn; the coordinator hears what a change inserted on a turn of its own
 (main.async), after that call, and the mark of an event taken is there when it asks whether to notify. Opening a place on
 the iPhone and on the iPad takes its notifications away; a tap on a notification of the app or on its band opens its
 place; the coordinator reads the groups of the session.
 */
final class ForumTopicNotifyWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let tox = "local_pod_repo/objcTox/Classes/Private/Wrapper/OCTTox.m"

    func testALiveEventIsTakenInTheCallThatStoresItAndHeardOnATurnAfterIt() throws {
        let groups = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let live = try XCTUnwrap(groups["tox:groupMessage:type:groupNumber:peerId:messageId:held:textAtMs:"])
        let between = try Self.between("        OCTMessageAbstract *stored = [realmManager addGroupMessageWithText:message\n",
                                       "        [self.forumTopics takeEventOfRow:stored inChat:chat own:NO];\n", in: live)
        for waits in ["dispatch_", "performSelector", "NSOperationQueue", "NSRunLoop", "CFRunLoop", "^{", "^("] {
            XCTAssertFalse(between.contains(waits), "between the row and its event, a wait for a later turn: \(waits)")
        }
        let short = try XCTUnwrap(groups["tox:groupMessage:type:groupNumber:peerId:messageId:"])
        try ForumTopicWiringTests.assertInOrder(short, [
            "    [self tox:tox groupMessage:message type:type groupNumber:groupNumber peerId:peerId messageId:messageId\n",
        ])
        try ForumTopicWiringTests.assertInOrder(try ForumTopicWiringTests.source(Self.tox), [
            "void groupMessageCallback(\n",
            "    dispatch_async(dispatch_get_main_queue(), ^{\n",
            "            [tox.delegate tox:tox groupMessage:message type:type groupNumber:groupNumber peerId:peerId messageId:messageId];\n",
        ])

        let coordinator = try ForumTopicWiringTests.source("Antidote/NotificationCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(coordinator, [
            "                let taken = self.take(inserted: rows)\n",
            "                DispatchQueue.main.async { [weak self] in\n",
            "                    self?.hear(inserted: taken.inserted, fresh: taken.fresh)\n",
        ])
        try ForumTopicWiringTests.assertInOrder(coordinator, [
            "    func shouldEnqueueMessage(_ message: OCTMessageAbstract) -> Bool {\n",
            "        if ForumTopicScreens.isEventLine(message) {\n            return false\n        }\n",
            "        if message.messageText != nil || message.messageFile != nil {\n",
        ])
    }

    func testOpeningAPlaceTakesItsNotificationsAwayAndATapOpensIt() throws {
        let tabs = try ForumTopicWiringTests.source("Antidote/ChatsTabCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(tabs, [
            "    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {\n",
            "        delegate?.chatsTabCoordinator(self, chatWillAppear: controller.chat)\n",
            "        delegate?.chatsTabCoordinator(self, placeWillAppear: controller.place, of: controller.chat)\n    }\n",
        ])

        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(session, [
            "        notificationCoordinator.submanagerGroups = toxManager.groups\n",
        ])
        try ForumTopicWiringTests.assertInOrder(session, [
            "            case .openGroupPlace(let identifier, let topic):\n                openGroupPlace(identifier, topic: topic)\n",
        ])
        for opener in ["    func openGroupPlace(_ identifier: String, topic: String?) {\n",
                       "    func notificationCoordinator(_ coordinator: NotificationCoordinator, showPlaceOf chat: OCTChat, topic: String?) {\n"] {
            try ForumTopicWiringTests.assertInOrder(session, [
                opener,
                "        showChat(chat, for: ForumTopicNotify.opening(of: chat, topic: topic, groups: toxManager.groups))\n    }\n",
            ])
        }
        try ForumTopicWiringTests.assertInOrder(session, [
            "    func chatsTabCoordinator(_ coordinator: ChatsTabCoordinator, placeWillAppear place: ForumTopicPlace, of chat: OCTChat) {\n",
            "        notificationCoordinator.placeOpened(place, of: chat)\n    }\n",
        ])
        try ForumTopicWiringTests.assertInOrder(session, [
            "    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {\n",
            "        notificationCoordinator.banNotificationsForChat(controller.chat)\n",
            "        notificationCoordinator.placeOpened(controller.place, of: controller.chat)\n",
        ])

        let coordinator = try ForumTopicWiringTests.source("Antidote/NotificationCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(coordinator, [
            "    func placeOpened(_ place: ForumTopicPlace, of chat: OCTChat) {\n        ForumTopicNotify.placeOpened(place, of: chat)\n",
        ])
        try ForumTopicWiringTests.assertInOrder(coordinator, [
            "            case .openGroupPlace(let identifier, let topic):\n",
            "                delegate?.notificationCoordinator(self, showPlaceOf: chat, topic: topic)\n",
        ])
    }

    /// The text of `body` between `first` and the next `second` after it.
    private static func between(_ first: String, _ second: String, in body: String, file: StaticString = #filePath,
                                line: UInt = #line) throws -> String {
        let start = try XCTUnwrap(body.range(of: first), first, file: file, line: line)
        let end = try XCTUnwrap(body.range(of: second, range: start.upperBound..<body.endIndex), second + " after it",
                                file: file, line: line)
        return String(body[start.upperBound..<end.lowerBound])
    }
}
