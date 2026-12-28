// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (APP-13 i7, docs/SPOKEN.md section 6; Android's snackbar, a live region a screen reader reads a moment after it
 comes, from the element as it is then): a toast says its words once it has shown, its fade in done, after what
 VoiceOver says, once. A toast another took the place of, or that went, on its way says nothing, nor does one whose
 screen went or hid; the one that stays says its own. What a toast tells a screen reader is heard through
 AirToast.post; under a lock, LockQuietTests.
 */
final class ToastSpeechTests: XCTestCase {
    private var window: UIWindow?
    /// The toasts the test showed: each goes at its end.
    private var shown: [AirToast] = []
    /// What the toasts told a screen reader, in order, each with whether its words wait for what is said before them.
    private var heard: [String] = []
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?

    /// The fade in of a toast, and a little more.
    private let shownIn = KQMotion.duration(KQMotion.state) + 0.3

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        heard = []
        postBefore = AirToast.post
        AirToast.post = { [weak self] notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            if let words = argument as? NSAttributedString {
                let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
                self?.heard.append((queued ? "said queued: " : "said with other attributes: ") + words.string)
            }
            else {
                self?.heard.append("said at once: " + ((argument as? String) ?? String(describing: argument)))
            }
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = UIViewController()
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
    }

    override func tearDown() {
        shown.forEach { $0.dismiss(animated: false) }
        shown = []
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        if let post = postBefore {
            AirToast.post = post
        }
        postBefore = nil
        super.tearDown()
    }

    /// A toast says nothing as it begins to come, and its words once it has shown, after what VoiceOver says; once.
    func testAToastSaysItsWordsOnceItHasShown() throws {
        let host = try screen()
        show("Copied", in: host)
        XCTAssertEqual(heard, [], "the toast spoke as it began to come")
        settle(shownIn)
        XCTAssertEqual(heard, ["said queued: Copied"], "the toast did not say its words once it showed, or not queued")
        settle(0.5)
        XCTAssertEqual(heard, ["said queued: Copied"], "the toast said its words again")
    }

    /// A toast taken away on its way, at once or by its fade out, says nothing, still on the screen as its fade out
    /// goes; nor does one whose screen went, nor one hidden with what holds it.
    func testAToastGoneOnItsWaySaysNothing() throws {
        let host = try screen()
        show("Copied", in: host).dismiss(animated: false)
        settle(shownIn)
        show("Saved", in: host).dismiss(animated: true)
        settle(shownIn)
        // A fade out keeps the toast that went on the screen a moment, as this one put back in its place.
        let fading = show("Link saved", in: host)
        fading.dismiss(animated: false)
        host.addSubview(fading)
        settle(shownIn)
        let leaving = UIView(frame: host.bounds)
        host.addSubview(leaving)
        show("Link copied", in: leaving)
        leaving.removeFromSuperview()
        settle(shownIn)
        let hiding = UIView(frame: host.bounds)
        host.addSubview(hiding)
        show("Key copied", in: hiding)
        hiding.isHidden = true
        settle(shownIn)
        XCTAssertEqual(heard, [], "a toast that went on its way, or whose screen went or hid, spoke")
    }

    /// A toast another takes the place of on its way says nothing; the one that stays says its own words, once.
    func testAToastReplacedOnItsWaySaysOnlyTheOneThatStays() throws {
        let host = try screen()
        show("Request declined", actionTitle: "Undo", in: host)
        show("Invitation declined", actionTitle: "Undo", in: host)
        settle(shownIn)
        XCTAssertEqual(heard, ["said queued: Invitation declined" + SpokenJoin.current.sentences + "Undo"],
                       "the toast replaced spoke, or the one that stayed did not say its words once, queued")
    }

    /// KHANDAQ (APP-13 i26, docs/SPOKEN.md section 6, the twins; Android's AirErrorDetails.copy): Copy under Details
    /// puts the code alone on the pasteboard and says so as the other copies of the app do: the toast "Code copied"
    /// over the screen the alert went from, said once it has shown. The alert closed at Copy and nothing said the copy.
    func testCopyUnderDetailsSaysCodeCopiedByItsToastOverTheScreenUnderTheAlert() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        let pasted = AppPasteboard.current.string
        defer {
            root.view.subviews.compactMap { $0 as? AirToast }.forEach { $0.dismiss(animated: false) }
            root.dismiss(animated: false, completion: nil)
            window.isHidden = true
            if let pasted = pasted {
                AppPasteboard.current.string = pasted
            }
            else {
                AppPasteboard.current.items = []
            }
        }
        func waitFor(_ done: () -> Bool) {
            let deadline = Date().addingTimeInterval(5)
            while !done() && Date() < deadline {
                RunLoop.current.run(until: Date().addingTimeInterval(0.02))
            }
        }
        settle(0.3)

        UIAlertController.showDetails("E21-4096", over: root)
        waitFor { (root.presentedViewController as? UIAlertController)?.isBeingPresented == false }
        let alert = try XCTUnwrap(root.presentedViewController as? UIAlertController, "Details did not show")
        XCTAssertEqual(alert.message, String(localized: "error_details_format", "E21-4096"))
        let copy = try XCTUnwrap(alert.actions.first { $0.title == String(localized: "error_details_copy") }, "no Copy")
        // As a tap on Copy: the alert begins to go, and its action runs.
        alert.dismiss(animated: true, completion: nil)
        waitFor { alert.isBeingDismissed || root.presentedViewController == nil }
        XCTAssertTrue(alert.isBeingDismissed || root.presentedViewController == nil, "the alert did not go")
        let block = try XCTUnwrap(copy.value(forKey: "handler") as AnyObject?, "Copy does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(copy)

        XCTAssertEqual(AppPasteboard.current.string, "E21-4096", "the code alone is not on the pasteboard")
        XCTAssertEqual(heard, [], "the copy was said before its toast showed")
        settle(shownIn)
        XCTAssertEqual(heard, ["said queued: " + String(localized: "error_details_copied")],
                       "the copy was not said once by its toast, queued")
        XCTAssertEqual(root.view.subviews.compactMap { $0 as? AirToast }.count, 1,
                       "no toast over the screen the alert went from")
    }

    // MARK: - Helpers

    /// The screen of the test's window, which the toasts show over.
    private func screen() throws -> UIView {
        return try XCTUnwrap(window?.rootViewController?.view, "the test has no screen")
    }

    @discardableResult
    private func show(_ text: String, actionTitle: String? = nil, in host: UIView) -> AirToast {
        let toast = AirToast.show(text, actionTitle: actionTitle, seconds: 5, in: host, action: {})
        shown.append(toast)
        return toast
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }
}
