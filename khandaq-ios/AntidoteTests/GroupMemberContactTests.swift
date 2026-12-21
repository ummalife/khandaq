// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #81): a member of a group who is one of your contacts, once the two of you exchanged IDs through the
 group (#221). A tester saw a contact online in a group while the conversation with them said "offline, 15 minutes ago",
 with a message in transit long after, and the group showed only the initials of a contact who has a photo.
 - Wherever a member is drawn, the member known as a contact has the contact's photo (GroupMemberPhotoTests).
 - The conversation with a contact whose own link is down says where they are online, and why the message waits
   (ContactOnlineInGroupTests).
 - objcTox reads those links in one go each way (GroupContactLookupTests).

 Keys are 64 hex digits each, named so that gitleaks does not take them for secrets. NGC gives a member a key of their own
 in each group: the key of a member is never the key of the contact they are.
 */
private let bilalContactKey = String(repeating: "B3B4", count: 16)
private let bilalMemberKey = String(repeating: "B1B2", count: 16)
private let bilalHikingKey = String(repeating: "B5B6", count: 16)
private let bilalCommunityKey = String(repeating: "B7B8", count: 16)
private let chenMemberKey = String(repeating: "C1C2", count: 16)
private let chenContactKey = String(repeating: "C3C4", count: 16)
private let danaContactKey = String(repeating: "D3D4", count: 16)
private let danaMemberKey = String(repeating: "D1D2", count: 16)
private let bookClubId = String(repeating: "AB12", count: 16)
private let hikingId = String(repeating: "CD34", count: 16)

/// The photos of the contacts, of sizes no other picture of the screens has.
private let bilalPhoto = CGSize(width: 7, height: 5)
private let bilalNewPhoto = CGSize(width: 9, height: 4)
private let danaPhoto = CGSize(width: 6, height: 6)
private let chenPhoto = CGSize(width: 8, height: 3)

/**
 P1: the member known as a contact has the contact's photo beside their entries in the feed, in the list of members of
 the dossier, in the list of mentions, in the header of the private messages with them and in the preview of the
 group. A member you have not exchanged IDs with has the initials, and so has one whose contact is gone; each photo is
 decoded once for a screen.
 */
final class GroupMemberPhotoTests: XCTestCase {
    private var world: ContactWorld?
    private var windows: [UIWindow] = []
    private var screens: [UIViewController] = []
    private var previousKey: UIWindow?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // The members are online only while our own node is online (UX-1, NET-01); the test host has no session.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screens go before what they hold weakly: as it goes, a field ends the typing through its submanagers.
        windows.forEach {
            $0.endEditing(true)
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        screens = []
        previousKey?.makeKey()
        previousKey = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        let directory = world?.directory
        world = nil
        directory.map { try? FileManager.default.removeItem(at: $0) }
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    func testTheFeedShowsThePhotoOfTheContactAMemberIs() throws {
        let club = try bookClub()
        let screen = try openGroup(club.chat, in: club.world)

        let bilal = try authorFace(of: "From Bilal", in: screen)
        XCTAssertEqual(bilal.photo?.size, bilalPhoto, "the entry of the member known as a contact has no photo")
        XCTAssertNil(bilal.initials)
        let chen = try authorFace(of: "From Chen", in: screen)
        XCTAssertNil(chen.photo, "a member who is no contact has a photo")
        XCTAssertEqual(chen.initials, AirInitials.from("Chen"))
        let dana = try authorFace(of: "From Dana", in: screen)
        XCTAssertNil(dana.photo, "a member whose contact is gone has a photo")
        XCTAssertEqual(dana.initials, AirInitials.from("Dana"))

        // The members are read again, as with every change of the group: the photo is not decoded again.
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: club.chat.uniqueIdentifier])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        XCTAssertTrue(try authorFace(of: "From Bilal", in: screen).photo === bilal.photo, "the photo was decoded again")
    }

    /// The contact changes their photo, another comes back as a contact, the first is removed: the feed follows on the
    /// screen as it is.
    func testTheTilesFollowTheContactsAndTheirPhotos() throws {
        let club = try bookClub()
        let world = club.world
        let screen = try openGroup(club.chat, in: world)

        try world.write {
            club.bilal.avatarData = ContactWorld.photoData(bilalNewPhoto)
        }
        runMainLoop(until: { self.photoSize(of: "From Bilal", in: screen) == bilalNewPhoto })
        XCTAssertEqual(try authorFace(of: "From Bilal", in: screen).photo?.size, bilalNewPhoto, "the feed kept the old photo")

        try world.addContact("Dana Karimova", key: danaContactKey, photo: danaPhoto)
        runMainLoop(until: { self.photoSize(of: "From Dana", in: screen) == danaPhoto })
        XCTAssertEqual(try authorFace(of: "From Dana", in: screen).photo?.size, danaPhoto, "the contact who came back has no photo")

        // The link of the exchange stays; Bilal is no contact of yours now.
        try world.write {
            world.realm.delete(club.bilal)
        }
        runMainLoop(until: { self.photoSize(of: "From Bilal", in: screen) == nil })
        XCTAssertEqual(try authorFace(of: "From Dana", in: screen).photo?.size, danaPhoto, "the feed lost the photo of a contact who stays")
        let removed = try authorFace(of: "From Bilal", in: screen)
        XCTAssertNil(removed.photo, "the feed keeps the photo of a contact removed")
        XCTAssertEqual(removed.initials, AirInitials.from("Bilal"))
    }

    /// KHANDAQ (inbox #90): Chen, a contact of yours by their ID, is linked to the member of this group by the exchange
    /// here, which changes no row of a contact. objcTox says the members changed: the feed shows the photo.
    func testAMemberLinkedToAContactLaterShowsTheirPhotoOnceTheMembersAreReadAgain() throws {
        let club = try bookClub()
        let world = club.world
        let screen = try openGroup(club.chat, in: world)
        try world.addContact("Chen Wei", key: chenContactKey, photo: chenPhoto)
        settle(0.3)
        XCTAssertNil(try authorFace(of: "From Chen", in: screen).photo, "a contact the member is not linked to lent them a photo")

        world.groups.links[chenMemberKey] = chenContactKey
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: club.chat.uniqueIdentifier])
        runMainLoop(until: { self.photoSize(of: "From Chen", in: screen) == chenPhoto })
        XCTAssertEqual(try authorFace(of: "From Chen", in: screen).photo?.size, chenPhoto, "the feed did not show the photo")
        XCTAssertEqual(try authorFace(of: "From Bilal", in: screen).photo?.size, bilalPhoto, "the feed lost the photo of Bilal")
    }

    /// On the group's Members (redesign v2, C06 `members`), where the dossier's row Members leads.
    func testTheMembersOfTheDossierShowThePhotoOfTheContactAMemberIs() throws {
        let club = try bookClub()
        let world = club.world
        let dossier = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(),
                                                chat: club.chat,
                                                submanagerGroups: world.groups,
                                                submanagerObjects: world.objects,
                                                submanagerChats: world.chats,
                                                submanagerFiles: world.files,
                                                submanagerFriends: world.friends,
                                                membersOnly: true)
        try show(dossier)
        settle(0.3)

        var rows = memberFaces(in: dossier)
        XCTAssertEqual(rows["Bilal"]?.photo?.size, bilalPhoto, "the row of the member known as a contact has no photo")
        XCTAssertNil(rows["Chen"]?.photo, "a member who is no contact has a photo")
        XCTAssertEqual(rows["Chen"]?.initials, AirInitials.from("Chen"))
        XCTAssertNil(rows["Dana"]?.photo, "a member whose contact is gone has a photo")
        XCTAssertEqual(rows["Dana"]?.initials, AirInitials.from("Dana"))

        try world.write {
            club.bilal.avatarData = ContactWorld.photoData(bilalNewPhoto)
        }
        runMainLoop(until: { self.memberFaces(in: dossier)["Bilal"]?.photo?.size == bilalNewPhoto })
        rows = memberFaces(in: dossier)
        XCTAssertEqual(rows["Bilal"]?.photo?.size, bilalNewPhoto, "the row kept the old photo")
    }

    func testTheListOfMentionsShowsThePhotoOfTheContactAMemberIs() throws {
        let club = try bookClub()
        let screen = try openGroup(club.chat, in: club.world, asKeyWindow: true)
        let textView = try XCTUnwrap(allViews(UITextView.self, in: screen.chatInputView).first, "the field has no text")
        XCTAssertTrue(textView.becomeFirstResponder(), "the field does not take the caret")
        screen.chatInputView.text = "@"
        textView.selectedRange = NSRange(location: 1, length: 0)
        screen.updateMentionPicker()

        var rows: [String: TileFace] = [:]
        for row in allViews(AirMentionRow.self, in: screen.mentionPicker) {
            rows[row.candidate.member.name] = try face(in: row)
        }
        XCTAssertEqual(Set(rows.keys), ["Bilal", "Chen", "Dana"], "the list does not offer the three members")
        XCTAssertEqual(rows["Bilal"]?.photo?.size, bilalPhoto, "the member known as a contact has no photo")
        XCTAssertNil(rows["Chen"]?.photo, "a member who is no contact has a photo")
        XCTAssertEqual(rows["Chen"]?.initials, AirInitials.from("Chen"))
        XCTAssertNil(rows["Dana"]?.photo, "a member whose contact is gone has a photo")
        XCTAssertEqual(rows["Dana"]?.initials, AirInitials.from("Dana"))
    }

    /// KHANDAQ (PRS-01, inbox #127): the list open above the field follows the members: one who goes loses the dot in the
    /// row they have, and nobody has one while our own node is not online.
    func testTheListOfMentionsFollowsThePresenceOfTheMembers() throws {
        let club = try bookClub()
        let screen = try openGroup(club.chat, in: club.world, asKeyWindow: true)
        let textView = try XCTUnwrap(allViews(UITextView.self, in: screen.chatInputView).first, "the field has no text")
        XCTAssertTrue(textView.becomeFirstResponder(), "the field does not take the caret")
        screen.chatInputView.text = "@"
        textView.selectedRange = NSRange(location: 1, length: 0)
        screen.updateMentionPicker()
        let rows = allViews(AirMentionRow.self, in: screen.mentionPicker)
        XCTAssertEqual(rows.map { $0.candidate.member.name }, ["Bilal", "Chen", "Dana"])
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [true, true, true])

        club.world.groups.onlinePeers[club.chat.groupNumber] = [5, 7]
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: club.chat.uniqueIdentifier])
        runMainLoop(until: { !rows[0].onlineDot.isShown })
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, true, true])
        XCTAssertEqual(allViews(AirMentionRow.self, in: screen.mentionPicker).map { ObjectIdentifier($0) },
                       rows.map { ObjectIdentifier($0) }, "the rows moved while the person chooses")

        AirSelfNetwork.update(.offline)
        runMainLoop(until: { !rows[1].onlineDot.isShown })
        XCTAssertEqual(rows.map { $0.onlineDot.isShown }, [false, false, false])
    }

    func testTheHeaderOfThePrivateMessagesShowsThePhotoOfTheContactTheMemberIs() throws {
        let club = try bookClub()
        let expected: [(name: String, photo: CGSize?)] = [("Bilal", bilalPhoto), ("Chen", nil), ("Dana", nil)]
        var headers: [String: UIView] = [:]
        for member in expected {
            let peer = try XCTUnwrap(club.members[member.name], "no row of \(member.name)")
            let screen = GroupPeerPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                                    chat: club.chat,
                                                    peer: peer,
                                                    submanagerGroups: club.world.groups,
                                                    submanagerObjects: club.world.objects)
            screens.append(screen)
            screen.loadViewIfNeeded()
            screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            screen.view.layoutIfNeeded()
            let header = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.first?.customView, "the screen has no header")
            headers[member.name] = header
            let shown = try face(in: header)
            XCTAssertEqual(shown.photo?.size, member.photo, "the header of \(member.name)")
            XCTAssertEqual(shown.initials, member.photo == nil ? AirInitials.from(member.name) : nil, "the header of \(member.name)")
        }

        // The contact changes their photo once the screens have had the first answers of their lists: the header follows.
        settle(0.3)
        let bilalHeader = try XCTUnwrap(headers["Bilal"])
        try club.world.write {
            club.bilal.avatarData = ContactWorld.photoData(bilalNewPhoto)
        }
        runMainLoop(until: {
            allViews(AirTileView.self, in: bilalHeader).first.map { TileFace($0) }?.photo?.size == bilalNewPhoto
        })
        XCTAssertEqual(try face(in: bilalHeader).photo?.size, bilalNewPhoto, "the header kept the old photo")
    }

    func testThePreviewOfTheGroupShowsThePhotoOfTheContactAMemberIs() throws {
        let club = try bookClub()
        let preview = ChatListContent.previewController(for: club.chat,
                                                        theme: ThemeAppearance.resolvedTheme(),
                                                        submanagerChats: club.world.chats,
                                                        submanagerGroups: club.world.groups,
                                                        submanagerObjects: club.world.objects)
        try show(preview)
        let table = try XCTUnwrap(allViews(UITableView.self, in: preview.view).first, "the preview has no entries")
        table.layoutIfNeeded()

        var entries: [String: TileFace] = [:]
        for cell in table.visibleCells {
            if let text = allViews(UILabel.self, in: cell).compactMap({ $0.text }).first(where: { $0.hasPrefix("From ") }) {
                entries[text] = try face(in: cell)
            }
        }
        XCTAssertEqual(Set(entries.keys), ["From Bilal", "From Chen", "From Dana"], "the preview does not show the three entries")
        XCTAssertEqual(entries["From Bilal"]?.photo?.size, bilalPhoto, "the entry of the member known as a contact has no photo")
        XCTAssertNil(entries["From Chen"]?.photo, "a member who is no contact has a photo")
        XCTAssertEqual(entries["From Chen"]?.initials, AirInitials.from("Chen"))
        XCTAssertNil(entries["From Dana"]?.photo, "a member whose contact is gone has a photo")
        XCTAssertEqual(entries["From Dana"]?.initials, AirInitials.from("Dana"))
    }

    // MARK: - Helpers

    /// «Book club», connected, with Bilal (known as your contact Bilal Rahimov, who has a photo), Chen (whom you have not
    /// exchanged IDs with) and Dana (known as a contact you have removed since) online, and a text of each in its feed.
    private func bookClub() throws -> BookClub {
        let world = try ContactWorld()
        self.world = world
        let chat = try world.addGroup("Book club", number: 12, chatId: bookClubId)
        let members = ["Bilal": try world.addMember("Bilal", peerId: 3, key: bilalMemberKey, to: chat),
                       "Chen": try world.addMember("Chen", peerId: 5, key: chenMemberKey, to: chat),
                       "Dana": try world.addMember("Dana", peerId: 7, key: danaMemberKey, to: chat)]
        let bilal = try world.addContact("Bilal Rahimov", key: bilalContactKey, photo: bilalPhoto)
        world.groups.links = [bilalMemberKey: bilalContactKey, danaMemberKey: danaContactKey]
        try world.store("From Bilal", by: 3, key: bilalMemberKey, name: "Bilal", at: 1_800_000_010, in: chat)
        try world.store("From Chen", by: 5, key: chenMemberKey, name: "Chen", at: 1_800_000_020, in: chat)
        try world.store("From Dana", by: 7, key: danaMemberKey, name: "Dana", at: 1_800_000_030, in: chat)
        return BookClub(world: world, chat: chat, bilal: bilal, members: members)
    }

    /// The group's screen as the app pushes it, settled; in a key window when its field is to take the caret.
    private func openGroup(_ chat: OCTChat, in world: ContactWorld, asKeyWindow: Bool = false) throws -> ChatGroupController {
        let delegate = QuietGroupScreen()
        world.kept.append(delegate)
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: world.groups,
                                         submanagerObjects: world.objects,
                                         submanagerFriends: world.friends,
                                         submanagerChats: world.chats,
                                         submanagerUser: world.user,
                                         delegate: delegate)
        try show(screen, asKeyWindow: asKeyWindow)
        settle(0.6)
        return screen
    }

    /// `controller` in a navigation stack in a window of the app's scene: a window of no scene never shows.
    private func show(_ controller: UIViewController, asKeyWindow: Bool = false) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: controller)
        if asKeyWindow {
            previousKey = scene.windows.first { $0.isKeyWindow }
            window.makeKeyAndVisible()
        }
        else {
            window.isHidden = false
        }
        window.layoutIfNeeded()
        windows.append(window)
    }

    /// The tile beside the entry with `text` in the group's feed.
    private func authorFace(of text: String, in screen: ChatGroupController) throws -> TileFace {
        let table = try XCTUnwrap(screen.tableView)
        table.layoutIfNeeded()
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) == text
        }, "the feed has no entry \(text)")
        let cell = try XCTUnwrap(table.cellForRow(at: IndexPath(row: row, section: 0)), "the entry \(text) is not on the screen")
        let tile = try XCTUnwrap(allViews(AirAuthorTileView.self, in: cell).first, "the entry \(text) has no tile")
        XCTAssertFalse(tile.isHidden, "the tile of \(text) is hidden")
        return try face(in: tile)
    }

    /// The size of the photo beside the entry of the feed with that text, as authorFace reads it but without asserting:
    /// nil for the initials, or while the entry is not on the screen.
    private func photoSize(of text: String, in screen: ChatGroupController) -> CGSize? {
        guard let table = screen.tableView else {
            return nil
        }
        table.layoutIfNeeded()
        guard let row = (0..<table.numberOfRows(inSection: 0)).first(where: {
                  MessageReplyHelper.plainBody(for: screen.messageEntry(atDisplayIndex: $0).message) == text
              }),
              let cell = table.cellForRow(at: IndexPath(row: row, section: 0)),
              let author = allViews(AirAuthorTileView.self, in: cell).first,
              let tile = allViews(AirTileView.self, in: author).first else {
            return nil
        }
        return TileFace(tile).photo?.size
    }

    /// What the tile of each row of the dossier's members shows, by the member's name.
    private func memberFaces(in dossier: AirGroupDossierController) -> [String: TileFace] {
        var faces: [String: TileFace] = [:]
        for row in allViews(AirGroupMemberRow.self, in: dossier.view) {
            faces[row.member.name] = try? face(in: row)
        }
        return faces
    }
}

