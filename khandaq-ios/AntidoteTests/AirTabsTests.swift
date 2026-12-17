// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, COORDINATION 13a): the shell of the tabs: the kit's order, glyphs and names, a tab without
/// its page left out, the kit's look and no count, the bar under the root of a stack only, and what a tap on a tab
/// tells.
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

    func testTheBarTakesTheKitsLook() {
        let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
        let light = UITraitCollection(userInterfaceStyle: .light)
        let appearance = tabs.tabBar.standardAppearance
        XCTAssertEqual(appearance.backgroundColor?.resolvedColor(with: light),
                       theme.colorForType(.NormalBackground).resolvedColor(with: light))
        XCTAssertEqual(appearance.shadowColor?.resolvedColor(with: light), KQColor.line.resolvedColor(with: light))
        let layout = appearance.stackedLayoutAppearance
        XCTAssertEqual(layout.normal.iconColor?.resolvedColor(with: light), KQColor.ink2.resolvedColor(with: light))
        XCTAssertEqual(layout.selected.iconColor?.resolvedColor(with: light), KQColor.accent.resolvedColor(with: light))
        XCTAssertEqual(tabs.tabBar.scrollEdgeAppearance, appearance)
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
