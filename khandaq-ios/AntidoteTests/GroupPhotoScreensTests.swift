// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ImageIO
import TOCropViewController
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 1 to 4, 6, 11 and 34 to 38; redesign v2, C06): the screens of a group's
 photo, as Android's (AirGroupPhoto, AirGroupDossierActivity, GroupInfoActivity). A group's tile takes its photo and
 Khandaq Community keeps its logo; a chat's picture is decoded once for its hash, and a JPEG that does not decode leaves
 the initials; the dossier offers the rows of the photo to whom objcTox lets change it, off with why while the group is
 not connected, none to a member or in a group left; a square set or a removal shows on the head at once, a refusal is
 said under the rows, and the head opens the photo whole; a picked picture is read upright and not decoded whole; the
 list, the preview of a long press and the header of the chat show the photo, and so does the group's face in its call,
 which follows a change during the call; every place of a group's tile shows the photo.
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
        AirGroupPhoto.forgetViewerFile()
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

    // MARK: - The rows and their words (rules 1 to 4)

    func testTheRowsFollowObjcToxsAnswerAndOurRole() {
        XCTAssertEqual(AirGroupPhoto.rows(check: .done, selfRole: .founder, left: false), .on)
        XCTAssertEqual(AirGroupPhoto.rows(check: .done, selfRole: .moderator, left: false), .on)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notConnected, selfRole: .founder, left: false), .off)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notConnected, selfRole: .moderator, left: false), .off)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notConnected, selfRole: .user, left: false), .none)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notConnected, selfRole: .observer, left: false), .none)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notAllowed, selfRole: .user, left: false), .none)
        // Khandaq Community, or a chat whose id is no group's: not allowed whatever the role.
        XCTAssertEqual(AirGroupPhoto.rows(check: .notAllowed, selfRole: .founder, left: false), .none)
        // Rule 4: a group we left offers nothing.
        XCTAssertEqual(AirGroupPhoto.rows(check: .done, selfRole: .founder, left: true), .none)
        XCTAssertEqual(AirGroupPhoto.rows(check: .notConnected, selfRole: .moderator, left: true), .none)
    }

    func testTheWordsOfAChangeThatDidNotGo() throws {
        XCTAssertNil(AirGroupPhoto.failure(.done, selfRole: .founder))
        XCTAssertEqual(AirGroupPhoto.failure(.tooSmall, selfRole: .founder),
                       String(localized: "air_group_photo_too_small"))
        XCTAssertEqual(AirGroupPhoto.failure(.unusable, selfRole: .moderator), String(localized: "air_group_photo_unusable"))
        XCTAssertEqual(AirGroupPhoto.failure(.notConnected, selfRole: .founder), String(localized: "air_group_photo_offline"))
        XCTAssertEqual(AirGroupPhoto.failure(.notAllowed, selfRole: .user), String(localized: "air_group_you_user"))
        XCTAssertEqual(AirGroupPhoto.failure(.notAllowed, selfRole: .observer), String(localized: "air_group_you_observer"))
        XCTAssertEqual(AirGroupPhoto.failure(.notAllowed, selfRole: .founder), String(localized: "error_failed_photo"))
        XCTAssertEqual(AirGroupPhoto.failure(.failed, selfRole: .founder), String(localized: "error_failed_photo"))

        // The contract's words (rules 6 and 7), as Android writes them.
        let english = try XCTUnwrap(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        XCTAssertEqual(english.localizedString(forKey: "air_group_photo_too_small", value: nil, table: nil),
                       "This picture is too small.")
        XCTAssertEqual(english.localizedString(forKey: "air_group_photo_unusable", value: nil, table: nil),
                       "This picture could not be used.")
        XCTAssertEqual(english.localizedString(forKey: "air_group_photo", value: nil, table: nil), "Group photo")
    }

    // MARK: - The picture picked (rule 6)

    func testAPickedPictureIsReadUprightAndNotDecodedWhole() throws {
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 800, height: 600), 800)
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 2048, height: 2048), 2048)
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 8064, height: 6048), 2048, "48 megapixels decoded whole")
        // A narrow picture keeps 64 on its shorter side: it is not "too small" for being read smaller.
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 20_000, height: 100), 12_800)
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 100_000, height: 64), 100_000)
        XCTAssertEqual(AirGroupPhotoPicker.readSide(width: 0, height: 0), 0)

        // A photo stored on its side with its turn in EXIF (orientation 6) is read upright.
        let turned = try write(GroupPhotoScreensTests.picture(width: 300, height: 200), orientation: 6, name: "turned.jpg")
        let upright = try XCTUnwrap(AirGroupPhotoPicker.upright(turned))
        XCTAssertEqual(upright.imageOrientation, .up)
        XCTAssertEqual(upright.size.width * upright.scale, 200)
        XCTAssertEqual(upright.size.height * upright.scale, 300)

        let large = try write(GroupPhotoScreensTests.picture(width: 4000, height: 1000), orientation: 1, name: "large.jpg")
        let read = try XCTUnwrap(AirGroupPhotoPicker.upright(large))
        XCTAssertEqual(read.size.width * read.scale, 2048)
        XCTAssertEqual(read.size.height * read.scale, 512)

        let words = try directory().appendingPathComponent("words.jpg")
        try Data("not a picture".utf8).write(to: words)
        XCTAssertNil(AirGroupPhotoPicker.upright(words), "a file that is no picture")
    }

    /// Rules 6 and 7, without the system's picker: the crop is held at a square, and a picture as a file of the picker
    /// gives it, read upright, becomes the JPEG objcTox keeps: the middle square of a large picture that is not square,
    /// scaled down to 512; of a small one, its own side, never scaled up; one under 64 on its shorter side is refused.
    func testAPickedPictureBecomesTheSquareObjcToxKeeps() throws {
        let crop = AirGroupPhotoPicker.cropController(for: GroupPhotoScreensTests.picture())
        XCTAssertEqual(crop.aspectRatioPreset, .presetSquare)
        XCTAssertTrue(crop.aspectRatioLockEnabled, "the crop lets another ratio be drawn")
        XCTAssertFalse(crop.resetAspectRatioEnabled)
        XCTAssertTrue(crop.aspectRatioPickerButtonHidden, "the crop offers other ratios")

        let (chat, groups, realm) = try group(role: .founder)
        let screen = try dossier(chat, groups, realm)
        func set(width: CGFloat, height: CGFloat) throws {
            let file = try write(GroupPhotoScreensTests.picture(width: width, height: height), orientation: 1,
                                 name: "picked-\(Int(width))x\(Int(height)).jpg")
            screen.setPhoto(try XCTUnwrap(AirGroupPhotoPicker.upright(file)))
            spin()
            XCTAssertFalse(screen.photoBusy)
        }
        func keptSides() throws -> (UInt, UInt) {
            let jpeg = try XCTUnwrap(chat.groupPhotoData, "no photo kept")
            var width: UInt = 0
            var height: UInt = 0
            XCTAssertTrue(OCTGroupPhoto.jpegSides(of: jpeg, width: &width, height: &height))
            XCTAssertLessThanOrEqual(jpeg.count, Int(kOCTGroupPhotoMaxBytes))
            return (width, height)
        }

        try set(width: 3000, height: 1800)
        var sides = try keptSides()
        XCTAssertEqual(sides.0, 512)
        XCTAssertEqual(sides.1, 512)

        try set(width: 120, height: 80)
        sides = try keptSides()
        XCTAssertEqual(sides.0, 80)
        XCTAssertEqual(sides.1, 80)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile) === AirGroupPhoto.image(of: chat))

        let before = chat.groupPhotoData
        try set(width: 200, height: 50)
        XCTAssertEqual(chat.groupPhotoData, before, "a picture too small replaced the photo")
        let note = try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo.note") as? UILabel)
        XCTAssertEqual(note.text, String(localized: "air_group_photo_too_small"))
    }

    // MARK: - The dossier (rules 1 to 4, 35 and 38)

    func testTheDossierOfAFounderSetsChangesAndRemovesThePhoto() throws {
        let (chat, groups, realm) = try group(role: .founder)
        let screen = try dossier(chat, groups, realm)
        XCTAssertFalse(screen.headTile.opens)
        XCTAssertFalse(screen.headTile.isAccessibilityElement, "the name under the initials says the group")
        XCTAssertEqual(GroupPhotoScreensTests.initials(in: screen.headTile.tile), AirInitials.from("Book club"))
        XCTAssertEqual(try row(screen, "air.group.dossier.photo.choose").titleLabel.text,
                       String(localized: "air_first_photo_add"))
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.remove"), "nothing to remove")
        XCTAssertTrue(hidden(try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo.note"))))

        screen.setPhoto(GroupPhotoScreensTests.picture())
        spin()
        XCTAssertFalse(screen.photoBusy)
        XCTAssertNotNil(chat.groupPhotoData, "the square was not kept")
        let picture = try XCTUnwrap(AirGroupPhoto.image(of: chat))
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile) === picture, "the head shows no photo")
        XCTAssertTrue(screen.headTile.opens)
        XCTAssertTrue(screen.headTile.isAccessibilityElement)
        XCTAssertEqual(screen.headTile.accessibilityLabel, String(localized: "air_group_photo"))
        XCTAssertEqual(try row(screen, "air.group.dossier.photo.choose").titleLabel.text,
                       String(localized: "air_you_change_photo"))
        let remove = try row(screen, "air.group.dossier.photo.remove")
        XCTAssertEqual(remove.titleLabel.text, String(localized: "air_first_photo_remove"))
        XCTAssertEqual(remove.titleLabel.textColor, KQColor.danger)

        // Rule 35: a tap on the photo opens it whole, named by the group.
        screen.headTile.sendActions(for: .touchUpInside)
        XCTAssertTrue(screen.presentedViewController is MediaGalleryViewController, "the photo did not open")
        let file = AirGroupPhoto.viewerFolder.appendingPathComponent("group-photo.jpg")
        XCTAssertEqual(try Data(contentsOf: file), chat.groupPhotoData)
        screen.dismiss(animated: false, completion: nil)
        spin()

        remove.sendActions(for: .touchUpInside)
        spin()
        XCTAssertNil(chat.groupPhotoData)
        XCTAssertNotEqual(chat.groupPhotoSetAt, 0, "a removal is a state of its own")
        XCTAssertFalse(screen.headTile.opens)
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile))
        XCTAssertEqual(try row(screen, "air.group.dossier.photo.choose").titleLabel.text,
                       String(localized: "air_first_photo_add"))
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.remove"))
    }

    /// A photo another founder or moderator set reaches the head through the chat, with the rows to change it.
    func testTheHeadFollowsAPhotoThatCameFromTheGroup() throws {
        let (chat, groups, realm) = try group(role: .moderator)
        let screen = try dossier(chat, groups, realm)
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.remove"))

        hold(try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture()), in: chat, realm: realm)
        spin()
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile) === AirGroupPhoto.image(of: chat))
        XCTAssertNotNil(view(in: screen.view, "air.group.dossier.photo.remove"))

        // A new state taken before its JPEG came: the initials until it does (rule 14).
        hold(nil, in: chat, realm: realm)
        spin()
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile))
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.remove"))
    }

    func testAMemberSeesThePhotoAndNoRows() throws {
        let (chat, groups, realm) = try group(role: .user)
        hold(try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture()), in: chat, realm: realm)
        let screen = try dossier(chat, groups, realm)
        XCTAssertTrue(screen.headTile.opens, "everyone may open the photo")
        XCTAssertTrue(hidden(try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo"))))
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.choose"))

        groups.selfRoles[41] = .observer
        screen.viewWillAppear(false)
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.choose"))
    }

    /// Rule 2: the rows of a founder stand off while the group is not connected, and the line under them says why; they
    /// come on once it connects.
    func testTheRowsOfAFounderAreOffWhileTheGroupIsNotConnected() throws {
        let (chat, groups, realm) = try group(role: .founder)
        groups.connectingGroups.insert(41)
        let screen = try dossier(chat, groups, realm)
        let choose = try row(screen, "air.group.dossier.photo.choose")
        XCTAssertFalse(choose.isEnabled)
        XCTAssertFalse(choose.isUserInteractionEnabled)
        XCTAssertEqual(choose.alpha, AirGroupPhoto.offAlpha, accuracy: 0.001)
        XCTAssertNotEqual(choose.accessibilityTraits & UIAccessibilityTraitNotEnabled, 0)
        let note = try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo.note") as? UILabel)
        XCTAssertFalse(hidden(note))
        XCTAssertEqual(note.text, String(localized: "air_group_photo_offline"))

        groups.connectingGroups.remove(41)
        NotificationCenter.default.post(name: .octGroupConnectionStatusChange, object: nil,
                                        userInfo: [kOCTGroupConnectionStatusChangeChatUniqueIdentifierKey: chat.uniqueIdentifier])
        spin()
        let on = try row(screen, "air.group.dossier.photo.choose")
        XCTAssertTrue(on.isEnabled)
        XCTAssertTrue(on.isUserInteractionEnabled)
        XCTAssertEqual(on.alpha, 1, accuracy: 0.001)
        XCTAssertTrue(hidden(try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo.note"))))
    }

    /// Rule 6: a square under 64 px is refused, in red under the rows, and nothing is kept.
    func testAPictureTooSmallIsSaidUnderTheRows() throws {
        let (chat, groups, realm) = try group(role: .founder)
        let screen = try dossier(chat, groups, realm)
        screen.setPhoto(GroupPhotoScreensTests.picture(width: 40, height: 40))
        spin()
        XCTAssertFalse(screen.photoBusy)
        XCTAssertNil(chat.groupPhotoData)
        let note = try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo.note") as? UILabel)
        XCTAssertFalse(hidden(note))
        XCTAssertEqual(note.text, String(localized: "air_group_photo_too_small"))
        XCTAssertEqual(note.textColor, KQColor.danger)
    }

    /// Rule 1: a founder made a member while the rows stood: objcTox refuses, the rows go, and a toast says what our role
    /// does now, as nothing is left to say it under.
    func testARoleLostOnTheWayIsSaidAndKeepsNothing() throws {
        let (chat, groups, realm) = try group(role: .founder)
        let screen = try dossier(chat, groups, realm)
        XCTAssertNotNil(view(in: screen.view, "air.group.dossier.photo.choose"))
        groups.selfRoles[41] = .user
        screen.setPhoto(GroupPhotoScreensTests.picture())
        spin()
        XCTAssertNil(chat.groupPhotoData)
        XCTAssertTrue(hidden(try XCTUnwrap(view(in: screen.view, "air.group.dossier.photo"))))
        let host = try XCTUnwrap(screen.navigationController?.view)
        XCTAssertTrue(views(in: host).contains { ($0 as? UILabel)?.text == String(localized: "air_group_you_user") },
                      "nothing said why")
    }

    /// Rule 4: a group we left keeps the photo it had, with no rows of it.
    func testAGroupLeftKeepsItsPhotoWithoutRows() throws {
        let (chat, groups, realm) = try group(role: .founder)
        hold(try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture()), in: chat, realm: realm)
        let screen = try dossier(chat, groups, realm)
        XCTAssertNotNil(view(in: screen.view, "air.group.dossier.photo.choose"))

        try groups.leaveGroupKeepingHistory(in: chat)
        screen.viewWillAppear(false)
        XCTAssertNotNil(view(in: screen.view, "air.group.dossier.delete"), "the dossier of a group left")
        XCTAssertTrue(screen.headTile.opens)
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.choose"))
    }

    /// Rule 3: Khandaq Community keeps its logo at the head, and offers no rows.
    func testKhandaqCommunityKeepsItsLogoAndOffersNoRows() throws {
        let (chat, groups, realm) = try group(role: .founder, chatIdHex: KhandaqCommunity.chatIdHex)
        let screen = try dossier(chat, groups, realm)
        XCTAssertFalse(screen.headTile.opens)
        XCTAssertNotNil(GroupPhotoScreensTests.shownPhoto(in: screen.headTile.tile), "no logo")
        XCTAssertNil(view(in: screen.view, "air.group.dossier.photo.choose"))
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

    // MARK: - The group's face in its call (rule 34)

    /// As Android's (bind_ngc_faces, AirGroupPanel.show): the group's face on the sender's tile shows the photo as the
    /// video starts, and follows a photo changed or removed while the call goes on (main, 22.12.2026).
    func testTheGroupsFaceInItsCallShowsThePhotoAndFollowsItsChanges() throws {
        let (chat, groups, realm) = try group(role: .user)
        let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
        hold(jpeg, in: chat, realm: realm)
        let picture = try XCTUnwrap(AirGroupPhoto.image(of: chat))
        let screen = try chatScreen(chat, groups, realm)
        let face = try XCTUnwrap(view(in: screen.ngcVideoOverlay, "air.group.video.face.group") as? AirTileView)

        // As the video starts.
        screen.bindNgcVideoFaces()
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: face) === picture, "the face shows no photo")

        // Changed during the call: the new photo, as on the header.
        let other = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture(width: 400, height: 600))
        hold(other, in: chat, realm: realm, setAt: 1_765_000_060)
        spin()
        let changed = try XCTUnwrap(AirGroupPhoto.image(of: chat))
        XCTAssertFalse(changed === picture)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: face) === changed, "the face kept the photo before")

        // Removed during the call: the initials.
        hold(nil, in: chat, realm: realm, setAt: 1_765_000_120)
        spin()
        XCTAssertNil(GroupPhotoScreensTests.shownPhoto(in: face), "the face kept a photo removed")
        XCTAssertEqual(GroupPhotoScreensTests.initials(in: face), AirInitials.from("Book club"))
        screen.beginAppearanceTransition(false, animated: false)
        screen.endAppearanceTransition()
    }

    // MARK: - Every place of a group's tile (rule 34)

    /// As Android's GroupTilesShowTheirPhotoTest: every file of the app that draws a tile as a group's, by naming the
    /// group's style (`.group(initials:`) or what gives it for a group's chat or row (`tileStyle(for`), is one of the
    /// places below, each with what in it shows the photo. A new place fails here until it shows the photo too and is
    /// added: the group's face in its call drew none.
    func testEveryPlaceThatDrawsTheTileOfAGroupShowsItsPhoto() throws {
        // One statement a place: the type checker of Swift takes a long literal of joined strings slowly.
        var places: [String: [String]] = [:]
        // The head of the dossier, empty until the dossier shows the group on it.
        places["AirGroupPhoto.swift"] = ["show(style: .group(initials: \"\", tone: 0), photo: nil)",
                                         "func show(style: AirTileView.Style, photo: UIImage?) { "
                                             + "tile.configure(style: style, photo: photo)"]
        places["AirGroupDossier.swift"] = ["let picture = AirGroupPhoto.image(of: chat) "
                                               + "let style = ChatListContent.tileStyle(for: chat, title: groupName) "
                                               + "headTile.show(style: style, photo: picture)"]
        // The rows of the list and of its search: a chat found, a message found.
        places["AirListDataSource.swift"] = ["avatarData: KhandaqCommunity.isCommunity(chat) ? nil : chat.groupPhotoData,",
                                             "(cell as? AirRowCell)?.configure(with: entry, "
                                                 + "photo: photo(for: entry.id, data: entry.avatarData))",
                                             "let tile = tileStyle(forChatId: hit.chatId, title: hit.title) "
                                                 + "cell.configure(with: hit, query: query, tile: tile.style, photo: tile.photo)",
                                             "return (style, AirGroupPhoto.image(of: chat))"]
        places["AirRowCell.swift"] = ["tile.configure(style: AirRowCell.tileStyle(for: entry), photo: photo)",
                                      "func configure(with hit: AirMessageHit, query: String, tile style: AirTileView.Style, "
                                          + "photo: UIImage?) { tile.configure(style: style, photo: photo)"]
        // The header of the chat, which follows a change, and so does the group's face in its call.
        places["ChatGroupController+Air.swift"] = ["groupTitleView.configure(name: placeTitle ?? name, "
                                                       + "style: KhandaqCommunity.isCommunity(chat) ? .community "
                                                       + ": .group(initials: AirInitials.from(name), "
                                                       + "tone: AirTone.index(for: chat.uniqueIdentifier)), "
                                                       + "photo: AirGroupPhoto.image(of: chat))",
                                                   "groupPhotoWatch.watch(chat) { [weak self] in guard let self = self, "
                                                       + "self.mayHear() else { return } "
                                                       + "self.refreshGroupAir(animated: false) self.bindNgcVideoFaces() }"]
        // The group's face in its call, as the video starts.
        places["ChatGroupController.swift"] = ["ngcVideoOverlay.setFaces(group: group, photo: AirGroupPhoto.image(of: chat),",
                                               "self.bindNgcVideoFaces() self.ngcVideoOverlay.setVisible(true)"]
        // The preview of a long press.
        places["ChatListContent.swift"] = ["photo = AirGroupPhoto.image(of: chat)",
                                           "tile: tileStyle(for: chat, title: title), photo: photo,"]
        // The picker of a forward, and of a share from another app.
        places["ForwardPicker.swift"] = ["tile: (style, AirGroupPhoto.image(of: chat))"]
        // The choice of a group.
        places["GroupSelectController.swift"] = ["row.show(group: group.title, topic: group.topic, tile: group.tile, "
                                                     + "photo: AirGroupPhoto.image(of: group.chat))"]
        // The in-app band of a message of the group.
        places["NotificationCoordinator.swift"] = ["icon = AirGroupPhoto.image(of: chat)"]
        let code = try GroupPhotoScreensTests.appCode()
        let drawers = code.filter { $0.value.contains(".group(initials:") || $0.value.contains("tileStyle(for") }.keys
        XCTAssertEqual(drawers.sorted(), places.keys.sorted(), "the places that draw a group's tile")
        for (place, shows) in places {
            for words in shows {
                XCTAssertTrue(code[place]?.contains(GroupPhotoScreensTests.bare(words)) == true, "\(place): \(words)")
            }
        }
        // What draws the tile it is given with the photo it is given: the faces of the call, the preview of a long
        // press and the in-app band; and the old iPad list, which draws no AirTileView.
        let given = ["GroupNgcVideoOverlayView.swift": "theirFace.configure(style: group, photo: photo)",
                     "ChatPreviewController.swift": "tileView.configure(style: tile, photo: photo)",
                     "NotificationWindow.swift": "tileView.configure(style: tile, photo: photo)",
                     "ChatListTableManager.swift": "model.avatar = AirGroupPhoto.image(of: chat) ??"]
        for (place, words) in given {
            XCTAssertTrue(code[place]?.contains(GroupPhotoScreensTests.bare(words)) == true, "\(place): \(words)")
        }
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

    private func dossier(_ chat: OCTChat, _ groups: OCTSubmanagerGroupsMock, _ realm: RLMRealm) throws -> AirGroupDossierController {
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let friends = OCTSubmanagerFriendsMock()
        kept.append(contentsOf: [objects, chats, files, friends] as [AnyObject])
        let screen = AirGroupDossierController(theme: try theme(), chat: chat, submanagerGroups: groups,
                                               submanagerObjects: objects, submanagerChats: chats, submanagerFiles: files,
                                               submanagerFriends: friends)
        host(UINavigationController(rootViewController: screen))
        screen.viewWillAppear(false)
        screen.view.layoutIfNeeded()
        return screen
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

    /// A JPEG of `image` with an EXIF orientation, as a camera writes a photo taken on its side.
    private func write(_ image: UIImage, orientation: Int, name: String) throws -> URL {
        let url = try directory().appendingPathComponent(name)
        let destination = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, "public.jpeg" as CFString, 1, nil))
        let picture = try XCTUnwrap(image.cgImage)
        CGImageDestinationAddImage(destination, picture, [kCGImagePropertyOrientation: orientation] as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return url
    }

    /// The chat of the group on the screen, as the list opens it.
    private func chatScreen(_ chat: OCTChat, _ groups: OCTSubmanagerGroupsMock,
                            _ realm: RLMRealm) throws -> ChatGroupController {
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuietChat()
        kept.append(contentsOf: [objects, chats, friends, user, delegate] as [AnyObject])
        let screen = ChatGroupController(theme: try theme(), chat: chat, submanagerGroups: groups,
                                         submanagerObjects: objects, submanagerFriends: friends, submanagerChats: chats,
                                         submanagerUser: user, delegate: delegate)
        host(UINavigationController(rootViewController: screen))
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
        return screen
    }

    /// The code of the app's Swift files, by file name, without comments and white space.
    static func appCode() throws -> [String: String] {
        let app = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Antidote")
        let files = try XCTUnwrap(FileManager.default.enumerator(at: app, includingPropertiesForKeys: nil))
        var code: [String: String] = [:]
        for case let file as URL in files where file.pathExtension == "swift" {
            XCTAssertNil(code[file.lastPathComponent], "two files named \(file.lastPathComponent)")
            code[file.lastPathComponent] = bare(try String(contentsOf: file, encoding: .utf8))
        }
        XCTAssertGreaterThan(code.count, 100, app.path)
        return code
    }

    /// Swift without its comments (whole lines of them and blocks) and without white space.
    static func bare(_ source: String) -> String {
        let blocks = source.replacingOccurrences(of: "/\\*[\\s\\S]*?\\*/", with: "", options: .regularExpression)
        let lines = blocks.components(separatedBy: "\n")
            .filter { !$0.trimmingCharacters(in: .whitespaces).hasPrefix("//") }
        return lines.joined().components(separatedBy: .whitespacesAndNewlines).joined()
    }

    /// Realm tells the watches on the next turns of the main loop.
    private func spin() {
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
    }

    private func row(_ screen: UIViewController, _ identifier: String) throws -> AirSettingRow {
        return try XCTUnwrap(view(in: screen.view, identifier) as? AirSettingRow, "no \(identifier)")
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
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

private final class QuietChat: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
