// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 docs/GROUP-SETTINGS.md version 2 on iOS (X-3): what a member and the founder see of the password and the limit
 (section 6, the 11 `view` cases), the member menu (section 7, the 21 `menu` and 19 `bot` cases), and leaving a group
 with its history kept or deleted (section 8, the 9 `leave` cases), from tools/groups/group_settings_v2_vectors.json;
 the English words of the keys they use; and the screens that show them: Group settings of a member, of the founder
 while the group is disconnected and of a group that has not synced here (section 6, rule 6), and the dossier of such a
 group and of one left with its history.
 */
final class GroupSettingsContractTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AppLanguage.set("en")
        super.tearDown()
    }

    // MARK: - The vectors

    func testTheViewsOfTheVectors() throws {
        let cases = try vectorCases("view")
        XCTAssertEqual(cases.count, 11)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let group = try XCTUnwrap(item["group"] as? [String: Any], name)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
            let view = AirGroupSettingsView.make(founder: group["founder"] as? Bool ?? false,
                                                 connected: group["connected"] as? Bool ?? false,
                                                 hasPassword: !((group["password"] as? String) ?? "").isEmpty,
                                                 peerLimit: group["peerLimit"] as? Int ?? 0,
                                                 peers: group["peers"] as? Int ?? 0,
                                                 asksPassword: group["asksPassword"] as? Bool ?? false)
            var rows: [[String: AnyHashable]] = []
            let value: String
            switch view.password {
                case .none:
                    value = "none"
                case .set:
                    value = "set"
                case .refused:
                    value = "refused"
            }
            rows.append(["row": "password", "value": value, "opens": view.opens, "enabled": view.enabled,
                         "enterPassword": view.enterPassword])
            if view.limitRow {
                rows.append(["row": "limit", "value": view.limit > 0 ? AnyHashable(view.limit) : AnyHashable("null"),
                             "opens": view.opens, "enabled": view.enabled])
            }
            let wanted = try XCTUnwrap(expect["rows"] as? [[String: Any]], name).map { row -> [String: AnyHashable] in
                var out: [String: AnyHashable] = [:]
                for (key, value) in row {
                    out[key] = value is NSNull ? AnyHashable("null") : ((value as? AnyHashable) ?? AnyHashable("null"))
                }
                return out
            }
            XCTAssertEqual(rows, wanted, name)
            var notes: [String] = []
            if view.passwordNote {
                notes.append("passwordNote")
            }
            if view.full {
                notes.append("full")
            }
            XCTAssertEqual(notes, expect["notes"] as? [String], name)
        }
    }

    func testTheMenusOfTheVectors() throws {
        let cases = try vectorCases("menu")
        XCTAssertEqual(cases.count, 21)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let member = try XCTUnwrap(item["member"] as? [String: Any], name)
            var facts = AirGroupMemberFacts()
            facts.isSelf = member["self"] as? Bool ?? false
            facts.groupLeft = member["groupLeft"] as? Bool ?? false
            facts.listed = member["listed"] as? Bool ?? false
            facts.key = member["key"] as? Bool ?? false
            facts.contact = member["contact"] as? Bool ?? false
            facts.id = member["id"] as? Bool ?? false
            facts.muted = member["muted"] as? Bool ?? false
            facts.hidden = member["hidden"] as? Bool ?? false
            facts.name = member["name"] as? String ?? ""
            facts.role = try role(member["role"], name)
            facts.selfRole = try role(member["selfRole"], name)
            XCTAssertEqual(AirGroupMemberMenu.items(facts).map { $0.rawValue }, item["expect"] as? [String], name)
            // KHANDAQ (GRP-02, rule 5): the member's own page shows their key while they are not a contact.
            let page = try XCTUnwrap(item["page"] as? [String: Any], name)
            XCTAssertEqual(AirGroupMemberMenu.pageShowsKey(facts), try XCTUnwrap(page["keyBox"] as? Bool, name), name)
        }
    }

    func testTheNamesOfTestClientsOfTheVectors() throws {
        let cases = try vectorCases("bot")
        XCTAssertEqual(cases.count, 19)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let text = try XCTUnwrap(item["text"] as? String, name)
            XCTAssertEqual(AirAutomatedClient.isName(text), item["expect"] as? Bool, name)
        }
    }

    /// Each `leave` case step by step through what the dossier runs (AirGroupLeave), on the demo's submanager.
    func testTheLeavingOfTheVectors() throws {
        let cases = try vectorCases("leave")
        XCTAssertEqual(cases.count, 9)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let inviteOnly = item["privacy"] as? String == "inviteOnly"
            let (groups, chat) = try leavingGroup(inviteOnly: inviteOnly, history: item["history"] as? Int ?? 0)
            let steps = try XCTUnwrap(item["steps"] as? [[String: Any]], name)
            let expected = try XCTUnwrap(item["expect"] as? [[String: Any]], name)
            XCTAssertEqual(steps.count, expected.count, name)
            var current: OCTChat? = chat
            for (index, (step, expect)) in zip(steps, expected).enumerated() {
                let at = "\(name), step \(index + 1)"
                let leavesBefore = groups.leaves
                let event = try XCTUnwrap(step["event"] as? String, at)
                var asked: [String: Any]?
                switch event {
                    case "leave":
                        let words = AirGroupLeave.question(groupName: "Book club", inviteOnly: inviteOnly)
                        asked = ["title": words.title, "message": words.message,
                                 "actions": [String(localized: "air_group_leave_keep"), String(localized: "air_group_leave_delete"),
                                             String(localized: "alert_cancel")]]
                        if let choice = step["choice"] as? String, choice != "cancel", let chat = current {
                            XCTAssertTrue(AirGroupLeave.perform(choice == "keep" ? .keep : .delete, chat: chat, groups: groups), at)
                        }
                    case "delete":
                        let words = AirGroupLeave.deleteQuestion(groupName: "Book club")
                        asked = ["title": words.title, "message": words.message,
                                 "actions": [String(localized: "air_group_delete"), String(localized: "alert_cancel")]]
                        if step["choice"] as? String == "delete", let chat = current {
                            XCTAssertTrue(AirGroupLeave.perform(.delete, chat: chat, groups: groups), at)
                        }
                    default:
                        current = groups.joinAgain(current, history: chat.uniqueIdentifier)
                }
                if current?.isInvalidated == true || (current.map { groups.removed.contains($0.uniqueIdentifier) } ?? true) {
                    current = nil
                }
                try check(asked, expect["ask"], at)
                XCTAssertEqual(groups.leaves > leavesBefore, expect["leaves"] as? Bool, "\(at): leaves")
                XCTAssertEqual(current != nil, expect["row"] as? Bool, "\(at): row")
                XCTAssertEqual(current.map { groups.history(of: $0) } ?? 0, expect["history"] as? Int, "\(at): history")
                let left = current.map { groups.isGroupLeft(for: $0) } ?? false
                XCTAssertEqual(current == nil ? nil : (left ? "leftBar" : "write"), expect["field"] as? String, "\(at): field")
                let dossier: String? = current == nil ? nil
                    : (AirGroupLeave.dossierAction(left: left) == .delete ? "delete" : "leave")
                XCTAssertEqual(dossier, expect["dossier"] as? String, "\(at): dossier")
                XCTAssertEqual(current != nil && !left, expect["member"] as? Bool, "\(at): member")
            }
        }
    }

    /// The English of every key of `words` the app says, as the vectors write it ({1} for its placeholder).
    func testTheEnglishWordsOfTheKeys() throws {
        let words = try XCTUnwrap(try vectors()["words"] as? [String: String])
        let keys = [
            "write": "air_group_write_privately", "open": "air_group_open_chat", "add": "air_group_add_contact",
            "copyId": "group_member_action_copy_id", "mute": "air_group_member_mute", "unmute": "air_group_member_unmute",
            "hide": "air_group_member_hide", "show": "air_group_member_show", "details": "air_group_member_details",
            "botInfo": "air_group_member_bot_info", "makeModerator": "air_group_make_moderator",
            "makeMember": "air_group_make_user", "makeObserver": "air_group_make_observer", "remove": "air_group_kick",
            "notHere": "air_group_author_not_here_format", "botTitle": "air_group_bot_title",
            "botBody": "air_group_bot_body_format", "invalidPassword": "group_join_fail_invalid_password",
            "passwordSet": "air_group_settings_password_set", "passwordNone": "air_group_settings_password_none",
            "passwordRemove": "air_group_password_remove", "passwordNote": "air_group_settings_password_note",
            "full": "air_group_settings_limit_full", "leaveTitle": "air_group_leave_title_format",
            "leaveMessageOpen": "air_group_leave_message", "leaveMessageInviteOnly": "air_group_leave_message_invite_only",
            "leaveKeep": "air_group_leave_keep", "leaveDelete": "air_group_leave_delete", "cancel": "alert_cancel",
            "leaveNote": "air_group_leave_choice_note", "leftBar": "air_group_left_bar",
            "deleteTitle": "air_group_delete_title_format", "deleteMessage": "air_group_delete_message",
            "delete": "air_group_delete",
        ]
        AppLanguage.set("en")
        for (word, key) in keys.sorted(by: { $0.key < $1.key }) {
            let english = String(localized: key, "%1")
            XCTAssertEqual(english, words[word], "\(word) (\(key))")
        }
    }

    // MARK: - The screens

    /// Section 6: a member sees Set or None and the limit, right after Who can join, neither of which opens.
    func testAMemberSeesThePasswordAndTheLimit() throws {
        let groups = OCTSubmanagerGroupsMock()
        let chat = try groupChat(password: "secret", limit: 30)
        let settings = try open(GroupInfoController(chat: chat, submanagerGroups: groups))

        let password = try row(settings, "air.group.settings.password")
        XCTAssertEqual(password.valueLabel.text, "Set")
        XCTAssertFalse(password.isUserInteractionEnabled)
        let limit = try row(settings, "air.group.settings.limit")
        XCTAssertEqual(limit.valueLabel.text, "30")
        XCTAssertFalse(limit.isUserInteractionEnabled)
        XCTAssertTrue(order(settings).firstIndex(of: "air.group.settings.join")! < order(settings).firstIndex(of: "air.group.settings.password")!)
        XCTAssertTrue(order(settings).firstIndex(of: "air.group.settings.limit")! < order(settings).firstIndex(of: "air.group.settings.voice")!)
    }

    /// Section 6, rule 3: the founder's rows say what toxcore holds and open nothing while the group is disconnected.
    func testTheFoundersRowsAreOffWhileTheGroupIsDisconnected() throws {
        let groups = OCTSubmanagerGroupsMock()
        groups.selfRoles[9] = .founder
        groups.connectingGroups.insert(9)
        let settings = try open(GroupInfoController(chat: try groupChat(password: "", limit: 50), submanagerGroups: groups))

        let password = try row(settings, "air.group.settings.password")
        XCTAssertEqual(password.valueLabel.text, "None")
        XCTAssertFalse(password.isUserInteractionEnabled)
        XCTAssertFalse(password.isEnabled)
        let limit = try row(settings, "air.group.settings.limit")
        XCTAssertEqual(limit.valueLabel.text, "50")
        XCTAssertFalse(limit.isEnabled)
        XCTAssertTrue(labels(in: settings.view).contains(String(localized: "air_group_settings_password_note")))
    }

    /// Section 6, rule 6, and section 3, rule 2: before the group synced here, Who can join says Connecting, without a
    /// note, and no limit is said (toxcore's own 100 was shown).
    func testAGroupThatHasNotSyncedSaysConnectingAndNoLimit() throws {
        let groups = OCTSubmanagerGroupsMock()
        groups.unsyncedGroups.insert(9)
        let chat = try groupChat(password: "", limit: 0)
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        let settings = try open(GroupInfoController(chat: chat, submanagerGroups: groups))

        let join = try optionRow(settings, "air.group.settings.join")
        XCTAssertEqual(join.titleLabel.text, "Who can join")
        XCTAssertEqual(join.valueLabel.text, "Connecting")
        XCTAssertFalse(join.opens)
        let texts = labels(in: settings.view)
        XCTAssertFalse(texts.contains(String(localized: "air_group_privacy_open_note")), "\(texts)")
        XCTAssertNil(view(in: settings.view, "air.group.settings.limit"), "a limit toxcore does not know")
    }

    /// KHANDAQ (redesign v2, C06): the founder's Who can join, Who can write and History for new members are the kit's
    /// option rows, the question with the value held, under no heading; the menu of each checks the value held, a pick
    /// is applied as the choice rows applied it, and the words under a row say what the value shown means.
    func testTheFoundersChoicesAreOptionRowsWithWhatTheValueMeansUnderThem() throws {
        let groups = OCTSubmanagerGroupsMock()
        groups.selfRoles[9] = .founder
        let settings = try open(GroupInfoController(chat: try groupChat(password: "", limit: 50), submanagerGroups: groups))

        let join = try optionRow(settings, "air.group.settings.join")
        XCTAssertTrue(join.opens)
        XCTAssertEqual(join.titleLabel.text, "Who can join")
        XCTAssertEqual(join.valueLabel.text, "By invitation only")
        XCTAssertEqual(menuItems(join), ["air.group.settings.inviteOnly": true, "air.group.settings.open": false])
        XCTAssertEqual((view(in: settings.view, "air.group.settings.join.note") as? UILabel)?.text,
                       AirGroupPrivacy.inviteOnly.consequence)

        let write = try optionRow(settings, "air.group.settings.voice")
        XCTAssertEqual(write.valueLabel.text, String(localized: "group_voice_all"))
        XCTAssertEqual(menuItems(write), ["air.group.settings.voice.0": true, "air.group.settings.voice.1": false,
                                          "air.group.settings.voice.2": false])
        write.pick(1)
        XCTAssertEqual(write.valueLabel.text, "Moderators and founder")
        XCTAssertEqual(menuItems(write)["air.group.settings.voice.1"], true)
        XCTAssertTrue(try XCTUnwrap(view(in: settings.view, "air.group.settings.voice.note")).isHidden,
                      "no words under Moderators and founder")

        let history = try optionRow(settings, "air.group.settings.history")
        XCTAssertEqual(history.valueLabel.text, "Hidden")
        history.pick(0)
        XCTAssertEqual(history.valueLabel.text, "Visible")
        XCTAssertEqual((view(in: settings.view, "air.group.settings.history.note") as? UILabel)?.text,
                       AirNewMemberHistory.note(visible: true, publicGroup: false))

        let headings = views(in: settings.view).compactMap { $0 as? UILabel }
            .filter { $0.accessibilityTraits & UIAccessibilityTraitHeader != 0 }.compactMap { $0.text }
        for question in ["Who can join", "Who can write", "History for new members"] {
            XCTAssertFalse(headings.contains(question), "a heading over \(question)")
        }
    }

    /// A member sees the questions with the values, which open nothing, and what the value means under each.
    func testAMemberSeesTheQuestionsWithTheirValues() throws {
        // The settings hold their submanager weakly: the test keeps it.
        let groups = OCTSubmanagerGroupsMock()
        let settings = try open(GroupInfoController(chat: try groupChat(password: "", limit: 50), submanagerGroups: groups))
        let join = try optionRow(settings, "air.group.settings.join")
        XCTAssertFalse(join.opens)
        XCTAssertNil(join.menu())
        XCTAssertEqual(join.valueLabel.text, "By invitation only")
        let write = try optionRow(settings, "air.group.settings.voice")
        XCTAssertFalse(write.opens)
        XCTAssertEqual(write.valueLabel.text, String(localized: "group_voice_all"))
        let texts = labels(in: settings.view)
        XCTAssertTrue(texts.contains(AirGroupPrivacy.inviteOnly.consequence), "\(texts)")
        XCTAssertTrue(texts.contains(String(localized: "air_group_voice_all_note") + " "
                                     + String(localized: "air_group_settings_founder_only")), "\(texts)")
        XCTAssertNil(view(in: settings.view, "air.group.settings.history"), "History for new members is the founder's")
        withExtendedLifetime(groups) {}
    }

    /// KHANDAQ (redesign v2, C06): the dossier's sections without a mockup of their own stand on padded cards of the kit
    /// under their headings: your role, and the key with what it lets in, Copy, Invite and the QR code on one card.
    func testTheDossierSectionsWithoutAMockupStandOnCards() throws {
        let (dossier, _, _) = try groupDossier(privacy: .public)
        host(UINavigationController(rootViewController: dossier))
        dossier.viewWillAppear(false)
        func card(of identifier: String) throws -> UIView {
            var current = try XCTUnwrap(view(in: dossier.view, identifier), "no \(identifier)").superview
            while let one = current, one.layer.cornerRadius != KQRadius.cardPhone {
                current = one.superview
            }
            return try XCTUnwrap(current, "\(identifier) is on no card")
        }
        XCTAssertEqual(try card(of: "air.group.dossier.role").backgroundColor, KQColor.surface)
        let key = try card(of: "air.group.dossier.key")
        for identifier in ["air.group.dossier.copy", "air.group.dossier.invite", "air.group.dossier.qr"] {
            XCTAssertTrue(try XCTUnwrap(view(in: dossier.view, identifier)).isDescendant(of: key), identifier)
        }
    }

    /// Section 6, rule 6: the dossier of a group that has not synced shows no key, no Copy and no QR code, and Who can
    /// join says Connecting; Invite stays.
    func testTheDossierOfAGroupThatHasNotSyncedSharesNoKey() throws {
        let (dossier, groups, _) = try groupDossier(privacy: .public)
        groups.unsyncedGroups.insert(41)
        host(UINavigationController(rootViewController: dossier))
        dossier.viewWillAppear(false)
        for identifier in ["air.group.dossier.key", "air.group.dossier.copy", "air.group.dossier.qr",
                           "air.group.dossier.openByKey"] {
            XCTAssertNil(view(in: dossier.view, identifier), identifier)
        }
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.joinUnknown"))
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.invite"))

        groups.unsyncedGroups.remove(41)
        dossier.viewWillAppear(false)
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.key"), "the key once the group synced")
    }

    /// Section 8, rule 2: the dossier of a group left with its history: Delete in place of Leave the group, and the
    /// members' rows open nothing (on their screen, redesign v2, C06 `members`), which has nothing in its bar.
    func testTheDossierOfAGroupLeftOffersDelete() throws {
        let (dossier, groups, chat) = try groupDossier(privacy: .public)
        host(UINavigationController(rootViewController: dossier))
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.leave"))
        XCTAssertTrue(labels(in: dossier.view).contains(String(localized: "air_group_leave_choice_note")))

        try addMember(peerId: 3, key: String(repeating: "A1", count: 32), name: "Amina", to: chat, groups: groups)
        dossier.viewWillAppear(false)
        let members = try self.members(of: dossier)
        XCTAssertTrue(views(in: members.view).compactMap { $0 as? AirGroupMemberRow }.contains { $0.opens })
        XCTAssertEqual(members.navigationItem.rightBarButtonItems?.count, 2, "no Invite and Group settings in the bar")

        try groups.leaveGroupKeepingHistory(in: chat)
        dossier.viewWillAppear(false)
        XCTAssertNil(view(in: dossier.view, "air.group.dossier.leave"))
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.delete"))
        XCTAssertNil(view(in: dossier.view, "air.group.dossier.settings"))
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.members"), "no row Members in a group we left")
        members.viewWillAppear(false)
        members.view.layoutIfNeeded()
        let rows = views(in: members.view).compactMap { $0 as? AirGroupMemberRow }
        XCTAssertFalse(rows.isEmpty, "the members this device saw last")
        XCTAssertFalse(rows.contains { $0.opens }, "a row of a group we left opens")
        XCTAssertNil(view(in: members.view, "air.group.dossier.search"))
        XCTAssertTrue(members.navigationItem.rightBarButtonItems?.isEmpty ?? true, "Invite in the bar of a group we left")
    }

    /// Section 8, rule 2: a group left before this device saw any member shows no note of the members over nothing on
    /// their screen.
    func testTheDossierOfAGroupLeftWithNobodySeenShowsNoMembers() throws {
        let (dossier, groups, chat) = try groupDossier(privacy: .private)
        host(UINavigationController(rootViewController: dossier))
        let members = try self.members(of: dossier)
        let heading = try XCTUnwrap(view(in: members.view, "air.group.dossier.membersHeading"))
        XCTAssertFalse(hidden(heading))

        try groups.leaveGroupKeepingHistory(in: chat)
        dossier.viewWillAppear(false)
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.delete"))
        members.viewWillAppear(false)
        members.view.layoutIfNeeded()
        let left = try XCTUnwrap(view(in: members.view, "air.group.dossier.membersHeading"))
        XCTAssertTrue(hidden(left), "a heading over nobody")
        XCTAssertTrue(views(in: members.view).compactMap { $0 as? AirGroupMemberRow }.isEmpty)
    }

    /// Section 8, rule 2: the chat of a group left says "You left this group." and nothing of connecting, as it joins
    /// nothing.
    func testTheChatOfAGroupLeftSaysNothingOfConnecting() throws {
        let (_, groups, chat) = try groupDossier(privacy: .private)
        let realm = try XCTUnwrap(groups.realm)
        groups.connectingGroups.insert(chat.groupNumber)
        // The screen holds its managers weakly: the test keeps them.
        let delegate = QuietGroupChat()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let screen = ChatGroupController(theme: try theme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        host(UINavigationController(rootViewController: screen))
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        XCTAssertNotNil(screen.connectionNote, "a group that connects says so")

        // objcTox tells a leave as a change of the group's connection.
        try groups.leaveGroupKeepingHistory(in: chat)
        NotificationCenter.default.post(name: .octGroupConnectionStatusChange, object: nil,
                                        userInfo: [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier])
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertNil(screen.connectionNote, "a group left said it connects")
        withExtendedLifetime((delegate, objects, friends, chats, user)) {}
    }

    /// The note of the connection says what the header says (16.12.2026, a walk of MSG-35 on iOS: "Connecting to the
    /// group" stood under a header of "2 online" until the chat was opened again). toxcore does not tell every change of
    /// a group's connection, so the note is asked with the header: when our own node comes online and when the members
    /// are read again, with no word of the connection.
    func testTheNoteOfTheConnectionFollowsTheHeaderWithNoWordOfTheConnection() throws {
        let ownNode = AirSelfNetwork.state
        defer { AirSelfNetwork.update(ownNode) }
        AirSelfNetwork.update(.connecting)
        let (_, groups, chat) = try groupDossier(privacy: .public)
        let realm = try XCTUnwrap(groups.realm)
        groups.connectingGroups.insert(chat.groupNumber)
        // The screen holds its managers weakly: the test keeps them.
        let delegate = QuietGroupChat()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let screen = ChatGroupController(theme: try theme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        host(UINavigationController(rootViewController: screen))
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        let note = try XCTUnwrap(screen.connectionNote, "a group that connects says so")

        // Our own node comes online while the group still connects: the header says the group is not connected, and the
        // note that says so stays as it was.
        AirSelfNetwork.update(.direct)
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(screen.groupTitleView.presence, String(localized: "air_group_header_open_offline"))
        XCTAssertTrue(screen.connectionNote === note, "the note was made again with the same words")

        // The group connects with no word of it; the members are read again.
        groups.connectingGroups.remove(chat.groupNumber)
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier])
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(screen.groupTitleView.presence, String(localized: "air_group_header_open_none"))
        XCTAssertNil(screen.connectionNote, "the header says the group is connected and the note that it connects")

        // It loses the connection, again with no word of it; our own node goes connecting and the note comes back.
        groups.connectingGroups.insert(chat.groupNumber)
        AirSelfNetwork.update(.connecting)
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertNotNil(screen.connectionNote, "a group that connects says nothing of it")
        withExtendedLifetime((delegate, objects, friends, chats, user)) {}
    }

    /// Section 8, rule 1, from the list: the menu of a group's row asks the question of the dossier, and the row of a
    /// group left with its history offers neither Mute, Wallpaper, Copy Group ID, Rename nor Leave the group.
    func testTheRowOfAGroupAsksTheQuestionOfLeavingAndALeftOneOffersNoLeave() throws {
        let (_, groups, chat) = try groupDossier(privacy: .public)
        let joined = ChatRowMenu.facts(for: chat, pinned: false, favorite: false, groups: groups)
        XCTAssertTrue(joined.joined)
        XCTAssertEqual(ChatRowMenu.items(for: joined),
                       [.pin, .mute, .favorite, .wallpaper, .info, .select, .copyGroupId, .rename, .leaveGroup, .delete])

        let host = RowMenuHost(theme: try theme(), groups: groups)
        ChatRowMenu.confirmLeaveGroup(chat, host: host)
        let sheet = try XCTUnwrap(host.presented as? UIAlertController, "Leave the group asked nothing")
        XCTAssertEqual(sheet.preferredStyle, .actionSheet)
        XCTAssertEqual(sheet.title, String(localized: "air_group_leave_title_format", NameDisplay.isolate("Book club")))
        XCTAssertEqual(sheet.message, String(localized: "air_group_leave_message"))
        XCTAssertEqual(sheet.actions.map { $0.title }, [String(localized: "air_group_leave_keep"),
                                                        String(localized: "air_group_leave_delete"),
                                                        String(localized: "alert_cancel")])
        XCTAssertEqual(sheet.actions.map { $0.style }, [.destructive, .destructive, .cancel])

        try groups.leaveGroupKeepingHistory(in: chat)
        let left = ChatRowMenu.facts(for: chat, pinned: false, favorite: false, groups: groups)
        XCTAssertFalse(left.joined)
        XCTAssertEqual(ChatRowMenu.items(for: left), [.pin, .favorite, .info, .select, .delete])
    }

    /// Section 7: the sheet of a member offers the items of the contract on what it reads of them now: for a member
    /// toxcore does not list, what their key allows; Unmute once muted by the key; What is this bot? for a test client;
    /// no Write privately for an observer; nothing in a group we left.
    func testTheSheetOfAMemberOffersWhatTheContractSays() throws {
        let (_, groups, chat) = try groupDossier(privacy: .public)
        let realm = try XCTUnwrap(groups.realm)
        let sheet = AirGroupMemberSheet(host: UIViewController(), theme: try theme(), chat: chat, submanagerGroups: groups,
                                        submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                        submanagerFriends: OCTSubmanagerFriendsMock())
        let key = String(repeating: "A1", count: 32)
        let away = AirGroupMember(peerId: AirGroupMember.unlistedPeerId, name: "Amina", publicKey: key, role: .user,
                                  isOnline: false, lastSeen: 0, isSelf: false)
        XCTAssertEqual(sheet.offered(for: away), [.add, .mute, .hide, .details])
        groups.setGroupMemberMuted(true, publicKeyHex: key, for: chat)
        XCTAssertEqual(sheet.offered(for: away), [.add, .unmute, .hide, .details])

        let bot = AirGroupMember(peerId: AirGroupMember.unlistedPeerId, name: "tt2 5", publicKey: String(repeating: "B2", count: 32),
                                 role: .user, isOnline: false, lastSeen: 0, isSelf: false)
        XCTAssertEqual(sheet.offered(for: bot), [.add, .mute, .hide, .details, .botInfo])

        try addMember(peerId: 3, key: key, name: "Amina", to: chat, groups: groups)
        let listed = AirGroupMember(peerId: 3, name: "Amina", publicKey: key, role: .user, isOnline: true, lastSeen: 0,
                                    isSelf: false)
        XCTAssertEqual(sheet.offered(for: listed), [.write, .add, .unmute, .hide, .details])
        groups.selfRoles[41] = .observer
        XCTAssertEqual(sheet.offered(for: listed), [.add, .unmute, .hide, .details], "an observer offered Write privately")

        try groups.leaveGroupKeepingHistory(in: chat)
        XCTAssertEqual(sheet.offered(for: listed), [], "a member of a group we left")
    }

    // MARK: - Helpers

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// A member toxcore lists, as objcTox stores one, and kept by key as it keeps the members it saw.
    private func addMember(peerId: Int32, key: String, name: String, to chat: OCTChat, groups: OCTSubmanagerGroupsMock) throws {
        let realm = try XCTUnwrap(groups.realm)
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        let chatId = chat.uniqueIdentifier ?? ""
        peer.chatUniqueIdentifier = chatId
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        let member = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self).init()
        member.chatUniqueIdentifier = chatId
        member.publicKeyHex = key.lowercased()
        member.name = name
        member.uniqueIdentifier = chatId + ":" + key.lowercased()
        realm.beginWriteTransaction()
        realm.add(peer)
        realm.add(member)
        try realm.commitWriteTransaction()
    }

    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #file)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("tools/groups/group_settings_v2_vectors.json")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }

    private func vectorCases(_ kind: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()["cases"] as? [String: Any])
        return try XCTUnwrap(all[kind] as? [[String: Any]])
    }

    private func role(_ value: Any?, _ name: String) throws -> OCTToxGroupRole {
        switch value as? String {
            case "founder":
                return .founder
            case "moderator":
                return .moderator
            case "member":
                return .user
            case "observer":
                return .observer
            default:
                XCTFail("\(name): no role \(String(describing: value))")
                return .user
        }
    }

    /// The question asked against the case's keys of `words`.
    private func check(_ asked: [String: Any]?, _ wanted: Any?, _ at: String) throws {
        guard let wanted = wanted as? [String: Any] else {
            XCTAssertNil(asked, "\(at): asked")
            return
        }
        let asked = try XCTUnwrap(asked, "\(at): nothing asked")
        let words = try XCTUnwrap(try vectors()["words"] as? [String: String])
        func english(_ key: Any?) -> String {
            return (words[key as? String ?? ""] ?? "?").replacingOccurrences(of: "%1", with: NameDisplay.isolate("Book club"))
        }
        XCTAssertEqual(asked["title"] as? String, english(wanted["title"]), "\(at): title")
        XCTAssertEqual(asked["message"] as? String, english(wanted["message"]), "\(at): message")
        XCTAssertEqual(asked["actions"] as? [String], (wanted["actions"] as? [String])?.map { english($0) }, "\(at): actions")
    }

    private func leavingGroup(inviteOnly: Bool, history: Int) throws -> (LeavingGroups, OCTChat) {
        let groups = LeavingGroups()
        let chat = try groupChat(password: "", limit: 0)
        chat.groupPrivacyState = Int32((inviteOnly ? OCTToxGroupPrivacyState.private : .public).rawValue)
        groups.histories[chat.uniqueIdentifier] = history
        return (groups, chat)
    }

    private func groupChat(password: String, limit: Int32) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 9
        chat.groupChatIdHex = String(repeating: "B", count: 64)
        chat.groupName = "Reading circle"
        chat.groupPassword = password
        chat.groupPeerLimit = limit
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        return chat
    }

    private func groupDossier(privacy: OCTToxGroupPrivacyState, membersOnly: Bool = false) throws
        -> (AirGroupDossierController, OCTSubmanagerGroupsMock, OCTChat) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("group-contract-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = String(repeating: "C4", count: 32)
        chat.groupPrivacyState = Int32(privacy.rawValue)
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .user
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let dossier = AirGroupDossierController(theme: theme,
                                                chat: chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                                submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                                submanagerFiles: OCTSubmanagerFilesMock(),
                                                submanagerFriends: OCTSubmanagerFriendsMock(),
                                                membersOnly: membersOnly)
        return (dossier, groups, chat)
    }

    /// The group's Members (redesign v2, C06 `members`), the screen the row Members of `dossier` opens.
    private func members(of dossier: AirGroupDossierController) throws -> AirGroupDossierController {
        let row = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.members") as? UIControl, "no row Members")
        row.sendActions(for: .touchUpInside)
        let navigation = try XCTUnwrap(dossier.navigationController)
        let members = try XCTUnwrap(navigation.topViewController as? AirGroupDossierController, "Members did not open")
        XCTAssertTrue(members.membersOnly)
        members.loadViewIfNeeded()
        members.viewWillAppear(false)
        members.view.layoutIfNeeded()
        return members
    }

    private func open(_ settings: GroupInfoController) throws -> GroupInfoController {
        host(UINavigationController(rootViewController: settings))
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)
        settings.view.layoutIfNeeded()
        return settings
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    private func row(_ settings: UIViewController, _ identifier: String) throws -> AirSettingRow {
        return try XCTUnwrap(view(in: settings.view, identifier) as? AirSettingRow, "no \(identifier)")
    }

    private func optionRow(_ settings: UIViewController, _ identifier: String) throws -> AirOptionRow {
        return try XCTUnwrap(view(in: settings.view, identifier) as? AirOptionRow, "no \(identifier)")
    }

    /// The items of an option row's menu by their identifiers, each with whether it is checked.
    private func menuItems(_ row: AirOptionRow) -> [String: Bool] {
        var items: [String: Bool] = [:]
        for case let action as UIAction in row.menu()?.children ?? [] {
            items[action.identifier.rawValue] = action.state == .on
        }
        return items
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }

    /// The identifiers of the rows, in the order they stand.
    private func order(_ settings: UIViewController) -> [String] {
        return views(in: settings.view).compactMap { $0.accessibilityIdentifier }.filter { $0.hasPrefix("air.group.settings.") }
    }

    /// Whether the view or a view it stands in is hidden.
    private func hidden(_ view: UIView) -> Bool {
        var current: UIView? = view
        while let one = current {
            if one.isHidden {
                return true
            }
            current = one.superview
        }
        return false
    }

    private func labels(in root: UIView) -> [String] {
        return views(in: root).compactMap { ($0 as? UILabel)?.text }
    }
}

