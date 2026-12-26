// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.6 and 12.7): the packets 02 71 as OCTForumTopics takes and sends
/// them, over a platform of the test's own (ListPlatform) and the realm manager of a profile of the test's own: a group
/// without topics here pays nothing for a join, a member made member or a join of our own; a manager that holds topics
/// tells a peer that joins its state 5 to 11 s later and an observer every topic, the founder of Khandaq Community
/// nobody; a joiner asks the managers whose states differ, one at a time, three at most for a join, each given up 10 s
/// on, and a join of our own starts them again; a manager answers an ask with every topic within its pace; the topics of
/// packets are written together, at the topic with bit 0, a second after the first or before anything reads what the
/// profile holds, and a topic taken labels its group, a state never; a packet dropped changes nothing; forgetting a
/// group drops what was kept of it in memory; and the title held is read for a topic alone. The realm manager offers
/// the topics of packets in one write.
final class ForumTopicListRuntimeTests: ForumTopicTestCase {
    static let nowMs: Int64 = 1_798_106_400_000
    static let ourPeer: UInt32 = 1
    /// A moderator.
    static let aminaPeer: UInt32 = 4
    /// A member.
    static let omarPeer: UInt32 = 5
    /// An observer.
    static let bilalPeer: UInt32 = 6
    static let bilal = String(repeating: "44", count: 32)
    /// The head of a 02 71: its magic, version 02 and id 71.
    static let head = "6677881134350271"

    private var platform: ListPlatform?
    private var topics: OCTForumTopics?

    override func tearDown() {
        topics = nil
        platform = nil
        super.tearDown()
    }

    // MARK: - What a group without topics pays

