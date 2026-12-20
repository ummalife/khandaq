// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, COORDINATION 13a): the shell of the tabs: the kit's order, glyphs and names, a tab without
/// its page left out, the kit's look and no count, the bar under the root of a stack only, and what a tap on a tab
/// tells.
/// A leading view that draws the way back itself, as the title of a conversation (DrawsStackBack).
private final class BackDrawingView: UIView, DrawsStackBack {
    private(set) weak var stack: KhandaqNavigationController?

    func setStackBack(_ navigation: KhandaqNavigationController?) {
        stack = navigation
    }
}

final class AirTabsTests: XCTestCase {
    private var theme: Theme!

    override func setUp() {
        super.setUp()
        let path = Bundle.main.path(forResource: "default-theme", ofType: "yaml")!
        theme = try! Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    private func pages(_ tabs: [AirTab]) -> [AirTab: UINavigationController] {
        var pages: [AirTab: UINavigationController] = [:]
        for tab in tabs {
            let root = UIViewController()
            root.title = tab.rawValue
            pages[tab] = KhandaqNavigationController(rootViewController: root)
        }
        return pages
    }

    func testTheTabsStandInTheKitsOrderWithTheirGlyphsAndNames() {
        let tabs = AirTabsController(theme: theme, pages: pages([.settings, .calls, .chats, .contacts]))
        XCTAssertEqual(tabs.shownTabs, [.chats, .contacts, .calls, .settings])
        XCTAssertEqual(AirTab.allCases.map { $0.glyph }, ["messages-square", "contact-round", "phone", "settings"])
        for (index, tab) in tabs.shownTabs.enumerated() {
            let item = tabs.viewControllers?[index].tabBarItem
            XCTAssertEqual(item?.title, tab.title)
            XCTAssertEqual(item?.accessibilityIdentifier, "air.tab." + tab.rawValue)
            XCTAssertNotNil(item?.image, "\(tab): the kit's glyph")
            XCTAssertNil(item?.badgeValue, "\(tab): the kit draws no count on a tab")
            XCTAssertEqual(tabs.navigation(for: tab)?.viewControllers.first?.title, tab.rawValue)
        }
        XCTAssertEqual(AirTab.chats.title, String(localized: "chats_title"))
        XCTAssertEqual(AirTab.calls.title, String(localized: "air_settings_calls"))
    }

    func testATabWithoutAPageIsNotShown() {
        let tabs = AirTabsController(theme: theme, pages: pages([.chats, .settings]))
        XCTAssertEqual(tabs.shownTabs, [.chats, .settings])
        XCTAssertEqual(tabs.viewControllers?.count, 2)
        XCTAssertNil(tabs.navigation(for: .contacts))
        XCTAssertNil(tabs.bringToFront(.calls), "a tab that is not shown cannot be chosen")
        XCTAssertEqual(tabs.chosenTab, .chats)
        XCTAssertNotNil(tabs.bringToFront(.settings))
        XCTAssertEqual(tabs.chosenTab, .settings)

        tabs.setPages(pages([.chats, .contacts, .calls, .settings]))
        XCTAssertEqual(tabs.shownTabs, AirTab.allCases)
        XCTAssertEqual(tabs.chosenTab, .settings, "the chosen tab stays chosen when a page comes")
    }

    /// KHANDAQ (iOS 27, 18.12.2026): the kit's own bar, flat on every iOS, the system's hidden (iOS 27 draws it as
    /// floating glass): the surface with a hairline over it, a glyph over a name, the chosen tab in the action colour
    /// with no capsule, the others in ink-2; a tab bar of buttons for VoiceOver, shown large at the largest sizes.
    func testTheBarIsTheKitsOwnFlatBar() {
        let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
        tabs.loadViewIfNeeded()
        let light = UITraitCollection(userInterfaceStyle: .light)
        XCTAssertTrue(tabs.tabBar.isHidden, "the system's bar shows")
        XCTAssertTrue(tabs.bar.isDescendant(of: tabs.view))
        XCTAssertEqual(tabs.bar.backgroundColor?.resolvedColor(with: light), KQColor.surface.resolvedColor(with: light))
        XCTAssertEqual(tabs.bar.accessibilityTraits & UIAccessibilityTraitTabBar, UIAccessibilityTraitTabBar)
        XCTAssertEqual(tabs.bar.buttons.count, AirTab.allCases.count)
        for tab in AirTab.allCases {
            let button = tabs.bar.buttons[tab]!
            let chosen = tab == tabs.chosenTab
            XCTAssertEqual(button.accessibilityIdentifier, tab.accessibilityIdentifier)
            XCTAssertEqual(button.accessibilityLabel, tab.title)
            XCTAssertEqual(button.name.text, tab.title)
            XCTAssertEqual(button.isSelected, chosen)
            XCTAssertEqual(button.accessibilityTraits & UIAccessibilityTraitSelected != 0, chosen, "\(tab)")
            XCTAssertEqual(button.glyph.tintColor.resolvedColor(with: light),
                           (chosen ? KQColor.accent : KQColor.ink2).resolvedColor(with: light), "\(tab)")
            XCTAssertTrue(button.showsLargeContentViewer, "\(tab) is not shown large")
            XCTAssertEqual(button.largeContentTitle, tab.title)
        }
    }

    /// The bar's tabs as the system's: another tab comes to the front and is told; the chosen one at its root is told
    /// again (the list goes back to its top), above its root it takes the stack back there. The bar stands under the
    /// root of the chosen tab only, which keeps the bar's room in its safe area.
    func testTheBarFollowsTheTapsAndTheStacks() {
        let tabs = AirTabsController(theme: theme, pages: pages([.chats, .settings]))
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        // In the app's scene, where a transition runs.
        window.windowScene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        window.rootViewController = tabs
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        tabs.view.layoutIfNeeded()
        var chosen: [AirTab] = []
        var again: [AirTab] = []
        tabs.onSelect = { chosen.append($0) }
        tabs.onReselect = { again.append($0) }
        let chats = tabs.navigation(for: .chats)!
        XCTAssertEqual(chats.viewControllers.first?.additionalSafeAreaInsets.bottom, AirTabBar.height)

        tabs.bar.buttons[.chats]!.sendActions(for: .touchUpInside)
        XCTAssertEqual(again, [.chats], "a tap on the chosen tab at its root")
        tabs.bar.buttons[.settings]!.sendActions(for: .touchUpInside)
        XCTAssertEqual(chosen, [.settings])
        XCTAssertEqual(tabs.chosenTab, .settings)
        XCTAssertTrue(tabs.bar.buttons[.settings]!.isSelected)
        XCTAssertFalse(tabs.bar.buttons[.chats]!.isSelected)

        let settings = tabs.navigation(for: .settings)!
        let above = UIViewController()
        settings.pushViewController(above, animated: false)
        XCTAssertEqual(tabs.bar.alpha, 0, "the bar stays over a pushed screen")
        XCTAssertTrue(tabs.bar.accessibilityElementsHidden)
        XCTAssertFalse(tabs.bar.isUserInteractionEnabled)
        XCTAssertEqual(above.additionalSafeAreaInsets.bottom, 0)
        tabs.bar.buttons[.settings]!.sendActions(for: .touchUpInside)
        // The pop is animated, as the system's bar does it, and the bar comes back alongside it. A test window of iOS 26
        // runs no transition; one of iOS 27 runs it (18.12, KQ-dsg-ios27), and the bar is back once it ends, not at the
        // moment the stack is at its root: so the test waits for the stack's transition too.
        let deadline = Date().addingTimeInterval(3)
        while (settings.viewControllers.count > 1 || settings.transitionCoordinator != nil) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(settings.viewControllers.count, 1, "the chosen tab above its root did not go back to it")
        XCTAssertNil(settings.transitionCoordinator, "the pop did not end")
        tabs.stackChanged(settings)
        XCTAssertEqual(tabs.bar.alpha, 1)
        XCTAssertFalse(tabs.bar.accessibilityElementsHidden)
        XCTAssertTrue(tabs.tabBar.isHidden, "the system's bar came back with the root")
    }

    /// KHANDAQ (iOS 27, 18.12.2026): every stack of the app has the kit's bar, whose buttons stand on the bar without
    /// the glass plate iOS 26 and later give each (hidesSharedBackground).
    func testTheButtonsOfTheBarStandWithoutTheGlassPlate() {
        let root = UIViewController()
        let add = UIBarButtonItem(image: AirIcon.image("user-plus"), style: .plain, target: nil, action: nil)
        root.navigationItem.rightBarButtonItem = add
        let navigation = KhandaqNavigationController(rootViewController: root)
        XCTAssertTrue(navigation.navigationBar is KhandaqNavigationBar)
        XCTAssertTrue(KhandaqNavigationController(navigationBarClass: nil, toolbarClass: nil).navigationBar is KhandaqNavigationBar)
        XCTAssertTrue(PortraitNavigationController(rootViewController: UIViewController()).navigationBar is KhandaqNavigationBar)
        XCTAssertEqual(navigation.viewControllers, [root])
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = navigation
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        navigation.view.layoutIfNeeded()
        navigation.navigationBar.layoutIfNeeded()
        if #available(iOS 26.0, *) {
            XCTAssertTrue(add.hidesSharedBackground, "the button stands on a glass plate")
        }
        // KHANDAQ (iOS 27, 19.12.2026): a button the screen sets later is heard by the bar by itself (nothing here asks it to
        // lay out): on iOS 26.5 and 27 a screen's new items were laid out without the bar's layoutSubviews, on a plate.
        let later = UIBarButtonItem(image: AirIcon.image("search"), style: .plain, target: nil, action: nil)
        root.navigationItem.rightBarButtonItems = [later, add]
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        if #available(iOS 26.0, *) {
            XCTAssertTrue(later.hidesSharedBackground, "a button set later stands on a glass plate")
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026): the way back of the app's stacks is the kit's back item (StackBack), never the
    /// system's back button, which iOS 27 stands in a round plate of glass: the first leading item of a pushed screen,
    /// beside a title of its own, gone while the screen is busy or has a leading item of its own instead; the swipe back
    /// with it; the kit's chevron-left at 27, pointing the way its bar lays it out (StackBack.glyph, drawn mirrored right
    /// to left and marked to mirror no more), without a plate, named "Back", identified as the system's back button is.
    func testAPushedScreenGoesBackByTheKitsBackItem() throws {
        let root = UIViewController()
        root.title = "Chats"
        let navigation = KhandaqNavigationController(rootViewController: root)
        ThemeChrome.apply(to: navigation, theme: theme)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 402, height: 874))
        window.windowScene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        window.rootViewController = navigation
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        func settle() {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
            navigation.navigationBar.setNeedsLayout()
            navigation.navigationBar.layoutIfNeeded()
        }
        func swipeBegins() -> Bool {
            guard let swipe = navigation.interactivePopGestureRecognizer else {
                return false
            }
            return swipe.delegate?.gestureRecognizerShouldBegin?(swipe) ?? true
        }
        settle()
        XCTAssertTrue(root.navigationItem.ownLeftItems.isEmpty)
        XCTAssertNil(root.navigationItem.leftBarButtonItems, "a way back at the root")
        XCTAssertFalse(swipeBegins(), "a swipe back at the root")

        let pushed = UIViewController()
        navigation.pushViewController(pushed, animated: false)
        settle()
        let back = try XCTUnwrap(pushed.navigationItem.leftBarButtonItems?.first, "no way back")
        XCTAssertTrue(StackBack.isStackBack(back))
        XCTAssertEqual(pushed.navigationItem.leftBarButtonItems?.count, 1)
        XCTAssertTrue(pushed.navigationItem.hidesBackButton, "the system's back button stands too")
        XCTAssertEqual(back.accessibilityIdentifier, "BackButton")
        XCTAssertEqual(back.accessibilityLabel, String(localized: "air_back"))
        XCTAssertEqual(back.title, String(localized: "air_back"))
        let glyph = try XCTUnwrap(back.image)
        XCTAssertEqual(glyph.size, CGSize(width: StackBack.side, height: StackBack.side), "not the kit's chevron at 27")
        XCTAssertFalse(glyph.flipsForRightToLeftLayoutDirection, "the chevron is marked to mirror once more")
        XCTAssertTrue(back.target === navigation)
        if #available(iOS 26.0, *) {
            XCTAssertTrue(back.hidesSharedBackground, "the back item stands on a glass plate")
        }
        XCTAssertTrue(swipeBegins(), "no swipe back")

        // Busy (hidesStackBack): no way back and no swipe; then both again.
        pushed.navigationItem.hidesStackBack = true
        settle()
        XCTAssertFalse(pushed.navigationItem.leftBarButtonItems?.contains { StackBack.isStackBack($0) } ?? false, "a way back while busy")
        XCTAssertFalse(swipeBegins(), "a swipe back while busy")
        pushed.navigationItem.hidesStackBack = false
        settle()
        XCTAssertTrue(pushed.navigationItem.leftBarButtonItems?.first === back, "no way back once the screen is not busy")

        // A title beside the way back (a conversation): the back item first, also after the screen sets its items again,
        // which the bar hears by itself (nothing here asks it to lay out: on iOS 26.5 and 27 a screen's new items were laid
        // out without the bar's layoutSubviews).
        let title = UIBarButtonItem(customView: UIView(frame: CGRect(x: 0, y: 0, width: 120, height: 44)))
        pushed.navigationItem.leftItemsSupplementBackButton = true
        pushed.navigationItem.leftBarButtonItems = [title]
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(pushed.navigationItem.leftBarButtonItems?.count, 2)
        XCTAssertTrue(pushed.navigationItem.leftBarButtonItems?.first === back)
        XCTAssertTrue(pushed.navigationItem.leftBarButtonItems?.last === title)
        XCTAssertTrue(pushed.navigationItem.ownLeftItems.first === title)
        if #available(iOS 26.0, *) {
            XCTAssertTrue(title.hidesSharedBackground, "the screen's new item stands on a glass plate")
        }

        // A title that draws the way back itself (a conversation, DrawsStackBack): no back item of the stack; the bar tells
        // the title to show the way back in this stack, and the swipe back goes on.
        let drawing = BackDrawingView(frame: CGRect(x: 0, y: 0, width: 160, height: 44))
        pushed.navigationItem.drawsOwnBack = true
        pushed.navigationItem.leftBarButtonItems = [UIBarButtonItem(customView: drawing)]
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertFalse(pushed.navigationItem.leftBarButtonItems?.contains { StackBack.isStackBack($0) } ?? true,
                       "the stack's back item beside a title that draws the way back")
        XCTAssertTrue(drawing.stack === navigation, "the title was not told to show the way back")
        XCTAssertTrue(swipeBegins(), "no swipe back beside a title that draws the way back")
        pushed.navigationItem.hidesStackBack = true
        settle()
        XCTAssertNil(drawing.stack, "the title shows the way back while the screen is busy")
        XCTAssertFalse(swipeBegins())
        pushed.navigationItem.hidesStackBack = false
        pushed.navigationItem.drawsOwnBack = false
        pushed.navigationItem.leftBarButtonItems = [title]
        settle()

        // A leading item of its own instead (Cancel): no way back, as the system's would not stand there either.
        let sheet = UIViewController()
        let cancel = UIBarButtonItem(title: "Cancel", style: .plain, target: nil, action: nil)
        sheet.navigationItem.leftBarButtonItem = cancel
        navigation.pushViewController(sheet, animated: false)
        settle()
        XCTAssertEqual(sheet.navigationItem.leftBarButtonItems?.count, 1)
        XCTAssertTrue(sheet.navigationItem.leftBarButtonItem === cancel)
        XCTAssertFalse(swipeBegins(), "a swipe back past a Cancel")
        _ = navigation.popViewController(animated: false)
        settle()

        // The back item takes the stack back.
        let action = try XCTUnwrap(back.action)
        XCTAssertTrue(UIApplication.shared.sendAction(action, to: back.target, from: back, for: nil))
        let deadline = Date().addingTimeInterval(3)
        while (navigation.viewControllers.count > 1 || navigation.transitionCoordinator != nil) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(navigation.viewControllers, [root], "the back item did not go back")
    }

    /// The still dot of a new version on Settings, said by VoiceOver as the tab's value.
    func testTheMarkOfANewVersionIsTheDotOnSettings() {
        let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
        tabs.loadViewIfNeeded()
        tabs.markSettings(true, words: "Update available")
        XCTAssertFalse(tabs.bar.buttons[.settings]!.dot.isHidden)
        XCTAssertEqual(tabs.bar.buttons[.settings]!.accessibilityValue, "Update available")
        XCTAssertTrue(tabs.bar.buttons[.chats]!.dot.isHidden)
        tabs.markSettings(false, words: nil)
        XCTAssertTrue(tabs.bar.buttons[.settings]!.dot.isHidden)
        XCTAssertNil(tabs.bar.buttons[.settings]!.accessibilityValue)
    }

    func testAScreenPushedAboveARootHidesTheBar() {
        let root = UIViewController()
        let navigation = KhandaqNavigationController(rootViewController: root)
        XCTAssertFalse(root.hidesBottomBarWhenPushed, "the bar stands under the root of a tab")
        let chat = UIViewController()
        navigation.pushViewController(chat, animated: false)
        XCTAssertTrue(chat.hidesBottomBarWhenPushed)

        let first = UIViewController()
        let second = UIViewController()
        let third = UIViewController()
        navigation.setViewControllers([first, second, third], animated: false)
        XCTAssertEqual([first, second, third].map { $0.hidesBottomBarWhenPushed }, [false, true, true])
    }

    func testATapOnATabIsTold() {
        let tabs = AirTabsController(theme: theme, pages: pages([.chats, .settings]))
        var chosen: [AirTab] = []
        var again: [AirTab] = []
        tabs.onSelect = { chosen.append($0) }
        tabs.onReselect = { again.append($0) }
        let chats = tabs.navigation(for: .chats)!
        let settings = tabs.navigation(for: .settings)!

        XCTAssertTrue(tabs.tabBarController(tabs, shouldSelect: chats))
        XCTAssertEqual(again, [.chats], "a tap on the chosen tab at its root")
        chats.pushViewController(UIViewController(), animated: false)
        XCTAssertTrue(tabs.tabBarController(tabs, shouldSelect: chats))
        XCTAssertEqual(again, [.chats], "with a screen above the root, UIKit takes the stack back to it")

        XCTAssertTrue(tabs.tabBarController(tabs, shouldSelect: settings))
        tabs.selectedViewController = settings
        tabs.tabBarController(tabs, didSelect: settings)
        XCTAssertEqual(chosen, [.settings])
    }
}