/**
 P2: the conversation with a contact whose own link is down, while the member they are in a group of yours is online
 there and the group connected. The line under the header says where they are online, the line under the field that
 the message waits for the link of the two of you; it goes on its own once that link is up. Anything else reads as
 before: their link up, the group not connected, the member offline, a member who is no contact of yours.
 */
final class ContactOnlineInGroupTests: XCTestCase {
    private var world: ContactWorld?
    private var screen: ChatPrivateController?
    private var ownNode: AirNetworkState = .connecting
    /// When the contact was last online: two and a half days ago, past the day in which a contact only reads as
    /// connecting while our own links settle.
    private var lastSeen: TimeInterval = 0

    override func setUp() {
        super.setUp()
        // While our own node is not online the line under the field speaks of it instead of the person.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screen goes first: as it goes, its field ends the typing through the submanagers it holds weakly.
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        AirSelfNetwork.update(ownNode)
        let directory = world?.directory
        world = nil
        directory.map { try? FileManager.default.removeItem(at: $0) }
        super.tearDown()
    }

    /// The tester's case.
    func testOfflineHereAndOnlineInAGroupSaysWhereAndThatTheMessageWaitsForTheDirectLink() throws {
        let (world, bilal, _) = try bilalInBookClub()
        try assertOnline(in: "Book club", try openConversation(with: bilal, in: world))
    }

