// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// Stands in for a view UIKit keeps to itself, such as _UIFloatingBarContainerView: defined outside
/// the app and named with a leading underscore.
@objc(_KhandaqTestPrivateContainerView)
private class PrivateContainerView: UIView {}

/**
 iOS 27 ignores UIDesignRequiresCompatibility. With the iOS 26 design every navigation controller view
 holds a full-screen _UIFloatingBarContainerView above its content. ThemeChrome painted its clear
 background with the theme background, and every tab showed a blank screen.
 */
class ThemeChromeTest: XCTestCase {
    private var theme: Theme!

    override func setUp() {
        super.setUp()

        // The dark theme: its background is not white, so a view ThemeChrome painted stands out.
        let filepath = Bundle.main.path(forResource: "dark-theme", ofType: "yaml")!
        let yamlString = try! String(contentsOfFile: filepath, encoding: .utf8)
        theme = try! Theme(yamlString: yamlString)
    }

    func testAViewUIKitKeepsToItselfIsLeftAsItIs() {
        let root = UIView()
        let container = PrivateContainerView()
        let content = UIView()
        container.addSubview(content)
        root.addSubview(container)

        ThemeChrome.apply(to: root, theme: theme)

        XCTAssertNil(container.backgroundColor)
        XCTAssertNil(content.backgroundColor)
    }

    func testOtherViewsArePaintedAsBefore() {
        let root = UIView()
        let child = UIView()
        child.backgroundColor = .white
        root.addSubview(child)

        ThemeChrome.apply(to: root, theme: theme)

        XCTAssertEqual(root.backgroundColor, theme.colorForType(.NormalBackground))
        XCTAssertEqual(child.backgroundColor, theme.colorForType(.NormalBackground))
    }

    func testThemingANavigationControllerLeavesItsPrivateViewsAlone() {
        // In a window, so that the navigation bar builds its private views.
        let navigation = UINavigationController(rootViewController: UIViewController())
        let window = makeWindow()
        window.rootViewController = navigation
        window.isHidden = false
        window.layoutIfNeeded()
        defer {
            window.isHidden = true
        }

        let views = allViews(in: navigation.view)
        let privateViews = views.filter(ThemeChrome.isUIKitPrivateView)
        let colorsBefore = privateViews.map { $0.backgroundColor }

        ThemeChrome.apply(to: navigation, theme: theme)

        XCTAssertFalse(privateViews.isEmpty, views.map { NSStringFromClass(type(of: $0)) }.joined(separator: ", "))
        for (view, colorBefore) in zip(privateViews, colorsBefore) {
            XCTAssertEqual(view.backgroundColor, colorBefore, "\(type(of: view))")
        }
    }

    /// KHANDAQ (TestFlight 143044): a screen of the kit keeps its ground and its cards when the theme is applied over
    /// its stack, as the root of a tab is: the page in bg, the cards in the surface. The clear scroll view had taken the
    /// normal background (the surface) and the cards of Contacts stood invisible on it.
    func testAScreenOfTheKitKeepsItsGroundAndItsCards() throws {
        let page = AirContactsPage(objects: nil)
        let navigation = UINavigationController(rootViewController: page)
        let window = makeWindow()
        window.rootViewController = navigation
        window.isHidden = false
        window.layoutIfNeeded()
        defer {
            window.isHidden = true
        }

        ThemeChrome.apply(to: navigation, theme: theme)
        ThemeChrome.apply(to: page as UIViewController, theme: theme)

        XCTAssertEqual(page.view.backgroundColor, KQColor.bg, "the page")
        // The scroll view and the column stay clear over the page's ground.
        XCTAssertTrue(page.scroll.backgroundColor == nil || page.scroll.backgroundColor == .clear, "the scroll view")
        XCTAssertNil(page.column.backgroundColor, "the column")
        let cards = allViews(in: page.view).filter { $0.backgroundColor == KQColor.surface && $0.layer.cornerRadius > 0 }
        XCTAssertFalse(cards.isEmpty, "no card on the page")
    }

