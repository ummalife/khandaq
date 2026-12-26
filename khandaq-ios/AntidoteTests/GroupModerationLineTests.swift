// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): what our own device shows of a group that removed us or
 banned our key, over the submanager of the unit tests (OCTSubmanagerGroupsMock) and the line objcTox keeps with the
 group (groupModerationLine(in:)). The field gives way to "You were removed from this group." or "You were banned from
 this group.", and the dossier of the group left says the same line under its name; a group that we left ourselves
 says "You left this group." in both, as before. A join that objcTox refuses for the ban says that line: by the group's
 link or its key where Join is on the join sheet, and by a toast on the card of an invitation, which stays. As
 Android's GroupModeration.leftWords and joinFailedWords, and the words of its join by ID. The question of an
 invitation from someone who is not a contact is read in its source (GroupModerationWiringTests).
 */
final class GroupModerationLineTests: XCTestCase {
    fileprivate static let groupNumber: Int32 = 47
    fileprivate static let chatId = String(repeating: "C9", count: 32)
    /// The contact who invites: the test's own key, no person's.
    private static let inviterKey = String(repeating: "A7", count: 32)
    /// An invitation into the group: its ID, then what toxcore adds to it.
    private static let invitation = Data(repeating: 0xC9, count: 32) + Data([0x01, 0x02, 0x03, 0x04])

