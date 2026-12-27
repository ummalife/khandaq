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
        let neighbour = try personChat(in: bed, name: "Neighbour", key: String(repeating: "C3", count: 32))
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

    /// The chat of a contact `name` of the profile of `bed`.
    private func personChat(in bed: ForumTopicBed, name: String, key: String) throws -> OCTChat {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.name = name
        friend.nickname = ""
        friend.publicKey = key
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        return bed.realmManager.getOrCreateChat(with: friend)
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