    func testAGroupNotConnectedSaysNothingOfThem() throws {
        let (world, bilal, _) = try bilalInBookClub(groupConnected: false)
        try assertAsBefore(try openConversation(with: bilal, in: world), online: false)
    }

    func testTheMemberOfflineInTheGroupSaysNothingOfThem() throws {
        let (world, bilal, _) = try bilalInBookClub(memberOnline: false)
        try assertAsBefore(try openConversation(with: bilal, in: world), online: false)
    }

    func testAContactOnlineHereHasTheLiveLines() throws {
        let (world, bilal, _) = try bilalInBookClub(connection: .UDP)
        try assertAsBefore(try openConversation(with: bilal, in: world), online: true)
    }

    func testAMemberYouHaveNotExchangedIdsWithSaysNothingOfThem() throws {
        let (world, bilal, _) = try bilalInBookClub(linked: false)
        try assertAsBefore(try openConversation(with: bilal, in: world), online: false)
    }

    /// Bilal is online in two groups and in Khandaq Community: the line names the first of them in the chat list, the
    /// group with the newest message, and the Community, which stands above every other group.
    func testTheFirstSuchGroupInTheOrderOfTheChatListIsNamed() throws {
        let (world, bilal, _) = try bilalInBookClub()
        let hiking = try world.addGroup("Hiking", number: 14, chatId: hikingId, activity: 1_800_000_500)
        try world.addMember("Bilal", peerId: 3, key: bilalHikingKey, to: hiking)
        world.groups.links[bilalHikingKey] = bilalContactKey
        let screen = try openConversation(with: bilal, in: world)
        try assertOnline(in: "Hiking", screen)

        let community = try world.addGroup("", number: 16, chatId: KhandaqCommunity.chatIdHex, activity: 1_700_000_000)
        try world.addMember("Bilal", peerId: 3, key: bilalCommunityKey, to: community)
        world.groups.links[bilalCommunityKey] = bilalContactKey
        peersUpdated(community)
        try assertOnline(in: KhandaqCommunity.displayName, screen)
    }

