// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 34 and 35; redesign v2, C06): the head of a group's dossier as its founder
 sees it, for a look beside the kit's group settings: the group's tile at 96, its initials on its tone with Add a photo
 under the head, or its photo with Change photo and Remove the photo; light and dark in English left to right, and light
 in Arabic right to left. At the scale of the simulator they run on.
 */
final class GroupPhotoDossierSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?

    override func setUp() {
        super.setUp()
        // The theme of the system, as before a profile opens (AirGroupScreensSnapshotTest).
        ThemeAppearance.closeProfile()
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
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testTheHeadOfAFounderWithoutAPhoto() {
        verifyHead(photo: false)
    }

    func testTheHeadOfAFounderWithAPhoto() {
        verifyHead(photo: true)
    }

    // MARK: - Helpers

    private func verifyHead(photo: Bool) {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            do {
                let dossier = try makeDossier(photo: photo)
                show(dossier, size: CGSize(width: 390, height: 560), style: style)
                if language == "ar" {
                    dossier.view.forceRightToLeft()
                    settle(dossier.view)
                }
                FBSnapshotVerifyView(dossier.view, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
            }
            catch {
                XCTFail("the dossier did not show: \(error)")
            }
        }
    }

    /// The direction the host of the tests gives the views as they come into a window (TestViewDirection, #1817).
    private func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }

    /// A public group of the test's own, connected, we its founder; with `photo`, the photo of GroupPhotoScreensTests
    /// as objcTox keeps it.
    private func makeDossier(photo: Bool) throws -> AirGroupDossierController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-photo-dossier-snapshot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        // A key of its own, so the tone of its initials is the same on every run (AirTone by the chat).
        chat.uniqueIdentifier = "group-photo-dossier-snapshot"
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        if photo {
            let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
            let state = OCTGroupPhotoState.photo(jpeg, setAt: 1_765_000_000)
            chat.groupPhotoSetAt = Int64(bitPattern: state.setAt)
            chat.groupPhotoSize = Int32(state.size)
            chat.groupPhotoHash = state.digest
            chat.groupPhotoData = jpeg
        }
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .founder
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let friends = OCTSubmanagerFriendsMock()
        kept.append(contentsOf: [groups, objects, chats, files, friends] as [AnyObject])
        return AirGroupDossierController(theme: theme, chat: chat, submanagerGroups: groups, submanagerObjects: objects,
                                         submanagerChats: chats, submanagerFiles: files, submanagerFriends: friends)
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
}
