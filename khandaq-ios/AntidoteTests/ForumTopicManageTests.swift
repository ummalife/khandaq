// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6, 19, 20, 54, 55 and 62, decision 9): who manages the topics of a
 group, the id of a topic we open, the title and the icon the sheet takes, the event each change writes and sends as a
 text of ours, where New topic, Rename topic, and Close topic or Reopen topic stand, and that our own event wakes
 nobody. A founder and a moderator manage while they are online in the group; a member and an observer do not.
 */
final class ForumTopicManageTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed
    private static let nowS: UInt64 = 1_798_106_400
    private static let books = "\u{1F4DA}"

    private var kept: [AnyObject] = []
    private var chatIds: [String] = []
    private var savedKeys: (() -> [String])?

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        chatIds.forEach { ForumTopicScreens.groupGone($0) }
        chatIds = []
        // What the test made goes before its profile, which the case removes.
        kept = []
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        ForumTopicScreens.heldChanged(groupId: nil)
        super.tearDown()
    }

    // MARK: - Who manages (rules 19 and 55)

    /// A founder and a moderator online in the group manage its topics, up to 100 of them; a member, an observer, a
    /// group not connected here, one toxcore does not run and no toxcore do not.
    func testAFounderAndAModeratorOnlineInTheGroupManageItsTopics() throws {
        let roles: [OCTToxGroupRole] = [.founder, .moderator, .user, .observer]
        XCTAssertEqual(roles.map { ForumTopicManage.manages(connected: true, role: $0) }, [true, true, false, false])
        XCTAssertEqual(roles.map { ForumTopicManage.manages(connected: false, role: $0) }, [false, false, false, false])

        let (bed, groups) = try manageBed("manages")
        let chat: OCTChat = bed.chat
        XCTAssertTrue(ForumTopicManage.weManage(chat, groups: groups), "a moderator online")
        groups.connectingGroups.insert(chat.groupNumber)
        XCTAssertFalse(ForumTopicManage.weManage(chat, groups: groups), "a group not connected here")
        groups.connectingGroups.remove(chat.groupNumber)
        groups.selfRoles[chat.groupNumber] = .user
        XCTAssertFalse(ForumTopicManage.weManage(chat, groups: groups), "a member")
        groups.selfRoles[chat.groupNumber] = .observer
        XCTAssertFalse(ForumTopicManage.weManage(chat, groups: groups), "an observer")
        groups.selfRoles[chat.groupNumber] = .founder
        XCTAssertTrue(ForumTopicManage.weManage(chat, groups: groups), "the founder online")
        XCTAssertFalse(ForumTopicManage.weManage(chat, groups: nil), "no toxcore")
        let realm: RLMRealm = bed.realm
        realm.beginWriteTransaction()
        chat.groupNumber = -1
        try realm.commitWriteTransaction()
        XCTAssertFalse(ForumTopicManage.weManage(chat, groups: groups), "a group toxcore does not run")

        XCTAssertTrue(ForumTopicManage.opensMore(0))
        XCTAssertTrue(ForumTopicManage.opensMore(99))
        XCTAssertFalse(ForumTopicManage.opensMore(100))
    }

    // MARK: - What a change writes (12.1, rules 6 and 20)

    /// 12.1: the id of a topic we open is 8 bytes at random, never all zero, and none of those held.
    func testANewTopicTakesAnIdAtRandomNeverAllZeroNorOneHeld() {
        var random = ScriptedRandom([0, 0x91af_a260_d515_9acd, 0x0123_4567_89ab_cdef])
        XCTAssertEqual(ForumTopicManage.newId(held: [Bed.lessons], using: &random), "0123456789abcdef")
        XCTAssertEqual(random.drawn, 3)
    }

    /// Rule 6: a title is what was typed without the white space around it, 1 to 128 bytes, no control character.
    func testATitleIsWhatWasTypedWithoutTheWhiteSpaceAroundIt() {
        XCTAssertEqual(ForumTopicManage.title("  Lessons \n"), "Lessons")
        XCTAssertNil(ForumTopicManage.title(nil))
        XCTAssertNil(ForumTopicManage.title(""))
        XCTAssertNil(ForumTopicManage.title(" \t "))
        XCTAssertNil(ForumTopicManage.title("Les\u{7}sons"))
        let most = String(repeating: "\u{436}", count: 64)
        XCTAssertEqual(ForumTopicManage.title(most), most)
        XCTAssertNil(ForumTopicManage.title(most + "a"))
    }

    /// Rules 6 and 20: the event of each change, its sentence in the writer's words where every client reads them and
    /// in English in any other language, its at now for new and past what is held for the others; close and open say
    /// the title held, Unnamed topic with none.
    func testAnEventSaysItsTopicInTheWritersWordsWithTheAtOfRule20() throws {
        let now = Self.nowS
        let opened = try XCTUnwrap(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpNew,
                                                              icon: Self.books, title: "Lessons", held: nil, now: now,
                                                              language: "en"))
        XCTAssertEqual(opened, "[KQ|tc|\(Bed.lessons)|new|\(now)|\(Self.books)|TGVzc29ucw]\nNew topic: «Lessons»")
        let read = try XCTUnwrap(OCTForumTopicRules.readEvent(opened).event)
        XCTAssertEqual(read.icon, Self.books)
        XCTAssertEqual(read.title, "Lessons")

        let held = try TopicEvents.appTopic(openedAt: now, opener: Bed.memberB, namedAt: now + 50, icon: Self.books,
                                            title: "Lessons", stateAt: now + 70, closed: false)
        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpClose, icon: "", title: nil,
                                                  held: held, now: now, language: "en"),
                       "[KQ|tc|\(Bed.lessons)|close|\(now + 71)||]\nTopic closed: «Lessons»")
        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpEdit, icon: "",
                                                  title: "Rules", held: held, now: now, language: "en"),
                       "[KQ|tc|\(Bed.lessons)|edit|\(now + 51)||UnVsZXM]\nTopic renamed: «Rules»")
        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpOpen, icon: "", title: nil,
                                                  held: held, now: now + 200, language: "en"),
                       "[KQ|tc|\(Bed.lessons)|open|\(now + 200)||]\nTopic reopened: «Lessons»")
        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpOpen, icon: "", title: nil,
                                                  held: nil, now: now, language: "en"),
                       "[KQ|tc|\(Bed.lessons)|open|\(now)||]\nTopic reopened: «Unnamed topic»")

        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpNew, icon: "",
                                                  title: "Lessons", held: nil, now: now, language: "ru"),
                       "[KQ|tc|\(Bed.lessons)|new|\(now)||TGVzc29ucw]\nНовая тема: «Lessons»", "the writer's own words")
        XCTAssertEqual(ForumTopicManage.eventText(topic: Bed.lessons, op: kOCTForumTopicOpNew, icon: "",
                                                  title: "Lessons", held: nil, now: now, language: "de"),
                       "[KQ|tc|\(Bed.lessons)|new|\(now)||TGVzc29ucw]\nNew topic: «Lessons»",
                       "English where not every client reads the writer's words")
    }

    // MARK: - The sheet (rule 54, decision 9)

    /// The sheet takes a title within 128 bytes and one emoji that 12.3 takes for an icon, from the app's list; No
    /// icon, shown while there is one, takes it off; Create is on while the field holds a title, and hands over the
    /// title and the icon chosen, once.
    func testTheSheetTakesATitleAndOneEmojiThatIsAnIcon() {
        var done: [String] = []
        let sheet = ForumTopicManageSheet(renames: false, title: nil, icon: "") { title, icon in
            done.append(title + "|" + icon)
        }
        kept.append(sheet)
        sheet.loadViewIfNeeded()
        XCTAssertEqual(sheet.verbButton.accessibilityLabel, String(localized: "air_create"))
        XCTAssertEqual(sheet.line.maxBytes, 128)
        XCTAssertFalse(sheet.verbButton.isEnabled, "Create with no title")
        XCTAssertTrue(sheet.noIconRow.isHidden, "No icon while there is none")
        Self.type(" \t ", in: sheet)
        XCTAssertFalse(sheet.verbButton.isEnabled, "Create with white space alone")
        Self.type("  Lessons ", in: sheet)
        XCTAssertTrue(sheet.verbButton.isEnabled, "Create with a title")

        // The app's list of emoji: one that is an icon closes it and is handed over, once; any other is passed over.
        var picked: [String] = []
        let list = ForumTopicIconSheet { picked.append($0) }
        kept.append(list)
        list.pick("ab")
        XCTAssertEqual(picked, [], "what is no icon was taken")
        list.pick(Self.books)
        list.pick("\u{1F4D6}")
        XCTAssertEqual(picked, [Self.books], "the icon was not taken once")

        sheet.choose(icon: Self.books)
        XCTAssertEqual(sheet.icon, Self.books)
        XCTAssertEqual(sheet.iconRow.valueLabel.text, Self.books, "the row Icon does not show the icon")
        XCTAssertFalse(sheet.noIconRow.isHidden, "no No icon while there is one")
        sheet.noIconRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(sheet.icon, "", "No icon did not take it off")
        XCTAssertTrue(sheet.noIconRow.isHidden)
        XCTAssertTrue(sheet.iconRow.valueLabel.isHidden)

        sheet.choose(icon: Self.books)
        sheet.verbButton.sendActions(for: .touchUpInside)
        sheet.verbButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(done, ["Lessons|" + Self.books], "Create did not hand over the title and the icon once")
    }

    // MARK: - New topic (rules 19, 54 and 55)

    /// New topic stands first in the menu of the list while we manage the topics of the group and fewer than 100 are
    /// held; a member, a group not connected here and 100 topics held get Show as messages alone.
    func testNewTopicIsInTheMenuOfTheListWhileWeManageAndFewerThan100AreHeld() throws {
        let (bed, groups) = try manageBed("new-topic")
        try hold(in: bed.chat, groups)
        let chat: OCTChat = bed.chat
        let list = makeList(bed, groups)
        XCTAssertEqual(Self.identifiers(list.menuEntries()), ["forum.topics.new", "forum.topics.show.as.messages"])
        let new = try XCTUnwrap(list.menuEntries().first as? UIAction)
        XCTAssertEqual(new.title, String(localized: "air_forum_topic_new"))

        groups.selfRoles[chat.groupNumber] = .user
        XCTAssertEqual(Self.identifiers(list.menuEntries()), ["forum.topics.show.as.messages"], "a member")
        groups.selfRoles[chat.groupNumber] = .founder
        groups.connectingGroups.insert(chat.groupNumber)
        XCTAssertEqual(Self.identifiers(list.menuEntries()), ["forum.topics.show.as.messages"], "not connected")
        groups.connectingGroups.remove(chat.groupNumber)

        var hundred: [String: OCTForumTopicHeld] = [:]
        for index in 1...100 {
            hundred[String(format: "%016llx", UInt64(index))] = try Self.topic("T\(index)", closed: false)
        }
        groups.setForumTopicsHeld(hundred, in: chat)
        XCTAssertEqual(Self.identifiers(list.menuEntries()), ["forum.topics.show.as.messages"], "at 100 topics held")
        hundred.removeValue(forKey: String(format: "%016llx", UInt64(100)))
        groups.setForumTopicsHeld(hundred, in: chat)
        XCTAssertEqual(Self.identifiers(list.menuEntries()), ["forum.topics.new", "forum.topics.show.as.messages"],
                       "at 99 topics held")
    }

    /// Create sends the event new of a topic of a new id, with the title and the icon chosen and its at now, as one
    /// text of ours, and hands the id over for the topic to open; while we no longer manage, and at 100 topics held, it
    /// sends nothing and opens nothing.
    func testCreateSendsTheEventOfANewTopicAsATextOfOursAndOpensIt() throws {
        let (bed, groups) = try manageBed("create")
        try hold(in: bed.chat, groups)
        let chat: OCTChat = bed.chat
        let presenter = Presenter()
        kept.append(presenter)
        var opened: [String] = []
        let before = UInt64(Date().timeIntervalSince1970)
        ForumTopicManage.askNew(on: presenter, chat: chat, groups: groups) { opened.append($0) }
        let sheet = try XCTUnwrap(presenter.shown.last as? ForumTopicManageSheet, "no sheet of New topic")
        sheet.loadViewIfNeeded()
        XCTAssertFalse(sheet.renames)
        XCTAssertEqual(sheet.line.text, "")
        XCTAssertEqual(sheet.icon, "")
        Self.type("Rules", in: sheet)
        sheet.choose(icon: Self.books)
        sheet.verbButton.sendActions(for: .touchUpInside)
        let after = UInt64(Date().timeIntervalSince1970)

        let topicId = try XCTUnwrap(opened.first, "the new topic was not handed over to open")
        XCTAssertEqual(opened.count, 1)
        XCTAssertTrue(OCTForumTopicRules.isTopicId(topicId))
        XCTAssertFalse([Bed.lessons, Bed.news].contains(topicId), "the id of a topic held")
        XCTAssertEqual(groups.texts.count, 1, "the event did not go as one text of ours")
        XCTAssertEqual(groups.texts.first?.map { $0.count }, [1], "the event went in more than one part")
        let text = try XCTUnwrap(groups.texts.first?.first?.first)
        let event = try XCTUnwrap(OCTForumTopicRules.readEvent(text).event, "what went is no event")
        XCTAssertEqual(event.op, kOCTForumTopicOpNew)
        XCTAssertEqual(event.topic, topicId)
        XCTAssertEqual(event.icon, Self.books)
        XCTAssertEqual(event.title, "Rules")
        XCTAssertTrue((before...after).contains(event.at), "a new topic is not opened now")
        XCTAssertEqual(text, ForumTopicManage.eventText(topic: topicId, op: kOCTForumTopicOpNew, icon: Self.books,
                                                        title: "Rules", held: nil, now: event.at))

        // A member now, as toxcore says: Create sends nothing and opens nothing.
        groups.selfRoles[chat.groupNumber] = .user
        try create("Notes", on: presenter, in: chat, groups: groups) { opened.append($0) }
        // 100 topics held: Create sends nothing and opens nothing.
        groups.selfRoles[chat.groupNumber] = .moderator
        var hundred: [String: OCTForumTopicHeld] = [:]
        for index in 1...100 {
            hundred[String(format: "%016llx", UInt64(index))] = try Self.topic("T\(index)", closed: false)
        }
        groups.setForumTopicsHeld(hundred, in: chat)
        try create("Notes", on: presenter, in: chat, groups: groups) { opened.append($0) }
        XCTAssertEqual(opened.count, 1, "a topic opened that went nowhere")
        XCTAssertEqual(groups.texts.count, 1, "an event went while we may not open a topic")
    }

    // MARK: - Rename topic, Close topic, Reopen topic (rules 54 and 55, decision 9)

    /// Rename opens with the title held and with the icon held, one of up to 64 bytes from another client too, and Save
    /// writes the event edit with the icon kept; an icon held that 12.3 takes for none is not offered.
    func testARenameKeepsTheIconHeldOfUpTo64Bytes() throws {
        let (bed, groups) = try manageBed("rename")
        let chat: OCTChat = bed.chat
        let wide = String(repeating: "\u{1F600}", count: 16)
        XCTAssertEqual(wide.utf8.count, 64)
        XCTAssertTrue(OCTForumTopicRules.iconOk(wide))
        let namedAt: UInt64 = 4_000_000_000
        let lessons = try TopicEvents.appTopic(openedAt: Self.nowS, opener: Bed.memberA, namedAt: namedAt, icon: wide,
                                               title: "Lessons", stateAt: Self.nowS, closed: false)
        groups.setForumTopicsHeld([Bed.lessons: lessons], in: chat)
        let presenter = Presenter()
        kept.append(presenter)

        ForumTopicManage.askRename(Bed.lessons, on: presenter, chat: chat, groups: groups)
        let sheet = try XCTUnwrap(presenter.shown.last as? ForumTopicManageSheet, "no sheet of Rename topic")
        sheet.loadViewIfNeeded()
        XCTAssertTrue(sheet.renames)
        XCTAssertEqual(sheet.verbButton.accessibilityLabel, String(localized: "message_edit_save"))
        XCTAssertEqual(sheet.line.text, "Lessons", "the title held")
        XCTAssertTrue(sheet.verbButton.isEnabled)
        XCTAssertEqual(sheet.icon, wide, "the icon held was not kept")
        Self.type("Rules", in: sheet)
        sheet.verbButton.sendActions(for: .touchUpInside)

        let text = try XCTUnwrap(groups.texts.last?.first?.first, "Save sent nothing")
        let event = try XCTUnwrap(OCTForumTopicRules.readEvent(text).event)
        XCTAssertEqual(event.op, kOCTForumTopicOpEdit)
        XCTAssertEqual(event.topic, Bed.lessons)
        XCTAssertEqual(event.icon, wide, "the rename did not keep the icon held")
        XCTAssertEqual(event.title, "Rules")
        XCTAssertEqual(event.at, namedAt + 1, "rule 20: past the name held")

        let odd = try TopicEvents.appTopic(openedAt: Self.nowS, opener: Bed.memberA, namedAt: Self.nowS,
                                           icon: wide + "\u{1F600}", title: "Lessons", stateAt: Self.nowS,
                                           closed: false)
        groups.setForumTopicsHeld([Bed.lessons: odd], in: chat)
        ForumTopicManage.askRename(Bed.lessons, on: presenter, chat: chat, groups: groups)
        let again = try XCTUnwrap(presenter.shown.last as? ForumTopicManageSheet)
        XCTAssertEqual(again.icon, "", "an icon of 68 bytes was offered")
    }

    /// The row of a topic in the list, on a long press, and the menu of the screen of a topic offer Rename topic, and
    /// Close topic or Reopen topic as the topic is held, while we manage the topics of the group; General's row and
    /// screen get none, and a member none of them (the mute of a topic is every member's, ForumTopicMuteTests). Close
    /// and Reopen send the event of the state, past the state held.
    func testRenameCloseAndReopenAreInTheMenuOfATopicAndOfItsRowWhileWeManage() throws {
        let (bed, groups) = try manageBed("menus")
        try hold(in: bed.chat, groups)
        let chat: OCTChat = bed.chat
        let list = makeList(bed, groups)
        list.loadViewIfNeeded()
        let general = try XCTUnwrap(list.places.firstIndex(of: .general))
        let lessons = try XCTUnwrap(list.places.firstIndex(of: .topic(Bed.lessons)))
        let news = try XCTUnwrap(list.places.firstIndex(of: .topic(Bed.news)))

        XCTAssertNil(list.rowMenu(at: general), "General's row has a menu")
        XCTAssertEqual(Self.identifiers(list.rowMenu(at: lessons)?.children ?? []),
                       ["forum.topic.rename", "forum.topic.close"])
        XCTAssertEqual((list.rowMenu(at: lessons)?.children ?? []).compactMap { ($0 as? UIAction)?.title },
                       [String(localized: "air_forum_topic_rename"), String(localized: "air_forum_topic_close")])
        XCTAssertEqual(Self.identifiers(list.rowMenu(at: news)?.children ?? []),
                       ["forum.topic.rename", "forum.topic.reopen"], "News is held closed")
        XCTAssertEqual((list.rowMenu(at: news)?.children.last as? UIAction)?.title,
                       String(localized: "air_forum_topic_reopen"))
        let table = UITableView()
        XCTAssertNotNil(list.tableView(table, contextMenuConfigurationForRowAt: IndexPath(row: lessons, section: 0),
                                       point: .zero), "no long press on a topic's row")
        XCTAssertNil(list.tableView(table, contextMenuConfigurationForRowAt: IndexPath(row: general, section: 0),
                                    point: .zero), "a long press on General's row")

        let close = try XCTUnwrap(list.rowMenu(at: lessons)?.children.last as? UIAction)
        XCTAssertTrue(Self.run(close), "Close topic cannot run")
        let reopen = try XCTUnwrap(list.rowMenu(at: news)?.children.last as? UIAction)
        XCTAssertTrue(Self.run(reopen), "Reopen topic cannot run")
        let events = try groups.texts.map { try XCTUnwrap(OCTForumTopicRules.readEvent($0.first?.first).event) }
        XCTAssertEqual(events.map { $0.op }, [kOCTForumTopicOpClose, kOCTForumTopicOpOpen])
        XCTAssertEqual(events.map { $0.topic }, [Bed.lessons, Bed.news])
        XCTAssertGreaterThan(events[0].at, 1_798_106_300, "rule 20: past the state held")
        XCTAssertGreaterThan(events[1].at, 1_798_106_500, "rule 20: past the state held")

        let screen = try self.screen(of: .topic(Bed.lessons), on: bed, groups: groups)
        XCTAssertEqual(Array(Self.identifiers(screen.groupMoreEntries()).suffix(2)),
                       ["forum.topic.rename", "forum.topic.close"], "the menu of a topic")
        let generalScreen = try self.screen(of: .general, on: bed, groups: groups)
        XCTAssertFalse(Self.identifiers(generalScreen.groupMoreEntries()).contains("forum.topic.rename"),
                       "General's screen offers Rename topic")

        groups.selfRoles[chat.groupNumber] = .user
        XCTAssertEqual(Self.identifiers(list.rowMenu(at: lessons)?.children ?? []), [],
                       "a member has the items of a manager on a topic's row")
        XCTAssertFalse(Self.identifiers(screen.groupMoreEntries()).contains("forum.topic.rename"),
                       "a member is offered Rename topic")
    }

    // MARK: - Our own event wakes nobody (rule 62)

    /// Rule 62: our own event wakes nobody, whether toxcore took it or it waits for the group; a text of ours still
    /// wakes the members away, in its order.
    func testOurOwnEventWakesNobody() throws {
        let cls: AnyClass = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: AnyClass.self)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        kept.append(impl)
        let wakes = try GroupWakes()
        defer {
            wakes.remove()
        }
        let wentSelector = NSSelectorFromString("wakeAwayContactsForGroupTextWithMessageId:text:groupNumber:")
        let waitsSelector = NSSelectorFromString("wakeAwayContactsForWaitingGroupText:groupNumber:")
        typealias Went = @convention(c) (AnyObject, Selector, UInt32, NSString, UInt32) -> Void
        typealias Waits = @convention(c) (AnyObject, Selector, NSString, UInt32) -> Void
        let went = unsafeBitCast(try XCTUnwrap(class_getMethodImplementation(cls, wentSelector)), to: Went.self)
        let waits = unsafeBitCast(try XCTUnwrap(class_getMethodImplementation(cls, waitsSelector)), to: Waits.self)

        let event = TopicEvents.newLessons() as NSString
        went(impl, wentSelector, 7, event, 3)
        waits(impl, waitsSelector, event, 3)
        went(impl, wentSelector, 8, "Hello" as NSString, 3)
        waits(impl, waitsSelector, "Hello again" as NSString, 3)
        runMainLoop(seconds: 10) {
            wakes.count >= 2
        }
        // A wake that might still come after them.
        runMainLoop(seconds: 0.3) {
            false
        }
        XCTAssertEqual(wakes.count, 2, "our own event woke the members away")
        XCTAssertFalse(wakes.bodies.contains { $0.contains("Lessons") }, "a wake said our event")
    }

    // MARK: - Where the list opens what Create made (wiring)

    /// The list opens the topic Create made over itself, as its row opens it.
    func testTheListOpensTheTopicCreateMadeAsItsRowOpensIt() throws {
        let source = try ForumTopicWiringTests.source("Antidote/ForumTopicListController.swift")
        let body = try Self.body(of: "func askNewTopic() {", in: source)
        try ForumTopicWiringTests.assertInOrder(body, [
            "ForumTopicManage.askNew(on: self, chat: chat, groups: submanagerGroups)",
            "self.delegate?.forumTopicList(self, didOpen: .topic(topicId))",
        ])
    }

    // MARK: - Helpers

    /// A profile of the test's own with the group, which knows it has topics, over the groups of the mock profile, our
    /// role a moderator's, online in the group.
    private func manageBed(_ name: String) throws -> (ForumTopicBed, ManageGroups) {
        let bed = try makeBed(name)
        try bed.knowTopics()
        let groups = ManageGroups()
        groups.realm = bed.realm
        groups.selfRoles[bed.chat.groupNumber] = .moderator
        kept.append(groups)
        chatIds.append(bed.chat.uniqueIdentifier)
        return (bed, groups)
    }

    /// The topics the group holds: Lessons, open since 1798106300; News, closed since 1798106500.
    private func hold(in chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) throws {
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: Self.books, title: "Lessons", stateAt: 1_798_106_300,
                                               closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000,
                                            icon: nil, title: "News", stateAt: 1_798_106_500, closed: true)
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: chat)
    }

    private static func topic(_ title: String, closed: Bool) throws -> OCTForumTopicHeld {
        return try TopicEvents.appTopic(openedAt: nowS, opener: Bed.memberA, namedAt: nowS, icon: nil, title: title,
                                        stateAt: nowS, closed: closed)
    }

    /// The list of the topics of the group of `bed`, its view not loaded; the test keeps it.
    private func makeList(_ bed: ForumTopicBed, _ groups: OCTSubmanagerGroupsMock) -> ForumTopicListController {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let list = ForumTopicListController(theme: ThemeAppearance.resolvedTheme(), chat: bed.chat,
                                            submanagerGroups: groups, submanagerObjects: objects)
        kept += [objects, list]
        return list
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
        let delegate = QuietManageScreen()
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

    /// The sheet of New topic over `presenter`, `title` typed and Create pressed.
    private func create(_ title: String, on presenter: Presenter, in chat: OCTChat, groups: OCTSubmanagerGroups,
                        opened: @escaping (String) -> Void) throws {
        ForumTopicManage.askNew(on: presenter, chat: chat, groups: groups, opened: opened)
        let sheet = try XCTUnwrap(presenter.shown.last as? ForumTopicManageSheet)
        sheet.loadViewIfNeeded()
        Self.type(title, in: sheet)
        sheet.verbButton.sendActions(for: .touchUpInside)
    }

    /// `text` in the field of the sheet, as typed.
    private static func type(_ text: String, in sheet: ForumTopicManageSheet) {
        sheet.line.text = text
        sheet.line.field.sendActions(for: .editingChanged)
    }

    private static func identifiers(_ entries: [UIMenuElement]) -> [String] {
        return entries.compactMap { ($0 as? UIAction)?.accessibilityIdentifier }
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

    /// The body of the function of `signature` in `source`, to its closing brace at the depth of a member.
    private static func body(of signature: String, in source: String) throws -> String {
        let start = try XCTUnwrap(source.range(of: signature), signature)
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound ..< source.endIndex), signature)
        return String(source[start.upperBound ..< end.lowerBound])
    }

    private func runMainLoop(seconds: TimeInterval, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// The groups of the mock profile with the messages of each text handed over, its parts as they went.
private final class ManageGroups: OCTSubmanagerGroupsMock {
    private(set) var texts: [[[String]]] = []

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        successBlock?([])
    }
}