    func testAGroupWithNoNameIsNamedAsTheChatListNamesIt() throws {
        let (world, bilal, group) = try bilalInBookClub()
        try world.write {
            group.groupName = ""
        }
        try assertOnline(in: String(localized: "group_chat_default_title"), try openConversation(with: bilal, in: world))
    }

    /// The member comes online, the group loses its link and gets it back, then the contact's own link comes up: the
    /// lines follow each change on the screen as it is.
    func testTheLinesFollowTheMemberTheGroupAndTheContact() throws {
        let (world, bilal, group) = try bilalInBookClub(memberOnline: false)
        let screen = try openConversation(with: bilal, in: world)
        try assertAsBefore(screen, online: false)

        world.groups.onlinePeers[group.groupNumber, default: []].insert(3)
        peersUpdated(group)
        try assertOnline(in: "Book club", screen)

        world.groups.connectingGroups.insert(group.groupNumber)
        connectionChanged(group)
        try assertAsBefore(screen, online: false)
        world.groups.connectingGroups.remove(group.groupNumber)
        connectionChanged(group)
        try assertOnline(in: "Book club", screen)

        try world.write {
            bilal.connectionStatus = .UDP
            bilal.isConnected = true
        }
        runMainLoop(until: { (try? self.lines(of: screen))?.presence == AirPresenceLine.text(reach: .direct, isTyping: false) })
        try assertAsBefore(screen, online: true)
    }

