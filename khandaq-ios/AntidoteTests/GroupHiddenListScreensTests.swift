// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md sections 5 and 6): what the screens of a group show of a member list hidden
 from us, over the submanager of the unit tests (OCTSubmanagerGroupsMock). Members lists the founder, the moderators and
 you, with "The other members are hidden" under them, its numbers counted over everyone and its search offered by the
 rows it shows (rules 18 to 20); "@" offers the founder, the moderators and the authors of the log (rule 21); a member's
 menu, page and key offer no Add to contacts, the note under their key leaves out its last sentence, and their key finds
 no member, the founder and the moderators excepted (rule 22); the switch of the group's settings is the founder's and
 the moderators', on while hidden, off with why while the group is not connected, never in Khandaq Community (rule 25);
 and every language of the app has the words. As Android's GroupHiddenListScreensTest.
 */
final class GroupHiddenListScreensTests: XCTestCase {
    private static let groupNumber: Int32 = 41
    private static let chatId = String(repeating: "C4", count: 32)
    private static let founderKey = String(repeating: "F1", count: 32)
    private static let moderatorKey = String(repeating: "D2", count: 32)
    private static let aminaKey = String(repeating: "A3", count: 32)
    private static let bilalKey = String(repeating: "B4", count: 32)
    private static let readerKey = String(repeating: "E5", count: 32)
    private static let wholeNote = "This key is theirs only in this group: it does not add them as a contact. Use Add to contacts."
    private static let aloneNote = "This key is theirs only in this group: it does not add them as a contact."

    private var directories: [URL] = []

