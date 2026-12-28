// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 9 of 12.3 and 12.5): the events of the rows of a group as
/// OCTForumTopics takes them, over a platform of the test's own (its clock, the roles toxcore gives the members
/// online, the rows of the history that name their author, our key and our role) and the realm manager of a profile
/// of the test's own: a manager's event is taken as its row is stored and a member's is not, nor a text that is no
/// event, which asks for nothing; one of the history once its row names its author, who is online; ours with our key
/// and our role now; a topic past the 100 leaves its row not taken; and what the profile holds is offered, read and
/// forgotten through the realm manager, a chat deleted taking it and a history cleared leaving it.
/// ForumTopicHeldSessionTests runs the same through the groups submanager.
final class ForumTopicHeldTests: ForumTopicTestCase {
    static let nowMs: Int64 = 1_798_106_400_000
    static let ourKey = String(repeating: "66", count: 32)
    private var platform: TopicsPlatform?
    private var topics: OCTForumTopics?

    override func tearDown() {
        topics = nil
        platform = nil
        super.tearDown()
    }

    // MARK: - Events (rule 9)

    func testAnEventOfAManagerOnlineIsTakenAsItsRowIsStoredAndOneOfAMemberIsNot() throws {
        let (bed, platform) = try start("manager")
        platform.roles = [ForumTopicBed.amina: .moderator, ForumTopicBed.omar: .user]

        // A member's event: dropped by its author's role, and nothing is held.
        let member = try bed.store(try bed.text(ForumTopicBed.omar, ForumTopicBed.t, TopicEvents.newNews(at: 1_798_106_000)))
        XCTAssertFalse(try take(member, in: bed))
        XCTAssertFalse(member.forumTopicTaken, "a member's event was kept as one taken")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group))

        // A manager's: taken, its row kept as an event taken, its topic held as the vectors' record has it.
        let manager = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 1_000, TopicEvents.newLessons()))
        XCTAssertTrue(try take(manager, in: bed), "a moderator's event was not taken")
        XCTAssertTrue(manager.forumTopicTaken)
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), try TopicEvents.lessonsRecord())
        let lessons = try XCTUnwrap(TopicEvents.held(bed.realmManager, ForumTopicBed.group)[ForumTopicBed.lessons])
        XCTAssertEqual(lessons.titleText, "Lessons")
        XCTAssertEqual(lessons.iconText, "\u{1F4DA}")
        XCTAssertEqual(TopicEvents.hex(lessons.opener), ForumTopicBed.amina)
        XCTAssertEqual(lessons.openedAt, 1_798_106_300)
        XCTAssertFalse(lessons.closed)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))

        // Taken once: the same row again asks for nothing.
        platform.calls = []
        XCTAssertFalse(try take(manager, in: bed))
        XCTAssertEqual(platform.calls, [], "a row taken asked again")

        // A text that is no event costs a look at its start, nothing else: one of a topic, one that opens as an event
        // and does not read, and one of General.
        for words in [ForumTopicBed.topic(ForumTopicBed.lessons, "See you"),
                      "[KQ|tc|\(ForumTopicBed.lessons)|pin|1798106300||]\nPinned", "Salam"] {
            let row = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 2_000, words))
            XCTAssertFalse(try take(row, in: bed), words)
            XCTAssertFalse(row.forumTopicTaken, words)
        }
        XCTAssertEqual(platform.calls, [], "a text that is no event asked for something")

        // A private message of a manager is no message of the group.
        let secret = try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 3_000, TopicEvents.newNews(at: 1_798_106_000))
        secret.groupPrivateMessage = true
        try bed.store(secret)
        XCTAssertFalse(try take(secret, in: bed))
        XCTAssertFalse(secret.forumTopicTaken)

        // Her close: the state alone changes.
        let close = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 4_000,
                                               TopicEvents.closeLessons(at: 1_798_106_350)))
        XCTAssertTrue(try take(close, in: bed))
        let held = TopicEvents.held(bed.realmManager, ForumTopicBed.group)
        XCTAssertEqual(held.count, 1, "a private message or a member's event was held")
        let closed = try XCTUnwrap(held[ForumTopicBed.lessons])
        XCTAssertTrue(closed.closed)
        XCTAssertEqual(closed.stateAt, 1_798_106_350)
        XCTAssertEqual(closed.titleText, "Lessons")
        XCTAssertEqual(closed.openedAt, 1_798_106_300)
    }

    /// Rules 8, 9 and 42: an event of a manager hidden here, in a group without topics, stands in General and labels
    /// nothing as its row is stored; it is taken by the role of its author all the same, its topic is held, and a topic
    /// held gives the group topics: the write that takes it labels the group, as a topic of a packet does. Its row stays
    /// where it stood, and from then on a row of theirs stands where it would.
    func testAnEventOfAManagerHiddenHereIsTakenAndItsTopicGivesTheGroupTopics() throws {
        // The moderator of the bed, the opener of the topic of the vectors' record.
        let manager = String(repeating: "22", count: 32)
        places.hiddenAuthorKeys = [manager]
        let (bed, platform) = try start("hidden manager")
        platform.roles = [manager: .moderator]
        let event = try bed.store(try bed.text(manager, ForumTopicBed.t, TopicEvents.newLessons()))
        XCTAssertNil(event.forumTopic, "in General")
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier), "its row labels nothing")
        XCTAssertNil(bed.realmManager.ngcValue(forKey: "kqftg_" + ForumTopicBed.group))

        XCTAssertTrue(try take(event, in: bed), "taken by the role of its author")
        XCTAssertTrue(event.forumTopicTaken)
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), try TopicEvents.lessonsRecord())
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier), "a topic held gives the group topics")
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: "kqftg_" + ForumTopicBed.group), bed.chat.uniqueIdentifier)
        XCTAssertNil(event.forumTopic, "its row stays where it stood")
        let welcome = try bed.store(try bed.text(manager, ForumTopicBed.t + 1_000,
                                                 ForumTopicBed.topic(ForumTopicBed.lessons, "Welcome")))
        XCTAssertEqual(welcome.forumTopic, ForumTopicBed.lessons)
    }

    /// A row of the history is taken only once it names its author (DESIGN-ngc-signed-history-sync.md section 13), with
    /// the role toxcore gives that author at that moment, which needs them online.
    func testAnEventOfTheHistoryIsTakenOnceItsRowNamesItsAuthorWhileTheyAreOnline() throws {
        let (bed, platform) = try start("history")
        let row = try bed.text(ForumTopicBed.amina, ForumTopicBed.t, TopicEvents.newLessons())
        row.groupHistorySync = true
        try bed.store(row)

        // Its row names nobody yet.
        platform.roles = [ForumTopicBed.amina: .moderator]
        XCTAssertFalse(try take(row, in: bed), "the event of a row that names nobody was taken")
        XCTAssertFalse(row.forumTopicTaken)

        // It names her, and she is not online: toxcore gives her no role.
        platform.named = [row.uniqueIdentifier]
        platform.roles = [:]
        XCTAssertFalse(try take(row, in: bed), "the event of an author not online was taken")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group))

        // Online, a moderator.
        platform.roles = [ForumTopicBed.amina: .moderator]
        XCTAssertTrue(try take(row, in: bed))
        XCTAssertTrue(row.forumTopicTaken)
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), try TopicEvents.lessonsRecord())
    }

    /// Ours goes by our key in the group and our role there now, never by the key a row keeps.
    func testAnEventOfOursIsTakenWithOurKeyAndOurRoleNow() throws {
        let (bed, platform) = try start("ours")
        platform.roles = [ForumTopicBed.amina: .moderator]
        platform.selfRole = .user
        let row = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t, TopicEvents.newLessons()))
        XCTAssertFalse(try take(row, in: bed, own: true), "ours was taken with the role of the key the row keeps")
        XCTAssertFalse(row.forumTopicTaken)

        platform.selfRole = .founder
        XCTAssertTrue(try take(row, in: bed, own: true))
        XCTAssertTrue(row.forumTopicTaken)
        let lessons = try XCTUnwrap(TopicEvents.held(bed.realmManager, ForumTopicBed.group)[ForumTopicBed.lessons])
        XCTAssertEqual(TopicEvents.hex(lessons.opener), Self.ourKey)

        // With no key of ours in the group, nothing is taken.
        platform.selfKey = nil
        let other = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 1_000,
                                               TopicEvents.newNews(at: 1_798_106_000)))
        XCTAssertFalse(try take(other, in: bed, own: true))
        XCTAssertFalse(other.forumTopicTaken)
        XCTAssertNil(TopicEvents.held(bed.realmManager, ForumTopicBed.group)[ForumTopicBed.news])
    }

    // MARK: - What the profile holds (rules 18, 19 and 21)

    /// Rule 19 over the topics held: with 100, one opened after every one of them would be the one to go, so its event
    /// is not taken and its row stays one not taken; one opened before them takes the place of the newest.
    func testAnEventPastTheLimitLeavesItsRowNotTakenAndAnEarlierOneTakesThePlaceOfTheNewest() throws {
        let (bed, platform) = try start("limit")
        platform.roles = [ForumTopicBed.amina: .moderator]
        // 100 topics held, opened from 1798103401 to 1798103500, as the fill of the vectors' "limits" makes them.
        let fill = (1...100).map { index -> String in
            let at = UInt64(1_798_103_400 + index)
            return TopicEvents.record(id: ForumTopicListVectorTests.fillId(index), openedAt: at,
                                      opener: String(repeating: "11", count: 32), namedAt: at, icon: "", title: "T\(index)",
                                      stateAt: at, closed: false)
        }
        let full = fill.joined()
        XCTAssertTrue(bed.realmManager.setNgcValue(full, forKey: TopicEvents.heldKey(ForumTopicBed.group)))
        XCTAssertEqual(TopicEvents.held(bed.realmManager, ForumTopicBed.group).count, 100)

        let later = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t, TopicEvents.newLessons()))
        XCTAssertFalse(try take(later, in: bed), "a topic past the limit was taken")
        XCTAssertFalse(later.forumTopicTaken, "the row of a topic past the limit was kept as an event taken")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), full)

        let earlier = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t + 1_000,
                                                 TopicEvents.newNews(at: 1_798_103_000)))
        XCTAssertTrue(try take(earlier, in: bed), "a topic opened before every one held was not taken")
        XCTAssertTrue(earlier.forumTopicTaken)
        let held = TopicEvents.held(bed.realmManager, ForumTopicBed.group)
        XCTAssertEqual(held.count, 100)
        XCTAssertNotNil(held[ForumTopicBed.news])
        XCTAssertNil(held[ForumTopicListVectorTests.fillId(100)], "the newest did not go")
        // The records in the order of their ids: the 99 of the fill, then News.
        let news = TopicEvents.record(id: ForumTopicBed.news, openedAt: 1_798_103_000, opener: ForumTopicBed.amina,
                                      namedAt: 1_798_103_000, icon: "", title: "News", stateAt: 1_798_103_000, closed: false)
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), fill.dropLast().joined() + news)
    }

    /// The realm manager offers a topic to what the profile holds for a group and the row of its event in one write,
    /// reads what it holds, and forgets it; an id that is none writes and reads nothing.
    func testTheTopicsHeldAreOfferedReadAndForgottenThroughTheRealmManager() throws {
        let (bed, _) = try start("book")
        let realmManager = bed.realmManager
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: ForumTopicBed.amina, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 1_798_106_300, closed: false)
        func offer(_ topic: OCTForumTopicHeld, _ id: String = ForumTopicBed.lessons, group: String = ForumTopicBed.group,
                   row: OCTMessageAbstract? = nil) -> String? {
            return realmManager.offerForumTopic(topic, topicId: id, groupId: group, markingRow: row)?.outcome
        }

        // Taken: the profile holds its record, the vectors' own, under the group's chat id in upper case.
        XCTAssertEqual(offer(lessons, group: ForumTopicBed.group.lowercased()), kOCTForumTopicOutcomeTaken)
        XCTAssertEqual(TopicEvents.heldValue(realmManager, ForumTopicBed.group), try TopicEvents.lessonsRecord())
        XCTAssertEqual(offer(lessons), kOCTForumTopicOutcomeUnchanged)

        // A close: the state alone.
        let close = try TopicEvents.appTopic(openedAt: 0, opener: nil, namedAt: 0, icon: nil, title: nil,
                                             stateAt: 1_798_106_350, closed: true)
        XCTAssertEqual(offer(close), kOCTForumTopicOutcomeTaken)
        let closed = try XCTUnwrap(TopicEvents.held(realmManager, ForumTopicBed.group.lowercased())[ForumTopicBed.lessons])
        XCTAssertTrue(closed.closed)
        XCTAssertEqual(closed.stateAt, 1_798_106_350)
        XCTAssertEqual(closed.titleText, "Lessons")
        XCTAssertEqual(closed.openedAt, 1_798_106_300)

        // Another group holds its own.
        XCTAssertEqual(offer(lessons, group: ForumTopicBed.otherGroup), kOCTForumTopicOutcomeTaken)

        // An id of a group or of a topic that is none: nothing written, nothing read.
        for group in ["", "0102", String(repeating: "G", count: 64)] {
            XCTAssertEqual(offer(lessons, group: group), kOCTForumTopicOutcomeUnchanged, group)
            XCTAssertTrue(realmManager.forumTopicsHeld(ofGroupId: group).isEmpty, group)
        }
        XCTAssertTrue(realmManager.forumTopicsHeld(ofGroupId: nil).isEmpty)
        for id in ["0000000000000000", "91AFA260D5159ACD", "91afa260d5159ac"] {
            XCTAssertEqual(offer(lessons, id), kOCTForumTopicOutcomeUnchanged, id)
        }
        XCTAssertEqual(TopicEvents.held(realmManager, ForumTopicBed.group).count, 1)

        // The row of an event, kept as an event taken in the write that takes its topic.
        let row = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t, TopicEvents.newNews(at: 1_798_106_000)))
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: ForumTopicBed.amina, namedAt: 1_798_106_000,
                                            icon: "", title: "News", stateAt: 1_798_106_000, closed: false)
        XCTAssertEqual(offer(news, ForumTopicBed.news, row: row), kOCTForumTopicOutcomeTaken)
        XCTAssertTrue(row.forumTopicTaken)
        XCTAssertEqual(TopicEvents.held(realmManager, ForumTopicBed.group).count, 2)

        // Forgotten, the group's alone.
        realmManager.forgetForumTopics(ofGroupId: ForumTopicBed.group.lowercased())
        XCTAssertNil(TopicEvents.heldValue(realmManager, ForumTopicBed.group))
        XCTAssertTrue(TopicEvents.held(realmManager, ForumTopicBed.group).isEmpty)
        XCTAssertEqual(TopicEvents.held(realmManager, ForumTopicBed.otherGroup).count, 1)
        realmManager.forgetForumTopics(ofGroupId: nil)
        realmManager.forgetForumTopics(ofGroupId: ForumTopicBed.group)
        XCTAssertEqual(TopicEvents.held(realmManager, ForumTopicBed.otherGroup).count, 1)
    }

    /// Rule 21: the chat of a group deleted takes what is held for it, whoever deletes it (OCTRealmManager
    /// removeAllMessagesInChat:removeChat:); a history cleared there leaves it, and another group keeps its own.
    func testDeletingTheChatOfAGroupForgetsItsTopicsAndClearingItsHistoryKeepsThem() throws {
        let (bed, _) = try start("deleted")
        let record = try TopicEvents.lessonsRecord()
        XCTAssertTrue(bed.realmManager.setNgcValue(record, forKey: TopicEvents.heldKey(ForumTopicBed.group)))
        XCTAssertTrue(bed.realmManager.setNgcValue(record, forKey: TopicEvents.heldKey(ForumTopicBed.otherGroup)))

        bed.realmManager.removeAllMessages(in: bed.chat, removeChat: false)
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), record, "clearing the history took the topics")

        bed.realmManager.removeAllMessages(in: bed.chat, removeChat: true)
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), "the topics of a group deleted stayed")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.otherGroup), record)
    }

    // MARK: - Helpers

    /// A profile of the test's own with the group, and OCTForumTopics of the app's copy over a platform of the test's.
    private func start(_ name: String) throws -> (ForumTopicBed, TopicsPlatform) {
        let bed = try makeBed(name)
        let platform = TopicsPlatform(realmManager: bed.realmManager)
        // The platform is weak: the test keeps it.
        self.platform = platform
        topics = try GroupTestBed.appClass("OCTForumTopics", as: OCTForumTopics.Type.self).init(platform: platform)
        return (bed, platform)
    }

    private func take(_ row: OCTMessageAbstract, in bed: ForumTopicBed, own: Bool = false) throws -> Bool {
        return try XCTUnwrap(topics).takeEvent(of: row, in: bed.chat, own: own)
    }
}

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 9, 11 and 21): the events of the rows of a group through the groups
 submanager of objcTox (GroupTestBed), with toxcore listing Amina, a moderator, and Omar, a member: a manager's event is
 taken as toxcore hands it over and a member's is not; ours as toxcore takes it, with our key and our role then, one
 cut in parts by the row of its first part; one of the history once the author's live copy or the author's signed copy
 names its row; an edit of an event changes nothing; and the topics of a group are forgotten as it is left, either
 way, or deleted, a history cleared keeping them.
 */