    func testTheNewStringsAreInEveryLanguageWithTheNameInThem() {
        for language in AppLanguage.supportedCodes {
            guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
                  let table = NSDictionary(contentsOfFile: path) as? [String: String] else {
                XCTFail("no Localizable.strings for \(language)")
                continue
            }
            for key in ["air_presence_in_group_format"] {
                XCTAssertEqual(table[key]?.components(separatedBy: "%@").count, 2, "\(language): \(key) does not name it once")
            }
            // The name of the group in quotes, as the other lines of the app name a group: the quotes of the language
            // (« », “ ”, „ “, 「 」, French with its spaces).
            let presence = table["air_presence_in_group_format"] ?? ""
            let quoted = ["«%@»", "« %@ »", "«\u{00A0}%@\u{00A0}»", "«\u{202F}%@\u{202F}»", "“%@”", "„%@“", "「%@」"]
            XCTAssertTrue(quoted.contains { presence.contains($0) }, "\(language): the group's name is not in quotes")
            if language == "en" {
                XCTAssertEqual(table["air_presence_in_group_format"], "online in «%@»")
            }
        }
    }

    // MARK: - Helpers

    /// Your contact Bilal Rahimov, offline here unless `connection` says otherwise, and «Book club», connected unless
    /// told otherwise, where the member Bilal, online unless told otherwise, is that contact unless `linked` is false.
    /// Chen, whom you have not exchanged IDs with, is online there.
    private func bilalInBookClub(connection: OCTToxConnectionStatus = .none,
                                 linked: Bool = true,
                                 memberOnline: Bool = true,
                                 groupConnected: Bool = true) throws -> (ContactWorld, OCTFriend, OCTChat) {
        let world = try ContactWorld()
        self.world = world
        lastSeen = Date().timeIntervalSince1970 - 2.5 * 86400
        let bilal = try world.addContact("Bilal Rahimov", key: bilalContactKey, connection: connection, lastSeen: lastSeen)
        let group = try world.addGroup("Book club", number: 12, chatId: bookClubId, connected: groupConnected)
        try world.addMember("Bilal", peerId: 3, key: bilalMemberKey, to: group, online: memberOnline)
        try world.addMember("Chen", peerId: 5, key: chenMemberKey, to: group)
        if linked {
            world.groups.links[bilalMemberKey] = bilalContactKey
        }
        return (world, bilal, group)
    }

