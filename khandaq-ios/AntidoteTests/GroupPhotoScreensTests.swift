// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 3, 11, 34 and 39): the tiles of a group's photo, as Android's
 (AirGroupPhoto). A group's tile takes its photo, cut to the tile's own path, and Khandaq Community keeps its logo;
 a chat's picture is decoded once for its hash, and a JPEG that does not decode leaves the initials; the list, the
 preview of a long press and the header of the chat show the photo, and the header follows a removal.
 */
final class GroupPhotoScreensTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        for window in windows {
            window.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    // MARK: - The tile and the picture (rules 11 and 34)

    func testTheTileOfAGroupShowsItsPhotoAndKhandaqCommunityItsLogo() throws {
        let photo = GroupPhotoScreensTests.picture()
        let tile = AirTileView(side: KQSize.avatarLarge, initialsFont: KQFont.font(.display),
                               cornerRadius: KQSize.avatarLarge * KQRatio.avatarCorner)
        tile.frame = CGRect(x: 0, y: 0, width: KQSize.avatarLarge, height: KQSize.avatarLarge)
        tile.configure(style: .group(initials: "BC", tone: 2), photo: photo)
        tile.layoutIfNeeded()
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: tile) === photo, "the group's photo")
        XCTAssertEqual(GroupPhotoScreensTests.initials(in: tile), "", "initials over the photo")
        // The photo is cut to the path the tile's ground is drawn on, whatever shape that path takes at this size.
        let photoView = try XCTUnwrap(tile.subviews.compactMap { $0 as? UIImageView }
            .first { $0.contentMode == .scaleAspectFill })
        let mask = try XCTUnwrap(photoView.layer.mask as? CAShapeLayer, "the photo is not cut to the tile's path")
        // The line of the tile, the one shape layer over the others.
        let line = try XCTUnwrap(tile.layer.sublayers?.compactMap { $0 as? CAShapeLayer }.first { $0.zPosition == 1 })
        let maskPath = try XCTUnwrap(mask.path)
        let linePath = try XCTUnwrap(line.path)
        XCTAssertTrue(CFEqual(maskPath, linePath), "the photo and the tile's line are two shapes")
        tile.configure(style: .person(initials: "SV", tone: 1), photo: photo)
        XCTAssertNil(photoView.layer.mask, "a person's photo keeps the corners it had")

        tile.configure(style: .group(initials: "BC", tone: 2), photo: nil)
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: tile))
        XCTAssertEqual(GroupPhotoScreensTests.initials(in: tile), "BC")

        tile.configure(style: .community, photo: photo)
        XCTAssertFalse(GroupPhotoScreensTests.shownPhoto(in: tile) === photo, "Khandaq Community shows a photo")
        XCTAssertNotNil(GroupPhotoScreensTests.shownPhoto(in: tile), "Khandaq Community lost its logo")

        // Rule 39: a group not joined yet shows no photo.
        tile.configure(style: .pendingGroup, photo: photo)
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: tile))
    }

    func testTheChatGivesItsPictureOnceForItsHashAndNoneWithoutADecodableJpeg() throws {
        let (chat, _, realm) = try group(role: .user)
        XCTAssertNil(AirGroupPhoto.image(of: chat), "a group with no state")

        let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
        hold(jpeg, in: chat, realm: realm)
        let picture = try XCTUnwrap(AirGroupPhoto.image(of: chat))
        XCTAssertTrue(AirGroupPhoto.image(of: chat) === picture, "decoded again for the same photo")
        // The middle square of 600 by 400, never scaled up (rule 7).
        XCTAssertEqual(picture.size.width * picture.scale, 400)
        XCTAssertEqual(picture.size.height * picture.scale, 400)

        hold(nil, in: chat, realm: realm)
        XCTAssertNil(AirGroupPhoto.image(of: chat), "a removal shows the initials")

        // Rule 11: a JPEG that does not decode leaves the initials.
        hold(Data([0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46]), in: chat, realm: realm)
        XCTAssertNil(AirGroupPhoto.image(of: chat))

        // Rule 3: Khandaq Community keeps its logo, whatever its chat holds.
        let (community, _, communityRealm) = try group(role: .founder, chatIdHex: KhandaqCommunity.chatIdHex)
        hold(jpeg, in: community, realm: communityRealm)
        XCTAssertNil(AirGroupPhoto.image(of: community))
        XCTAssertNil(AirGroupPhoto.image(of: nil))
    }

    // MARK: - The list, the preview and the header (rule 34)

    func testTheListThePreviewAndTheHeaderShowThePhoto() throws {
        let (chat, groups, realm) = try group(role: .user)
        let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
        hold(jpeg, in: chat, realm: realm)
        let picture = try XCTUnwrap(AirGroupPhoto.image(of: chat))

        // The row of the list.
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        kept.append(contentsOf: [objects, chats, friends] as [AnyObject])
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(),
                                     submanagerChats: chats, submanagerGroups: groups, submanagerObjects: objects,
                                     submanagerFriends: friends)
        kept.append(list)
        var found: AirEntry?
        for (section, content) in list.snapshot.sections.enumerated() {
            for index in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: index, section: section)), entry.id == chat.uniqueIdentifier {
                    found = entry
                }
            }
        }
        XCTAssertEqual(try XCTUnwrap(found, "the list has no row of the group").avatarData, jpeg)

        // The preview of a long press.
        let preview = ChatListContent.previewController(for: chat, theme: try theme(), submanagerChats: chats,
                                                        submanagerGroups: groups, submanagerObjects: objects)
        preview.loadViewIfNeeded()
        let previewTile = try XCTUnwrap(views(in: preview.view).compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: previewTile) === picture, "the preview shows no photo")

        // The header of the chat, and a removal it follows.
        let user = OCTSubmanagerUserMock()
        let delegate = QuietChat()
        kept.append(contentsOf: [user, delegate] as [AnyObject])
        let screen = ChatGroupController(theme: try theme(), chat: chat, submanagerGroups: groups, submanagerObjects: objects,
                                         submanagerFriends: friends, submanagerChats: chats, submanagerUser: user,
                                         delegate: delegate)
        host(UINavigationController(rootViewController: screen))
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        let headerTile = try XCTUnwrap(views(in: screen.groupTitleView).compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: headerTile) === picture, "the header shows no photo")
        hold(nil, in: chat, realm: realm)
        spin()
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: headerTile), "the header kept a photo removed")
        screen.beginAppearanceTransition(false, animated: false)
        screen.endAppearanceTransition()
    }

    // MARK: - Helpers

    /// A picture of the test's own: a sky, a sun in its middle and a ground, wider than high unless said.
    static func picture(width: CGFloat = 600, height: CGFloat = 400) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor(red: 0.16, green: 0.42, blue: 0.58, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
            UIColor(red: 0.96, green: 0.74, blue: 0.36, alpha: 1).setFill()
            let sun = min(width, height) / 3
            context.cgContext.fillEllipse(in: CGRect(x: (width - sun) / 2, y: height / 4, width: sun, height: sun))
            UIColor(red: 0.20, green: 0.48, blue: 0.36, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: height * 0.7, width: width, height: height * 0.3))
        }
    }

    /// The JPEG objcTox makes of a picture (rule 7).
    static func jpeg(_ image: UIImage) throws -> Data {
        var result = OCTGroupPhotoResult.unusable
        let jpeg = OCTGroupPhoto.jpeg(for: image, clean: nil, result: &result)
        XCTAssertEqual(result, .done)
        return try XCTUnwrap(jpeg)
    }

    /// The photo a tile shows, nil for its initials or its glyph.
    static func shownPhoto(in tile: AirTileView) -> UIImage? {
        return tile.subviews.compactMap { $0 as? UIImageView }
            .first { $0.contentMode == .scaleAspectFill && !$0.isHidden }?.image
    }

    /// The letters a tile shows, "" for none.
    static func initials(in tile: AirTileView) -> String {
        return tile.subviews.compactMap { $0 as? UILabel }.first?.text ?? ""
    }

    /// A group of the test's own, connected, in a Realm of the test's own, with our role in it.
    private func group(role: OCTToxGroupRole,
                       chatIdHex: String = String(repeating: "C4", count: 32)) throws -> (OCTChat, OCTSubmanagerGroupsMock, RLMRealm) {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: try directory().appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = chatIdHex
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        realmManager.add(chat)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        groups.selfRoles[41] = role
        kept.append(groups)
        return (chat, groups, realmManager.realm)
    }

    /// The state of `jpeg` (a removal for nil) and its JPEG on the chat, in one write, as objcTox keeps them (rule 29).
    private func hold(_ jpeg: Data?, in chat: OCTChat, realm: RLMRealm, setAt: UInt64 = 1_765_000_000) {
        let state = jpeg.map { OCTGroupPhotoState.photo($0, setAt: setAt) } ?? OCTGroupPhotoState.removed(at: setAt)
        realm.beginWriteTransaction()
        chat.groupPhotoSetAt = Int64(bitPattern: state.setAt)
        chat.groupPhotoSize = Int32(state.size)
        chat.groupPhotoHash = state.digest
        chat.groupPhotoData = jpeg
        XCTAssertNoThrow(try realm.commitWriteTransaction())
    }

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    private func directory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("group-photo-screens-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        return directory
    }

    /// Realm tells the watches on the next turns of the main loop.
    private func spin() {
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }
}

private final class QuietChat: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