final class ForumTopicHeldSessionTests: ForumTopicTestCase {
    private static let aminaPeer: UInt32 = 9
    private static let omarPeer: UInt32 = 11
    /// The member that serves the history, whom toxcore does not list: any peer but us and the author.
    private static let relayPeer: UInt32 = 7
    private var groupBeds: [GroupTestBed] = []
    /// What the beds' submanagers ask for their Tox once a test lists members: their data sources are weak.
    private var sources: [NSObject] = []

    override func tearDown() {
        sources = []
        groupBeds.forEach { $0.remove() }
        groupBeds = []
        super.tearDown()
    }

    func testALiveEventOfAManagerIsTakenAsItsRowIsStoredAndOneOfAMemberIsNot() throws {
        let bed = try makeGroupBed()
        let tox = try listMembers(in: bed)
        let omars = TopicEvents.newNews(at: 1_798_106_000)
        live(omars, id: 0x0A01, from: Self.omarPeer, through: tox, to: bed)
        let member = try row(omars, in: bed)
        XCTAssertFalse(member.forumTopicTaken, "a member's event was taken")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, try group(bed)))

        let aminas = TopicEvents.newLessons()
        live(aminas, id: 0x0A02, from: Self.aminaPeer, through: tox, to: bed)
        let manager = try row(aminas, in: bed)
        XCTAssertTrue(manager.forumTopicTaken, "a moderator's event was not taken as it came")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, try group(bed)), try TopicEvents.lessonsRecord())
    }

    /// Ours is read as toxcore takes it, with our key in the group and our role at that moment (12.15): one that waits
    /// for the group, nobody there to get it, is no event taken while it waits; one that went once we were no manager
    /// is never taken; one that went while we were the founder is taken then.
    func testAnEventOfOursThatWaitsForTheGroupIsTakenAsItGoesWithOurRoleThen() throws {
        let bed = try makeGroupBed()
        let tox = try queueMembers(in: bed)
        let groupId = try group(bed)
        let at = UInt64(Date().timeIntervalSince1970)
        let lessons = TopicEvents.newLessons(at: at)
        let news = TopicEvents.newNews(at: at)

        let waited = try send(lessons, in: bed)
        XCTAssertTrue(waited.groupPendingSend, "our event does not wait for the group")
        XCTAssertFalse(waited.forumTopicTaken, "our event was taken as it began to wait")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, groupId))

        // It goes once we are a member: toxcore took it, and it is no event taken.
        tox.selfRole = .user
        tox.memberThere = true
        XCTAssertTrue(bed.impl.flushPendingGroupMessages(for: bed.chat))
        XCTAssertEqual(tox.wire, ["text \(lessons)"])
        let went = try row(lessons, in: bed)
        XCTAssertFalse(went.groupPendingSend, "our event did not go")
        XCTAssertFalse(went.forumTopicTaken, "our event was taken by the role it was written with")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, groupId))

        // The founder again: the next waits, and is taken as it goes.
        tox.memberThere = false
        tox.selfRole = .founder
        let next = try send(news, in: bed)
        XCTAssertTrue(next.groupPendingSend)
        XCTAssertFalse(next.forumTopicTaken, "our event was taken as it began to wait")
        tox.memberThere = true
        XCTAssertTrue(bed.impl.flushPendingGroupMessages(for: bed.chat))
        XCTAssertEqual(tox.wire, ["text \(lessons)", "text \(news)"])
        XCTAssertTrue(try row(news, in: bed).forumTopicTaken, "our event was not taken as it went")
        let held = TopicEvents.held(bed.realmManager, groupId)
        XCTAssertNil(held[ForumTopicBed.lessons])
        let topic = try XCTUnwrap(held[ForumTopicBed.news])
        XCTAssertEqual(TopicEvents.hex(topic.opener), try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased())
        XCTAssertEqual(topic.openedAt, at)
        XCTAssertEqual(topic.titleText, "News")
    }

    /// Ours that the app hands over as a text, in its messages (sendText, docs/LONG-TEXTS.md 7.1), is taken as toxcore
    /// takes it, with our key in the group and our role at that moment (12.15): one that went while we were a member is
    /// never taken; one that went while we were the founder is taken then. One cut in parts is carried by the row of
    /// its first part, which opens with it, and is taken as that row is written; the part after it is no event.
    func testAnEventOfOursHandedOverAsATextIsTakenAsItGoesWithOurKeyAndOurRoleThen() throws {
        let bed = try makeGroupBed()
        let tox = try queueMembers(in: bed)
        tox.memberThere = true
        let groupId = try group(bed)
        let ourKey = try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased()
        let at = UInt64(Date().timeIntervalSince1970)
        let lessons = TopicEvents.newLessons(at: at)
        let news = TopicEvents.newNews(at: at)

        // A member: toxcore took it, and it is no event taken.
        tox.selfRole = .user
        sendText([[lessons]], in: bed)
        XCTAssertEqual(tox.wire, ["text \(lessons)"])
        XCTAssertFalse(try row(lessons, in: bed).forumTopicTaken, "our event was taken by a member's role")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, groupId))

        // The founder: taken as it went, by our key.
        tox.selfRole = .founder
        sendText([[news]], in: bed)
        XCTAssertTrue(try row(news, in: bed).forumTopicTaken, "our event was not taken as it went")
        let topic = try XCTUnwrap(TopicEvents.held(bed.realmManager, groupId)[ForumTopicBed.news])
        XCTAssertEqual(TopicEvents.hex(topic.opener), ourKey)
        XCTAssertEqual(topic.openedAt, at)
        XCTAssertEqual(topic.titleText, "News")
        XCTAssertNil(TopicEvents.held(bed.realmManager, groupId)[ForumTopicBed.lessons])

        // Cut in two parts: the row of its first part carries it.
        let first = lessons + "\n" + String(repeating: "a", count: 700)
        let second = String(repeating: "b", count: 700)
        sendText([[first, second]], in: bed)
        XCTAssertEqual(tox.wire, ["text \(lessons)", "text \(news)", "text \(first)", "text \(second)"])
        XCTAssertTrue(try row(first, in: bed).forumTopicTaken, "our event was not taken by its first part as it went")
        XCTAssertFalse(try row(second, in: bed).forumTopicTaken, "the part after an event was taken")
        let cut = try XCTUnwrap(TopicEvents.held(bed.realmManager, groupId)[ForumTopicBed.lessons])
        XCTAssertEqual(TopicEvents.hex(cut.opener), ourKey)
        XCTAssertEqual(cut.titleText, "Lessons")
    }

    /// Ours cut in parts that waited whole for the group is no event taken while it waits; it goes from the queue as its
    /// parts (docs/LONG-TEXTS.md 7.1), the row it waited in becoming its first part, and its event, which opens that
    /// part, is taken as the row is written with the id toxcore gave it, by our role then; the part after it is no event.
    func testAnEventOfOursThatWaitedWholeIsTakenByItsFirstPartAsItGoes() throws {
        let bed = try makeGroupBed()
        let tox = try queueMembers(in: bed)
        let groupId = try group(bed)
        let news = TopicEvents.newNews(at: UInt64(Date().timeIntervalSince1970))
        let first = news + "\n" + String(repeating: "a", count: 700)
        let second = String(repeating: "b", count: 700)

        sendText([[first, second]], in: bed)
        let waited = try row(first + second, in: bed)
        XCTAssertTrue(waited.groupPendingSend, "our text does not wait for the group")
        XCTAssertFalse(waited.forumTopicTaken, "our event was taken as it began to wait")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, groupId))

        let groups = bed.groups
        groups.partsOfGroupText = { _ in [first, second] }
        tox.memberThere = true
        XCTAssertTrue(bed.impl.flushPendingGroupMessages(for: bed.chat))
        XCTAssertEqual(tox.wire, ["text \(first)", "text \(second)"])
        XCTAssertTrue(try row(first, in: bed).forumTopicTaken, "our event was not taken by its first part as it went")
        XCTAssertFalse(try row(second, in: bed).forumTopicTaken, "the part after an event was taken")
        let topic = try XCTUnwrap(TopicEvents.held(bed.realmManager, groupId)[ForumTopicBed.news])
        XCTAssertEqual(TopicEvents.hex(topic.opener), try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased())
    }

    /// A manager's event another member relays names nobody, and is not taken; the author's live copy names the row,
    /// and its event is taken then.
    func testAnEventOfTheHistoryIsTakenOnceTheAuthorsLiveCopyNamesItsRow() throws {
        let bed = try makeGroupBed(privacy: .public)
        try learnSigningKey(String(repeating: "5161", count: 16), ofAminaIn: bed)
        let tox = try listMembers(in: bed)
        let words = TopicEvents.newLessons()
        serve(historyPacket(id: 0x0B01, author: ForumTopicBed.amina, at: UInt32(Date().timeIntervalSince1970 - 600),
                            name: "Amina", text: words), to: bed)
        let relayed = try row(words, in: bed)
        XCTAssertTrue(relayed.groupHistorySync)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))
        XCTAssertFalse(relayed.forumTopicTaken, "the event of a row that names nobody was taken")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, try group(bed)))

        live(words, id: 0x0B01, from: Self.aminaPeer, through: tox, to: bed)
        let proved = try row(words, in: bed)
        XCTAssertEqual(proved.uniqueIdentifier, relayed.uniqueIdentifier, "the live copy made a second row")
        XCTAssertTrue(bed.groups.isGroupMessageAttributable(proved, in: bed.chat))
        XCTAssertTrue(proved.forumTopicTaken, "the event of a row its author's live copy named was not taken")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, try group(bed)), try TopicEvents.lessonsRecord())
    }

    /// The same as the author's signed copy names the row (its verdict, OCTNgcSignedHistory), whoever serves it.
    func testAnEventOfTheHistoryIsTakenOnceTheAuthorsSignedCopyNamesItsRow() throws {
        let bed = try makeGroupBed(privacy: .public)
        try listMembers(in: bed)
        let author = try signingAmina(in: bed)
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        let words = TopicEvents.newLessons()
        serve(historyPacket(id: 0x0C01, author: ForumTopicBed.amina, at: sent, name: "Amina", text: words), to: bed)
        let relayed = try row(words, in: bed)
        XCTAssertFalse(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat))
        XCTAssertFalse(relayed.forumTopicTaken)

        let redrawn = expectation(forNotification: Notification.Name("kOCTNgcSignedHistoryVerdictStoredNotification"),
                                  object: nil)
        let signed = try XCTUnwrap(author.signedText(groupNumber: bed.group, authorPubHex: ForumTopicBed.amina,
                                                     messageId: 0x0C01, timestamp: UInt64(sent), peerName: "Amina",
                                                     text: words), "her device signed nothing")
        // Another member serves it: no copy of hers names the row.
        serve(signed, to: bed)
        wait(for: [redrawn], timeout: 5)

        XCTAssertTrue(bed.groups.isGroupMessageAttributable(relayed, in: bed.chat), "her signed copy did not name the row")
        XCTAssertTrue(relayed.forumTopicTaken, "the event of a row its author's signed copy named was not taken")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, try group(bed)), try TopicEvents.lessonsRecord())
    }

    /// Rule 11: an edit (0x41) of an event is dropped, taken or not; one of another text of hers still changes it.
    func testAnEditOfAnEventChangesNothingAndOneOfAnotherTextStillDoes() throws {
        let bed = try makeGroupBed()
        let tox = try listMembers(in: bed)
        let words = TopicEvents.newLessons()
        live(words, id: 0x0D01, from: Self.aminaPeer, through: tox, to: bed)
        live("Salam", id: 0x0D02, from: Self.aminaPeer, through: tox, to: bed)
        let event = try row(words, in: bed)
        let other = try row("Salam", in: bed)
        let at = UInt32(Date().timeIntervalSince1970)

        edit(0x0D02, at: at, to: "Salam aleikum", from: Self.aminaPeer, in: bed)
        XCTAssertEqual(text(of: other), "Salam aleikum", "an edit of a text took no effect here")

        let renamed = "[KQ|tc|\(ForumTopicBed.lessons)|new|1798106300|\u{1F4DA}|Q2xhc3Nlcw]\nNew topic: «Classes»"
        edit(0x0D01, at: at, to: renamed, from: Self.aminaPeer, in: bed)
        XCTAssertEqual(text(of: event), words, "an edit changed an event")
        XCTAssertFalse(event.edited)
        XCTAssertEqual(TopicEvents.held(bed.realmManager, try group(bed))[ForumTopicBed.lessons]?.titleText, "Lessons")
    }

    /// Rule 11 by the words of the row the edit names, whether its event was taken or not and whatever the edit says: a
    /// member's event, never taken, edited into words that are no event, stays as it came.
    func testAnEditOfAnEventNotTakenIntoOtherWordsChangesNothingEither() throws {
        let bed = try makeGroupBed()
        let tox = try listMembers(in: bed)
        let words = TopicEvents.newNews(at: 1_798_106_000)
        live(words, id: 0x0E01, from: Self.omarPeer, through: tox, to: bed)
        let event = try row(words, in: bed)
        XCTAssertFalse(event.forumTopicTaken, "a member's event was taken")

        edit(0x0E01, at: UInt32(Date().timeIntervalSince1970), to: "Salam", from: Self.omarPeer, in: bed)
        XCTAssertEqual(text(of: event), words, "an edit changed an event not taken")
        XCTAssertFalse(event.edited)
    }

    /// Rule 21: leaving the group forgets what is held for it, whether its history is kept or not; another group keeps
    /// its own.
    func testLeavingTheGroupForgetsItsTopicsWhetherItsHistoryIsKeptOrNot() throws {
        for keepsHistory in [true, false] {
            let bed = try makeGroupBed()
            let key = TopicEvents.heldKey(try group(bed))
            let record = try hold(in: bed)
            if keepsHistory {
                try bed.groups.leaveGroupKeepingHistory(in: bed.chat)
            }
            else {
                try bed.groups.leaveGroup(withNumber: bed.group, partMessage: nil)
            }
            XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "left keeping its history: \(keepsHistory)")
            XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.otherGroup), record)
        }
    }

    /// Rule 21: clearing the history leaves the topics held; deleting the group, as the list of chats deletes one left
    /// before, forgets them.
    func testDeletingTheGroupForgetsItsTopicsAndClearingItsHistoryKeepsThem() throws {
        let bed = try makeGroupBed()
        let key = TopicEvents.heldKey(try group(bed))
        let record = try hold(in: bed)

        bed.groups.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: key), record, "clearing the history took the topics")

        bed.groups.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertNil(bed.realmManager.ngcValue(forKey: key), "the topics of a group deleted stayed")
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.otherGroup), record)
    }

    // MARK: - Helpers

    private func makeGroupBed(privacy: OCTToxGroupPrivacyState = .private) throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", privacy: privacy)
        groupBeds.append(bed)
        return bed
    }

    /// The chat id of the bed's group, as its chat keeps it.
    private func group(_ bed: GroupTestBed) throws -> String {
        return try XCTUnwrap(bed.chat.groupChatIdHex)
    }

    /// toxcore lists Amina, a moderator, and Omar, a member, both online: the bed's Tox behind a stand-in that lists them
    /// (MembersTox) and finds each by their key, which the bed's submanager asks from now on.
    @discardableResult
    private func listMembers(in bed: GroupTestBed) throws -> TopicsTox {
        let tox = TopicsTox(members: try members(of: bed))
        use(TopicsSource(tox: tox, realmManager: bed.realmManager, online: false), in: bed)
        return tox
    }

    /// The same members, with our own node online and the group connected: a text of ours goes once a member is there
    /// to get it (QueueTox), and our role is the one the stand-in gives.
    private func queueMembers(in bed: GroupTestBed) throws -> QueueTox {
        let tox = QueueTox(members: try members(of: bed))
        use(TopicsSource(tox: tox, realmManager: bed.realmManager, online: true), in: bed)
        return tox
    }

    private func members(of bed: GroupTestBed) throws -> MembersTox {
        return MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group), peers: [
            MembersTox.Peer(peerId: Self.aminaPeer, key: ForumTopicBed.amina, name: "Amina", role: .moderator, online: true),
            MembersTox.Peer(peerId: Self.omarPeer, key: ForumTopicBed.omar, name: "Omar", role: .user, online: true),
        ])
    }

    /// The bed's submanager asks `source` from now on. The data source is weak: the test keeps it.
    private func use(_ source: TopicsSource, in bed: GroupTestBed) {
        bed.impl.setValue(source, forKey: "dataSource")
        sources.append(source)
    }

    /// A text of ours to the bed's group, as the app sends it: the row the submanager keeps of it.
    private func send(_ text: String, in bed: GroupTestBed, file: StaticString = #filePath,
                      line: UInt = #line) throws -> OCTMessageAbstract {
        var kept: OCTMessageAbstract?
        var failure: Error?
        bed.groups.sendMessage(to: bed.chat, text: text, type: .normal, successBlock: { kept = $0 },
                               failureBlock: { failure = $0 })
        XCTAssertNil(failure, file: file, line: line)
        return try XCTUnwrap(kept, "our text was not kept", file: file, line: line)
    }

    /// A text of ours to the bed's group as the app hands one over (GroupWholeSend): `messages` its messages, each in its
    /// parts, written now. objcTox answers before it returns; its rows are read from the profile.
    private func sendText(_ messages: [[String]], in bed: GroupTestBed, file: StaticString = #filePath,
                          line: UInt = #line) {
        var taken = false
        var refusedAt: UInt?
        bed.groups.sendText(to: bed.chat, messages: messages, writtenMs: Int64(Date().timeIntervalSince1970 * 1000),
                            successBlock: { _ in taken = true }, failureBlock: { part, _ in refusedAt = part })
        XCTAssertNil(refusedAt, "our text was refused", file: file, line: line)
        XCTAssertTrue(taken, "our text was not taken", file: file, line: line)
    }

    /// The profile holds Lessons, the vectors' record, for the bed's group and for another group.
    private func hold(in bed: GroupTestBed) throws -> String {
        let record = try TopicEvents.lessonsRecord()
        XCTAssertTrue(bed.realmManager.setNgcValue(record, forKey: TopicEvents.heldKey(try group(bed))))
        XCTAssertTrue(bed.realmManager.setNgcValue(record, forKey: TopicEvents.heldKey(ForumTopicBed.otherGroup)))
        return record
    }

    /// A live text of `peer` in the bed's group, as toxcore hands one to the submanager.
    private func live(_ text: String, id: UInt32, from peer: UInt32, through tox: TopicsTox, to bed: GroupTestBed) {
        bed.impl.tox(tox, groupMessage: text, type: .normal, groupNumber: bed.group, peerId: peer, messageId: id)
    }

    /// An edit of the text `id` by `peer` (0x41), as their client sends it: magic, layer 1, 0x41, the id, when, the words.
    private func edit(_ id: UInt32, at time: UInt32, to words: String, from peer: UInt32, in bed: GroupTestBed) {
        let packet: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x41] + bigEndian(id) + bigEndian(time)
            + Array(words.utf8)
        XCTAssertTrue(bed.impl.handleIncomingGroupEditPacket(withGroupNumber: bed.group, peerId: peer, data: Data(packet)))
    }

    /// A message of the history sync (OCTNgcGroupHistSync, type 0x02): magic, layer 1, type 2, the message id, the
    /// author's key, the time it was sent, the author's name in 25 bytes, the text.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, name: String, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += [UInt8](TopicEvents.bytes(author))
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// To the history sync the submanager sets up, as the private packet of the member who serves the history.
    private func serve(_ packet: Data, to bed: GroupTestBed) {
        bed.impl.setupHistSyncIfNeeded()
        bed.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: Self.relayPeer, data: packet)
    }

    /// Amina announced the signing key `signingKey` in the bed's group a moment ago, as the directory of keys keeps it
    /// (OCTNgcHskDirectory): an unsigned copy of her text cannot be hers for sure.
    private func learnSigningKey(_ signingKey: String, ofAminaIn bed: GroupTestBed) throws {
        let recordClass = try GroupTestBed.appClass("OCTNgcHskRecord", as: OCTNgcHskRecord.Type.self)
        let directoryClass = try GroupTestBed.appClass("OCTNgcHskDirectory", as: OCTNgcHskDirectory.Type.self)
        let lastSeen = UInt64(Date().timeIntervalSince1970 * 1000) - 1_000
        let record = recordClass.init(hskPub: TopicEvents.bytes(signingKey), firstSeenMs: lastSeen - 59_000, lastSeenMs: lastSeen)
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        let key = try XCTUnwrap(directoryClass.rowKey(groupId: groupId, peerGroupPubHex: ForumTopicBed.amina))
        XCTAssertTrue(bed.realmManager.setNgcValue(try XCTUnwrap(directoryClass.encodeRecord(record)), forKey: key))
    }

    /// Amina's own device: it mints her signing key for the group as objcTox mints ours (OCTNgcHskStore), this device saw
    /// her announce that key a moment ago, and her device signs her rows with it.
    private func signingAmina(in bed: GroupTestBed) throws -> OCTNgcSignedHistory {
        let groupId = try bed.tox.groupChatIdHex(forGroupNumber: bed.group)
        // Her Tox key, which her signing key is bound to.
        let owner = String(repeating: "0DE7", count: 16)
        let device = DeviceValues()
        let get: (String) -> String? = { device.values[$0] }
        let set: (String, String) -> Bool = { key, value in
            device.values[key] = value
            return true
        }
        var pub: NSData?
        var sec: NSData?
        let store = try GroupTestBed.appClass("OCTNgcHskStore", as: OCTNgcHskStore.Type.self)
        XCTAssertTrue(store.ensureKeypair(groupId: groupId, ownerToxPub: owner, get: get, set: set, pub: &pub, sec: &sec),
                      "her device minted no signing key")
        let signingKey = try XCTUnwrap(pub, "her device minted no signing key") as Data
        try learnSigningKey(TopicEvents.hex(signingKey), ofAminaIn: bed)

        let amina = ForumTopicBed.amina
        let signerClass = try GroupTestBed.appClass("OCTNgcSignedHistory", as: OCTNgcSignedHistory.Type.self)
        let signer = signerClass.init(sendPrivate: { _, _, _ in true },
                                      groupId: { _ in groupId },
                                      selfGroupPub: { _ in amina },
                                      selfToxPub: { owner },
                                      getValue: get,
                                      setValue: set)
        XCTAssertTrue(signer.prepareKey(groupNumber: bed.group), "her device has no signing key")
        return signer
    }

    /// The row of `text` in the bed's group, once it is there, the one of it: an object of the app's class, read through
    /// the declared interface.
    private func row(_ text: String, in bed: GroupTestBed, file: StaticString = #filePath,
                     line: UInt = #line) throws -> OCTMessageAbstract {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@", bed.chat.uniqueIdentifier,
                                    text)
        let deadline = Date().addingTimeInterval(10)
        while true {
            let rows = try XCTUnwrap(bed.realmManager.objects(with: messageClass, predicate: predicate), file: file, line: line)
            if rows.count > 0 {
                XCTAssertEqual(rows.count, 1, "the rows of \(text)", file: file, line: line)
                return unsafeBitCast(rows.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
            }
            guard Date() < deadline else {
                return try XCTUnwrap(nil as OCTMessageAbstract?, "no row of \(text)", file: file, line: line)
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private func text(of row: OCTMessageAbstract) -> String {
        return (row as NSObject).value(forKeyPath: "messageText.text") as? String ?? "?"
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
    }
}

/// Events of Lessons and News as a manager's client writes them (rule 6), the records of topics as rule 23 writes them,
/// by hand, and what the profile holds for a group, read through its realm manager. ForumTopicListRuntimeTests uses them
/// too.
enum TopicEvents {
    /// Lessons opened at `at`, its icon 📚: at 1798106300 by Amina, the record of the vectors' digest "one".
    static func newLessons(at: UInt64 = 1_798_106_300) -> String {
        return "[KQ|tc|\(ForumTopicBed.lessons)|new|\(at)|\u{1F4DA}|TGVzc29ucw]\nNew topic: «Lessons»"
    }

    static func newNews(at: UInt64) -> String {
        return "[KQ|tc|\(ForumTopicBed.news)|new|\(at)||TmV3cw]\nNew topic: «News»"
    }

    static func closeLessons(at: UInt64) -> String {
        return "[KQ|tc|\(ForumTopicBed.lessons)|close|\(at)||]\nTopic closed: «Lessons»"
    }

    /// The record of the vectors' digest "one": Lessons, 📚, opened, named and open at 1798106300 by Amina.
    static func lessonsRecord() throws -> String {
        let cases = try XCTUnwrap(try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")["digest"] as? [[String: Any]])
        let one = try XCTUnwrap(cases.first { $0["id"] as? String == "one" })
        return try XCTUnwrap((one["records"] as? [String])?.first)
    }

    /// Where the profile holds the topics of the group `groupId`: "kqfth_" and its chat id in upper case.
    static func heldKey(_ groupId: String) -> String {
        return "kqfth_" + groupId.uppercased()
    }

    static func heldValue(_ realmManager: OCTRealmManager, _ groupId: String) -> String? {
        return realmManager.ngcValue(forKey: heldKey(groupId))
    }

    /// The topics the profile holds for the group, by id, as its realm manager reads them: objects of the app's class,
    /// read through the declared interface.
    static func held(_ realmManager: OCTRealmManager, _ groupId: String) -> [String: OCTForumTopicHeld] {
        var out: [String: OCTForumTopicHeld] = [:]
        for (key, value) in realmManager.forumTopicsHeld(ofGroupId: groupId) {
            if let id = key.base as? String {
                out[id] = unsafeBitCast(value as AnyObject, to: OCTForumTopicHeld.self)
            }
        }
        return out
    }

    /// The topics of packets offered through the realm manager (offerForumTopics:topicIds:groupId:), `topics` passed on as
    /// they came and the outcomes read as they come: objects of the app's classes, which the typed arrays of this bundle
    /// would check against its own copies.
    static func offer(_ realmManager: OCTRealmManager, _ topics: [OCTForumTopicHeld], _ topicIds: [String],
                      _ groupId: String) -> [OCTForumTopicOffer]? {
        return realmManager.offerForumTopics(topics, topicIds: topicIds, groupId: groupId)?.map {
            unsafeBitCast($0 as AnyObject, to: OCTForumTopicOffer.self)
        }
    }

    /// A topic held of the app's class, for the realm manager of the app's copy of objcTox.
    static func appTopic(openedAt: UInt64, opener: String?, namedAt: UInt64, icon: String?, title: String?, stateAt: UInt64,
                         closed: Bool) throws -> OCTForumTopicHeld {
        let topicClass = try GroupTestBed.appClass("OCTForumTopicHeld", as: OCTForumTopicHeld.Type.self)
        return topicClass.init(openedAt: openedAt, opener: opener.map { bytes($0) }, namedAt: namedAt,
                               icon: icon.map { Data($0.utf8) }, title: title.map { Data($0.utf8) }, stateAt: stateAt,
                               closed: closed)
    }

    /// Rule 23, by hand: id | openedAt | opener | namedAt | iconLength | icon | titleLength | title | stateAt | closed.
    static func record(id: String, openedAt: UInt64, opener: String, namedAt: UInt64, icon: String, title: String,
                       stateAt: UInt64, closed: Bool) -> String {
        func number(_ value: UInt64) -> String {
            return String(format: "%016llX", value)
        }
        let iconBytes = Data(icon.utf8)
        let titleBytes = Data(title.utf8)
        return id.uppercased() + number(openedAt) + opener.uppercased() + number(namedAt)
            + String(format: "%02X", iconBytes.count) + hex(iconBytes) + String(format: "%02X", titleBytes.count)
            + hex(titleBytes) + number(stateAt) + (closed ? "01" : "00")
    }

    static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02X", $0) }.joined()
    }

    static func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return out
    }
}

/// The platform of OCTForumTopics as a test holds it: its clock, the group of ForumTopicBed as toxcore's group 3, the
/// roles toxcore gives the members online by key, the rows of the history that name their author, our key and our
/// role; every call by name; and the offer through the realm manager of the bed.
private final class TopicsPlatform: NSObject, OCTForumTopicsPlatform {
    var nowMs = ForumTopicHeldTests.nowMs
    var roles: [String: OCTToxGroupRole] = [:]
    var named: Set<String> = []
    var selfRole: OCTToxGroupRole = .founder
    var selfKey: String? = ForumTopicHeldTests.ourKey
    var calls: [String] = []
    private let realmManager: OCTRealmManager

    init(realmManager: OCTRealmManager) {
        self.realmManager = realmManager
        super.init()
    }

    func forumTopicNowMs() -> Int64 {
        calls.append("now")
        return nowMs
    }

    func forumTopicGroupNumber(chatId: String) -> Int64 {
        calls.append("group")
        return chatId.caseInsensitiveCompare(ForumTopicBed.group) == .orderedSame ? 3 : -1
    }

    func forumTopicSelfRole(_ groupNumber: UInt32) -> Int {
        calls.append("self role")
        return selfRole.rawValue
    }

    func forumTopicSelfKey(_ groupNumber: UInt32) -> String? {
        calls.append("self key")
        return selfKey
    }

    func forumTopicRole(key: String, group: UInt32) -> Int {
        calls.append("role")
        return roles[key.uppercased()]?.rawValue ?? -1
    }

    func forumTopicAuthorKey(of row: OCTMessageAbstract) -> String? {
        calls.append("author")
        return (row as NSObject).value(forKeyPath: "messageText.groupSenderPubkey") as? String
    }

    func forumTopicRowNamesItsAuthor(_ row: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        calls.append("named")
        return named.contains(row.uniqueIdentifier)
    }

    func forumTopicOffer(_ topic: OCTForumTopicHeld, topicId: String, chatId: String,
                         markingRow row: OCTMessageAbstract) -> OCTForumTopicOffer? {
        calls.append("offer")
        return realmManager.offerForumTopic(topic, topicId: topicId, groupId: chatId, markingRow: row)
    }

    // What the packets 02 71 need (ForumTopicListRuntimeTests): an event never asks for it, so each says it was asked.

    func forumTopicElapsedMs() -> Int64 {
        calls.append("elapsed")
        return nowMs
    }

    func forumTopicRandom(_ bound: UInt32) -> UInt32 {
        calls.append("random")
        return 0
    }

    func forumTopicAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        calls.append("after")
        return {}
    }

    func forumTopicChatId(groupNumber: UInt32) -> String? {
        calls.append("chat id")
        return groupNumber == 3 ? ForumTopicBed.group : nil
    }

    func forumTopicSelfPeerId(_ groupNumber: UInt32) -> Int64 {
        calls.append("self peer")
        return -1
    }

    func forumTopicRole(peer: UInt32, group: UInt32) -> Int {
        calls.append("peer role")
        return -1
    }

    func forumTopicKey(peer: UInt32, group: UInt32) -> String? {
        calls.append("peer key")
        return nil
    }

    func forumTopicPeer(key: String, group: UInt32) -> Int64 {
        calls.append("peer")
        return -1
    }

    func forumTopicSend(peer: UInt32, group: UInt32, packet: Data) -> Bool {
        calls.append("send")
        return false
    }

    func forumTopicHeld(chatId: String) -> [String: OCTForumTopicHeld] {
        calls.append("held")
        return TopicEvents.held(realmManager, chatId)
    }

    func forumTopicOffer(topics: [OCTForumTopicHeld], topicIds: [String], chatId: String) -> [OCTForumTopicOffer]? {
        calls.append("offer topics")
        return TopicEvents.offer(realmManager, topics, topicIds, chatId)
    }
}

