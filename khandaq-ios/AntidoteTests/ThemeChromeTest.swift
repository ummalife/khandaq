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