    private func openConversation(with friend: OCTFriend, in world: ContactWorld) throws -> ChatPrivateController {
        let chat = try XCTUnwrap(world.realmManager.getOrCreateChat(with: friend))
        let delegate = QuietConversation()
        world.kept.append(delegate)
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: world.chats,
                                           submanagerObjects: world.objects,
                                           submanagerFiles: world.files,
                                           submanagerUser: world.user,
                                           submanagerGroups: world.groups,
                                           delegate: delegate)
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        // The first answer of the contact's Realm watch comes on a later turn of the main loop and reads the groups
        // again: only after it is a change the test makes heard as one.
        settle(0.3)
        return screen
    }

    /// The line under the name in the title and the line under the field.
    private func lines(of screen: ChatPrivateController) throws -> (presence: String?, hint: AirComposeHint) {
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the conversation has no title")
        let field = try XCTUnwrap(allViews(ChatInputView.self, in: screen.view).first, "the conversation has no field")
        return (title.presence, try XCTUnwrap(field.hintView, "the field has no line under it").hint)
    }

    /// The line under the name says that Bilal is online in `group`; the line under the field says nothing of him
    /// (task 19A: "Waits in transit: the direct link with Bilal is not up yet" before).
    private func assertOnline(in group: String, _ screen: ChatPrivateController, file: StaticString = #file, line: UInt = #line) throws {
        let shown = try lines(of: screen)
        // KHANDAQ (names, docs/NAMES.md §6.2): the names in the lines are isolated.
        XCTAssertEqual(shown.presence, String(localized: "air_presence_in_group_format", NameDisplay.isolate(group)), "the line under the name",
                       file: file, line: line)
        XCTAssertEqual(shown.hint.text, "", "the line under the field", file: file, line: line)
    }

    /// The line says what it said before: Bilal online, or offline since he was last seen.
    private func assertAsBefore(_ screen: ChatPrivateController, online: Bool, file: StaticString = #file, line: UInt = #line) throws {
        let shown = try lines(of: screen)
        if online {
            XCTAssertEqual(shown.presence, AirPresenceLine.text(reach: .direct, isTyping: false), "the line under the name",
                           file: file, line: line)
        }
        else {
            XCTAssertEqual(shown.presence, AirPresenceLine.awayText(seconds: Date().timeIntervalSince1970 - lastSeen),
                           "the line under the name", file: file, line: line)
        }
        XCTAssertEqual(shown.hint.text, "", "the line under the field", file: file, line: line)
    }

    /// What objcTox posts once it has stored the members toxcore lists now; the screen hears it on the main queue.
    private func peersUpdated(_ chat: OCTChat) {
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
    }

    /// What objcTox posts once the group's link changed.
    private func connectionChanged(_ chat: OCTChat) {
        NotificationCenter.default.post(name: .octGroupConnectionStatusChange, object: nil,
                                        userInfo: [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
    }
}

/**
 objcTox, on a profile of the test's own with the groups submanager and the store of the exchange (GroupTestBed): the
 members of a group known as contacts, and the members known as a contact in every group, each in one read of the
 links; only while that contact is still yours, as contactPublicKeyForMemberPublicKeyHex:inChat: answers for one.
 */
final class GroupContactLookupTests: XCTestCase {
    private var bed: GroupTestBed?

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testTheMembersOfAGroupKnownAsContactsAreReadAtOnce() throws {
        let (bed, store) = try bookClub()
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        store.saveLink(try link(to: bilalContactKey), forMember: bilalMemberKey.lowercased(), inGroup: chatId)
        store.saveLink(try link(to: danaContactKey), forMember: danaMemberKey.lowercased(), inGroup: chatId)
        // The same contact in another group, as another member there.
        store.saveLink(try link(to: bilalContactKey), forMember: bilalHikingKey.lowercased(), inGroup: hikingId.lowercased())
        try addContact(bilalContactKey, to: bed.realmManager)

        // Dana is no contact of yours: her link stays and says nothing.
        XCTAssertEqual(bed.groups.contactPublicKeysByMemberPublicKeyHex(in: bed.chat), [bilalMemberKey.uppercased(): bilalContactKey.uppercased()])
        XCTAssertEqual(bed.groups.contactPublicKey(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat), bilalContactKey.uppercased())
        XCTAssertNil(bed.groups.contactPublicKey(forMemberPublicKeyHex: danaMemberKey, in: bed.chat))
    }

    func testTheMembersKnownAsAContactAreFoundInEveryGroup() throws {
        let (bed, store) = try bookClub()
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        store.saveLink(try link(to: bilalContactKey), forMember: bilalMemberKey.lowercased(), inGroup: chatId)
        store.saveLink(try link(to: bilalContactKey), forMember: bilalHikingKey.lowercased(), inGroup: hikingId.lowercased())
        store.saveLink(try link(to: danaContactKey), forMember: danaMemberKey.lowercased(), inGroup: chatId)
        try addContact(bilalContactKey, to: bed.realmManager)

        let expected = [chatId.uppercased(): [bilalMemberKey.uppercased()], hikingId.uppercased(): [bilalHikingKey.uppercased()]]
        XCTAssertEqual(bed.groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: bilalContactKey), expected)
        XCTAssertEqual(bed.groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: bilalContactKey.lowercased()), expected,
                       "a key in lower case finds another contact")
        XCTAssertEqual(bed.groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: danaContactKey), [:], "a contact removed is found")
        XCTAssertEqual(bed.groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: chenMemberKey), [:], "a key nobody is known as is found")
        XCTAssertEqual(bed.groups.memberPublicKeysByChatIdHex(forContactPublicKeyHex: "B3B4"), [:], "a piece of a key is found")
    }

    /// KHANDAQ (inbox #161, docs/DESIGN-group-member-proof.md section 8): a link kept before the proof waits for its
    /// contact while that contact is still yours; a claim made since, a link and a member of no record say nothing.
    func testALinkKeptBeforeTheProofWaitsForItsContactWhileTheyAreYours() throws {
        let (bed, store) = try bookClub()
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        // As a client of before kept Bilal: a row of kqgclink without the mark of the proof.
        _ = bed.realmManager.setNgcValue("{\"c\":\"\(bilalContactKey)\",\"a\":\"\"}",
                                         forKey: "kqgclink|\(chatId)|\(bilalMemberKey.lowercased())")
        XCTAssertFalse(bed.groups.keptLinkWaits(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat),
                       "a link to someone who is no contact of yours")
        try addContact(bilalContactKey, to: bed.realmManager)
        XCTAssertTrue(bed.groups.keptLinkWaits(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat))
        XCTAssertTrue(bed.groups.keptLinkWaits(forMemberPublicKeyHex: bilalMemberKey.lowercased(), in: bed.chat))
        XCTAssertNil(bed.groups.contactPublicKey(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat), "it is no link")

        // A claim made since, of the same contact: nothing, an impostor's included.
        let claim = try GroupTestBed.appClass("OCTGroupContactClaim", as: OCTGroupContactClaim.Type.self)
            .init(groupChatIdHex: chatId, memberPublicKeyHex: chenMemberKey.lowercased(),
                  contactPublicKeyHex: bilalContactKey, contactAddressHex: nil, memberName: "Chen",
                  nonceHex: "0102030405060708", acceptWaits: false, madeByExchange: false, since: 1000,
                  confirmed: false, selfKeyHex: "")
        XCTAssertTrue(store.save(claim, at: 1000))
        XCTAssertFalse(bed.groups.keptLinkWaits(forMemberPublicKeyHex: chenMemberKey, in: bed.chat),
                       "a claim made since")
        // A link to a contact, and a member of no record.
        store.saveLink(try link(to: danaContactKey), forMember: danaMemberKey.lowercased(), inGroup: chatId)
        try addContact(danaContactKey, to: bed.realmManager)
        XCTAssertFalse(bed.groups.keptLinkWaits(forMemberPublicKeyHex: danaMemberKey, in: bed.chat), "a link")
        XCTAssertFalse(bed.groups.keptLinkWaits(forMemberPublicKeyHex: bilalHikingKey, in: bed.chat), "no record")

        // Bilal confirms it: a link, the line goes.
        let kept = try XCTUnwrap(store.claims(ofContact: bilalContactKey).first { $0.since == 0 })
        store.confirm(kept, selfKeyHex: nil)
        XCTAssertFalse(bed.groups.keptLinkWaits(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat))
        XCTAssertEqual(bed.groups.contactPublicKey(forMemberPublicKeyHex: bilalMemberKey, in: bed.chat),
                       bilalContactKey.uppercased())
    }

    // MARK: - Helpers

    /// The groups submanager on a bed with its group «Book club», and the store of the exchange on the same profile.
    private func bookClub() throws -> (GroupTestBed, OCTGroupContactStore) {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        self.bed = bed
        let store = try XCTUnwrap(GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self)
            .init(realmManager: bed.realmManager))
        return (bed, store)
    }

    /// The link the exchange keeps for a member, to the contact with that key; the ID of then is left out.
    private func link(to contactKey: String) throws -> OCTGroupContactLink {
        return try GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
            .init(contactPublicKeyHex: contactKey, contactAddressHex: nil)
    }

    private func addContact(_ key: String, to realmManager: OCTRealmManager) throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = "Bilal Rahimov"
        friend.name = "Bilal Rahimov"
        friend.capabilities2 = ""
        realmManager.add(friend)
    }
}

