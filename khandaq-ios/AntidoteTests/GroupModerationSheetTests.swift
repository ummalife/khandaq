// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 2): the moderation sheet of a group's Delete (GroupModerationSheet),
 with toxcore and the group's log played by OCTSubmanagerGroupsMock over a profile of the test's own. It opens in place
 of today's question where rule 6 holds, with the boxes of rule 7 for the messages chosen; Continue makes the deletion of
 each member's message with what goes with it, Delete all from and the ban, in that order, then ours by `01 42`, the
 removal of the ban once ours went, and the rest of rule 8 in its order, or nothing of it, with the toast of why, when
 the entries could not be made. The cases of Android's GroupModerationSheetTest, and the screen of the group that opens
 the sheet from Delete.
 */
final class GroupModerationSheetTests: XCTestCase {
    private static let founder = String(repeating: "12", count: 32)
    private static let user = String(repeating: "AB", count: 32)
    private static let moderator = String(repeating: "EF", count: 32)
    private static let user2 = String(repeating: "CD", count: 32)
    private static let newcomer = String(repeating: "34", count: 32)
    private static let photo = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90"
    private static let photo2 = "0102030405060708090A0B0C0D0E0F100102030405060708090A0B0C0D0E0F10"
    private static let zeros = String(repeating: "0", count: 64)
    private static let groupNumber: Int32 = 12

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var realmManager: OCTRealmManager!
    private var chat: OCTChat!
    private var groups: OCTSubmanagerGroupsMock!

