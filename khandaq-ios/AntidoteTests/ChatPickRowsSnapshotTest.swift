// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C03 forward): the kit's rows of a chat to pick, for a look beside the kit's forward: the forward
 picker with Saved Messages, a group with its photo marked, a person and a group where we only read, and the groups a
 file opened in Khandaq may go to, one with its photo and its topic. Light and dark in English left to right, light in
 Arabic right to left; at the scale of the simulator they run on.
 */
final class ChatPickRowsSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?

    override func setUp() {
        super.setUp()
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
                                       privateOf: nil, oneChat: true, chosen: { _, _ in })
            _ = picker.tap(chats[1])
            return (picker, CGSize(width: 390, height: 520))
        }
    }

    func testTheGroupsOfAFileOpenedInKhandaq() {
        everySide { _, _ in
            let directory = FileManager.default.temporaryDirectory
                .appendingPathComponent("chat-pick-snapshot-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
            directories.append(directory)
            let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                    encryptionKey: nil))
            kept.append(realmManager)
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
            let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
            kept.append(objects)
            let picker = GroupSelectController(theme: theme, submanagerObjects: objects)
            return (UINavigationController(rootViewController: picker), CGSize(width: 390, height: 360))
        }
    }

    // MARK: - Helpers

    /// The screen `make` builds, drawn in English light and dark and in Arabic light.
    private func everySide(_ make: (String, UIUserInterfaceStyle) throws -> (UIViewController, CGSize)) {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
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
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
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
