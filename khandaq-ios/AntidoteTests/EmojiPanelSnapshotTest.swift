// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the emoji panel of the composer as it is drawn, 390 points wide
/// and as tall as it opens. The emoji of a page stand over the row of its tabs (the recents, the eight categories of the
/// Android picker, the backspace), the tab of the page shown in accent on the selected ground. The pictures show the
/// first category while there are no recents, the recents, and their page while there are none (the kit's empty
/// state), in the light, in the dark and in Arabic.
final class EmojiPanelSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?
    private var hidingBefore = false
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    /// Twelve recents, the newest first, which the rules offer with the setting on and off.
    private static let recents = ["👍", "🤲", "❤️", "🌹", "🔥", "☕", "🌙", "⭐", "🍎", "🎒", "🧭", "⛰️"]

    override func setUp() {
        super.setUp()
        // The drawing of the hierarchy takes the style the window is given.
        usesDrawViewHierarchyInRect = true
        hidingBefore = UserDefaultsManager().hideLivingEmoji
        UserDefaultsManager().hideLivingEmoji = false
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        UserDefaultsManager().hideLivingEmoji = hidingBefore
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // The tests do not throw: the name of a picture is the test's selector, and a throwing test's has a colon in it.

    /// No recents yet: the panel opens on the first category.
    func testTheFirstCategory() {
        verifyOrFail(style: .light, recents: [], identifier: "light")
        verifyOrFail(style: .dark, recents: [], identifier: "dark")
    }

    /// The recents, the newest first: the panel opens on them.
    func testTheRecents() {
        verifyOrFail(style: .light, recents: EmojiPanelSnapshotTest.recents, identifier: "light")
        verifyOrFail(style: .dark, recents: EmojiPanelSnapshotTest.recents, identifier: "dark")
    }

    /// The page of the recents while there are none: the kit's empty state, which leads to all the emoji.
    func testTheRecentsWhileThereAreNone() {
        verifyOrFail(style: .light, recents: [], identifier: "light", page: .recent)
        verifyOrFail(style: .dark, recents: [], identifier: "dark", page: .recent)
    }

    /// In Arabic: the tabs, the pages and the emoji of a page from the right, and the words of the empty recents.
    func testInArabic() {
        AppLanguage.set("ar")
        verifyOrFail(style: .light, recents: [], identifier: "arabic")
        verifyOrFail(style: .light, recents: EmojiPanelSnapshotTest.recents, identifier: "arabic-recents")
        verifyOrFail(style: .light, recents: [], identifier: "arabic-empty", page: .recent)
    }

    private func verifyOrFail(style: UIUserInterfaceStyle, recents: [String], identifier: String,
                              page: EmojiCategory? = nil, testFile: StaticString = #filePath, line: UInt = #line) {
        do {
            try verify(style: style, recents: recents, identifier: identifier, page: page, testFile: testFile, line: line)
        }
        catch {
            XCTFail("\(error)", file: testFile, line: line)
        }
    }

    private func verify(style: UIUserInterfaceStyle, recents: [String], identifier: String, page: EmojiCategory?,
                        testFile: StaticString, line: UInt) throws {
        var kept = recents
        let panel = EmojiKeyboardView(theme: theme)
        panel.recents = EmojiRecents(read: { kept }, write: { kept = $0 })
        // A window of the host's scene, so that the drawing of the hierarchy takes the style the window is given; not key.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: EmojiKeyboardView.composerHeight)
        window.overrideUserInterfaceStyle = style
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        // The direction of the language, as the app gives its windows (AppLanguage.applyDirection).
        AppLanguage.applyDirection(to: window)
        self.window = window
        host.view.layoutIfNeeded()
        panel.frame = host.view.bounds
        host.view.addSubview(panel)
        panel.layoutIfNeeded()
        if let page = page {
            panel.show(page)
            panel.layoutIfNeeded()
        }
        panel.grid(of: panel.current).layoutIfNeeded()
        FBSnapshotVerifyView(panel, identifier: identifier, file: testFile, line: line)
        window.isHidden = true
        self.window = nil
    }
}
