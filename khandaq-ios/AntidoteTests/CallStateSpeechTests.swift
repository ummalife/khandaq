// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (accessibility A-16, the audit's I-21, docs/CALL-SPEECH.md; Android's CallStateSpeechTest): what VoiceOver
 hears from the call screen as the call comes up. "Connected", once and after what VoiceOver says, the moment the call
 is up on a screen that showed the words of a call not yet up: "Calling" on that screen, or "Incoming call" on the
 screen it comes in the place of, once it is in its window. Nothing from a screen opened with the call already up, from
 the time as it runs, from a call that came up while its screen was away, nor once the screen ends. The call screens
 are the real ones, without picture in picture; what the call screen tells VoiceOver is heard through
 CallActiveController.post.
 */
final class CallStateSpeechTests: XCTestCase {
    private let caller = "Person A"
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    /// What the call screen told VoiceOver, in order, and whether each waited for what VoiceOver says.
    private var told: [String] = []
    private var queued: [Bool] = []
    /// Every other post of the call screen, a move of VoiceOver's focus.
    private var moved: [UIAccessibilityNotifications] = []
    private var windows: [UIWindow] = []

    private var connected: String {
        return String(localized: "air_call_connected")
    }

    override func setUp() {
        super.setUp()
        AirCallOnTop.systemCanForTests = false
        postBefore = CallActiveController.post
        told = []
        queued = []
        moved = []
        CallActiveController.post = { [weak self] notification, argument in
            guard let self = self else {
                return
            }
            guard notification == UIAccessibilityAnnouncementNotification else {
                self.moved.append(notification)
                return
            }
            let words = argument as? NSAttributedString
            self.told.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            self.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
    }

    override func tearDown() {
        if let post = postBefore {
            CallActiveController.post = post
        }
        AirCallOnTop.systemCanForTests = nil
        for window in windows {
            window.subviews.forEach { $0.removeFromSuperview() }
            window.isHidden = true
        }
        windows = []
        super.tearDown()
    }

    // MARK: - "Connected"

    func testCallingThenTheCallUpSaysConnectedOnceAfterWhatVoiceOverSays() {
        let screen = callScreen()
        show(screen)
        appear(screen)
        screen.state = .reaching
        XCTAssertEqual(told, [], "Calling said something")

        screen.state = .active(duration: 0)
        XCTAssertEqual(told, [connected], "the call up was not said, or not once")
        XCTAssertEqual(queued, [true], "it was said over what VoiceOver says")

        for second in 1...3 {
            screen.state = .active(duration: TimeInterval(second))
        }
        XCTAssertEqual(told, [connected], "the time spoke by itself, or the call up was said again")
        XCTAssertTrue(moved.isEmpty, "the call screen moved VoiceOver's focus")
    }

    func testTheScreenInThePlaceOfTheOneThatRangSaysConnectedOnceItIsInItsWindow() {
        let ringing = ringingScreen()
        let screen = callScreen()
        screen.takeThePlace(of: ringing)
        screen.state = .active(duration: 0)
        XCTAssertEqual(told, [], "it was said before its screen was on the screen")

        show(screen)
        appear(screen)
        XCTAssertEqual(told, [connected], "the call up was not said as its screen came, or not once")
        XCTAssertEqual(queued, [true], "it was said over what the screen that came says")

        screen.state = .active(duration: 1)
        XCTAssertEqual(told, [connected], "the time spoke by itself, or the call up was said again")
    }

    // MARK: - Nothing

    func testAScreenOpenedWithTheCallUpSaysNothingAndTheTimeNeverSpeaks() {
        let screen = callScreen()
        show(screen)
        appear(screen)
        screen.state = .active(duration: 42)
        screen.state = .active(duration: 43)
        XCTAssertEqual(told, [], "a screen opened with the call up said something")
        XCTAssertEqual(screen.infoLabel.accessibilityTraits & UIAccessibilityTraitUpdatesFrequently, 0,
                       "VoiceOver reads the time as it runs")

        // Nor one in the place of a screen that showed no words of a call not yet up: none, another one on the screen,
        // or a screen that rang out of any window.
        let other = UIViewController()
        show(other)
        let unseen = CallIncomingController(theme: ThemeAppearance.resolvedTheme(), callerName: caller)
        unseen.loadViewIfNeeded()
        for previous in [nil, other, unseen] as [UIViewController?] {
            let next = callScreen()
            next.takeThePlace(of: previous)
            next.state = .active(duration: 0)
            show(next)
            appear(next)
        }
        XCTAssertEqual(told, [], "a screen with the call up said something of a screen that showed no words")
        XCTAssertTrue(moved.isEmpty, "the call screen moved VoiceOver's focus")
    }

    func testACallUpWhileItsScreenIsAwayIsSaidNeitherThenNorOnTheReturn() {
        let screen = callScreen()
        show(screen)
        appear(screen)
        screen.state = .reaching

        // Minimised to picture in picture: the screen leaves its window, and the call comes up meanwhile.
        screen.view.removeFromSuperview()
        disappear(screen)
        screen.state = .active(duration: 0)
        XCTAssertEqual(told, [], "a call up was said from a screen away")

        show(screen)
        appear(screen)
        XCTAssertEqual(told, [], "the return to the screen said the call up")
    }

    func testNothingIsSaidOnceTheScreenEnds() {
        let screen = callScreen()
        show(screen)
        appear(screen)
        screen.state = .reaching
        screen.prepareForRemoval()
        screen.state = .active(duration: 0)
        XCTAssertEqual(told, [], "Connected came after Call ended")

        let ringing = ringingScreen()
        let next = callScreen()
        next.takeThePlace(of: ringing)
        next.state = .active(duration: 0)
        next.prepareForRemoval()
        show(next)
        appear(next)
        XCTAssertEqual(told, [], "what waited for the screen outlived it")
    }

    // MARK: - The words

    func testConnectedIsSaidInEveryLanguageOfTheApp() throws {
        var checked: [String] = []
        var missing: [String] = []
        // Each language once: the bundle's own list (Bundle.main.localizations) names each of them twice.
        for language in Set(Bundle.main.localizations).sorted() {
            guard let path = Bundle.main.path(forResource: language, ofType: "lproj"),
                  let bundle = Bundle(path: path) else {
                continue
            }
            func words(_ key: String) -> String {
                return bundle.localizedString(forKey: key, value: nil, table: nil)
            }
            guard words("air_call_ended") != "air_call_ended" else {
                continue
            }
            checked.append(language)
            if words("air_call_connected") == "air_call_connected" || words("air_call_connected").isEmpty {
                missing.append(language)
            }
        }
        XCTAssertEqual(checked.count, 37, "the languages of the app: \(checked)")
        XCTAssertEqual(missing, [], "these languages do not say Connected")
        let english = try XCTUnwrap(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        XCTAssertEqual(english.localizedString(forKey: "air_call_connected", value: nil, table: nil), "Connected")
    }

    // MARK: - The screens

    /// A call screen as the coordinator makes it, its view not yet anywhere.
    private func callScreen() -> CallActiveController {
        return CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: caller)
    }

    /// The screen of a call of theirs that rings, in its window: it says "Incoming call".
    private func ringingScreen() -> CallIncomingController {
        let screen = CallIncomingController(theme: ThemeAppearance.resolvedTheme(), callerName: caller)
        show(screen)
        return screen
    }

    /// `screen` on a phone's screen: its view in a window of that size. Only the window's own view hierarchy, so that UIKit
    /// tells the screen it has come only by `appear(_:)`, at the moment the test says, as the coordinator's navigation
    /// does once its new screen is in place.
    private func show(_ screen: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.isHidden = false
        screen.view.frame = window.bounds
        window.addSubview(screen.view)
        windows.append(window)
    }

    /// What UIKit tells `screen` once it has come on the screen.
    private func appear(_ screen: UIViewController) {
        screen.beginAppearanceTransition(true, animated: false)
        screen.endAppearanceTransition()
    }

    /// What UIKit tells `screen` once it has gone from the screen.
    private func disappear(_ screen: UIViewController) {
        screen.beginAppearanceTransition(false, animated: false)
        screen.endAppearanceTransition()
    }
}
