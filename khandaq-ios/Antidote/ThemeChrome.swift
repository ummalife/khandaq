// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

enum ThemeChrome {
    static let transitionDuration: TimeInterval = 0.35
    /// KHANDAQ (redesign v2, 16.12.2026; replaces decision X-8, which drew them in ink): the colour of the actions of an
    /// alert and of an action sheet is the action colour of the kit, as its own dialogs draw them.
    static let dialogAction = KQColor.accent

    /// KHANDAQ (redesign v2): the navigation bar of the kit on the system's own bar: the ground of the screen's surface
    /// with a hairline under it, the title in Plex, the words of a text item (Done, Cancel) in the action colour. The
    /// glyphs of the bar and the back chevron take the bar's tint, ink-2 (`barTint`). Bars keep their size whatever the
    /// text size, as the system's do (design/DESIGN.md, Typography).
    static func navigationBarAppearance(theme: Theme) -> UINavigationBarAppearance {
        let appearance = UINavigationBarAppearance()
        appearance.configureWithOpaqueBackground()
        appearance.backgroundColor = theme.colorForType(.NormalBackground)
        appearance.shadowColor = KQColor.line
        appearance.titleTextAttributes = [
            .foregroundColor: theme.colorForType(.NormalText),
            .font: KQFont.unscaled(.title),
        ]
        appearance.buttonAppearance = barItemAppearance(style: .plain, weight: 400)
        appearance.doneButtonAppearance = barItemAppearance(style: .done, weight: 600)
        return appearance
    }

    /// The tint of a navigation bar: its glyphs and the back chevron.
    static let barTint = KQColor.ink2

    /// KHANDAQ (task 56, APP-15 level 2b): the icons of the status bar over a header on the side the traits ask for:
    /// the system's, by the mode.
    static func statusBarStyle(for traits: UITraitCollection) -> UIStatusBarStyle {
        return .default
    }

    /// KHANDAQ (redesign v2, C02 Select): an item of a navigation bar whose words say a deletion, in danger. The bar's
    /// appearance writes the words of its items in the action colour (barItemAppearance), over an item's tint: the
    /// item's own attributes go before it.
    static func paintDanger(_ item: UIBarButtonItem, weight: Int) {
        let font = KQFont.unscaled(.body, weight: weight)
        item.tintColor = KQColor.danger
        item.setTitleTextAttributes([.foregroundColor: KQColor.danger, .font: font], for: .normal)
        item.setTitleTextAttributes([.foregroundColor: KQColor.danger.withAlphaComponent(0.72), .font: font], for: .highlighted)
        item.setTitleTextAttributes([.foregroundColor: KQColor.ink3, .font: font], for: .disabled)
    }

    private static func barItemAppearance(style: UIBarButtonItemStyle, weight: Int) -> UIBarButtonItemAppearance {
        let item = UIBarButtonItemAppearance(style: style)
        let font = KQFont.unscaled(.body, weight: weight)
        item.normal.titleTextAttributes = [.foregroundColor: KQColor.accent, .font: font]
        item.highlighted.titleTextAttributes = [.foregroundColor: KQColor.accent.withAlphaComponent(0.72), .font: font]
        item.disabled.titleTextAttributes = [.foregroundColor: KQColor.ink3, .font: font]
        return item
    }

