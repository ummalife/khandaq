// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06): the group screens as the kit v2 draws them, light and dark, for a look beside the kit's
 mockups: the group settings of the founder and of a member (option rows under no heading), the dossier's sections on
 cards and its member rows, the group's Members with its bar (light, dark and in Arabic, beside the kit's `members`),
 the invite list and New group, the group password asked from below, and in the group's chat the Khandaq Community card
 and the read-only bar. Left to right, in English but for the Arabic Members; at the scale of the simulator they run
 on.
 */
final class AirGroupScreensSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var directionBefore: [UISemanticContentAttribute] = []

    override func setUp() {
        super.setUp()
        // The theme of the system, as before a profile opens; not through ThemeAppearance.preference, whose setter would
        // rebuild the app around the tests.
        ThemeAppearance.closeProfile()
        directionBefore = [TestViewDirection.views, TestViewDirection.tables,
                           TestViewDirection.collections]
        TestViewDirection.views = .forceLeftToRight
        TestViewDirection.tables = .forceLeftToRight
        TestViewDirection.collections = .forceLeftToRight
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
            window.isHidden = true
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    // MARK: - Group settings

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so (a colon
    // no checkout on Windows takes).
    func testGroupSettingsOfTheFounder() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let groups = OCTSubmanagerGroupsMock()
            groups.selfRoles[9] = .founder
            // The settings hold their submanager weakly: the test keeps it.
            kept.append(groups)
            guard let chat = groupChat() else {
                return
            }
            let settings = GroupInfoController(chat: chat, submanagerGroups: groups)
            show(settings, size: CGSize(width: 390, height: 1040), style: style)
            FBSnapshotVerifyView(settings.view, identifier: name(style))
        }
    }

    func testGroupSettingsOfAMember() {
        let groups = OCTSubmanagerGroupsMock()
        kept.append(groups)
        guard let chat = groupChat() else {
            return
        }
        let settings = GroupInfoController(chat: chat, submanagerGroups: groups)
        show(settings, size: CGSize(width: 390, height: 760), style: .light)
        FBSnapshotVerifyView(settings.view, identifier: "light")
    }

    // MARK: - Group dossier

    func testTheDossierSectionsOnCards() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            guard let dossier = makeDossier() else {
                return
            }
            show(dossier, size: CGSize(width: 390, height: 1500), style: style)
            FBSnapshotVerifyView(dossier.view, identifier: name(style))
        }
    }

    /// KHANDAQ (redesign v2, C06 `members`; a tester of TestFlight 1.4.43, 19.12.2026): the group's Members, the screen
    /// the dossier's row Members opens, with its bar (Members and the counts, Invite, Group settings), the search, the nine
    /// members of the kit's mockup on one plate and the note of who they are under them.
    func testTheMembersScreen() {
        let network = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        defer {
            AirSelfNetwork.update(network)
        }
        for style in [UIUserInterfaceStyle.light, .dark] {
            guard let members = makeMembers(names: AirGroupScreensSnapshotTest.mockupNames) else {
                return
            }
            let navigation = pushed(members, style: style)
            show(navigation, size: CGSize(width: 390, height: 844), style: style)
            settle(navigation.view)
            FBSnapshotVerifyView(navigation.view, identifier: name(style))
        }
    }

    /// The group's Members in an Arabic session: the words and the digits of Arabic, right to left.
    func testTheMembersScreenInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)),
              let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj or en.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        let bars = TestViewDirection.bars
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
            Bundle.setLanguageBundle(english)
            TestViewDirection.bars = bars
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        // Right to left from the start, the bar too, as an Arabic session lays out its views as they come (tearDown
        // puts the views', the tables' and the collections' direction back).
        TestViewDirection.views = .forceRightToLeft
        TestViewDirection.tables = .forceRightToLeft
        TestViewDirection.collections = .forceRightToLeft
        TestViewDirection.bars = .forceRightToLeft
        let network = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        defer {
            AirSelfNetwork.update(network)
        }
        guard let members = makeMembers(names: AirGroupScreensSnapshotTest.arabicNames) else {
            return
        }
        let navigation = pushed(members, style: .light)
        show(navigation, size: CGSize(width: 390, height: 844), style: .light)
        navigation.view.forceRightToLeft()
        settle(navigation.view)
        FBSnapshotVerifyView(navigation.view, identifier: "arabic")
    }

    func testMemberRowsOnOnePlate() {
        let now: TimeInterval = 1_765_000_000
        let members = [
            AirGroupMember(peerId: 0, name: "Samir Valiev", publicKey: "", role: .founder, isOnline: true, lastSeen: 0, isSelf: true),
            AirGroupMember(peerId: 1, name: "Amina Safina", publicKey: String(repeating: "A1", count: 32), role: .moderator,
                           isOnline: true, lastSeen: 0, isSelf: false),
            AirGroupMember(peerId: 2, name: "Ibrahim Gasanov", publicKey: String(repeating: "B2", count: 32), role: .user,
                           isOnline: false, lastSeen: now - 25 * 60, isSelf: false),
            AirGroupMember(peerId: 3, name: "Bilal Haddad", publicKey: String(repeating: "C3", count: 32), role: .observer,
                           isOnline: false, lastSeen: 0, isSelf: false),
        ]
        for style in [UIUserInterfaceStyle.light, .dark] {
            let rows = members.map { member in
                AirGroupMemberRow(member: member, status: AirGroupRoster.statusLine(for: member, now: now),
                                  presence: AirGroupRoster.presenceLine(for: member, now: now), opens: !member.isSelf)
            }
            let page = AirScrollController()
            show(page, size: CGSize(width: 390, height: 400), style: style)
            page.addSection(String(localized: "air_group_members"), rows: rows)
            settle(page.view)
            FBSnapshotVerifyView(page.view, identifier: name(style))
        }
    }

    // MARK: - Invite and New group

    private var inviteCandidates: [AirInviteCandidate] {
        return [
            AirInviteCandidate(friendNumber: 1, publicKey: String(repeating: "A1", count: 32), name: "Leila Abbasova",
                               isOnline: true, isMember: false),
            AirInviteCandidate(friendNumber: 2, publicKey: String(repeating: "B2", count: 32), name: "Kamil Akhmedov",
                               isOnline: true, isMember: false),
            AirInviteCandidate(friendNumber: 3, publicKey: String(repeating: "C3", count: 32), name: "Musa Aliev",
                               isOnline: false, isMember: false),
            AirInviteCandidate(friendNumber: 4, publicKey: String(repeating: "D4", count: 32), name: "Yusuf Karimov",
                               isOnline: true, isMember: true),
        ]
    }

    func testTheInviteList() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let page = AirScrollController()
            show(page, size: CGSize(width: 390, height: 420), style: style)
            let list = AirInviteListView()
            list.configure(candidates: inviteCandidates)
            list.choose(keys: [String(repeating: "A1", count: 32)])
            page.addSection(nil, views: [list])
            settle(page.view)
            FBSnapshotVerifyView(page.view, identifier: name(style))
        }
    }

    func testNewGroup() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let sheet = AirNewGroupController(candidates: inviteCandidates)
            show(sheet, size: CGSize(width: 390, height: 900), style: style)
            FBSnapshotVerifyView(sheet.view, identifier: name(style))
        }
    }

    // MARK: - Group password

    func testThePasswordAskedFromBelow() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let sheet = AirGroupPasswordPrompt.make(kind: .enter(newMember: true)) { _ in }
            show(sheet, size: CGSize(width: 390, height: 460), style: style)
            sheet.line.text = "secret"
            sheet.line.field.sendActions(for: .editingChanged)
            FBSnapshotVerifyView(sheet.view, identifier: name(style))
        }
    }

    func testThePasswordRefusedFromBelow() {
        guard let chat = groupChat() else {
            return
        }
        let groups = OfferingPasswordGroups()
        kept.append(groups)
        guard let card = AirGroupPasswordEntry.refusal(message: "Invalid group password.", chat: chat, submanagerGroups: groups) else {
            XCTFail("no refusal offering Enter password")
            return
        }
        show(card, size: CGSize(width: 390, height: 300), style: .light)
        FBSnapshotVerifyView(card.view, identifier: "light")
    }

    // MARK: - The group's chat

    func testTheCommunityCardAndTheReadOnlyBar() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            let page = UIViewController()
            page.view.backgroundColor = KQColor.chatGround
            let card = AirCommunityCardView()
            let bar = AirGroupReadOnlyBar()
            let right = AirGroupComposeRight.moderatorsOnly
            bar.configure(text: right.readOnlyText ?? "", askTitle: right.askTitle, canAsk: true)
            for part in [card, bar] {
                part.translatesAutoresizingMaskIntoConstraints = false
                page.view.addSubview(part)
            }
            NSLayoutConstraint.activate([
                card.topAnchor.constraint(equalTo: page.view.topAnchor),
                card.leadingAnchor.constraint(equalTo: page.view.leadingAnchor),
                card.trailingAnchor.constraint(equalTo: page.view.trailingAnchor),
                bar.leadingAnchor.constraint(equalTo: page.view.leadingAnchor),
                bar.trailingAnchor.constraint(equalTo: page.view.trailingAnchor),
                bar.bottomAnchor.constraint(equalTo: page.view.bottomAnchor),
            ])
            show(page, size: CGSize(width: 390, height: 560), style: style)
            FBSnapshotVerifyView(page.view, identifier: name(style))
        }
    }

    // MARK: - Helpers

    private func name(_ style: UIUserInterfaceStyle) -> String {
        return style == .dark ? "dark" : "light"
    }

    private func show(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.loadViewIfNeeded()
        controller.viewWillAppear(false)
        controller.view.frame = window.bounds
        settle(controller.view)
        windows.append(window)
    }

    /// A label that wraps settles on the second pass, as it does in the app on the next frame.
    private func settle(_ view: UIView) {
        view.setNeedsLayout()
        view.layoutIfNeeded()
        view.layoutIfNeeded()
    }

    /// An invite-only group of the test's own, Who can write: all members, no password, a limit of 50.
    private func groupChat() -> OCTChat? {
        guard let chat = try? GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init() else {
            XCTFail("no class OCTChat")
            return nil
        }
        chat.isGroup = true
        chat.groupNumber = 9
        chat.groupChatIdHex = String(repeating: "B", count: 64)
        chat.groupName = "Book club"
        chat.groupPassword = ""
        chat.groupPeerLimit = 50
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        return chat
    }

    /// A public group in a profile of the test's own, joined as a member, and its dossier (AirGroupDossierSnapshotTest).
    private func makeDossier() -> AirGroupDossierController? {
        do {
            return try dossier()
        }
        catch {
            XCTFail("the dossier did not show: \(error)")
            return nil
        }
    }

    /// `screen` pushed over a screen, as the dossier pushes it in the app's stack: its bar has the app's way back, in the
    /// look of the theme of `style` (ThemeChrome), as ChatGallerySnapshotTest draws its bar.
    private func pushed(_ screen: UIViewController, style: UIUserInterfaceStyle) -> UINavigationController {
        let navigation = KhandaqNavigationController(rootViewController: UIViewController())
        if let path = Bundle.main.path(forResource: style == .dark ? "dark-theme" : "default-theme", ofType: "yaml"),
           let yaml = try? String(contentsOfFile: path, encoding: .utf8), let theme = try? Theme(yamlString: yaml) {
            ThemeChrome.apply(to: navigation, theme: theme)
        }
        navigation.pushViewController(screen, animated: false)
        return navigation
    }

    /// The nine members of the kit's `members`: you the founder, a moderator, three more online, three offline and an
    /// observer.
    private static let mockupNames = ["Samir Valiev", "Amina Safina", "Yusuf Karimov", "Zaid", "Omar Khasanov",
                                      "Ibrahim Gasanov", "Khadija Yunusova", "Bilal Haddad", "Fatima Khalilova"]
    private static let arabicNames = ["سمير ولييف", "أمينة صافينا", "يوسف كريموف", "زيد", "عمر حسنوف", "إبراهيم حسنوف",
                                      "خديجة يونسوفا", "بلال حداد", "فاطمة خليلوفا"]

    /// The group's Members of an invite-only group you founded, with `names`: yours first, then the members of the kit's
    /// mockup in its roles and presence.
    private func makeMembers(names: [String]) -> AirGroupDossierController? {
        do {
            return try dossier(membersOnly: true) { realm, chat, groups in
                groups.selfRoles[41] = .founder
                groups.selfName = names[0]
                let roles: [OCTToxGroupRole] = [.moderator, .user, .user, .user, .user, .user, .observer, .user]
                realm.beginWriteTransaction()
                for (index, name) in names.dropFirst().enumerated() {
                    let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
                    peer.chatUniqueIdentifier = chat.uniqueIdentifier
                    peer.peerId = Int32(index + 1)
                    peer.peerName = name
                    peer.peerPublicKeyHex = String(format: "%02X", index + 1) + String(repeating: "A", count: 62)
                    peer.peerRole = Int32(roles[index].rawValue)
                    realm.add(peer)
                }
                try realm.commitWriteTransaction()
                groups.onlinePeers[41] = [1, 2, 3, 4]
            }
        }
        catch {
            XCTFail("the members did not show: \(error)")
            return nil
        }
    }

    private func dossier(membersOnly: Bool = false,
                         prepare: (RLMRealm, OCTChat, OCTSubmanagerGroupsMock) throws -> Void = { _, _, _ in }) throws
        -> AirGroupDossierController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("air-group-screens-snapshot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        // KHANDAQ (GRP-25): the head shows the group's tile, its initials in the tone of the chat (AirTone by its key):
        // a key of its own keeps that tone on every run.
        chat.uniqueIdentifier = "air-group-screens-snapshot"
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"
        chat.groupPrivacyState = Int32((membersOnly ? OCTToxGroupPrivacyState.private : .public).rawValue)
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .user
        // The screen holds its managers weakly where it can: the test keeps them.
        kept.append(groups)
        try prepare(realm, chat, groups)
        return AirGroupDossierController(theme: theme,
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                         submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                         submanagerFiles: OCTSubmanagerFilesMock(),
                                         submanagerFriends: OCTSubmanagerFriendsMock(),
                                         membersOnly: membersOnly)
    }
}

/// A group for which objcTox offers Enter password after a refusal.
private final class OfferingPasswordGroups: OCTSubmanagerGroupsMock {
    override func groupOffersPasswordEntry(for chat: OCTChat!) -> Bool {
        return true
    }
}
