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

    /// KHANDAQ (redesign v2, C02): the header of the chat list with its filter tabs, Requests chosen with its count
    /// and the one in transit, light, dark and right to left.
    func testTheFilterTabsOfTheChatList() {
        verifyView(listHeader(style: .light))
        FBSnapshotVerifyView(listHeader(style: .dark), identifier: "dark")
    }

    private func listHeader(style: UIUserInterfaceStyle) -> UIView {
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
        page.layoutIfNeeded()
        page.frame.size.height = header.frame.maxY
        page.layoutIfNeeded()
        return page
    }

    /// The tabs in a window the width of a phone, so the theme reaches the bar as it does in the app; the bar alone.
    private func bar(_ shown: [AirTab], style: UIUserInterfaceStyle) -> UIView {
        var pages: [AirTab: UINavigationController] = [:]
        for tab in shown {
            let root = UIViewController()
            root.view.backgroundColor = KQColor.bg
            pages[tab] = KhandaqNavigationController(rootViewController: root)
        }
        let tabs = AirTabsController(theme: theme, pages: pages)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = tabs
        window.isHidden = false
        self.window = window
        tabs.view.frame = window.bounds
        tabs.view.setNeedsLayout()
        tabs.view.layoutIfNeeded()
        tabs.tabBar.layoutIfNeeded()
        return tabs.tabBar
    }
}
