// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md §5, rules 35, 43 and 46, decision 5): the rows of the list of a
/// group's topics as a profile of the test's own holds its messages: General first, then the topics held by their
/// latest message here, then the ids of messages that no topic held names; each with the newest message of its place
/// and its author, the glyph of its tile, the lock of a closed topic, General's draft on General's row alone, and the
/// unread of its place. The unread of the places add up to the unread of the group's row in the list of chats as places
/// are read one by one and all at once, a message past its end counted in no place, a whole of a group once.
final class ForumTopicListTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var chatIds: [String] = []
    private var savedKeys: (() -> [String])?
    private var kept: [AnyObject] = []
    private let timeFormatter = DateFormatter(type: .time)
    private let dateFormatter = DateFormatter(type: .relativeDate)

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        for chatId in chatIds {
            ForumTopicScreens.groupGone(chatId)
        }
        chatIds = []
        kept = []
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        super.tearDown()
    }

    func testGeneralComesFirstThenTheTopicsHeldByTheirLatestMessageThenTheIdsNoTopicHeldNames() throws {
        let (bed, groups, objects) = try listBed("order")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberA, Bed.t, "Of General"))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "Of Lessons")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 2_000, Bed.topic(Bed.news, "Of News")))
        try bed.store(try bed.text(Bed.memberA, Bed.t + 3_000, Bed.topic(Bed.lessons, "Lessons again")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 4_000, Bed.topic(Bed.qa, "Of a topic not held")))

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)

        XCTAssertEqual(rows.places, [.general, .topic(Bed.lessons), .topic(Bed.news), .topic(Bed.qa)])
        XCTAssertEqual(rows.entries.map { $0.id }, rows.places.map { $0.viewKey(bed.chat.uniqueIdentifier) })
        let unnamed = String(localized: "air_forum_topic_unnamed")
        XCTAssertEqual(rows.entries.map { $0.title },
                       [String(localized: "air_forum_topic_general"), "Lessons", "News", unnamed])
        XCTAssertEqual(rows.entries.map { $0.topicGlyph },
                       [ForumTopicScreens.generalGlyph, "\u{1F4DA}", "N", ForumTopicScreens.firstLetter(unnamed)])
        XCTAssertEqual(rows.entries.map { $0.preview }, ["Of General", "Lessons again", "Of News", "Of a topic not held"])
        XCTAssertEqual(rows.entries.map { $0.previewAuthor }, [bed.nameA, bed.nameA, bed.nameB, bed.nameB],
                       "a row names the author of its newest message, never its topic")
        XCTAssertEqual(rows.entries.map { $0.isClosedTopic }, [false, false, true, false], "News is closed")
        XCTAssertEqual(rows.entries.map { $0.kind }, [.group, .group, .group, .group])
    }

    /// Decision 5: General's row shows the draft of the group; a topic's row shows its last message.
    func testGeneralsRowShowsTheDraftOfTheGroupAndATopicsRowItsLastMessage() throws {
        let (bed, groups, objects) = try listBed("draft")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberA, Bed.t, "Of General"))
        try bed.store(try bed.text(Bed.memberB, 1_798_106_600_000, Bed.topic(Bed.lessons, "Of Lessons")))
        let realm: RLMRealm = bed.realm
        realm.beginWriteTransaction()
        bed.chat.enteredText = "Words begun"
        try realm.commitWriteTransaction()

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)

        XCTAssertEqual(Array(rows.places.prefix(2)), [.general, .topic(Bed.lessons)])
        let draft = try XCTUnwrap(ChatListContent.draftPreview(of: "Words begun"))
        XCTAssertEqual(rows.entries[0].preview, draft.text)
        XCTAssertEqual(rows.entries[0].previewStyle, .draft)
        XCTAssertEqual(rows.entries[0].previewAuthor, "", "a draft names nobody")
        XCTAssertEqual(rows.entries[1].preview, "Of Lessons")
        XCTAssertEqual(rows.entries[1].previewStyle, .message)
    }

    /// Decision 5: a topic's row shows the topic's own draft in place of its last message; General's row and another
    /// topic's take none of it.
    func testATopicsRowShowsItsOwnDraft() throws {
        let (bed, groups, objects) = try listBed("topic-draft")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "Of Lessons")))
        try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, Bed.topic(Bed.news, "Of News")))
        ForumTopicScreens.keepDraft("Lesson begun", of: .topic(Bed.lessons), in: bed.chat, objects: objects)

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)

        let lessons = try XCTUnwrap(rows.places.firstIndex(of: .topic(Bed.lessons)))
        let news = try XCTUnwrap(rows.places.firstIndex(of: .topic(Bed.news)))
        let draft = try XCTUnwrap(ChatListContent.draftPreview(of: "Lesson begun"))
        XCTAssertEqual(rows.entries[lessons].preview, draft.text)
        XCTAssertEqual(rows.entries[lessons].previewStyle, .draft)
        XCTAssertEqual(rows.entries[news].preview, "Of News")
        XCTAssertEqual(rows.entries[news].previewStyle, .message)
        XCTAssertEqual(rows.places.first, .general)
        XCTAssertEqual(rows.entries.first?.previewStyle, .message, "General's row took the draft of a topic")
    }

    /// Rule 10: an event taken is the service line of its op in the row of its topic, under no author.
    func testAnEventTakenIsItsServiceLineInTheRowOfItsTopic() throws {
        let (bed, groups, objects) = try listBed("event")
        try hold(in: bed.chat, groups)
        let event = try bed.text(Bed.memberA, Bed.t + 1_000, TopicEvents.closeLessons(at: 1_798_106_400))
        event.forumTopicTaken = true
        try bed.store(event)

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)

        let index = try XCTUnwrap(rows.places.firstIndex(of: .topic(Bed.lessons)), "the event stands in its topic")
        let line = try XCTUnwrap(ForumTopicScreens.eventLine(of: event, in: bed.chat, groups: groups))
        XCTAssertEqual(line, String(localized: "air_forum_topic_event_close_format", NameDisplay.isolate("Lessons")))
        XCTAssertEqual(rows.entries[index].preview, line)
        XCTAssertEqual(rows.entries[index].previewAuthor, "")
        XCTAssertTrue(ForumTopicScreens.isServiceLine(event))
    }

    /// Rule 46: the unread of each place is its rows past where it is read; the places add up to the group's row, as
    /// they are read one by one, then all at once from the feed, and as a message comes after; a message past its end
    /// counts in no place and not in the group.
    func testTheUnreadOfThePlacesAddUpToTheUnreadOfTheGroup() throws {
        let (bed, groups, objects) = try listBed("sum")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberA, Bed.t, "Of General"))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.lessons, "Of Lessons")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 2_000, Bed.topic(Bed.news, "Of News")))
        try bed.store(try bed.text(Bed.memberA, Bed.t + 3_000, Bed.topic(Bed.lessons, "Lessons again")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 4_000, Bed.topic(Bed.qa, "Of a topic not held")))
        let gone = try bed.text(Bed.memberB, Bed.t + 5_000, Bed.topic(Bed.news, "Past its end"))
        gone.autoDeleteExpires = 1
        try bed.store(gone)

        // The unread of General, Lessons, News and the topic not held, whatever the order of their rows.
        func counts(_ step: String, _ places: [Int], file: StaticString = #filePath, line: UInt = #line) {
            let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                     timeFormatter: timeFormatter, dateFormatter: dateFormatter)
            let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
            let wanted: [ForumTopicPlace] = [.general, .topic(Bed.lessons), .topic(Bed.news), .topic(Bed.qa)]
            XCTAssertEqual(rows.places.count, wanted.count, step, file: file, line: line)
            let shown = wanted.map { place in
                rows.places.firstIndex(of: place).map { rows.entries[$0].unreadCount } ?? -1
            }
            XCTAssertEqual(shown, places, step, file: file, line: line)
            XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group,
                           "\(step): the places do not add up to the group", file: file, line: line)
        }
        counts("nothing read", [1, 2, 1, 1])

        ForumTopicUnread.read(.topic(Bed.lessons), of: bed.chat, objects: objects)
        counts("Lessons read", [1, 0, 1, 1])
        XCTAssertLessThan(bed.chat.lastReadDateInterval, Double(Bed.t) / 1000,
                          "the floor passed General's row, still unread")

        ForumTopicUnread.read(.general, of: bed.chat, objects: objects)
        counts("General read", [0, 0, 1, 1])

        ForumTopicUnread.read(.feed, of: bed.chat, objects: objects)
        counts("all read from the feed", [0, 0, 0, 0])
        XCTAssertEqual(ForumTopicReadStore.marks(forChat: bed.chat.uniqueIdentifier), [:], "the marks stayed")

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        try bed.store(try bed.text(Bed.memberA, nowMs + 60_000, Bed.topic(Bed.news, "After the reading")))
        counts("a message after", [0, 0, 1, 0])
    }

    /// Rule 46 with a whole of a group (docs/LONG-TEXTS.md 7.4): a whole of three parts in Lessons counts once there,
    /// by its first part, as the group's row counts it once; its parts after the first count in no place, and the
    /// places still add up to the group, before Lessons is read and after.
    func testAWholeCountsOnceInItsPlaceAndThePlacesStillAddUpToTheGroup() throws {
        let (bed, groups, objects) = try listBed("whole")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberA, Bed.t, "Of General"))
        // Each part opens with the block of its topic; the parts are bound to the first, as the whole came.
        let parts = try ["Peace be ", "upon you ", "all"].enumerated().map {
            try bed.text(Bed.memberB, Bed.t + 1_000 + Int64($0.offset), Bed.topic(Bed.lessons, $0.element))
        }
        for (place, part) in parts.enumerated() {
            part.groupWholeFirst = parts[0].uniqueIdentifier
            part.groupWholeIndex = place + 1
            try bed.store(part)
        }

        // The unread of General, Lessons and News, and of the group's row.
        func counts(_ step: String, _ places: [Int], group wantedGroup: Int, file: StaticString = #filePath,
                    line: UInt = #line) {
            let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                     timeFormatter: timeFormatter, dateFormatter: dateFormatter)
            let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
            let wanted: [ForumTopicPlace] = [.general, .topic(Bed.lessons), .topic(Bed.news)]
            let shown = wanted.map { place in
                rows.places.firstIndex(of: place).map { rows.entries[$0].unreadCount } ?? -1
            }
            XCTAssertEqual(shown, places, step, file: file, line: line)
            XCTAssertEqual(group, wantedGroup, "\(step): the group", file: file, line: line)
            XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group,
                           "\(step): the places do not add up to the group", file: file, line: line)
        }
        counts("nothing read", [1, 1, 0], group: 2)

        ForumTopicUnread.read(.topic(Bed.lessons), of: bed.chat, objects: objects)
        counts("Lessons read", [1, 0, 0], group: 1)
    }

    // MARK: - Helpers

    /// A profile of the test's own whose group has topics, with the managers of the list on it.
    private func listBed(_ name: String) throws -> (ForumTopicBed, OCTSubmanagerGroupsMock, OCTSubmanagerObjectsMock) {
        let bed = try makeBed(name)
        try bed.knowTopics()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = ReadingObjects(realm: bed.realm)
        kept += [groups, objects]
        chatIds.append(bed.chat.uniqueIdentifier)
        ForumTopicReadStore.save([:], forChat: bed.chat.uniqueIdentifier)
        return (bed, groups, objects)
    }

    /// The topics the group holds: Lessons, 📚, open; News, with no icon, closed.
    private func hold(in chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) throws {
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 1_798_106_300, closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000, icon: nil,
                                            title: "News", stateAt: 1_798_106_500, closed: true)
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: chat)
    }
}

