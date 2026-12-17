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

    /// KHANDAQ (redesign v2): a page of sections pushed over another stands its title at the leading side of the bar,
    /// next to the back chevron, left to right and right to left (the in-app language turns the views with
    /// semanticContentAttribute and, from iOS 17, the window's direction); a page with its own leading item (Cancel)
    /// keeps the system's centred title.
    func testAPageOfSectionsTitlesItsBarAtTheLeadingSide() throws {
        for rightToLeft in [false, true] {
            let (window, navigation, page) = pushedPage(title: "Notifications", rightToLeft: rightToLeft)
            let bar = navigation.navigationBar
            let label = try XCTUnwrap(allViews(in: bar).first { $0.accessibilityIdentifier == AirBarTitle.identifier }
                                      as? UILabel, "right to left: \(rightToLeft)")
            let words = label.convert(label.bounds, to: bar)
            let room = KQSpace.x64 + KQSpace.x8
            XCTAssertEqual(label.text, "Notifications")
            XCTAssertGreaterThan(words.width, KQSpace.x48, "right to left: \(rightToLeft)")
            if rightToLeft {
                XCTAssertGreaterThan(words.maxX, bar.bounds.maxX - room, "the words start at the right, by the chevron")
            }
            else {
                XCTAssertLessThan(words.minX, bar.bounds.minX + room, "the words start at the left, by the chevron")
            }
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

    private func pushedPage(title: String, rightToLeft: Bool, prepare: (AirScrollController) -> Void = { _ in })
        -> (UIWindow, UINavigationController, AirScrollController) {
        let window = makeWindow()
        if #available(iOS 17.0, *) {
            window.traitOverrides.layoutDirection = rightToLeft ? .rightToLeft : .leftToRight
        }
        let root = UIViewController()
        root.title = "Settings"
        let navigation = UINavigationController(rootViewController: root)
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
    /// title asks the bar for no more than the bar's width (not UILayoutFittingExpandedSize), stands in the bar, and
    /// no constraint is broken on the way. A broken constraint left in a window crashed the layout engine later, when
    /// the views of a pushed screen turned with the in-app language (EXC_BAD_ACCESS in -[NSISEngine
    /// removeConstraintWithMarker:], 17.12.2026).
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
            let navigation = UINavigationController(rootViewController: root)
            ThemeChrome.apply(to: navigation, theme: theme)
            window.rootViewController = navigation
            window.isHidden = false
            // A conversation's bar: its title at the leading side, its own item at the trailing one.
            let conversation = UIViewController()
            let chatTitle = UIBarButtonItem(title: "QA Contact", style: .plain, target: nil, action: nil)
            let search = UIBarButtonItem(barButtonSystemItem: .search, target: nil, action: nil)
            conversation.navigationItem.leftBarButtonItems = [chatTitle]
            conversation.navigationItem.rightBarButtonItems = [search]
            navigation.pushViewController(conversation, animated: false)
            settle(navigation, rightToLeft: rightToLeft)
            let bar = navigation.navigationBar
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
                dossier.takeBar(of: conversation.navigationItem)
                dossier.open()
                settle(navigation, rightToLeft: rightToLeft)

                let title = try XCTUnwrap(conversation.navigationItem.titleView as? AirBarTitle, context)
                XCTAssertLessThanOrEqual(title.intrinsicContentSize.width, ceil(bar.bounds.width), context)
                let place = title.convert(title.bounds, to: bar)
                XCTAssertGreaterThanOrEqual(place.minX, bar.bounds.minX - 1, context)
                XCTAssertLessThanOrEqual(place.maxX, bar.bounds.maxX + 1, context)
                let words = title.label.convert(title.label.bounds, to: bar)
                XCTAssertGreaterThan(words.width, KQSpace.x48, "the words have no room, \(context)")
                XCTAssertGreaterThan(abs(words.midX - bar.bounds.midX), KQSpace.x24,
                                     "the words are centred, \(context)")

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
                XCTAssertTrue(conversation.navigationItem.leftBarButtonItems?.first === chatTitle, context)
                XCTAssertNil(conversation.navigationItem.titleView, context)
            }
            window.isHidden = true
            window.rootViewController = nil
        }
        let broken = try BrokenConstraintsLog.messages(since: start)
        XCTAssertEqual(broken.count, 0, String(broken.joined(separator: "\n\n").prefix(6000)))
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
            XCTAssertEqual(ground, try defaultGround(dark: style == .dark), "the phone is \(style.rawValue)")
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
        XCTAssertFalse(try messages(since: start).isEmpty, "no constraint broken on purpose was seen", file: file,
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
            if broken.count < 200 {
                broken.append((Date(), "\(constraint) in \(type(of: view)), against \(against)"))
            }
            original(view, selector, engine, constraint, against)
        }
        method_setImplementation(method, imp_implementationWithBlock(watcher))
        watching = true
    }
}
