// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import ObjectiveC

private var stackBackKey: UInt8 = 0
private var stackBackMarkKey: UInt8 = 0
private var stackBackPointsKey: UInt8 = 0
private var hidesStackBackKey: UInt8 = 0
private var drawsOwnBackKey: UInt8 = 0
private var drawnTrailingActionsKey: UInt8 = 0

/// KHANDAQ (iOS 27, 19.12.2026): a view of a screen's leading item that draws the way back itself, as the title of a
/// conversation does (ChatPrivateTitleView, as on Android: the arrow, the photo and the name in one bar item). The bar
/// tells it whether to show the way back and which stack it takes back (StackBack.keep).
protocol DrawsStackBack: AnyObject {
    func setStackBack(_ navigation: KhandaqNavigationController?)
}

/// KHANDAQ (iOS 27, 19.12.2026; owner 18.12, TestFlight 143044): the way back of the app's stacks is a bar item of ours,
/// the kit's flat chevron, not the system's back button. iOS 27 stands the system's back button in a round plate of glass
/// whatever its item asks (an explicit back item that hides the shared background keeps the plate and the system's
/// glyph, KQ-dsg-ios27 18.12), which took about 40 points from the title of a conversation, and its glyph is the
/// system's, a little below or above the kit's place. KhandaqNavigationBar hides the system's back button of every item
/// and gives the screen on top this item as its first leading item wherever the system's would have shown: the stack is
/// deeper than its root, the screen does not hide its way back (hidesStackBack) and it has no leading items of its own
/// or lets the back button stand beside them (leftItemsSupplementBackButton, the title of a conversation). The item is
/// the kit's chevron-left at 27, centred in the bar as any bar item is, mirrored right to left, in the bar's tint (ink-2,
/// ink on the screens of signing in), laid out without a glass plate (KhandaqNavigationBar), named "Back" for VoiceOver
/// and the Large Content Viewer, with the identifier the system's back button has (the UI walks tap it so). The swipe
/// back is the stack's own (KhandaqPopGestureDelegate): from the leading edge while the back item stands.
enum StackBack {
    /// The identifier of the system's back button, which the UI walks find.
    static let identifier = "BackButton"
    /// The side of the kit's back chevron on iOS (Handoff/Mobile/Khandaq.html draws chevron-left at 27 in the bar of an
    /// iOS screen, the arrow at 22 on Android); no token of the design system has it.
    static let side: CGFloat = 27

    /// KHANDAQ (20.12.2026): the kit's back chevron, pointing back in a layout `rightToLeft` or not: mirrored once as
    /// it is drawn and by no view after (AirIcon.image(_:side:rightToLeft:)). The one drawing of the app's ways back:
    /// the stack's back item, the contact profile's and the one in the title of a conversation (ChatPrivateTitleView),
    /// each pointed by the view that lays it out (point(_:rightToLeft:), KhandaqNavigationBar). Marked to mirror in its
    /// view, it pointed left at the right of every bar while Arabic was picked in the app on a phone in English, and
    /// right at the left while English was picked on a phone in Arabic.
    static func glyph(rightToLeft: Bool) -> UIImage? {
        return AirIcon.image("chevron-left", side: side, rightToLeft: rightToLeft)
    }