/// KHANDAQ (GRP-16 stage 3, rules 35, 43 and 46), measured: a group of 120 000 rows of General and 100 topics held, each
/// with two messages, in a profile of the test's own. Printed ("GRP16 ios topics 120k"): the rows of the list of topics
/// read (the first time and the median of five more), with nothing read and with General and every second topic read;
/// the unread of the group's row in the list of chats; the log of General and of a topic made and counted, as their
/// screens make it. Held: each at most 2 s, and the list holds General and the 100 topics. It runs only when asked
/// (TEST_RUNNER_KQ_TOPICS_COST=1): its times mean something only on a machine that runs nothing else meanwhile.
final class ForumTopicListCostTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var savedKeys: (() -> [String])?

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        super.tearDown()
    }

    func testWhatTheListOfAHundredTopicsCostsInAGroupOf120000Rows() throws {
        guard ProcessInfo.processInfo.environment["KQ_TOPICS_COST"] == "1" else {
            throw XCTSkip("measured only when asked")
        }
        let rows = 120_000
        let topics = 100
        let bed = try makeBed("topics-120k")
        let chatId: String = bed.chat.uniqueIdentifier
        defer {
            ForumTopicScreens.groupGone(chatId)
        }
        try bed.fill(rows)
        try bed.knowTopics()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        var held = [String: OCTForumTopicHeld]()
        let after = ForumTopicBed.afterFill(rows)
        var ids = [String]()
        for index in 0 ..< topics {
            let id = String(format: "%016llx", UInt64(index + 1) &* 0x9E37_79B9_7F4A_7C15)
            ids.append(id)
            held[id] = try TopicEvents.appTopic(openedAt: 1_798_000_000 + UInt64(index), opener: nil,
                                                namedAt: 1_798_000_000 + UInt64(index), icon: nil, title: "Topic \(index)",
                                                stateAt: 0, closed: false)
            for step in 0 ..< 2 {
                let ms = after + Int64(index * 2 + step) * 1_000
                try bed.store(try bed.text(step == 0 ? Bed.memberA : Bed.memberB, ms, Bed.topic(id, "Words \(index).\(step)")))
            }
        }
        groups.setForumTopicsHeld(held, in: bed.chat)
        let timeFormatter = DateFormatter(type: .time)
        let dateFormatter = DateFormatter(type: .relativeDate)
        ForumTopicReadStore.save([:], forChat: chatId)

        func list() -> (entries: [AirEntry], places: [ForumTopicPlace]) {
            return ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        }
        func ms(_ work: () -> Void) -> Double {
            let started = CACurrentMediaTime()
            work()
            return (CACurrentMediaTime() - started) * 1000
        }
        func median(_ work: () -> Void) -> Double {
            let runs = (0 ..< 5).map { _ in ms(work) }.sorted()
            return runs[2]
        }

        var shown: (entries: [AirEntry], places: [ForumTopicPlace]) = ([], [])
        let firstMs = ms { shown = list() }
        let unreadMs = median { _ = list() }
        XCTAssertEqual(shown.places.count, topics + 1, "General and the 100 topics")
        XCTAssertEqual(shown.places.first, .general)

        // General and every second topic read past their rows.
        let now = Date().timeIntervalSince1970
        var marks: [String: TimeInterval] = [ForumTopicReads.key(of: nil): now]
        for (index, id) in ids.enumerated() where index % 2 == 0 {
            marks[ForumTopicReads.key(of: id)] = now
        }
        ForumTopicReadStore.save(marks, forChat: chatId)
        let readMs = median { shown = list() }
        XCTAssertEqual(shown.entries.first?.unreadCount, 0, "General read")
        let groupMs = median {
            _ = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
        }
        var generalCount = 0
        var topicCount = 0
        let generalLogMs = ms {
            generalCount = ChatGroupController.makeMessagesResults(for: bed.chat, submanagerObjects: objects,
                                                                   showSystemMessages: false, hiddenKeys: [],
                                                                   place: .general).count
        }
        let topicLogMs = ms {
            topicCount = ChatGroupController.makeMessagesResults(for: bed.chat, submanagerObjects: objects,
                                                                 showSystemMessages: false, hiddenKeys: [],
                                                                 place: .topic(ids[topics / 2])).count
        }
        XCTAssertEqual(generalCount, rows)
        XCTAssertEqual(topicCount, 2)
        for (name, value) in [("the first read of the list", firstMs), ("the list", unreadMs), ("the list read", readMs),
                              ("the unread of the group", groupMs), ("the log of General", generalLogMs),
                              ("the log of a topic", topicLogMs)] {
            XCTAssertLessThan(value, 2_000, name)
        }
        print("GRP16 ios topics 120k: rows=\(rows) topics=\(topics) list_first_ms=\(Self.format(firstMs))"
              + " list_ms=\(Self.format(unreadMs)) list_read_ms=\(Self.format(readMs))"
              + " group_unread_ms=\(Self.format(groupMs)) general_log_ms=\(Self.format(generalLogMs))"
              + " topic_log_ms=\(Self.format(topicLogMs))")
    }

    private static func format(_ value: Double) -> String {
        return String(format: "%.1f", value)
    }
}

/// The objects of a profile whose chats take the read date they are given, as objcTox writes it.
private final class ReadingObjects: OCTSubmanagerObjectsMock {
    override func change(_ chat: OCTChat!, lastReadDateInterval: TimeInterval) {
        guard let chat = chat, !chat.isInvalidated else {
            return
        }
        realm.beginWriteTransaction()
        chat.lastReadDateInterval = lastReadDateInterval
        try? realm.commitWriteTransaction()
    }
}