    override func setUpWithError() throws {
        try super.setUpWithError()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-moderation-sheet-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        // The app's classes: this bundle has copies of its own, which do not mix with them.
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = GroupModerationSheetTests.groupNumber
        chat.groupName = "Hiking club"
        chat.groupChatIdHex = String(repeating: "B0", count: 32)
        chat.groupPeerCount = 5
        realmManager.add(chat)
        groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        groups.selfRoles[GroupModerationSheetTests.groupNumber] = .moderator
        try peer(1, GroupModerationSheetTests.founder, role: .founder, name: "Bilal")
        try peer(2, GroupModerationSheetTests.user, role: .user, name: "Amina")
        try peer(3, GroupModerationSheetTests.moderator, role: .moderator, name: "Omar")
        try peer(4, GroupModerationSheetTests.user2, role: .user, name: "Yusuf")
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        groups = nil
        chat = nil
        realmManager = nil
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    // MARK: - When it opens and what it shows (rules 6, 7 and 10)

    func testAMembersMessageChosenByAManagerOpensTheSheetWithItsFourBoxes() throws {
        let words = try text(GroupModerationSheetTests.user, id: 0x0A)
        let offer = try XCTUnwrap(offered(1, words))
        XCTAssertFalse(offer.sheet.several)
        XCTAssertEqual(offer.sheet.boxes, [kOCTGroupModerationBoxReport, kOCTGroupModerationBoxDeleteAll,
                                           kOCTGroupModerationBoxBan, kOCTGroupModerationBoxMakeObserver])
        XCTAssertEqual(offer.author, GroupModerationSheetTests.user)
        XCTAssertEqual(ids(offer.members), ids([words]))
        XCTAssertEqual(offer.own.count, 0)
        XCTAssertEqual(offer.reported?.uniqueIdentifier, words.uniqueIdentifier, "Report sends the message chosen")
        XCTAssertEqual(offer.name, "Amina", "the name its row kept, for the words of the boxes")
        XCTAssertEqual(offer.chosen, 1)
        XCTAssertEqual(GroupModerationSheet.title(chosen: offer.chosen), String(localized: "air_delete_message_question"))
        XCTAssertEqual(GroupModerationSheet.title(chosen: 3), String(localized: "air_delete_messages_question", 3))

        // Its author by a key in lower case, as some rows keep it.
        let lower = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user.lowercased(), id: 0x0B)))
        XCTAssertEqual(lower.author, GroupModerationSheetTests.user)
    }

    /// docs/NAMES.md: the boxes and the toast of a ban name the author as the group's log names them; a row that kept
    /// no name, of a member toxcore does not list, by the label of their key.
    func testTheBoxesNameTheAuthorAsTheLogNamesThem() throws {
        let away = String(repeating: "56", count: 32)
        let unnamed = try text(away, id: 0x0E, name: nil, peer: 6)
        let offer = try XCTUnwrap(offered(1, unnamed))
        XCTAssertEqual(offer.name, AirGroupTranscript.peerName(of: unnamed, in: chat, groups: groups))
        XCTAssertEqual(offer.name, NameDisplay.member(raw: nil, publicKey: away, peerId: 6))
        XCTAssertFalse(offer.name.isEmpty)

        let several = try XCTUnwrap(offered(2, try text(GroupModerationSheetTests.user, id: 0x0F),
                                          try text(GroupModerationSheetTests.user2, id: 0x10, name: "Yusuf", peer: 4)))
        XCTAssertEqual(several.name, "", "no name for several authors")
    }

    func testAPhotoGoesWithItsCaptionAndAnAlbumWithEachOfItsItems() throws {
        let picture = try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.photo)
        let caption = try text(GroupModerationSheetTests.user, id: 0x0C)
        let withCaption = try XCTUnwrap(offered(1, picture, caption))
        XCTAssertEqual(withCaption.sheet.boxes.count, 4, "the boxes of the one message chosen")
        XCTAssertEqual(ids(withCaption.members), ids([picture, caption]))
        XCTAssertEqual(withCaption.reported?.uniqueIdentifier, picture.uniqueIdentifier)

        let second = try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.photo2)
        let album = try XCTUnwrap(offered(1, picture, second, caption))
        XCTAssertEqual(ids(album.members), ids([picture, second, caption]))
        XCTAssertFalse(album.sheet.several)
    }

    func testOursAmongThemGoForEveryoneAndSeveralHaveNoReportNorMakeObserver() throws {
        let ours = try text(nil, id: 0x0D)
        let theirs = try text(GroupModerationSheetTests.user, id: 0x0E)
        let offer = try XCTUnwrap(offered(2, ours, theirs))
        XCTAssertTrue(offer.sheet.several)
        XCTAssertEqual(offer.sheet.boxes, [kOCTGroupModerationBoxDeleteAll, kOCTGroupModerationBoxBan])
        XCTAssertEqual(ids(offer.members), ids([theirs]))
        XCTAssertEqual(ids(offer.own), ids([ours]))
        XCTAssertNil(offer.reported)

        // Our own file goes by its 32-byte id.
        let ourPhoto = try file(nil, id: GroupModerationSheetTests.photo2)
        let withPhoto = try XCTUnwrap(self.offered(2, ourPhoto, theirs))
        XCTAssertEqual(ids(withPhoto.own), ids([ourPhoto]))
    }

    func testTheMessagesOfSeveralMembersHaveNoBox() throws {
        let one = try text(GroupModerationSheetTests.user, id: 0x10)
        let two = try text(GroupModerationSheetTests.user2, id: 0x11, name: "Yusuf", peer: 4)
        let offer = try XCTUnwrap(offered(2, one, two))
        XCTAssertEqual(offer.sheet.boxes, [])
        XCTAssertNil(offer.author)
        XCTAssertEqual(ids(offer.members), ids([one, two]))
    }

    func testMakeObserverIsOfferedForAMemberThatToxcoreListsAsAMember() throws {
        try peer(5, GroupModerationSheetTests.newcomer, role: .observer, name: "Zaid")
        let observer = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.newcomer, id: 0x12, name: "Zaid", peer: 5)))
        XCTAssertFalse(observer.offers(kOCTGroupModerationBoxMakeObserver))
        XCTAssertTrue(observer.offers(kOCTGroupModerationBoxBan))

        // Not listed now, and a member by rule 1: Ban without Make observer.
        try gone(5)
        let away = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.newcomer, id: 0x13, name: "Zaid", peer: 5)))
        XCTAssertEqual(away.sheet.boxes, [kOCTGroupModerationBoxReport, kOCTGroupModerationBoxDeleteAll,
                                          kOCTGroupModerationBoxBan])
    }

    func testTodaysQuestionWhereRule6DoesNotHold() throws {
        XCTAssertNil(offered(1, try text(nil, id: 0x14)), "only ours")
        XCTAssertNil(offered(1, try text(GroupModerationSheetTests.moderator, id: 0x15, name: "Omar", peer: 3)),
                     "a moderator's, seen by a moderator")
        XCTAssertNil(offered(1, try text(GroupModerationSheetTests.founder, id: 0x16, name: "Bilal", peer: 1)), "the founder's")
        let secret = try text(GroupModerationSheetTests.user, id: 0x17)
        try write { secret.groupPrivateMessage = true }
        XCTAssertNil(offered(1, secret), "a private message of the group")
        XCTAssertNil(offered(1, try text(GroupModerationSheetTests.user, id: 0)), "a text of id 0")
        XCTAssertNil(offered(1, try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.zeros)),
                     "a file without its id")
        let short = String(GroupModerationSheetTests.photo.dropFirst(2))
        XCTAssertNil(offered(1, try file(GroupModerationSheetTests.user, id: short)),
                     "a file whose id is short")
        XCTAssertNil(offered(2, try text(nil, id: 0), try text(GroupModerationSheetTests.user, id: 0x18)),
                     "ours without its id among them")
        XCTAssertNil(offered(1, try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.photo),
                           try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.zeros)),
                     "an item of its album that cannot be named")
        XCTAssertNil(offered(1, try text("", id: 0x19)), "a row that kept no key of its author")
        XCTAssertNil(offered(0), "nothing chosen")

        groups.connectingGroups = [GroupModerationSheetTests.groupNumber]
        XCTAssertNil(offered(1, try text(GroupModerationSheetTests.user, id: 0x1A)), "the group not connected")
        groups.connectingGroups = []
        groups.selfRoles[GroupModerationSheetTests.groupNumber] = .user
        XCTAssertNil(offered(1, try text(GroupModerationSheetTests.user, id: 0x1B)), "a member who is not a manager")

        // The founder moderates a moderator.
        groups.selfRoles[GroupModerationSheetTests.groupNumber] = .founder
        XCTAssertNotNil(offered(1, try text(GroupModerationSheetTests.moderator, id: 0x1C, name: "Omar", peer: 3)))
    }

    func testMakeObserverGoesOffAndGreyWhileBanIsOn() throws {
        var ticks = GroupModerationSheet.Ticks()
        ticks.observer = true
        XCTAssertTrue(ticks.observerOffered)
        ticks.setBan(true)
        XCTAssertTrue(ticks.ban)
        XCTAssertFalse(ticks.observer)
        XCTAssertFalse(ticks.observerOffered)
        ticks.setBan(false)
        XCTAssertFalse(ticks.ban)
        XCTAssertTrue(ticks.observerOffered)
        XCTAssertFalse(ticks.observer, "off until it is turned on again")

        // On the sheet: the switch of Make observer goes off and grey while Ban is on.
        let offer = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user, id: 0x21)))
        let sheet = GroupModerationSheetController(offer: offer, perform: { _ in }, cancelled: {})
        sheet.loadViewIfNeeded()
        XCTAssertEqual(sheet.titleText, String(localized: "air_delete_message_question"))
        let observerSwitch = try XCTUnwrap(sheet.box(kOCTGroupModerationBoxMakeObserver)?.accessorySwitch)
        let banSwitch = try XCTUnwrap(sheet.box(kOCTGroupModerationBoxBan)?.accessorySwitch)
        XCTAssertTrue(observerSwitch.isEnabled)
        observerSwitch.isOn = true
        observerSwitch.sendActions(for: .valueChanged)
        banSwitch.isOn = true
        banSwitch.sendActions(for: .valueChanged)
        XCTAssertFalse(observerSwitch.isOn)
        XCTAssertFalse(observerSwitch.isEnabled)
        XCTAssertTrue(sheet.ticks.ban)
        XCTAssertFalse(sheet.ticks.observer)
        banSwitch.isOn = false
        banSwitch.sendActions(for: .valueChanged)
        XCTAssertTrue(observerSwitch.isEnabled)
        XCTAssertFalse(observerSwitch.isOn)
    }

    /// Rule 7: the sheet's words, in its order: More actions, the boxes, all off, Continue, Cancel; none for several
    /// members.
    func testTheSheetShowsItsBoxesOffWithTheAuthorsNameThenContinueAndCancel() throws {
        let offer = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user, id: 0x29)))
        var performed: [GroupModerationSheet.Ticks] = []
        var cancelled = 0
        let sheet = GroupModerationSheetController(offer: offer, perform: { performed.append($0) },
                                                   cancelled: { cancelled += 1 })
        sheet.loadViewIfNeeded()
        XCTAssertEqual(sheet.boxTitles, [String(localized: "chat_report_action"),
                                         String(localized: "air_group_moderation_delete_all_from", NameDisplay.isolate("Amina")),
                                         String(localized: "air_group_moderation_ban_who", NameDisplay.isolate("Amina")),
                                         String(localized: "group_role_make_observer")])
        XCTAssertEqual(sheet.headingText, String(localized: "air_group_moderation_more_actions"))
        for box in offer.sheet.boxes {
            XCTAssertEqual(sheet.box(box)?.accessorySwitch?.isOn, false, "\(box) is on")
        }
        XCTAssertEqual(sheet.continueButton.accessibilityLabel, String(localized: "air_group_moderation_continue"))
        XCTAssertEqual(sheet.cancelButton.accessibilityLabel, String(localized: "alert_cancel"))

        let deleteAll = try XCTUnwrap(sheet.box(kOCTGroupModerationBoxDeleteAll)?.accessorySwitch)
        deleteAll.isOn = true
        deleteAll.sendActions(for: .valueChanged)
        sheet.continueButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(performed.count, 1)
        XCTAssertEqual(performed.first?.deleteAll, true)
        XCTAssertEqual(performed.first?.ban, false)
        XCTAssertEqual(cancelled, 0)

        let several = try XCTUnwrap(self.offered(2, try text(GroupModerationSheetTests.user, id: 0x2A),
                                               try text(GroupModerationSheetTests.user2, id: 0x2B, name: "Yusuf", peer: 4)))
        let plain = GroupModerationSheetController(offer: several, perform: { _ in }, cancelled: { cancelled += 1 })
        plain.loadViewIfNeeded()
        XCTAssertEqual(plain.titleText, String(localized: "air_delete_messages_question", 2))
        XCTAssertEqual(plain.boxTitles, [])
        XCTAssertNil(plain.headingText)
        plain.cancelButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(cancelled, 1)
    }

    // MARK: - What Continue makes (rule 8, step 1)

    func testContinueMakesTheDeletionOfEachMessageWithWhatGoesWithItThenDeleteAllFromThenTheBan() throws {
        let offer = try XCTUnwrap(offered(1, try file(GroupModerationSheetTests.user, id: GroupModerationSheetTests.photo),
                                        try text(GroupModerationSheetTests.user, id: 0x1D)))
        var ticks = GroupModerationSheet.Ticks()
        ticks.deleteAll = true
        ticks.setBan(true)
        let sent = try entries(of: GroupModerationSheet.action(offer, ticks))
        XCTAssertEqual(sent.map { $0.kind }, [.deletion, .deletion, .purge, .ban])
        XCTAssertEqual(sent[0].anchorKind, .file)
        XCTAssertEqual(sent[0].anchorHex.uppercased(), GroupModerationSheetTests.photo)
        XCTAssertEqual(sent[1].anchorKind, .text)
        XCTAssertEqual(sent[1].textId, 0x1D)
        XCTAssertEqual(sent.map { $0.keyHex }, Array(repeating: GroupModerationSheetTests.user, count: 4))
    }

    func testWithNoBoxOnContinueMakesTheDeletionsAloneAndSeveralAuthorsHaveNoPurgeNorBan() throws {
        let one = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user, id: 0x1E)))
        XCTAssertEqual(try entries(of: GroupModerationSheet.action(one, GroupModerationSheet.Ticks())).map { $0.kind },
                       [.deletion])

        let several = try XCTUnwrap(offered(2, try text(GroupModerationSheetTests.user, id: 0x1F),
                                          try text(GroupModerationSheetTests.user2, id: 0x20, name: "Yusuf", peer: 4)))
        var all = GroupModerationSheet.Ticks()
        all.deleteAll = true
        all.report = true
        all.observer = true
        all.setBan(true)
        let sent = try entries(of: GroupModerationSheet.action(several, all))
        XCTAssertEqual(sent.map { $0.kind }, [.deletion, .deletion])
        XCTAssertEqual(sent.map { $0.keyHex }, [GroupModerationSheetTests.user, GroupModerationSheetTests.user2])
    }

    // MARK: - The rest of rule 8, in its order, or nothing of it

    func testTheRestOfRule8ComesInItsOrderOnceTheEntriesWent() throws {
        let one = try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user, id: 0x22)))
        var ticks = GroupModerationSheet.Ticks()
        ticks.report = true
        ticks.observer = true
        let steps = Steps(groups)
        GroupModerationSheet.proceed(one, ticks, chat: chat, groups: groups, steps: steps)
        XCTAssertEqual(groups.moderations.count, 1, "the entries went")
        XCTAssertEqual(steps.log, ["observer \(GroupModerationSheetTests.user) after 1", "report after 1", "done"])
        XCTAssertEqual(groups.removedBanned.count, 0, "no ban, no removal")

        // With Ban on, no Make observer: the ban removes them. Report still opens, before the toast.
        var every = GroupModerationSheet.Ticks()
        every.report = true
        every.setBan(true)
        every.observer = true
        let everySteps = Steps(groups)
        GroupModerationSheet.proceed(try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user2, id: 0x24,
                                                                       name: "Yusuf", peer: 4))),
                                     every, chat: chat, groups: groups, steps: everySteps)
        XCTAssertEqual(everySteps.log, ["report after 2",
                                         "say " + String(localized: "air_group_moderation_banned_toast",
                                                         NameDisplay.isolate("Yusuf")) + " after 2",
                                         "done"])
        XCTAssertEqual(groups.removedBanned.count, 1)

        // A box the sheet does not offer does nothing, and nothing else is said.
        let several = try XCTUnwrap(offered(2, try text(GroupModerationSheetTests.user, id: 0x27),
                                          try text(GroupModerationSheetTests.user2, id: 0x28, name: "Yusuf", peer: 4)))
        let plain = Steps(groups)
        GroupModerationSheet.proceed(several, every, chat: chat, groups: groups, steps: plain)
        XCTAssertEqual(plain.log, ["done"])
        XCTAssertEqual(groups.removedBanned.count, 1)
    }

    /// Rule 8 in its order: the entries; once they went, ours by `01 42`; once ours went, the author of the ban removed;
    /// then the rest.
    func testOursGoOnceTheEntriesWentAndTheAuthorIsRemovedOnceOursWent() throws {
        let ours = try text(nil, id: 0x21)
        let two = try XCTUnwrap(offered(2, ours, try text(GroupModerationSheetTests.user, id: 0x23)))
        var ban = GroupModerationSheet.Ticks()
        ban.setBan(true)
        let steps = Steps(groups)
        steps.holdsOwn = true
        GroupModerationSheet.proceed(two, ban, chat: chat, groups: groups, steps: steps)
        XCTAssertEqual(groups.moderations.count, 1, "the entries went")
        XCTAssertEqual(steps.log, ["own \(ids([ours])) after 1, 0 removed"])
        XCTAssertEqual(groups.removedBanned.count, 0, "the author not removed before ours went")

        steps.ownEnded()
        XCTAssertEqual(groups.removedBanned.count, 1, "removed once ours went")
        XCTAssertEqual(steps.log, ["own \(ids([ours])) after 1, 0 removed",
                                    "say " + String(localized: "air_group_moderation_banned_toast",
                                                    NameDisplay.isolate("Amina")) + " after 1",
                                    "done"])

        // With none of ours, the removal comes right after the entries, then the rest.
        let none = Steps(groups)
        GroupModerationSheet.proceed(try XCTUnwrap(offered(1, try text(GroupModerationSheetTests.user2, id: 0x2B,
                                                                       name: "Yusuf", peer: 4))),
                                     ban, chat: chat, groups: groups, steps: none)
        XCTAssertEqual(groups.removedBanned.count, 2)
        XCTAssertEqual(none.log, ["say " + String(localized: "air_group_moderation_banned_toast",
                                                   NameDisplay.isolate("Yusuf")) + " after 2",
                                   "done"])
    }

    func testNothingOfRule8IsDoneWhenTheEntriesCannotBeMadeAndAToastSaysWhy() throws {
        var ticks = GroupModerationSheet.Ticks()
        ticks.report = true
        ticks.observer = true
        ticks.setBan(true)
        let offer = try XCTUnwrap(offered(2, try text(GroupModerationSheetTests.user, id: 0x25), try text(nil, id: 0x26)))

        groups.moderationResult = .notConnected
        let offline = Steps(groups)
        GroupModerationSheet.proceed(offer, ticks, chat: chat, groups: groups, steps: offline)
        XCTAssertEqual(offline.log, ["say " + String(localized: "group_error_disconnected") + " after 1", "not done"])

        // Our role changed meanwhile.
        groups.moderationResult = .notAllowed
        let refused = Steps(groups)
        GroupModerationSheet.proceed(offer, ticks, chat: chat, groups: groups, steps: refused)
        XCTAssertEqual(refused.log, ["say " + String(localized: "air_group_moderation_not_done") + " after 2", "not done"])
        XCTAssertEqual(groups.removedBanned.count, 0)

        // The words of each result.
        XCTAssertNil(GroupModerationSheet.notDoneWords(.done))
        XCTAssertEqual(GroupModerationSheet.notDoneWords(.notConnected), String(localized: "group_error_disconnected"))
        XCTAssertEqual(GroupModerationSheet.notDoneWords(.notAllowed), String(localized: "air_group_moderation_not_done"))
        XCTAssertEqual(GroupModerationSheet.notDoneWords(.failed), String(localized: "air_group_moderation_not_done"))
        XCTAssertEqual(GroupModerationSheet.banWords(.done, ban: true, name: "Yusuf"),
                       String(localized: "air_group_moderation_banned_toast", NameDisplay.isolate("Yusuf")))
        XCTAssertEqual(GroupModerationSheet.banWords(.done, ban: false, name: "Yusuf"),
                       String(localized: "air_group_moderation_unbanned_toast", NameDisplay.isolate("Yusuf")))
        XCTAssertEqual(GroupModerationSheet.banWords(.notAllowed, ban: false, name: "Yusuf"),
                       String(localized: "air_group_moderation_not_done"))
        XCTAssertEqual(GroupModerationSheet.banWords(.notConnected, ban: true, name: "Yusuf"),
                       String(localized: "group_error_disconnected"))
    }

    // MARK: - The group's screen

    /// Rule 6: Delete on a member's message opens the sheet in place of today's question, from the menu of the message,
    /// for a manager of a group that is connected; today's question asks a member who is not a manager.
    func testDeleteOfAMembersMessageOpensTheSheetInPlaceOfTodaysQuestion() throws {
        let theirs = try text(GroupModerationSheetTests.user, id: 0x2C)
        let screen = try open()
        screen.confirmDelete(of: theirs, sourceView: screen.view)
        let sheet = try XCTUnwrap(windows.last?.rootViewController?.presentedViewController as? GroupModerationSheetController,
                                  "today's question asked a manager")
        XCTAssertEqual(sheet.offer.chosen, 1)
        XCTAssertEqual(ids(sheet.offer.members), ids([theirs]))
        XCTAssertEqual(groups.deletedForEveryone + groups.deletedHere, [], "Delete deleted before it asked")
        // The sheet in place, then let go, before the next Delete.
        settle(0.6)
        windows.last?.rootViewController?.dismiss(animated: false)
        settle(0.3)

        groups.selfRoles[GroupModerationSheetTests.groupNumber] = .user
        screen.confirmDelete(of: theirs, sourceView: screen.view)
        let question = try XCTUnwrap(windows.last?.rootViewController?.presentedViewController as? UIAlertController,
                                     "a member got the sheet")
        XCTAssertEqual(question.actions.map { $0.title ?? "" },
                       [String(localized: "delete_single_message"), String(localized: "alert_cancel")])
    }

    // MARK: - Helpers

    /// Each step of rule 8 as the screen is told it, with how many moderations the group made by then.
    private final class Steps: GroupModerationSteps {
        private weak var groups: OCTSubmanagerGroupsMock?
        private(set) var log: [String] = []
        /// Ours are held, as a task that has not ended, until ownEnded.
        var holdsOwn = false
        private var ownThen: (() -> Void)?

        init(_ groups: OCTSubmanagerGroupsMock) {
            self.groups = groups
        }

        private var made: Int {
            return groups?.moderations.count ?? -1
        }

        func deleteOwn(_ own: [OCTMessageAbstract], then: @escaping () -> Void) {
            let removed = groups?.removedBanned.count ?? -1
            log.append("own \(own.map { $0.uniqueIdentifier ?? "" }) after \(made), \(removed) removed")
            if holdsOwn {
                ownThen = then
            }
            else {
                then()
            }
        }

        func ownEnded() {
            let then = ownThen
            ownThen = nil
            then?()
        }

        func makeObserver(key: String) {
            log.append("observer \(key) after \(made)")
        }

        func report() {
            log.append("report after \(made)")
        }

        func say(_ words: String) {
            log.append("say \(words) after \(made)")
        }

        func done() {
            log.append("done")
        }

        func notDone() {
            log.append("not done")
        }
    }

    private func offered(_ chosen: Int, _ rows: OCTMessageAbstract...) -> GroupModerationSheet.Offer? {
        return GroupModerationSheet.offer(rows: rows, chosen: chosen, chat: chat, groups: groups)
    }

    private func ids(_ rows: [OCTMessageAbstract]) -> [String] {
        return rows.map { $0.uniqueIdentifier ?? "" }
    }

    /// The entries of an action, each made as a device that holds nothing makes it.
    private func entries(of action: OCTGroupModerationAction) throws -> [OCTGroupModerationEntry] {
        let store = try GroupTestBed.appClass("OCTGroupModerationStore", as: OCTGroupModerationStore.Type.self).init()
        return (0..<action.count).compactMap { action.entry(at: $0, store: store, now: 1_800_000_000) }
    }

    /// A member toxcore lists, as objcTox stores one.
    private func peer(_ peerId: Int32, _ key: String, role: OCTToxGroupRole, name: String) throws {
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        peer.peerRole = Int32(role.rawValue)
        try write { self.realmManager.realm.add(peer) }
    }

    /// The member of that number is no longer listed.
    private func gone(_ peerId: Int32) throws {
        let realm: RLMRealm = realmManager.realm
        let peerClass = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
        let found = peerClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND peerId == %d",
                                                                   chat.uniqueIdentifier, peerId))
        try write {
            realm.deleteObjects(found)
        }
    }

    /// A text of the group as objcTox stores it: ours (`author` nil) with no peer, a member's live text with their
    /// number and, on its row, the key of its author.
    private func text(_ author: String?, id: OCTToxMessageId, name: String? = "Amina",
                      peer: Int32 = 2) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Words \(id)"
        messageText.isDelivered = true
        messageText.messageId = id
        messageText.groupPeerName = author == nil ? nil : name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = messageText
        return try keep(message, author: author, peer: peer)
    }

    /// A file of the group with its 32-byte id: ours, or a member's with the key of its author on the file.
    private func file(_ author: String?, id: String, peer: Int32 = 2) throws -> OCTMessageAbstract {
        let messageFile = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = "photo.jpg"
        messageFile.groupMsgIdHashHex = id
        messageFile.groupSenderPubkey = author
        messageFile.groupPeerName = author == nil ? nil : "Amina"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageFile = messageFile
        return try keep(message, author: author, peer: peer)
    }

    private var clock: TimeInterval = 1_800_000_000

    private func keep(_ message: OCTMessageAbstract, author: String?, peer: Int32) throws -> OCTMessageAbstract {
        clock += 1
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = clock
        message.sortTimestamp = clock
        if let author = author {
            message.groupSenderPeerId = peer
            message.senderUniqueIdentifier = "peer-\(peer)"
            if message.messageText != nil, !author.isEmpty {
                message.groupPrivatePeerPubkey = author
            }
        }
        realmManager.add(message)
        return message
    }

    private func write(_ body: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        body()
        try realm.commitWriteTransaction()
    }

    /// The group's screen in a navigation stack in a window of the app's scene: a window of no scene never shows.
    private func open() throws -> ChatGroupController {
        let realm: RLMRealm = realmManager.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietScreen()
        kept += [objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        settle(0.6)
        return screen
    }

    /// The main run loop for `seconds`: a presentation or a dismissal in progress ends.
    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }
}

private final class QuietScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
