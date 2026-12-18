// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C04, the kit's attachments): the sheet of the paperclip over the ground of a conversation, for a
 look beside the kit's mockup: in a chat with a person (Gallery, Camera, File, Location) and in a group, its limit under
 the title. Light and dark in English left to right, light in Arabic right to left; at the scale of the simulator they
 run on. The recent photos of the mockup are not drawn (a product question: they need the library's permission).
 */
final class AttachSheetSnapshotTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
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
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    func testTheSheetOfAChatWithAPerson() {
        verifySheet(group: false)
    }

    func testTheSheetOfAGroup() {
        verifySheet(group: true)
    }

    // MARK: - Helpers

    /// `group`: with the group's limit under the title, in the words of the language drawn.
    private func verifySheet(group: Bool) {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            direction(language == "ar" ? .forceRightToLeft : .forceLeftToRight)
            // Camera as on a phone that has one; the simulator has none.
            let items = AttachmentMenuController.items(for: ChatAttachMenu.items(camera: true, location: true)) { _ in }
            let menu = AttachmentMenuController(theme: theme, items: items, note: group ? AirFileLimits.groupHint : nil,
                                                sourceView: UIView())
            // The ground of a conversation under the scrim, as the sheet stands over a chat.
            let ground = UIViewController()
            ground.view.backgroundColor = KQColor.chatGround
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 400))
            window.overrideUserInterfaceStyle = style
            window.rootViewController = ground
            window.isHidden = false
            windows.append(window)
            menu.loadViewIfNeeded()
            menu.view.frame = ground.view.bounds
            ground.view.addSubview(menu.view)
            menu.viewWillAppear(false)
            if language == "ar" {
                ground.view.forceRightToLeft()
            }
            ground.view.setNeedsLayout()
            ground.view.layoutIfNeeded()
            ground.view.layoutIfNeeded()
            FBSnapshotVerifyView(ground.view, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
            menu.view.removeFromSuperview()
        }
    }

    private func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }
}