/// Stands in for OCTTox in a group whose members toxcore lists (MembersTox), and finds a member it lists by their key,
/// as toxcore does (0 and an error for a key it does not list): the role of the author of an event is asked so.
/// Everything else goes to MembersTox.
private final class TopicsTox: NSObject {
    let members: MembersTox

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(forPublicKeyHex key: String?, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        if let key = key, let peer = members.peers.first(where: { $0.key.caseInsensitiveCompare(key) == .orderedSame }) {
            return peer.peerId
        }
        error?.pointee = NSError(domain: "TopicsTox", code: 1, userInfo: [NSLocalizedDescriptionKey: "no such peer"])
        return 0
    }
}

/// Stands in for OCTTox for a text of ours in a group whose members toxcore lists (MembersTox): the group connected, and
/// reaching somebody while a member is there; the texts toxcore takes, with the ids it gives them; and our role as
/// toxcore gives it at each moment. Everything else goes to MembersTox. Read from the tox queue: locked.
private final class QueueTox: NSObject {
    private let members: MembersTox
    private let lock = NSLock()
    private var there = false
    private var role = OCTToxGroupRole.founder
    private var sent: [String] = []
    private var lastId: UInt32 = 0x0F1A_0000

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    var memberThere: Bool {
        get { return locked { there } }
        set { locked { there = newValue } }
    }