    private var directories: [URL] = []
    private var windows: [UIWindow] = []
    private var kept: [AnyObject] = []
    /// The invitations the test added to the app's, taken away after it.
    private var invites: [String] = []
    private var filter: AirFilter = .all
    /// What the toasts said, in their order (AirToast.post).
    private var said: [String] = []
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    /// What stood over the window of the app before the test: errors show there (UIAlertController.showWithTitle).
    private var appTopBefore: UIViewController?

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        filter = AirFilter.current
        AirFilter.current = .all
        appTopBefore = Self.topOfTheApp()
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
        // An error the test put over the window of the app goes, so that the next test finds the window as it was.
        if let alert = newAlert() {
            alert.presentingViewController?.dismiss(animated: false)
            settle(0.3)
        }
        appTopBefore = nil
        invites.forEach { AirGroupInvites.shared.remove(id: $0) }
        invites = []
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        AirFilter.current = filter
        super.tearDown()
    }

    // MARK: - In place of the field, and in the dossier (rules 39 and 40)

    /// toxcore removes us while the chat is open: objcTox keeps the line, leaves the group and tells it as a change of
    /// the group's connection. The field gives way to "You were removed from this group.", with nobody to ask.
    func testTheFieldGivesWayToTheLineOfARemovalThatComesWhileTheChatIsOpen() throws {
        let world = try self.world()
        let screen = try chat(world)
        XCTAssertTrue(screen.readOnlyBar.isHidden, "the field of a group that we are in gave way")
        XCTAssertFalse(screen.chatInputView.isHidden)

        try takenOut(world, line: kOCTGroupModerationLineRemoved)

        XCTAssertFalse(screen.readOnlyBar.isHidden, "the field of a group that removed us stayed")
        XCTAssertTrue(screen.chatInputView.isHidden, "the field stood under the line")
        XCTAssertEqual(barText(of: screen), String(localized: "air_group_moderation_removed"))
        let ask = try XCTUnwrap(view(in: screen.readOnlyBar, "air.group.readOnly.ask"))
        XCTAssertTrue(ask.isHidden, "a group that removed us offered someone to ask")
    }

    /// A group that a ban of our key took us out of, opened: "You were banned from this group." in place of the field.
    /// One that we left ourselves says "You left this group.", as before.
    func testTheChatOfAGroupThatBannedUsSaysSoAndOneWeLeftSaysWeLeft() throws {
        let banned = try world()
        try takenOut(banned, line: kOCTGroupModerationLineBanned)
        let screen = try chat(banned)
        XCTAssertFalse(screen.readOnlyBar.isHidden, "the field of a group that banned us stayed")
        XCTAssertEqual(barText(of: screen), String(localized: "air_group_moderation_banned"))

        let left = try world()
        try takenOut(left, line: nil)
        XCTAssertEqual(barText(of: try chat(left)), String(localized: "air_group_left_bar"))
    }

    /// The dossier of a group left says the line of its field under its name: of the ban that comes while it is open,
    /// of a removal, and "You left this group." for a group that we left ourselves, as before.
    func testTheDossierOfAGroupLeftSaysTheLineOfItsField() throws {
        let banned = try world()
        let open = try dossier(banned)
        XCTAssertEqual(texts(of: open, "air.group.dossier.left"), [], "the dossier of a group that we are in")

        try takenOut(banned, line: kOCTGroupModerationLineBanned)
        XCTAssertEqual(texts(of: open, "air.group.dossier.left"), [String(localized: "air_group_moderation_banned")])

        let removed = try world()
        try takenOut(removed, line: kOCTGroupModerationLineRemoved)
        XCTAssertEqual(texts(of: try dossier(removed), "air.group.dossier.left"),
                       [String(localized: "air_group_moderation_removed")])

        let left = try world()
        try takenOut(left, line: nil)
        XCTAssertEqual(texts(of: try dossier(left), "air.group.dossier.left"),
                       [String(localized: "air_group_left_bar")])
    }

    // MARK: - A join that a ban refuses (rule 40)

    /// The group's link opens the join sheet with its key (docs/LINKS.md section 7); a key typed or scanned stands in
    /// the same field. Join, which objcTox refuses for the ban, says the line where Join is, as Android's screen does;
    /// the sheet stays and no chat opens.
    func testJoinByTheGroupsLinkOrKeyThatABanRefusesSaysTheLineWhereJoinIs() throws {
        let world = try self.world()
        try takenOut(world, line: kOCTGroupModerationLineBanned)
        let stack = KhandaqNavigationController(rootViewController: UIViewController())
        let coordinator = ChatsTabCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: world.objects,
                                              submanagerChats: world.chats, submanagerGroups: world.groups,
                                              submanagerFiles: world.files, submanagerUser: world.user,
                                              submanagerFriends: world.friends, navigationController: stack)
        kept.append(coordinator)
        try show(stack)
        let host = try XCTUnwrap(stack.topViewController)

        coordinator.joinGroupFromExternal(chatIdHex: Self.chatId, from: host)
        settle(0.8)
        let navigation = try XCTUnwrap(host.presentedViewController as? UINavigationController,
                                       "the link opened nothing")
        let sheet = try XCTUnwrap(navigation.viewControllers.first as? AirJoinGroupController)
        let join = try XCTUnwrap(view(in: sheet.view, "air.joinGroup.join") as? UIControl)
        XCTAssertTrue(join.isEnabled, "no Join for a group that we left")

        join.sendActions(for: .touchUpInside)
        settle(0.5)

        XCTAssertEqual(world.groups.joinsAsked, 1)
        XCTAssertEqual(noteText(of: sheet), String(localized: "air_group_moderation_banned"))
        XCTAssertTrue(host.presentedViewController === navigation, "the join sheet went")
        XCTAssertEqual(stack.viewControllers.count, 1, "a chat opened")
    }

    /// Join on the card of an invitation into the group, which objcTox refuses for the ban: the line by a toast, as
    /// Android's card says it, and no alert; the card and its invitation stay, for Decline. Join with a password ends
    /// in the same place (AirListDataSource.joinGroup).
    func testJoinOnTheCardOfAnInvitationThatABanRefusesSaysTheLineByAToast() throws {
        let world = try self.world()
        try takenOut(world, line: kOCTGroupModerationLineBanned)
        let inviter = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        inviter.nickname = "Amina"
        inviter.publicKey = Self.inviterKey
        inviter.friendNumber = 4
        inviter.capabilities2 = ""
        world.realmManager.add(inviter)
        let invite = AirGroupInvites.shared.add(inviterKey: Self.inviterKey, groupName: "Reading circle",
                                                data: Self.invitation)
        invites.append(invite.id)
        let table = try list(world)
        let card = try XCTUnwrap(inviteCard(in: table), "no card of the invitation")
        let join = try XCTUnwrap(view(in: card, "air.invite.join") as? UIControl)
        said = []

        join.sendActions(for: .touchUpInside)
        settle(0.6)

        XCTAssertEqual(world.groups.invitationsAsked, 1)
        XCTAssertEqual(said, [String(localized: "air_group_moderation_banned")])
        XCTAssertNil(newAlert(), "the refusal of a ban came as an alert")
        XCTAssertNotNil(inviteCard(in: table), "the card went")
        XCTAssertNotNil(AirGroupInvites.shared.item(id: invite.id), "the invitation went")
    }

    // MARK: - The world

    /// A group of the test's own in a Realm of the test's own, and the submanagers of the unit tests over it: the
    /// screens hold them weakly, the world keeps them.
    fileprivate final class World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let groups = BanRefusingGroups()
        let objects: OCTSubmanagerObjectsMock
        let chats: OCTSubmanagerChatsMock
        let friends = OCTSubmanagerFriendsMock()
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()

        init(realmManager: OCTRealmManager, chat: OCTChat) {
            let realm: RLMRealm = realmManager.realm
            self.realmManager = realmManager
            self.chat = chat
            objects = OCTSubmanagerObjectsMock(realm: realm)
            chats = OCTSubmanagerChatsMock(realm: realm)
            groups.realm = realm
            groups.selfRoles[GroupModerationLineTests.groupNumber] = .user
            groups.knownChats = [chat]
            friends.realm = realm
        }
    }

    /// A public group that we are in as a member, connected.
    private func world() throws -> World {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = try directory().appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = Self.groupNumber
        chat.groupName = "Reading circle"
        chat.groupPeerCount = 2
        chat.groupChatIdHex = Self.chatId
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        realmManager.add(chat)
        let world = World(realmManager: realmManager, chat: chat)
        kept.append(world)
        return world
    }

    /// As objcTox takes us out of the world's group: the line of a removal or a ban kept first (none: we left the group
    /// ourselves), then the group left with its history, told as a change of the group's connection.
    private func takenOut(_ world: World, line: String?) throws {
        if let line = line {
            world.groups.moderationLines[world.chat.uniqueIdentifier] = line
        }
        try world.groups.leaveGroupKeepingHistory(in: world.chat)
        NotificationCenter.default.post(name: .octGroupConnectionStatusChange, object: nil,
                                        userInfo: [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey:
                                                       world.chat.uniqueIdentifier])
        settle(0.3)
    }

    // MARK: - The screens

    /// The chat of the world's group, open in a window.
    private func chat(_ world: World) throws -> ChatGroupController {
        let delegate = QuietLineChat()
        kept.append(delegate)
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                         submanagerGroups: world.groups, submanagerObjects: world.objects,
                                         submanagerFriends: world.friends, submanagerChats: world.chats,
                                         submanagerUser: world.user, delegate: delegate)
        host(UINavigationController(rootViewController: screen))
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        settle(0.2)
        return screen
    }

    /// The dossier of the world's group, open in a window.
    private func dossier(_ world: World) throws -> AirGroupDossierController {
        let dossier = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                                submanagerGroups: world.groups, submanagerObjects: world.objects,
                                                submanagerChats: world.chats, submanagerFiles: world.files,
                                                submanagerFriends: world.friends)
        host(UINavigationController(rootViewController: dossier))
        dossier.loadViewIfNeeded()
        dossier.viewWillAppear(false)
        return dossier
    }

    /// The app's list of chats over the world, with the cards of its invitations, in a window of the app's scene.
    private func list(_ world: World) throws -> UITableView {
        let table = UITableView()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                     submanagerChats: world.chats, submanagerGroups: world.groups,
                                     submanagerObjects: world.objects, submanagerFriends: world.friends)
        kept += [list, table]
        let holder = UIViewController()
        try show(holder)
        holder.view.addSubview(table)
        table.frame = holder.view.bounds
        list.willAppear()
        list.didAppear()
        settle(AirListDataSource.presenceRebuildInterval + 0.3)
        return table
    }

    /// The card of the invitation on the list; nil once it is gone.
    private func inviteCard(in table: UITableView) -> AirRequestCell? {
        table.layoutIfNeeded()
        return table.visibleCells.compactMap { $0 as? AirRequestCell }
            .first { $0.accessibilityIdentifier == "air.invite" }
    }

    /// What the bar in place of the field says.
    private func barText(of screen: ChatGroupController) -> String? {
        return (view(in: screen.readOnlyBar, "air.group.readOnly.text") as? UILabel)?.text
    }

    /// What the note under Join of the join sheet says.
    private func noteText(of sheet: AirJoinGroupController) -> String? {
        guard let note = view(in: sheet.view, "air.joinGroup.why") else {
            return nil
        }
        return (view(in: note, "air.field.note") as? UILabel)?.text
    }

    /// `root` in a window of the test's own, laid out, as the contract tests of the group screens host theirs.
    private func host(_ root: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = root
        window.isHidden = false
        root.view.layoutIfNeeded()
        windows.append(window)
    }

    /// `root` in a window of the app's scene, at the size of a phone: what it presents shows.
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

    /// What stands over the window of the app, the controller shown there last.
    private static func topOfTheApp() -> UIViewController? {
        var top = UIApplication.shared.delegate?.window??.rootViewController
        while let shown = top?.presentedViewController {
            top = shown
        }
        return top
    }

    /// The alert put over the window of the app since the test began, if any.
    private func newAlert() -> UIAlertController? {
        guard let alert = Self.topOfTheApp() as? UIAlertController, alert !== appTopBefore else {
            return nil
        }
        return alert
    }

    /// The main run loop for `seconds`: a presentation or a change of the screens in progress ends.
    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }

    private func directory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-moderation-line-\(UUID().uuidString)")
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