// MARK: - The world of the tests

/// «Book club» of the tests of the photos: the group, your contact Bilal Rahimov, and the rows of its members by name.
/// Objects of the app's classes as the test made them: one read back from Realm does not cast to this bundle's copy.
private struct BookClub {
    let world: ContactWorld
    let chat: OCTChat
    let bilal: OCTFriend
    let members: [String: OCTGroupPeer]
}

/// The groups of the tests: a member is the contact `links` names by the member's key, as the exchange keeps them
/// (OCTGroupContactStore). Whether that contact is still yours is the screen's to find out, as in the app.
private final class LinkedGroups: OCTSubmanagerGroupsMock {
    var links: [String: String] = [:]

    override func contactPublicKey(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> String? {
        return links[memberPublicKeyHex.uppercased()]
    }
}

/// A profile of the test's own, every object of the app's copy of its class (OwnCaptionOrderTests says why): your groups,
/// the members toxcore lists in them, your contacts, and the submanagers the screens hold weakly.
private final class ContactWorld {
    let directory: URL
    let realmManager: OCTRealmManager
    let groups = LinkedGroups()
    let objects: OCTSubmanagerObjectsMock
    let chats: OCTSubmanagerChatsMock
    let friends = OCTSubmanagerFriendsMock()
    let files = OCTSubmanagerFilesMock()
    let user = OCTSubmanagerUserMock()
    /// What else the screens hold weakly.
    var kept: [AnyObject] = []