    /// The roots of Contacts and Calls, screens of the kit, keep the page's ground under the theme chrome in every
    /// built-in theme on every side, and on the light and dark sides that ground is never the surface of their cards,
    /// so the cards show. The black side draws the page and the surface in the same black (its palette's own choice,
    /// DesignTokens' black tables), so there only the ground is checked.
    func testTheRootsOfTheTabsShowTheirCardsInEveryThemeOnEverySide() throws {
        defer {
            ThemeAppearance.closeProfile()
        }
        for themeName in KQPalette.themes {
            for side in KQPalette.sides {
                let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1, "theme": themeName,
                                               "mode": side == "light" ? "light" : "dark", "black": side == "black"]
                let data = try JSONSerialization.data(withJSONObject: document, options: [.sortedKeys])
                ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                let traits = UITraitCollection(userInterfaceStyle: side == "light" ? .light : .dark)
                for page in [AirContactsPage(objects: nil), AirCallsPage(objects: nil)] as [AirScrollController] {
                    let context = "\(themeName) \(side) \(type(of: page))"
                    let navigation = UINavigationController(rootViewController: page)
                    let window = makeWindow()
                    window.rootViewController = navigation
                    window.isHidden = false
                    window.layoutIfNeeded()
                    ThemeChrome.apply(to: navigation, theme: ThemeAppearance.resolvedTheme())
                    let ground = page.view.backgroundColor?.resolvedColor(with: traits)
                    XCTAssertEqual(ground, KQColor.bg.resolvedColor(with: traits), context)
                    if side != "black" {
                        XCTAssertNotEqual(ground, KQColor.surface.resolvedColor(with: traits),
                                          "\(context): no card would show")
                    }
                    XCTAssertTrue(page.scroll.backgroundColor == nil || page.scroll.backgroundColor == .clear, context)
                    window.isHidden = true
                }
            }
        }
    }

    /// The track of a switch that is on used to take the link colour. The link colour is ink, which is
    /// near-white in the dark theme, and the white knob disappeared into it.
    func testTheWhiteKnobStaysVisibleOnASwitchThatIsOn() throws {
        ThemeChrome.applyGlobalAppearance(theme)
        let track = try XCTUnwrap(UISwitch.appearance().onTintColor)

        for style in [UIUserInterfaceStyle.light, .dark] {
            let resolved = track.resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
            XCTAssertGreaterThanOrEqual(contrast(resolved, .white), 3, "interface style \(style.rawValue)")
        }
    }

    /// KHANDAQ (29.11.2026): UIKit draws the icon and title of an action under a row of a chat list white. Its ground
    /// was ink, near-white in the dark theme, and the actions were light pills by the red Delete. The ground of every
    /// filled action holds white at 4.5:1 in both themes, in the chat list and in the iPad's list of chats.
    func testTheActionsUnderARowOfAChatListHoldTheirWhiteIconAndTitleInBothThemes() throws {
        let (realmManager, chat) = try profileWithAGroup()
        let realm: RLMRealm = realmManager.realm
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }

        let listTable = UITableView()
        let list = AirListDataSource(theme: theme,
                                     tableView: listTable,
                                     submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                     submanagerGroups: OCTSubmanagerGroupsMock(),
                                     submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                     submanagerFriends: OCTSubmanagerFriendsMock())
        var groupRow: IndexPath?
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices where list.snapshot.entry(at: IndexPath(row: row, section: section))?.id == chat.uniqueIdentifier {
                groupRow = IndexPath(row: row, section: section)
            }
        }
        let listActions = list.tableView(listTable, trailingSwipeActionsConfigurationForRowAt: try XCTUnwrap(groupRow,
                                                                                                             "the list has no row of the group"))?.actions

        let ipadTable = UITableView()
        let ipad = ChatListTableManager(theme: theme,
                                        tableView: ipadTable,
                                        submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                        submanagerGroups: OCTSubmanagerGroupsMock(),
                                        submanagerObjects: OCTSubmanagerObjectsMock(realm: realm))
        let ipadActions = ipad.tableView(ipadTable, trailingSwipeActionsConfigurationForRowAt: IndexPath(row: 0, section: 0))?.actions

        // The row of a group: Delete, the group's info, Favorites and (wave 1, 30.11.2026) Pin.
        for (name, actions) in [("the chat list", listActions ?? []), ("the iPad's list", ipadActions ?? [])] {
            let filled = actions.filter { $0.style == .normal }
            XCTAssertEqual(filled.count, 3, "\(name): \(actions.map { $0.title ?? "" })")
            for action in filled {
                for style in [UIUserInterfaceStyle.light, .dark] {
                    let ground = try XCTUnwrap(action.backgroundColor, "\(name), \(action.title ?? "")")
                        .resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
                    XCTAssertGreaterThanOrEqual(contrast(ground, .white), 4.5,
                                                "\(name), \(action.title ?? ""), interface style \(style.rawValue)")
                }
            }
        }
        withExtendedLifetime((list, ipad)) {}
    }

    /// KHANDAQ (redesign v2, 16.12.2026): an alert and an action sheet draw their actions in the kit's action colour
    /// (accent), light and dark. Decision X-8 (10.12.2026) had them in ink, as the desktop drew its dialogs; the
    /// redesign replaced it (COORDINATION 14), and before X-8 they were in the system blue. With TEST_RUNNER_X8_SHOTS
    /// set to a folder, their pictures for the eyes.
    func testTheActionsOfAnAlertAndOfAnActionSheetAreInTheActionColour() throws {
        ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
        let shots = ProcessInfo.processInfo.environment["X8_SHOTS"].flatMap { $0.isEmpty ? nil : URL(fileURLWithPath: $0) }
        if let shots = shots {
            try FileManager.default.createDirectory(at: shots, withIntermediateDirectories: true)
        }
        let window = makeWindow()
        let host = UIViewController()
        host.view.backgroundColor = KQColor.bg
        window.rootViewController = host
        window.isHidden = false
        defer {
            host.dismiss(animated: false)
            window.isHidden = true
        }
        for style in [UIAlertControllerStyle.alert, .actionSheet] {
            for interface in [UIUserInterfaceStyle.light, .dark] {
                window.overrideUserInterfaceStyle = interface
                let dialog = UIAlertController(title: "Delete the chat?", message: "Its messages go from this device.",
                                               preferredStyle: style)
                dialog.addAction(UIAlertAction(title: "Mute", style: .default))
                dialog.addAction(UIAlertAction(title: "Delete", style: .destructive))
                dialog.addAction(UIAlertAction(title: "Cancel", style: .cancel))
                dialog.popoverPresentationController?.sourceView = host.view
                dialog.popoverPresentationController?.sourceRect = CGRect(x: 200, y: 400, width: 1, height: 1)
                host.present(dialog, animated: false)
                let settled = Date().addingTimeInterval(shots == nil ? 0.3 : 1.5)
                while Date() < settled {
                    RunLoop.current.run(until: Date().addingTimeInterval(0.05))
                }
                // The views that draw the actions take the tint: UIKit keeps them to itself, so any view of the dialog.
                let traits = UITraitCollection(userInterfaceStyle: interface)
                let accent = KQColor.accent.resolvedColor(with: traits)
                XCTAssertTrue(allViews(in: dialog.view).contains { $0.tintColor.resolvedColor(with: traits) == accent },
                              "\(style.rawValue), interface style \(interface.rawValue): no view of the dialog in accent")
                if let shots = shots {
                    let name = (style == .alert ? "alert" : "sheet") + (interface == .dark ? "-dark" : "-light")
                    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
                        _ = window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
                    }
                    try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: shots.appendingPathComponent("ios-x8-\(name).png"))
                }
                host.dismiss(animated: false)
                let gone = Date().addingTimeInterval(3)
                while host.presentedViewController != nil && Date() < gone {
                    RunLoop.current.run(until: Date().addingTimeInterval(0.05))
                }
            }
        }
    }

    /// KHANDAQ (redesign v2): the navigation bar of the kit on the system's bar: Plex title, the words of a text item in
    /// the action colour (ink-3 while it is off), the glyphs and the back chevron in ink-2, a hairline under the bar.
    func testTheNavigationBarTakesTheKitsLook() throws {
        ThemeChrome.applyGlobalAppearance(theme)
        let appearance = ThemeChrome.navigationBarAppearance(theme: theme)
        let title = try XCTUnwrap(appearance.titleTextAttributes[.font] as? UIFont)
        XCTAssertTrue(title.familyName.hasPrefix("IBM Plex Sans"), title.familyName)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for (name, attributes, expected) in [
                ("plain", appearance.buttonAppearance.normal.titleTextAttributes, KQColor.accent),
                ("done", appearance.doneButtonAppearance.normal.titleTextAttributes, KQColor.accent),
                ("plain off", appearance.buttonAppearance.disabled.titleTextAttributes, KQColor.ink3),
            ] {
                let color = try XCTUnwrap(attributes[.foregroundColor] as? UIColor, name)
                XCTAssertEqual(color.resolvedColor(with: traits), expected.resolvedColor(with: traits),
                               "\(name), interface style \(style.rawValue)")
            }
            XCTAssertEqual(appearance.shadowColor?.resolvedColor(with: traits), KQColor.line.resolvedColor(with: traits))
            XCTAssertEqual(UINavigationBar.appearance().tintColor?.resolvedColor(with: traits),
                           KQColor.ink2.resolvedColor(with: traits), "interface style \(style.rawValue)")
        }
        let navigation = UINavigationController(rootViewController: UIViewController())
        ThemeChrome.apply(to: navigation, theme: theme)
        let light = UITraitCollection(userInterfaceStyle: .light)
        XCTAssertEqual(navigation.navigationBar.tintColor.resolvedColor(with: light), ThemeChrome.barTint.resolvedColor(with: light))
        let words = navigation.navigationBar.standardAppearance.buttonAppearance.normal.titleTextAttributes[.foregroundColor] as? UIColor
        XCTAssertEqual(words?.resolvedColor(with: light), KQColor.accent.resolvedColor(with: light))
    }

    /// KHANDAQ (redesign v2, C02 and C03 Select): Delete of the list's Select says its danger in its own words' colour,
    /// over the bar's action colour, and the buttons of a conversation's Select bar keep their own tints, not the link
    /// colour every other button takes.
    func testADeletionInABarIsInDangerAndTheSelectBarKeepsItsTints() throws {
        ThemeChrome.applyGlobalAppearance(theme)
        let item = UIBarButtonItem(title: "Delete", style: .done, target: nil, action: nil)
        ThemeChrome.paintDanger(item, weight: 600)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            for (state, expected) in [(UIControlState.normal, KQColor.danger), (.disabled, KQColor.ink3)] {
                let words = item.titleTextAttributes(for: state)?[NSAttributedStringKey.foregroundColor.rawValue]
                let color = try XCTUnwrap(words as? UIColor)
                XCTAssertEqual(color.resolvedColor(with: traits), expected.resolvedColor(with: traits),
                               "state \(state.rawValue), interface style \(style.rawValue)")
            }
        }
        let type = item.titleTextAttributes(for: .normal)?[NSAttributedStringKey.font.rawValue]
        let font = try XCTUnwrap(type as? UIFont)
        XCTAssertEqual(font, KQFont.unscaled(.body, weight: 600))
        XCTAssertNil(UIButton.appearance(whenContainedInInstancesOf: [ChatSelectBar.self]).tintColor)
        XCTAssertNotNil(UIButton.appearance().tintColor)
    }

    /// KHANDAQ (redesign v2, COORDINATION 13a): the bottom tabs on the system's tab bar: the chosen tab in the action
    /// colour, the others in ink-2, a count on the action colour with its own label colour, light and dark.
    func testTheTabBarTakesTheKitsLook() throws {
        let appearance = ThemeChrome.tabBarAppearance(theme: theme)
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            let layout = appearance.stackedLayoutAppearance
            XCTAssertEqual(layout.selected.iconColor?.resolvedColor(with: traits), KQColor.accent.resolvedColor(with: traits))
            XCTAssertEqual(layout.normal.iconColor?.resolvedColor(with: traits), KQColor.ink2.resolvedColor(with: traits))
            let badge = try XCTUnwrap(layout.normal.badgeBackgroundColor).resolvedColor(with: traits)
            let label = try XCTUnwrap(layout.normal.badgeTextAttributes[.foregroundColor] as? UIColor).resolvedColor(with: traits)
            XCTAssertGreaterThanOrEqual(contrast(badge, label), 4.5, "interface style \(style.rawValue)")
        }
        let tabs = UITabBarController()
        ThemeChrome.apply(to: tabs, theme: theme)
        let light = UITraitCollection(userInterfaceStyle: .light)
        XCTAssertEqual(tabs.tabBar.standardAppearance.stackedLayoutAppearance.selected.iconColor?.resolvedColor(with: light),
                       KQColor.accent.resolvedColor(with: light))
    }

    // MARK: - A person's bars (task 56, APP-15 level 2b)

    /// KHANDAQ (task 56, APP-15 level 2b, design/DESIGN.md "Colours of the whole app"): with a person's bars the header
    /// of a stack of the app's takes their roles on their side, case by case of the vectors: its ground `bar`, which
    /// the status bar stands on too, the hairline under it `bar-line`, the title `bar-ink`, the words of an item
    /// `bar-accent` and a word that is off `bar-ink-2` (a bar has no third ink), the glyphs and the back chevron
    /// `bar-ink-2`, a deletion `bar-danger`; on the other side, with no bars, the theme's ground and title. A stack
    /// themed by hand and one the look of the app reaches alone are drawn the same. From iOS 26 the buttons of a header
    /// stand in the system's glass capsules, which keep their glass: no item gets a ground of its own.
    func testWithBarsTheHeaderTakesTheirRoles() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            let sideTheme = bars.use()
            let ground = sideTheme.colorForType(.NormalBackground), ink = sideTheme.colorForType(.NormalText)
            let themed = KhandaqNavigationController(rootViewController: UIViewController())
            ThemeChrome.apply(to: themed, theme: sideTheme)
            let reached = KhandaqNavigationController(rootViewController: UIViewController())
            let windows = [themed, reached].map { shown($0, style: bars.style) }
            defer {
                close(windows)
            }
            for (stack, navigation) in [("themed", themed), ("reached by the look of the app", reached)] {
                let bar = navigation.navigationBar
                let looks: [(String, UINavigationBarAppearance?)] = [("standard", bar.standardAppearance),
                                                                     ("scroll edge", bar.scrollEdgeAppearance),
                                                                     ("compact", bar.compactAppearance)]
                for (form, look) in looks {
                    let what = "the \(form) look of a stack \(stack)"
                    guard let look = look else {
                        XCTFail("\(bars.name): no \(what)")
                        continue
                    }
                    let title = look.titleTextAttributes[.foregroundColor] as? UIColor
                    bars.expect(look.backgroundColor, is: .bar, "\(what): the ground")
                    bars.expect(look.shadowColor, is: .barLine, "\(what): the hairline")
                    bars.expect(title, is: .barInk, "\(what): the title")
                    for (style, item) in [("plain", look.buttonAppearance), ("done", look.doneButtonAppearance)] {
                        bars.expect(item.normal.titleTextAttributes[.foregroundColor] as? UIColor, is: .barAccent,
                                    "\(what): the words of a \(style) item")
                        bars.expect(item.disabled.titleTextAttributes[.foregroundColor] as? UIColor, is: .barInk2,
                                    "\(what): the words of a \(style) item that is off")
                    }
                    bars.expect(look.backgroundColor, as: ground, on: bars.otherTraits,
                                "\(what): the ground on the other side")
                    bars.expect(title, as: ink, on: bars.otherTraits, "\(what): the title on the other side")
                    for (style, item) in [("plain", look.buttonAppearance), ("done", look.doneButtonAppearance),
                                          ("back", look.backButtonAppearance)] {
                        XCTAssertNil(item.normal.backgroundImage,
                                     "\(bars.name): \(what), \(style): its glass stays the system's")
                    }
                }
                bars.expect(bar.tintColor, is: .barInk2, "the glyphs of a stack \(stack)")
            }
            bars.expect(ThemeChrome.barTint, is: .barInk2, "the tint of the bars")
            bars.expect(KhandaqNavigationBar.appearance().tintColor, is: .barInk2, "the tint of the app's bars")
            let deletion = UIBarButtonItem(title: "Delete", style: .done, target: nil, action: nil)
            ThemeChrome.paintDanger(deletion, weight: 600)
            func words(_ state: UIControlState) -> UIColor? {
                let attributes = deletion.titleTextAttributes(for: state)
                return attributes?[NSAttributedStringKey.foregroundColor.rawValue] as? UIColor
            }
            bars.expect(words(.normal), is: .barDanger, "a deletion")
            bars.expect(words(.disabled), is: .barInk2, "a deletion that is off")
            bars.expect(deletion.tintColor, is: .barDanger, "the tint of a deletion")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): over a person's bars the status bar takes its icons by the bar, whatever the
    /// mode: dark on a light bar, light on a dark bar (the vectors' bar-ink against bar), and stands on the bar (the
    /// list of chats lays it under the status bar); on the other side, with no bars, it is the system's. The screen
    /// whose word counts is the one the system asks, down the children each names: the list of chats under its own top
    /// bar (the bar of its stack hidden), a stack with its bar, the first column of the iPad; a call keeps its own
    /// light icons.
    func testTheStatusBarStandsOnTheSideOfTheBar() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            bars.use()
            XCTAssertEqual(ThemeChrome.statusBarStyle(for: bars.traits), bars.statusBar, bars.name)
            XCTAssertEqual(ThemeChrome.statusBarStyle(for: bars.otherTraits), .default, "\(bars.name), the other side")
        }
        let screens = HeaderScreens()
        defer {
            screens.close()
        }
        for bars in try KQPaletteTests.contrastingBarCases() {
            let sideTheme = bars.use()
            let list = try screens.chatList(theme: sideTheme)
            let chats = KhandaqNavigationController(rootViewController: list)
            let settings = KhandaqNavigationController(rootViewController: UIViewController())
            let tabs = AirTabsController(theme: sideTheme, pages: [.chats: chats, .settings: settings])
            let window = shown(tabs, style: bars.style)
            defer {
                close([window])
            }
            var owner = statusBarOwner(from: tabs)
            XCTAssertTrue(owner === list,
                          "\(bars.name): \(type(of: owner)) says what the status bar is, not the list of chats")
            XCTAssertEqual(owner.preferredStatusBarStyle, bars.statusBar, "\(bars.name): over the list of chats")
            let under = CGPoint(x: 2, y: max(1, list.view.safeAreaInsets.top / 2))
            bars.expect(shown: KQBarCase.shown(list.view, at: under), is: .bar, "the ground under the status bar")

            tabs.bringToFront(.settings)
            settle(window)
            owner = statusBarOwner(from: tabs)
            XCTAssertTrue(owner === settings,
                          "\(bars.name): \(type(of: owner)) says what the status bar is, not the stack")
            XCTAssertEqual(owner.preferredStatusBarStyle, bars.statusBar, "\(bars.name): over a stack with its bar")
            window.overrideUserInterfaceStyle = bars.otherStyle
            settle(window)
            XCTAssertEqual(statusBarOwner(from: tabs).preferredStatusBarStyle, .default, "\(bars.name): the other side")

            let primary = KhandaqNavigationController(rootViewController: UIViewController())
            let split = KhandaqSplitViewController()
            split.viewControllers = [primary]
            let ipad = shown(split, style: bars.style)
            defer {
                close([ipad])
            }
            owner = statusBarOwner(from: split)
            XCTAssertTrue(owner === primary,
                          "\(bars.name): \(type(of: owner)) says what the status bar is, not the first column")
            XCTAssertEqual(owner.preferredStatusBarStyle, bars.statusBar,
                           "\(bars.name): over the first column of the iPad")
        }
        let caller = CallIncomingController(theme: ThemeAppearance.resolvedTheme(), callerName: "Caller")
        let call = CallScreenNavigationController(callScreen: caller)
        XCTAssertEqual(statusBarOwner(from: call).preferredStatusBarStyle, .lightContent, "a call")
    }

    /// KHANDAQ (task 56, APP-15 level 2b): beside a person's bars a navigation bar that is not the app's own (the
    /// system's screens: QuickLook, the pickers, Mail) keeps the theme: its ground and its title, the words in the
    /// action colour, the hairline `line`, the glyphs in ink-2, whether the look of the app reaches it alone or it is
    /// themed by hand.
    func testTheSystemsBarsKeepTheThemeBesideTheBars() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.contrastingBarCases() {
            let sideTheme = bars.use()
            let reached = UINavigationController(rootViewController: UIViewController())
            let themed = UINavigationController(rootViewController: UIViewController())
            ThemeChrome.apply(to: themed, theme: sideTheme)
            let windows = [reached, themed].map { shown($0, style: bars.style) }
            defer {
                close(windows)
            }
            for (stack, navigation) in [("reached by the look of the app", reached), ("themed", themed)] {
                let bar = navigation.navigationBar
                let look = bar.standardAppearance
                let what = "a stack of the system's \(stack)"
                bars.expect(look.backgroundColor, as: sideTheme.colorForType(.NormalBackground), on: bars.traits,
                            "\(what): the ground")
                bars.expect(look.titleTextAttributes[.foregroundColor] as? UIColor,
                            as: sideTheme.colorForType(.NormalText), on: bars.traits, "\(what): the title")
                bars.expect(look.buttonAppearance.normal.titleTextAttributes[.foregroundColor] as? UIColor,
                            as: KQColor.accent, on: bars.traits, "\(what): the words of an item")
                bars.expect(look.shadowColor, as: KQColor.line, on: bars.traits, "\(what): the hairline")
                bars.expect(bar.tintColor, as: KQColor.ink2, on: bars.traits, "\(what): the glyphs")
            }
            bars.expect(UINavigationBar.appearance().tintColor, as: KQColor.ink2, on: bars.traits,
                        "the tint of the system's bars")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): without bars (an authored theme on its black side, a person's screens alone)
    /// the header of a stack of the app's stays as the theme draws it: its ground and its title, the words in the
    /// action colour, a word that is off in ink-3, the glyphs in ink-2 (the very colour of the theme), the hairline
    /// `line`; the status bar is the system's, by the mode.
    func testWithoutBarsTheHeaderAndTheStatusBarStayAsBefore() throws {
        defer {
            KQBarCase.restore()
        }
        let palettes = [KQPalette(theme: "emerald", black: true),
                        KQPalette(base: "air", black: false, light: KQSeeds(screens: 0xFFF4E0FF), dark: KQSeeds())]
        for (index, palette) in palettes.enumerated() {
            for style in [UIUserInterfaceStyle.light, .dark] {
                let sideTheme = KQBarCase.use(palette, dark: style == .dark)
                let traits = UITraitCollection(userInterfaceStyle: style)
                let name = "palette \(index + 1), interface style \(style.rawValue)"
                let themed = KhandaqNavigationController(rootViewController: UIViewController())
                ThemeChrome.apply(to: themed, theme: sideTheme)
                let reached = KhandaqNavigationController(rootViewController: UIViewController())
                let windows = [themed, reached].map { shown($0, style: style) }
                defer {
                    close(windows)
                }
                func same(_ colour: UIColor?, _ wanted: UIColor, _ what: String) {
                    XCTAssertEqual(colour?.resolvedColor(with: traits), wanted.resolvedColor(with: traits),
                                   "\(name): \(what)")
                }
                for (stack, navigation) in [("themed", themed), ("reached by the look of the app", reached)] {
                    let look = navigation.navigationBar.standardAppearance
                    same(look.backgroundColor, sideTheme.colorForType(.NormalBackground), "\(stack): the ground")
                    same(look.shadowColor, KQColor.line, "\(stack): the hairline")
                    same(look.titleTextAttributes[.foregroundColor] as? UIColor, sideTheme.colorForType(.NormalText),
                         "\(stack): the title")
                    same(look.buttonAppearance.normal.titleTextAttributes[.foregroundColor] as? UIColor, KQColor.accent,
                         "\(stack): the words of an item")
                    same(look.buttonAppearance.disabled.titleTextAttributes[.foregroundColor] as? UIColor, KQColor.ink3,
                         "\(stack): the words of an item that is off")
                    same(navigation.navigationBar.tintColor, KQColor.ink2, "\(stack): the glyphs")
                    XCTAssertEqual(navigation.preferredStatusBarStyle, .default, "\(name): over a stack \(stack)")
                }
                XCTAssertTrue(ThemeChrome.barTint === KQColor.ink2, "\(name): the tint of the bars is not ink-2 itself")
                XCTAssertEqual(ThemeChrome.statusBarStyle(for: traits), .default, name)
            }
        }
    }

    /// KHANDAQ (redesign v2): a page of sections pushed over another stands its title at the leading side of the bar,
    /// next to the back chevron, left to right and right to left (the in-app language turns the views with
    /// semanticContentAttribute and, from iOS 17, the window's direction); a page with its own leading item (Cancel)
    /// keeps the system's centred title. KHANDAQ (iOS 27, 20.12.2026, main): in a stack of the app's, its way back the
    /// kit's back item (StackBack), and measured from that item: the bar of iOS 27 stands it on a plate of 44 from 16,
    /// so words that started within 72 of the edge on iOS 26 start at 72 there, by the chevron all the same.
    func testAPageOfSectionsTitlesItsBarAtTheLeadingSide() throws {
        for rightToLeft in [false, true] {
            let (window, navigation, page) = pushedPage(title: "Notifications", rightToLeft: rightToLeft)
            let bar = navigation.navigationBar
            let label = try XCTUnwrap(allViews(in: bar).first { $0.accessibilityIdentifier == AirBarTitle.identifier }
                                      as? UILabel, "right to left: \(rightToLeft)")
            let words = label.convert(label.bounds, to: bar)
            XCTAssertEqual(label.text, "Notifications")
            XCTAssertGreaterThan(words.width, KQSpace.x48, "right to left: \(rightToLeft)")
            let back = try XCTUnwrap(page.navigationItem.leftBarButtonItems?.first(where: StackBack.isStackBack),
                                     "no way back on the page, right to left: \(rightToLeft)")
            try assertWordsStartByTheWayBack(words, back: back, on: bar, rightToLeft: rightToLeft,
                                             "right to left: \(rightToLeft)")
            XCTAssertGreaterThan(abs(words.midX - bar.bounds.midX), KQSpace.x24, "the words are not centred")
            XCTAssertTrue(page.navigationItem.titleView === page.barTitle)
            withExtendedLifetime(window) {}
        }

        let (window, _, page) = pushedPage(title: "New group", rightToLeft: false) {
            $0.navigationItem.leftBarButtonItem = UIBarButtonItem(title: "Cancel", style: .plain, target: nil,
                                                                 action: nil)
        }
        XCTAssertNil(page.navigationItem.titleView, "a page with its own leading item keeps the system's title")
        withExtendedLifetime(window) {}
    }

    /// KHANDAQ (iOS 26 and 27, 19.12.2026, redesign registry ios-C06): a title of the bar is as tall as its lines, its
    /// words inside it, one header for VoiceOver. A title view with no height stood 0 points tall in the bar with its
    /// words drawn outside it, and VoiceOver and the UI tests' tree skipped it and its words (a probe of twelve kinds of
    /// title on 26.5 and 27.2): only the bar's buttons were heard.
    func testTheBarsTitlesAreAsTallAsTheirLinesAndOneHeaderEach() throws {
        let (window, navigation, page) = pushedPage(title: "Notifications", rightToLeft: false)
        let title = page.barTitle
        XCTAssertTrue(title.isDescendant(of: navigation.navigationBar))
        XCTAssertGreaterThanOrEqual(title.bounds.height, ceil(try XCTUnwrap(title.label.font).lineHeight) - 0.5,
                                    "the title stands in the bar 0 points tall")
        XCTAssertGreaterThan(title.label.frame.minY, -0.5, "the words stand outside the title")
        XCTAssertLessThan(title.label.frame.maxY, title.bounds.height + 0.5, "the words stand outside the title")
        XCTAssertTrue(title.label.isAccessibilityElement)
        XCTAssertTrue(title.label.accessibilityTraits & UIAccessibilityTraitHeader != 0)
        withExtendedLifetime(window) {}

        let lines = ChatGalleryTitleView()
        lines.title.text = "Members"
        lines.subtitle.text = "9 members, 4 online"
        let (twoWindow, twoNavigation, _) = pushedPage(title: "Members", rightToLeft: false) {
            $0.navigationItem.titleView = lines
        }
        XCTAssertTrue(lines.isDescendant(of: twoNavigation.navigationBar))
        let twoLines = BarTitleHeight.of(fonts: [try XCTUnwrap(lines.title.font), try XCTUnwrap(lines.subtitle.font)])
        XCTAssertGreaterThanOrEqual(lines.bounds.height, twoLines - 0.5,
                                    "the two lines stand in the bar 0 points tall")
        let words = lines.subtitle.convert(lines.subtitle.bounds, to: lines)
        XCTAssertLessThan(words.maxY, lines.bounds.height + 0.5, "the second line stands outside the title")
        XCTAssertGreaterThan(lines.title.convert(lines.title.bounds, to: lines).minY, -0.5)
        XCTAssertTrue(lines.isAccessibilityElement)
        XCTAssertTrue(lines.accessibilityTraits & UIAccessibilityTraitHeader != 0)
        XCTAssertEqual(lines.accessibilityLabel, "Members, 9 members, 4 online")
        XCTAssertEqual(lines.accessibilityIdentifier, AirBarTitle.identifier)
        withExtendedLifetime(twoWindow) {}
    }

    /// The words of a bar's title start by its way back `back`, at the leading side of the bar: no further from the
    /// item's target than the gap the bar keeps after a leading item (AirTitleRoom.barGap), and not under it. The target
    /// is the item's frame, 44 wide at least: the bar of iOS 27 stands the item's button of 36 on a plate of 44.
    private func assertWordsStartByTheWayBack(_ words: CGRect, back: UIBarButtonItem, on bar: UINavigationBar,
                                              rightToLeft: Bool, _ context: String, file: StaticString = #filePath,
                                              line: UInt = #line) throws {
        guard #available(iOS 17.0, *) else {
            return
        }
        let item = try XCTUnwrap(back.frame(in: bar), "the way back is not on the bar, \(context)", file: file, line: line)
        let chevron = item.insetBy(dx: Swift.min(0, (item.width - KQSize.targetIos) / 2), dy: 0)
        let said = "\(context), the words \(words)"
        if rightToLeft {
            XCTAssertGreaterThan(chevron.maxX, bar.bounds.maxX - KQSpace.x64, "the way back is not at the right, \(said)",
                                 file: file, line: line)
            XCTAssertGreaterThanOrEqual(words.maxX, chevron.minX - AirTitleRoom.barGap - 0.5,
                                        "the words start away from the chevron \(chevron), \(said)", file: file, line: line)
            XCTAssertLessThanOrEqual(words.maxX, chevron.minX + 0.5, "the words stand under the chevron \(chevron), \(said)",
                                     file: file, line: line)
        }
        else {
            XCTAssertLessThan(chevron.minX, bar.bounds.minX + KQSpace.x64, "the way back is not at the left, \(said)",
                              file: file, line: line)
            XCTAssertLessThanOrEqual(words.minX, chevron.maxX + AirTitleRoom.barGap + 0.5,
                                     "the words start away from the chevron \(chevron), \(said)", file: file, line: line)
            XCTAssertGreaterThanOrEqual(words.minX, chevron.maxX - 0.5, "the words stand under the chevron \(chevron), \(said)",
                                        file: file, line: line)
        }
    }

    /// `page` pushed over a page "Settings" in a stack of the app's (KhandaqNavigationController: the kit's bar and its
    /// back item), in a window of its own turned as `rightToLeft` says.
    private func pushedPage(title: String, rightToLeft: Bool, prepare: (AirScrollController) -> Void = { _ in })
        -> (UIWindow, UINavigationController, AirScrollController) {
        let window = makeWindow()
        if #available(iOS 17.0, *) {
            window.traitOverrides.layoutDirection = rightToLeft ? .rightToLeft : .leftToRight
        }
        let root = UIViewController()
        root.title = "Settings"
        let navigation = KhandaqNavigationController(rootViewController: root)
        ThemeChrome.apply(to: navigation, theme: theme)
        window.rootViewController = navigation
        window.isHidden = false
        let page = AirScrollController()
        page.title = title
        page.loadViewIfNeeded()
        prepare(page)
        navigation.pushViewController(page, animated: false)
        for _ in 0..<2 {
            if rightToLeft {
                navigation.view.forceRightToLeft()
            }
            navigation.view.setNeedsLayout()
            navigation.view.layoutIfNeeded()
            navigation.navigationBar.setNeedsLayout()
            navigation.navigationBar.layoutIfNeeded()
        }
        return (window, navigation, page)
    }

    /// KHANDAQ (18.12.2026): the contact profile, the page over a conversation that takes the conversation's bar
    /// (AirDossierView.takeBar), opened and closed five times in one process, left to right and right to left. Its
    /// title asks the bar for no more than the bar's width (not UILayoutFittingExpandedSize), stands in the bar and
    /// leaves the buttons their width, and the bar's layout settles: UIKit breaks constraints inside the bar's buttons
    /// on the first layout pass after the bar's items change (32 on opening, 4 to 16 on closing, in the window of
    /// 18.12.2026 04:21), none on the passes after it, and no more from one opening to the next: no layout loop.
    /// KHANDAQ (iOS 27, 20.12.2026, main): in a stack of the app's, as the app shows a conversation: the system's back
    /// button hidden (KhandaqNavigationBar), the conversation's title drawing its way back, and the profile's own way
    /// back the only one on its bar, its title's words by it. A plain stack kept the system's back button beside the
    /// profile's on iOS 27, two plates of glass, and the words stood in the middle of the bar (window ihib, 20.12.2026).
    func testTheContactProfileOpensAndClosesOverAConversationBreakingNoConstraint() throws {
        try BrokenConstraintsLog.assertItSeesAConstraintBrokenOnPurpose()
        let start = Date()
        let initials = AirInitials.from("QA Contact")
        let content = AirDossierContent(name: "QA Contact", statusMessage: "Back in the evening",
                                        tile: .person(initials: initials, tone: 0), photo: nil, initials: initials,
                                        link: .direct, linkText: String(localized: "air_dossier_link_direct"),
                                        notifications: String(localized: "air_dossier_push_off"),
                                        notifyValue: String(localized: "chat_notify_value_on"),
                                        verification: String(localized: "air_dossier_not_verified"),
                                        isVerified: false, key: String(repeating: "A", count: 64))
        for rightToLeft in [false, true] {
            let window = makeWindow()
            if #available(iOS 17.0, *) {
                window.traitOverrides.layoutDirection = rightToLeft ? .rightToLeft : .leftToRight
            }
            let root = UIViewController()
            root.title = "Chats"
            let navigation = KhandaqNavigationController(rootViewController: root)
            ThemeChrome.apply(to: navigation, theme: theme)
            window.rootViewController = navigation
            window.isHidden = false
            // A conversation's bar as ChatPrivateController.installTitleLeftItem makes it: its title at the leading
            // side, drawing the way back itself (DrawsStackBack), its own item at the trailing one.
            let conversation = UIViewController()
            let chatTitleView = ChatPrivateTitleView()
            chatTitleView.configure(name: "QA Contact", style: .person(initials: initials, tone: 0), photo: nil)
            let chatTitle = chatTitleView.makeBarItem()
            let search = UIBarButtonItem(barButtonSystemItem: .search, target: nil, action: nil)
            conversation.navigationItem.leftItemsSupplementBackButton = true
            conversation.navigationItem.drawsOwnBack = true
            conversation.navigationItem.leftBarButtonItems = [chatTitle]
            conversation.navigationItem.rightBarButtonItems = [search]
            navigation.pushViewController(conversation, animated: false)
            settle(navigation, rightToLeft: rightToLeft)
            let bar = navigation.navigationBar
            var openings: [Int] = []
            var closings: [Int] = []
            for round in 1...5 {
                let context = "right to left: \(rightToLeft), round \(round)"
                // As the conversation opens it (ChatPrivateController.openDossier).
                let dossier = AirDossierView()
                dossier.configure(content)
                dossier.translatesAutoresizingMaskIntoConstraints = false
                conversation.view.addSubview(dossier)
                NSLayoutConstraint.activate([
                    dossier.topAnchor.constraint(equalTo: conversation.view.safeAreaLayoutGuide.topAnchor),
                    dossier.leadingAnchor.constraint(equalTo: conversation.view.leadingAnchor),
                    dossier.trailingAnchor.constraint(equalTo: conversation.view.trailingAnchor),
                    dossier.bottomAnchor.constraint(equalTo: conversation.view.bottomAnchor),
                ])
                conversation.view.layoutIfNeeded()
                let beforeOpening = try BrokenConstraintsLog.count(since: start)
                dossier.takeBar(of: conversation.navigationItem)
                dossier.open()
                settle(navigation, rightToLeft: rightToLeft)
                openings.append(try BrokenConstraintsLog.count(since: start) - beforeOpening)
                try assertTheBarSettles(navigation, rightToLeft: rightToLeft, since: start, "opened, \(context)")

                let title = try XCTUnwrap(conversation.navigationItem.titleView as? AirBarTitle, context)
                XCTAssertLessThanOrEqual(title.intrinsicContentSize.width, ceil(bar.bounds.width), context)
                let place = title.convert(title.bounds, to: bar)
                XCTAssertGreaterThanOrEqual(place.minX, bar.bounds.minX - 1, context)
                XCTAssertLessThanOrEqual(place.maxX, bar.bounds.maxX + 1, context)
                let words = title.label.convert(title.label.bounds, to: bar)
                XCTAssertGreaterThan(words.width, KQSpace.x48, "the words have no room, \(context)")
                XCTAssertGreaterThan(abs(words.midX - bar.bounds.midX), KQSpace.x24,
                                     "the words are centred, \(context)")
                let leading = conversation.navigationItem.leftBarButtonItems ?? []
                XCTAssertEqual(leading.map { $0.accessibilityIdentifier ?? "" }, ["air.chat.dossier.close"],
                               "the profile's way back is not the only leading item, \(context)")
                XCTAssertTrue(conversation.navigationItem.hidesBackButton, "the system's back button stands beside it, \(context)")
                if let back = leading.first {
                    try assertWordsStartByTheWayBack(words, back: back, on: bar, rightToLeft: rightToLeft, context)
                }
                assertItemsKeepTheirWidth(in: bar, context)

                let beforeClosing = try BrokenConstraintsLog.count(since: start)
                var closed = false
                dossier.close {
                    dossier.removeFromSuperview()
                    closed = true
                }
                let until = Date(timeIntervalSinceNow: 2)
                while !closed && Date() < until {
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
                }
                XCTAssertTrue(closed, "the page did not close, \(context)")
                settle(navigation, rightToLeft: rightToLeft)
                closings.append(try BrokenConstraintsLog.count(since: start) - beforeClosing)
                try assertTheBarSettles(navigation, rightToLeft: rightToLeft, since: start, "closed, \(context)")
                XCTAssertTrue(conversation.navigationItem.leftBarButtonItems?.first === chatTitle, context)
                XCTAssertNil(conversation.navigationItem.titleView, context)
            }
            // No more broken from one opening or closing to the next.
            for (kind, counts) in [("opening", openings), ("closing", closings)] {
                let first = counts.first ?? 0
                XCTAssertLessThanOrEqual(counts.max() ?? 0, first + 2,
                                         "the constraints broken by each \(kind) grow: \(counts), right to left: "
                                             + "\(rightToLeft)")
            }
            window.isHidden = true
            window.rootViewController = nil
        }
    }

    /// Two more layout passes of the stack and its bar break no constraint: the layout has settled.
    private func assertTheBarSettles(_ navigation: UINavigationController, rightToLeft: Bool, since start: Date,
                                     _ context: String, file: StaticString = #filePath, line: UInt = #line) throws {
        let settled = try BrokenConstraintsLog.count(since: start)
        let mark = Date()
        settle(navigation, rightToLeft: rightToLeft)
        let more = try BrokenConstraintsLog.count(since: start) - settled
        let words = try BrokenConstraintsLog.messages(since: mark).prefix(3).joined(separator: "\n\n")
        XCTAssertEqual(more, 0, "the bar's layout does not settle, \(context): \(words.prefix(4000))", file: file,
                       line: line)
    }

    /// The buttons a bar shows are no narrower than they ask to be: the title took no room of theirs.
    private func assertItemsKeepTheirWidth(in bar: UINavigationBar, _ context: String,
                                           file: StaticString = #filePath, line: UInt = #line) {
        let shown = allViews(in: bar).filter { view in
            view is UIControl && !(view is AirBarTitle) && view.window != nil && view.alpha > 0.01
                && !sequence(first: view, next: { $0.superview }).contains { $0.isHidden }
        }
        XCTAssertFalse(shown.isEmpty, "the bar shows no button, \(context)", file: file, line: line)
        for view in shown {
            let asked = view.intrinsicContentSize.width
            guard asked != UIViewNoIntrinsicMetric, asked > 0 else {
                continue
            }
            XCTAssertGreaterThanOrEqual(view.bounds.width + 1, asked,
                                        "\(type(of: view)) \(view.accessibilityLabel ?? "") is squeezed, \(context)",
                                        file: file, line: line)
        }
    }

    /// Lays the stack and its bar out, turned right to left as the in-app language turns them.
    private func settle(_ navigation: UINavigationController, rightToLeft: Bool) {
        for _ in 0..<2 {
            if rightToLeft {
                navigation.view.forceRightToLeft()
            }
            navigation.view.setNeedsLayout()
            navigation.view.layoutIfNeeded()
            navigation.navigationBar.setNeedsLayout()
            navigation.navigationBar.layoutIfNeeded()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    /// KHANDAQ (task 18, I3; DESIGN-spaces.md 7.1): the lock shows nothing of the open profile, its theme included.
    /// Whatever the profile chose, the lock window follows the phone's own light or dark, in the default palette.
    func testTheLockFollowsThePhoneWhateverTheOpenProfileChose() throws {
        let (realmManager, _) = try profileWithAGroup()
        var stored: String?
        ThemeAppearance.startNewProfile { stored = $0 }
        ThemeAppearance.openProfile(stored: stored, before: .system) { stored = $0 }
        defer {
            ThemeAppearance.closeProfile()
        }

        for chosen in [ThemePreference.light, .dark] {
            ThemeAppearance.choose(chosen)
            let lock = PinAuthorizationCoordinator(submanagerObjects: OCTSubmanagerObjectsMock(realm: realmManager.realm),
                                                   lockOnStartup: false)
            XCTAssertEqual(lock.window.overrideUserInterfaceStyle, .unspecified, "the profile chose \(chosen)")
            for style in [UIUserInterfaceStyle.light, .dark] {
                let ground = try XCTUnwrap(lock.window.backgroundColor)
                    .resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
                XCTAssertEqual(ground, try defaultGround(dark: style == .dark),
                               "the profile chose \(chosen), the phone is \(style.rawValue)")
            }
        }
    }

    /// The cover the lock puts over the app (the app switcher's picture) takes the traits of the window it is drawn in,
    /// the lock's, which follows the phone: the profile's choice does not reach it.
    func testTheCoverOfTheLockFollowsThePhoneWhateverTheOpenProfileChose() throws {
        var stored: String?
        ThemeAppearance.startNewProfile { stored = $0 }
        ThemeAppearance.openProfile(stored: stored, before: .system) { stored = $0 }
        defer {
            ThemeAppearance.closeProfile()
        }
        ThemeAppearance.choose(.dark)

        let storyboard = UIStoryboard(name: "LaunchPlaceholderBoard", bundle: Bundle.main)
        let cover = try XCTUnwrap(storyboard.instantiateViewController(withIdentifier: "LaunchPlaceholderController")
            as? LaunchPlaceholderController)
        cover.loadViewIfNeeded()
        for style in [UIUserInterfaceStyle.light, .dark] {
            let ground = try XCTUnwrap(cover.view.backgroundColor)
                .resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
            // KHANDAQ (launch, 18.12.2026): the kit's bg of the default palette, as the launch screen's.
            let launch = try XCTUnwrap(UIColor(named: "LaunchBackground"))
                .resolvedColor(with: UITraitCollection(userInterfaceStyle: style))
            var got: (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
            var wanted: (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
            XCTAssertTrue(ground.getRed(&got.0, green: &got.1, blue: &got.2, alpha: &got.3))
            XCTAssertTrue(launch.getRed(&wanted.0, green: &wanted.1, blue: &wanted.2, alpha: &wanted.3))
            for (one, other) in [(got.0, wanted.0), (got.1, wanted.1), (got.2, wanted.2)] {
                XCTAssertEqual(one, other, accuracy: 1.5 / 255, "the phone is \(style.rawValue)")
            }
        }
    }

    /// The ground of the default palette, light or dark, read from its file.
    private func defaultGround(dark: Bool) throws -> UIColor {
        let path = try XCTUnwrap(Bundle.main.path(forResource: dark ? "dark-theme" : "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8)).colorForType(.NormalBackground)
    }

    /// The contrast ratio of WCAG 2, the one design/system/build.py checks the tokens with.
    private func contrast(_ first: UIColor, _ second: UIColor) -> CGFloat {
        let lighter = max(luminance(first), luminance(second))
        let darker = min(luminance(first), luminance(second))
        return (lighter + 0.05) / (darker + 0.05)
    }

    private func luminance(_ color: UIColor) -> CGFloat {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)

        func linear(_ value: CGFloat) -> CGFloat {
            return value <= 0.03928 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
    }

    /// `controller` the root of a window of the app's scene of `style`, there and settled; the window is the test's to
    /// hide.
    private func shown(_ controller: UIViewController, style: UIUserInterfaceStyle) -> UIWindow {
        let window = makeWindow()
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        settle(window)
        return window
    }

    /// The screens of the window come in and the traits of the window are passed down to its controllers and views,
    /// and the views laid out, as a turn of the run loop does.
    private func settle(_ window: UIWindow) {
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        if #available(iOS 17.0, *) {
            window.updateTraitsIfNeeded()
            var controllers: [UIViewController] = window.rootViewController.map { [$0] } ?? []
            while let controller = controllers.popLast() {
                controller.updateTraitsIfNeeded()
                controllers.append(contentsOf: controller.childViewControllers)
            }
            var views: [UIView] = [window]
            while let view = views.popLast() {
                view.updateTraitsIfNeeded()
                views.append(contentsOf: view.subviews)
            }
        }
        window.setNeedsLayout()
        window.layoutIfNeeded()
    }

    /// Hides the windows of a test and lets their screens go.
    private func close(_ windows: [UIWindow]) {
        for window in windows {
            window.isHidden = true
            window.rootViewController = nil
        }
    }

    /// The controller whose status bar the system takes from `root`: down the children each names
    /// (childViewControllerForStatusBarStyle), as UIKit walks them; at most eight steps.
    private func statusBarOwner(from root: UIViewController) -> UIViewController {
        var owner = root
        for _ in 0..<8 {
            guard let child = owner.childViewControllerForStatusBarStyle else {
                break
            }
            owner = child
        }
        return owner
    }

    private func makeWindow() -> UIWindow {
        let frame = CGRect(x: 0, y: 0, width: 402, height: 874)
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else {
            return UIWindow(frame: frame)
        }

        let window = UIWindow(windowScene: scene)
        window.frame = frame
        return window
    }

    private func allViews(in view: UIView) -> [UIView] {
        return [view] + view.subviews.flatMap { allViews(in: $0) }
    }

    /// A profile of the test's own with a group in it, made from the app's classes: this bundle has copies of its own,
    /// which do not mix with them.
    private func profileWithAGroup() throws -> (OCTRealmManager, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("theme-chrome-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        realmManager.add(chat)
        return (realmManager, chat)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// KHANDAQ (18.12.2026): the constraints UIKit broke in this process, each as UIKit is about to break it: the layout
/// engine asks the view it lays out (-[UIView engine:willBreakConstraint:dueToMutuallyExclusiveConstraints:]), which
/// logs "Unable to simultaneously satisfy constraints" (UIViewAlertForUnsatisfiableConstraints). The tests watch that
/// call from their first question on and pass it on unchanged; the process's own log (OSLogStore) did not show the
/// message to the tests on the iOS 26 simulator.
enum BrokenConstraintsLog {
    private static var watching = false
    private static var broken: [(date: Date, words: String)] = []
    /// Every break seen; the first 200 are described in `broken`.
    private static var dates: [Date] = []

    /// How many constraints were broken since `start`.
    static func count(since start: Date) throws -> Int {
        try watch()
        return dates.filter { $0 >= start }.count
    }

    /// The constraints broken since `start`: the one broken and those it could not stand with.
    static func messages(since start: Date) throws -> [String] {
        try watch()
        return broken.filter { $0.date >= start }.map { $0.words }
    }

    /// A width asked to be 10 and 20 at once is broken and seen: a count of 0 after it says something.
    static func assertItSeesAConstraintBrokenOnPurpose(file: StaticString = #filePath, line: UInt = #line) throws {
        try watch()
        let start = Date()
        let holder = UIView(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        let probe = UIView()
        probe.translatesAutoresizingMaskIntoConstraints = false
        holder.addSubview(probe)
        let both = [probe.widthAnchor.constraint(equalToConstant: 10),
                    probe.widthAnchor.constraint(equalToConstant: 20)]
        NSLayoutConstraint.activate(both)
        holder.layoutIfNeeded()
        NSLayoutConstraint.deactivate(both)
        probe.removeFromSuperview()
        XCTAssertGreaterThan(try count(since: start), 0, "no constraint broken on purpose was seen", file: file,
                             line: line)
    }

    private static func watch() throws {
        guard !watching else {
            return
        }
        let selector = NSSelectorFromString("engine:willBreakConstraint:dueToMutuallyExclusiveConstraints:")
        let method = try XCTUnwrap(class_getInstanceMethod(UIView.self, selector),
                                   "UIView has no engine:willBreakConstraint:dueToMutuallyExclusiveConstraints: here")
        typealias Break = @convention(c) (AnyObject, Selector, AnyObject, AnyObject, AnyObject) -> Void
        let original = unsafeBitCast(method_getImplementation(method), to: Break.self)
        let watcher: @convention(block) (AnyObject, AnyObject, AnyObject, AnyObject) -> Void = {
            view, engine, constraint, against in
            dates.append(Date())
            if broken.count < 200 {
                broken.append((Date(), "\(describe(constraint)) in \(type(of: view)), against \(against)"))
            }
            original(view, selector, engine, constraint, against)
        }
        method_setImplementation(method, imp_implementationWithBlock(watcher))
        watching = true
    }

    /// A constraint with the state of the views it holds: hidden (by itself or a view around it), alpha and width.
    private static func describe(_ constraint: AnyObject) -> String {
        guard let constraint = constraint as? NSLayoutConstraint else {
            return "\(constraint)"
        }
        let items = [constraint.firstItem, constraint.secondItem].compactMap { $0 as? UIView }.map { view -> String in
            let hidden = sequence(first: view, next: { $0.superview }).contains { $0.isHidden }
            return "\(type(of: view)) label \(view.accessibilityLabel ?? "-") hidden \(hidden) alpha \(view.alpha) "
                + "width \(view.bounds.width)"
        }
        return "\(constraint) [\(items.joined(separator: "; "))]"
    }
}
