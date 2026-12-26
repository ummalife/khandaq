// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md sections 9 and 10.2): where a group's moderation meets the member's sheet and
 page and the group's settings, over the submanager of the unit tests (OCTSubmanagerGroupsMock). The founder's Make
 moderator and Make member stand first among the changes of role while its word stands, and Ban, or Unban for a key
 banned here, right after Remove from the group, last when Remove is not offered: a ban needs no peer number (rules 43
 and 52, Q19). Ban asks once in the danger colour, then makes the ban, removes the member and says so; Unban asks once
 with no message; one that cannot be made is told as rule 8 says, and the screen is read again (Q18). The founder's
 items are asked as a change of role is, then of the founder's contact, and its answer is told without Undo. The
 settings show Banned to a founder or a moderator while a key is banned here, and it opens the list: the newest ban
 first, by the name this device saw for its key, else the first 8 characters of the key, with the day of the ban, the
 key and Unban; "No one is banned" once the last goes; the list goes once we are no manager (rules 44 and 45). The
 cases of Android's GroupModerationMenuTest, and the screens of its GroupModerationScreensTest.
 */
final class GroupModerationScreensTests: XCTestCase {
    private static let groupNumber: Int32 = 43
    private static let chatId = String(repeating: "C7", count: 32)
    private static let founderKey = String(repeating: "F1", count: 32)
    private static let moderatorKey = String(repeating: "D2", count: 32)
    private static let aminaKey = String(repeating: "A3", count: 32)
    private static let bilalKey = String(repeating: "B4", count: 32)
    private static let readerKey = String(repeating: "E5", count: 32)
    /// A key of no member of the world: this device saw no name for it.
    private static let strangerKey = "5D17" + String(repeating: "0", count: 60)
    /// The items of a member toxcore lists, not a contact, before the changes of role.
    private static let first: [AirGroupMemberItem] = [.write, .add, .mute, .hide, .details]

