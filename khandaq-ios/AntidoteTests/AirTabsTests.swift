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

    /// KHANDAQ (APP-15 iOS level 2a, 29.12.2026): in a dark window the bar shows the dark side, though it was made
    /// and coloured outside any window, with a theme of the light side: its own ground and its hairline as their
    /// layers hold them, and the ground the screen shows at the start of the first tab, where no glyph and no name is
    /// drawn, as the bar's layers render it. A colour a view holds, resolved by the test, would pass either way. The
    /// point read is first found on the ground alone, so a change of the layout fails by its own words.
    func testTheBarShowsTheDarkSideInADarkWindow() {
        let (tabs, window) = shown(style: .dark)
        defer {
            window.isHidden = true
        }
        guard AirTabsTests.groundPointIsClear(in: tabs.bar) else {
            return
        }
        let dark = UITraitCollection(userInterfaceStyle: .dark)
        let ground = AirTabsTests.drawn(KQColor.surface.resolvedColor(with: dark).cgColor)
        XCTAssertEqual(AirTabsTests.drawn(tabs.bar.layer.backgroundColor), ground,
                       "the bar's own ground; its colour: \(AirTabsTests.sides(tabs.bar.backgroundColor))")
        XCTAssertEqual(AirTabsTests.drawn(tabs.bar.rule.layer.backgroundColor),
                       AirTabsTests.drawn(KQColor.line.resolvedColor(with: dark).cgColor), "the hairline over the bar")
        XCTAssertEqual(AirTabsTests.shownColour(of: tabs.bar, at: AirTabsTests.groundPoint), ground,
                       "the ground the bar shows; grounds inside it: \(AirTabsTests.grounds(in: tabs.bar))")
    }

    /// The bar follows the mode of the window it is shown in, changed from light to dark, as the system changes it
    /// while the app is open: the same three colours after the change.
    func testTheBarFollowsTheModeFromLightToDark() {
        let (tabs, window) = shown(style: .light)
        defer {
            window.isHidden = true
        }
        guard AirTabsTests.groundPointIsClear(in: tabs.bar) else {
            return
        }
        let light = UITraitCollection(userInterfaceStyle: .light)
        let dark = UITraitCollection(userInterfaceStyle: .dark)
        XCTAssertEqual(AirTabsTests.shownColour(of: tabs.bar, at: AirTabsTests.groundPoint),
                       AirTabsTests.drawn(KQColor.surface.resolvedColor(with: light).cgColor),
                       "the ground the bar shows, light")
        window.overrideUserInterfaceStyle = .dark
        AirTabsTests.settle(tabs)
        let ground = AirTabsTests.drawn(KQColor.surface.resolvedColor(with: dark).cgColor)
        let colour = AirTabsTests.sides(tabs.bar.backgroundColor)
        XCTAssertEqual(AirTabsTests.drawn(tabs.bar.layer.backgroundColor), ground,
                       "the bar's own ground after the change; its colour: \(colour)")
        XCTAssertEqual(AirTabsTests.drawn(tabs.bar.rule.layer.backgroundColor),
                       AirTabsTests.drawn(KQColor.line.resolvedColor(with: dark).cgColor),
                       "the hairline after the change")
        let inside = AirTabsTests.grounds(in: tabs.bar)
        XCTAssertEqual(AirTabsTests.shownColour(of: tabs.bar, at: AirTabsTests.groundPoint), ground,
                       "the ground the bar shows after the change; grounds inside it: \(inside)")
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): with a person's bars the bar of
    /// the tabs takes their roles on each side, as Android's AirTabBar does: its ground `bar`, as its layers render
    /// it in a window of that side, the hairline over it `bar-line`, the tabs `bar-ink-2`, the chosen one
    /// `bar-accent`, the dot of a mark `bar-ink`. A dark bar on the light side and a light one on the dark side.
    func testWithBarsTheBarTakesTheirRoles() {
        KQPalette.current = KQPaletteTests.withBars(light: 0x1C252FFF, dark: 0xFFFFFFFF)
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        for style in [UIUserInterfaceStyle.light, .dark] {
            let (tabs, window) = shown(style: style)
            defer {
                window.isHidden = true
            }
            tabs.markSettings(true, words: nil)
            guard AirTabsTests.groundPointIsClear(in: tabs.bar) else {
                continue
            }
            let isDark = style == .dark
            let traits = UITraitCollection(userInterfaceStyle: style)
            let side = isDark ? "dark" : "light"
            func role(_ name: KQBarRole) -> String {
                return AirTabsTests.drawn(KQPalette.current.bar(name, dark: isDark).map { KQColor.rgba($0).cgColor })
            }
            func held(_ colour: UIColor?) -> String {
                return AirTabsTests.drawn(colour?.resolvedColor(with: traits).cgColor)
            }
            XCTAssertEqual(AirTabsTests.drawn(tabs.bar.layer.backgroundColor), role(.bar),
                           "\(side): the bar's own ground; its colour: \(AirTabsTests.sides(tabs.bar.backgroundColor))")
            XCTAssertEqual(AirTabsTests.drawn(tabs.bar.rule.layer.backgroundColor), role(.barLine),
                           "\(side): the hairline")
            let inside = AirTabsTests.grounds(in: tabs.bar)
            XCTAssertEqual(AirTabsTests.shownColour(of: tabs.bar, at: AirTabsTests.groundPoint), role(.bar),
                           "\(side): the ground the bar shows; grounds inside it: \(inside)")
            for tab in AirTab.allCases {
                guard let button = tabs.bar.buttons[tab] else {
                    XCTFail("\(tab): no button")
                    continue
                }
                let wanted = role(tab == tabs.chosenTab ? .barAccent : .barInk2)
                XCTAssertEqual(held(button.glyph.tintColor), wanted, "\(side) \(tab): the glyph")
                XCTAssertEqual(held(button.name.textColor), wanted, "\(side) \(tab): the name")
            }
            XCTAssertEqual(held(tabs.bar.buttons[.settings]?.dot.backgroundColor), role(.barInk),
                           "\(side): the dot of a mark")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2a): without bars the bar of the tabs stays as the theme draws it on each side, a
    /// person's screens among the themes: the surface, the hairline `line`, the tabs ink-2, the chosen one and the dot
    /// of a mark in the action colour.
    func testWithoutBarsTheBarKeepsTheThemesRoles() {
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        let palettes = [KQPalette(theme: "rose", black: true),
                        KQPalette(base: "air", black: false, light: KQSeeds(screens: 0xFFF4E0FF), dark: KQSeeds())]
        for (index, palette) in palettes.enumerated() {
            KQPalette.current = palette
            let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
            tabs.loadViewIfNeeded()
            tabs.markSettings(true, words: nil)
            for style in [UIUserInterfaceStyle.light, .dark] {
                let traits = UITraitCollection(userInterfaceStyle: style)
                let name = "palette \(index + 1), interface style \(style.rawValue)"
                func same(_ colour: UIColor?, _ wanted: UIColor, _ what: String) {
                    XCTAssertEqual(colour?.resolvedColor(with: traits), wanted.resolvedColor(with: traits),
                                   "\(name): \(what)")
                }
                same(tabs.bar.backgroundColor, KQColor.surface, "the ground")
                same(tabs.bar.rule.backgroundColor, KQColor.line, "the hairline")
                for (tab, button) in tabs.bar.buttons {
                    let wanted = tab == tabs.chosenTab ? KQColor.accent : KQColor.ink2
                    same(button.glyph.tintColor, wanted, "\(tab), the glyph")
                    same(button.name.textColor, wanted, "\(tab), the name")
                }
                same(tabs.bar.buttons[.settings]?.dot.backgroundColor, KQColor.accent, "the dot of a mark")
            }
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Rule 7"): the chosen tab has a sign besides its colour, on
    /// every theme: its glyph filled (kq-<name>-filled) beside its name at 600; the other tabs show their glyphs
    /// outlined. The item of each tab says the same, and the glyph shown large at the largest text sizes is the one on
    /// the bar. A glyph is drawn as a template, the same picture in any palette, with bars or without.
    func testTheChosenTabShowsAFilledGlyph() throws {
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        func png(_ image: UIImage?) -> Data? {
            return image.flatMap { UIImagePNGRepresentation($0) }
        }
        func picture(_ name: String) throws -> Data {
            return try XCTUnwrap(png(AirIcon.image(name, side: KQSize.iconBar)), name)
        }
        for palette in [KQPalette(theme: "air", black: false), KQPaletteTests.withBars(light: 0x00675AFF, dark: nil)] {
            KQPalette.current = palette
            let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
            tabs.loadViewIfNeeded()
            for chosen in AirTab.allCases {
                tabs.bringToFront(chosen)
                for tab in AirTab.allCases {
                    let name = "\(tab), \(chosen) chosen\(palette.lightBars == nil ? "" : ", with bars")"
                    let outline = try picture(tab.glyph)
                    let filled = try picture(tab.glyph + "-filled")
                    XCTAssertNotEqual(outline, filled, "\(tab.glyph): the filled glyph is another picture")
                    let button = try XCTUnwrap(tabs.bar.buttons[tab], name)
                    let shown = try XCTUnwrap(png(button.glyph.image), name)
                    XCTAssertEqual(shown, tab == chosen ? filled : outline, "\(name): the glyph on the bar")
                    XCTAssertEqual(png(button.largeContentImage), shown, "\(name): the glyph shown large")
                    let font = tab == chosen ? KQFont.unscaled(.navigation, weight: 600) : KQFont.unscaled(.navigation)
                    XCTAssertEqual(button.name.font, font, "\(name): the name")
                    let item = tabs.navigation(for: tab)?.tabBarItem
                    XCTAssertEqual(png(item?.image), outline, "\(name): the item")
                    XCTAssertEqual(png(item?.selectedImage), filled, "\(name): the item chosen")
                }
            }
        }
    }

    /// At the start of the first tab, halfway up: under the hairline, beside the glyph and above the name.
    private static let groundPoint = CGPoint(x: 2, y: 24)

    /// Whether groundPoint lies on the bar's ground alone; a failure, with what it lies on, when it does not.
    private static func groundPointIsClear(in bar: AirTabBar, file: StaticString = #filePath,
                                           line: UInt = #line) -> Bool {
        guard let found = drawing(at: groundPoint, in: bar) else {
            return true
        }
        XCTFail("the point \(text(groundPoint)) \(found)", file: file, line: line)
        return false
    }

    /// What `point` lies on in the bar other than its ground: "lies on a glyph: chats (34.75, 6, 28, 22)", "lies on a
    /// name: ...", "lies on a dot: ...", "lies on the hairline ..." or "lies outside the bar ..."; nil when it lies on
    /// the ground alone. Frames in the bar's points.
    private static func drawing(at point: CGPoint, in bar: AirTabBar) -> String? {
        guard bar.bounds.contains(point) else {
            return "lies outside the bar \(text(bar.bounds))"
        }
        if bar.rule.frame.contains(point) {
            return "lies on the hairline \(text(bar.rule.frame))"
        }
        for tab in AirTab.allCases {
            guard let button = bar.buttons[tab] else {
                continue
            }
            let local = bar.convert(point, to: button)
            let parts: [(String, UIView)] = [("a glyph", button.glyph), ("a name", button.name), ("a dot", button.dot)]
            for (what, view) in parts where !view.isHidden && view.frame.contains(local) {
                return "lies on \(what): \(tab.rawValue) \(text(bar.convert(view.frame, from: button)))"
            }
        }
        return nil
    }

    private static func text(_ point: CGPoint) -> String {
        return String(format: "(%g, %g)", Double(point.x), Double(point.y))
    }

    private static func text(_ rect: CGRect) -> String {
        return String(format: "(%g, %g, %g, %g)", Double(rect.minX), Double(rect.minY), Double(rect.width),
                      Double(rect.height))
    }

    /// The four tabs in a window the width of a phone in `style`, as AirTabsSnapshotTest shows the bar, laid out with
    /// the traits the window gives.
    private func shown(style: UIUserInterfaceStyle) -> (AirTabsController, UIWindow) {
        let tabs = AirTabsController(theme: theme, pages: pages(AirTab.allCases))
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 300))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = tabs
        window.isHidden = false
        tabs.view.frame = window.bounds
        AirTabsTests.settle(tabs)
        return (tabs, window)
    }

    /// The traits of the window passed down to every view of the tabs and the views laid out, as a turn of the run
    /// loop does.
    private static func settle(_ tabs: AirTabsController) {
        if #available(iOS 17.0, *) {
            tabs.view.window?.updateTraitsIfNeeded()
            tabs.updateTraitsIfNeeded()
            var views: [UIView] = [tabs.view]
            while let view = views.popLast() {
                view.updateTraitsIfNeeded()
                views.append(contentsOf: view.subviews)
            }
        }
        tabs.view.setNeedsLayout()
        tabs.view.layoutIfNeeded()
        tabs.bar.layoutIfNeeded()
    }

    /// The colour `view` shows at `point` (in its own points) as its layers render it: one pixel at scale 1 in sRGB.
    private static func shownColour(of view: UIView, at point: CGPoint) -> String {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return "no context"
        }
        context.translateBy(x: -point.x, y: -point.y)
        view.layer.render(in: context)
        guard let data = context.data else {
            return "no pixel"
        }
        let pixel = data.bindMemory(to: UInt8.self, capacity: 4)
        return String(format: "#%02X%02X%02X%02X", UInt32(pixel[0]), UInt32(pixel[1]), UInt32(pixel[2]),
                      UInt32(pixel[3]))
    }

    /// The views shown inside `view` that hold a ground of their own, in the order they are drawn, the same ones
    /// counted together: "UIStackView #FFFFFFFF, UILabel #FFFFFFFF x4"; "none" when no view does.
    private static func grounds(in view: UIView) -> String {
        var order: [String] = []
        var counts: [String: Int] = [:]
        func walk(_ view: UIView) {
            for subview in view.subviews where !subview.isHidden {
                if let colour = subview.layer.backgroundColor, colour.alpha > 0 {
                    let entry = "\(type(of: subview)) \(drawn(colour))"
                    if counts[entry] == nil {
                        order.append(entry)
                    }
                    counts[entry, default: 0] += 1
                }
                walk(subview)
            }
        }
        walk(view)
        let entries = order.map { entry -> String in
            let count = counts[entry] ?? 1
            return count > 1 ? "\(entry) x\(count)" : entry
        }
        return entries.isEmpty ? "none" : entries.joined(separator: ", ")
    }

    /// A colour of a view resolved on both sides: "#FFFFFFFF light, #1C252FFF dark", or one value on both sides.
    private static func sides(_ colour: UIColor?) -> String {
        guard let colour = colour else {
            return "none"
        }
        let light = drawn(colour.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)).cgColor)
        let dark = drawn(colour.resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark)).cgColor)
        return light == dark ? "\(light) on both sides" : "\(light) light, \(dark) dark"
    }

    /// A colour as #RRGGBBAA in sRGB; "none" for no colour.
    private static func drawn(_ colour: CGColor?) -> String {
        guard let colour = colour else {
            return "none"
        }
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        guard UIColor(cgColor: colour).getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            return "not RGB: \(colour)"
        }
        return String(format: "#%02X%02X%02X%02X", channel(red), channel(green), channel(blue), channel(alpha))
    }

    private static func channel(_ value: CGFloat) -> UInt32 {
        return UInt32((min(max(value, 0), 1) * 255).rounded())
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
