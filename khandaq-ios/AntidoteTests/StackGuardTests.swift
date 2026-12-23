// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (23.12.2026, TestFlight 1.4.34): a stack takes one change at a time (KhandaqNavigationController). UIKit keeps
 a push or a pop asked for in the middle of a transition for later and starts it from a layout pass, where its
 transition added a view to itself and stopped the app ("Can't add self as subview"). A change asked for while another
 runs its course waits for its end and is taken then, in its order, on the stack as it stands; the same screen asked
 for twice (the same screen, or a second screen of the chat or the contact coming on top) is shown once.

 Each stack stands in a window of the app's scene with animations on, and is watched as the run loop turns: an
 Objective-C exception UIKit throws on the way, from a call or from a layout pass, fails the test where the app stopped.
 */
final class StackGuardTests: XCTestCase {
    private var window: UIWindow?
    private var animationsWere = true

    override func setUp() {
        super.setUp()
        animationsWere = UIView.areAnimationsEnabled
        UIView.setAnimationsEnabled(true)
    }

    override func tearDown() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        UIView.setAnimationsEnabled(animationsWere)
        super.tearDown()
    }

    // MARK: - The same screen twice

    /// A screen pushed again while its push runs its course (a second tap on its row): UIKit throws for a screen it holds
    /// ("Pushing the same view controller instance more than once"); the stack shows it once.
    func testTheSameScreenPushedTwiceIsShownOnce() throws {
        let root = Screen("root")
        let stack = try host([root])
        let chat = Screen("chat")
        try act {
            stack.pushViewController(chat, animated: true)
            stack.pushViewController(chat, animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, chat])
    }

    /// A second screen of the chat whose screen is being pushed (a second tap on its row makes another) is not pushed.
    /// Once the first has come, nothing is in flight, and the chat's screen may be pushed over it again.
    func testASecondScreenOfTheChatBeingPushedIsNotPushed() throws {
        let root = Screen("root")
        let stack = try host([root])
        let first = Screen("chat", subject: "chat:1")
        try act {
            stack.pushViewController(first, animated: true)
            stack.pushViewController(Screen("chat again", subject: "chat:1"), animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, first])

        let again = Screen("chat again", subject: "chat:1")
        try act {
            stack.pushViewController(again, animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, first, again])
    }

    // MARK: - Changes in their order

    /// A screen pushed while another is being pushed (a tap during its animation) comes once the first has come.
    func testAScreenPushedDuringAPushComesOnceTheFirstHasCome() throws {
        let log = Log()
        let root = Screen("root", log: log)
        let stack = try host([root])
        let chat = Screen("chat", subject: "chat:1", log: log)
        let card = Screen("card", subject: "contact:1", log: log)
        try act {
            stack.pushViewController(chat, animated: true)
            stack.pushViewController(card, animated: true)
        }
        XCTAssertEqual(stack.viewControllers, [root, chat], "the card waits for the chat")
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, chat, card])
        XCTAssertEqual(log.lines.filter { !$0.hasPrefix("root") }, ["chat comes", "chat came", "card comes", "card came"])
    }

    /// A pop and a push asked for together (a screen put in the place of another) are taken in their order: the screen
    /// on top goes, the new one comes over the one under it, and the one that went is let go. The test holds it in a
    /// pool of its own, gone with what UIKit left in it on the way, so only the stack could hold it after.
    func testAPopAndAPushTogetherPutTheNewScreenInThePlaceOfTheOld() throws {
        weak var gone: Screen?
        try autoreleasepool {
            let root = Screen("root")
            let chat = Screen("chat")
            let card = Screen("card")
            gone = chat
            let stack = try host([root, chat])
            try act {
                _ = stack.popViewController(animated: true)
                stack.pushViewController(card, animated: true)
            }
            try settle(stack)
            XCTAssertEqual(stack.viewControllers, [root, card])
        }
        XCTAssertTrue(try turn(until: { gone == nil }), "the stack keeps the screen that went")
    }

    /// A screen pushed and popped together (a tap on a row and a tap back at once) leaves the stack as it was.
    func testAScreenPushedAndPoppedTogetherLeavesTheStackAsItWas() throws {
        let root = Screen("root")
        let stack = try host([root])
        try act {
            stack.pushViewController(Screen("chat"), animated: true)
            _ = stack.popViewController(animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root])
    }

    /// The screen on top popped and pushed again together comes back on top.
    func testTheScreenOnTopPoppedAndPushedAgainTogetherComesBack() throws {
        let root = Screen("root")
        let chat = Screen("chat")
        let stack = try host([root, chat])
        try act {
            _ = stack.popViewController(animated: true)
            stack.pushViewController(chat, animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, chat])
    }

    /// A stack set while a push runs its course (another conversation opened from a notice), and a push after it, are
    /// taken in their order once the push has ended.
    func testAStackSetDuringAPushIsSetInItsTurn() throws {
        let root = Screen("root")
        let stack = try host([root])
        let other = Screen("other chat", subject: "chat:2")
        let card = Screen("card", subject: "contact:2")
        try act {
            stack.pushViewController(Screen("chat", subject: "chat:1"), animated: true)
            stack.setViewControllers([root, other], animated: false)
            stack.pushViewController(card, animated: true)
        }
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, other, card])
    }

    // MARK: - A window over the stack

    /// A push right after a window over the stack has closed (in the completion of its dismissal, as the app's screens
    /// push) is taken; so is one asked for while it closes, which is no change of the stack.
    func testAPushRightAfterAWindowOverTheStackClosesIsTaken() throws {
        let root = Screen("root")
        let stack = try host([root])
        let card = Screen("card")
        try present(over: stack)
        try act {
            stack.dismiss(animated: true) {
                stack.pushViewController(card, animated: true)
            }
        }
        XCTAssertTrue(try turn(until: { stack.presentedViewController == nil && stack.viewControllers.last === card }),
                      "the push after the window closed was not taken")
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, card])

        let chat = Screen("chat")
        try present(over: stack)
        try act {
            stack.dismiss(animated: true)
            stack.pushViewController(chat, animated: true)
        }
        XCTAssertTrue(try turn(until: { stack.presentedViewController == nil }), "the window did not close")
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, card, chat])
    }

    // MARK: - The swipe back

    /// A push asked for during a swipe back waits for the swipe. The swipe given up halfway puts its screen back, and the
    /// push comes over it, on the stack as it stands then; nothing waits on after it.
    func testAPushDuringASwipeBackGivenUpComesOverTheScreenTheSwipeKept() throws {
        let root = Screen("root")
        let chat = Screen("chat", subject: "chat:1")
        let card = Screen("card", subject: "contact:1")
        let stack = try host([root, chat, card])
        let swipe = SwipeBack()
        stack.delegate = swipe
        defer {
            stack.delegate = nil
        }

        var popped: UIViewController?
        try act {
            popped = stack.popViewController(animated: true)
        }
        XCTAssertTrue(popped === card)
        XCTAssertTrue(try turn(until: { swipe.began }), "the swipe did not begin")
        swipe.interaction.update(0.4)

        let other = Screen("other")
        try act {
            stack.pushViewController(other, animated: true)
        }
        XCTAssertFalse(stack.viewControllers.contains(other), "the push did not wait for the swipe")
        XCTAssertTrue(stack.isChangingStack)

        swipe.interaction.cancel()
        try settle(stack)
        XCTAssertEqual(stack.viewControllers, [root, chat, card, other])
    }

    // MARK: - What the stack keeps

    /// A stack that goes while a push waits keeps neither itself nor the screen it was to push. Its window goes as UIKit
    /// ends the push before (in the completion of its transition, which then holds nothing more), while the card still
    /// waits; the stack takes the card out of the window, and once the test lets go of it nothing holds the stack or its
    /// screens.
    func testAStackThatGoesWhileAPushWaitsKeepsNothing() throws {
        weak var goneStack: KhandaqNavigationController?
        weak var goneCard: Screen?
        try autoreleasepool {
            let stack = try host([Screen("root")])
            let card = Screen("card")
            goneStack = stack
            goneCard = card
            var started: UIViewControllerTransitionCoordinator?
            try act {
                stack.pushViewController(Screen("chat"), animated: true)
                stack.pushViewController(card, animated: true)
                started = stack.transitionCoordinator
            }
            XCTAssertFalse(stack.viewControllers.contains(card), "the card does not wait")
            if started == nil {
                // UIKit may start the push at the next layout pass.
                _ = try turn(until: { stack.transitionCoordinator != nil })
                started = autoreleasepool { stack.transitionCoordinator }
            }
            let transition = try XCTUnwrap(started, "UIKit has no transition of the push")
            started = nil
            var waitedAsItWent = false
            transition.animate(alongsideTransition: nil) { _ in
                // UIKit ends the push of the chat here; the stack takes the card on a later turn.
                waitedAsItWent = stack.isChangingStack && !stack.viewControllers.contains(card)
                self.window?.rootViewController = nil
                self.window?.isHidden = true
            }
            XCTAssertTrue(try turn(until: { stack.viewIfLoaded?.window == nil && !stack.isChangingStack }),
                          "the stack out of its window did not take the push that waited")
            XCTAssertTrue(waitedAsItWent, "the card did not wait as the window went")
            XCTAssertTrue(stack.viewControllers.last === card, "the push that waited was not taken")
            window = nil
        }
        let released = try turn(until: { goneStack == nil && goneCard == nil })
        XCTAssertTrue(released, "the stack or the card it waited with stays: " + state(of: goneStack, card: goneCard))
    }

    // MARK: - Helpers

    /// What still holds on in a stack that was to go, for the message of a failure.
    private func state(of stack: KhandaqNavigationController?, card: UIViewController?) -> String {
        return autoreleasepool {
            guard let stack = stack else {
                return "the stack went, the card " + (card == nil ? "went" : "stays")
            }
            let transition = stack.transitionCoordinator == nil ? "no transition" : "a transition of UIKit"
            let changing = stack.isChangingStack ? "a change on its way" : "no change on its way"
            return "the stack stays with \(stack.viewControllers.count) screens, \(changing), \(transition)"
        }
    }

    /// `screens` as the stack of a window of the app's scene (a window of no scene never shows, and its screens never
    /// appear), come whole. What UIKit leaves to the pool on the way goes in a pool of its own, not in the one of the
    /// test, which goes only after it: there it would hold the screens as long as the test runs.
    private func host(_ screens: [UIViewController]) throws -> KhandaqNavigationController {
        return try autoreleasepool {
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                      "the app has no scene")
            let root = try XCTUnwrap(screens.first)
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            let stack = KhandaqNavigationController(rootViewController: root)
            stack.setViewControllers(screens, animated: false)
            window.rootViewController = stack
            window.isHidden = false
            window.layoutIfNeeded()
            self.window = window
            try settle(stack)
            return stack
        }
    }

    /// A window presented over the stack, come whole.
    private func present(over stack: KhandaqNavigationController) throws {
        let sheet = UIViewController()
        try act {
            stack.present(sheet, animated: false)
        }
        XCTAssertTrue(try turn(until: { stack.presentedViewController === sheet && stack.transitionCoordinator == nil }),
                      "the window did not come")
    }

    /// Turns the run loop until the stack has no change in flight or waiting and UIKit no transition of it, and still
    /// has none a moment later (UIKit starts a change it kept for later from a layout pass).
    private func settle(_ stack: KhandaqNavigationController, file: StaticString = #filePath, line: UInt = #line) throws {
        let still = { !stack.isChangingStack && stack.transitionCoordinator == nil }
        var settled = false
        let deadline = Date().addingTimeInterval(Self.patience)
        while !settled && Date() < deadline {
            guard try turn(file: file, line: line, until: still) else {
                break
            }
            try act(file: file, line: line) {
                RunLoop.main.run(until: Date().addingTimeInterval(0.1))
            }
            settled = autoreleasepool(invoking: still)
        }
        XCTAssertTrue(settled, "the stack did not settle", file: file, line: line)
    }

    /// How long a wait may take: a run on a busy machine gets its time, and a passing test takes none of it.
    private static let patience: TimeInterval = 10

    /// Turns the main run loop until `done`, `patience` at most. `done` is asked in a pool of its own: what UIKit
    /// leaves to the pool as it answers (a transition, the screens it holds) goes at once.
    private func turn(file: StaticString = #filePath, line: UInt = #line, until done: () -> Bool) throws -> Bool {
        let deadline = Date().addingTimeInterval(Self.patience)
        while !autoreleasepool(invoking: done) {
            guard Date() < deadline else {
                return false
            }
            try act(file: file, line: line) {
                RunLoop.main.run(until: Date().addingTimeInterval(0.02))
            }
        }
        return true
    }

    /// Runs `body`: an Objective-C exception it throws, or a layout pass it turns throws, fails the test where the app
    /// stopped. What UIKit leaves to the pool on the way goes with it, as at the end of a turn of the run loop.
    private func act(file: StaticString = #filePath, line: UInt = #line, _ body: @escaping () -> Void) throws {
        if let exception = try objcException(in: { autoreleasepool(invoking: body) }) {
            XCTFail("UIKit stopped the app: \(exception.name.rawValue), \(exception.reason ?? "")", file: file, line: line)
        }
    }

    /// The Objective-C exception `body` throws, nil if none: the app's ExceptionHandling catches it, found at run time as
    /// the app's classes are (appClass).
    private func objcException(in body: @escaping () -> Void) throws -> NSException? {
        typealias TryCatch = @convention(c) (AnyClass, Selector, @convention(block) () -> Void,
                                             @convention(block) (NSException) -> Void) -> Void
        let handling: AnyClass = try XCTUnwrap(NSClassFromString("ExceptionHandling"), "the app has no ExceptionHandling")
        let selector = NSSelectorFromString("tryWithBlock:catch:")
        let method = try XCTUnwrap(class_getClassMethod(handling, selector), "ExceptionHandling has no tryWithBlock:catch:")
        var caught: NSException?
        unsafeBitCast(method_getImplementation(method), to: TryCatch.self)(handling, selector, body, { caught = $0 })
        return caught
    }
}

