// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// The people of the lists, by their keys: the first two are online.
private let people: [(name: String, key: String, isOnline: Bool)] = [
    ("Amina Safina", String(repeating: "A1", count: 32), true),
    ("Bilal Rahimov", String(repeating: "B2", count: 32), true),
    ("Musa Aliev", String(repeating: "C3", count: 32), false),
]

/**
 KHANDAQ (redesign v2, C03 forward): the kit's rows of a chat to pick, for a look beside the kit's forward: the forward
 picker with Saved Messages, a group with its photo marked, a person who is online and a group where we only read, and the
 groups a file opened in Khandaq may go to, one with its photo and its topic. KHANDAQ (PRS-01,
 docs/DESIGN-online-badge.md section 3): the online dot of the other lists of people too, on initials and on a photo:
 New call and the members "@" offers, and Invite and New group in Arabic (in English they are
 AirGroupScreensSnapshotTest's). Light and dark in English left to right, light in Arabic right to left; at the scale of
 the simulator they run on.
 */
final class ChatPickRowsSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?
    private var ownNodeBefore: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        ThemeAppearance.closeProfile()
        // The contacts are online only while our own node is.
        ownNodeBefore = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections]
        direction(.forceLeftToRight)
    }

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        AirSelfNetwork.update(ownNodeBefore)
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testTheForwardPicker() {
        everySide { language, style in
            let photo = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
            let chats = [
                ForwardTargets.Chat(id: "saved", kind: .saved, title: String(localized: "saved_messages_title"), pinned: true,
                                    pinIndex: 0, latestMs: 4, refusal: "", gone: .none),
                ForwardTargets.Chat(id: "book", kind: .group, title: "Book club", pinned: false, pinIndex: 0, latestMs: 3,
                                    refusal: "", gone: .none),
                ForwardTargets.Chat(id: "amina", kind: .person, title: "Amina Safina", pinned: false, pinIndex: 0,
                                    latestMs: 2, refusal: "", gone: .none),
                ForwardTargets.Chat(id: "lessons", kind: .group, title: "Lessons", pinned: false, pinIndex: 0, latestMs: 1,
                                    refusal: String(localized: "air_forward_read_only"), gone: .none),
            ]
            let tiles: [String: (style: AirTileView.Style, photo: UIImage?)] = [
                "saved": (.saved, nil),
                "book": (.group(initials: "BC", tone: 2), AirGroupPhoto.image(jpeg: photo, digest: nil)),
                "amina": (.person(initials: "AS", tone: 4), nil),
                "lessons": (.group(initials: "L", tone: 1), nil),
            ]
            // One chat marked, as Send in a chat with a person picks it: the bar under the rows without its comment.
            let picker = ForwardPicker(title: String(localized: "air_forward_title"), chats: chats, tiles: tiles,
                                       people: ["amina": people[0].key], submanagerObjects: try contacts(),
                                       privateOf: nil, oneChat: true, chosen: { _, _ in })
            _ = picker.tap(chats[1])
            // The window of a picture is of no scene, where no screen appears: who is online is read as it does.
            picker.beginAppearanceTransition(true, animated: false)
            picker.endAppearanceTransition()
            return (picker, CGSize(width: 390, height: 520))
        }
    }

    /// KHANDAQ (22.12.2026): Send to group on the page of New call: the search, and the groups on one card, the one with
    /// the latest activity first, its photo on its tile and its topic under its name. A group we
    /// left, with the latest activity of all, is not listed (G11).
    func testTheGroupsOfAFileOpenedInKhandaq() {
        usesDrawViewHierarchyInRect = true
        everySide { _, _ in
            let realmManager = try profile()
            let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
            let state = OCTGroupPhotoState.photo(jpeg, setAt: 1_765_000_000)
            for (index, name) in ["Book club", "Lessons", "Friday circle"].enumerated() {
                let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
                chat.uniqueIdentifier = "chat-pick-snapshot-\(index)"
                chat.isGroup = true
                chat.groupNumber = Int32(index + 1)
                chat.groupName = name
                chat.groupTopic = index == 0 ? "Every Friday after the evening prayer" : ""
                chat.groupChatIdHex = String(repeating: String(format: "%02X", index + 1), count: 32)
                chat.lastActivityDateInterval = TimeInterval(30 - index)
                if index == 0 {
                    chat.groupPhotoSetAt = Int64(bitPattern: state.setAt)
                    chat.groupPhotoSize = Int32(state.size)
                    chat.groupPhotoHash = state.digest
                    chat.groupPhotoData = jpeg
                }
                realmManager.add(chat)
            }
            // A group we left, with the latest activity of all: its number is -1 (G11).
            let left = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            left.uniqueIdentifier = "chat-pick-snapshot-left"
            left.isGroup = true
            left.groupNumber = -1
            left.groupName = "Football team"
            left.groupChatIdHex = String(repeating: "0A", count: 32)
            left.lastActivityDateInterval = 40
            realmManager.add(left)
            let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
            kept.append(objects)
            let groups = OCTSubmanagerGroupsMock()
            groups.leftChats.insert(left.uniqueIdentifier)
            let picker = GroupSelectController(theme: theme, submanagerObjects: objects, submanagerGroups: groups)
            return (UINavigationController(rootViewController: picker), CGSize(width: 390, height: 360))
        }
    }

    // MARK: - People to choose from

    /// The search over the page and the contacts on one card: two online, one with a photo, and one seen days ago. The
    /// corners of the card are the masked ones of its first and its last row, which only the drawing of the hierarchy keeps.
    func testNewCall() {
        usesDrawViewHierarchyInRect = true
        everySide { _, _ in
            (FriendSelectController(submanagerObjects: try contacts()), CGSize(width: 390, height: 390))
        }
    }

    func testTheMembersOfferedInAGroup() {
        everySide { _, _ in
            let members = people.enumerated().map { index, person in
                AirGroupMember(peerId: UInt32(index + 1), name: person.name, publicKey: person.key, role: .user,
                               isOnline: person.isOnline, lastSeen: 0, isSelf: false)
            }
            let controller = UIViewController()
            controller.view.backgroundColor = KQColor.bg
            let picker = AirMentionPickerView()
            controller.view.addSubview(picker)
            picker.translatesAutoresizingMaskIntoConstraints = false
            NSLayoutConstraint.activate([
                picker.leadingAnchor.constraint(equalTo: controller.view.leadingAnchor),
                picker.trailingAnchor.constraint(equalTo: controller.view.trailingAnchor),
                picker.bottomAnchor.constraint(equalTo: controller.view.bottomAnchor),
            ])
            picker.show(GroupMentionHelper.candidates(from: members, handles: GroupMentionHelper.handles(for: members), query: ""),
                        photos: [people[1].key: GroupPhotoScreensTests.picture()])
            return (controller, CGSize(width: 390, height: 460))
        }
    }

    func testTheContactsToInvite() {
        everySide([("ar", .light)]) { _, _ in
            let page = AirScrollController()
            page.loadViewIfNeeded()
            let list = AirInviteListView()
            list.configure(candidates: candidates)
            page.addSection(nil, views: [list])
            return (page, CGSize(width: 390, height: 320))
        }
    }

    func testNewGroup() {
        everySide([("ar", .light)]) { _, _ in
            (AirNewGroupController(candidates: candidates), CGSize(width: 390, height: 844))
        }
    }

    // MARK: - Helpers

    private var candidates: [AirInviteCandidate] {
        return people.enumerated().map { index, person in
            AirInviteCandidate(friendNumber: Int32(index + 1), publicKey: person.key, name: person.name,
                               isOnline: person.isOnline, isMember: false)
        }
    }

    /// The people as the contacts of a profile, Bilal with a photo.
    private func contacts() throws -> OCTSubmanagerObjects {
        let realmManager = try profile()
        for (index, person) in people.enumerated() {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.friendNumber = Int32(index + 1)
            friend.publicKey = person.key
            friend.nickname = person.name
            friend.name = person.name
            friend.capabilities2 = ""
            friend.connectionStatus = person.isOnline ? .UDP : .none
            friend.isConnected = person.isOnline
            // "3 d ago" whenever the picture is drawn.
            friend.lastSeenOnlineInterval = Date().timeIntervalSince1970 - 3.5 * 86_400
            if index == 1 {
                friend.avatarData = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
            }
            realmManager.add(friend)
        }
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return objects
    }

    /// An empty profile, removed after the test.
    private func profile() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-pick-snapshot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        return realmManager
    }

    /// The screen `make` builds, drawn on each of `sides`: in English light and dark and in Arabic light.
    private func everySide(_ sides: [(String, UIUserInterfaceStyle)] = [("en", .light), ("en", .dark), ("ar", .light)],
                           _ make: (String, UIUserInterfaceStyle) throws -> (UIViewController, CGSize)) {
        for (language, style) in sides {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            do {
                let (controller, size) = try make(language, style)
                show(controller, size: size, style: style)
                if language == "ar" {
                    controller.view.forceRightToLeft()
                    settle(controller.view)
                }
                FBSnapshotVerifyView(controller.view, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
            }
            catch {
                XCTFail("the screen did not show: \(error)")
            }
        }
    }

    private func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }

    private func show(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle) {
        let window: UIWindow
        // The hierarchy is drawn in the style the window is given only in a window of the host's scene.
        if usesDrawViewHierarchyInRect,
           let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(origin: .zero, size: size)
        }
        else {
            window = UIWindow(frame: CGRect(origin: .zero, size: size))
        }
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.loadViewIfNeeded()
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
}