    var realm: RLMRealm {
        return realmManager.realm
    }

    init() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("member-contact-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        groups.realm = realmManager.realm
        objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        chats = OCTSubmanagerChatsMock(realm: realmManager.realm)
    }

    /// A group of yours, connected unless told otherwise; `activity` is when its last message came, which the chat list
    /// sorts by.
    @discardableResult
    func addGroup(_ name: String, number: Int32, chatId: String, activity: TimeInterval = 1_800_000_000,
                  connected: Bool = true) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        chat.groupChatIdHex = chatId
        chat.groupPeerCount = 3
        chat.lastActivityDateInterval = activity
        chat.lastReadDateInterval = activity + 3600
        realmManager.add(chat)
        if !connected {
            groups.connectingGroups.insert(number)
        }
        return chat
    }

    /// A member of the group as toxcore lists them, online unless told otherwise.
    @discardableResult
    func addMember(_ name: String, peerId: Int32, key: String, to chat: OCTChat, online: Bool = true) throws -> OCTGroupPeer {
        let chatKey: String = chat.uniqueIdentifier
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chatKey):\(peerId)"
        peer.chatUniqueIdentifier = chatKey
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        realmManager.add(peer)
        if online {
            groups.onlinePeers[chat.groupNumber, default: []].insert(peerId)
        }
        return peer
    }

    /// One of your contacts, with a photo of `photo` pixels when given.
    @discardableResult
    func addContact(_ name: String, key: String, photo: CGSize? = nil, connection: OCTToxConnectionStatus = .none,
                    lastSeen: TimeInterval = Date().timeIntervalSince1970 - 2.5 * 86400) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = name
        friend.name = name
        friend.capabilities2 = ""
        friend.connectionStatus = connection
        friend.isConnected = connection != .none
        friend.lastSeenOnlineInterval = lastSeen
        friend.avatarData = photo.map { ContactWorld.photoData($0) }
        realmManager.add(friend)
        return friend
    }

    /// A text of a member in the group's feed, as objcTox stores one: with the author's number, key and name.
    func store(_ text: String, by peerId: Int32, key: String, name: String, at date: TimeInterval, in chat: OCTChat) throws {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.isDelivered = true
        messageText.groupSenderPubkey = key.lowercased()
        messageText.groupPeerName = name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.groupSenderPeerId = peerId
        message.messageText = messageText
        realmManager.add(message)
    }

    func write(_ change: () throws -> Void) throws {
        let realm = self.realm
        realm.beginWriteTransaction()
        do {
            try change()
        }
        catch {
            realm.cancelWriteTransaction()
            throw error
        }
        try realm.commitWriteTransaction()
    }

    /// A photo of one colour, `size` pixels.
    static func photoData(_ size: CGSize) -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
    }
}

/// What a tile shows: the photo, or the initials when it has none.
private struct TileFace {
    let photo: UIImage?
    let initials: String?

    init(_ tile: AirTileView) {
        photo = tile.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden && $0.image != nil }?.image
        initials = tile.subviews.compactMap { $0 as? UILabel }.first?.text
    }
}

/// What the one tile in `view` shows.
private func face(in view: UIView) throws -> TileFace {
    let tiles = allViews(AirTileView.self, in: view)
    XCTAssertEqual(tiles.count, 1, "\(type(of: view)) has \(tiles.count) tiles")
    return TileFace(try XCTUnwrap(tiles.first, "\(type(of: view)) has no tile"))
}

private func allViews<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
    var found: [T] = []
    for subview in view.subviews {
        if let match = subview as? T {
            found.append(match)
        }
        found += allViews(type, in: subview)
    }
    return found
}

private extension XCTestCase {
    /// Lets the main loop run for `seconds`: the screen appears, loads its feed and hears from its lists.
    func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// Lets the main loop run until `condition` holds, `timeout` seconds at the most: a change of the profile reaches
    /// the screens through Realm, on a later turn of the loop.
    func runMainLoop(until condition: () -> Bool, timeout: TimeInterval = 5) {
        let end = Date(timeIntervalSinceNow: timeout)
        while !condition() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }
}

private final class QuietGroupScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class QuietConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
