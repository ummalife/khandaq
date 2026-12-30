// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 66 and 67): the mute of a topic on this device. Each topic
 but General has one of its own, with the times of a chat's mute and no sound. It is kept by its group, in a file that
 names no group, and in the record of the push extension under the group and the topic; leaving the group forgets it.
 It holds back the messages of its topic as the group's mute holds back those of every place, and a mention of us gets
 through both, but not in Khandaq Community; a mute for a time ends by itself at its time. Every member finds it in the
 menu of the screen of the topic and of its row in the list, and the row shows the bell off while it or the group's
 mute holds.

 The mutes the coordinator and the menus read are those of the app's store: what a test mutes there it lifts again.
 */
final class ForumTopicMuteTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let levelKey = "user-info/notification-level"
    private static let mentionsOnlyKey = "user-info/group-mentions-only"
    /// Our key in the groups of the tests.
    private static let ours = String(repeating: "A1", count: 32)
    /// A text that mentions us: our key with the handle of our name in the groups (GRP-38), "Tester" as the coordinator
    /// gives it.
    private static let mentionOfUs = GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: ours,
                                                                                                    handle: "Tester")])
        + "Salam @Tester"

    private let now = Date(timeIntervalSince1970: 1_796_000_000)
    private let timeFormatter = DateFormatter(type: .time)
    private let dateFormatter = DateFormatter(type: .relativeDate)
    private var keptLevel: Any?
    private var keptMentionsOnly: Any?
    private var directories: [URL] = []
    private var chatIds: [String] = []
    /// What a coordinator, a list or a screen reads, held by the test: they hold their managers weakly.
    private var kept: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        keptLevel = UserDefaults.standard.object(forKey: ForumTopicMuteTests.levelKey)
        keptMentionsOnly = UserDefaults.standard.object(forKey: ForumTopicMuteTests.mentionsOnlyKey)
        UserDefaults.standard.set(NotifyLevel.normal.rawValue, forKey: ForumTopicMuteTests.levelKey)
        UserDefaults.standard.removeObject(forKey: ForumTopicMuteTests.mentionsOnlyKey)
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        liftSharedMutes()
    }

    override func tearDown() {
        liftSharedMutes()
        kept = []
        for chatId in chatIds {
            ForumTopicScreens.groupGone(chatId)
        }
        chatIds = []
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        for (key, value) in [(ForumTopicMuteTests.levelKey, keptLevel),
                             (ForumTopicMuteTests.mentionsOnlyKey, keptMentionsOnly)] {
            if let value = value {
                UserDefaults.standard.set(value, forKey: key)
            } else {
                UserDefaults.standard.removeObject(forKey: key)
            }
        }
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - Where the mute of a topic is kept (rule 66)

    /// The mute of a topic is kept by its group, in the file of the profile, which names no group; the record of the
    /// push extension files it under the group and the topic, with no sound of its own. Unmuted, it keeps no record.
    func testTheMuteOfATopicIsKeptByItsGroupAndTheExtensionFindsItByGroupAndTopic() throws {
        let directory = makeDirectory()
        let store = makeStore(directory)
        let until = Int64(now.timeIntervalSince1970) + 3_600
        XCTAssertEqual(store.topicMutedUntil(groupKey: Bed.group, topic: Bed.lessons), 0)
        store.setTopicMutedUntil(until, groupKey: Bed.group, topic: Bed.lessons)
        store.setTopicMutedUntil(ChatMute.forever, groupKey: Bed.group, topic: Bed.news)
        store.setTopicMutedUntil(until, groupKey: Bed.otherGroup, topic: Bed.lessons)
        store.flush()

        let again = makeStore(directory)
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.group, topic: Bed.lessons), until)
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.group.lowercased(), topic: Bed.lessons), until,
                       "the key of a group depends on its case")
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.group, topic: Bed.news), ChatMute.forever)
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.group, topic: Bed.qa), 0)
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.otherGroup, topic: Bed.lessons), until)
        XCTAssertNil(again.storedMutedUntil(chatKey: Bed.group), "the mute of a topic muted its group")
        XCTAssertEqual(again.storedMutedUntils.sorted(), [until, until, ChatMute.forever],
                       "the clock of the screens does not know the mute of a topic")

        let record = ChatNotifications.pushRecord(store: again, soundSet: .paper)
        XCTAssertEqual(record.chat(Bed.group + "#" + Bed.lessons), PushNotifyRecord.Chat(mutedUntil: until, sound: nil))
        XCTAssertEqual(record.chat(Bed.group.lowercased() + "#" + Bed.lessons.uppercased())?.mutedUntil, until,
                       "the key of the record depends on its case")
        XCTAssertEqual(record.chat(Bed.group + "#" + Bed.news)?.mutedUntil, ChatMute.forever)
        XCTAssertEqual(record.chat(Bed.otherGroup + "#" + Bed.lessons)?.mutedUntil, until)
        XCTAssertNil(record.chat(Bed.group), "the record mutes the group")
        XCTAssertNil(record.chat(Bed.group + "#" + Bed.qa))
        XCTAssertEqual(record.chats.count, 3)
        let file = try String(contentsOf: directory.appendingPathComponent(AirLocalStore.fileName), encoding: .utf8)
        XCTAssertFalse(file.uppercased().contains(Bed.group), "the file names the group")
        XCTAssertFalse(file.uppercased().contains(Bed.otherGroup), "the file names the other group")

        again.setTopicMutedUntil(0, groupKey: Bed.group, topic: Bed.lessons)
        again.setTopicMutedUntil(0, groupKey: Bed.group, topic: Bed.news)
        XCTAssertEqual(again.topicMutedUntil(groupKey: Bed.group, topic: Bed.lessons), 0)
        XCTAssertEqual(Array(again.pushNotifyChats.keys),
                       [AirLocalStore.topicPushKey(groupKey: Bed.otherGroup, topic: Bed.lessons)])
        again.flush()
        let unmuted = try String(contentsOf: directory.appendingPathComponent(AirLocalStore.fileName), encoding: .utf8)
        XCTAssertFalse(unmuted.contains(AirLocalStore.hashedKey(Bed.group)),
                       "a group with no topic muted keeps a record")
        XCTAssertTrue(unmuted.contains(AirLocalStore.hashedKey(Bed.otherGroup)))
    }

    /// Leaving the group forgets the mutes of its topics with its own marks; another group keeps those of its topics.
    func testLeavingTheGroupForgetsTheMutesOfItsTopics() throws {
        let store = makeStore(makeDirectory())
        let bed = try makeBed("mute-leave")
        let chat: OCTChat = bed.chat
        let other = try bed.otherChat()
        chatIds += [chat.uniqueIdentifier, other.uniqueIdentifier]
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: chat, store: store)
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.news, of: chat, store: store)
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: other, store: store)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store), ChatMute.forever)

        ChatNotifications.forget(chat, store: store)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store), 0)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.news, of: chat, store: store), 0)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: other, store: store), ChatMute.forever,
                       "another group forgot the mute of its topic")
        XCTAssertEqual(Array(store.pushNotifyChats.keys),
                       [AirLocalStore.topicPushKey(groupKey: Bed.otherGroup, topic: Bed.lessons)])
        XCTAssertEqual(store.storedMutedUntils, [ChatMute.forever])
    }

    /// Only a topic of a group has a mute of its own: General's is the group's, and what is no topic's id is muted by
    /// nothing. A place is muted while its mute holds: a topic's own or the group's, General's and the feed's the
    /// group's. A mute for a time ends by itself at its time, and unmuting a topic leaves the group's mute as it is.
    func testOnlyATopicHasAMuteOfItsOwnAndAPlaceIsMutedWhileItsOrTheGroupsHolds() throws {
        let store = makeStore(makeDirectory())
        let bed = try makeBed("mute-places")
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        for odd in ["General", String(repeating: "0", count: 16), Bed.lessons.uppercased(), ""] {
            ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: odd, of: chat, store: store)
        }
        XCTAssertTrue(store.pushNotifyChats.isEmpty, "what is no topic's id was muted")

        let spots: [ForumTopicPlace] = [.general, .feed, .topic(Bed.lessons), .topic(Bed.news)]
        let until = Int64(now.timeIntervalSince1970) + 3_600
        ChatNotifications.setTopicMutedUntil(until, topic: Bed.lessons, of: chat, store: store)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store), until)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(nil, of: chat, store: store), 0,
                       "General has a mute of its own")
        XCTAssertFalse(ChatNotifications.isMuted(chat, now: now, store: store), "the mute of a topic muted the group")
        XCTAssertEqual(spots.map { ChatNotifications.isMuted($0, of: chat, now: now, store: store) },
                       [false, false, true, false])
        let end = Date(timeIntervalSince1970: TimeInterval(until))
        XCTAssertEqual(spots.map { ChatNotifications.isMuted($0, of: chat, now: end, store: store) },
                       [false, false, false, false], "a mute for a time did not end at its time")

        ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: nil, store: store)
        XCTAssertEqual(spots.map { ChatNotifications.isMuted($0, of: chat, now: now, store: store) },
                       [true, true, true, true], "the group's mute holds every place")
        ChatNotifications.setTopicMutedUntil(0, topic: Bed.lessons, of: chat, store: store)
        XCTAssertTrue(ChatNotifications.isMuted(.topic(Bed.lessons), of: chat, now: now, store: store),
                      "unmuting a topic lifted the group's mute")
    }

    // MARK: - What the mute of a topic holds back (rule 67)

    /// The mute of a topic holds back the messages of its topic, an event not taken that names it among them, and a
    /// reaction to ours there, and none of another place; the group's mute holds back those of every place. A mention
    /// of us gets through both, but not in Khandaq Community. A mute that ran out holds nothing back.
    func testTheMuteOfATopicHoldsBackItsMessagesAndAMentionGetsThroughButNotInCommunity() throws {
        let bed = try makeBed("mute-holds")
        try bed.knowTopics()
        let notifications = coordinator(bed)
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        let inLessons = try bed.store(try bed.text(Bed.memberA, Bed.t, Bed.topic(Bed.lessons, "A lesson")))
        let inNews = try bed.store(try bed.text(Bed.memberB, Bed.t + 1_000, Bed.topic(Bed.news, "A note")))
        let inGeneral = try bed.store(try bed.text(Bed.memberA, Bed.t + 2_000, "Of General"))
        let mention = try bed.store(try bed.text(Bed.memberB, Bed.t + 3_000,
                                                 Bed.topic(Bed.lessons, ForumTopicMuteTests.mentionOfUs)))
        let toUs = try bed.text(Bed.memberA, Bed.t + 4_000, Bed.topic(Bed.lessons, "Only to you"))
        toUs.groupPrivateMessage = true
        try bed.store(toUs)
        let notTaken = try bed.store(try bed.text(Bed.memberB, Bed.t + 5_000, TopicEvents.newNews(at: 1_798_106_000)))
        let ofOurs = try bed.text(Bed.memberA, Bed.t + 5_500, Bed.topic(Bed.lessons, "Ours"))
        ofOurs.groupSenderPeerId = 0
        try bed.store(ofOurs)
        XCTAssertTrue(ofOurs.isOutgoing())
        XCTAssertFalse(notifications.heldByMute(message: ofOurs))
        let rows = [inLessons, inNews, inGeneral, mention, toUs, notTaken]
        XCTAssertEqual(rows.map { notifications.notifiedPlace(of: $0) },
                       [.topic(Bed.lessons), .topic(Bed.news), .general, .topic(Bed.lessons), .general,
                        .topic(Bed.news)])
        XCTAssertEqual(rows.map { notifications.heldByMute(message: $0) }, [false, false, false, false, false, false])

        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: chat)
        XCTAssertEqual(rows.map { notifications.heldByMute(message: $0) }, [true, false, false, false, false, false],
                       "the mute of Lessons")
        XCTAssertFalse(notifications.tellsOf(message: inLessons), "a message of a muted topic tells of itself")
        XCTAssertTrue(notifications.tellsOf(message: inNews))
        XCTAssertTrue(notifications.tellsOf(message: mention), "the mute of its topic held back a mention of us")
        XCTAssertTrue(notifications.heldByMute(message: ofOurs),
                      "a reaction to ours in a muted topic was not held back")

        ChatNotifications.setTopicMutedUntil(Int64(Date().timeIntervalSince1970) + 3_600, topic: Bed.news, of: chat)
        XCTAssertEqual(rows.map { notifications.heldByMute(message: $0) }, [true, true, false, false, false, true],
                       "the mute of News for an hour")
        ChatNotifications.setTopicMutedUntil(Int64(Date().timeIntervalSince1970) - 1, topic: Bed.lessons, of: chat)
        ChatNotifications.setTopicMutedUntil(0, topic: Bed.news, of: chat)
        XCTAssertEqual(rows.map { notifications.heldByMute(message: $0) }, [false, false, false, false, false, false],
                       "a mute that ran out, and one lifted")

        ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: nil)
        XCTAssertEqual(rows.map { notifications.heldByMute(message: $0) }, [true, true, true, false, true, true],
                       "the group's mute")
        ChatNotifications.setMutedUntil(0, for: chat, groups: nil)

        let community = try communityWithTopics(bed)
        chatIds.append(community.uniqueIdentifier)
        let ofCommunity = try bed.store(try bed.text(Bed.memberA, Bed.t + 6_000,
                                                     Bed.topic(Bed.lessons, ForumTopicMuteTests.mentionOfUs)),
                                        in: community)
        XCTAssertEqual(notifications.notifiedPlace(of: ofCommunity), .topic(Bed.lessons))
        XCTAssertFalse(notifications.heldByMute(message: ofCommunity))
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: community)
        XCTAssertTrue(notifications.heldByMute(message: ofCommunity), "a mention got through in Khandaq Community")
    }

    // MARK: - The menus and the bell (rules 66 and 67)

    /// The items of the mute of a topic are a chat's without the sound, Unmute first while its mute holds. Each sets
    /// the topic's time and none of the group's, those of the sound do nothing, and Until a date and time opens its
    /// picker.
    func testTheMuteOfATopicOffersTheTimesOfAChatWithoutTheSound() throws {
        let times: [ChatMuteMenu.Entry] = [.duration(.hour), .duration(.eightHours), .duration(.twelveHours),
                                           .duration(.day), .duration(.threeDays), .untilDate, .forever]
        XCTAssertEqual(ChatMuteMenu.topicEntries(mutedUntil: 0, now: now), times)
        XCTAssertEqual(ChatMuteMenu.topicEntries(mutedUntil: ChatMute.until(.hour, now: now), now: now),
                       [.unmute] + times)
        XCTAssertEqual(ChatMuteMenu.topicEntries(mutedUntil: ChatMute.forever, now: now), [.unmute] + times)

        let store = makeStore(makeDirectory())
        let bed = try makeBed("mute-items")
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        var presented: [UIViewController] = []
        for duration in ChatMute.Duration.allCases {
            ChatMuteMenu.perform(.duration(duration), topic: Bed.lessons, of: chat, now: now, store: store) {
                presented.append($0)
            }
            XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store),
                           1_796_000_000 + duration.seconds)
        }
        ChatMuteMenu.perform(.forever, topic: Bed.lessons, of: chat, now: now, store: store) { presented.append($0) }
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store), ChatMute.forever)
        for sound in [ChatMuteMenu.Entry.chooseSound, .soundOff, .soundOn] {
            ChatMuteMenu.perform(sound, topic: Bed.lessons, of: chat, now: now, store: store) { presented.append($0) }
        }
        XCTAssertEqual(store.chatSound(chatKey: Bed.group), "", "an item of the sound of a topic set the group's")
        let changed = expectation(forNotification: .chatNotificationsDidChange, object: nil)
        ChatMuteMenu.perform(.unmute, topic: Bed.lessons, of: chat, now: now, store: store) { presented.append($0) }
        wait(for: [changed], timeout: 2)
        XCTAssertEqual(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat, store: store), 0)
        XCTAssertNil(store.storedMutedUntil(chatKey: Bed.group), "an item of a topic muted the group")
        XCTAssertTrue(presented.isEmpty)

        ChatMuteMenu.perform(.untilDate, topic: Bed.lessons, of: chat, now: now, store: store) { presented.append($0) }
        let navigation = try XCTUnwrap(presented.first as? UINavigationController)
        XCTAssertTrue(navigation.viewControllers.first is ChatMuteUntilController)
    }

    /// Mute notifications of a topic: none for General, nor in a group not known here to have topics. It shows how the
    /// topic's own mute stands, Unmute first while it holds, whatever the group's; an item of it mutes the topic.
    func testTheMenuOfATopicNamesItsOwnMuteAndAnItemOfItMutesTheTopic() throws {
        let bed = try makeBed("mute-menu")
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        XCTAssertNil(ChatMuteMenu.topicSubmenu(Bed.lessons, of: chat, groups: nil, present: { _ in }),
                     "a group not known to have topics")
        try bed.knowTopics()
        XCTAssertNil(ChatMuteMenu.topicSubmenu(nil, of: chat, groups: nil, present: { _ in }),
                     "General has a mute of its own")
        let menu = try XCTUnwrap(ChatMuteMenu.topicSubmenu(Bed.lessons, of: chat, groups: nil, present: { _ in }))
        XCTAssertEqual(menu.title, String(localized: "chat_notify_mute"))
        XCTAssertEqual(menu.identifier.rawValue, "topic.notify")
        XCTAssertEqual(menu.children.compactMap { ($0 as? UIAction)?.accessibilityIdentifier },
                       ["chat.notify.for.3600", "chat.notify.for.28800", "chat.notify.for.43200",
                        "chat.notify.for.86400", "chat.notify.for.259200", "chat.notify.until", "chat.notify.forever"])
        XCTAssertNil(menu.subtitle)

        ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: nil)
        let underTheGroup = try XCTUnwrap(ChatMuteMenu.topicSubmenu(Bed.lessons, of: chat, groups: nil,
                                                                    present: { _ in }))
        XCTAssertEqual((underTheGroup.children.first as? UIAction)?.accessibilityIdentifier, "chat.notify.for.3600",
                       "the group's mute gave the topic an Unmute")
        XCTAssertNil(underTheGroup.subtitle)
        ChatNotifications.setMutedUntil(0, for: chat, groups: nil)

        let hour = try XCTUnwrap(menu.children.first as? UIAction)
        XCTAssertTrue(ForumTopicMuteTests.run(hour), "an item of the mute of a topic cannot run")
        XCTAssertGreaterThan(ChatNotifications.topicMutedUntil(Bed.lessons, of: chat),
                             Int64(Date().timeIntervalSince1970))
        let muted = try XCTUnwrap(ChatMuteMenu.topicSubmenu(Bed.lessons, of: chat, groups: nil, present: { _ in }))
        XCTAssertEqual((muted.children.first as? UIAction)?.accessibilityIdentifier, "chat.notify.unmute")
        XCTAssertNotNil(muted.subtitle)
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: chat)
        let forever = try XCTUnwrap(ChatMuteMenu.topicSubmenu(Bed.lessons, of: chat, groups: nil, present: { _ in }))
        XCTAssertEqual(forever.subtitle, String(localized: "chat_notify_value_muted"))
    }

    /// The row of a topic offers its mute to every member, first, then what a manager is offered there; General's row
    /// offers none. The screen of a topic offers it in its menu, before Rename topic; General's screen does not. The
    /// row of a topic shows the bell off while its own mute or the group's holds, General's while the group's holds.
    func testTheRowAndTheScreenOfATopicOfferItsMuteAndTheRowShowsItsBell() throws {
        let bed = try makeBed("mute-row")
        try bed.knowTopics()
        let chat: OCTChat = bed.chat
        chatIds.append(chat.uniqueIdentifier)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        groups.selfRoles[chat.groupNumber] = .user
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: nil, title: "Lessons", stateAt: 1_798_106_300, closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000,
                                            icon: nil, title: "News", stateAt: 1_798_106_000, closed: false)
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: chat)
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let list = ForumTopicListController(theme: ThemeAppearance.resolvedTheme(), chat: chat,
                                            submanagerGroups: groups, submanagerObjects: objects)
        kept += [groups, objects, list]
        list.loadViewIfNeeded()
        let general = try XCTUnwrap(list.places.firstIndex(of: .general))
        let ofLessons = try XCTUnwrap(list.places.firstIndex(of: .topic(Bed.lessons)))

        XCTAssertNil(list.rowMenu(at: general), "General's row offers a mute of its own")
        XCTAssertEqual(ForumTopicMuteTests.names(list.rowMenu(at: ofLessons)?.children ?? []), ["menu topic.notify"],
                       "the row of a topic for a member")
        groups.selfRoles[chat.groupNumber] = .moderator
        XCTAssertEqual(ForumTopicMuteTests.names(list.rowMenu(at: ofLessons)?.children ?? []),
                       ["menu topic.notify", "forum.topic.rename", "forum.topic.close"], "the row of a topic we manage")

        let bells = { () -> [Bool] in
            let read = ForumTopicListController.rows(of: chat, groups: groups, objects: objects,
                                                     timeFormatter: self.timeFormatter,
                                                     dateFormatter: self.dateFormatter)
            return [ForumTopicPlace.general, .topic(Bed.lessons), .topic(Bed.news)].map { place in
                read.places.firstIndex(of: place).map { read.entries[$0].isMuted } ?? false
            }
        }
        XCTAssertEqual(bells(), [false, false, false])
        ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: Bed.lessons, of: chat)
        XCTAssertEqual(bells(), [false, true, false], "the mute of Lessons")
        ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: nil)
        XCTAssertEqual(bells(), [true, true, true], "the group's mute")
        ChatNotifications.setMutedUntil(0, for: chat, groups: nil)
        XCTAssertEqual(bells(), [false, true, false], "the group's mute lifted")

        let screen = try self.screen(of: .topic(Bed.lessons), on: bed, groups: groups)
        XCTAssertEqual(Array(ForumTopicMuteTests.names(screen.groupMoreEntries()).suffix(3)),
                       ["menu topic.notify", "forum.topic.rename", "forum.topic.close"], "the menu of a topic")
        let generalScreen = try self.screen(of: .general, on: bed, groups: groups)
        XCTAssertFalse(ForumTopicMuteTests.names(generalScreen.groupMoreEntries()).contains("menu topic.notify"),
                       "General's screen offers the mute of a topic")
        groups.selfRoles[chat.groupNumber] = .user
        XCTAssertEqual(ForumTopicMuteTests.names(screen.groupMoreEntries()).last, "menu topic.notify",
                       "the menu of a topic for a member")
    }

    // MARK: - Helpers

    /// The mutes of the app's store the tests set: the group's and its topics', and Lessons of Khandaq Community.
    private func liftSharedMutes() {
        AirLocalStore.shared.forgetChat(chatKey: Bed.group)
        AirLocalStore.shared.setTopicMutedUntil(0, groupKey: KhandaqCommunity.chatIdHex, topic: Bed.lessons)
    }

    private func makeDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("topic-mute-" + UUID().uuidString,
                                                                                isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        return url
    }

    private func makeStore(_ directory: URL) -> AirLocalStore {
        let store = AirLocalStore(sealing: SealingOfTheTest())
        store.attach(directory: directory)
        return store
    }

    /// The coordinator over the profile of `bed`, our key in its groups; kept until the test ends.
    private func coordinator(_ bed: ForumTopicBed) -> NotificationCoordinator {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let groups = OCTSubmanagerGroupsMock()
        let notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects)
        notifications.submanagerGroups = groups
        notifications.groupSelfIdentity = { _ in
            return (key: ForumTopicMuteTests.ours, name: "Tester")
        }
        kept += [objects, groups, notifications]
        settle(0.3)
        return notifications
    }

    /// Khandaq Community in the profile of `bed`, known to have topics.
    private func communityWithTopics(_ bed: ForumTopicBed) throws -> OCTChat {
        let community = try XCTUnwrap(bed.realmManager.getOrCreateGroupChat(withGroupNumber: 5,
                                                                             chatIdHex: KhandaqCommunity.chatIdHex,
                                                                             groupName: "Khandaq Community",
                                                                             privacyState: .public))
        let label = try XCTUnwrap(places.labelKey(of: community), "the label of a group")
        XCTAssertTrue(bed.realmManager.setNgcValue(community.uniqueIdentifier, forKey: label))
        places.readGroupsWithTopics(in: bed.realm)
        XCTAssertTrue(places.knowsTopics(ofChat: community.uniqueIdentifier))
        XCTAssertTrue(KhandaqCommunity.isCommunity(community))
        return community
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
        let delegate = QuietTopicScreen()
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: bed.chat,
                                         submanagerGroups: groups, submanagerObjects: objects,
                                         submanagerFriends: friends, submanagerChats: chats, submanagerUser: user,
                                         delegate: delegate, place: place)
        let navigation = UINavigationController(rootViewController: screen)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        // The stack first, so it goes before the managers its screens hold weakly.
        kept += [navigation, objects, friends, chats, user, delegate]
        return screen
    }

    /// The entries of a menu in words: a submenu by its identifier, an item by the identifier VoiceOver tests read.
    private static func names(_ entries: [UIMenuElement]) -> [String] {
        return entries.map { entry in
            if let menu = entry as? UIMenu {
                return "menu " + menu.identifier.rawValue
            }
            return (entry as? UIAction)?.accessibilityIdentifier ?? "?"
        }
    }

    /// Runs what `action` does, as a choice of it in its menu.
    private static func run(_ action: UIAction) -> Bool {
        let selector = NSSelectorFromString("performWithSender:target:")
        guard action.responds(to: selector) else {
            return false
        }
        action.perform(selector, with: nil, with: nil)
        return true
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

/// Keeps the sealed part as it is, so that a test needs no keychain.
private struct SealingOfTheTest: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}

/// A delegate of the screen of a group that does nothing.
private final class QuietTopicScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
