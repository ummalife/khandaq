// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (APP-13 i1, docs/SPOKEN.md sections 4 and 5; Android AirStepKit.fieldNote): the note under a field says a
 refusal or an error itself, once, as its fade ends, after what VoiceOver is saying, and "Details" after the words
 while it shows, with the stop of the language; at once with Reduce Motion. The same error coming again is said again,
 and so is a refusal that answers a tap; a refusal the next key leaves as it is is not; a fade cut short by other words
 or by a clearing says nothing, and neither do a hint, a clearing or a note off the screen. The notes of own nodes,
 whose fields take the words, say nothing. What a note tells a screen reader is heard through AirFieldNote.post; under
 a lock, LockQuietTests.
 */
final class FieldNoteSpeechTests: XCTestCase {
    private var windows: [UIWindow] = []
    /// What the notes told a screen reader, in order.
    private var heard: [String] = []
    /// For each of `heard`: whether it was to be said after what the screen reader is saying.
    private var queued: [Bool] = []
    /// For each of `heard`: the seconds since the test last showed words.
    private var after: [TimeInterval] = []
    private var shownAt = Date.distantPast
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var reduceBefore: (() -> Bool)?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    /// The fade of a note's words.
    private let fade = KQMotion.duration(KQMotion.state)

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        heard = []
        queued = []
        after = []
        postBefore = AirFieldNote.post
        AirFieldNote.post = { [weak self] notification, argument in
            guard let self = self, notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            self.heard.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            self.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
            self.after.append(Date().timeIntervalSince(self.shownAt))
        }
        reduceBefore = AirFieldNote.reduceMotion
        AirFieldNote.reduceMotion = { false }
        speak("en")
    }

    override func tearDown() {
        for window in windows {
            window.endEditing(true)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        if let post = postBefore {
            AirFieldNote.post = post
        }
        if let reduce = reduceBefore {
            AirFieldNote.reduceMotion = reduce
        }
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// A refusal is said once its fade ends, after what the screen reader says, and not again while it shows.
    func testARefusalIsSaidOnceAsItsFadeEnds() {
        let note = shownNote()
        show { note.showRefusal("Use 8 characters or more") }
        XCTAssertEqual(heard, [], "the note spoke as its fade began")

        waitUntil("the refusal was said") { !self.heard.isEmpty }
        XCTAssertEqual(heard, ["Use 8 characters or more"])
        XCTAssertEqual(queued, [true], "the note spoke over what the screen reader was saying")
        XCTAssertGreaterThanOrEqual(after.first ?? 0, fade - 0.01, "the note spoke before its fade ended")
        settle(fade * 2)
        XCTAssertEqual(heard, ["Use 8 characters or more"], "the refusal was said again")
    }

    /// The next key that leaves the refusal as it is says nothing; another refusal is said in its turn.
    func testTheSameRefusalAtTheNextKeySaysNothingAgain() {
        let note = shownNote()
        show { note.showRefusal("Use 8 characters or more") }
        waitUntil("the refusal was said") { !self.heard.isEmpty }
        note.showRefusal("Use 8 characters or more")
        settle(fade * 2)
        XCTAssertEqual(heard, ["Use 8 characters or more"], "the same refusal was said again at the next key")

        show { note.showRefusal("Add a digit") }
        waitUntil("the next refusal was said") { self.heard.count > 1 }
        XCTAssertEqual(heard, ["Use 8 characters or more", "Add a digit"])
    }

    /// A refusal that answers a tap (Save) is said again at the next tap, the same words too, as an error is.
    func testARefusalThatAnswersATapIsSaidAgainAtTheNextTap() {
        let note = shownNote()
        show { note.showRefusal("Choose a number from 1 to 100", again: true) }
        waitUntil("the refusal was said") { !self.heard.isEmpty }
        note.showRefusal("Choose a number from 1 to 100", again: true)
        XCTAssertEqual(heard, ["Choose a number from 1 to 100", "Choose a number from 1 to 100"],
                       "the same refusal at the next tap was not said")
    }

    /// The same error coming again is said again: at once when the note shows it already, as the fade ends while
    /// its fade is under way, once for that fade.
    func testTheSameErrorIsSaidEachTimeItComes() {
        let note = shownNote()
        show { note.showError("Wrong password", details: false) }
        waitUntil("the error was said") { !self.heard.isEmpty }
        note.showError("Wrong password", details: false)
        XCTAssertEqual(heard, ["Wrong password", "Wrong password"], "the same error again was not said")

        note.clear()
        show { note.showError("Wrong password", details: false) }
        note.showError("Wrong password", details: false)
        waitUntil("the error was said after its fade") { self.heard.count > 2 }
        settle(fade * 2)
        XCTAssertEqual(heard.count, 3, "an error said twice for one fade: \(heard)")
    }

    /// "Details" comes after the words while it shows, with the stop of the language, and only a space after words
    /// that end with a stop of their own.
    func testDetailsComesAfterTheWordsWithTheStopOfTheLanguage() {
        let failed = "Couldn't sign in"
        XCTAssertEqual(AirFieldNote.words(failed, details: true, join: .english), failed + ". Details")
        XCTAssertEqual(AirFieldNote.words(failed + ".", details: true, join: .english), failed + ". Details")
        XCTAssertEqual(AirFieldNote.words(failed, details: false, join: .english), failed)

        let note = shownNote()
        show { note.showError(failed, details: true) }
        waitUntil("the error was said") { !self.heard.isEmpty }
        XCTAssertEqual(heard, [failed + ". " + String(localized: "error_details")])

        speak("ja")
        // "Couldn't sign in" in Japanese.
        let japanese = "\u{30ED}\u{30B0}\u{30A4}\u{30F3}\u{3067}\u{304D}\u{307E}\u{305B}\u{3093}"
        note.clear()
        show { note.showError(japanese, details: true) }
        waitUntil("the error was said in Japanese") { self.heard.count > 1 }
        XCTAssertEqual(heard.last, japanese + "\u{3002}" + String(localized: "error_details"))
    }

    /// A fade cut short by other words says nothing, the other words once; one cut short by a clearing, nothing.
    func testAFadeCutShortSaysNothing() {
        let note = shownNote()
        show { note.showRefusal("Use 8 characters or more") }
        note.showRefusal("Add a digit")
        waitUntil("the second refusal was said") { !self.heard.isEmpty }
        settle(fade * 2)
        XCTAssertEqual(heard, ["Add a digit"], "a refusal replaced on its way was said")

        show { note.showError("Wrong password", details: false) }
        note.clear()
        settle(fade * 3)
        XCTAssertEqual(heard, ["Add a digit"], "an error cleared on its way was said")
    }

    /// With Reduce Motion the words are said as they come, once.
    func testWithReduceMotionTheWordsAreSaidAtOnce() {
        AirFieldNote.reduceMotion = { true }
        let note = shownNote()
        note.showError("Wrong password", details: false)
        XCTAssertEqual(heard, ["Wrong password"], "the error waited for a fade with Reduce Motion")
        XCTAssertEqual(queued, [true])
        settle(fade * 2)
        XCTAssertEqual(heard, ["Wrong password"], "the error was said again")
    }

    /// KHANDAQ (CNT-01, 26.12.2026): the hint a tap asks for again (sayHint: the line under the invitation's Paste,
    /// which no field reads) is said once its fade ends, after what the screen reader says, and again at each tap; a
    /// hint shown and a clearing still say nothing.
    func testTheHintATapAsksForAgainIsSaidEachTime() {
        let hint = "Paste the link you were sent"
        let note = shownNote(hint: hint)
        show { note.sayHint() }
        XCTAssertEqual(heard, [], "the note spoke as its fade began")
        waitUntil("the hint was said") { !self.heard.isEmpty }
        XCTAssertEqual(heard, [hint])
        XCTAssertEqual(queued, [true], "the note spoke over what the screen reader was saying")
        note.sayHint()
        XCTAssertEqual(heard, [hint, hint], "the hint asked for again was not said again")
        note.clear()
        note.showHint(hint)
        settle(fade * 2)
        XCTAssertEqual(heard, [hint, hint], "a clearing or a hint shown spoke")
    }

    /// A hint, a clearing and a note off the screen say nothing.
    func testAHintAClearingAndANoteOffTheScreenSayNothing() {
        let note = shownNote()
        note.showHint("Others see this name")
        note.showRefusal("Use 8 characters or more")
        waitUntil("the refusal was said") { !self.heard.isEmpty }
        note.clear()
        note.showHint("Others see this name")
        settle(fade * 2)
        XCTAssertEqual(heard, ["Use 8 characters or more"])

        let away = AirFieldNote(hint: nil)
        away.showError("Wrong password", details: false)
        away.showRefusal("Add a digit")
        settle(fade * 2)
        XCTAssertEqual(heard, ["Use 8 characters or more"], "a note off the screen spoke")
    }

    /// The notes of own nodes say nothing: each refusal is its field's hint, and VoiceOver's focus goes to the first
    /// field refused, which reads it (rule 53).
    func testTheNotesOfOwnNodesSayNothing() {
        let sheet = AirOwnNodeController(kept: .empty, index: nil, ownProxy: false)
        host(sheet)
        sheet.addressField.text = "0.0.0.0"
        sheet.portField.text = "65536"
        sheet.keyField.text = "00112233"
        sheet.mainTapped()
        XCTAssertEqual(sheet.addressField.field.accessibilityHint, OwnNodeRefusal.address.words)
        settle(fade * 2)
        XCTAssertEqual(heard, [], "a note of own nodes said what its field reads")
        XCTAssertFalse(sheet.addressNote.speaks)
        XCTAssertFalse(sheet.tcpPortNote.speaks)
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// A note under a field of a screen of the test's own, in a window.
    private func shownNote(hint: String? = nil) -> AirFieldNote {
        let controller = UIViewController()
        let note = AirFieldNote(hint: hint)
        controller.view.addSubview(note)
        note.frame = CGRect(x: 16, y: 120, width: 358, height: 60)
        host(controller)
        return note
    }

    /// `controller` in a window of the test's own in the app's scene, where a fade takes its time.
    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.windowScene = AppDelegate.shared.window?.windowScene
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    /// Words shown now, the time kept.
    private func show(_ words: () -> Void) {
        shownAt = Date()
        words()
    }

    private func waitUntil(_ what: String, file: StaticString = #filePath, line: UInt = #line,
                           _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(3)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertTrue(condition(), "not in 3 s: \(what)", file: file, line: line)
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.current.run(until: Date().addingTimeInterval(seconds))
    }
}