/// The demo's groups submanager that keeps what leaving and Delete do to the groups of the cases: how many left toxcore,
/// which chats went, and how many messages each keeps.
private final class LeavingGroups: OCTSubmanagerGroupsMock {
    private(set) var leaves = 0
    private(set) var removed: Set<String> = []
    var histories: [String: Int] = [:]

    override func leaveGroup(withNumber groupNumber: OCTToxGroupNumber, partMessage: String?) throws {
        leaves += 1
    }

    override func leaveGroupKeepingHistory(in chat: OCTChat!) throws {
        leaves += 1
        try super.leaveGroupKeepingHistory(in: chat)
        // The chat holds no realm here: its group number goes as objcTox's write takes it.
        chat.groupNumber = -1
    }

    override func removeAllMessages(in chat: OCTChat!, removeChat: Bool, leaveGroup: Bool) {
        leaves += leaveGroup ? 1 : 0
        histories[chat.uniqueIdentifier] = 0
        if removeChat {
            removed.insert(chat.uniqueIdentifier)
        }
    }

    func history(of chat: OCTChat) -> Int {
        return histories[chat.uniqueIdentifier] ?? 0
    }

    /// An invitation taken or a join by its ID: the same chat while it stayed, ours again; a new one once it went.
    func joinAgain(_ chat: OCTChat?, history id: String) -> OCTChat? {
        if let chat = chat, !removed.contains(chat.uniqueIdentifier) {
            leftChats.remove(chat.uniqueIdentifier)
            chat.groupNumber = 9
            return chat
        }
        guard let fresh = try? GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init() else {
            return nil
        }
        fresh.isGroup = true
        fresh.groupNumber = 9
        histories[fresh.uniqueIdentifier] = 0
        return fresh
    }
}

private final class QuietGroupChat: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

/// A list of chats that keeps what the menu of a row presents.
private final class RowMenuHost: ChatRowMenuHost {
    let rowMenuTheme: Theme
    let rowMenuGroups: OCTSubmanagerGroups?
    let rowMenuObjects: OCTSubmanagerObjects? = nil
    let rowMenuView: UIView = UITableView()
    let rowMenuSelects = true
    let rowMenuRemovesContacts = true
    private(set) var presented: UIViewController?

    init(theme: Theme, groups: OCTSubmanagerGroups) {
        rowMenuTheme = theme
        rowMenuGroups = groups
    }

    func rowMenuPresent(_ controller: UIViewController) {
        presented = controller
    }

    func rowMenuTogglePin(_ chat: OCTChat) {}
    func rowMenuToggleFavorite(_ chat: OCTChat) {}
    func rowMenuShowInfo(_ chat: OCTChat) {}
    func rowMenuSelect(entryId: String) {}
    func rowMenuNewGroup(with friend: OCTFriend) {}
    func rowMenuDelete(_ chat: OCTChat, from source: UIView?) {}
    func rowMenuRemoveContact(_ friend: OCTFriend, from source: UIView?) {}
}
