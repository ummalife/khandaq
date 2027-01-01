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
    /// KHANDAQ (01.01.2027, main): the share of the pixels of a picture of the recents while there are none that may
    /// differ from its reference (FBSnapshotTestCase's tolerance). On the simulator of iOS 26.5 the light one differs
    /// from its reference in 2 of its 912,600 pixels, each by one step of a channel at the rounded corner of All emoji,
    /// the same pixels in two runs (01.01.2027). At 0.00001 up to 9 pixels of a picture may differ: a picture that
    /// differs in 10 or more stays red. The smallest mark of the light one, the full stop of its words, moved by 1 pt
    /// changes 49 to 53 of its pixels, a tab 1,022 to 1,031 and All emoji 4,204 to 4,490 (counted from its
    /// reference). The other pictures of the panel stay exact.
    private static let emptyRecentsTolerance: CGFloat = 0.00001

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
        let tolerance = (page == .recent && recents.isEmpty) ? EmojiPanelSnapshotTest.emptyRecentsTolerance : 0
        FBSnapshotVerifyView(panel, identifier: identifier, tolerance: tolerance, file: testFile, line: line)
        window.isHidden = true
        self.window = nil
    }
}