    func testAGroupWithoutTopicsHerePaysNothingForAJoinAMemberMadeMemberOrAJoinOfOurOwn() throws {
        let (bed, platform, topics) = try start("nothing", labelled: false)
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.omarPeer, madeMember: false)
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.bilalPeer, madeMember: true)
        topics.selfJoined(chat: bed.chat)
        topics.peerJoined(chat: nil, groupNumber: ListPlatform.group, peerId: Self.omarPeer, madeMember: false)
        topics.selfJoined(chat: nil)
        platform.advance(20)
        XCTAssertEqual(platform.calls, [], "a group without topics asked for something")
        XCTAssertEqual(platform.sentNames, [])

        // Whether a custom packet is a 02 71 is a look at its head, whatever follows it.
        let topicsClass = try GroupTestBed.appClass("OCTForumTopics", as: OCTForumTopics.Type.self)
        XCTAssertTrue(topicsClass.isPacket(Self.state(0, Self.digest([]))))
        XCTAssertTrue(topicsClass.isPacket(TopicEvents.bytes(Self.head)))
        XCTAssertFalse(topicsClass.isPacket(TopicEvents.bytes("667788113435026A0000")), "a photo")
        XCTAssertFalse(topicsClass.isPacket(TopicEvents.bytes("667788113435017103")), "version 1")
        XCTAssertFalse(topicsClass.isPacket(nil))
    }

    // MARK: - A peer that joins (rule 29)

    func testAManagerThatHoldsTopicsTellsAPeerThatJoinsItsStateAndAnObserverEveryTopic() throws {
        let (bed, platform, topics) = try start("join")
        let records = [try TopicEvents.lessonsRecord(), Self.newsRecord]
        hold(bed, records)
        platform.randomValue = 2_500

        // Omar, a member, joins: the state 7.5 s later, our count and our digest.
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.omarPeer, madeMember: false)
        XCTAssertEqual(platform.randomBounds, [6_001])
        platform.advance(7.4)
        XCTAssertEqual(platform.sentNames, [], "before 5 s and the jitter")
        platform.advance(0.1)
        XCTAssertEqual(platform.sentNames, ["to 5 state 2"])
        XCTAssertEqual(platform.sent.last?.packet, Self.state(2, Self.digest(records)))

        // Bilal, an observer, who cannot ask: every topic, in ascending order of the ids, the last with bit 0.
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.bilalPeer, madeMember: false)
        platform.advance(7.5)
        XCTAssertEqual(Array(platform.sentNames.dropFirst()),
                       ["to 6 topic \(ForumTopicBed.news)", "to 6 topic \(ForumTopicBed.lessons) last"])

        // Made member: the state, as to a peer that joins.
        platform.peers[Self.bilalPeer]?.role = .user
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.bilalPeer, madeMember: true)
        platform.advance(7.5)
        XCTAssertEqual(platform.sentNames.last, "to 6 state 2")
        XCTAssertEqual(platform.sent.count, 4)

        // Never ourselves made member; a peer toxcore gives no key; nothing from a member; and a peer gone before the
        // wait ends is told nothing.
        let random = platform.randomBounds.count
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.ourPeer, madeMember: true)
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: 9, madeMember: false)
        platform.selfRole = .user
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.omarPeer, madeMember: false)
        XCTAssertEqual(platform.randomBounds.count, random, "a join that tells nothing waited")
        platform.selfRole = .moderator
        topics.peerJoined(chat: bed.chat, groupNumber: ListPlatform.group, peerId: Self.omarPeer, madeMember: false)
        platform.peers[Self.omarPeer] = nil
        platform.advance(12)
        XCTAssertEqual(platform.sent.count, 4, "a peer gone was told")
    }

    /// Rule 41: the founder of Khandaq Community tells nobody and answers nobody; a moderator of it does as anywhere.
    func testTheFounderOfKhandaqCommunityTellsNobodyAndAModeratorOfItDoes() throws {
        let (bed, platform, topics) = try start("community", labelled: false)
        let communityId = kOCTNewMemberHistoryCommunityChatIdHex.uppercased()
        let community = try XCTUnwrap(bed.realmManager.getOrCreateGroupChat(withGroupNumber: 5, chatIdHex: communityId,
                                                                            groupName: "Khandaq Community",
                                                                            privacyState: .private))
        platform.groups[5] = communityId
        let label = try XCTUnwrap(places.labelKey(of: community))
        XCTAssertTrue(bed.realmManager.setNgcValue(community.uniqueIdentifier, forKey: label))
        places.readGroupsWithTopics(in: bed.realm)
        XCTAssertTrue(bed.realmManager.setNgcValue(try TopicEvents.lessonsRecord(), forKey: TopicEvents.heldKey(communityId)))

        platform.selfRole = .founder
        topics.peerJoined(chat: community, groupNumber: 5, peerId: Self.omarPeer, madeMember: false)
        platform.advance(12)
        topics.packet(Self.ask(0, Self.digest([])), groupNumber: 5, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sentNames, [], "the founder of Khandaq Community sent")

        platform.selfRole = .moderator
        topics.peerJoined(chat: community, groupNumber: 5, peerId: Self.omarPeer, madeMember: false)
        platform.advance(12)
        topics.packet(Self.ask(0, Self.digest([])), groupNumber: 5, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sentNames, ["to 5 state 1", "to 5 topic \(ForumTopicBed.lessons) last"])
    }

    // MARK: - A join of our own (rule 30)

    func testAJoinOfOurOwnAsksTheManagersWhoseStatesDifferOneAtATimeAndTheLastTopicSettlesTheAsk() throws {
        let (bed, platform, topics) = try start("asks", ourRole: .user)
        platform.peers[Self.bilalPeer] = .init(key: Self.bilal, role: .founder)
        let lessons = try TopicEvents.lessonsRecord()

        // A member's state is asked about by nobody.
        topics.packet(Self.state(1, Self.digest([lessons])), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sentNames, [])

        // Amina's state differs from nothing held: she is asked, with our count and our digest.
        topics.packet(Self.state(1, Self.digest([lessons])), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.sentNames, ["to 4 ask 0"])
        XCTAssertEqual(platform.sent.last?.packet, Self.ask(0, Self.digest([])))

        // Bilal's state waits its turn.
        topics.packet(Self.state(1, Self.digest([lessons])), groupNumber: ListPlatform.group, peerId: Self.bilalPeer)
        XCTAssertEqual(platform.sentNames, ["to 4 ask 0"])

        // Amina's answer, its one topic the last: written at once, and the ask settles; Bilal's state is what this
        // device holds now, and he is not asked.
        topics.packet(Self.topic(lessons, last: true), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.offers, [[ForumTopicBed.lessons]])
        XCTAssertEqual(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group), lessons)
        XCTAssertEqual(platform.waiting, 0, "the ask was still waited for")
        platform.advance(30)
        XCTAssertEqual(platform.sentNames, ["to 4 ask 0"], "a state now the same was asked about")
    }

    func testThreeAsksAtMostForAJoinEachGivenUpTenSecondsOnAndAJoinOfOurOwnStartsThemAgain() throws {
        let (bed, platform, topics) = try start("three", ourRole: .user)
        for index in 0..<5 {
            platform.peers[UInt32(10 + index)] = .init(key: String(repeating: "7\(index)", count: 32), role: .moderator)
        }
        func state(of peer: UInt32) {
            let count = Int(peer)
            topics.packet(Self.state(count, Data(repeating: UInt8(count), count: 32)), groupNumber: ListPlatform.group,
                          peerId: peer)
        }
        for peer in UInt32(10)...13 {
            state(of: peer)
        }
        XCTAssertEqual(platform.sentNames, ["to 10 ask 0"])
        platform.advance(9.9)
        XCTAssertEqual(platform.sentNames, ["to 10 ask 0"])
        platform.advance(0.1)
        XCTAssertEqual(platform.sentNames, ["to 10 ask 0", "to 11 ask 0"])
        platform.advance(10)
        XCTAssertEqual(platform.sentNames, ["to 10 ask 0", "to 11 ask 0", "to 12 ask 0"])
        platform.advance(30)
        state(of: 14)
        platform.advance(30)
        XCTAssertEqual(platform.sentNames.count, 3, "a fourth ask for the join")

        // A join of our own: the asks start again, and an ask toxcore does not take is one of them, given up at once.
        topics.selfJoined(chat: bed.chat)
        platform.sendWorks = false
        state(of: 10)
        state(of: 11)
        platform.sendWorks = true
        state(of: 12)
        state(of: 13)
        platform.advance(30)
        XCTAssertEqual(platform.sendTries, 6)
        XCTAssertEqual(Array(platform.sentNames.dropFirst(3)), ["to 12 ask 0"])
    }

    // MARK: - An ask (rule 31)

    func testAManagerAnswersAnAskWithEveryTopicHeldWithinItsPace() throws {
        let (bed, platform, topics) = try start("answers")
        let records = [try TopicEvents.lessonsRecord(), Self.newsRecord]
        hold(bed, records)
        let empty = Self.digest([])

        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sentNames, ["to 5 topic \(ForumTopicBed.news)", "to 5 topic \(ForumTopicBed.lessons) last"])

        // Omar again within the minute: not answered; a minute on, answered.
        platform.advance(59)
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sent.count, 2)
        platform.advance(1)
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sent.count, 4)

        // An ask of what we hold is not answered, and does not count.
        topics.packet(Self.ask(2, Self.digest(records)), groupNumber: ListPlatform.group, peerId: Self.bilalPeer)
        XCTAssertEqual(platform.sent.count, 4)
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.bilalPeer)
        XCTAssertEqual(platform.sent.count, 6)

        // A member answers nothing.
        platform.selfRole = .user
        platform.advance(61)
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sent.count, 6)
    }

    // MARK: - The topics of packets, written together (rules 26 and 28)

    func testTheTopicsOfPacketsAreWrittenTogetherAtTheLastASecondAfterTheFirstOrBeforeAReadOrAnEvent() throws {
        let (bed, platform, topics) = try start("together", labelled: false, ourRole: .user)
        let lessons = try TopicEvents.lessonsRecord()

        // Two topics of a list: written together a second after the first, and the group labelled then.
        topics.packet(Self.topic(lessons, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        topics.packet(Self.topic(Self.newsRecord, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        platform.advance(0.9)
        XCTAssertEqual(platform.offers, [], "written before the second")
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group))
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        platform.advance(0.1)
        XCTAssertEqual(platform.offers, [[ForumTopicBed.lessons, ForumTopicBed.news]])
        XCTAssertEqual(Set(TopicEvents.held(bed.realmManager, ForumTopicBed.group).keys),
                       [ForumTopicBed.lessons, ForumTopicBed.news])
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: try XCTUnwrap(places.labelKey(of: bed.chat))),
                       bed.chat.uniqueIdentifier)

        // The topic with bit 0: at once.
        topics.packet(Self.topic(Self.qaRecord, last: true), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.offers.last, [ForumTopicBed.qa])
        XCTAssertEqual(platform.waiting, 0)

        // Before the title held is read.
        let renamed = TopicEvents.record(id: ForumTopicBed.news, openedAt: 1_798_106_350, opener: ForumTopicBed.omar,
                                         namedAt: 1_798_106_380, icon: "", title: "Notices", stateAt: 1_798_106_370,
                                         closed: true)
        topics.packet(Self.topic(renamed, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(topics.titleHeld(topicId: ForumTopicBed.news, chatId: ForumTopicBed.group), "Notices")
        XCTAssertEqual(platform.offers.last, [ForumTopicBed.news])
        XCTAssertEqual(platform.waiting, 0)

        // Before an event is offered: the topics of packets came first.
        let reopened = TopicEvents.record(id: ForumTopicBed.news, openedAt: 1_798_106_350, opener: ForumTopicBed.omar,
                                          namedAt: 1_798_106_380, icon: "", title: "Notices", stateAt: 1_798_106_385,
                                          closed: false)
        topics.packet(Self.topic(reopened, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        platform.calls = []
        let close = try bed.store(try bed.text(ForumTopicBed.amina, ForumTopicBed.t, TopicEvents.closeLessons(at: 1_798_106_390)))
        XCTAssertTrue(topics.takeEvent(of: close, in: bed.chat, own: false))
        XCTAssertEqual(platform.calls.filter { $0.hasPrefix("offer") }, ["offer topics", "offer"])
        let held = TopicEvents.held(bed.realmManager, ForumTopicBed.group)
        XCTAssertEqual(held[ForumTopicBed.news]?.closed, false)
        XCTAssertEqual(held[ForumTopicBed.lessons]?.closed, true)

        // A hundred topics of a list without bit 0: written at the hundredth.
        for index in 1...100 {
            let at = 1_798_105_400 + UInt64(index)
            let record = TopicEvents.record(id: ForumTopicListVectorTests.fillId(index), openedAt: at,
                                            opener: ForumTopicBed.amina, namedAt: at, icon: "", title: "T\(index)",
                                            stateAt: at, closed: false)
            topics.packet(Self.topic(record, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        }
        XCTAssertEqual(platform.offers.last?.count, 100)
        XCTAssertEqual(platform.waiting, 0)
    }

    func testAPacketDroppedChangesNothingAndAStateLabelsNothing() throws {
        let (bed, platform, topics) = try start("dropped", labelled: false, ourRole: .user)
        let lessons = try TopicEvents.lessonsRecord()
        platform.peers[7] = .init(key: String(repeating: "77", count: 32), role: nil)
        let future = TopicEvents.record(id: ForumTopicBed.news, openedAt: 1_798_106_400, opener: ForumTopicBed.amina,
                                        namedAt: 1_798_106_701, icon: "", title: "News", stateAt: 1_798_106_400,
                                        closed: false)

        // A member's topic, an observer's, one of a peer toxcore gives no key, one of a role not known yet, one named
        // 301 s ahead, one cut short, and one of a group toxcore gives no chat id.
        let dropped: [(UInt32, String)] = [(Self.omarPeer, lessons), (Self.bilalPeer, lessons), (9, lessons), (7, lessons),
                                           (Self.aminaPeer, future), (Self.aminaPeer, String(lessons.dropLast(2)))]
        for (peer, record) in dropped {
            topics.packet(Self.topic(record, last: true), groupNumber: ListPlatform.group, peerId: peer)
        }
        topics.packet(Self.topic(lessons, last: true), groupNumber: 8, peerId: Self.aminaPeer)
        platform.advance(5)
        XCTAssertEqual(platform.offers, [])
        XCTAssertNil(TopicEvents.heldValue(bed.realmManager, ForumTopicBed.group))
        let label = try XCTUnwrap(places.labelKey(of: bed.chat))
        XCTAssertNil(bed.realmManager.ngcValue(forKey: label))
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))

        // A manager's state is taken, and labels nothing: what it says is no topic.
        topics.packet(Self.state(1, Self.digest([lessons])), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.sentNames, ["to 4 ask 0"])
        XCTAssertNil(bed.realmManager.ngcValue(forKey: label), "a state labelled the group")
        XCTAssertFalse(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))

        // Her answer is taken, and labels it.
        topics.packet(Self.topic(lessons, last: true), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(bed.realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))
    }

    // MARK: - A group left (rule 21)

    func testForgettingAGroupDropsItsAsksItsWaitsThePaceOfItsAnswersAndItsTopicsNotWritten() throws {
        let (bed, platform, topics) = try start("forget")
        hold(bed, [try TopicEvents.lessonsRecord()])
        let empty = Self.digest([])

        // Omar answered (the pace counts it), an ask of ours waiting for Amina, and a topic of hers not written yet.
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        topics.packet(Self.state(5, Data(repeating: 5, count: 32)), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.sentNames, ["to 5 topic \(ForumTopicBed.lessons) last", "to 4 ask 1"])
        topics.packet(Self.topic(Self.newsRecord, last: false), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)

        topics.forget(chatId: ForumTopicBed.group.lowercased())
        XCTAssertEqual(platform.waiting, 0, "a wait of the group left")
        platform.advance(30)
        XCTAssertEqual(platform.offers, [], "a topic not written was written")
        XCTAssertEqual(platform.sent.count, 2)

        // What comes then starts anew: Omar is answered within the minute, and a state that differs is asked about.
        topics.packet(Self.ask(0, empty), groupNumber: ListPlatform.group, peerId: Self.omarPeer)
        XCTAssertEqual(platform.sent.count, 3)
        topics.packet(Self.state(5, Data(repeating: 5, count: 32)), groupNumber: ListPlatform.group, peerId: Self.aminaPeer)
        XCTAssertEqual(platform.sentNames.last, "to 4 ask 1")

        // Nothing for a chat id that is none.
        topics.forget(chatId: nil)
        topics.forget(chatId: "0102")
    }

    // MARK: - The title held, for a push preview (rule 37)

    func testTheTitleHeldIsReadForATopicAlone() throws {
        let (bed, platform, topics) = try start("title")
        hold(bed, [try TopicEvents.lessonsRecord(), Self.qaRecord])
        platform.calls = []
        XCTAssertNil(topics.titleHeld(topicId: nil, chatId: ForumTopicBed.group), "General")
        XCTAssertNil(topics.titleHeld(topicId: "91AFA260D5159ACD", chatId: ForumTopicBed.group))
        XCTAssertNil(topics.titleHeld(topicId: "0000000000000000", chatId: ForumTopicBed.group))
        XCTAssertNil(topics.titleHeld(topicId: ForumTopicBed.lessons, chatId: nil))
        XCTAssertNil(topics.titleHeld(topicId: ForumTopicBed.lessons, chatId: "0102"))
        XCTAssertEqual(platform.calls, [], "what is no topic read something")

        XCTAssertEqual(topics.titleHeld(topicId: ForumTopicBed.lessons, chatId: ForumTopicBed.group), "Lessons")
        XCTAssertEqual(topics.titleHeld(topicId: ForumTopicBed.lessons, chatId: ForumTopicBed.group.lowercased()), "Lessons")
        XCTAssertNil(topics.titleHeld(topicId: ForumTopicBed.qa, chatId: ForumTopicBed.group), "held with no name")
        XCTAssertNil(topics.titleHeld(topicId: ForumTopicBed.news, chatId: ForumTopicBed.group), "not held")
        XCTAssertEqual(platform.calls, ["held", "held", "held", "held"])
    }

    // MARK: - The realm manager (OCTForumTopicBook offerTopics:)

    func testTheRealmManagerOffersTheTopicsOfPacketsInOneWriteAndLabelsTheGroupOnceOneIsTaken() throws {
        let bed = try makeBed("offers")
        let realmManager = bed.realmManager
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: ForumTopicBed.amina, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 1_798_106_300, closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_350, opener: ForumTopicBed.omar, namedAt: 1_798_106_360,
                                            icon: "", title: "News", stateAt: 1_798_106_370, closed: true)
        let label = try XCTUnwrap(places.labelKey(of: bed.chat))
        func outcomes(_ topics: [OCTForumTopicHeld], _ ids: [String], _ groupId: String) -> [String]? {
            return TopicEvents.offer(realmManager, topics, ids, groupId)?.map { $0.outcome }
        }
        let unchanged = kOCTForumTopicOutcomeUnchanged
        let taken = kOCTForumTopicOutcomeTaken

        // Lists of two lengths, or a group id that is none: unchanged, nothing written.
        XCTAssertEqual(outcomes([lessons, news], [ForumTopicBed.lessons], ForumTopicBed.group), [unchanged, unchanged])
        XCTAssertEqual(outcomes([lessons], [ForumTopicBed.lessons], "0102"), [unchanged])
        XCTAssertEqual(outcomes([], [], ForumTopicBed.group), [])
        // No chat of the group in the profile: none.
        XCTAssertNil(outcomes([lessons], [ForumTopicBed.lessons], ForumTopicBed.otherGroup))
        XCTAssertNil(TopicEvents.heldValue(realmManager, ForumTopicBed.group))
        XCTAssertNil(realmManager.ngcValue(forKey: label))

        // An id that is no topic's is unchanged, the others taken in one value, and the group labelled.
        XCTAssertEqual(outcomes([lessons, news, news], [ForumTopicBed.lessons, "5E36EC6F20716A9C", ForumTopicBed.news],
                                ForumTopicBed.group.lowercased()), [taken, unchanged, taken])
        XCTAssertEqual(Set(TopicEvents.held(realmManager, ForumTopicBed.group).keys), [ForumTopicBed.lessons, ForumTopicBed.news])
        XCTAssertEqual(realmManager.ngcValue(forKey: label), bed.chat.uniqueIdentifier)
        XCTAssertTrue(places.knowsTopics(ofChat: bed.chat.uniqueIdentifier))

        // The same again: unchanged, the value as it was.
        let value = TopicEvents.heldValue(realmManager, ForumTopicBed.group)
        XCTAssertEqual(outcomes([news, lessons], [ForumTopicBed.news, ForumTopicBed.lessons], ForumTopicBed.group),
                       [unchanged, unchanged])
        XCTAssertEqual(TopicEvents.heldValue(realmManager, ForumTopicBed.group), value)
    }

    // MARK: - The bed

    /// A profile of the test's own with the group, labelled as one with topics unless `labelled` is NO; our role in it,
    /// Amina a moderator online, Omar a member and Bilal an observer.
    private func start(_ name: String, labelled: Bool = true,
                       ourRole: OCTToxGroupRole = .moderator) throws -> (ForumTopicBed, ListPlatform, OCTForumTopics) {
        let bed = try makeBed(name)
        if labelled {
            try bed.knowTopics()
        }
        let platform = ListPlatform(realmManager: bed.realmManager)
        platform.selfRole = ourRole
        platform.peers = [Self.aminaPeer: .init(key: ForumTopicBed.amina, role: .moderator),
                          Self.omarPeer: .init(key: ForumTopicBed.omar, role: .user),
                          Self.bilalPeer: .init(key: Self.bilal, role: .observer)]
        // The platform is weak: the test keeps it.
        self.platform = platform
        let topics = try GroupTestBed.appClass("OCTForumTopics", as: OCTForumTopics.Type.self).init(platform: platform)
        self.topics = topics
        return (bed, platform, topics)
    }

    /// What the profile holds for the group: these records, as OCTForumTopicBook keeps them.
    private func hold(_ bed: ForumTopicBed, _ records: [String]) {
        XCTAssertTrue(bed.realmManager.setNgcValue(records.sorted().joined(), forKey: TopicEvents.heldKey(ForumTopicBed.group)))
    }

    /// News, opened by Omar, named and closed (the vectors' "topic-with-no-icon").
    static let newsRecord = TopicEvents.record(id: ForumTopicBed.news, openedAt: 1_798_106_350, opener: ForumTopicBed.omar,
                                               namedAt: 1_798_106_360, icon: "", title: "News", stateAt: 1_798_106_370,
                                               closed: true)
    /// QA, its state alone (the vectors' "topic-only-its-state").
    static let qaRecord = TopicEvents.record(id: ForumTopicBed.qa, openedAt: 0, opener: String(repeating: "00", count: 32),
                                             namedAt: 0, icon: "", title: "", stateAt: 1_798_106_390, closed: true)

    /// The digest of these records (rule 25), as the rules of this bundle give it.
    static func digest(_ records: [String]) -> Data {
        var held: [String: OCTForumTopicHeld] = [:]
        for record in records {
            let read = OCTForumTopicListRules.readRecord(TopicEvents.bytes(record), from: 0)
            if let id = read.topicId, let topic = read.topic {
                held[id] = topic
            }
        }
        return OCTForumTopicListRules.digest(held)
    }

    /// A state of 02 71 by hand (rule 22): the head, kind 01, the count in two bytes and the digest.
    static func state(_ count: Int, _ digest: Data) -> Data {
        return TopicEvents.bytes(head + "01" + String(format: "%04X", count) + TopicEvents.hex(digest))
    }

    /// An ask, kind 02, as a state.
    static func ask(_ count: Int, _ digest: Data) -> Data {
        return TopicEvents.bytes(head + "02" + String(format: "%04X", count) + TopicEvents.hex(digest))
    }

    /// A topic (rule 23): the head, kind 03, its flags and its record.
    static func topic(_ record: String, last: Bool) -> Data {
        return TopicEvents.bytes(head + "03" + (last ? "01" : "00") + record)
    }
}

/// The platform of OCTForumTopics for its packets, as a test holds it: its clocks and its waits, which only `advance`
/// runs; the groups toxcore has by number; the members of the group by number, with their keys and roles, and our
/// number, key and role; what goes to whom; every call by name; and what the profile holds, read and offered through
/// the realm manager of the bed, the topic ids of each offer of the topics of packets kept.
final class ListPlatform: NSObject, OCTForumTopicsPlatform {
    static let group: UInt32 = 3

    struct Peer {
        var key: String
        /// nil: toxcore cannot say.
        var role: OCTToxGroupRole?
    }

    final class Wait {
        let dueMs: Int64
        let order: Int
        let block: () -> Void
        var done = false

        init(dueMs: Int64, order: Int, block: @escaping () -> Void) {
            self.dueMs = dueMs
            self.order = order
            self.block = block
        }
    }

    var nowMs = ForumTopicListRuntimeTests.nowMs
    /// The clock that does not go back, apart from the time of day.
    var elapsedMs: Int64 = 40_000_000
    var groups: [UInt32: String] = [ListPlatform.group: ForumTopicBed.group]
    var peers: [UInt32: Peer] = [:]
    var selfPeerId = Int64(ForumTopicListRuntimeTests.ourPeer)
    var selfRole: OCTToxGroupRole = .moderator
    var selfKey: String? = ForumTopicHeldTests.ourKey
    var randomValue: UInt32 = 0
    var sendWorks = true
    var calls: [String] = []
    private(set) var randomBounds: [UInt32] = []
    private(set) var sendTries = 0
    private(set) var sent: [(peer: UInt32, packet: Data)] = []
    private(set) var offers: [[String]] = []
    private var waits: [Wait] = []
    private let realmManager: OCTRealmManager

    init(realmManager: OCTRealmManager) {
        self.realmManager = realmManager
        super.init()
    }

    /// What went, to whom: "to 5 state 2", "to 4 ask 0", "to 6 topic <id> last".
    var sentNames: [String] {
        return sent.map { "to \($0.peer) " + Self.name(of: $0.packet) }
    }

    /// The waits neither run nor cancelled.
    var waiting: Int {
        return waits.filter { !$0.done }.count
    }

    private static func name(of packet: Data) -> String {
        let read = OCTForumTopicListRules.readPacket(packet)
        switch read.kind {
        case kOCTForumTopicKindState:
            return "state \(read.count)"
        case kOCTForumTopicKindAsk:
            return "ask \(read.count)"
        case kOCTForumTopicKindTopic:
            return "topic \(read.topicId ?? "?")" + (read.last ? " last" : "")
        default:
            return "unread (\(read.reason ?? "?"))"
        }
    }

    /// Both clocks `seconds` on, each wait due on the way run at its time, in order.
    func advance(_ seconds: Double) {
        let end = elapsedMs + Int64((seconds * 1000).rounded())
        while let next = waits.filter({ !$0.done && $0.dueMs <= end }).min(by: { ($0.dueMs, $0.order) < ($1.dueMs, $1.order) }) {
            let step = max(0, next.dueMs - elapsedMs)
            nowMs += step
            elapsedMs += step
            next.done = true
            next.block()
        }
        nowMs += end - elapsedMs
        elapsedMs = end
    }

    private func groupNumber(of chatId: String) -> Int64 {
        guard let found = groups.first(where: { $0.value.caseInsensitiveCompare(chatId) == .orderedSame }) else {
            return -1
        }
        return Int64(found.key)
    }

    func forumTopicNowMs() -> Int64 {
        calls.append("now")
        return nowMs
    }

    func forumTopicElapsedMs() -> Int64 {
        calls.append("elapsed")
        return elapsedMs
    }

    func forumTopicRandom(_ bound: UInt32) -> UInt32 {
        calls.append("random")
        randomBounds.append(bound)
        return bound > 0 ? min(randomValue, bound - 1) : 0
    }

    func forumTopicAfter(_ seconds: TimeInterval, run block: @escaping () -> Void) -> () -> Void {
        calls.append("after")
        let wait = Wait(dueMs: elapsedMs + Int64((seconds * 1000).rounded()), order: waits.count, block: block)
        waits.append(wait)
        return { wait.done = true }
    }

    func forumTopicChatId(groupNumber: UInt32) -> String? {
        calls.append("chat id")
        return groups[groupNumber]
    }

    func forumTopicSelfPeerId(_ groupNumber: UInt32) -> Int64 {
        calls.append("self peer")
        return selfPeerId
    }

    func forumTopicRole(peer: UInt32, group: UInt32) -> Int {
        calls.append("peer role")
        return peers[peer]?.role?.rawValue ?? -1
    }

    func forumTopicKey(peer: UInt32, group: UInt32) -> String? {
        calls.append("peer key")
        return peers[peer]?.key
    }

    func forumTopicPeer(key: String, group: UInt32) -> Int64 {
        calls.append("peer")
        guard let found = peers.first(where: { $0.value.key.caseInsensitiveCompare(key) == .orderedSame }) else {
            return -1
        }
        return Int64(found.key)
    }

    func forumTopicSend(peer: UInt32, group: UInt32, packet: Data) -> Bool {
        calls.append("send")
        sendTries += 1
        guard sendWorks else {
            return false
        }
        sent.append((peer: peer, packet: packet))
        return true
    }

    func forumTopicHeld(chatId: String) -> [String: OCTForumTopicHeld] {
        calls.append("held")
        return TopicEvents.held(realmManager, chatId)
    }

    func forumTopicOffer(topics: [OCTForumTopicHeld], topicIds: [String], chatId: String) -> [OCTForumTopicOffer]? {
        calls.append("offer topics")
        offers.append(topicIds)
        return TopicEvents.offer(realmManager, topics, topicIds, chatId)
    }

    func forumTopicGroupNumber(chatId: String) -> Int64 {
        calls.append("group")
        return groupNumber(of: chatId)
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
        return peers.first(where: { $0.value.key.caseInsensitiveCompare(key) == .orderedSame })?.value.role?.rawValue ?? -1
    }

    func forumTopicAuthorKey(of row: OCTMessageAbstract) -> String? {
        calls.append("author")
        return (row as NSObject).value(forKeyPath: "messageText.groupSenderPubkey") as? String
    }

    func forumTopicRowNamesItsAuthor(_ row: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        calls.append("named")
        return true
    }

    func forumTopicOffer(_ topic: OCTForumTopicHeld, topicId: String, chatId: String,
                         markingRow row: OCTMessageAbstract) -> OCTForumTopicOffer? {
        calls.append("offer")
        return realmManager.offerForumTopic(topic, topicId: topicId, groupId: chatId, markingRow: row)
    }
}
