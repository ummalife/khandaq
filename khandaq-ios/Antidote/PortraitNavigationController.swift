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

    /// A screen of this bar shows or hides its way back (hidesStackBack), or its actions drawn on the bar change
    /// (drawnTrailingActions): the items are laid out again.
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
        keepDrawnActions()
    }

    // MARK: The actions drawn on the bar (iOS 27)

    /// KHANDAQ (iOS 27, 19.12.2026, main): the actions of the screen on top drawn on the bar (AirHeaderActions): the last
    /// 6 from the bar's end edge within its safe area, on the row of the title, mirrored right to left. They come and go
    /// with their screen, faded along its transition as the bar fades its own items (stackChanged).
    private(set) weak var shownActions: AirHeaderActions?
    /// While a transition of the stack runs its course, the actions follow its end, not the items of each frame.
    private var actionsFollowTransition = false

    /// The actions `item` stands on the bar: none while its search is open, whose field takes the bar.
    private func drawnActions(of item: UINavigationItem?) -> AirHeaderActions? {
        guard let item = item, item.searchController?.isActive != true else {
            return nil
        }
        return item.drawnTrailingActions
    }

    /// The item of the screen on top of the stack, as the stack stands (a swipe back given up keeps the screen it
    /// started from); a bar out of a stack has its own top item.
    private var stackTopItem: UINavigationItem? {
        if let stack = delegate as? UINavigationController {
            return stack.topViewController?.navigationItem
        }
        return topItem
    }

    /// The stack changed, or the actions of its screen on top did (KhandaqNavigationController, layoutSubviews): the
    /// actions of the screen that comes fade in along the transition and those of the screen that goes fade out, as the
    /// bar fades its own items; when it ends they stand as the stack ended, a swipe back given up included.
    func stackChanged(along coordinator: UIViewControllerTransitionCoordinator?) {
        let outgoing = shownActions
        let incoming = drawnActions(of: stackTopItem)
        guard incoming !== outgoing || (incoming != nil && incoming?.superview !== self) else {
            return
        }
        guard let coordinator = coordinator, coordinator.isAnimated, window != nil else {
            settleDrawnActions()
            return
        }
        if let incoming = incoming, incoming.superview !== self {
            incoming.alpha = 0
            addSubview(incoming)
        }
        if let incoming = incoming {
            place(incoming)
        }
        shownActions = incoming
        actionsFollowTransition = true
        let ended: (UIViewControllerTransitionCoordinatorContext) -> Void = { [weak self] _ in
            self?.actionsFollowTransition = false
            self?.settleDrawnActions()
        }
        // Each in its own view, out of the transition's container: a swipe back drives the fade with the finger, as it
        // drives the bar's own items, and gives it back when it is given up.
        var alongside = false
        if let incoming = incoming {
            alongside = coordinator.animateAlongsideTransition(in: incoming, animation: { _ in
                incoming.alpha = 1
            }, completion: ended)
        }
        if let outgoing = outgoing, outgoing !== incoming {
            let fades = coordinator.animateAlongsideTransition(in: outgoing, animation: { _ in
                outgoing.alpha = 0
            }, completion: alongside ? nil : ended)
            alongside = alongside || fades
        }
        // A transition that takes no animation along (one already over) leaves the actions as the stack ends.
        if !alongside {
            actionsFollowTransition = false
            settleDrawnActions()
        }
    }

    private func keepDrawnActions() {
        if !actionsFollowTransition {
            let wanted = drawnActions(of: stackTopItem)
            if wanted !== shownActions || (wanted != nil && wanted?.superview !== self) {
                stackChanged(along: (delegate as? UINavigationController)?.transitionCoordinator)
            }
        }
        for case let actions as AirHeaderActions in subviews {
            place(actions)
        }
        if let shown = shownActions, shown.superview === self, subviews.last !== shown {
            bringSubview(toFront: shown)
        }
    }

    /// The actions of the screen on top stand whole; any others go.
    private func settleDrawnActions() {
        let wanted = drawnActions(of: stackTopItem)
        for case let actions as AirHeaderActions in subviews where actions !== wanted {
            actions.removeFromSuperview()
            actions.alpha = 1
        }
        shownActions = wanted
        guard let actions = wanted else {
            return
        }
        if actions.superview !== self {
            addSubview(actions)
        }
        actions.alpha = 1
        place(actions)
    }

    private func place(_ actions: AirHeaderActions) {
        let width = actions.preferredWidth
        let side = KQSize.targetIos
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let x = rightToLeft ? safeAreaInsets.left + KQSpace.x6 : bounds.width - safeAreaInsets.right - KQSpace.x6 - width
        let frame = CGRect(x: x, y: titleRowMidY(of: actions) - side / 2, width: width, height: side)
        if actions.frame != frame {
            actions.frame = frame
        }
    }

    /// The middle of the row of the title on the bar: a bar that holds a search field under the row is taller. The bar
    /// lays out its own views before they lay out theirs, so the view of the bar that holds the title is laid out
    /// first: read before, a new title stood with its middle on the bar's top edge, and nothing laid the bar out again
    /// (the actions of a person stood 22 above the row, iOS 27.2, 20.12.2026).
    private func titleRowMidY(of actions: AirHeaderActions) -> CGFloat {
        let owner = items?.first { $0.drawnTrailingActions === actions } ?? topItem
        if let title = owner?.ownLeftItems.first?.customView, title.isDescendant(of: self) {
            var holder: UIView = title
            while let parent = holder.superview, parent !== self {
                holder = parent
            }
            holder.layoutIfNeeded()
            let middle = title.convert(title.bounds, to: self).midY
            if title.bounds.height > 0, middle > 0, middle < bounds.height {
                return middle
            }
        }
        return min(bounds.height, KhandaqNavigationBar.rowHeight) / 2
    }

    /// The height of the row of the title: the bar of iOS 27.2 is 54 tall and its row the 44 at its top, the title's
    /// middle 22 from the top as on iOS 26.5 (measured 20.12.2026).
    static let rowHeight: CGFloat = 44

    /// The actions stand at the bar's end edge in the direction the bar is given (AppLanguage: as it comes into a
    /// window); one given later lays them out again.
    override var semanticContentAttribute: UISemanticContentAttribute {
        didSet {
            if semanticContentAttribute != oldValue {
                setNeedsLayout()
            }
        }
    }

    /// VoiceOver reads the drawn actions right after the row of the title (the way back and the name), before a search
    /// field under the row, whatever the bar stands where.
    override var accessibilityElements: [Any]? {
        get {
            guard let shown = shownActions, shown.superview === self, shown.alpha > 0 else {
                return super.accessibilityElements
            }
            var elements: [Any] = subviews.filter { !($0 is AirHeaderActions) }
            let title = stackTopItem?.ownLeftItems.first?.customView
            let row = elements.firstIndex { element in
                guard let title = title, let view = element as? UIView else {
                    return false
                }
                return title.isDescendant(of: view)
            }
            elements.insert(shown, at: row.map { $0 + 1 } ?? elements.count)
            return elements
        }
        set {
            super.accessibilityElements = newValue
        }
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
    /// KHANDAQ (iOS 27, 19.12.2026): so do the actions drawn on the bar (KhandaqNavigationBar.stackChanged).
    private func tellTabs() {
        (tabBarController as? AirTabsController)?.stackChanged(self)
        (navigationBar as? KhandaqNavigationBar)?.stackChanged(along: transitionCoordinator)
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
