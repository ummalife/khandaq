// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

enum ThemeChrome {
    static let transitionDuration: TimeInterval = 0.35
    /// KHANDAQ (decision X-8): the colour of the actions of an alert and of an action sheet.
    static let dialogActionInk = KQColor.ink

    static func themedTableFooter(for theme: Theme) -> UIView {
        let footer = UIView()
        footer.backgroundColor = theme.colorForType(.NormalBackground)
        return footer
    }

    static func installZeroHeightTableFooter(in tableView: UITableView, theme: Theme) {
        let footer = themedTableFooter(for: theme)
        footer.frame = CGRect(x: 0, y: 0, width: tableView.bounds.width, height: .leastNonzeroMagnitude)
        tableView.tableFooterView = footer
    }

    static func applyGlobalAppearance(_ theme: Theme) {
        let linkTextColor = theme.colorForType(.LinkText)
        let backgroundColor = theme.colorForType(.NormalBackground)
        let textColor = theme.colorForType(.NormalText)

        UIButton.appearance().tintColor = linkTextColor
        // KHANDAQ (TF 143033): a navigation bar draws its items with buttons of its own, UIButtons too: with no tint of
        // their own they take their item's (the grey glyphs of a conversation's header, the colour of live media), or
        // the bar's, which is the link colour as well.
        UIButton.appearance(whenContainedInInstancesOf: [UINavigationBar.self]).tintColor = nil
        // The link colour is ink, which turns near-white in the dark theme and swallows the white
        // knob; the switch token keeps the knob readable in both themes.
        UISwitch.appearance().onTintColor = KQColor.switchOn
        // KHANDAQ (decision X-8, 10.12.2026): the actions of an alert and of an action sheet in ink, as the desktop draws
        // the actions of its dialogs, never the system blue; a destructive one keeps the system's
        // red, which UIKit draws whatever the tint.
        UIView.appearance(whenContainedInInstancesOf: [UIAlertController.self]).tintColor = ThemeChrome.dialogActionInk
        UINavigationBar.appearance().tintColor = linkTextColor
        UINavigationBar.appearance().barTintColor = backgroundColor
        UINavigationBar.appearance().titleTextAttributes = [.foregroundColor: textColor]
        UITabBar.appearance().barTintColor = backgroundColor
        UITabBar.appearance().tintColor = theme.colorForType(.TabItemActive)
        UITabBar.appearance().unselectedItemTintColor = theme.colorForType(.TabItemInactive)

        if #available(iOS 13.0, *) {
            let navigationAppearance = UINavigationBarAppearance()
            navigationAppearance.configureWithOpaqueBackground()
            navigationAppearance.backgroundColor = backgroundColor
            navigationAppearance.titleTextAttributes = [.foregroundColor: textColor]
            UINavigationBar.appearance().standardAppearance = navigationAppearance
            UINavigationBar.appearance().scrollEdgeAppearance = navigationAppearance
            UINavigationBar.appearance().compactAppearance = navigationAppearance

            let tabAppearance = UITabBarAppearance()
            tabAppearance.configureWithOpaqueBackground()
            tabAppearance.backgroundColor = backgroundColor
            tabAppearance.backgroundEffect = nil
            UITabBar.appearance().standardAppearance = tabAppearance
            if #available(iOS 15.0, *) {
                UITabBar.appearance().scrollEdgeAppearance = tabAppearance
            }
        }
    }

    static func applyWindowStyle(_ window: UIWindow?, theme: Theme) {
        if #available(iOS 13.0, *) {
            // Drive system-drawn UI (UIAlertController alerts & action sheets, text fields, the keyboard,
            // pickers, switches) to match the app's custom theme. An explicit light or dark choice is
            // forced on the window; while the app follows the system the window follows it too, so
            // the YAML theme, the design tokens and system controls always agree.
            window?.overrideUserInterfaceStyle = ThemeAppearance.windowInterfaceStyle
        }
        window?.backgroundColor = theme.colorForType(.NormalBackground)
    }

    static func apply(to root: UIViewController?, theme: Theme) {
        guard let root = root else {
            return
        }

        if let navigation = root as? UINavigationController {
            apply(to: navigation, theme: theme)
        } else if let tabBar = root as? UITabBarController {
            apply(to: tabBar, theme: theme)
        } else {
            root.view.backgroundColor = theme.colorForType(.NormalBackground)
            apply(to: root.view, theme: theme)
        }

        for child in root.childViewControllers {
            apply(to: child, theme: theme)
        }

        if let presented = root.presentedViewController {
            apply(to: presented, theme: theme)
        }
    }

    static func apply(to navigation: UINavigationController, theme: Theme) {
        let backgroundColor = theme.colorForType(.NormalBackground)
        let textColor = theme.colorForType(.NormalText)
        let linkTextColor = theme.colorForType(.LinkText)

        navigation.navigationBar.isTranslucent = false
        navigation.navigationBar.tintColor = linkTextColor
        navigation.navigationBar.barTintColor = backgroundColor
        navigation.navigationBar.titleTextAttributes = [.foregroundColor: textColor]

        if #available(iOS 13.0, *) {
            let appearance = UINavigationBarAppearance()
            appearance.configureWithOpaqueBackground()
            appearance.backgroundColor = backgroundColor
            appearance.titleTextAttributes = [.foregroundColor: textColor]
            navigation.navigationBar.standardAppearance = appearance
            navigation.navigationBar.scrollEdgeAppearance = appearance
            navigation.navigationBar.compactAppearance = appearance
        }

        navigation.view.backgroundColor = backgroundColor
        apply(to: navigation.view, theme: theme)
    }

    static func apply(to tabBarController: UITabBarController, theme: Theme) {
        let backgroundColor = theme.colorForType(.NormalBackground)
        tabBarController.view.backgroundColor = backgroundColor

        if let themedTabBar = tabBarController as? TabBarController {
            themedTabBar.applyTheme(theme)
        } else {
            let backgroundColor = theme.colorForType(.NormalBackground)
            tabBarController.tabBar.isTranslucent = false
            tabBarController.tabBar.barTintColor = backgroundColor
            tabBarController.tabBar.tintColor = theme.colorForType(.TabItemActive)
            tabBarController.tabBar.unselectedItemTintColor = theme.colorForType(.TabItemInactive)
        }

        tabBarController.viewControllers?.forEach { controller in
            apply(to: controller, theme: theme)
        }

        apply(to: tabBarController.view, theme: theme)
    }

    static func apply(to view: UIView?, theme: Theme) {
        guard let view = view else {
            return
        }

        // KHANDAQ: never recurse into system controls that own their internal appearance: the
        // generic re-theme below paints their PRIVATE subviews with .NormalBackground. After a live
        // theme rebuild this blanked the UISearchBar's rounded field pill (+ placeholder) and drew a
        // dark square box behind each UISwitch knob. A fresh launch escapes it only because apply()
        // runs before those internals exist. These controls theme themselves from the window's
        // interface style, so leave their internals alone.
        if view is UISearchBar || view is UISwitch {
            return
        }

        // KHANDAQ (30.10.2026, blank tabs on iOS 27): nor into UIKit's private views. iOS 27 ignores
        // UIDesignRequiresCompatibility, so the app gets the iOS 26 design there, and every
        // UINavigationController view then holds a full-screen _UIFloatingBarContainerView above its
        // content. Painting its clear background turned it into an opaque sheet over the whole tab,
        // navigation bar included. The app's own views and public UIKit containers are themed as before.
        if isUIKitPrivateView(view) {
            return
        }

        if let tableView = view as? UITableView {
            let isGrouped = tableView.style == .grouped
            tableView.backgroundColor = isGrouped
                ? theme.colorForType(.SettingsBackground)
                : theme.colorForType(.NormalBackground)
            ThemeChrome.installZeroHeightTableFooter(in: tableView, theme: theme)
        } else if let textView = view as? UITextView {
            if textView.backgroundColor == nil
                || textView.backgroundColor == .white
                || textView.backgroundColor == .clear {
                textView.backgroundColor = theme.colorForType(.NormalBackground)
            }
        } else if view is UITableViewCell {
            // Cell backgrounds are applied per-cell.
        } else if !(view is UIControl) {
            if view.backgroundColor == nil
                || view.backgroundColor == .white {
                view.backgroundColor = theme.colorForType(.NormalBackground)
            }
        }

        for subview in view.subviews {
            apply(to: subview, theme: theme)
        }
    }

    /// A view class UIKit keeps to itself: named with a leading underscore (`_UIFloatingBarContainerView`,
    /// mangled Swift `_TtGC5UIKit...`) or `UIKit....`, and not defined by the app.
    static func isUIKitPrivateView(_ view: UIView) -> Bool {
        let viewClass: AnyClass = type(of: view)
        if Bundle(for: viewClass) == Bundle.main {
            return false
        }

        let name = NSStringFromClass(viewClass)
        return name.hasPrefix("_") || name.hasPrefix("UIKit.")
    }

    // KHANDAQ design (Figma): navigation-bar action buttons sit in a soft grey capsule (iOS 26
    // Liquid Glass look): a circle for icon buttons (e.g. "+") and a pill for text buttons (e.g.
    // "Править"). Applied selectively per screen, NOT globally, so back buttons stay plain as in
    // the design.
    // KHANDAQ (#iOS nav polish): frameless, NO grey circle (the tester found the circle/pill chrome cluttered the
    // header): just the tinted glyph, consistent across every screen that uses this helper (the back button of the
    // older screens, add contact).
    // KHANDAQ (TF 143033): a plain bar item with its name as the title, no longer a button as a custom view. From iOS 26
    // a navigation bar moves the items it has no room for into a menu behind "⋯", which shows an item by its title and
    // image and cannot show a custom view; the bar gives its own items the Large Content Viewer from the same title
    // and image.
    static func makeCircleNavButton(theme: Theme, image: UIImage?, title: String, target: Any?, action: Selector,
                                    tint: UIColor? = nil) -> UIBarButtonItem {
        let item = UIBarButtonItem(image: image, style: .plain, target: target, action: action)
        item.title = title
        item.accessibilityLabel = title
        item.tintColor = tint ?? theme.colorForType(.LinkText)
        return item
    }

    static func makeCircleNavButton(theme: Theme, systemImage: String, fallback: UIImage?, title: String, target: Any?,
                                    action: Selector) -> UIBarButtonItem {
        var image = fallback
        if #available(iOS 13.0, *) {
            // KHANDAQ (#G9): 17pt medium reads crisper/lighter than 16pt semibold in the soft circle.
            let config = UIImage.SymbolConfiguration(pointSize: 17.0, weight: .medium)
            image = UIImage(systemName: systemImage, withConfiguration: config) ?? fallback
        }
        return makeCircleNavButton(theme: theme, image: image, title: title, target: target, action: action)
    }

    /// Resizable grey capsule used as a bar-button background image; lets a SYSTEM bar button (e.g.
    /// the auto-localized Edit/Done editButtonItem) keep its behaviour while gaining the design's pill.
    static func navCapsuleBackgroundImage(theme: Theme) -> UIImage {
        let height: CGFloat = 30.0
        let cap = height / 2.0
        let size = CGSize(width: cap * 2.0 + 1.0, height: height)
        // KHANDAQ (#iOS nav polish): no grey pill behind Edit/Done, a CLEAR background so the button is
        // plain tinted text (native/Telegram-clean), consistent with the frameless nav glyphs.
        let fill: UIColor = .clear
        let renderer = UIGraphicsImageRenderer(size: size)
        let image = renderer.image { _ in
            let rect = CGRect(origin: .zero, size: size)
            let path = UIBezierPath(roundedRect: rect, cornerRadius: cap)
            fill.setFill()
            path.fill()
        }
        return image
            .resizableImage(withCapInsets: UIEdgeInsets(top: cap, left: cap, bottom: cap, right: cap))
            .withRenderingMode(.alwaysOriginal)
    }

    // KHANDAQ design (Figma): subtle line-art doodle wallpaper behind the (transparent) chat cells.
    // Rendered as a template image tinted per theme so the doodles read as a soft tone on the chat
    // background. Caller adds it behind the table and pins its edges.
    static func makeChatDoodleBackgroundView() -> UIImageView {
        let imageView = UIImageView(image: UIImage(named: "chat-doodle")?.withRenderingMode(.alwaysTemplate))
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        imageView.tintColor = ThemeAppearance.isDarkMode
            ? UIColor(red: 0.20, green: 0.27, blue: 0.23, alpha: 1.0)   // subtle lighter green on dark bg
            : UIColor(red: 0.66, green: 0.77, blue: 0.70, alpha: 1.0)   // subtle sage on pale-green bg
        return imageView
    }

    static func applyCellBackground(_ theme: Theme, to cell: UITableViewCell, grouped: Bool = false) {
        let color = grouped
            ? theme.colorForType(.SettingsBackground)
            : theme.colorForType(.NormalBackground)
        cell.backgroundColor = color
        cell.contentView.backgroundColor = color
    }
}
