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

/// KHANDAQ (redesign v2, COORDINATION 13a): the shell of the app's tabs, under the kit's own bar (AirTabBar: the
/// surface with a hairline over it, the tabs in ink-2, the chosen one in the action colour). Every tab is a stack of its
/// own; a tab whose page is not there is not shown, as on Android, so the pages of Contacts and Calls appear once their
/// screens give them. The kit draws no count on a tab, and none is shown. The bar stands under the root of a tab only:
/// a screen pushed above it hides the bar (KhandaqNavigationController tells of its stack), alongside the push. The
/// system's bar stays hidden: iOS 27 draws it as floating glass (18.12.2026).
final class AirTabsController: UITabBarController, UITabBarControllerDelegate {
    /// The kit's bar of the tabs.
    let bar = AirTabBar()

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
        bar.applyTheme()
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        hideSystemBar()
        bar.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(bar)
        NSLayoutConstraint.activate([
            bar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            bar.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            bar.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])
        bar.onTap = { [weak self] tab in
            self?.tapped(tab)
        }
        bar.setTabs(shownTabs)
        bar.choose(chosenTab)
        applySettingsMark()
        updateBar(along: nil)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // UIKit shows its bar again under the root of a stack after a pushed screen hid it.
        hideSystemBar()
        view.bringSubview(toFront: bar)
    }

    override var selectedIndex: Int {
        didSet {
            chosenChanged()
        }
    }

    override var selectedViewController: UIViewController? {
        didSet {
            chosenChanged()
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the tab in front says what the status bar is: its stack, or the screen on
    /// top of it while the stack's bar is hidden (the list of chats under its own top).
    override var childViewControllerForStatusBarStyle: UIViewController? {
        return selectedViewController
    }

    private func hideSystemBar() {
        if #available(iOS 18.0, *) {
            if !isTabBarHidden {
                setTabBarHidden(true, animated: false)
            }
        }
        tabBar.isHidden = true
    }

    private func chosenChanged() {
        guard isViewLoaded else {
            return
        }
        bar.choose(chosenTab)
        updateBar(along: nil)
        setNeedsStatusBarAppearanceUpdate()
    }

    /// A tap on a tab of the bar, as on the system's: another tab comes to the front; the chosen one takes its stack
    /// back to its root, or with its root in front tells of it (the chat list goes back to its top).
    private func tapped(_ tab: AirTab) {
        guard let navigation = navigation(for: tab) else {
            return
        }
        guard tab == chosenTab else {
            bringToFront(tab)
            onSelect?(tab)
            return
        }
        if navigation.viewControllers.count > 1 {
            navigation.popToRootViewController(animated: true)
        }
        else {
            onReselect?(tab)
        }
    }

    /// KHANDAQ (KhandaqNavigationController): the stack of a tab changed; the root of a stack keeps the bar's room in
    /// its safe area, and the bar of the chosen tab comes or goes alongside the push or the pop.
    func stackChanged(_ navigation: UINavigationController) {
        guard viewControllers?.contains(where: { $0 === navigation }) ?? false else {
            return
        }
        navigation.viewControllers.first?.additionalSafeAreaInsets.bottom = AirTabBar.height
        if navigation === selectedViewController {
            updateBar(along: navigation.transitionCoordinator)
        }
    }

    /// The bar under the root of the chosen tab, out of sight and of VoiceOver above it.
    private func updateBar(along coordinator: UIViewControllerTransitionCoordinator?) {
        let navigation = selectedViewController as? UINavigationController
        let shows = (navigation?.viewControllers.count ?? 1) <= 1
        bar.isUserInteractionEnabled = shows
        bar.accessibilityElementsHidden = !shows
        let apply = { [weak self] in
            guard let self = self else {
                return
            }
            self.bar.alpha = shows ? 1 : 0
            self.bar.transform = shows ? .identity : CGAffineTransform(translationX: 0, y: self.bar.bounds.height)
        }
        guard let coordinator = coordinator, coordinator.isAnimated else {
            apply()
            return
        }
        let alongside = coordinator.animate(alongsideTransition: { _ in
            apply()
        }, completion: { [weak self] _ in
            // The stack as it ended: a cancelled pop keeps the screen above the root, and the bar stays away.
            self?.updateBar(along: nil)
        })
        // A transition that takes no animation along (one already over, or none running) leaves the bar as it ends.
        if !alongside {
            apply()
        }
    }

    /// The tabs of `pages` in the kit's order; a tab with no page is not shown. The chosen tab stays chosen while it
    /// is shown.
    func setPages(_ pages: [AirTab: UINavigationController]) {
        let chosen = shownTabs.isEmpty ? nil : chosenTab
        shownTabs = AirTab.allCases.filter { pages[$0] != nil }
        viewControllers = shownTabs.compactMap { tab in
            let navigation = pages[tab]
            navigation?.tabBarItem = AirTabsController.item(tab)
            navigation?.viewControllers.first?.additionalSafeAreaInsets.bottom = AirTabBar.height
            return navigation
        }
        bar.setTabs(shownTabs)
        if let chosen = chosen {
            bringToFront(chosen)
        }
        bar.choose(chosenTab)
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
        bar.buttons[.settings]?.mark(settingsMark.shown, words: settingsMark.words)
    }

    /// Whether the Settings tab shows the mark of a new version.
    var showsSettingsMark: Bool {
        return navigation(for: .settings)?.tabBarItem.badgeValue != nil
    }

    /// The item of `tab` on the bar: its glyph at the bar's size over its name, filled while it is chosen (rule 7).
    static func item(_ tab: AirTab) -> UITabBarItem {
        let glyph = AirIcon.image(tab.glyph, side: KQSize.iconBar)
        let filled = AirIcon.image(tab.glyph + "-filled", side: KQSize.iconBar) ?? glyph
        let item = UITabBarItem(title: tab.title, image: glyph, selectedImage: filled)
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

/// KHANDAQ (redesign v2, C02; iOS 27, 18.12.2026): the kit's bar of the tabs, drawn by the app. iOS 27 draws the
/// system's bar as a floating glass plate with a capsule under the chosen tab, whatever UIDesignRequiresCompatibility
/// asks, and the kit's bar is flat: the ground of the screens with a hairline over it, each tab its glyph over its name,
/// the chosen one in the action colour with no capsule, the others in ink-2. The same bar on every iOS.
/// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): on a person's bars it takes their
/// roles, as Android's bar does: its ground bar, the hairline bar-line, the tabs bar-ink-2, the chosen one bar-accent,
/// the dot of a mark bar-ink. The bar draws its own ground: ThemeChrome passes over it.
final class AirTabBar: UIView {
    /// The height of the tabs over the safe area, as the system's bar had.
    static let height: CGFloat = 49

    /// Told when a tab is tapped.
    var onTap: ((AirTab) -> Void)?

    private(set) var buttons: [AirTab: AirTabButton] = [:]
    private let stack = UIStackView()
    /// The hairline over the bar.
    let rule = UIView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.tabs.bar"
        // The tabs of a tab bar for VoiceOver and for the tests' tab bar queries.
        accessibilityTraits = UIAccessibilityTraitTabBar
        isAccessibilityElement = false
        shouldGroupAccessibilityChildren = true
        stack.axis = .horizontal
        stack.distribution = .fillEqually
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        rule.translatesAutoresizingMaskIntoConstraints = false
        addSubview(rule)
        NSLayoutConstraint.activate([
            rule.topAnchor.constraint(equalTo: topAnchor),
            rule.leadingAnchor.constraint(equalTo: leadingAnchor),
            rule.trailingAnchor.constraint(equalTo: trailingAnchor),
            rule.heightAnchor.constraint(equalToConstant: KQStroke.hairline),
            stack.topAnchor.constraint(equalTo: topAnchor),
            stack.leadingAnchor.constraint(equalTo: safeAreaLayoutGuide.leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: safeAreaLayoutGuide.trailingAnchor),
            stack.heightAnchor.constraint(equalToConstant: AirTabBar.height),
            stack.bottomAnchor.constraint(equalTo: safeAreaLayoutGuide.bottomAnchor),
        ])
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The kit's surface under the tabs and the hairline over them, in the palette in force; a person's bars and their
    /// hairline on a side that has them.
    func applyTheme() {
        backgroundColor = KQColor.bar(.bar, or: KQColor.surface)
        rule.backgroundColor = KQColor.bar(.barLine, or: KQColor.line)
    }

    /// The buttons of `tabs`, in their order.
    func setTabs(_ tabs: [AirTab]) {
        stack.arrangedSubviews.forEach { $0.removeFromSuperview() }
        buttons = [:]
        for tab in tabs {
            let button = AirTabButton(tab: tab)
            button.addAction(UIAction { [weak self] _ in
                self?.onTap?(tab)
            }, for: .touchUpInside)
            buttons[tab] = button
            stack.addArrangedSubview(button)
        }
    }

    func choose(_ tab: AirTab?) {
        for (each, button) in buttons {
            button.isSelected = each == tab
        }
    }
}

/// A tab of AirTabBar: its glyph (22) over its name, in ink-2, the chosen one in the action colour at 600, its glyph
/// filled (rule 7); the still dot of a mark at the glyph's top end corner. On a person's bars the roles of a bar take
/// those colours (bar-ink-2, bar-accent, the dot bar-ink). One button for VoiceOver, selected while chosen; at the
/// largest text sizes a long press shows it large, as the system's bar does, with the glyph on the bar.
final class AirTabButton: UIControl {
    let tab: AirTab
    let glyph = UIImageView()
    let name = UILabel()
    let dot = UIView()
    /// The tab's glyph, outlined, and filled while the tab is chosen (kq-<name>-filled, else the outline).
    private let outline: UIImage?
    private let filled: UIImage?

    init(tab: AirTab) {
        self.tab = tab
        let outline = AirIcon.image(tab.glyph, side: KQSize.iconBar)
        self.outline = outline
        filled = AirIcon.image(tab.glyph + "-filled", side: KQSize.iconBar) ?? outline
        super.init(frame: .zero)
        accessibilityIdentifier = tab.accessibilityIdentifier
        isAccessibilityElement = true
        accessibilityLabel = tab.title
        glyph.image = outline
        glyph.contentMode = .center
        name.text = tab.title
        name.textAlignment = .center
        name.adjustsFontSizeToFitWidth = true
        name.minimumScaleFactor = 0.8
        dot.backgroundColor = KQColor.bar(.barInk, or: KQColor.accent)
        dot.layer.cornerRadius = KQSize.dot / 2
        dot.isHidden = true
        for view in [glyph, name, dot] as [UIView] {
            view.translatesAutoresizingMaskIntoConstraints = false
            view.isUserInteractionEnabled = false
            addSubview(view)
        }
        NSLayoutConstraint.activate([
            glyph.centerXAnchor.constraint(equalTo: centerXAnchor),
            glyph.topAnchor.constraint(equalTo: topAnchor, constant: KQSpace.x6),
            glyph.widthAnchor.constraint(equalToConstant: KQSize.iconBar + KQSpace.x6),
            glyph.heightAnchor.constraint(equalToConstant: KQSize.iconBar),
            name.topAnchor.constraint(equalTo: glyph.bottomAnchor, constant: KQSpace.x4),
            name.leadingAnchor.constraint(equalTo: leadingAnchor, constant: KQSpace.x2),
            name.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -KQSpace.x2),
            dot.widthAnchor.constraint(equalToConstant: KQSize.dot),
            dot.heightAnchor.constraint(equalToConstant: KQSize.dot),
            dot.centerXAnchor.constraint(equalTo: glyph.trailingAnchor, constant: -KQSpace.x2),
            dot.centerYAnchor.constraint(equalTo: glyph.topAnchor, constant: KQSpace.x2),
        ])
        showsLargeContentViewer = true
        largeContentTitle = tab.title
        addInteraction(UILargeContentViewerInteraction())
        update()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isSelected: Bool {
        didSet {
            update()
        }
    }

    /// The still dot of a mark on the tab, and its words for VoiceOver as the tab's value.
    func mark(_ shown: Bool, words: String?) {
        dot.isHidden = !shown
        accessibilityValue = shown ? words : nil
    }

    private func update() {
        let colour = isSelected ? KQColor.bar(.barAccent, or: KQColor.accent) : KQColor.bar(.barInk2, or: KQColor.ink2)
        glyph.image = isSelected ? filled : outline
        largeContentImage = glyph.image
        glyph.tintColor = colour
        name.textColor = colour
        name.font = isSelected ? KQFont.unscaled(.navigation, weight: 600) : KQFont.unscaled(.navigation)
        accessibilityTraits = isSelected ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
    }
}