    /// The kit's back item, which sends `action` to `target`: pointing the way the app's language reads until the bar
    /// it stands on points it its own way (point(_:rightToLeft:)).
    static func makeItem(target: AnyObject?, action: Selector) -> UIBarButtonItem {
        let name = String(localized: "air_back")
        let rightToLeft = AppLanguage.isRightToLeft(AppLanguage.inEffect)
        let item = UIBarButtonItem(image: glyph(rightToLeft: rightToLeft), style: .plain, target: target, action: action)
        item.title = name
        item.accessibilityLabel = name
        item.accessibilityIdentifier = identifier
        objc_setAssociatedObject(item, &stackBackPointsKey, rightToLeft, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return item
    }

    /// Points `item`, a back item of the kit (makeItem), back in a layout `rightToLeft` or not: drawn again only when
    /// it pointed the other way. Any other item is left as it is.
    static func point(_ item: UIBarButtonItem, rightToLeft: Bool) {
        guard let points = objc_getAssociatedObject(item, &stackBackPointsKey) as? Bool, points != rightToLeft else {
            return
        }
        objc_setAssociatedObject(item, &stackBackPointsKey, rightToLeft, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        item.image = glyph(rightToLeft: rightToLeft)
    }

    /// Whether `item` is the back item a stack gave a screen.
    static func isStackBack(_ item: UIBarButtonItem) -> Bool {
        return objc_getAssociatedObject(item, &stackBackMarkKey) != nil
    }

    /// The back item of the screen of `navigationItem`, made once; it goes back in the stack of `navigation`.
    private static func back(of navigationItem: UINavigationItem, in navigation: KhandaqNavigationController) -> UIBarButtonItem {
        if let made = objc_getAssociatedObject(navigationItem, &stackBackKey) as? UIBarButtonItem {
            made.target = navigation
            return made
        }
        let item = makeItem(target: navigation, action: #selector(KhandaqNavigationController.goBackFromTheBar))
        objc_setAssociatedObject(item, &stackBackMarkKey, true, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        objc_setAssociatedObject(navigationItem, &stackBackKey, item, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return item
    }

    /// Whether the screen on top of `items` shows the stack's back item now, where the system's back button would.
    static func shows(on items: [UINavigationItem]) -> Bool {
        guard items.count > 1, let top = items.last else {
            return false
        }
        return !top.hidesStackBack && !top.drawsOwnBack && (top.ownLeftItems.isEmpty || top.leftItemsSupplementBackButton)
    }

    /// Whether the screen on top of `items` has a way back now, the stack's back item or one it draws itself.
    static func goesBack(on items: [UINavigationItem]) -> Bool {
        guard items.count > 1, let top = items.last else {
            return false
        }
        return shows(on: items) || (top.drawsOwnBack && !top.hidesStackBack)
    }

    /// KhandaqNavigationBar, before it lays its items out: the system's back button of every item hidden, and the screen
    /// on top with its back item first among its leading items exactly while it shows the way back. Nothing is set that
    /// is already so, so the layout this asks for again changes nothing.
    static func keep(on bar: UINavigationBar) {
        guard let items = bar.items, let top = items.last, let navigation = bar.delegate as? KhandaqNavigationController else {
            return
        }
        for item in items where !item.hidesBackButton {
            item.hidesBackButton = true
        }
        let current = top.leftBarButtonItems ?? []
        let own = top.ownLeftItems
        if shows(on: items) {
            let back = self.back(of: top, in: navigation)
            if current.first !== back || current.count != own.count + 1 {
                top.leftBarButtonItems = [back] + own
            }
        }
        else if current.count != own.count {
            top.leftBarButtonItems = own.isEmpty ? nil : own
        }
        // Every way back of the kit on the bar points back the way the bar lays its items out (glyph(rightToLeft:)).
        let rightToLeft = bar.effectiveUserInterfaceLayoutDirection == .rightToLeft
        for item in items {
            for button in item.leftBarButtonItems ?? [] {
                point(button, rightToLeft: rightToLeft)
            }
        }
        if top.drawsOwnBack {
            let stack = goesBack(on: items) ? navigation : nil
            for case let view as DrawsStackBack in own.compactMap({ $0.customView }) {
                view.setStackBack(stack)
            }
        }
    }

    /// Posted by a screen that shows or hides its way back (hidesStackBack); its stack's bar lays its items out again.
    static let didChange = Notification.Name("KhandaqStackBackDidChange")
}

extension UINavigationItem {
    /// KHANDAQ (iOS 27, 19.12.2026): the screen shows no way back now: busy with a file or a profile, a step of the first
    /// launch that has no step before it, a page over the screen with its own close. In the app's stacks the system's
    /// back button never shows (StackBack): a screen sets this, never hidesBackButton.
    var hidesStackBack: Bool {
        get {
            return (objc_getAssociatedObject(self, &hidesStackBackKey) as? Bool) ?? false
        }
        set {
            guard newValue != hidesStackBack else {
                return
            }
            objc_setAssociatedObject(self, &hidesStackBackKey, newValue, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
            NotificationCenter.default.post(name: StackBack.didChange, object: self)
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026): the screen's leading item draws the way back itself (DrawsStackBack, the title of a
    /// conversation): the stack gives it no back item of its own, tells the view when to show the way back, and keeps
    /// the swipe back.
    var drawsOwnBack: Bool {
        get {
            return (objc_getAssociatedObject(self, &drawsOwnBackKey) as? Bool) ?? false
        }
        set {
            guard newValue != drawsOwnBack else {
                return
            }
            objc_setAssociatedObject(self, &drawsOwnBackKey, newValue, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
            NotificationCenter.default.post(name: StackBack.didChange, object: self)
        }
    }

    /// The screen's own leading items, without the back item its stack gave it.
    var ownLeftItems: [UIBarButtonItem] {
        return (leftBarButtonItems ?? []).filter { !StackBack.isStackBack($0) }
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the actions at the end of a conversation's header, drawn on the bar itself
    /// (AirHeaderActions, which KhandaqNavigationBar stands at the kit's place while this item is on top). Nil: none.
    var drawnTrailingActions: AirHeaderActions? {
        get {
            return objc_getAssociatedObject(self, &drawnTrailingActionsKey) as? AirHeaderActions
        }
        set {
            guard newValue !== drawnTrailingActions else {
                return
            }
            objc_setAssociatedObject(self, &drawnTrailingActionsKey, newValue, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
            NotificationCenter.default.post(name: StackBack.didChange, object: self)
        }
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the actions at the end of a conversation's header, items[0] at the end of the
    /// bar as rightBarButtonItems has it. On iOS 26 and before they are the bar's own items; on iOS 27 the system's bar
    /// stands its items 16 from its edge and further apart (the "⋯" 12 points and the call 18 further in than on 26.5,
    /// on 402 points), and no setting of the bar or of an item moves them, so they are drawn on the bar at the kit's
    /// place, the last 6 from the edge (AirHeaderActions). Made again only when the items themselves change.
    func setHeaderActions(_ items: [UIBarButtonItem]) {
        if #available(iOS 27.0, *) {
            if !(rightBarButtonItems ?? []).isEmpty {
                rightBarButtonItems = nil
            }
            let current = drawnTrailingActions?.items ?? []
            guard current.count != items.count || zip(current, items).contains(where: { $0 !== $1 }) else {
                return
            }
            drawnTrailingActions = items.isEmpty ? nil : AirHeaderActions(items: items)
        }
        else {
            rightBarButtonItems = items
        }
    }

    /// The actions at the end of the header as setHeaderActions gave them: drawn on iOS 27, the bar's items before.
    var headerActions: [UIBarButtonItem] {
        return drawnTrailingActions?.items ?? rightBarButtonItems ?? []
    }
}

/// KHANDAQ: keeps the interactive swipe back of a stack whose back button is ours (StackBack): UIKit allows it only
/// while its own back button stands. The swipe begins while the screen on top has a way back (the stack's back item or
/// one its title draws), nothing else is moving, and there is a screen under it, which avoids the classic freeze of a
/// swipe at the root. One per stack (KhandaqNavigationController).
final class KhandaqPopGestureDelegate: NSObject, UIGestureRecognizerDelegate {
    private weak var navigationController: UINavigationController?

    init(navigationController: UINavigationController) {
        self.navigationController = navigationController
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        // UIKit's swipe does not begin under a hidden bar either. Nor while a change of the stack is on its way, or
        // waits for one to end (KhandaqNavigationController.isChangingStack): its pop would wait too, and the screen go
        // with no finger on it.
        guard let navigation = navigationController, navigation.viewControllers.count > 1,
              navigation.transitionCoordinator == nil, !navigation.isNavigationBarHidden,
              (navigation as? KhandaqNavigationController)?.isChangingStack != true else {
            return false
        }
        return StackBack.goesBack(on: navigation.navigationBar.items ?? [])
    }
}