    var selfRole: OCTToxGroupRole {
        get { return locked { role } }
        set { locked { role = newValue } }
    }

    /// The texts toxcore took, in their order: "text <words>".
    var wire: [String] {
        return locked { sent }
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    /// We, and the members while there.
    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return locked { there ? 3 : 1 }
    }

    @objc(groupSelfRoleForGroupNumber:error:)
    func groupSelfRole(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupRole {
        return locked { role }
    }

    @objc(groupSendMessage:type:groupNumber:messageId:error:)
    func groupSendMessage(_ message: String,
                          type: OCTToxMessageType,
                          groupNumber: OCTToxGroupNumber,
                          messageId: UnsafeMutablePointer<UInt32>?,
                          error: NSErrorPointer) -> Bool {
        let id: UInt32 = locked {
            lastId += 1
            sent.append("text \(message)")
            return lastId
        }
        messageId?.pointee = id
        return true
    }

    /// What follows a text of ours (its signature, its written time) goes, and is not kept.
    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource) once a test lists the members: the
/// stand-in for Tox, and the bed's Realm. Our own node is online only when `online` says so: else a text of ours waits.
private final class TopicsSource: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let online: Bool
    private let notificationCenter = NotificationCenter()

    init(tox: NSObject, realmManager: OCTRealmManager, online: Bool) {
        self.tox = tox
        self.realmManager = realmManager
        self.online = online
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return online
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }
}

/// The values of the profile of Amina's device.
private final class DeviceValues {
    var values: [String: String] = [:]
}
