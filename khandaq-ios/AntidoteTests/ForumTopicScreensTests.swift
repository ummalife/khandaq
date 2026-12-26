// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 42 to 51, 12.15): the places of a group with topics and
/// the keys of what each keeps; where a group opens, for a tap, a text shared to it and a message of it to go to; the
/// screens shown already and a screen that takes another's place; what this device keeps of the places of a group, as
/// the group is left and as it goes; the titles, glyphs and tones of the rows; the service line of an event taken.
final class ForumTopicScreensTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var resumeKeys: [String] = []
    private var kept: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        GlobalSearchScrollTarget.pending = nil
    }

    override func tearDown() {
        // A place gone writes nothing in this run until it opens again.
        resumeKeys.forEach { ResumePlaceStore.opened(chat: $0) }
        resumeKeys = []
        kept = []
        GlobalSearchScrollTarget.pending = nil
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        super.tearDown()
    }

    // MARK: - Places and their keys (rules 44 and 47, decision 7)

    func testEachPlaceKeepsByAKeyOfItsOwnAndShowsItsOwnRows() {
        let chatId = "chat-1"
        let lessons = ForumTopicPlace.topic(Bed.lessons)
        XCTAssertEqual([ForumTopicPlace.group, .feed, .general, lessons].map { $0.chatKey(chatId) },
                       [chatId, chatId, chatId, chatId + "#" + Bed.lessons],
                       "General and the feed keep the group's draft, reply and pins; a topic its own")
        XCTAssertEqual([ForumTopicPlace.group, .feed, .general, lessons].map { $0.viewKey(chatId) },
                       [chatId, chatId + "#*", chatId, chatId + "#" + Bed.lessons],
                       "General goes on where the group was; the feed and a topic keep their own place")
        XCTAssertEqual([ForumTopicPlace.group, .feed, .general, lessons].map { $0.showsEveryRow },
                       [true, true, false, false])
        XCTAssertEqual([ForumTopicPlace.group, .feed, .general, lessons].map { $0.titlesRuns },
                       [false, true, false, false])
        XCTAssertEqual([ForumTopicPlace.group, .feed, .general, lessons].map { $0.topicId },
                       [nil, nil, nil, Bed.lessons])
        XCTAssertNil(ForumTopicPlace.group.logPredicate)
        XCTAssertNil(ForumTopicPlace.feed.logPredicate)
        XCTAssertEqual(ForumTopicPlace.general.logPredicate, NSPredicate(format: "forumTopic == nil"))
        XCTAssertEqual(lessons.logPredicate, NSPredicate(format: "forumTopic == %@", Bed.lessons))
        XCTAssertTrue(ForumTopicPlace.general.shows(rowTopic: nil))
        XCTAssertFalse(ForumTopicPlace.general.shows(rowTopic: Bed.lessons))
        XCTAssertTrue(lessons.shows(rowTopic: Bed.lessons))
        XCTAssertFalse(lessons.shows(rowTopic: Bed.news))
        XCTAssertFalse(lessons.shows(rowTopic: nil))
        XCTAssertTrue(ForumTopicPlace.feed.shows(rowTopic: Bed.news))
        XCTAssertEqual(ForumTopicPlace.of(topic: nil), .general)
        XCTAssertEqual(ForumTopicPlace.of(topic: Bed.news), .topic(Bed.news))
    }

    // MARK: - Where a group opens (rule 42, decisions 1, 2 and 6)

    func testAGroupWithTopicsOpensOnItsListOrItsFeedAndATextSharedToItOnGeneral() throws {
        let bed = try makeBed("opens")
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        let defaults = KeyValues()
        let chat = bed.chat
        func opens(_ reason: ForumTopicOpening.Reason) -> [ForumTopicPlace?] {
            return ForumTopicOpening.places(of: chat, for: reason, groups: groups, in: defaults)
        }

        XCTAssertEqual(opens(.open), [.group], "a group without topics opens as before")
        XCTAssertEqual(opens(.shared), [.group])

        try bed.knowTopics()
        XCTAssertEqual(opens(.open), [nil], "a group with topics opens on its list")
        XCTAssertEqual(opens(.shared), [.general], "a text shared to it went into General")

        ForumTopicScreens.setShowsAsMessages(true, chatId: chat.uniqueIdentifier, in: defaults)
        XCTAssertEqual(opens(.open), [.feed], "Show as messages on")
        XCTAssertEqual(opens(.shared), [.general])
        XCTAssertFalse(ForumTopicScreens.showsAsMessages("another chat", in: defaults), "kept for the group alone")

        ForumTopicScreens.setShowsAsMessages(false, chatId: chat.uniqueIdentifier, in: defaults)
        XCTAssertEqual(opens(.open), [nil])
        XCTAssertNil(defaults.object(forKey: ForumTopicScreens.feedKeyPrefix + chat.uniqueIdentifier))
    }

    /// Rule 51: a message to go to opens its place over the list, or the feed alone; a group without topics as before.
    func testAMessageOpensThePlaceItStandsInOverTheListOrTheFeedAlone() throws {
        let bed = try makeBed("message")
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept += [groups, objects]
        let defaults = KeyValues()
        let chat = bed.chat
        let ofGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t, "Of General"))
        let ofLessons = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "Of Lessons")))
        ForumTopicScreens.forgetLeftGroups()

        XCTAssertEqual(ForumTopicOpening.places(of: chat, for: .message(.topic(Bed.lessons)), groups: groups, in: defaults),
                       [nil, .topic(Bed.lessons)])
        XCTAssertEqual(ForumTopicOpening.places(of: chat, for: .message(.general), groups: groups, in: defaults),
                       [nil, .general])
        XCTAssertEqual(ForumTopicOpening.places(of: chat, for: .message(.feed), groups: groups, in: defaults), [.feed])
        XCTAssertEqual(ForumTopicOpening.places(of: chat, for: .message(.group), groups: groups, in: defaults), [.group])

        XCTAssertTrue(places.knowsTopics(ofChat: chat.uniqueIdentifier), "the row of a topic labelled the group")
        XCTAssertEqual(ForumTopicScreens.placeOfMessage(ofGeneral, in: chat, groups: groups, in: defaults), .general)
        XCTAssertEqual(ForumTopicScreens.placeOfMessage(ofLessons, in: chat, groups: groups, in: defaults),
                       .topic(Bed.lessons))
        ForumTopicScreens.setShowsAsMessages(true, chatId: chat.uniqueIdentifier, in: defaults)
        XCTAssertEqual(ForumTopicScreens.placeOfMessage(ofLessons, in: chat, groups: groups, in: defaults), .feed)
        ForumTopicScreens.setShowsAsMessages(false, chatId: chat.uniqueIdentifier, in: defaults)

        // A hit of the search, or a message chosen in the gallery, waits for the group: its place.
        GlobalSearchScrollTarget.pending = (chatId: chat.uniqueIdentifier, messageId: ofLessons.uniqueIdentifier)
        XCTAssertEqual(ForumTopicOpening.reason(for: chat, asked: .open, objects: objects, groups: groups),
                       .message(.topic(Bed.lessons)))
        XCTAssertEqual(ForumTopicOpening.reason(for: chat, asked: .shared, objects: objects, groups: groups), .shared,
                       "a text shared goes where it went")
        GlobalSearchScrollTarget.pending = (chatId: "another chat", messageId: ofLessons.uniqueIdentifier)
        XCTAssertEqual(ForumTopicOpening.reason(for: chat, asked: .open, objects: objects, groups: groups), .open)
        GlobalSearchScrollTarget.pending = (chatId: chat.uniqueIdentifier, messageId: "no message")
        XCTAssertEqual(ForumTopicOpening.reason(for: chat, asked: .open, objects: objects, groups: groups), .open)
    }

    /// Rule 21: a group left is no group with topics; joined again, it is one again in this run once a topic comes.
    func testAGroupLeftOpensAsBeforeUntilATopicComesAgain() throws {
        let bed = try makeBed("left")
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        kept.append(groups)
        let defaults = KeyValues()
        let chat = bed.chat
        try bed.knowTopics()
        XCTAssertNil(ForumTopicScreens.openingPlace(of: chat, groups: groups, in: defaults))

        groups.leftChats.insert(chat.uniqueIdentifier)
        XCTAssertEqual(ForumTopicScreens.openingPlace(of: chat, groups: groups, in: defaults), .group)
        XCTAssertFalse(ForumTopicScreens.hasTopics(chat, groups: groups))

        groups.leftChats.remove(chat.uniqueIdentifier)
        XCTAssertEqual(ForumTopicScreens.openingPlace(of: chat, groups: groups, in: defaults), .group,
                       "joined again, with no topic yet")
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        try bed.store(try bed.text(Bed.memberB, nowMs + 2_000, Bed.topic(Bed.news, "A topic again")))
        XCTAssertNil(ForumTopicScreens.openingPlace(of: chat, groups: groups, in: defaults), "a topic came")
    }

    // MARK: - The screens shown, and a screen in another's place

    func testTheListOfTheGroupIsShownForAPlainOpenAndNotForAPlace() throws {
        let bed = try makeBed("shown")
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept += [groups, objects]
        let other = try bed.otherChat()
        let list = ForumTopicListController(theme: ThemeAppearance.resolvedTheme(), chat: bed.chat,
                                            submanagerGroups: groups, submanagerObjects: objects)

        XCTAssertTrue(ForumTopicOpening.isShown(bed.chat, as: [nil], for: .open, on: list))
        XCTAssertTrue(ForumTopicOpening.isShown(bed.chat, as: [.feed], for: .open, on: list), "any screen of the group")
        XCTAssertFalse(ForumTopicOpening.isShown(bed.chat, as: [nil, .topic(Bed.lessons)],
                                                 for: .message(.topic(Bed.lessons)), on: list))
        XCTAssertFalse(ForumTopicOpening.isShown(bed.chat, as: [.general], for: .shared, on: list))
        XCTAssertFalse(ForumTopicOpening.isShown(other, as: [nil], for: .open, on: list), "the list of another group")
        XCTAssertFalse(ForumTopicOpening.isShown(bed.chat, as: [nil], for: .open, on: UIViewController()))
        XCTAssertFalse(ForumTopicOpening.isShown(bed.chat, as: [nil], for: .open, on: nil))
    }

    func testAScreenTakesThePlaceOfAnotherAndTheScreensOverItGo() {
        let root = UIViewController()
        let navigation = UINavigationController(rootViewController: root)
        let old = UIViewController()
        let over = UIViewController()
        let new = UIViewController()
        navigation.setViewControllers([root, old, over], animated: false)

        ForumTopicOpening.replace(old, with: new)

        XCTAssertEqual(navigation.viewControllers.count, 2)
        XCTAssertTrue(navigation.viewControllers.first === root)
        XCTAssertTrue(navigation.viewControllers.last === new)
        ForumTopicOpening.replace(UIViewController(), with: old)
        XCTAssertTrue(navigation.viewControllers.last === new, "a screen in no stack takes no place")
    }

    // MARK: - What the places keep, as the group is left and as it goes (rules 21, 47 and 50)

    func testLeavingKeepsWhatThePlacesKeptAndDeletingTakesItAll() {
        let defaults = KeyValues()
        let chatId = "chat-" + UUID().uuidString
        let otherId = "chat-" + UUID().uuidString
        let lessons = ForumTopicPlace.topic(Bed.lessons)
        let lessonsKey = lessons.viewKey(chatId)
        let feedKey = ForumTopicPlace.feed.viewKey(chatId)
        resumeKeys += [lessonsKey, feedKey, lessons.viewKey(otherId)]
        for id in [chatId, otherId] {
            ForumTopicScreens.keeps(lessons, ofChat: id, in: defaults)
            ForumTopicScreens.keeps(.general, ofChat: id, in: defaults)
            ResumePlaceStore.save(ResumePlace.Place.at("m1", offset: 12, time: 1_700_000_000), forChat: lessons.viewKey(id),
                                  in: defaults)
            ChatPinStore.save(["m2"], forChat: lessons.chatKey(id), in: defaults)
            ForumTopicReadStore.save(["": 1_700_000_100, Bed.lessons: 1_700_000_200], forChat: id, in: defaults)
            ForumTopicScreens.setShowsAsMessages(true, chatId: id, in: defaults)
        }
        ResumePlaceStore.save(ResumePlace.Place.at("m3", offset: 0, time: 1_700_000_000), forChat: feedKey, in: defaults)
        XCTAssertEqual(ForumTopicScreens.keptTopics(ofChat: chatId, in: defaults), [Bed.lessons], "General keeps none")

        ForumTopicScreens.groupLeft(chatId, in: defaults)
        XCTAssertFalse(ForumTopicScreens.showsAsMessages(chatId, in: defaults), "Show as messages goes with the topics")
        XCTAssertFalse(ResumePlaceStore.place(forChat: lessonsKey, in: defaults).atEnd, "where the topic was left stays")
        XCTAssertEqual(ChatPinStore.pins(forChat: lessons.chatKey(chatId), in: defaults), ["m2"])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: chatId, in: defaults).count, 2, "the marks still count its unread")

        ForumTopicScreens.groupGone(chatId, in: defaults)
        XCTAssertTrue(ResumePlaceStore.place(forChat: lessonsKey, in: defaults).atEnd)
        XCTAssertTrue(ResumePlaceStore.place(forChat: feedKey, in: defaults).atEnd)
        XCTAssertEqual(ChatPinStore.pins(forChat: lessons.chatKey(chatId), in: defaults), [])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: chatId, in: defaults), [:])
        XCTAssertEqual(ForumTopicScreens.keptTopics(ofChat: chatId, in: defaults), [])
        XCTAssertFalse(ForumTopicScreens.showsAsMessages(chatId, in: defaults))

        XCTAssertFalse(ResumePlaceStore.place(forChat: lessons.viewKey(otherId), in: defaults).atEnd, "another group's")
        XCTAssertEqual(ChatPinStore.pins(forChat: lessons.chatKey(otherId), in: defaults), ["m2"])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: otherId, in: defaults).count, 2)
        XCTAssertTrue(ForumTopicScreens.showsAsMessages(otherId, in: defaults))
    }

    // MARK: - Titles, glyphs and tones (rule 34, §5)

    func testATopicGoesByItsTitleAndItsIconOrFirstLetterAndGeneralByItsWord() throws {
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 0, closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: nil, namedAt: 1_798_106_000, icon: nil,
                                            title: "news", stateAt: 0, closed: false)
        let empty = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: nil, namedAt: 1_798_106_000, icon: nil,
                                             title: "", stateAt: 0, closed: false)
        let unnamed = String(localized: "air_forum_topic_unnamed")

        XCTAssertEqual(ForumTopicScreens.title(of: lessons), "Lessons")
        XCTAssertEqual(ForumTopicScreens.title(of: nil), unnamed, "a topic not held")
        XCTAssertEqual(ForumTopicScreens.title(of: empty), unnamed, "a title that comes out empty")
        XCTAssertEqual(ForumTopicScreens.glyph(of: lessons, shownTitle: "Lessons"), "\u{1F4DA}")
        XCTAssertEqual(ForumTopicScreens.glyph(of: news, shownTitle: "news"), "N", "the first letter, in capitals")
        XCTAssertEqual(ForumTopicScreens.firstLetter("  \u{1F4DA} Books"), "\u{1F4DA}")
        XCTAssertEqual(ForumTopicScreens.firstLetter("   "), "")

        let bed = try makeBed("titles")
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        groups.setForumTopicsHeld([Bed.lessons: lessons], in: bed.chat)
        XCTAssertEqual(ForumTopicScreens.title(of: .general, in: bed.chat, groups: groups),
                       String(localized: "air_forum_topic_general"))
        XCTAssertEqual(ForumTopicScreens.title(of: .topic(Bed.lessons), in: bed.chat, groups: groups), "Lessons")
        XCTAssertEqual(ForumTopicScreens.title(of: .topic(Bed.news), in: bed.chat, groups: groups), unnamed)
        XCTAssertNil(ForumTopicScreens.title(of: .feed, in: bed.chat, groups: groups))
        XCTAssertNil(ForumTopicScreens.title(of: .group, in: bed.chat, groups: groups))

        XCTAssertEqual(ForumTopicScreens.tone(of: .general, chatId: "chat-1"), AirTone.index(for: "chat-1"),
                       "General in the tone of the group")
        XCTAssertEqual(ForumTopicScreens.tone(of: .topic(Bed.lessons), chatId: "chat-1"), AirTone.index(for: Bed.lessons))
    }

    /// What the group holds is read again once it changes, and not before.
    func testTheTopicsHeldAreReadAgainOnceTheyChange() throws {
        let bed = try makeBed("held")
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: nil, namedAt: 1_798_106_300, icon: nil,
                                               title: "Lessons", stateAt: 0, closed: false)
        groups.setForumTopicsHeld([Bed.lessons: lessons], in: bed.chat)
        XCTAssertEqual(Array(ForumTopicScreens.held(of: bed.chat, groups: groups).keys), [Bed.lessons])

        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex)
        groups.forumTopicsHeldByGroup[chatId.uppercased()] = [:]
        XCTAssertEqual(Array(ForumTopicScreens.held(of: bed.chat, groups: groups).keys), [Bed.lessons], "read once")

        groups.setForumTopicsHeld([:], in: bed.chat)
        XCTAssertTrue(ForumTopicScreens.held(of: bed.chat, groups: groups).isEmpty, "read again as they changed")
    }

    // MARK: - An event taken (rules 9 and 10)

    func testAnEventTakenIsAServiceLineInTheWordsOfThisDeviceAndOneNotTakenIsNone() throws {
        let bed = try makeBed("events")
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        let taken = try bed.text(Bed.memberA, Bed.t, TopicEvents.newLessons())
        taken.forumTopicTaken = true
        try bed.store(taken)
        let notTaken = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, TopicEvents.newNews(at: 1_798_106_000)))
        let line = try bed.store(try bed.line(Bed.t + 2_000, "A member joined"))

        XCTAssertTrue(ForumTopicScreens.isEventLine(taken))
        XCTAssertTrue(ForumTopicScreens.isServiceLine(taken))
        XCTAssertEqual(ForumTopicScreens.eventLine(of: taken, in: bed.chat, groups: groups),
                       String(localized: "air_forum_topic_event_new_format", NameDisplay.isolate("Lessons")),
                       "the title the event sets")
        XCTAssertFalse(ForumTopicScreens.isEventLine(notTaken))
        XCTAssertFalse(ForumTopicScreens.isServiceLine(notTaken))
        XCTAssertNil(ForumTopicScreens.eventLine(of: notTaken, in: bed.chat, groups: groups),
                     "an event not taken is its writer's words")
        XCTAssertFalse(ForumTopicScreens.isEventLine(line))
        XCTAssertTrue(ForumTopicScreens.isServiceLine(line), "a line of this device")

        XCTAssertEqual(ForumTopicScreens.eventWords(kOCTForumTopicOpEdit), "air_forum_topic_event_edit_format")
        XCTAssertEqual(ForumTopicScreens.eventWords(kOCTForumTopicOpClose), "air_forum_topic_event_close_format")
        XCTAssertEqual(ForumTopicScreens.eventWords(kOCTForumTopicOpOpen), "air_forum_topic_event_open_format")
        XCTAssertEqual(ForumTopicScreens.eventWords("new"), "air_forum_topic_event_new_format")
    }
}

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rules 44 to 47, decisions 3 and 7, 12.15): the screen of a place
/// of a group with topics, made on mocks of the managers over a profile of the test's own: General shows the rows that
/// stand in no topic, a topic its own, the feed every row; the feed titles each run of one place at its oldest message,
/// an event taken standing in no run; a row of the feed keeps its pins with its own place; a message not on the screen
/// stands elsewhere; each place keeps the reply begun by a key of its own.
final class ForumTopicPlaceScreenTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var savedKeys: (() -> [String])?
    private var kept: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        kept = []
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        super.tearDown()
    }

    func testEachPlaceShowsItsOwnRowsAndTheFeedTitlesEachRunAtItsOldestMessage() throws {
        let bed = try makeBed("place-screens")
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        kept.append(groups)
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: nil, namedAt: 1_798_106_300, icon: nil,
                                               title: "Lessons", stateAt: 0, closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: nil, namedAt: 1_798_106_000, icon: nil,
                                            title: "News", stateAt: 0, closed: false)
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: bed.chat)
        let first = try bed.store(try bed.text(Bed.memberA, Bed.t, "First of General"))
        let lesson = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "A lesson")))
        let event = try bed.text(Bed.memberA, Bed.t + 1_500, TopicEvents.closeLessons(at: 1_798_106_400))
        event.forumTopicTaken = true
        try bed.store(event)
        let another = try bed.store(try bed.text(Bed.memberB, Bed.t + 2_000, Bed.topic(Bed.lessons, "Another lesson")))
        let second = try bed.store(try bed.text(Bed.memberA, Bed.t + 3_000, "Second of General"))
        let story = try bed.store(try bed.text(Bed.memberB, Bed.t + 4_000, Bed.topic(Bed.news, "A story")))
        let ids: ([OCTMessageAbstract]) -> [String] = { rows in rows.map { $0.uniqueIdentifier } }

        let general = try screen(of: .general, on: bed, groups: groups)
        XCTAssertEqual(Self.ids(of: general.messages), ids([second, first]))
        let topic = try screen(of: .topic(Bed.lessons), on: bed, groups: groups)
        XCTAssertEqual(Self.ids(of: topic.messages), ids([another, event, lesson]))
        let feed = try screen(of: .feed, on: bed, groups: groups)
        XCTAssertEqual(Self.ids(of: feed.messages), ids([story, second, another, event, lesson, first]))

        // The log is flipped: the row after is the older one. A run begins at its oldest message; the event taken stands
        // in no run, so the two lessons are one run.
        let word = String(localized: "air_forum_topic_general")
        XCTAssertEqual((0 ..< 6).map { feed.feedTitle(forDisplayIndex: $0) }, ["News", word, nil, nil, "Lessons", word])
        XCTAssertEqual((0 ..< 2).map { general.feedTitle(forDisplayIndex: $0) }, [nil, nil], "General titles no run")
        XCTAssertNil(topic.feedTitle(forDisplayIndex: 2))

        // Decision 7: a row of the feed keeps its pins with its own place; General's and the feed's are the group's.
        let chatId: String = bed.chat.uniqueIdentifier
        XCTAssertEqual(feed.placeOfRow(id: lesson.uniqueIdentifier), .topic(Bed.lessons))
        XCTAssertEqual(feed.pinsKey(of: lesson.uniqueIdentifier), chatId + "#" + Bed.lessons)
        XCTAssertEqual(feed.pinsKey(of: first.uniqueIdentifier), chatId)
        XCTAssertEqual(feed.pinsKey, chatId)
        XCTAssertEqual(general.pinsKey, chatId)
        XCTAssertEqual(topic.pinsKey, chatId + "#" + Bed.lessons)
        XCTAssertEqual(topic.placeOfRow(id: lesson.uniqueIdentifier), .topic(Bed.lessons))
        XCTAssertEqual([general.placeViewKey, topic.placeViewKey, feed.placeViewKey],
                       [chatId, chatId + "#" + Bed.lessons, chatId + "#*"])

        // Rule 51: a message stands on the screen of its place; elsewhere, its place opens.
        XCTAssertTrue(general.standsHere(messageId: first.uniqueIdentifier))
        XCTAssertFalse(general.standsHere(messageId: lesson.uniqueIdentifier))
        XCTAssertTrue(feed.standsHere(messageId: lesson.uniqueIdentifier))
        XCTAssertEqual(general.placeElsewhere(ofMessage: lesson.uniqueIdentifier), .topic(Bed.lessons))
        XCTAssertEqual(topic.placeElsewhere(ofMessage: story.uniqueIdentifier), .topic(Bed.news))
        XCTAssertEqual(topic.placeElsewhere(ofMessage: first.uniqueIdentifier), .general)
        XCTAssertNil(general.placeElsewhere(ofMessage: second.uniqueIdentifier))
        XCTAssertNil(feed.placeElsewhere(ofMessage: lesson.uniqueIdentifier), "the feed shows every row")
        XCTAssertNil(general.placeElsewhere(ofMessage: "no message"))

        // Rule 47: the reply begun is kept by the key of the place: a topic's own, the group's on General and the feed.
        XCTAssertEqual([general.replyKey, topic.replyKey, feed.replyKey], [chatId, chatId + "#" + Bed.lessons, chatId])
    }

    // MARK: - Helpers

    /// The screen of `place` of the group of `bed`, on mocks of the managers; the test keeps them.
    private func screen(of place: ForumTopicPlace, on bed: ForumTopicBed,
                        groups: OCTSubmanagerGroupsMock) throws -> ChatGroupController {
        let realm: RLMRealm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietPlaceScreen()
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: bed.chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate, place: place)
        kept += [objects, friends, chats, user, delegate, screen]
        return screen
    }

    private static func ids(of results: Results<OCTMessageAbstract>) -> [String] {
        return (0 ..< results.count).map { results[$0].uniqueIdentifier }
    }
}

private final class QuietPlaceScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

/// The keys of a profile in memory.
private final class KeyValues: ProfileKeyValues {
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

/// The two members of the bed by their part in the tests of the topics, and the name the bed gives the rows of each.
extension ForumTopicBed {
    static let memberA = ForumTopicBed.amina
    static let memberB = ForumTopicBed.omar

    var nameA: String {
        return nameOnRows(ForumTopicBed.memberA)
    }

    var nameB: String {
        return nameOnRows(ForumTopicBed.memberB)
    }

    private func nameOnRows(_ member: String) -> String {
        return (try? text(member, 0, ""))?.messageText?.groupPeerName ?? ""
    }
}
