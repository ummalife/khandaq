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
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): General has no message, and says so.
        XCTAssertEqual(rows.entries.first?.previewStyle, .hint, "General's row took the draft of a topic")
        XCTAssertEqual(rows.entries.first?.preview, String(localized: "air_hint_no_messages"))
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

    // MARK: - A whole of a group (docs/LONG-TEXTS.md 7.4)

    /// j18 of the reference: a whole whose parts each open with the block of Lessons comes through a receiver of
    /// objcTox and is bound as the profile binds one. The row of Lessons shows it once, at its first part, in the words
    /// of the whole without the block and at the time of that part; General has no message to show and says so
    /// (docs/CHATLIST-LINE.md rule 7); the group's row in the list of chats shows the whole so too; and it counts once,
    /// the places adding up to the group.
    func testAWholeOfATopicIsTheNewestOfItsTopicAtItsFirstPartInTheWordsOfTheWhole() throws {
        let (bed, groups, objects) = try listBed("whole-j18")
        try hold(in: bed.chat, groups)
        let run = try referenceRun("j18")
        let parts = try receive(run.events, by: run.receiver, in: bed)
        XCTAssertEqual(parts.map { $0.groupWholeIndex }, [1, 2, 3], "the whole is not bound")

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        let lessons = try entry(.topic(Bed.lessons), of: rows)
        XCTAssertEqual(lessons.preview, "Peace be upon you all")
        XCTAssertEqual(lessons.activity, parts[0].dateInterval, "the row is not at the time of the first part")
        XCTAssertEqual(lessons.unreadCount, 1)
        let general = try entry(.general, of: rows)
        XCTAssertEqual(general.preview, String(localized: "air_hint_no_messages"))
        XCTAssertEqual(general.previewStyle, .hint)
        XCTAssertEqual(general.unreadCount, 0)
        let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
        XCTAssertEqual(group, 1)
        XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group, "the places do not add up to the group")
        XCTAssertEqual(ChatListContent.shownLastMessage(in: bed.chat)?.uniqueIdentifier, parts[0].uniqueIdentifier,
                       "the group's row does not show the whole at its first part")
        XCTAssertEqual(ChatListContent.preview(in: bed.chat, friend: nil, groups: groups).text, "Peace be upon you all")
    }

    /// j19 of the reference: a part in another topic ends the map, and the three texts are messages of their own, each
    /// in the place of its block: Lessons shows its newest and counts two, the topic no topic held names shows its one,
    /// and the group's row the newest of all. No whole is in it: it holds before the lists show a whole at its first
    /// part.
    func testAPartInAnotherTopicEndsTheMapAndEachTextIsAMessageOfItsPlace() throws {
        let (bed, groups, objects) = try listBed("whole-j19")
        try hold(in: bed.chat, groups)
        let run = try referenceRun("j19")
        let texts = try receive(run.events, by: run.receiver, in: bed)
        XCTAssertEqual(texts.map { $0.groupWholeIndex }, [0, 0, 0], "a whole is bound")

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        let lessons = try entry(.topic(Bed.lessons), of: rows)
        XCTAssertEqual(lessons.preview, "all")
        XCTAssertEqual(lessons.unreadCount, 2)
        let other = try entry(.topic("5d9a2b7c41e08f36"), of: rows)
        XCTAssertEqual(other.preview, "upon you")
        XCTAssertEqual(other.unreadCount, 1)
        XCTAssertEqual(try entry(.general, of: rows).unreadCount, 0)
        let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
        XCTAssertEqual(group, 3)
        XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group, "the places do not add up to the group")
        XCTAssertEqual(ChatListContent.shownLastMessage(in: bed.chat)?.uniqueIdentifier, texts[2].uniqueIdentifier)
        XCTAssertEqual(ChatListContent.preview(in: bed.chat, friend: nil, groups: groups).text, "all")
    }

    /// j01 of the reference, a whole of General, then a text of Lessons: the group's newest stands in Lessons, so
    /// General's row reads General's own rows, and shows the whole at its first part, in its words, at the time of that
    /// part; it counts once.
    func testAWholeOfGeneralIsTheNewestOfGeneralUnderANewerMessageOfATopic() throws {
        let (bed, groups, objects) = try listBed("whole-j01")
        try hold(in: bed.chat, groups)
        let run = try referenceRun("j01")
        let lesson = WholeEvent.text(Bed.topic(Bed.lessons, "A later lesson"), Bed.memberB, 10)
        let texts = try receive(run.events + [lesson], by: run.receiver, in: bed)
        XCTAssertEqual(texts.map { $0.groupWholeIndex }, [1, 2, 3, 0], "the whole is not bound")

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        let general = try entry(.general, of: rows)
        XCTAssertEqual(general.preview, "Peace be upon you all")
        XCTAssertEqual(general.activity, texts[0].dateInterval, "the row is not at the time of the first part")
        XCTAssertEqual(general.unreadCount, 1)
        XCTAssertEqual(try entry(.topic(Bed.lessons), of: rows).preview, "A later lesson")
        let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
        XCTAssertEqual(group, 2)
        XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group, "the places do not add up to the group")
        XCTAssertEqual(ChatListContent.shownLastMessage(in: bed.chat)?.uniqueIdentifier, texts[3].uniqueIdentifier)
    }

    /// The place of a whole is that of its first part: a whole whose first part answers a message of General stands in
    /// General with it (rule 33: a reply stands where the message it quotes stands), though each part opens with the
    /// block of Lessons, where its later parts are stored. General's row and the group's show the whole in its words;
    /// Lessons shows nothing of it, says it has no messages yet (docs/CHATLIST-LINE.md rule 7) and counts none of it.
    func testAWholeWhoseFirstPartAnswersAMessageOfGeneralStandsInGeneral() throws {
        let (bed, groups, objects) = try listBed("whole-reply")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberB, Bed.t, "Where do we meet?"))
        let words = [Bed.reply(Bed.memberB, Bed.t, "Where do we meet?", "Peace be "), "upon you ", "all"]
        let signed = try XCTUnwrap(OCTGroupWholeMap.signedBytes(of: words.map { Data($0.utf8) }))
        // Member A's key is not known here, so their map is taken unchecked, as j11 of the reference takes one.
        let map = try XCTUnwrap(OCTGroupWholeMap.packet(signedBytes: signed, signature: Data(count: 64)))
        let receiver = OCTGroupWholeReceiver(groupId: Bed.group, signingKey: { _ in nil })
        var events = [WholeEvent.map(map, Bed.memberA, 60)]
        for (index, part) in words.enumerated() {
            events.append(.text(Bed.topic(Bed.lessons, part), Bed.memberA, 61 + Int64(index)))
        }
        let parts = try receive(events, by: receiver, in: bed)
        XCTAssertNil(parts[0].forumTopic, "the first part does not stand with the message it answers")
        XCTAssertEqual(parts[1].forumTopic, Bed.lessons)
        XCTAssertEqual(parts.map { $0.groupWholeIndex }, [1, 2, 3], "the whole is not bound")

        let rows = ForumTopicListController.rows(of: bed.chat, groups: groups, objects: objects,
                                                 timeFormatter: timeFormatter, dateFormatter: dateFormatter)
        let general = try entry(.general, of: rows)
        XCTAssertEqual(general.preview, "Peace be upon you all")
        XCTAssertEqual(general.unreadCount, 2)
        let lessons = try entry(.topic(Bed.lessons), of: rows)
        XCTAssertEqual(lessons.preview, String(localized: "air_hint_no_messages"))
        XCTAssertEqual(lessons.previewStyle, .hint)
        XCTAssertEqual(lessons.timeText, "")
        XCTAssertEqual(lessons.unreadCount, 0)
        let group = ChatListContent.unreadCount(for: bed.chat, submanagerGroups: groups, submanagerObjects: objects)
        XCTAssertEqual(group, 2)
        XCTAssertEqual(rows.entries.reduce(0) { $0 + $1.unreadCount }, group, "the places do not add up to the group")
        XCTAssertEqual(ChatListContent.shownLastMessage(in: bed.chat)?.uniqueIdentifier, parts[0].uniqueIdentifier,
                       "the group's row does not show the whole at its first part")
        XCTAssertEqual(ChatListContent.preview(in: bed.chat, friend: nil, groups: groups).text, "Peace be upon you all")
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

    /// The row of `place` among `rows`.
    private func entry(_ place: ForumTopicPlace, of rows: (entries: [AirEntry], places: [ForumTopicPlace]),
                       file: StaticString = #filePath, line: UInt = #line) throws -> AirEntry {
        let index = try XCTUnwrap(rows.places.firstIndex(of: place), "no row of \(place)", file: file, line: line)
        return rows.entries[index]
    }

    /// A map (02 6E) or a text of a member, by their key, at a time of its run, in seconds.
    private enum WholeEvent {
        case map(Data, String, Int64)
        case text(String, String, Int64)
    }

    /// The events of the run `name` of the reference (wholeRuns), each member by their key, and a receiver of objcTox
    /// for the group of the reference that knows the signing keys of the members the run knows.
    private func referenceRun(_ name: String) throws -> (events: [WholeEvent], receiver: OCTGroupWholeReceiver) {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        let members = try LongTextVectors.object(group["members"])
        let run = try XCTUnwrap(try LongTextVectors.cases("wholeRuns").first { ($0["name"] as? String) == name }, name)
        func member(_ label: Any?) throws -> [String: Any] {
            return try LongTextVectors.object(members[try LongTextVectors.string(label)])
        }
        var keys: [String: Data] = [:]
        for label in try LongTextVectors.strings(run["known"]) {
            let known = try member(label)
            let key = try LongTextVectors.string(known["key"]).uppercased()
            keys[key] = try LongTextVectors.data(known["hsk"])
        }
        let known = keys
        let receiver = OCTGroupWholeReceiver(groupId: try LongTextVectors.string(group["groupId"]),
                                             signingKey: { known[$0.uppercased()] })
        var events: [WholeEvent] = []
        for event in try XCTUnwrap(run["events"] as? [[String: Any]], name) {
            let author = try LongTextVectors.string(try member(event["from"])["key"]).uppercased()
            let at = Int64(try LongTextVectors.int(event["at"]))
            switch try LongTextVectors.string(event["kind"]) {
                case "map":
                    events.append(.map(try LongTextVectors.data(event["packet"]), author, at))
                case "text":
                    events.append(.text(try LongTextVectors.string(event["words"]), author, at))
                default:
                    XCTFail("\(name): an event the lists do not read")
            }
        }
        return (events, receiver)
    }

    /// What the receive path of a group does with `events` in the bed: each text stored as a row of its member as it
    /// comes, in the place its block or the message it answers puts it, in one write with the group's newest, as a
    /// member's text is stored; then handed to `receiver`, as each map is; a whole the receiver tells of bound as the
    /// profile binds one (OCTRealmManager bindGroupWholeRows). The rows of the texts, in their order.
    private func receive(_ events: [WholeEvent], by receiver: OCTGroupWholeReceiver,
                         in bed: ForumTopicBed) throws -> [OCTMessageAbstract] {
        var rows: [OCTMessageAbstract] = []
        for event in events {
            var told: [OCTGroupWholeNotice] = []
            var author = ""
            switch event {
                case let .map(packet, member, at):
                    author = member
                    told = receiver.map(packet, from: member, at: at)
                case let .text(words, member, at):
                    author = member
                    let row = try bed.text(member, Bed.t + at * 1_000, words)
                    row.groupPrivatePeerPubkey = member.lowercased()
                    row.chatUniqueIdentifier = bed.chat.uniqueIdentifier
                    let realm = bed.realm
                    realm.beginWriteTransaction()
                    bed.places.place(row, in: bed.chat, realm: realm)
                    realm.add(row)
                    bed.chat.lastMessage = row
                    try realm.commitWriteTransaction()
                    rows.append(row)
                    told = receiver.text(Data(words.utf8), row: row.uniqueIdentifier, from: member, at: at)
            }
            for notice in GroupWholeNotices.read(told) {
                guard notice.rows.count > 1, let words = notice.words, let map = notice.map else {
                    continue
                }
                XCTAssertTrue(bed.realmManager.bindGroupWhole(rows: notice.rows, in: bed.chat, author: author,
                                                              words: words, map: map), "\(notice.rows) not bound")
            }
        }
        return rows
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