    private var directories: [URL] = []
    private var windows: [UIWindow] = []
    /// What the toasts said, in their order (AirToast.post).
    private var said: [String] = []
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        said = []
        postBefore = AirToast.post
        AirToast.post = { [weak self] notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                // A toast says its words once it has shown, attributed to wait for what VoiceOver says (APP-13 i7).
                let words = (argument as? NSAttributedString)?.string ?? (argument as? String)
                self?.said.append(words ?? String(describing: argument))
            }
        }
    }

    override func tearDown() {
        if let post = postBefore {
            AirToast.post = post
        }
        postBefore = nil
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    // MARK: - Where the items stand (rules 43 and 52, Q19)

    func testTheFoundersItemsComeFirstAmongTheChangesOfRoleAndBanRightAfterRemove() {
        // A moderator with the founder's word, on a member: Make moderator of the founder, then Make observer.
        var member = facts(ours: .moderator, theirs: .user)
        member.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(member),
                       Self.first + [.founderMakeModerator, .makeObserver, .remove, .ban])

        // On an observer: Make moderator of the founder, then Make member.
        var observer = facts(ours: .moderator, theirs: .observer)
        observer.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(observer),
                       Self.first + [.founderMakeModerator, .makeMember, .remove, .ban])

        // On a moderator: Make member of the founder alone; a moderator neither removes nor bans another.
        var moderator = facts(ours: .moderator, theirs: .moderator)
        moderator.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(moderator), Self.first + [.founderMakeMember])

        // Without the word, the changes of role of today.
        member.founderWord = false
        XCTAssertEqual(AirGroupMemberMenu.items(member), Self.first + [.makeObserver, .remove, .ban])

        // The founder on a moderator: its own changes of role, Remove, then Ban.
        var byFounder = facts(ours: .founder, theirs: .moderator)
        byFounder.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(byFounder), Self.first + [.makeMember, .makeObserver, .remove, .ban])
    }

    func testBanNeedsNoPeerNumberAndUnbanTakesItsPlace() {
        // Not listed now: no change of role, no Remove, and Ban last; their role is the one kept, else member.
        var away = facts(ours: .moderator, theirs: .user)
        away.listed = false
        away.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(away), [.add, .mute, .hide, .details, .ban])
        away.banned = true
        XCTAssertEqual(AirGroupMemberMenu.items(away).last, .unban)
        XCTAssertFalse(AirGroupMemberMenu.items(away).contains(.ban))
        // Kept as a moderator: not for a moderator.
        away.role = .moderator
        XCTAssertFalse(AirGroupMemberMenu.items(away).contains(.unban))

        // Not while the group is not connected, nor for a member who is not a manager, nor without their key.
        var offline = facts(ours: .founder, theirs: .user)
        offline.connected = false
        XCTAssertEqual(AirGroupMemberMenu.items(offline), Self.first + [.makeModerator, .makeObserver, .remove])
        var plain = facts(ours: .user, theirs: .user)
        plain.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(plain), Self.first)
        var observer = facts(ours: .observer, theirs: .user)
        observer.founderWord = true
        XCTAssertEqual(AirGroupMemberMenu.items(observer), [.add, .mute, .hide, .details])
        var keyless = facts(ours: .founder, theirs: .user)
        keyless.key = false
        XCTAssertEqual(AirGroupMemberMenu.items(keyless), [.write, .makeModerator, .makeObserver, .remove])

        // What the settings' contract builds knows nothing of the moderation: no item of it.
        var contract = AirGroupMemberFacts()
        contract.selfRole = .founder
        XCTAssertEqual(AirGroupMemberMenu.items(contract), Self.first + [.makeModerator, .makeObserver, .remove])
    }

    func testTheNewItemsAreNoChangeThatToxcoreMakesHereAndTheFoundersNameTheRoleItIsAskedFor() {
        XCTAssertEqual(AirGroupMemberItem.ban.title, String(localized: "air_group_moderation_ban"))
        XCTAssertEqual(AirGroupMemberItem.unban.title, String(localized: "air_group_moderation_unban"))
        XCTAssertEqual(AirGroupMemberItem.founderMakeModerator.title, AirGroupMemberAction.makeModerator.title)
        XCTAssertEqual(AirGroupMemberItem.founderMakeMember.title, AirGroupMemberAction.makeUser.title)
        for item in [AirGroupMemberItem.ban, .unban, .founderMakeModerator, .founderMakeMember] {
            XCTAssertNil(item.action, item.rawValue)
        }
        XCTAssertEqual(AirGroupMemberItem.founderMakeModerator.founderRole, .moderator)
        XCTAssertEqual(AirGroupMemberItem.founderMakeMember.founderRole, .user)
        for item in [AirGroupMemberItem.ban, .unban, .makeModerator, .makeMember, .remove] {
            XCTAssertNil(item.founderRole, item.rawValue)
        }
    }

    // MARK: - Ban and Unban on the sheet and the page (rules 8, 43 and 44, Q18)

    /// The member's sheet shows Ban in the danger colour, as Remove from the group; the founder's items are not.
    func testTheSheetShowsBanInTheDangerColourAsRemove() throws {
        let world = try self.world(role: .moderator)
        world.groups.founderWordChats = [world.chat.uniqueIdentifier]
        let (host, sheet) = try self.sheet(world)
        sheet.present(for: try member(Self.aminaKey, in: world), from: host.view)
        let menu = try asked()
        let items: [AirGroupMemberItem] = Self.first + [.founderMakeModerator, .makeObserver, .remove, .ban]
        XCTAssertEqual(menu.actions.map { $0.accessibilityIdentifier ?? "" },
                       items.map { "air.group.member.item." + $0.rawValue } + [""])
        XCTAssertEqual(menu.actions.map { $0.title ?? "" },
                       items.map { $0.title } + [String(localized: "alert_cancel")])
        let styles: [UIAlertActionStyle] = items.map { $0 == .remove || $0 == .ban ? .destructive : .default }
        XCTAssertEqual(menu.actions.map { $0.style }, styles + [.cancel])
        try answer(menu, String(localized: "alert_cancel"))
        XCTAssertEqual(world.groups.moderations.count, 0)
    }

    func testBanIsAskedOnceThenMadeTheMemberRemovedAndToldByAToast() throws {
        let world = try self.world(role: .moderator)
        let (host, sheet) = try self.sheet(world)
        var changed = 0
        sheet.onMembersChanged = {
            changed += 1
        }
        let amina = try member(Self.aminaKey, in: world)
        let facts = sheet.facts(of: amina)
        XCTAssertTrue(facts.connected)
        XCTAssertFalse(facts.banned)
        XCTAssertFalse(facts.founderWord)
        XCTAssertEqual(sheet.offered(for: amina), Self.first + [.makeObserver, .remove, .ban])

        sheet.run(.ban, on: amina, from: host.view, rect: nil)
        let question = try asked()
        XCTAssertEqual(question.preferredStyle, .actionSheet)
        XCTAssertEqual(question.title,
                       String(localized: "air_group_moderation_ban_question", NameDisplay.isolate("Amina")))
        XCTAssertEqual(question.message, String(localized: "air_group_moderation_ban_message"))
        XCTAssertEqual(question.actions.map { $0.title ?? "" },
                       [String(localized: "air_group_moderation_ban"), String(localized: "alert_cancel")])
        XCTAssertEqual(question.actions.map { $0.style }, [.destructive, .cancel])
        XCTAssertEqual(world.groups.moderations.count, 0, "Ban made the ban before it asked")

        try answer(question, String(localized: "air_group_moderation_ban"))
        XCTAssertEqual(world.groups.moderations.count, 1)
        let made = try XCTUnwrap(world.groups.moderations.last)
        let entries = try self.entries(of: made)
        XCTAssertEqual(entries.map { $0.kind }, [.ban])
        XCTAssertEqual(entries.map { $0.keyHex }, [Self.aminaKey])
        XCTAssertEqual(world.groups.removedBanned.count, 1, "the member banned was not removed")
        XCTAssertTrue(world.groups.removedBanned.first === made)
        XCTAssertEqual(lastSaid(), String(localized: "air_group_moderation_banned_toast", NameDisplay.isolate("Amina")))
        XCTAssertEqual(changed, 1, "the screen was not read again")

        // A ban that cannot be made removes nobody, says why in the words of rule 8, and the screen is read again.
        world.groups.moderationResult = .notConnected
        sheet.run(.ban, on: amina, from: host.view, rect: nil)
        try answer(try asked(), String(localized: "air_group_moderation_ban"))
        XCTAssertEqual(world.groups.moderations.count, 2)
        XCTAssertEqual(world.groups.removedBanned.count, 1, "a ban not made removed the member")
        XCTAssertEqual(lastSaid(), String(localized: "group_error_disconnected"))
        XCTAssertEqual(changed, 2)
        world.groups.moderationResult = .failed
        sheet.run(.ban, on: amina, from: host.view, rect: nil)
        try answer(try asked(), String(localized: "air_group_moderation_ban"))
        XCTAssertEqual(world.groups.moderations.count, 3)
        XCTAssertEqual(world.groups.removedBanned.count, 1)
        XCTAssertEqual(lastSaid(), String(localized: "air_group_moderation_not_done"))
        XCTAssertEqual(changed, 3)

        // Cancel makes nothing.
        sheet.run(.ban, on: amina, from: host.view, rect: nil)
        try answer(try asked(), String(localized: "alert_cancel"))
        XCTAssertEqual(world.groups.moderations.count, 3)
        XCTAssertEqual(changed, 3)
    }

    func testUnbanTakesBansPlaceForAKeyBannedHereAndIsAskedOnce() throws {
        let world = try self.world(role: .moderator)
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [ban(Self.aminaKey, at: 1_800_000_000)]
        let (host, sheet) = try self.sheet(world)
        let amina = try member(Self.aminaKey, in: world)
        XCTAssertTrue(sheet.facts(of: amina).banned)
        XCTAssertEqual(sheet.offered(for: amina), Self.first + [.makeObserver, .remove, .unban])
        XCTAssertFalse(sheet.facts(of: try member(Self.bilalKey, in: world)).banned)

        sheet.run(.unban, on: amina, from: host.view, rect: nil)
        let question = try asked()
        XCTAssertEqual(question.preferredStyle, .actionSheet)
        XCTAssertEqual(question.title,
                       String(localized: "air_group_moderation_unban_question", NameDisplay.isolate("Amina")))
        XCTAssertNil(question.message)
        XCTAssertEqual(question.actions.map { $0.title ?? "" },
                       [String(localized: "air_group_moderation_unban"), String(localized: "alert_cancel")])
        XCTAssertEqual(question.actions.map { $0.style }, [.default, .cancel])
        XCTAssertEqual(world.groups.moderations.count, 0, "Unban made the unban before it asked")

        try answer(question, String(localized: "air_group_moderation_unban"))
        let entries = try self.entries(of: try XCTUnwrap(world.groups.moderations.last))
        XCTAssertEqual(entries.map { $0.kind }, [.unban])
        XCTAssertEqual(entries.map { $0.keyHex }, [Self.aminaKey])
        XCTAssertEqual(world.groups.removedBanned.count, 0, "an unban removed somebody")
        XCTAssertEqual(lastSaid(),
                       String(localized: "air_group_moderation_unbanned_toast", NameDisplay.isolate("Amina")))
    }

    /// The member's own page offers the founder's items and Ban as their sheet does, Ban in the danger colour.
    func testThePageOffersTheFoundersItemsAndBanAsTheSheetDoes() throws {
        let world = try self.world(role: .moderator)
        world.groups.founderWordChats = [world.chat.uniqueIdentifier]
        let amina = try member(Self.aminaKey, in: world)
        let page = AirGroupMemberPageController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat, member: amina,
                                                submanagerGroups: world.groups,
                                                submanagerObjects: OCTSubmanagerObjectsMock(realm: world.realm),
                                                submanagerFriends: OCTSubmanagerFriendsMock())
        page.loadViewIfNeeded()
        let prefix = "air.group.memberPage.item."
        let items = views(in: page.view).compactMap { $0.accessibilityIdentifier }.filter { $0.hasPrefix(prefix) }
        let expected: [AirGroupMemberItem] = [.write, .add, .mute, .hide, .founderMakeModerator, .makeObserver, .remove,
                                              .ban]
        XCTAssertEqual(items, expected.map { prefix + $0.rawValue })
        let banRow = try XCTUnwrap(view(in: page.view, prefix + "ban") as? AirSettingRow)
        XCTAssertEqual(banRow.titleLabel.text, String(localized: "air_group_moderation_ban"))
        XCTAssertEqual(banRow.titleLabel.textColor, KQColor.danger)
        let founders = try XCTUnwrap(view(in: page.view, prefix + "founderMakeModerator") as? AirSettingRow)
        XCTAssertEqual(founders.titleLabel.text, AirGroupMemberAction.makeModerator.title)
        XCTAssertEqual(founders.titleLabel.textColor, KQColor.ink)

        // Banned here: Unban in its place, not in the danger colour.
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [ban(Self.aminaKey, at: 1_800_000_000)]
        peersUpdated(world)
        XCTAssertNil(view(in: page.view, prefix + "ban"))
        let unbanRow = try XCTUnwrap(view(in: page.view, prefix + "unban") as? AirSettingRow)
        XCTAssertEqual(unbanRow.titleLabel.textColor, KQColor.ink)
    }

    // MARK: - The founder's items (rule 52)

    func testTheFoundersItemsAreAskedAsAChangeOfRoleThenOfItsContactAndItsAnswerIsToldWithoutUndo() throws {
        let world = try self.world(role: .moderator)
        world.groups.founderWordChats = [world.chat.uniqueIdentifier]
        let (host, sheet) = try self.sheet(world)
        var changed = 0
        sheet.onMembersChanged = {
            changed += 1
        }
        let amina = try member(Self.aminaKey, in: world)
        XCTAssertTrue(sheet.facts(of: amina).founderWord)
        XCTAssertEqual(sheet.offered(for: amina), Self.first + [.founderMakeModerator, .makeObserver, .remove, .ban])

        let make = AirGroupMemberAction.makeModerator
        let words = make.confirmation(name: "Amina")
        let answers: [(OCTGroupFounderWordOutcome, String)] = [
            (.done, make.doneText(name: "Amina")),
            (.notHere, String(localized: "air_group_author_not_here_format", NameDisplay.isolate("Amina"))),
            (.noAnswer, String(localized: "air_group_moderation_founder_no_answer")),
            (.failed, String(localized: "group_role_set_failed")),
        ]
        for (round, (outcome, told)) in answers.enumerated() {
            world.groups.founderAnswer = outcome
            sheet.run(.founderMakeModerator, on: amina, from: host.view, rect: nil)
            let question = try asked()
            XCTAssertEqual(question.preferredStyle, .actionSheet)
            XCTAssertEqual(question.title, words.title)
            XCTAssertEqual(question.message, words.message)
            XCTAssertEqual(question.actions.map { $0.title ?? "" }, [make.title, String(localized: "alert_cancel")])
            XCTAssertEqual(question.actions.map { $0.style }, [.default, .cancel])
            XCTAssertEqual(world.groups.founderAsks.count, round, "the founder was asked before the question")

            try answer(question, make.title)
            XCTAssertEqual(world.groups.founderAsks.count, round + 1)
            XCTAssertEqual(world.groups.founderAsks.last?.role, .moderator)
            XCTAssertEqual(world.groups.founderAsks.last?.key.uppercased(), Self.aminaKey)
            runMainQueue()
            // The words alone: a toast with Undo says its action after them.
            XCTAssertEqual(lastSaid(), told, "outcome \(outcome.rawValue)")
        }
        XCTAssertEqual(changed, 1, "only a change done reads the screen again")
        XCTAssertEqual(world.groups.moderations.count, 0)
        XCTAssertEqual(world.groups.peerRole(withId: 3, in: world.chat), .user, "the role was changed here")

        // Make member of the founder, for a moderator.
        let moderator = try member(Self.moderatorKey, in: world)
        XCTAssertEqual(sheet.offered(for: moderator), Self.first + [.founderMakeMember])
        world.groups.founderAnswer = .done
        sheet.run(.founderMakeMember, on: moderator, from: host.view, rect: nil)
        let back = try asked()
        XCTAssertEqual(back.title, AirGroupMemberAction.makeUser.confirmation(name: "Moderator").title)
        try answer(back, AirGroupMemberAction.makeUser.title)
        XCTAssertEqual(world.groups.founderAsks.last?.role, .user)
        XCTAssertEqual(world.groups.founderAsks.last?.key.uppercased(), Self.moderatorKey)
        runMainQueue()
        XCTAssertEqual(lastSaid(), AirGroupMemberAction.makeUser.doneText(name: "Moderator"))

        // Gone from the group by the time the question is answered: the founder is asked nothing, and a toast says so
        // (docs/GROUP-SETTINGS.md section 7, rule 4).
        sheet.run(.founderMakeModerator, on: amina, from: host.view, rect: nil)
        let late = try asked()
        try gone(3, in: world)
        let asks = world.groups.founderAsks.count
        try answer(late, make.title)
        runMainQueue()
        XCTAssertEqual(world.groups.founderAsks.count, asks, "the founder was asked of a member not in the group")
        XCTAssertEqual(lastSaid(), String(localized: "air_group_author_not_here_format", NameDisplay.isolate("Amina")))
    }

    // MARK: - Banned in the settings, and its list (rules 44 and 45)

    func testTheSettingsShowBannedToAManagerWhileAKeyIsBannedAndItOpensTheList() throws {
        let world = try self.world(role: .moderator)
        let settings = GroupInfoController(chat: world.chat, submanagerGroups: world.groups, autoDelete: nil)
        let navigation = UINavigationController(rootViewController: settings)
        try show(navigation)
        XCTAssertNil(view(in: settings.view, "air.group.settings.banned"), "Banned with no key banned here")

        // Two bans come while the screen is open: it follows objcTox's word that the members changed.
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [ban(Self.aminaKey, at: 1_800_000_100),
                                                                    ban(Self.strangerKey, at: 1_800_000_000)]
        peersUpdated(world)
        let row = try XCTUnwrap(view(in: settings.view, "air.group.settings.banned") as? AirSettingRow)
        XCTAssertEqual(row.titleLabel.text, String(localized: "air_group_moderation_banned_list"))
        XCTAssertEqual(row.valueLabel.text, AirGroupSettingsText.number(2))
        // Among the group's settings, right after Hide the member list and what it says.
        let order = views(in: settings.view).compactMap { $0.accessibilityIdentifier }
            .filter { $0.hasPrefix("air.group.settings.") }
        let hiddenList = try XCTUnwrap(order.firstIndex(of: "air.group.settings.hiddenList.note"))
        XCTAssertEqual(order.dropFirst(hiddenList + 1).first, "air.group.settings.banned")

        row.sendActions(for: .touchUpInside)
        settle(0.6)
        let list = try XCTUnwrap(navigation.topViewController as? AirGroupBansController, "Banned opened nothing")
        XCTAssertEqual(list.title, String(localized: "air_group_moderation_banned_list"))
        navigation.popViewController(animated: false)
        settle(0.3)

        // Once the last ban goes, the row goes.
        world.groups.moderationBans[world.chat.uniqueIdentifier] = []
        peersUpdated(world)
        XCTAssertNil(view(in: settings.view, "air.group.settings.banned"))

        // The founder has it; a member who is not a manager and an observer do not (rule 45).
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [ban(Self.aminaKey, at: 1_800_000_100)]
        world.groups.selfRoles[Self.groupNumber] = .founder
        let founders = try XCTUnwrap(view(in: try plainSettings(world).view, "air.group.settings.banned")
                                     as? AirSettingRow)
        XCTAssertEqual(founders.valueLabel.text, AirGroupSettingsText.number(1))
        for role in [OCTToxGroupRole.user, .observer] {
            world.groups.selfRoles[Self.groupNumber] = role
            XCTAssertNil(view(in: try plainSettings(world).view, "air.group.settings.banned"), "role \(role.rawValue)")
        }
    }

    func testTheBanListShowsTheNewestBanFirstByTheNameSeenWithItsDayAndUnbansAfterItsQuestion() throws {
        let world = try self.world(role: .moderator)
        let now = UInt64(Date().timeIntervalSince1970)
        // The newest first, as objcTox gives them: one past what a day can say, one of today, one of 2023.
        let future = ban(Self.bilalKey, at: UInt64.max)
        let today = ban(Self.aminaKey, at: now)
        let old = ban(Self.strangerKey, at: 1_700_000_000)
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [future, today, old]
        let (navigation, list) = try bans(world)
        XCTAssertEqual(list.view.accessibilityIdentifier, "air.group.bans")
        XCTAssertEqual(list.title, String(localized: "air_group_moderation_banned_list"))
        XCTAssertEqual(texts(of: list, "air.group.bans.name"), ["Bilal", "Amina", "5D170000"])
        XCTAssertEqual(texts(of: list, "air.group.bans.day"),
                       [String(localized: "air_day_today"),
                        AirDayMark.text(for: Date(timeIntervalSince1970: 1_700_000_000), locale: AppLanguage.locale)],
                       "a day for each ban but the one past what a day can say")
        XCTAssertEqual(texts(of: list, "air.group.bans.key"),
                       [Self.bilalKey, Self.aminaKey, Self.strangerKey].map { AirKeyFormat.lines($0) })
        XCTAssertNil(view(in: list.view, "air.group.bans.none"))
        XCTAssertEqual(AirGroupBansController.keyShown, 8)
        XCTAssertEqual(AirGroupBansController.shownName(seen: nil, key: Self.strangerKey.lowercased()), "5D170000")
        XCTAssertEqual(AirGroupBansController.shownName(seen: "", key: Self.aminaKey), "A3A3A3A3")
        XCTAssertEqual(AirGroupBansController.shownName(seen: "Amina", key: Self.aminaKey), "Amina")

        // Unban asks once, then makes the unban of that key and says so.
        let buttons = unbans(of: list)
        XCTAssertEqual(buttons.count, 3)
        buttons[1].sendActions(for: .touchUpInside)
        let question = try asked()
        XCTAssertEqual(question.title,
                       String(localized: "air_group_moderation_unban_question", NameDisplay.isolate("Amina")))
        XCTAssertNil(question.message)
        XCTAssertEqual(question.actions.map { $0.title ?? "" },
                       [String(localized: "air_group_moderation_unban"), String(localized: "alert_cancel")])
        XCTAssertEqual(question.actions.map { $0.style }, [.default, .cancel])
        XCTAssertEqual(world.groups.moderations.count, 0, "Unban made the unban before it asked")
        try answer(question, String(localized: "air_group_moderation_unban"))
        let entries = try self.entries(of: try XCTUnwrap(world.groups.moderations.last))
        XCTAssertEqual(entries.map { $0.kind }, [.unban])
        XCTAssertEqual(entries.map { $0.keyHex }, [Self.aminaKey])
        XCTAssertEqual(world.groups.removedBanned.count, 0)
        XCTAssertEqual(lastSaid(),
                       String(localized: "air_group_moderation_unbanned_toast", NameDisplay.isolate("Amina")))

        // The list follows the moderation while it is open: one ban less, then none.
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [future, old]
        peersUpdated(world)
        XCTAssertEqual(texts(of: list, "air.group.bans.name"), ["Bilal", "5D170000"])
        world.groups.moderationBans[world.chat.uniqueIdentifier] = []
        peersUpdated(world)
        XCTAssertEqual(texts(of: list, "air.group.bans.name"), [])
        XCTAssertEqual(texts(of: list, "air.group.bans.none"),
                       [String(localized: "air_group_moderation_no_one_banned")])

        // An unban that cannot be made says why, and the list is read again: we are no manager now, and it goes.
        world.groups.moderationBans[world.chat.uniqueIdentifier] = [old]
        peersUpdated(world)
        world.groups.selfRoles[Self.groupNumber] = .user
        world.groups.moderationResult = .notAllowed
        let last = try XCTUnwrap(unbans(of: list).first)
        last.sendActions(for: .touchUpInside)
        try answer(try asked(), String(localized: "air_group_moderation_unban"))
        XCTAssertEqual(lastSaid(), String(localized: "air_group_moderation_not_done"))
        settle(0.6)
        XCTAssertFalse(navigation.viewControllers.contains { $0 === list }, "the list stayed for a member")

        // A list open while we stop being a manager goes too.
        world.groups.selfRoles[Self.groupNumber] = .moderator
        let (again, open) = try bans(world)
        XCTAssertEqual(texts(of: open, "air.group.bans.name"), ["5D170000"])
        world.groups.selfRoles[Self.groupNumber] = .observer
        peersUpdated(world)
        settle(0.6)
        XCTAssertFalse(again.viewControllers.contains { $0 === open }, "the list stayed for an observer")
    }

    // MARK: - The world

    struct World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let groups: OCTSubmanagerGroupsMock

        var realm: RLMRealm {
            return realmManager.realm
        }
    }

    /// A public group of the test's own, connected, in a Realm of the test's own, with our role in it and five members:
    /// its founder, a moderator, Amina and Bilal, and an observer.
    private func world(role: OCTToxGroupRole) throws -> World {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = try directory().appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = Self.groupNumber
        chat.groupName = "Reading circle"
        chat.groupPeerCount = 6
        chat.groupChatIdHex = Self.chatId
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        realmManager.add(chat)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        groups.selfRoles[Self.groupNumber] = role
        let world = World(realmManager: realmManager, chat: chat, groups: groups)
        try addMember(1, "Founder", Self.founderKey, .founder, to: world)
        try addMember(2, "Moderator", Self.moderatorKey, .moderator, to: world)
        try addMember(3, "Amina", Self.aminaKey, .user, to: world)
        try addMember(4, "Bilal", Self.bilalKey, .user, to: world)
        try addMember(5, "Reader", Self.readerKey, .observer, to: world)
        return world
    }

    /// A member as objcTox has them once toxcore listed them: the peer row with their role, and the row that keeps them
    /// by key.
    private func addMember(_ peerId: Int32, _ name: String, _ key: String, _ role: OCTToxGroupRole,
                           to world: World) throws {
        let chatKey: String = world.chat.uniqueIdentifier
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.chatUniqueIdentifier = chatKey
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key
        peer.peerRole = Int32(role.rawValue)
        world.realmManager.add(peer)
        let member = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self).init()
        member.uniqueIdentifier = chatKey + ":" + key.lowercased()
        member.chatUniqueIdentifier = chatKey
        member.publicKeyHex = key.lowercased()
        member.name = name
        member.role = Int32(role.rawValue)
        member.lastSeenDateInterval = Date().timeIntervalSince1970
        world.realmManager.add(member)
    }

    /// toxcore no longer lists the member of that number.
    private func gone(_ peerId: Int32, in world: World) throws {
        let realm = world.realm
        let peerClass = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self)
        let format = "chatUniqueIdentifier == %@ AND peerId == %d"
        let found = peerClass.objects(in: realm, with: NSPredicate(format: format, world.chat.uniqueIdentifier, peerId))
        realm.beginWriteTransaction()
        realm.deleteObjects(found)
        try realm.commitWriteTransaction()
    }

    /// The member of `key` as the group's list has them.
    private func member(_ key: String, in world: World, file: StaticString = #filePath,
                        line: UInt = #line) throws -> AirGroupMember {
        let members = AirGroupMembers.load(chat: world.chat, submanagerGroups: world.groups)
        return try XCTUnwrap(members.first { $0.publicKey.uppercased() == key }, "no member \(key.prefix(8))",
                             file: file, line: line)
    }

    /// What the menu knows of a member toxcore lists, with their key, not a contact, in a group that is connected.
    private func facts(ours: OCTToxGroupRole, theirs: OCTToxGroupRole) -> AirGroupMemberFacts {
        var facts = AirGroupMemberFacts()
        facts.listed = true
        facts.key = true
        facts.connected = true
        facts.name = "Amina"
        facts.selfRole = ours
        facts.role = theirs
        return facts
    }

    /// A ban held here, as the app's copy of the class makes it.
    private func ban(_ key: String, at: UInt64) -> OCTGroupModerationEntry {
        return ModerationClasses.entry.ban(key: OCTNewMemberHistory.data(hex: key) ?? Data(), at: at)
    }

    /// The entries of an action, each made as a device that holds nothing makes it.
    private func entries(of action: OCTGroupModerationAction) throws -> [OCTGroupModerationEntry] {
        let store = try GroupTestBed.appClass("OCTGroupModerationStore", as: OCTGroupModerationStore.Type.self).init()
        return (0..<action.count).compactMap { action.entry(at: $0, store: store, now: 1_800_000_000) }
    }

    /// As objcTox tells of a change of the members of the world's group, a change of its moderation among them, then
    /// what the main queue holds (the screens hear it there).
    private func peersUpdated(_ world: World) {
        let chatKey: String = world.chat.uniqueIdentifier
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chatKey])
        runMainQueue()
    }

    /// Runs what the main queue holds now, and what that puts on it in turn (the answer of the founder's contact).
    private func runMainQueue() {
        let ran = expectation(description: "the main queue ran what it held")
        DispatchQueue.main.async {
            DispatchQueue.main.async {
                ran.fulfill()
            }
        }
        wait(for: [ran], timeout: 2)
    }

    // MARK: - The screens

    /// `root` in a window of the app's scene, at the size of a phone: a window of no scene never shows.
    private func show(_ root: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = root
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        settle(0.6)
    }

    /// The sheet of a member over a screen in a navigation stack, whose view takes its toasts.
    private func sheet(_ world: World) throws -> (UIViewController, AirGroupMemberSheet) {
        let host = UIViewController()
        try show(UINavigationController(rootViewController: host))
        let sheet = AirGroupMemberSheet(host: host, theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                        submanagerGroups: world.groups,
                                        submanagerObjects: OCTSubmanagerObjectsMock(realm: world.realm),
                                        submanagerFriends: OCTSubmanagerFriendsMock())
        return (host, sheet)
    }

    /// The group's settings as opened now, in no window.
    private func plainSettings(_ world: World) throws -> GroupInfoController {
        let settings = GroupInfoController(chat: world.chat, submanagerGroups: world.groups, autoDelete: nil)
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)
        return settings
    }

    /// The ban list, opened over another screen as the settings open it.
    private func bans(_ world: World) throws -> (UINavigationController, AirGroupBansController) {
        let list = AirGroupBansController(chat: world.chat, submanagerGroups: world.groups)
        let navigation = UINavigationController(rootViewController: UIViewController())
        navigation.pushViewController(list, animated: false)
        try show(navigation)
        return (navigation, list)
    }

    /// The Unban of each row of the list, in their order.
    private func unbans(of list: AirGroupBansController) -> [UIControl] {
        return views(in: list.view).filter { $0.accessibilityIdentifier == "air.group.bans.unban" }
            .compactMap { $0 as? UIControl }
    }

    /// The question the latest window of the test shows now.
    private func asked(file: StaticString = #filePath, line: UInt = #line) throws -> UIAlertController {
        return try XCTUnwrap(windows.last?.rootViewController?.presentedViewController as? UIAlertController,
                             "nothing was asked", file: file, line: line)
    }

    /// The answer `title` to the question, as a tap gives it: the question goes, then what the action does runs. A
    /// question still coming up is not taken off, and the next one would not come up ("already presenting"): it
    /// comes up first, and is gone before the action runs.
    private func answer(_ question: UIAlertController, _ title: String, file: StaticString = #filePath,
                        line: UInt = #line) throws {
        let action = try XCTUnwrap(question.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        if let presenting = question.presentingViewController {
            waitUntil(!question.isBeingPresented, "the question did not come up", file: file, line: line)
            presenting.dismiss(animated: false)
            waitUntil(presenting.presentedViewController == nil, "the question did not go", file: file, line: line)
        }
        settle(0.3)
        if let block = action.value(forKey: "handler") as AnyObject? {
            typealias Handler = @convention(block) (UIAlertAction) -> Void
            unsafeBitCast(block, to: Handler.self)(action)
        }
    }

    /// The main run loop for `seconds`: a presentation or a dismissal in progress ends.
    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }

    /// The main run loop until `condition` holds, for 30 seconds at most.
    private func waitUntil(_ condition: @autoclosure () -> Bool, _ what: String, file: StaticString = #filePath,
                           line: UInt = #line) {
        let deadline = Date(timeIntervalSinceNow: 30)
        while !condition(), Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }

    /// The words of the last toast. A toast says them once it has shown, its fade in done (APP-13 i7): the main
    /// run loop turns for that first.
    private func lastSaid() -> String? {
        settle(KQMotion.state + 0.3)
        return said.last
    }

    private func directory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-moderation-screens-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        return directory
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }

    /// The words of the labels of `identifier` on the screen, in their order.
    private func texts(of screen: UIViewController, _ identifier: String) -> [String] {
        return views(in: screen.view).filter { $0.accessibilityIdentifier == identifier }
            .compactMap { ($0 as? UILabel)?.text }
    }
}
