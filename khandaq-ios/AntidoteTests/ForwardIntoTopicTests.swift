// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8, docs/DESIGN-group-topics.md 12.15 decision 6): Forward and
/// Share into a group with topics, as Android's ForwardIntoTopicTest has them. A tap on such a group in the picker of a
/// forward or a share asks for its place in a sheet: General first, then its topics in the order of the list of its
/// topics; a topic closed to us is dimmed and takes nothing. The place chosen goes with the mark of the group, and its
/// row says it under its title. Before, a tap marked the group at once, and what went stood in General.
final class ForwardIntoTopicTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    /// The chats of the picker tests: two groups with topics, one without, and a person.
    private static let circleId = "group-circle"
    private static let studyId = "group-study"
    private static let familyId = "group-family"
    private static let neighbourId = "person-neighbour"
    /// Topics of the picker tests: Fiqh, and News.
    private static let fiqh = "91afa260d5159acd"
    private static let news = "0a1b2c3d4e5f6071"
    private static let general = String(localized: "air_forum_topic_general")
    private static let closed = String(localized: "air_forum_topic_closed")

    private var chatIds: [String] = []
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var savedKeys: (() -> [String])?

    override func setUpWithError() throws {
        try super.setUpWithError()
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        savedKeys = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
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

    // MARK: - The picker (section 8)

    /// A tap on a group with topics asks for its place and marks nothing; the place chosen marks it, goes with its mark
    /// and stands under its title. A group without topics and a person are marked at once, as before. A tap on the
    /// group marked takes its mark and its place away; a place chosen again changes its place, not its turn; a group
    /// gone takes its place with it.
    func testATapOnAGroupWithTopicsAsksForItsPlaceWhichGoesWithItsMark() {
        let circle = Self.group(Self.circleId, "Circle")
        let study = Self.group(Self.studyId, "Study")
        let family = Self.group(Self.familyId, "Family")
        let neighbour = Self.person(Self.neighbourId, "Neighbour")
        var choice = Self.withTopics([circle, study, family, neighbour])

        XCTAssertEqual(choice.tap(circle), .place)
        XCTAssertTrue(choice.chosen.isEmpty, "a group was marked before its place was chosen")
        XCTAssertEqual(choice.tap(family), .marked)
        XCTAssertEqual(choice.tap(neighbour), .marked)
        XCTAssertEqual(choice.mark(circle, in: .topic(Self.fiqh), titled: "Fiqh"), .marked)
        XCTAssertEqual(choice.mark(study, in: .general, titled: Self.general), .marked)

        let marked = choice.marked
        XCTAssertEqual(marked.map { $0.id }, [Self.familyId, Self.neighbourId, Self.circleId, Self.studyId])
        XCTAssertEqual(marked.map { $0.place }, [nil, nil, .topic(Self.fiqh), .general])
        XCTAssertEqual(marked.map { $0.placeTitle }, [nil, nil, "Fiqh", Self.general])
        XCTAssertEqual([Self.circleId, Self.studyId, Self.familyId].map { choice.placeTitle(of: $0) },
                       ["Fiqh", Self.general, nil], "the row of a group marked says its place")

        XCTAssertEqual(choice.tap(circle), .unmarked)
        XCTAssertNil(choice.placeTitle(of: Self.circleId), "a mark taken away kept its place")
        XCTAssertEqual(choice.marked.map { $0.id }, [Self.familyId, Self.neighbourId, Self.studyId])
        XCTAssertEqual(choice.tap(circle), .place, "chosen again, it asks again")
        XCTAssertEqual(choice.mark(circle, in: .topic(Self.news), titled: "News"), .marked)
        XCTAssertEqual(choice.mark(study, in: .topic(Self.fiqh), titled: "Fiqh"), .marked)
        XCTAssertEqual(choice.marked.map { $0.id }, [Self.familyId, Self.neighbourId, Self.studyId, Self.circleId],
                       "a place chosen again changed the turn of its group")
        XCTAssertEqual(choice.marked.map { $0.place }, [nil, nil, .topic(Self.fiqh), .topic(Self.news)])

        choice.fill([study, family, neighbour])
        XCTAssertEqual(choice.marked.map { $0.id }, [Self.familyId, Self.neighbourId, Self.studyId])
        XCTAssertEqual(choice.marked.map { $0.place }, [nil, nil, .topic(Self.fiqh)], "a mark kept lost its place")
        XCTAssertNil(choice.placeTitle(of: Self.circleId))
        choice.fill([circle, study, family, neighbour])
        XCTAssertEqual(choice.tap(circle), .place, "a group back asks for its place again")
    }

    /// A group with topics that takes nothing now says why, as before, and asks for nothing; past twenty marked, it is
    /// refused before it asks; the picker of another verb (Apply to chats) or of Send in a personal chat chooses chats,
    /// not places. Holds before its code: these taps were refused, and those pickers asked, as they still do.
    func testAGroupThatTakesNothingNowOrPastTwentyOrAnotherVerbAsksForNoPlace() {
        let circle = Self.group(Self.circleId, "Circle", refusal: String(localized: "air_forward_read_only"))
        let study = Self.group(Self.studyId, "Study")
        var chats = [circle, study]
        for index in 0..<ForwardTargets.maxChats {
            chats.append(Self.group(String(format: "group-%02d", index), "Group \(index)"))
        }
        var choice = Self.withTopics(chats)

        XCTAssertEqual(choice.tap(circle), .dimmed)
        XCTAssertEqual(choice.mark(circle, in: .general, titled: Self.general), .dimmed)
        XCTAssertTrue(choice.chosen.isEmpty)
        for chat in chats.dropFirst(2) {
            XCTAssertEqual(choice.mark(chat, in: .general, titled: Self.general), .marked, chat.title)
        }
        XCTAssertEqual(choice.tap(study), .full)
        XCTAssertEqual(choice.mark(study, in: .topic(Self.fiqh), titled: "Fiqh"), .full)
        XCTAssertEqual(choice.chosen.count, ForwardTargets.maxChats)

        var other = ForwardPicker.Choice(chats: [study], privateOf: nil)
        XCTAssertEqual(other.tap(study), .marked, "the picker of another verb asked for a place")
        XCTAssertEqual(other.marked.map { $0.place }, [nil])
    }

    /// The places of a group are the rows of the list of its topics, in its order (rule 35): General first, then the
    /// topics held by their latest message, then the id of one no topic held names; each with the title and the tile of
    /// its row. A topic closed to us is dimmed and says so; General never is. A moderator writes in a topic closed.
    func testThePlacesOfAGroupKeepTheOrderOfItsListAndATopicClosedToUsIsDimmed() throws {
        let (bed, groups, objects) = try topicBed("places-order")
        try hold(in: bed.chat, groups)
        try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, Bed.topic(Bed.lessons, "Of Lessons")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 2_000, Bed.topic(Bed.news, "Of News")))
        try bed.store(try bed.text(Bed.memberB, Bed.t + 3_000, Bed.topic(Bed.qa, "Of a topic not held")))
        let chatId: String = bed.chat.uniqueIdentifier
        let unnamed = String(localized: "air_forum_topic_unnamed")

        let places = ForwardPicker.Place.places(of: bed.chat, groups: groups, objects: objects)

        XCTAssertEqual(places.map { $0.place }, [.general, .topic(Bed.news), .topic(Bed.lessons), .topic(Bed.qa)])
        XCTAssertEqual(places.map { $0.title }, [Self.general, "News", "Lessons", unnamed])
        let glyphs = [ForumTopicScreens.generalGlyph, "N", "\u{1F4DA}", ForumTopicScreens.firstLetter(unnamed)]
        let tones = [ForumTopicPlace.general, .topic(Bed.news), .topic(Bed.lessons), .topic(Bed.qa)]
            .map { ForumTopicScreens.tone(of: $0, chatId: chatId) }
        XCTAssertEqual(places.map { $0.tile },
                       zip(glyphs, tones).map { AirTileView.Style.group(initials: $0, tone: $1) })
        XCTAssertEqual(places.map { $0.refusal }, ["", Self.closed, "", ""])

        groups.selfRoles[bed.chat.groupNumber] = .moderator
        XCTAssertEqual(ForwardPicker.Place.places(of: bed.chat, groups: groups, objects: objects).map { $0.dimmed },
                       [false, false, false, false], "a topic closed is dimmed for a moderator")
    }

    /// A tap on a group with topics opens the sheet of its places over the picker, under the group's name; a tap on a
    /// topic closed to us says why and chooses nothing; a tap on a place closes the sheet and marks the group with it,
    /// once, and its row says the place under its title, heard after its name. Cancel chooses nothing. A group that
    /// offers no place goes into General, as before, without a sheet.
    func testATapOnAGroupWithTopicsOpensTheSheetOfItsPlacesAndThePlaceChosenStandsUnderItsTitle() throws {
        let circle = Self.group(Self.circleId, "Circle", latestMs: 3)
        let study = Self.group(Self.studyId, "Study", latestMs: 2)
        let family = Self.group(Self.familyId, "Family", latestMs: 1)
        let general = Self.place(.general, Self.general)
        let fiqh = Self.place(.topic(Self.fiqh), "Fiqh")
        let news = Self.place(.topic(Self.news), "News", refusal: Self.closed)
        let picker = ForwardPicker(title: "Forward", chats: [circle, study, family], tiles: [:], privateOf: nil,
                                   asksPlace: { $0.id != Self.familyId },
                                   placesOf: { $0.id == Self.circleId ? [general, fiqh, news] : [] },
                                   chosen: { _, _ in })
        try host(picker)

        XCTAssertEqual(picker.tap(circle), .place)
        guard let sheet = picker.presentedViewController as? ForwardPlaceSheet else {
            return XCTFail("a tap on a group with topics opened no sheet of its places")
        }
        runMainLoop { sheet.view.window != nil && !sheet.isBeingPresented }
        sheet.view.layoutIfNeeded()
        XCTAssertEqual(sheet.groupTitle, "Circle")
        let rows = Self.rows(in: sheet.view)
        XCTAssertEqual(rows.map { $0.titleLabel.text ?? "" }, [Self.general, "Fiqh", "News"])
        XCTAssertEqual(rows.map { $0.lineLabel.isHidden ? "" : $0.lineLabel.text ?? "" }, ["", "", Self.closed])
        XCTAssertEqual(rows.map { $0.mark.isHidden }, [true, true, true], "a place offers a mark")
        XCTAssertTrue(picker.choice.chosen.isEmpty, "the group was marked before its place was chosen")

        XCTAssertFalse(sheet.tap(news), "a topic closed to us was chosen")
        XCTAssertEqual(Self.toastWords(in: sheet.view), [Self.closed])
        XCTAssertTrue(picker.choice.chosen.isEmpty)
        XCTAssertTrue(sheet.tap(fiqh))
        XCTAssertFalse(sheet.tap(general), "a second tap chose again")
        runMainLoop { picker.presentedViewController == nil && !picker.choice.chosen.isEmpty }
        XCTAssertNil(picker.presentedViewController, "the sheet stayed")
        XCTAssertEqual(picker.choice.marked.map { $0.place }, [.topic(Self.fiqh)])
        let row = Self.rows(in: picker.view).first { $0.accessibilityIdentifier == "forward.row." + Self.circleId }
        XCTAssertEqual(row?.lineLabel.isHidden == false ? row?.lineLabel.text : nil, "Fiqh")
        XCTAssertEqual(row?.mark.isOn, true)
        XCTAssertEqual(row?.accessibilityLabel, "Circle" + SpokenJoin.current.parts + "Fiqh")

        XCTAssertEqual(picker.tap(circle), .unmarked)
        XCTAssertEqual(picker.tap(circle), .place)
        let again = picker.presentedViewController as? ForwardPlaceSheet
        runMainLoop { again.map { $0.view.window != nil && !$0.isBeingPresented } ?? true }
        let cancel = Self.view("forward.places.cancel", in: again?.view) as? UIButton
        XCTAssertNotNil(cancel, "no Cancel on the sheet")
        cancel?.sendActions(for: .touchUpInside)
        runMainLoop { picker.presentedViewController == nil }
        XCTAssertNil(picker.presentedViewController, "Cancel left the sheet")
        XCTAssertTrue(picker.choice.chosen.isEmpty, "Cancel chose a place")

        XCTAssertEqual(picker.tap(study), .place)
        XCTAssertNil(picker.presentedViewController, "a sheet of no places")
        XCTAssertEqual(picker.choice.marked.map { $0.place }, [.general])
        XCTAssertEqual(picker.choice.placeTitle(of: Self.studyId), Self.general)
    }

    /// The pickers of a forward and of a share ask a group with topics for its place, with the places of its list; a
    /// group without topics and a person are marked at once.
    func testThePickersOfAForwardAndAShareAskAGroupWithTopicsForItsPlace() throws {
        let (bed, groups, objects) = try topicBed("pickers-ask")
        let hiking = try bed.otherChat()
        let (neighbour, _) = try personChat(in: bed, name: "Neighbour", key: String(repeating: "C3", count: 32))
        let manager = TopicManager(chats: OCTSubmanagerChatsMock(realm: bed.realm), groups: groups, objects: objects,
                                   user: OCTSubmanagerUserMock())
        kept.append(manager)
        let message = try bed.store(try bed.text(Bed.memberA, Bed.t, "Salam"))
        let item = ShareInboxItem(type: .text, text: "Salam", fileName: nil, relativePath: nil)
        let payload = ShareInboxPayload(version: 1, createdAt: 0, items: [item])
        let share = ActiveSessionCoordinator.sharePicker(for: payload, manager: manager, chosen: { _, _, _ in },
                                                         left: {})
        let forward = MessageForwarder.forwardPicker([.message(message)], manager: manager, host: nil)

        for (name, picker) in [("a share", share), ("a forward", forward)] {
            var choice = picker.choice
            let rows = [bed.chat, hiking, neighbour].map { chat in
                choice.chats.first { $0.id == chat.uniqueIdentifier }
            }
            guard let group = rows[0], let other = rows[1], let person = rows[2] else {
                XCTFail("\(name): a chat is not listed")
                continue
            }
            XCTAssertEqual([group, other, person].map { choice.tap($0) }, [.place, .marked, .marked], name)
            XCTAssertEqual(picker.places(of: group).map { $0.place }, [.general], name)
        }
    }

    // MARK: - Send into the place (12.2 rule 2, 12.4)

    /// Send writes into the place chosen for each group: into a topic the comment, the text forwarded and the line of a
    /// file each open with the block of the topic, and the file carries the topic in its id; into General, and into a
    /// group without topics, none of it. Before, every group took it all in General.
    func testSendWritesIntoThePlaceChosenForEachGroup() throws {
        let (bed, groups, manager) = try sendBed("send-places")
        let hiking = try bed.otherChat()
        let (source, friend) = try personChat(in: bed, name: "Neighbour", key: String(repeating: "C3", count: 32))
        let text = try note("Salam", in: source, from: friend, bed: bed)
        let notes = try document("notes.pdf", in: source, from: friend, bed: bed)
        let targets = Self.targets(of: manager)
        let lessonsId: String = bed.chat.uniqueIdentifier
        let hikingId: String = hiking.uniqueIdentifier
        guard var lessons = targets[lessonsId]?.chat, let other = targets[hikingId]?.chat else {
            return XCTFail("a group is not listed")
        }
        lessons.place = .topic(Bed.lessons)
        lessons.placeTitle = "Lessons"

        _ = MessageForwarder.send([.message(text), .message(notes)], to: [lessons, other], comment: "Look",
                                  targets: targets, manager: manager, late: { _, _ in })
        runMainLoop(seconds: 10) { groups.handed.count >= 8 }

        let inTopic = groups.handed(in: lessonsId)
        XCTAssertEqual(inTopic.map { $0.kind }, ["text", "text", "file", "text"])
        XCTAssertEqual(Self.texts(of: inTopic).first, ForumTopicWriting.block(of: Bed.lessons) + "Look", "the comment")
        XCTAssertEqual(Self.texts(of: inTopic).map { OCTForumTopicRules.readBlock($0).topic },
                       [Bed.lessons, Bed.lessons, Bed.lessons], "the comment, the text or the line stands outside it")
        XCTAssertTrue(Self.texts(of: inTopic).dropFirst().first?.hasSuffix("\nSalam") ?? false, "the text forwarded")
        XCTAssertEqual(Self.files(of: inTopic).map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) },
                       [Bed.lessons], "the file stands outside the topic")
        let inOther = groups.handed(in: hikingId)
        XCTAssertEqual(inOther.map { $0.kind }, ["text", "text", "file", "text"])
        XCTAssertEqual(Self.texts(of: inOther).first, "Look")
        XCTAssertEqual(Self.texts(of: inOther).map { OCTForumTopicRules.readBlock($0).topic }, [nil, nil, nil])
        XCTAssertEqual(Self.files(of: inOther).map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) }, [nil])

        groups.forget()
        lessons.place = .general
        lessons.placeTitle = Self.general
        _ = MessageForwarder.send([.message(text), .message(notes)], to: [lessons], comment: "Look", targets: targets,
                                  manager: manager, late: { _, _ in })
        runMainLoop(seconds: 10) { groups.handed.count >= 4 }
        let inGeneral = groups.handed(in: lessonsId)
        XCTAssertEqual(Self.texts(of: inGeneral).first, "Look", "General")
        XCTAssertEqual(Self.texts(of: inGeneral).map { OCTForumTopicRules.readBlock($0).topic }, [nil, nil, nil])
        XCTAssertEqual(Self.files(of: inGeneral).map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) }, [nil])
    }

    /// A topic closed to us since it was chosen takes nothing: the toast names its group with "The topic is closed" and
    /// stays until it is closed, and the other chats take their part. Chosen alone, nothing opens and no sound plays. A
    /// moderator writes in it.
    func testATopicClosedSinceItWasChosenTakesNothingAndTheToastSaysSo() throws {
        let (bed, groups, manager) = try sendBed("send-closed")
        let hiking = try bed.otherChat()
        let (source, friend) = try personChat(in: bed, name: "Neighbour", key: String(repeating: "C3", count: 32))
        let text = try note("Salam", in: source, from: friend, bed: bed)
        let targets = Self.targets(of: manager)
        let lessonsId: String = bed.chat.uniqueIdentifier
        let hikingId: String = hiking.uniqueIdentifier
        guard var lessons = targets[lessonsId]?.chat, let other = targets[hikingId]?.chat else {
            return XCTFail("a group is not listed")
        }
        lessons.place = .topic(Bed.news)
        lessons.placeTitle = "News"

        let both = MessageForwarder.send([.message(text)], to: [lessons, other], comment: "", targets: targets,
                                         manager: manager, late: { _, _ in })
        XCTAssertEqual(groups.handed(in: lessonsId).count, 0, "a topic closed to us took a message")
        XCTAssertEqual(groups.handed(in: hikingId).count, 1)
        XCTAssertEqual(both.lines.map { $0.kind }, [.forwarded, .notSent])
        XCTAssertEqual(both.lines.last?.title, "Lessons")
        XCTAssertEqual(both.lines.last?.refusal, Self.closed)
        XCTAssertTrue(both.held, "the toast that names a group went by itself")

        groups.forget()
        let alone = MessageForwarder.send([.message(text)], to: [lessons], comment: "", targets: targets,
                                          manager: manager, late: { _, _ in })
        XCTAssertNil(alone.open, "the group opened on a topic that took nothing")
        XCTAssertFalse(alone.sound)
        XCTAssertEqual(groups.handed.count, 0)

        groups.selfRoles[bed.chat.groupNumber] = .moderator
        let managed = MessageForwarder.send([.message(text)], to: [lessons], comment: "", targets: targets,
                                            manager: manager, late: { _, _ in })
        XCTAssertEqual(managed.open, lessonsId)
        XCTAssertEqual(Self.texts(of: groups.handed(in: lessonsId)).map { OCTForumTopicRules.readBlock($0).topic },
                       [Bed.news], "a moderator's text stands outside the topic")
    }

    /// The one chat chosen opens on its place, as a notification of a message there opens it: over the list of its
    /// topics, or its feed alone with Show as messages on; a group without topics and a person as before.
    func testTheOneChatChosenOpensOnItsPlaceOverTheListOrTheFeedAlone() throws {
        let (bed, groups, _) = try topicBed("forward-opens")
        let hiking = try bed.otherChat()
        let defaults = PlaceKeyValues()
        func opened(_ chat: OCTChat, _ place: ForumTopicPlace?) -> [ForumTopicPlace?] {
            let reason = ForumTopicOpening.forwarded(chat, into: place, groups: groups, in: defaults)
            return ForumTopicOpening.places(of: chat, for: reason, groups: groups, in: defaults)
        }

        XCTAssertEqual(opened(bed.chat, .topic(Bed.lessons)), [nil, .topic(Bed.lessons)], "a topic over the list")
        XCTAssertEqual(opened(bed.chat, .general), [nil, .general], "General over the list")
        XCTAssertEqual(opened(hiking, nil), [.group], "a group without topics")
        ForumTopicScreens.setShowsAsMessages(true, chatId: bed.chat.uniqueIdentifier, in: defaults)
        XCTAssertEqual(opened(bed.chat, .topic(Bed.lessons)), [.feed], "Show as messages: the feed alone")
        XCTAssertEqual(opened(bed.chat, .general), [.feed], "Show as messages: the feed alone")

        // The picker hands the place of the chat that opens to the session, which opens the group so.
        let picker = try ForumTopicWiringTests.source("Antidote/ForwardPicker.swift")
        for wired in ["let place = result.open.flatMap { id in chats.first { $0.id == id } }?.place",
                      "told(result, opening: opened, at: place, in: host)",
                      "running.activeSessionCoordinator?.showChatAfterForward(chat, at: place)"] {
            XCTAssertTrue(picker.contains(wired), wired)
        }
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        XCTAssertTrue(session.contains("    func showChatAfterForward(_ chat: OCTChat, "
                                       + "at place: ForumTopicPlace? = nil) {\n"
                                       + "        showChat(chat, for: ForumTopicOpening.forwarded(chat, into: place, "
                                       + "groups: toxManager.groups))\n    }\n"), "the session opens the group so")
    }

    /// An album, a circle and a file forwarded keep no topic of the message they came from: their ids are made anew for
    /// each chat (MediaAlbum.plan, VideoMessage.newTagHex, ForwardLine) with the flags of a forward and no topic, so
    /// they stand in General there; into a topic each takes the topic chosen in its id, and keeps its tag
    /// (ForumTopicWriting.fileId). Holds before its code: a forward made its ids anew before topics, and the composer
    /// writes the topic into an id so.
    func testAnAlbumACircleAndAFileForwardedTakeOnlyTheTopicChosen() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let forwardId = try XCTUnwrap(ForwardLine.newForwardId())
        let circle = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 3_000))
        let file = try XCTUnwrap(ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.fileIndex))
        let ids = plan.itemIds.map { ForwardLine.forwardedAlbum($0) }
            + [ForwardLine.forwardedCircle(circle, forwardId: forwardId), file]

        XCTAssertEqual(ids.map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) }, [nil, nil, nil, nil])
        XCTAssertEqual(ids.map { ForumTopicWriting.fileId($0, in: nil) ?? "" }, ids, "General changed an id")
        let inTopic = ids.map { ForumTopicWriting.fileId($0, in: Bed.lessons) ?? "" }
        XCTAssertEqual(inTopic.map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) },
                       [Bed.lessons, Bed.lessons, Bed.lessons, Bed.lessons])
        XCTAssertEqual(inTopic.map { $0.prefix(6).uppercased() }, ids.map { $0.prefix(6).uppercased() },
                       "an id lost its tag in the topic")
    }

    /// A text of a topic of one group forwarded into another group takes no block of its topic (the chat reads it as
    /// MessageReplyHelper.parse does) and stands in General there, which gives that group no topics. Holds before its
    /// code: a forward wrote no block before topics, and writes none into General.
    func testATextForwardedFromATopicIntoAnotherGroupStandsInGeneral() throws {
        let (bed, groups, manager) = try sendBed("from-a-topic")
        let hiking = try bed.otherChat()
        let source = try bed.store(try bed.text(Bed.memberB, Bed.t, Bed.topic(Bed.lessons, "Salam")))
        XCTAssertEqual(source.forumTopic, Bed.lessons)
        let targets = Self.targets(of: manager)
        let hikingId: String = hiking.uniqueIdentifier
        guard let other = targets[hikingId]?.chat else {
            return XCTFail("the group is not listed")
        }

        _ = MessageForwarder.send([.message(source)], to: [other], comment: "", targets: targets, manager: manager,
                                  late: { _, _ in })
        let went = Self.texts(of: groups.handed(in: hikingId))
        XCTAssertEqual(went.map { OCTForumTopicRules.readBlock($0).topic }, [nil],
                       "the text took the block of its topic")
        XCTAssertTrue(went.first?.hasSuffix("\nSalam") ?? false, went.first ?? "nothing went")
        let row = try bed.store(try bed.text(Bed.memberA, Bed.t + 1_000, went.first ?? ""), in: hiking)
        XCTAssertNil(row.forumTopic, "the text forwarded stands in a topic")
        XCTAssertFalse(places.knowsTopics(ofChat: hikingId), "a text forwarded from a topic gave the group topics")
    }

    // MARK: - Share into the place (section 7)

    /// A share writes into the place chosen: its text opens with the block of the topic, and each of its files carries
    /// the topic in its id; into General, none of it. The one chat a share goes to takes the comment, the text and the
    /// files into its place, and so do the files of the question of a long send and of Send as files, unless the topic
    /// closed to us meanwhile. Before, all of it went into General.
    func testAShareWritesItsTextAndFilesIntoThePlaceChosen() throws {
        let (bed, groups, _) = try sendBed("share-writes")
        let lessonsId: String = bed.chat.uniqueIdentifier
        let notes = bed.directory.appendingPathComponent("notes.pdf")
        try Data(repeating: 0x5A, count: 64).write(to: notes)

        ActiveSessionCoordinator.sendSharedText("Salam", toGroup: bed.chat, groups: groups, topic: Bed.lessons)
        ActiveSessionCoordinator.sendGroupFiles([notes.path], to: bed.chat, groups: groups, topic: Bed.lessons)
        let inTopic = groups.handed(in: lessonsId)
        XCTAssertEqual(inTopic.map { $0.kind }, ["text", "file"])
        XCTAssertEqual(Self.texts(of: inTopic), [ForumTopicWriting.block(of: Bed.lessons) + "Salam"],
                       "the text shared stands outside the topic")
        XCTAssertEqual(Self.files(of: inTopic).map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) },
                       [Bed.lessons], "the file shared stands outside the topic")

        groups.forget()
        ActiveSessionCoordinator.sendSharedText("Salam", toGroup: bed.chat, groups: groups, topic: nil)
        ActiveSessionCoordinator.sendGroupFiles([notes.path], to: bed.chat, groups: groups, topic: nil)
        XCTAssertEqual(Self.texts(of: groups.handed(in: lessonsId)), ["Salam"], "General")
        XCTAssertEqual(Self.files(of: groups.handed(in: lessonsId)), [""], "a file into General took an id of ours")

        // The share hands the topic of the place on to each of these, and what waits for the screen of the place by
        // its key.
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        let payload = Self.body(of: "    func sendSharePayload(_ payload: ShareInboxPayload, to chat: OCTChat,",
                                in: session)
        XCTAssertNil(Self.firstMissing(of: [
            "openedFile: String? = nil, topic: String? = nil) {",
            "ActiveSessionCoordinator.sendSharedText(text, toGroup: chat, groups: toxManager.groups,", "topic: topic)",
            "guard !self.closedSince(topic, in: chat) else {", "AirLongSend.release(paths)",
            "ActiveSessionCoordinator.sendGroupFiles(paths, to: chat, groups: self.toxManager.groups, topic: topic)",
            "offerSharedAsFiles(unprepared, to: chat, topic: topic)"], in: payload), "the share of a group")
        let asFiles = Self.body(of: "    private func offerSharedAsFiles(", in: session)
        XCTAssertNil(Self.firstMissing(of: [
            "topic: String? = nil) {", "guard !self.closedSince(topic, in: chat) else {", "drop()",
            "ActiveSessionCoordinator.sendGroupFiles(copies.map { $0.path }, to: chat,",
            "groups: self.toxManager.groups, topic: topic)"], in: asFiles), "Send as files")
        let one = Self.body(of: "    private func deliverShare(_ payload: ShareInboxPayload, to chat: OCTChat",
                            in: session)
        XCTAssertNil(Self.firstMissing(of: [
            "let topic = place?.topicId", "let placeKey = { (chatId: String) in place?.chatKey(chatId) ?? chatId }",
            "toChat: placeKey(chatId))", "sendSharePayload(payload, to: chat, topic: topic)",
            "sendSharePayload(rest, to: chat, topic: topic)",
            "SharedMediaHandoff.shared.hand(read.items, problem: read.refusal, toChat: placeKey(chatId))",
            "self.sendSharePayload(unread, to: chat, topic: topic)"], in: one), "the one chat of a share")
    }

    /// What a share hands the screen of a group waits for the screen of the place it went into: photos and videos for
    /// its send preview, the words of a file not read for the line under its field. The screen of a topic takes what
    /// went into it; General's takes General's, as before, and leaves the topic's. Before, a topic took nothing.
    func testWhatIsSharedIntoAPlaceWaitsForTheScreenOfThatPlace() throws {
        let (bed, groups, objects) = try topicBed("share-screens")
        let chatId: String = bed.chat.uniqueIdentifier
        let topicKey = ForumTopicPlace.topic(Bed.lessons).chatKey(chatId)
        let handoff = SharedMediaHandoff.shared
        let underLock = handoff.underLock
        handoff.underLock = { _ in false }
        defer {
            handoff.underLock = underLock
            for key in [chatId, topicKey] {
                _ = handoff.take(forChat: key)
                _ = handoff.takeNotice(forChat: key)
            }
        }
        let (topic, topicInput, topicHost) = try field(of: bed, at: .topic(Bed.lessons), groups: groups,
                                                       objects: objects)
        let (general, _, generalHost) = try field(of: bed, at: .general, groups: groups, objects: objects)
        let words = String(localized: "air_file_prepare_failed")

        handoff.handNotice(words, toChat: topicKey)
        topic.presentHandedMedia()
        XCTAssertEqual(topicInput.hintView?.notice, words, "the words of the share are not under the topic's field")

        handoff.hand([.image(UIImage(), fileName: "a.jpg")], toChat: topicKey)
        handoff.hand([.image(UIImage(), fileName: "b.jpg"), .image(UIImage(), fileName: "c.jpg")], toChat: chatId)
        general.presentHandedMedia()
        XCTAssertEqual((generalHost.presentedViewController as? MediaSendPreviewController)?.items.count, 2,
                       "General took other than its own")
        topic.presentHandedMedia()
        XCTAssertEqual((topicHost.presentedViewController as? MediaSendPreviewController)?.items.count, 1,
                       "the topic did not take what was shared into it")
        XCTAssertNil(handoff.take(forChat: topicKey), "what was shared into the topic waits still")
    }

    /// The one chat a share went to opens on the place chosen for it, alone, Show as messages on or not, as a text
    /// shared to a group with topics opens General (Android's ForumTopicScreens.sharedPlace); with no place chosen,
    /// General; a group without topics as before. Before, it opened General whatever was chosen.
    func testAShareIntoAPlaceOpensThatPlaceAloneAndGeneralWithoutOne() throws {
        let (bed, groups, _) = try topicBed("share-opens")
        let hiking = try bed.otherChat()
        let defaults = PlaceKeyValues()
        func opened(_ chat: OCTChat, _ place: ForumTopicPlace?) -> [ForumTopicPlace?] {
            let reason = ForumTopicOpening.shared(chat, into: place, groups: groups)
            return ForumTopicOpening.places(of: chat, for: reason, groups: groups, in: defaults)
        }

        XCTAssertEqual(opened(bed.chat, .topic(Bed.lessons)), [.topic(Bed.lessons)], "a topic alone")
        XCTAssertEqual(opened(bed.chat, .general), [.general], "General")
        XCTAssertEqual(opened(bed.chat, nil), [.general], "no place chosen")
        XCTAssertEqual(opened(hiking, nil), [.group], "a group without topics")
        ForumTopicScreens.setShowsAsMessages(true, chatId: bed.chat.uniqueIdentifier, in: defaults)
        XCTAssertEqual(opened(bed.chat, .topic(Bed.lessons)), [.topic(Bed.lessons)], "Show as messages: the topic")
        XCTAssertEqual(opened(bed.chat, nil), [.general], "Show as messages: General")

        // The session opens the one chat of a share so, wherever it went.
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        let opens = "showChat(chat, for: ForumTopicOpening.shared(chat, into: place, groups: toxManager.groups))"
        XCTAssertEqual(session.components(separatedBy: opens).count - 1, 3, "a share opens its chat otherwise")
        XCTAssertFalse(session.contains("showChat(chat, for: .shared)"), "a share opens General whatever its place")
    }

    /// A topic closed to us since it was chosen takes nothing of a share to it alone: the comment and the text of the
    /// share are kept as the draft of its place, each on a line of its own after the draft it had, so that none of them
    /// is lost; its files go nowhere, and the place opens, its bar saying "The topic is closed" (rule 60). General's
    /// draft stays as it was.
    func testATopicClosedSinceItWasChosenKeepsTheTextOfAShareToItAsItsDraft() throws {
        let (bed, groups, objects) = try topicBed("share-closed")
        try hold(in: bed.chat, groups)
        let defaults = PlaceKeyValues()
        let news = ForumTopicPlace.topic(Bed.news)
        let file = ShareInboxItem(type: .file, text: nil, fileName: "notes.pdf", relativePath: "notes.pdf")
        func share(_ items: [ShareInboxItem]) -> ShareInboxPayload {
            return ShareInboxPayload(version: 1, createdAt: 0, items: items)
        }
        func text(_ words: String) -> ShareInboxItem {
            return ShareInboxItem(type: .text, text: words, fileName: nil, relativePath: nil)
        }
        XCTAssertTrue(ForumTopicScreens.closedToUs(Bed.news, in: bed.chat, groups: groups))

        ActiveSessionCoordinator.keepShare(share([text(" Salam \n"), file]), comment: "Look", asDraftOf: news,
                                           in: bed.chat, objects: objects, defaults: defaults)
        XCTAssertEqual(ForumTopicScreens.draft(of: news, in: bed.chat, defaults: defaults), "Look\nSalam")
        ActiveSessionCoordinator.keepShare(share([file]), comment: "", asDraftOf: news, in: bed.chat, objects: objects,
                                           defaults: defaults)
        XCTAssertEqual(ForumTopicScreens.draft(of: news, in: bed.chat, defaults: defaults), "Look\nSalam",
                       "a share of a file alone changed the draft")
        ActiveSessionCoordinator.keepShare(share([text("Again")]), comment: " ", asDraftOf: news, in: bed.chat,
                                           objects: objects, defaults: defaults)
        XCTAssertEqual(ForumTopicScreens.draft(of: news, in: bed.chat, defaults: defaults), "Look\nSalam\nAgain",
                       "the draft lost what it had")
        XCTAssertNil(ForumTopicScreens.draft(of: .general, in: bed.chat, defaults: defaults),
                     "General's draft took the share")

        // The one chat of a share asks before anything goes; a topic closed keeps the share and opens, nothing sent.
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        let chosen = Self.body(of: "    private func deliverShare(_ payload: ShareInboxPayload,\n", in: session)
        XCTAssertNil(Self.firstMissing(of: [
            "let (one, chat) = only", "let place = chat.isGroup ? one.place : nil",
            "if let place = place, ForumTopicScreens.closedToUs(place.topicId, in: chat, groups: toxManager.groups) {",
            "ActiveSessionCoordinator.keepShare(payload, comment: words, asDraftOf: place, in: chat,",
            "finishShare(payload)",
            "showChat(chat, for: ForumTopicOpening.shared(chat, into: place, groups: toxManager.groups))", "return",
            "MessageForwarder.sendComment(words, to: chat, manager: toxManager, topic: place?.topicId)",
            "deliverShare(payload, to: chat, at: place)"], in: chosen), "the one chat of a share")
    }

    /// A share to several chats writes into the place chosen for each, the comment first, a group without topics and a
    /// person as before; a topic closed to us since it was chosen takes nothing, and the toast names its group with
    /// "The topic is closed", as after a forward. A moderator writes in it.
    func testAShareToSeveralChatsGoesIntoEachPlaceAndAClosedTopicTakesNothing() throws {
        let (bed, groups, manager) = try sendBed("share-several")
        let hiking = try bed.otherChat()
        let (neighbour, _) = try personChat(in: bed, name: "Neighbour", key: String(repeating: "C3", count: 32))
        let targets = Self.targets(of: manager)
        let lessonsId: String = bed.chat.uniqueIdentifier
        let hikingId: String = hiking.uniqueIdentifier
        let neighbourId: String = neighbour.uniqueIdentifier
        guard var lessons = targets[lessonsId]?.chat, let other = targets[hikingId]?.chat,
              let person = targets[neighbourId]?.chat else {
            return XCTFail("a chat is not listed")
        }
        lessons.place = .topic(Bed.lessons)
        lessons.placeTitle = "Lessons"
        var handed: [String] = []
        let send = { (chat: OCTChat, topic: String?) in
            handed.append((chat.uniqueIdentifier ?? "") + " " + (topic ?? "General"))
        }

        let went = ActiveSessionCoordinator.shareOutcomes([(lessons, bed.chat), (other, hiking), (person, neighbour)],
                                                          groups: groups, send: send)
        XCTAssertEqual(handed, [lessonsId + " " + Bed.lessons, hikingId + " General", neighbourId + " General"])
        XCTAssertEqual(went.map { $0.went }, [true, true, true])

        handed = []
        lessons.place = .topic(Bed.news)
        lessons.placeTitle = "News"
        let closed = ActiveSessionCoordinator.shareOutcomes([(lessons, bed.chat), (other, hiking)], groups: groups,
                                                            send: send)
        XCTAssertEqual(handed, [hikingId + " General"], "a topic closed to us took the share")
        XCTAssertEqual(closed,
                       [ForwardTargets.Outcome(id: lessonsId, title: "Lessons", went: false, refusal: Self.closed),
                        ForwardTargets.Outcome(id: hikingId, title: "Hiking", went: true, refusal: "")])
        XCTAssertEqual(ForwardTargets.result(closed, deleted: 0).lines.map { $0.kind }, [.forwarded, .notSent])

        handed = []
        groups.selfRoles[bed.chat.groupNumber] = .moderator
        _ = ActiveSessionCoordinator.shareOutcomes([(lessons, bed.chat)], groups: groups, send: send)
        XCTAssertEqual(handed, [lessonsId + " " + Bed.news], "a moderator's share stands outside the topic")

        // The share keeps the place of each chat as it was marked, and hands each its topic.
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        let chosen = Self.body(of: "    private func deliverShare(_ payload: ShareInboxPayload,\n", in: session)
        XCTAssertNil(Self.firstMissing(of: [
            "targets[one.id].flatMap { MessageForwarder.resolve($0, manager: toxManager) }.map { (one, $0) }",
            "let outcomes = ActiveSessionCoordinator.shareOutcomes(chats, groups: toxManager.groups) { chat, topic in",
            "MessageForwarder.sendComment(words, to: chat, manager: self.toxManager, topic: topic)",
            "self.sendSharePayload(payload, to: chat, playsSound: false, topic: topic)", "finishShare(payload)",
            "MessageForwarder.told(ForwardTargets.result(outcomes, deleted: 0, notRead: notRead), opening: nil,"],
                                       in: chosen), "a share to several chats")
    }

    // MARK: - Helpers

    private static func group(_ id: String, _ title: String, refusal: String = "",
                              latestMs: Int64 = 1) -> ForwardTargets.Chat {
        return ForwardTargets.Chat(id: id, kind: .group, title: title, pinned: false, pinIndex: -1, latestMs: latestMs,
                                   refusal: refusal, gone: .none)
    }

    private static func person(_ id: String, _ title: String) -> ForwardTargets.Chat {
        return ForwardTargets.Chat(id: id, kind: .person, title: title, pinned: false, pinIndex: -1, latestMs: 1,
                                   refusal: "", gone: .none)
    }

    /// The choice of a forward where every group but Family has topics.
    private static func withTopics(_ chats: [ForwardTargets.Chat]) -> ForwardPicker.Choice {
        return ForwardPicker.Choice(chats: chats, privateOf: nil,
                                    asksPlace: { $0.kind == .group && $0.id != ForwardIntoTopicTests.familyId })
    }

    private static func place(_ place: ForumTopicPlace, _ title: String, refusal: String = "") -> ForwardPicker.Place {
        return ForwardPicker.Place(place: place, title: title,
                                   tile: .group(initials: AirInitials.from(title), tone: 1), refusal: refusal)
    }

    /// A profile of the test's own whose group has topics, with the managers of its list on it.
    private func topicBed(_ name: String) throws -> (ForumTopicBed, OCTSubmanagerGroupsMock, OCTSubmanagerObjectsMock) {
        let bed = try makeBed(name)
        try bed.knowTopics()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept += [groups, objects]
        chatIds.append(bed.chat.uniqueIdentifier)
        ForumTopicReadStore.save([:], forChat: bed.chat.uniqueIdentifier)
        return (bed, groups, objects)
    }

    /// The topics the group holds: Lessons, with its icon, open; News, closed.
    private func hold(in chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) throws {
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 1_798_106_300,
                                               closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000,
                                            icon: nil, title: "News", stateAt: 1_798_106_500, closed: true)
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: chat)
    }

    /// A profile whose group has topics and holds Lessons, open, and News, closed, with a core that records what it is
    /// handed and a manager over them.
    private func sendBed(_ name: String) throws -> (ForumTopicBed, TopicSendGroups, TopicManager) {
        let bed = try makeBed(name)
        try bed.knowTopics()
        let groups = TopicSendGroups()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let manager = TopicManager(chats: OCTSubmanagerChatsMock(realm: bed.realm), groups: groups, objects: objects,
                                   user: OCTSubmanagerUserMock())
        kept += [groups, objects, manager]
        chatIds.append(bed.chat.uniqueIdentifier)
        ForumTopicReadStore.save([:], forChat: bed.chat.uniqueIdentifier)
        try hold(in: bed.chat, groups)
        return (bed, groups, manager)
    }

    /// The chat of a contact `name` of the profile of `bed`, and the contact.
    private func personChat(in bed: ForumTopicBed, name: String, key: String) throws -> (OCTChat, OCTFriend) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.name = name
        friend.nickname = ""
        friend.publicKey = key
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        return (bed.realmManager.getOrCreateChat(with: friend), friend)
    }

    /// A text `words` of `friend` in `chat`, delivered.
    private func note(_ words: String, in chat: OCTChat, from friend: OCTFriend,
                      bed: ForumTopicBed) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        let message = try row(in: chat, from: friend)
        message.messageText = text
        bed.realmManager.add(message)
        return message
    }

    /// A document `name` of 64 bytes of `friend` in `chat`, in the folder of the profile.
    private func document(_ name: String, in chat: OCTChat, from friend: OCTFriend,
                          bed: ForumTopicBed) throws -> OCTMessageAbstract {
        let url = bed.directory.appendingPathComponent(name)
        try Data(repeating: 0x5A, count: 64).write(to: url)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalSetFilePath(url.path)
        file.fileSize = 64
        file.fileType = .ready
        let message = try row(in: chat, from: friend)
        message.messageFile = file
        bed.realmManager.add(message)
        return message
    }

    private func row(in chat: OCTChat, from friend: OCTFriend) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        return message
    }

    /// The chats a forward lists over `manager`, by their ids.
    private static func targets(of manager: OCTManager) -> [String: MessageForwarder.Target] {
        return Dictionary(MessageForwarder.targets(manager: manager).map { ($0.chat.id, $0) },
                          uniquingKeysWith: { first, _ in first })
    }

    private static func texts(of handed: [TopicHanded]) -> [String] {
        return handed.filter { $0.kind == "text" }.map { $0.value }
    }

    private static func files(of handed: [TopicHanded]) -> [String] {
        return handed.filter { $0.kind == "file" }.map { $0.value }
    }

    /// The field of `place` of the group of `bed`, as its screen makes it, over a screen shown in a window; the test
    /// keeps them.
    private func field(of bed: ForumTopicBed, at place: ForumTopicPlace, groups: OCTSubmanagerGroupsMock,
                       objects: OCTSubmanagerObjectsMock) throws
        -> (ChatGroupInputViewManager, ChatInputView, UIViewController) {
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        try host(presenter)
        let manager = ChatGroupInputViewManager(inputView: input, chat: bed.chat, submanagerGroups: groups,
                                                submanagerObjects: objects, presentingViewController: presenter,
                                                place: place)
        kept += [input, manager]
        return (manager, input, presenter)
    }

    /// The text of the member of `source` whose first line begins with `signature`, to the line that closes it; ""
    /// for none.
    private static func body(of signature: String, in source: String) -> String {
        guard let start = source.range(of: signature),
              let end = source.range(of: "\n    }\n", range: start.upperBound ..< source.endIndex) else {
            return ""
        }
        return String(source[start.upperBound ..< end.lowerBound])
    }

    /// The first of `parts` that does not stand in `text` after the one before it; nil when each does.
    private static func firstMissing(of parts: [String], in text: String) -> String? {
        var from = text.startIndex
        for part in parts {
            guard let found = text.range(of: part, range: from ..< text.endIndex) else {
                return part
            }
            from = found.upperBound
        }
        return nil
    }

    /// Shows `controller` in a window of the app's scene, as the picker shows.
    @discardableResult
    private func host(_ controller: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = controller
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        return window
    }

    /// The rows of the first list under `view`, as it draws them.
    private static func rows(in view: UIView) -> [AirChatPickCell] {
        guard let table = ChatPickRowsTests.views(in: view).compactMap({ $0 as? UITableView }).first else {
            return []
        }
        table.layoutIfNeeded()
        return (0..<table.numberOfRows(inSection: 0)).compactMap {
            table.cellForRow(at: IndexPath(row: $0, section: 0)) as? AirChatPickCell
        }
    }

    /// The view of `identifier` under `root`, `root` included; nil without one.
    private static func view(_ identifier: String, in root: UIView?) -> UIView? {
        guard let root = root else {
            return nil
        }
        return ChatPickRowsTests.views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    /// The words of the toast over `view`; none without one.
    private static func toastWords(in view: UIView) -> [String] {
        guard let toast = Self.view("air.toast", in: view) else {
            return []
        }
        return ChatPickRowsTests.views(in: toast).compactMap { ($0 as? UILabel)?.text }.filter { !$0.isEmpty }
    }

    private func runMainLoop(seconds: TimeInterval = 5, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// A profile of the test's own as the forward and the share read it.
private final class TopicManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser

    init(chats: OCTSubmanagerChats, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects,
         user: OCTSubmanagerUser) {
        self.chats = chats
        self.groups = groups
        self.objects = objects
        self.user = user
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}

/// What the core of a group was handed: a text by its words, a file by its id, with the chat it went to.
private struct TopicHanded {
    let chat: String
    let kind: String
    let value: String
}

/// The core of the groups of the profile: what it is handed, in its order; a file's offer goes a moment after it was
/// handed over, and the caption held for it goes then.
private final class TopicSendGroups: OCTSubmanagerGroupsMock {
    private(set) var handed: [TopicHanded] = []
    private var held: [String: (chat: String, parts: [String])] = [:]
    private var heldCount = 0

    func handed(in chatId: String) -> [TopicHanded] {
        return handed.filter { $0.chat == chatId }
    }

    func forget() {
        handed = []
    }

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        for message in messages {
            handed.append(TopicHanded(chat: chat.uniqueIdentifier, kind: "text", value: message.joined()))
        }
        successBlock?([])
    }

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        handed.append(TopicHanded(chat: chat.uniqueIdentifier, kind: "text", value: text ?? ""))
    }

    override func addHeldGroupCaption(withParts parts: [String]!, to chat: OCTChat!) -> [String]? {
        heldCount += 1
        let identifier = "held-\(heldCount)"
        held[identifier] = (chat: chat.uniqueIdentifier, parts: parts ?? [])
        return [identifier]
    }

    override func releaseHeldGroupMessages(withIdentifiers identifiers: [String]!, in chat: OCTChat!, wakeAway: Bool) {
        for identifier in identifiers ?? [] {
            guard let caption = held.removeValue(forKey: identifier) else {
                continue
            }
            for part in caption.parts {
                handed.append(TopicHanded(chat: caption.chat, kind: "text", value: part))
            }
        }
    }

    override func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?,
                           msgIdHex: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?,
                           successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        handed.append(TopicHanded(chat: chat.uniqueIdentifier, kind: "file", value: msgIdHex ?? ""))
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
            offeredBlock?(nil)
        }
    }
}

/// The keys of a profile in memory.
private final class PlaceKeyValues: ProfileKeyValues {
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