    /// KHANDAQ (redesign v2, COORDINATION 13a): the look of the bottom tabs on the system's own tab bar: the surface with
    /// a hairline over it, the tabs in ink-2 and the chosen one in the action colour, a count on the action colour. iOS 26
    /// and later draw their floating glass bar whatever the ground (a recorded difference from the kit's flat bar).
    static func tabBarAppearance(theme: Theme) -> UITabBarAppearance {
        let appearance = UITabBarAppearance()
        appearance.configureWithOpaqueBackground()
        appearance.backgroundColor = theme.colorForType(.NormalBackground)
        appearance.backgroundEffect = nil
        appearance.shadowColor = KQColor.line
        for layout in [appearance.stackedLayoutAppearance, appearance.inlineLayoutAppearance,
                       appearance.compactInlineLayoutAppearance] {
            layout.normal.iconColor = KQColor.ink2
            layout.normal.titleTextAttributes = [.foregroundColor: KQColor.ink2,
                                                 .font: KQFont.unscaled(.navigation)]
            layout.selected.iconColor = KQColor.accent
            layout.selected.titleTextAttributes = [.foregroundColor: KQColor.accent,
                                                   .font: KQFont.unscaled(.navigation, weight: 600)]
            layout.normal.badgeBackgroundColor = KQColor.accent
            layout.normal.badgeTextAttributes = [.foregroundColor: KQColor.onAccent]
        }
        return appearance
    }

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
        // KHANDAQ (redesign v2, C03 Select): so do the buttons of the bar of the messages picked in a conversation,
        // Forward in ink and Delete in danger; they stood in the link colour.
        UIButton.appearance(whenContainedInInstancesOf: [ChatSelectBar.self]).tintColor = nil
        // The switch token keeps the white knob readable in both themes (the kit's action colour, darker in the dark
        // theme, where the light accent would swallow the knob).
        UISwitch.appearance().onTintColor = KQColor.switchOn
        // KHANDAQ (redesign v2): the caret and the selection of a text field or a text view in the action colour.
        UITextField.appearance().tintColor = KQColor.accent
        UITextView.appearance().tintColor = KQColor.accent
        // KHANDAQ (redesign v2, 16.12.2026; was decision X-8, ink): the actions of an alert and of an action sheet in the
        // action colour, as the kit draws its dialogs, never the system blue; a destructive one keeps the system's
        // red, which UIKit draws whatever the tint.
        UIView.appearance(whenContainedInInstancesOf: [UIAlertController.self]).tintColor = ThemeChrome.dialogAction
        UINavigationBar.appearance().tintColor = barTint
        UINavigationBar.appearance().barTintColor = backgroundColor
        UINavigationBar.appearance().titleTextAttributes = [.foregroundColor: textColor]
        UITabBar.appearance().barTintColor = backgroundColor
        UITabBar.appearance().tintColor = KQColor.accent
        UITabBar.appearance().unselectedItemTintColor = KQColor.ink2

        if #available(iOS 13.0, *) {
            let navigationAppearance = navigationBarAppearance(theme: theme)
            UINavigationBar.appearance().standardAppearance = navigationAppearance
            UINavigationBar.appearance().scrollEdgeAppearance = navigationAppearance
            UINavigationBar.appearance().compactAppearance = navigationAppearance

            let tabAppearance = tabBarAppearance(theme: theme)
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
        } else if !(root is AirScrollController) {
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

        navigation.navigationBar.isTranslucent = false
        navigation.navigationBar.tintColor = barTint
        navigation.navigationBar.barTintColor = backgroundColor
        navigation.navigationBar.titleTextAttributes = [.foregroundColor: textColor]

        if #available(iOS 13.0, *) {
            let appearance = navigationBarAppearance(theme: theme)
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

        tabBarController.tabBar.isTranslucent = false
        tabBarController.tabBar.barTintColor = backgroundColor
        tabBarController.tabBar.tintColor = KQColor.accent
        tabBarController.tabBar.unselectedItemTintColor = KQColor.ink2
        let appearance = tabBarAppearance(theme: theme)
        tabBarController.tabBar.standardAppearance = appearance
        tabBarController.tabBar.scrollEdgeAppearance = appearance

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

        // KHANDAQ (TestFlight 143044, kit check 18.12.2026): nor into a screen of the kit (AirScrollController). Its
        // ground is the page's (bg) and its cards the surface, both dynamic, set by the screen; the clear scroll view
        // and column under them took the normal background (the surface) here, which laid the surface over the page:
        // the cards of Contacts and Calls, roots of their tabs when the theme is applied, stood invisible on it.
        if view.next is AirScrollController {
            return
        }

        // KHANDAQ (task 56, APP-15 level 2a): nor into the bar of the tabs (AirTabBar). Its ground is its own, dynamic,
        // a person's bars where they are set (KQColor.bar); its stack, glyphs and names, clear, took the normal
        // background here, the surface of the side the theme was made for, and stood in it over that ground.
        if view is AirTabBar {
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
