// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (09.12.2026): every navigation stack of the app. A screen under another gives it only the chevron to go
/// back, never the system's word: UIKit has no words in 18 of the app's 37 languages (fa, uz, ky, tg, az, tk, bs, sq,
/// sw, am, so, ha, ps, ku, pnb, sd, ug, yo) and says "Back" in English there, nor does it follow a language picked in
/// the app. The chevron is named by the screen's title, or by our "Back" when it has none: VoiceOver says that name,
/// and the menu of a long press on the chevron lists it. KHANDAQ (redesign v2, the tabs): in a tab, the bar of the
/// tabs stands under the root of the stack only; a screen above it hides the bar, as on Android, where a chat, a
/// section of Settings and My profile open over the tabs.
/// KHANDAQ (iOS 27, 18.12.2026): the bar of the app's stacks. iOS 26 and later put every button of a navigation bar on
/// a glass plate of its own, and iOS 27 does so whatever UIDesignRequiresCompatibility asks (the owner's iPhone, 18.12):
/// the kit's buttons stand on the bar itself, so each is laid out without it (hidesSharedBackground). KHANDAQ (iOS 27,
/// 19.12.2026): its way back is the kit's back item, not the system's back button (StackBack).
final class KhandaqNavigationBar: UINavigationBar {
    override init(frame: CGRect) {
        super.init(frame: frame)
        listenForTheWayBack()
    }

    required init?(coder aDecoder: NSCoder) {
        super.init(coder: aDecoder)
        listenForTheWayBack()
    }

    private func listenForTheWayBack() {
        NotificationCenter.default.addObserver(self, selector: #selector(wayBackChanged(_:)), name: StackBack.didChange, object: nil)
    }

    /// A screen of this bar shows or hides its way back (hidesStackBack): the items are laid out again.
    @objc private func wayBackChanged(_ note: Notification) {
        guard let item = note.object as? UINavigationItem, items?.contains(where: { $0 === item }) ?? false else {
            return
        }
        setNeedsLayout()
    }

    /// The items of the bar whose buttons it hears change, and what it hears with (watchItems).
    private var watched: [(item: WeakNavigationItem, watches: [NSKeyValueObservation])] = []

    /// KHANDAQ (iOS 27, 19.12.2026): a screen that sets its buttons again (the title of a conversation does each time it
    /// changes size) has them laid out in the bar's content without this bar's layoutSubviews (measured on iOS 26.5 and
    /// 27.2): its new items stood without the kit's back item and on a glass plate until something else laid the bar out.
    /// So the bar hears the buttons of its items change and lays itself out again.
    private func watchItems() {
        let current = items ?? []
        guard watched.count != current.count || zip(watched, current).contains(where: { $0.item.item !== $1 }) else {
            return
        }
        watched = current.map { item -> (item: WeakNavigationItem, watches: [NSKeyValueObservation]) in
            let changed: (UINavigationItem) -> Void = { [weak self] _ in
                self?.setNeedsLayout()
            }
            return (WeakNavigationItem(item), [
                item.observe(\.leftBarButtonItems) { item, _ in changed(item) },
                item.observe(\.rightBarButtonItems) { item, _ in changed(item) },
                item.observe(\.leftItemsSupplementBackButton) { item, _ in changed(item) },
            ])
        }
    }

    override func layoutSubviews() {
        watchItems()
        StackBack.keep(on: self)
        if #available(iOS 26.0, *) {
            for item in items ?? [] {
                let back = [item.backBarButtonItem].compactMap { $0 }
                let buttons = (item.leftBarButtonItems ?? []) + (item.rightBarButtonItems ?? []) + back
                for button in buttons where !button.hidesSharedBackground {
                    button.hidesSharedBackground = true
                }
            }
        }
        super.layoutSubviews()
    }
}

/// A navigation item held weakly (KhandaqNavigationBar.watchItems).
private final class WeakNavigationItem {
    weak var item: UINavigationItem?

    init(_ item: UINavigationItem) {
        self.item = item
    }
}

class KhandaqNavigationController: UINavigationController {
    /// The app's stacks lay their bars out as the kit's (KhandaqNavigationBar): a stack made empty takes it by
    /// init(navigationBarClass:toolbarClass:) with nil or KhandaqNavigationBar.
    override init(rootViewController: UIViewController) {
        super.init(navigationBarClass: KhandaqNavigationBar.self, toolbarClass: nil)
        viewControllers = [rootViewController]
    }

    override init(navigationBarClass: AnyClass?, toolbarClass: AnyClass?) {
        super.init(navigationBarClass: navigationBarClass ?? KhandaqNavigationBar.self, toolbarClass: toolbarClass)
    }

    override init(nibName nibNameOrNil: String?, bundle nibBundleOrNil: Bundle?) {
        super.init(nibName: nibNameOrNil, bundle: nibBundleOrNil)
    }

    required init?(coder aDecoder: NSCoder) {
        super.init(coder: aDecoder)
    }

    /// KHANDAQ (iOS 27, 19.12.2026): the swipe back of a stack whose back button is the kit's (StackBack).
    private lazy var popGestureDelegate = KhandaqPopGestureDelegate(navigationController: self)

    override func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = popGestureDelegate
    }

    /// The kit's back item of the screen on top (StackBack): back to the screen under it, as the system's back button.
    @objc func goBackFromTheBar() {
        popViewController(animated: true)
    }

    override func pushViewController(_ viewController: UIViewController, animated: Bool) {
        if let below = topViewController {
            KhandaqNavigationController.givesOnlyTheChevron(below)
            viewController.hidesBottomBarWhenPushed = true
        }
        super.pushViewController(viewController, animated: animated)
        tellTabs()
    }

    override func popViewController(animated: Bool) -> UIViewController? {
        let popped = super.popViewController(animated: animated)
        tellTabs()
        return popped
    }

    override func popToRootViewController(animated: Bool) -> [UIViewController]? {
        let popped = super.popToRootViewController(animated: animated)
        tellTabs()
        return popped
    }

    override func popToViewController(_ viewController: UIViewController, animated: Bool) -> [UIViewController]? {
        let popped = super.popToViewController(viewController, animated: animated)
        tellTabs()
        return popped
    }

    /// KHANDAQ (iOS 27, 18.12.2026): the kit's bar of the tabs (AirTabBar) comes or goes with the root of the stack.
    private func tellTabs() {
        (tabBarController as? AirTabsController)?.stackChanged(self)
    }

    // The property `viewControllers` sets the stack through this too.
    override func setViewControllers(_ viewControllers: [UIViewController], animated: Bool) {
        viewControllers.dropLast().forEach(KhandaqNavigationController.givesOnlyTheChevron)
        viewControllers.dropFirst().forEach { $0.hidesBottomBarWhenPushed = true }
        super.setViewControllers(viewControllers, animated: animated)
        tellTabs()
    }

    /// The back button `controller` gives the screen over it: the chevron alone, named by its title or by our "Back".
    static func givesOnlyTheChevron(_ controller: UIViewController) {
        let item = controller.navigationItem
        item.backButtonDisplayMode = .minimal
        if item.backButtonTitle == nil, (controller.title ?? item.title ?? "").isEmpty {
            item.backButtonTitle = String(localized: "air_back")
        }
    }
}

class PortraitNavigationController: KhandaqNavigationController {
    override var shouldAutorotate : Bool {
        // KHANDAQ (task 23): upright on a phone; an iPad turns.
        return InterfaceIdiom.turnsOnTablet
    }

    override var supportedInterfaceOrientations : UIInterfaceOrientationMask {
        return InterfaceIdiom.uprightOnPhone
    }
}