/// The submanager of the unit tests, refusing a join of a group kept with the line of a ban as objcTox does, before
/// anything else of the join (OCTToxErrorGroupJoinBanned, OCTToxErrorGroupInviteAcceptBanned); any other join as the
/// submanager makes it.
private final class BanRefusingGroups: OCTSubmanagerGroupsMock {
    /// The chats whose groups it knows: objcTox reads the line kept with a group's chat.
    var knownChats: [OCTChat] = []
    private(set) var joinsAsked = 0
    private(set) var invitationsAsked = 0

    override func joinGroup(withChatIdHex chatIdHex: String!, peerName: String!, password: String?,
                            error: NSErrorPointer) -> OCTToxGroupNumber {
        joinsAsked += 1
        guard !refuses(chatIdHex) else {
            error?.pointee = NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupJoin.banned.rawValue,
                                     userInfo: nil)
            return kOCTToxGroupNumberFailure
        }
        return super.joinGroup(withChatIdHex: chatIdHex, peerName: peerName, password: password, error: error)
    }

    override func joinGroupInvite(fromFriendNumber friendNumber: OCTToxFriendNumber, invite inviteData: Data!,
                                  groupName: String?, typedPassword: String?) throws -> OCTChat {
        invitationsAsked += 1
        let chatIdHex = (inviteData ?? Data()).prefix(32).map { String(format: "%02X", $0) }.joined()
        guard !refuses(chatIdHex) else {
            throw NSError(domain: kOCTToxErrorDomain, code: OCTToxErrorGroupInviteAccept.banned.rawValue, userInfo: nil)
        }
        return try super.joinGroupInvite(fromFriendNumber: friendNumber, invite: inviteData, groupName: groupName,
                                         typedPassword: typedPassword)
    }

    /// Whether the group of `chatIdHex` is kept here with the line of a ban (OCTGroupModerations refusesJoinOfChatId:).
    private func refuses(_ chatIdHex: String?) -> Bool {
        let id = (chatIdHex ?? "").uppercased()
        return knownChats.contains { chat in
            !chat.isInvalidated && (chat.groupChatIdHex ?? "").uppercased() == id
                && groupModerationLine(in: chat) == kOCTGroupModerationLineBanned
        }
    }
}

private final class QuietLineChat: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
