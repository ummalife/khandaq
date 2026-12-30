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

    // MARK: The touch held over the bar (APP-13 i23)

    /// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): what holds the bar's touch, held weakly: the dimming of a
    /// circle's overlay over the bar while it stands (VideoMessageSession.coverTheBar), as Android's toolbar stands
    /// under its overlay. While one holds it the bar and all on it take no touch, whatever UIKit sets the bar's own
    /// touch to: after a swipe back given up UIKit had given it back, the dimming still over the bar (seen on the
    /// simulator, 28.12.2026), so isUserInteractionEnabled is left to UIKit.
    private let touchHolders = NSHashTable<AnyObject>.weakObjects()

    /// `holder` holds the bar's touch until it lets it go (letTouch) or is gone.
    func holdTouch(by holder: AnyObject) {
        touchHolders.add(holder)
    }

    func letTouch(by holder: AnyObject) {
        touchHolders.remove(holder)
    }

    /// Something holds the bar's touch.
    var touchHeld: Bool {
        return !touchHolders.allObjects.isEmpty
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        return touchHeld ? nil : super.hitTest(point, with: event)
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

/// KHANDAQ (23.12.2026, TestFlight 1.4.34): a screen of one thing, a chat or a contact. While a change of its stack
/// runs its course, a second screen of the same thing pushed over it (a second tap on a row) is the first one again,
/// and the stack does not push it (KhandaqNavigationController).
protocol StackScreenSubject: AnyObject {
    /// The thing the screen shows, as "chat:" and the key of the chat; nil for nothing of the kind.
    var stackSubject: String? { get }
}

/// A change of a stack asked for while another runs its course (KhandaqNavigationController). A screen to go back to
/// is held weakly: one gone in the meantime is not gone back to, and the step keeps it no longer.
private enum StackStep {
    case push(UIViewController, animated: Bool)
    case pop(animated: Bool)
    case popTo(WeakViewController, animated: Bool)
    case popToRoot(animated: Bool)
    case set([UIViewController], animated: Bool)
}

private final class WeakViewController {
    weak var controller: UIViewController?

    init(_ controller: UIViewController) {
        self.controller = controller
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

    // MARK: The status bar

    /// KHANDAQ (task 56, APP-15 level 2b): the icons of the status bar over the bar of the stack, which stands under
    /// it: by a person's bars on the side on the screen, else the system's (ThemeChrome.statusBarStyle).
    override var preferredStatusBarStyle: UIStatusBarStyle {
        return ThemeChrome.statusBarStyle(for: traitCollection)
    }

    /// With its bar hidden the screen on top says what the status bar is, as UIKit asks it then: the list of chats
    /// under its own top, a call.
    override var childViewControllerForStatusBarStyle: UIViewController? {
        return isNavigationBarHidden ? topViewController : nil
    }

    override func setNavigationBarHidden(_ hidden: Bool, animated: Bool) {
        super.setNavigationBarHidden(hidden, animated: animated)
        setNeedsStatusBarAppearanceUpdate()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.userInterfaceStyle != traitCollection.userInterfaceStyle {
            setNeedsStatusBarAppearanceUpdate()
        }
    }

    /// The kit's back item of the screen on top (StackBack): back to the screen under it, as the system's back button.
    @objc func goBackFromTheBar() {
        popViewController(animated: true)
    }

    // MARK: One change of the stack at a time

    /// KHANDAQ (23.12.2026, TestFlight 1.4.34): the changes of the stack asked for while another runs its course,
    /// taken in their order once it has ended. UIKit keeps a push or a pop asked for in the middle of a transition for
    /// later and starts it from a layout pass, and there its transition added a view to itself and stopped the app
    /// ("Can't add self as subview", iOS 17.7): a screen pushed again by a second tap on its row, a tap during the
    /// animation of another screen, a pop and a push in one turn.
    private var waitingSteps: [StackStep] = []
    /// From an animated change asked of UIKit until its transition has ended: UIKit may start it at the next layout
    /// pass only, with no transition coordinator to ask until then.
    private var changeInFlight = false
    /// The transition whose end the stack waits for.
    private weak var awaitedTransition: UIViewControllerTransitionCoordinator?
    private var lookingAgain = false
    /// The waiting steps are being taken: a change asked for meanwhile (by a screen as it comes) waits for its turn.
    private var takingSteps = false
    /// What runs once the stack has no change in flight or waiting (afterChanges).
    private var afterChangesWork: [() -> Void] = []

    /// A change of the stack runs its course, or waits for one to end: another asked for now waits too (and the swipe
    /// back does not begin, KhandaqPopGestureDelegate).
    var isChangingStack: Bool {
        return inFlight || !waitingSteps.isEmpty
    }

    private var inFlight: Bool {
        return changeInFlight || stackTransition != nil
    }

    /// The screen on top once the changes asked for are taken: a screen whose push waits is on top already for the one
    /// who pushed it (ChatsTabCoordinator.activeChatController).
    var comingTopViewController: UIViewController? {
        return comingStack.last
    }

    /// Runs `work` on a later turn of the main queue once the stack has no change in flight or waiting: the screens the
    /// changes asked for take away are gone (AirContactRemoval.afterTransition).
    func afterChanges(_ work: @escaping () -> Void) {
        guard isChangingStack else {
            DispatchQueue.main.async(execute: work)
            return
        }
        afterChangesWork.append(work)
        awaitTheChange()
    }

    deinit {
        // Work waiting for the changes runs even when the stack goes before they end (a contact to remove).
        afterChangesWork.forEach { DispatchQueue.main.async(execute: $0) }
    }

    /// The transition of this stack under way: a push or a pop of its screens, the swipe back too. A window presented
    /// over the stack, or one closing, is not one: a push right after it is taken at once, as before.
    private var stackTransition: UIViewControllerTransitionCoordinator? {
        guard let transition = transitionCoordinator else {
            return nil
        }
        let ends = [transition.viewController(forKey: .from), transition.viewController(forKey: .to)]
        return ends.contains { $0?.parent === self } ? transition : nil
    }

    override func pushViewController(_ viewController: UIViewController, animated: Bool) {
        guard !isChangingStack else {
            // A screen the stack will hold anyway, or a second screen of the thing it will show on top (a chat, a
            // contact), is the same screen asked for twice: the first one stands.
            if !repeats(viewController) {
                wait(.push(viewController, animated: animated))
            }
            return
        }
        // UIKit throws for a screen it already holds.
        guard !viewControllers.contains(where: { $0 === viewController }) else {
            return
        }
        pushNow(viewController, animated: animated)
    }

    override func popViewController(animated: Bool) -> UIViewController? {
        guard !isChangingStack else {
            wait(.pop(animated: animated))
            return nil
        }
        return popNow(animated: animated)
    }

    override func popToRootViewController(animated: Bool) -> [UIViewController]? {
        guard !isChangingStack else {
            wait(.popToRoot(animated: animated))
            return nil
        }
        return popToRootNow(animated: animated)
    }

    override func popToViewController(_ viewController: UIViewController, animated: Bool) -> [UIViewController]? {
        guard !isChangingStack else {
            wait(.popTo(WeakViewController(viewController), animated: animated))
            return nil
        }
        return popToNow(viewController, animated: animated)
    }

    // The property `viewControllers` sets the stack through this too.
    override func setViewControllers(_ viewControllers: [UIViewController], animated: Bool) {
        guard !isChangingStack else {
            wait(.set(viewControllers, animated: animated))
            return
        }
        setNow(viewControllers, animated: animated)
    }

    private func pushNow(_ viewController: UIViewController, animated: Bool) {
        if let below = topViewController {
            KhandaqNavigationController.givesOnlyTheChevron(below)
            viewController.hidesBottomBarWhenPushed = true
        }
        beginChange(animated: animated)
        super.pushViewController(viewController, animated: animated)
        changed()
    }

    private func popNow(animated: Bool) -> UIViewController? {
        beginChange(animated: animated)
        let popped = super.popViewController(animated: animated)
        changed()
        return popped
    }

    private func popToRootNow(animated: Bool) -> [UIViewController]? {
        beginChange(animated: animated)
        let popped = super.popToRootViewController(animated: animated)
        changed()
        return popped
    }

    private func popToNow(_ viewController: UIViewController, animated: Bool) -> [UIViewController]? {
        beginChange(animated: animated)
        let popped = super.popToViewController(viewController, animated: animated)
        changed()
        return popped
    }

    private func setNow(_ viewControllers: [UIViewController], animated: Bool) {
        viewControllers.dropLast().forEach(KhandaqNavigationController.givesOnlyTheChevron)
        viewControllers.dropFirst().forEach { $0.hidesBottomBarWhenPushed = true }
        beginChange(animated: animated)
        super.setViewControllers(viewControllers, animated: animated)
        changed()
    }

    /// An animated change of a stack on screen is in flight from before it is asked of UIKit: a change asked for by the
    /// screens it brings (as they load or appear) waits for its end.
    private func beginChange(animated: Bool) {
        if animated, viewIfLoaded?.window != nil {
            changeInFlight = true
        }
    }

    private func changed() {
        tellTabs()
        if changeInFlight {
            awaitTheChange()
        }
    }

    /// The stack as it stands once the waiting steps are taken.
    private var comingStack: [UIViewController] {
        var stack = viewControllers
        for step in waitingSteps {
            switch step {
                case let .push(controller, _):
                    stack.append(controller)
                case .pop:
                    if stack.count > 1 {
                        stack.removeLast()
                    }
                case let .popTo(target, _):
                    if let controller = target.controller, let index = stack.firstIndex(where: { $0 === controller }) {
                        stack = Array(stack[...index])
                    }
                case .popToRoot:
                    stack = Array(stack.prefix(1))
                case let .set(controllers, _):
                    stack = controllers
            }
        }
        return stack
    }

    /// `controller` is a screen the stack will hold, or a screen of the thing the screen it will show on top is of.
    private func repeats(_ controller: UIViewController) -> Bool {
        let coming = comingStack
        if coming.contains(where: { $0 === controller }) {
            return true
        }
        guard let subject = (controller as? StackScreenSubject)?.stackSubject else {
            return false
        }
        return (coming.last as? StackScreenSubject)?.stackSubject == subject
    }

    private func wait(_ step: StackStep) {
        waitingSteps.append(step)
        takeWaitingSteps()
    }

    /// Takes the waiting steps in their order, each once the change before it has ended. A step is taken on the stack
    /// as it stands then: a swipe back given up has put its screen back, a screen gone is not gone back to.
    private func takeWaitingSteps() {
        guard !takingSteps else {
            return
        }
        takingSteps = true
        defer {
            takingSteps = false
        }
        while !waitingSteps.isEmpty {
            guard !inFlight else {
                awaitTheChange()
                return
            }
            switch waitingSteps.removeFirst() {
                case let .push(controller, animated):
                    if !viewControllers.contains(where: { $0 === controller }) {
                        pushNow(controller, animated: animated)
                    }
                case let .pop(animated):
                    _ = popNow(animated: animated)
                case let .popTo(target, animated):
                    if let controller = target.controller, viewControllers.contains(where: { $0 === controller }) {
                        _ = popToNow(controller, animated: animated)
                    }
                case let .popToRoot(animated):
                    _ = popToRootNow(animated: animated)
                case let .set(controllers, animated):
                    setNow(controllers, animated: animated)
            }
        }
    }

    /// Waits for the end of the change in flight: told by its transition once UIKit has one, and looked at again a
    /// moment later whatever comes (UIKit may start the change at the next layout pass only, a change that does not
    /// animate after all has no transition, and a transition that will not take a completion still ends).
    private func awaitTheChange() {
        if let transition = stackTransition, transition !== awaitedTransition {
            awaitedTransition = transition
            transition.animate(alongsideTransition: nil) { [weak self] _ in
                // UIKit settles the stack after the completions of its transition (a swipe back given up puts its
                // screen back): the next turn of the main queue finds the stack as it stays.
                DispatchQueue.main.async {
                    self?.changeEnded()
                }
            }
        }
        guard !lookingAgain else {
            return
        }
        lookingAgain = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { [weak self] in
            self?.lookingAgain = false
            self?.changeEnded()
        }
    }

    private func changeEnded() {
        guard changeInFlight || !waitingSteps.isEmpty || !afterChangesWork.isEmpty else {
            return
        }
        guard stackTransition == nil else {
            awaitTheChange()
            return
        }
        changeInFlight = false
        awaitedTransition = nil
        takeWaitingSteps()
        guard !isChangingStack, !afterChangesWork.isEmpty else {
            return
        }
        let work = afterChangesWork
        afterChangesWork = []
        work.forEach { DispatchQueue.main.async(execute: $0) }
    }

    /// KHANDAQ (iOS 27, 18.12.2026): the kit's bar of the tabs (AirTabBar) comes or goes with the root of the stack.
    /// KHANDAQ (iOS 27, 19.12.2026): so do the actions drawn on the bar (KhandaqNavigationBar.stackChanged).
    private func tellTabs() {
        (tabBarController as? AirTabsController)?.stackChanged(self)
        (navigationBar as? KhandaqNavigationBar)?.stackChanged(along: transitionCoordinator)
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

/// KHANDAQ (task 56, APP-15 level 2b): the root of the app on an iPad, its first column the list of chats. The status
/// bar takes its icons from that column, whose bar stands under it.
final class KhandaqSplitViewController: UISplitViewController {
    override var childViewControllerForStatusBarStyle: UIViewController? {
        return viewControllers.first
    }
}
