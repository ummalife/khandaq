// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (redesign v2, COORDINATION 13a; on Android AirTabs): the four places of the app at the foot of the screen,
/// in the kit's order (tabs(): Chats, Contacts, Calls, Settings), each with the kit's glyph over its name.
enum AirTab: String, CaseIterable {
    case chats
    case contacts
    case calls
    case settings

    /// The tab's name, in the app's language.
    var title: String {
        switch self {
            case .chats:
                return String(localized: "chats_title")
            case .contacts:
                return String(localized: "contacts_title")
            case .calls:
                return String(localized: "air_settings_calls")
            case .settings:
                return String(localized: "settings_title")
        }
    }

    /// The name of the tab's glyph in the kit (AirIcon).
    var glyph: String {
        switch self {
            case .chats:
                return "messages-square"
            case .contacts:
                return "contact-round"
            case .calls:
                return "phone"
            case .settings:
                return "settings"
        }
    }

    var accessibilityIdentifier: String {
        return "air.tab." + rawValue
    }
}

/// KHANDAQ (redesign v2, COORDINATION 13a): the shell of the app's tabs on the system's tab bar, in the look of
/// ThemeChrome.tabBarAppearance (the surface with a hairline over it, the tabs in ink-2, the chosen one in the action
/// colour). Every tab is a stack of its own; a tab whose page is not there is not shown, as on Android, so the pages of
/// Contacts and Calls appear once their screens give them. The kit draws no count on a tab, and none is shown. The bar
/// stands under the root of a tab only: a screen pushed above it hides the bar (KhandaqNavigationController).
final class AirTabsController: UITabBarController, UITabBarControllerDelegate {
    /// The tabs shown, in the kit's order.
    private(set) var shownTabs: [AirTab] = []
    /// Told when the person chooses another tab.
    var onSelect: ((AirTab) -> Void)?
    /// Told on a tap on the chosen tab while its root is in front (the chat list goes back to its top); with a screen
    /// above the root, the tap takes the stack back to its root, as UIKit does.
    var onReselect: ((AirTab) -> Void)?
    /// The mark of a new version on Settings, and its words for VoiceOver (markSettings).
    private var settingsMark: (shown: Bool, words: String?) = (false, nil)

    init(theme: Theme, pages: [AirTab: UINavigationController]) {
        super.init(nibName: nil, bundle: nil)
        delegate = self
        if #available(iOS 18.0, *) {
            // The bar at the foot on an iPad too, not the system's tabs at the top or its sidebar.
            mode = .tabBar
        }
        setPages(pages)
        applyTheme(theme)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func applyTheme(_ theme: Theme) {
        ThemeChrome.apply(to: self, theme: theme)
    }

    /// The tabs of `pages` in the kit's order; a tab with no page is not shown. The chosen tab stays chosen while it
    /// is shown.
    func setPages(_ pages: [AirTab: UINavigationController]) {
        let chosen = shownTabs.isEmpty ? nil : chosenTab
        shownTabs = AirTab.allCases.filter { pages[$0] != nil }
        viewControllers = shownTabs.compactMap { tab in
            let navigation = pages[tab]
            navigation?.tabBarItem = AirTabsController.item(tab)
            return navigation
        }
        if let chosen = chosen {
            bringToFront(chosen)
        }
        applySettingsMark()
    }

    /// KHANDAQ (task 15; redesign v2, C02; on Android AirTabBar.markOffer): the still dot of a new version of the app
    /// on the Settings tab, where the version waits since Settings left the top bar of Chats; VoiceOver hears `words`
    /// as the tab's value. A dot, not a count.
    func markSettings(_ shown: Bool, words: String?) {
        settingsMark = (shown, words)
        applySettingsMark()
    }

    private func applySettingsMark() {
        guard let item = navigation(for: .settings)?.tabBarItem else {
            return
        }
        item.badgeColor = KQColor.accent
        item.badgeValue = settingsMark.shown ? "" : nil
        item.accessibilityValue = settingsMark.shown ? settingsMark.words : nil
    }

    /// Whether the Settings tab shows the mark of a new version.
    var showsSettingsMark: Bool {
        return navigation(for: .settings)?.tabBarItem.badgeValue != nil
    }

    /// The item of `tab` on the bar: its glyph at the bar's size over its name.
    static func item(_ tab: AirTab) -> UITabBarItem {
        let glyph = AirIcon.image(tab.glyph, side: KQSize.iconBar)
        let item = UITabBarItem(title: tab.title, image: glyph, selectedImage: glyph)
        item.accessibilityIdentifier = tab.accessibilityIdentifier
        return item
    }

    /// The stack of `tab`, nil when it is not shown.
    func navigation(for tab: AirTab) -> UINavigationController? {
        guard let index = shownTabs.firstIndex(of: tab) else {
            return nil
        }
        return viewControllers?[index] as? UINavigationController
    }

    /// The tab in front.
    var chosenTab: AirTab? {
        guard shownTabs.indices.contains(selectedIndex) else {
            return shownTabs.first
        }
        return shownTabs[selectedIndex]
    }

    /// Brings `tab` to the front when it is shown, and gives its stack.
    @discardableResult
    func bringToFront(_ tab: AirTab) -> UINavigationController? {
        guard let index = shownTabs.firstIndex(of: tab) else {
            return nil
        }
        selectedIndex = index
        return navigation(for: tab)
    }

    /// Loads the root of every tab, so a tab shows its page at once the first time it is chosen (iOS 18 and later lay
    /// out a tab's page only then).
    func preloadPages() {
        for case let navigation as UINavigationController in viewControllers ?? [] {
            navigation.loadViewIfNeeded()
            navigation.viewControllers.first?.loadViewIfNeeded()
        }
    }

    func tabBarController(_ tabBarController: UITabBarController,
                          shouldSelect viewController: UIViewController) -> Bool {
        if viewController === selectedViewController, let tab = chosenTab,
           ((viewController as? UINavigationController)?.viewControllers.count ?? 0) <= 1 {
            onReselect?(tab)
        }
        return true
    }

    func tabBarController(_ tabBarController: UITabBarController, didSelect viewController: UIViewController) {
        if let tab = chosenTab {
            onSelect?(tab)
        }
    }
}