    override func tearDown() {
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    // MARK: - Members (rules 18 to 20)

    func testMembersListsTheFounderTheModeratorsAndYouWhileTheListIsHiddenAndItsNumbersStay() throws {
        let world = try self.world(role: .user)
        let screen = try membersScreen(world)
        XCTAssertEqual(Set(listed(screen)), ["Founder", "Moderator", "Amina", "Bilal", "Reader", "you"])
        let others = try XCTUnwrap(view(in: screen.view, "air.group.dossier.othersHidden") as? UILabel)
        XCTAssertTrue(hidden(others), "the line under a list that leaves nobody out")
        let heading = (view(in: screen.view, "air.group.dossier.membersHeading") as? UILabel)?.text
        XCTAssertNotNil(heading)

        // Hidden while the screen is open: it follows objcTox's word that the members changed.
        world.groups.memberListHidden[Self.chatId] = true
        peersUpdated(world)
        XCTAssertEqual(listed(screen), ["Founder", "Moderator", "you"], "the founder, the moderators and you, in their order")
        XCTAssertFalse(hidden(others))
        XCTAssertEqual(others.text, "The other members are hidden")
        XCTAssertEqual((view(in: screen.view, "air.group.dossier.membersHeading") as? UILabel)?.text, heading,
                       "the numbers are counted over every member")

        // A Members screen opened now shows the same.
        let again = try membersScreen(world)
        XCTAssertEqual(listed(again), ["Founder", "Moderator", "you"])
        XCTAssertFalse(hidden(try XCTUnwrap(view(in: again.view, "air.group.dossier.othersHidden"))))

        // A moderator's list is whole.
        world.groups.selfRoles[Self.groupNumber] = .moderator
        let moderators = try membersScreen(world)
        XCTAssertEqual(Set(listed(moderators)), ["Founder", "Moderator", "Amina", "Bilal", "Reader", "you"])
        XCTAssertTrue(hidden(try XCTUnwrap(view(in: moderators.view, "air.group.dossier.othersHidden"))))
    }

    func testTheSearchOfMembersIsOfferedByTheRowsTheListShows() throws {
        let world = try self.world(role: .user)
        for number in 6...30 {
            try addMember(Int32(number), "Member \(number)", String(repeating: String(format: "%02X", number), count: 32), .user,
                          to: world)
        }
        let whole = try membersScreen(world)
        XCTAssertFalse(hidden(try XCTUnwrap(view(in: whole.view, "air.group.dossier.search"))), "30 members and you")

        world.groups.memberListHidden[Self.chatId] = true
        let shown = try membersScreen(world)
        XCTAssertEqual(listed(shown), ["Founder", "Moderator", "you"])
        XCTAssertTrue(view(in: shown.view, "air.group.dossier.search").map { hidden($0) } ?? true,
                      "a search offered over three rows")
    }

    // MARK: - "@" (rule 21)

    func testTheMentionsOfferTheFounderTheModeratorsAndTheAuthorsOfTheLog() throws {
        let members = [member(1, "Founder", .founder, Self.founderKey), member(2, "Moderator", .moderator, Self.moderatorKey),
                       member(3, "Amina", .user, Self.aminaKey), member(4, "Bilal", .user, Self.bilalKey),
                       member(5, "Reader", .observer, Self.readerKey)]
        XCTAssertEqual(AirGroupHiddenList.mentionable(members, hidden: false, authors: []).map { $0.name },
                       ["Founder", "Moderator", "Amina", "Bilal", "Reader"])
        XCTAssertEqual(AirGroupHiddenList.mentionable(members, hidden: true, authors: [Self.bilalKey]).map { $0.name },
                       ["Founder", "Moderator", "Bilal"])
        let you = AirGroupMember(peerId: 900, name: "You", publicKey: String(repeating: "5E", count: 32), role: .user,
                                 isOnline: true, lastSeen: 0, isSelf: true)
        XCTAssertEqual(AirGroupHiddenList.listed(members + [you], hidden: true).map { $0.name }, ["Founder", "Moderator", "You"])
        XCTAssertEqual(AirGroupHiddenList.listed(members + [you], hidden: false).count, 6)

        // The authors of the log by the key each entry kept, in upper case; a service line names nobody.
        let world = try self.world(role: .user)
        try addEntry(in: world, textBy: Self.aminaKey.lowercased())
        try addEntry(in: world, fileBy: Self.bilalKey)
        try addEntry(in: world, textBy: Self.readerKey, system: true)
        let objects = OCTSubmanagerObjectsMock(realm: world.realm)
        XCTAssertEqual(AirGroupHiddenList.authors(in: world.chat, submanagerObjects: objects, submanagerGroups: world.groups),
                       [Self.aminaKey, Self.bilalKey])
    }

    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row of the history nobody confirmed is
    /// no author's message here. A key only such rows name, by a text or by a file, is no author of the log, and "@"
    /// offers that member no more than any other the list hides; a row of the history whose author is proved names
    /// them, as a live row does.
    func testAKeyOnlyRowsNobodyConfirmedNameIsNoAuthorOfTheLog() throws {
        let world = try self.world(role: .user)
        let groups = RowsNobodyConfirmed()
        for message in [try addEntry(in: world, textBy: Self.aminaKey, history: true),
                        try addEntry(in: world, fileBy: Self.aminaKey, history: true),
                        try addEntry(in: world, textBy: Self.bilalKey, history: true)] {
            groups.unconfirmed.insert(message.uniqueIdentifier)
        }
        // Bilal's file came by the history too, and something proved its author; the observer's text came live.
        try addEntry(in: world, fileBy: Self.bilalKey, history: true)
        try addEntry(in: world, textBy: Self.readerKey)

        let objects = OCTSubmanagerObjectsMock(realm: world.realm)
        let authors = AirGroupHiddenList.authors(in: world.chat, submanagerObjects: objects, submanagerGroups: groups)
        XCTAssertEqual(authors, [Self.bilalKey, Self.readerKey])
        let members = [member(1, "Founder", .founder, Self.founderKey), member(2, "Moderator", .moderator, Self.moderatorKey),
                       member(3, "Amina", .user, Self.aminaKey), member(4, "Bilal", .user, Self.bilalKey),
                       member(5, "Reader", .observer, Self.readerKey)]
        XCTAssertEqual(AirGroupHiddenList.mentionable(members, hidden: true, authors: authors).map { $0.name },
                       ["Founder", "Moderator", "Bilal", "Reader"])
    }

    // MARK: - Add to contacts (rule 22)

    func testAMembersMenuPageAndKeyOfferNoAddToContactsWhileTheListHidesThem() throws {
        let world = try self.world(role: .user)
        world.groups.memberListHidden[Self.chatId] = true
        let host = UIViewController()
        let objects = OCTSubmanagerObjectsMock(realm: world.realm)
        let friends = OCTSubmanagerFriendsMock()
        let sheet = AirGroupMemberSheet(host: host, theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                        submanagerGroups: world.groups, submanagerObjects: objects, submanagerFriends: friends)
        let members = AirGroupMembers.load(chat: world.chat, submanagerGroups: world.groups)
        let amina = try XCTUnwrap(members.first { $0.publicKey.uppercased() == Self.aminaKey })
        let moderator = try XCTUnwrap(members.first { $0.publicKey.uppercased() == Self.moderatorKey })

        XCTAssertTrue(sheet.facts(of: amina).listHides)
        XCTAssertFalse(AirGroupMemberMenu.items(sheet.facts(of: amina)).contains(.add))
        XCTAssertFalse(sheet.facts(of: moderator).listHides)
        XCTAssertTrue(AirGroupMemberMenu.items(sheet.facts(of: moderator)).contains(.add))

        let aminaPage = page(of: amina, in: world, objects: objects, friends: friends)
        XCTAssertNil(view(in: aminaPage.view, "air.group.memberPage.item." + AirGroupMemberItem.add.rawValue))
        XCTAssertEqual((view(in: aminaPage.view, "air.group.memberPage.keyNote") as? UILabel)?.text, Self.aloneNote)
        let moderatorPage = page(of: moderator, in: world, objects: objects, friends: friends)
        XCTAssertNotNil(view(in: moderatorPage.view, "air.group.memberPage.item." + AirGroupMemberItem.add.rawValue))
        XCTAssertEqual((view(in: moderatorPage.view, "air.group.memberPage.keyNote") as? UILabel)?.text, Self.wholeNote)

        // Their key typed in New contact or over the list finds no member; the moderator's finds them.
        XCTAssertNil(AirGroupMemberMatch.find(hex: Self.aminaKey, submanagerObjects: objects, submanagerGroups: world.groups))
        XCTAssertNil(AirGroupMemberMatch.find(hex: Self.aminaKey.lowercased(), submanagerObjects: objects, submanagerGroups: world.groups))
        XCTAssertEqual(AirGroupMemberMatch.find(hex: Self.moderatorKey, submanagerObjects: objects, submanagerGroups: world.groups)?.name,
                       "Moderator")

        // Shown again: as before.
        world.groups.memberListHidden[Self.chatId] = false
        XCTAssertFalse(sheet.facts(of: amina).listHides)
        XCTAssertTrue(AirGroupMemberMenu.items(sheet.facts(of: amina)).contains(.add))
        XCTAssertEqual(AirGroupMemberMatch.find(hex: Self.aminaKey, submanagerObjects: objects, submanagerGroups: world.groups)?.name,
                       "Amina")
    }

    /// The key of a member on the top of a private conversation with them.
    func testTheKeyOfAPrivateConversationOffersNoAddToContactsWhenAsked() throws {
        let keyView = AirGroupMemberKeyView()
        keyView.configure(key: Self.aminaKey, offersContact: false)
        let add = try XCTUnwrap(view(in: keyView, "air.group.private.addContact"))
        XCTAssertTrue(add.isHidden)
        XCTAssertTrue(texts(in: keyView).contains(Self.aloneNote))
        XCTAssertFalse(texts(in: keyView).contains(Self.wholeNote))

        keyView.configure(key: Self.aminaKey)
        XCTAssertFalse(add.isHidden)
        XCTAssertTrue(texts(in: keyView).contains(Self.wholeNote))
        XCTAssertEqual(AirGroupMemberKeyView.noteText(offersContact: true), Self.wholeNote)
        XCTAssertEqual(AirGroupMemberKeyView.noteText(offersContact: false), Self.aloneNote)
    }

    // MARK: - The switch (rules 1 to 3 and 25)

    func testTheSwitchOfTheGroupSettingsIsTheFoundersAndTheModeratorsAndSaysWhyItIsOff() throws {
        let note = "Members will see only the founder and moderators in the list. Members with an older version or another "
            + "app will still see everyone. New members may see the list while no founder or moderator is online."
        let world = try self.world(role: .founder)
        let settings = try self.settings(world.chat, world.groups)
        let toggle = try XCTUnwrap(view(in: settings.view, "air.group.settings.hiddenList") as? UISwitch)
        XCTAssertFalse(toggle.isOn)
        XCTAssertTrue(toggle.isEnabled)
        XCTAssertEqual(toggle.accessibilityLabel, "Hide the member list")
        XCTAssertEqual((view(in: settings.view, "air.group.settings.hiddenList.note") as? UILabel)?.text, note)

        toggle.isOn = true
        toggle.sendActions(for: .valueChanged)
        runMainQueue()
        XCTAssertTrue(world.groups.groupMemberListHidden(in: world.chat))
        XCTAssertFalse(world.groups.groupMemberListHiddenFromUs(in: world.chat), "the founder sees the whole list")
        XCTAssertTrue(view(in: settings.view, "air.group.settings.hiddenList") === toggle, "the screen is not built again")

        // The group not connected: the switch shows what is held, off, and says why.
        world.groups.connectingGroups = [Self.groupNumber]
        peersUpdated(world)
        let offline = try XCTUnwrap(view(in: settings.view, "air.group.settings.hiddenList") as? UISwitch)
        XCTAssertTrue(offline.isOn)
        XCTAssertFalse(offline.isEnabled)
        XCTAssertEqual((view(in: settings.view, "air.group.settings.hiddenList.note") as? UILabel)?.text,
                       note + " The group is not connected. You can change this once it connects.")

        // A moderator has it too; an ordinary member and an observer are offered none.
        world.groups.connectingGroups = []
        world.groups.selfRoles[Self.groupNumber] = .moderator
        let moderators = try self.settings(world.chat, world.groups)
        XCTAssertEqual((view(in: moderators.view, "air.group.settings.hiddenList") as? UISwitch)?.isOn, true)
        for role in [OCTToxGroupRole.user, .observer] {
            world.groups.selfRoles[Self.groupNumber] = role
            XCTAssertNil(view(in: try self.settings(world.chat, world.groups).view, "air.group.settings.hiddenList"),
                         "role \(role.rawValue)")
        }

        // Khandaq Community has none, its founder's settings neither.
        let groups = OCTSubmanagerGroupsMock()
        groups.selfRoles[8] = .founder
        let community = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        community.isGroup = true
        community.groupNumber = 8
        community.groupName = "Khandaq Community"
        community.groupChatIdHex = KhandaqCommunity.chatIdHex
        XCTAssertNil(view(in: try self.settings(community, groups).view, "air.group.settings.hiddenList"))
    }

    // MARK: - The words (rules 18, 22, 25 and 26)

    func testTheEnglishWordsAreTheContracts() throws {
        let english = try lproj("en")
        let words = { (key: String) in english.localizedString(forKey: key, value: "-", table: nil) }
        XCTAssertEqual(words("air_hidden_list_switch"), "Hide the member list")
        XCTAssertEqual(words("air_hidden_list_note"), "Members will see only the founder and moderators in the list. Members "
            + "with an older version or another app will still see everyone. New members may see the list while no founder or "
            + "moderator is online.")
        XCTAssertEqual(words("air_hidden_list_offline"), "The group is not connected. You can change this once it connects.")
        XCTAssertEqual(words("air_hidden_list_others"), "The other members are hidden")
        XCTAssertEqual(words("group_system_peer_hid_list"), "%@ hid the member list")
        XCTAssertEqual(words("group_system_peer_showed_list"), "%@ made the member list visible")
        XCTAssertEqual(words("air_group_member_key_note_alone"), Self.aloneNote)
    }

    func testEveryLanguageOfTheAppHasTheWordsOfTheHiddenList() throws {
        let screen = ["air_hidden_list_switch", "air_hidden_list_note", "air_hidden_list_offline", "air_hidden_list_others",
                      "air_group_member_key_note_alone"]
        let lines = ["group_system_peer_hid_list", "group_system_peer_showed_list"]
        let english = try lproj("en")
        XCTAssertTrue(AppLanguage.supportedCodes.contains("en"))
        for language in AppLanguage.supportedCodes {
            let bundle = try lproj(language)
            let words = { (key: String) in bundle.localizedString(forKey: key, value: "<missing>", table: nil) }
            for key in screen + lines {
                let text = words(key)
                XCTAssertNotEqual(text, "<missing>", "\(language) \(key)")
                XCTAssertFalse(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, "\(language) \(key)")
                if language != "en" {
                    XCTAssertNotEqual(text, english.localizedString(forKey: key, value: nil, table: nil), "\(language) \(key)")
                }
            }
            for key in screen {
                XCTAssertFalse(words(key).contains("%"), "\(language) \(key)")
            }
            for key in lines {
                let text = words(key)
                XCTAssertEqual(text.components(separatedBy: "%@").count, 2, "\(language) \(key): one name")
                XCTAssertEqual(text.filter { $0 == "%" }.count, 1, "\(language) \(key)")
                XCTAssertFalse(text.hasSuffix(".") || text.hasSuffix("。") || text.hasSuffix("۔"),
                               "\(language) \(key): no full stop, as the other service lines")
            }
            XCTAssertNotEqual(words(lines[0]), words(lines[1]), language)
            // The key's note without its last sentence, the one that points to Add to contacts.
            let whole = words("air_group_member_key_note")
            let alone = words("air_group_member_key_note_alone")
            XCTAssertTrue(whole.hasPrefix(alone) && whole.count > alone.count + 1, "\(language): \(alone)")
        }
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
        chat.groupName = "Book club"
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
    private func addMember(_ peerId: Int32, _ name: String, _ key: String, _ role: OCTToxGroupRole, to world: World) throws {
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

    /// An entry of the group's log: a text or a file of a member, by the key it kept, or a service line; one the
    /// history brought when `history`.
    @discardableResult
    private func addEntry(in world: World, textBy textKey: String? = nil, fileBy fileKey: String? = nil, system: Bool = false,
                          history: Bool = false) throws -> OCTMessageAbstract {
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = world.chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.groupSystemMessage = system
        message.groupHistorySync = history
        if let key = textKey {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = "Salam"
            text.groupSenderPubkey = key
            message.messageText = text
        }
        if let key = fileKey {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "notes.pdf"
            file.groupSenderPubkey = key
            message.messageFile = file
        }
        world.realmManager.add(message)
        return message
    }

    private func member(_ peerId: UInt32, _ name: String, _ role: OCTToxGroupRole, _ key: String) -> AirGroupMember {
        return AirGroupMember(peerId: peerId, name: name, publicKey: key, role: role, isOnline: true, lastSeen: 0, isSelf: false)
    }

    /// As objcTox tells of a change of the members of the world's group, then what the main queue holds (the screens
    /// hear it there).
    private func peersUpdated(_ world: World) {
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: world.chat.uniqueIdentifier])
        runMainQueue()
    }

    /// Runs what the main queue holds now, and what that puts on it in turn (a screen that answers on the next turn).
    private func runMainQueue() {
        let ran = expectation(description: "the main queue ran what it held")
        DispatchQueue.main.async {
            DispatchQueue.main.async {
                ran.fulfill()
            }
        }
        wait(for: [ran], timeout: 2)
    }

    /// The group's Members screen as one opened now, laid out at the size of a phone.
    private func membersScreen(_ world: World) throws -> AirGroupDossierController {
        let screen = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                               submanagerGroups: world.groups,
                                               submanagerObjects: OCTSubmanagerObjectsMock(realm: world.realm),
                                               submanagerChats: OCTSubmanagerChatsMock(realm: world.realm),
                                               submanagerFiles: OCTSubmanagerFilesMock(),
                                               submanagerFriends: OCTSubmanagerFriendsMock(),
                                               membersOnly: true)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return screen
    }

