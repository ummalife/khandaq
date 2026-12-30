// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, COORDINATION 13a): the bar of the tabs, light, dark and right to left: the four tabs with
/// Chats chosen, and the bar while only Chats and Settings have their pages.
final class AirTabsSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheBarOfTheTabs() {
        verifyView(bar(AirTab.allCases, style: .light))
    }

    func testTheBarOfTheTabsInTheDark() {
        FBSnapshotVerifyView(bar(AirTab.allCases, style: .dark), identifier: "dark")
    }

    func testTheBarWhileOnlyChatsAndSettingsHaveTheirPages() {
        FBSnapshotVerifyView(bar([.chats, .settings], style: .light), identifier: "two")
    }

    /// KHANDAQ (task 15; redesign v2, C02; on Android AirTabBar.markOffer): a new version marks the Settings tab with
    /// the dot in the action colour, since Settings left the top bar of Chats; VoiceOver hears its words as the tab's
    /// value, and the mark stays when the tabs change.
    func testANewVersionMarksTheSettingsTab() {
        var tabs: AirTabsController?
        let marked = bar(AirTab.allCases, style: .light) { controller in
            controller.markSettings(true, words: "Version 1.4.43 is out")
            tabs = controller
        }
        FBSnapshotVerifyView(marked, identifier: "marked")
        guard let controller = tabs else {
            return XCTFail("no tabs")
        }
        XCTAssertTrue(controller.showsSettingsMark)
        let item = controller.navigation(for: .settings)?.tabBarItem
        XCTAssertEqual(item?.badgeValue, "", "the mark is a dot, not a count")
        XCTAssertEqual(item?.accessibilityValue, "Version 1.4.43 is out")
        XCTAssertNil(controller.navigation(for: .chats)?.tabBarItem.badgeValue, "Chats is marked")

        var pages: [AirTab: UINavigationController] = [:]
        for tab in [AirTab.chats, .settings] {
            pages[tab] = KhandaqNavigationController(rootViewController: UIViewController())
        }
        controller.setPages(pages)
        XCTAssertTrue(controller.showsSettingsMark, "the mark left with the change of the tabs")
        controller.markSettings(false, words: nil)
        XCTAssertFalse(controller.showsSettingsMark)
        XCTAssertNil(controller.navigation(for: .settings)?.tabBarItem.accessibilityValue)
    }

    /// KHANDAQ (redesign v2, C02, the kit's .word; on Android 81cd6619a): the top bar of Chats: the Khandaq mark and
    /// word at the start, Lock while a lock is on, your photo with the dot of your node and the pen of Create; no
    /// Settings, which is a tab. Light, dark and right to left.
    func testTheTopBarOfTheChatList() {
        verifyView(listHeader(style: .light, lock: true))
        FBSnapshotVerifyView(listHeader(style: .dark, lock: true), identifier: "dark")
    }

    /// The top bar and the filters in an Arabic session: the brand still reads from the left, at its own size. The
    /// words and the digits of Arabic only, not AppLanguage.set, whose UIView.appearance outlives the test.
    func testTheTopBarOfTheChatListInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        let header = listHeader(style: .light, lock: false)
        header.forceRightToLeft()
        header.setNeedsLayout()
        header.layoutIfNeeded()
        FBSnapshotVerifyView(header, identifier: "arabic")
    }

    /// The top bar is the kit's: the word a heading for VoiceOver at its own size, no Settings button, the pen in the
    /// action colour, your photo one target of 44.
    func testTheTopBarHoldsTheBrandYourPhotoAndThePen() {
        let page = listHeader(style: .light, lock: false)
        guard let header = page.subviews.compactMap({ $0 as? AirHeaderView }).first else {
            return XCTFail("no header")
        }
        XCTAssertEqual(header.brandWord.text, "Khandaq")
        XCTAssertTrue(header.brandWord.accessibilityTraits & UIAccessibilityTraitHeader != 0)
        XCTAssertEqual(header.brandWord.font.pointSize, AirHeaderView.brandWordSize, accuracy: 0.01)
        XCTAssertEqual(header.brandWord.semanticContentAttribute, .forceLeftToRight)
        XCTAssertFalse(AirTabsSnapshotTest.views(in: header).contains { $0.accessibilityIdentifier == "air.settings" },
                       "Settings is still in the top bar")
        XCTAssertEqual(header.addButton.accessibilityIdentifier, "air.create")
        XCTAssertEqual(header.selfView.bounds.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        let word = header.brandWord.convert(header.brandWord.bounds, to: header)
        let photo = header.selfView.convert(header.selfView.bounds, to: header)
        XCTAssertLessThan(word.maxX, photo.minX, "the word runs under your photo")
        XCTAssertEqual(word.midY, photo.midY, accuracy: 1)
    }

    private static func views(in view: UIView) -> [UIView] {
        return [view] + view.subviews.flatMap { views(in: $0) }
    }

    /// KHANDAQ (redesign v2, C02): the header of the chat list with its filter tabs, Requests chosen with its count
    /// and the one in transit, light, dark and right to left.
    func testTheFilterTabsOfTheChatList() {
        verifyView(listHeader(style: .light))
        FBSnapshotVerifyView(listHeader(style: .dark), identifier: "dark")
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the top bar of Chats on a person's bars: the bar from the top of the header
    /// to the foot of its top row, the mark and the pen in the bar's accent, the word in its ink, Lock in its second
    /// ink, your tile in its accent with your dot cut into it; the field and the filters stay on the screens. A dark
    /// bar of the light side.
    func testTheTopBarOfTheChatListOnADarkBarOfTheLightSide() {
        KQPalette.current = KQPaletteTests.withBars(light: 0x00675AFF, dark: nil)
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        FBSnapshotVerifyView(listHeader(style: .light, lock: true), identifier: "bars-light")
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the top bar of Chats on a light bar of the dark side.
    func testTheTopBarOfTheChatListOnALightBarOfTheDarkSide() {
        KQPalette.current = KQPaletteTests.withBars(light: nil, dark: 0xFFFFFFFF)
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        FBSnapshotVerifyView(listHeader(style: .dark, lock: true), identifier: "bars-dark")
    }

    private func listHeader(style: UIUserInterfaceStyle, lock: Bool = false) -> UIView {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        window.overrideUserInterfaceStyle = style
        let page = UIView(frame: window.bounds)
        page.backgroundColor = KQColor.surface
        window.addSubview(page)
        window.isHidden = false
        self.window = window
        let header = AirHeaderView()
        page.addSubview(header)
        header.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
        }
        header.selfView.configure(name: "Samir Valiev", photo: nil)
        header.selfView.setNetwork(.relay, animated: false)
        header.setCounts(AirCounts(requests: 3, transit: 2), animated: false)
        header.setFilter(.requests)
        header.setLockShown(lock)
        page.layoutIfNeeded()
        page.frame.size.height = header.frame.maxY
        page.layoutIfNeeded()
        return page
    }

    /// The tabs in a window the width of a phone, so the theme reaches the bar as it does in the app; the bar alone.
    /// `prepare` sees the controller before the bar is laid out.
    private func bar(_ shown: [AirTab], style: UIUserInterfaceStyle, prepare: ((AirTabsController) -> Void)? = nil) -> UIView {
        var pages: [AirTab: UINavigationController] = [:]
        for tab in shown {
            let root = UIViewController()
            root.view.backgroundColor = KQColor.bg
            pages[tab] = KhandaqNavigationController(rootViewController: root)
        }
        let tabs = AirTabsController(theme: theme, pages: pages)
        prepare?(tabs)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = tabs
        window.isHidden = false
        self.window = window
        tabs.view.frame = window.bounds
        tabs.view.setNeedsLayout()
        tabs.view.layoutIfNeeded()
        tabs.bar.layoutIfNeeded()
        return tabs.bar
    }
}