/// A screen of the tests: it tells when it comes and when it has come, and of what thing it is a screen.
private final class Screen: UIViewController, StackScreenSubject {
    let stackSubject: String?
    private let log: Log?

    init(_ name: String, subject: String? = nil, log: Log? = nil) {
        self.stackSubject = subject
        self.log = log
        super.init(nibName: nil, bundle: nil)
        title = name
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        log?.lines.append("\(title ?? "") comes")
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        log?.lines.append("\(title ?? "") came")
    }
}

private final class Log {
    var lines: [String] = []
}

/// The swipe back of the tests: a pop the test drives by hand, as a finger drives UIKit's, and gives up.
private final class SwipeBack: NSObject, UINavigationControllerDelegate, UIViewControllerAnimatedTransitioning {
    let interaction = UIPercentDrivenInteractiveTransition()
    private(set) var began = false

    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController,
                              to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        return operation == .pop ? self : nil
    }

    func navigationController(_ navigationController: UINavigationController,
                              interactionControllerFor animationController: UIViewControllerAnimatedTransitioning)
        -> UIViewControllerInteractiveTransitioning? {
        return interaction
    }

    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return 0.3
    }

    func animateTransition(using transitionContext: UIViewControllerContextTransitioning) {
        began = true
        guard let from = transitionContext.view(forKey: .from), let to = transitionContext.view(forKey: .to),
              let coming = transitionContext.viewController(forKey: .to) else {
            transitionContext.completeTransition(false)
            return
        }
        to.frame = transitionContext.finalFrame(for: coming)
        transitionContext.containerView.insertSubview(to, belowSubview: from)
        UIView.animate(withDuration: transitionDuration(using: transitionContext), delay: 0, options: .curveLinear,
                       animations: {
            from.transform = CGAffineTransform(translationX: from.bounds.width, y: 0)
        }, completion: { _ in
            from.transform = .identity
            transitionContext.completeTransition(!transitionContext.transitionWasCancelled)
        })
    }
}