    /// The names of the rows the screen shows, in their order; "you" for your own.
    private func listed(_ screen: UIViewController) -> [String] {
        return views(in: screen.view).compactMap { $0 as? AirGroupMemberRow }.filter { !hidden($0) }
            .map { $0.member.isSelf ? "you" : $0.member.name }
    }

    private func page(of member: AirGroupMember, in world: World, objects: OCTSubmanagerObjects,
                      friends: OCTSubmanagerFriends) -> AirGroupMemberPageController {
        let page = AirGroupMemberPageController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat, member: member,
                                                submanagerGroups: world.groups, submanagerObjects: objects,
                                                submanagerFriends: friends)
        page.loadViewIfNeeded()
        return page
    }

    /// The group's settings as opened now.
    private func settings(_ chat: OCTChat, _ groups: OCTSubmanagerGroupsMock) throws -> GroupInfoController {
        let settings = GroupInfoController(chat: chat, submanagerGroups: groups, autoDelete: nil)
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)
        return settings
    }

    private func lproj(_ language: String) throws -> Bundle {
        let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), "no \(language).lproj")
        return try XCTUnwrap(Bundle(path: path))
    }

    private func directory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("group-hidden-list-\(UUID().uuidString)")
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

    private func texts(in root: UIView) -> [String] {
        return views(in: root).compactMap { ($0 as? UILabel)?.text }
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
}

/// A group whose history brought the rows of `unconfirmed`, whose authors nobody confirmed; every other row is its
/// author's.
private final class RowsNobodyConfirmed: OCTSubmanagerGroupsMock {
    var unconfirmed = Set<String>()

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        guard let message = message, !message.isInvalidated else {
            return true
        }
        return !unconfirmed.contains(message.uniqueIdentifier)
    }
}