/// A screen that keeps what it was to present, in order, and presents nothing.
private final class Presenter: UIViewController {
    private(set) var shown: [UIViewController] = []

    override func present(_ viewControllerToPresent: UIViewController, animated flag: Bool,
                          completion: (() -> Void)? = nil) {
        shown.append(viewControllerToPresent)
        completion?()
    }
}

/// Draws the numbers it was given, in order; past them, one no test holds.
private struct ScriptedRandom: RandomNumberGenerator {
    private let values: [UInt64]
    private(set) var drawn = 0

    init(_ values: [UInt64]) {
        self.values = values
    }

    mutating func next() -> UInt64 {
        defer {
            drawn += 1
        }
        return drawn < values.count ? values[drawn] : 0xfedc_ba98_7654_3210
    }
}

/// The wakes the groups submanager asks for of the members away of a group, by the words of each; the method of the
/// app's class answers the test until remove(), and nobody is woken.
private final class GroupWakes {
    private let lock = NSLock()
    private var said: [String] = []
    private let method: Method
    private let original: IMP

    init() throws {
        let cls: AnyClass = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: AnyClass.self)
        method = try XCTUnwrap(class_getInstanceMethod(cls, NSSelectorFromString(
            "wakeAwayContactsInGroupNumber:kind:body:extraFields:mentionedKeys:eventKeyBlock:")), "no wake of a group")
        original = method_getImplementation(method) // before the closure below takes self
        typealias Wake = @convention(block) (AnyObject, UInt32, NSString, NSString?, NSDictionary?, NSArray?,
                                             AnyObject?) -> Void
        let wake: Wake = { [weak self] _, _, _, body, _, _, _ in
            self?.note(body.map { String($0) } ?? "")
        }
        _ = method_setImplementation(method, imp_implementationWithBlock(wake))
    }

    var count: Int {
        lock.lock()
        defer {
            lock.unlock()
        }
        return said.count
    }

    var bodies: [String] {
        lock.lock()
        defer {
            lock.unlock()
        }
        return said
    }

    func remove() {
        method_setImplementation(method, original)
    }

    private func note(_ words: String) {
        lock.lock()
        said.append(words)
        lock.unlock()
    }
}

private final class QuietManageScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
