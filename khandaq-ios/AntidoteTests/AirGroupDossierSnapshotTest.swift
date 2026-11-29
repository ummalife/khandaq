// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The dossier of a group scrolled to its end, with the question of Clear history open (inbox #51, 29.11.2026). iOS 27
 shows the iOS 26 design whatever the app asks, and there the question, an action sheet, is a popover by its source:
 anchored to the whole screen, it stood squeezed in the navigation bar over the title "Group", its red verb cut in
 half. It stands by its row now.

 The pictures are of the phone's whole window, under the app's opaque navigation bar, as the tester had the screen. They
 are recorded on a phone of 402 by 874 points (iPhone 17 Pro): the iOS 26 design up to iOS 26, and with "-ios27" the
 design iOS 27 imposes. On a phone of another size the test is skipped.
 */
final class AirGroupDossierSnapshotTest: SnapshotBaseTest {
    private static let groupKey = "7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71"

    private var window: UIWindow?
    /// The window of the app that was key before the test's: key again after it.
    private var previousKeyWindow: UIWindow?
    private var directory: URL?

    override func setUpWithError() throws {
        try super.setUpWithError()
        try XCTSkipUnless(UIScreen.main.bounds.size == CGSize(width: 402, height: 874),
                          "the pictures are of a phone of 402 by 874 points (iPhone 17 Pro)")
    }

    override func setUp() {
        super.setUp()
        // The bar's glass and the popover are drawn by the system: only the drawing of the hierarchy has them.
        usesDrawViewHierarchyInRect = true
    }

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        previousKeyWindow?.makeKey()
        previousKeyWindow = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // Not throwing: the name of a throwing test ends in "AndReturnError:", and its pictures would be named so.
    func testTheQuestionOfClearHistoryStandsByItsRow() {
        verifyQuestionOfClearHistory(style: .light, themeFile: "default-theme", identifier: "normal")
    }

    func testTheQuestionOfClearHistoryStandsByItsRowInTheDark() {
        verifyQuestionOfClearHistory(style: .dark, themeFile: "dark-theme", identifier: "dark")
    }

    // MARK: - Helpers

    private func verifyQuestionOfClearHistory(style: UIUserInterfaceStyle, themeFile: String, identifier: String) {
        do {
            try showQuestionOfClearHistory(style: style, themeFile: themeFile)
        }
        catch {
            XCTFail("the dossier did not show: \(error)")
            return
        }
        guard let window = window else {
            return
        }
        let design: String
        if #available(iOS 27, *) {
            design = "-ios27"
        }
        else {
            design = ""
        }
        FBSnapshotVerifyView(window, identifier: identifier + design)
    }

    /// The dossier pushed in the app's navigation, scrolled to its end, and the question of Clear history open.
    private func showQuestionOfClearHistory(style: UIUserInterfaceStyle, themeFile: String) throws {
        let dossier = try makeDossier()
        let navigation = UINavigationController(rootViewController: UIViewController())
        ThemeChrome.apply(to: navigation, theme: try loadTheme(themeFile))
        navigation.pushViewController(dossier, animated: false)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = style
        window.rootViewController = navigation
        // Key, as the app's window is: while another window of the test host is key, the classic action sheet stands
        // clear of what that window shows and is drawn in the middle of the screen.
        previousKeyWindow = scene.windows.first { $0.isKeyWindow }
        window.makeKeyAndVisible()
        self.window = window
        spin(0.5)

        let scroll = dossier.scroll
        let end = scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom
        scroll.setContentOffset(CGPoint(x: 0, y: max(-scroll.adjustedContentInset.top, end)), animated: false)
        spin(0.3)

        let clear = try XCTUnwrap(descendant(of: dossier.view, identifier: "air.group.dossier.clear") as? UIControl)
        clear.sendActions(for: .touchUpInside)
        let deadline = Date().addingTimeInterval(5)
        while (navigation.presentedViewController == nil || navigation.presentedViewController?.isBeingPresented == true)
                  && Date() < deadline {
            spin(0.05)
        }
        XCTAssertTrue(navigation.presentedViewController is UIAlertController, "Clear history asked nothing")
        // The popover's glass settles after its presentation.
        spin(0.6)
    }

    /// A public group in a profile of the test's own, joined as a member, and its dossier. The profile and its rows are
    /// made from the app's copies of the objcTox and Realm classes, which the screens use (OwnCaptionOrderTests).
    private func makeDossier() throws -> AirGroupDossierController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("air-group-dossier-snapshot-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = AirGroupDossierSnapshotTest.groupKey
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm

        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .user
        return AirGroupDossierController(theme: theme,
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                         submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                         submanagerFiles: OCTSubmanagerFilesMock(),
                                         submanagerFriends: OCTSubmanagerFriendsMock())
    }

    private func loadTheme(_ file: String) throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: file, ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func descendant(of view: UIView, identifier: String) -> UIView? {
        for subview in view.subviews {
            if subview.accessibilityIdentifier == identifier {
                return subview
            }
            if let found = descendant(of: subview, identifier: identifier) {
                return found
            }
        }
        return nil
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.current.run(until: Date().addingTimeInterval(seconds))
    }
}
