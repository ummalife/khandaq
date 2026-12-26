// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
/// (OwnCaptionOrderTests): every objcTox object of these tests is made from the class of its name.
private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
    let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
    return unsafeBitCast(cls, to: type)
}

private func defaultTheme() throws -> Theme {
    let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
    return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
}

/// The first view under `root`, itself included, with the accessibility identifier.
private func find(_ identifier: String, in root: UIView) -> UIView? {
    if root.accessibilityIdentifier == identifier {
        return root
    }
    for subview in root.subviews {
        if let found = find(identifier, in: subview) {
            return found
        }
    }
    return nil
}

/// The words a view shows, its own and those of the labels under it.
private func texts(in root: UIView) -> [String] {
    let own = (root as? UILabel)?.text.map { [$0] } ?? []
    return own + root.subviews.flatMap { texts(in: $0) }
}

/// A long press that reports the hold a test plays through it.
private final class PlayedPress: UILongPressGestureRecognizer {
    var playedState: UIGestureRecognizer.State = .possible
    var playedPoint: CGPoint = .zero

    override var state: UIGestureRecognizer.State {
        get { return playedState }
        set { playedState = newValue }
    }

    override func location(in view: UIView?) -> CGPoint {
        return playedPoint
    }
}

/// What a conversation is told of its recording.
private final class RecordingSteps: ChatInputViewDelegate {
    var steps: [String] = []

    func chatInputViewCameraButtonPressed(_ view: ChatInputView, cameraView: UIView) {}
    func chatInputViewSendButtonPressed(_ view: ChatInputView) {}
    func chatInputViewTextDidChange(_ view: ChatInputView) {}

    func chatInputViewVoiceRecordDidStart(_ view: ChatInputView) {
        steps.append("start")
    }

    func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {
        steps.append(cancelled ? "drop" : "send")
    }
}

/// A screen reader as the field tells it where to go (ChatInputView.post and isFocused): its focus goes where a layout
/// change takes it, as VoiceOver's does. The circle's tests hear the field through it too (VideoMessageRecordingTests).
final class ScreenReader {
    /// The view the focus stands on; nil for somewhere out of the field.
    var focused: UIView?
    /// The views layout changes took the focus to, in order.
    private(set) var moves: [UIView?] = []
    /// What the field posted that is no layout change: an announcement, a change of the screen.
    private(set) var others: [String] = []

    func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
        guard notification == UIAccessibilityLayoutChangedNotification else {
            others.append("\(notification): \(String(describing: argument))")
            return
        }
        let view = argument as? UIView
        moves.append(view)
        focused = view
    }

    /// The moves after the first `count`.
    func moves(after count: Int) -> [UIView?] {
        return Array(moves.dropFirst(count))
    }
}

/// KHANDAQ (UX-1, MED-05): the microphone of the field is one gesture in a person's and in a group's conversation, as
/// on Android and in design/DESIGN.md ("Recording"). A tap records hands-free, locked; a hold lifted at 0.7 s or later
/// sends, one lifted earlier is dropped with a hint; 90 points toward the start edge cancel, to the right in a
/// right-to-left interface; 80 points up lock, the axis the finger went further along winning. The system's swipe
/// back waits for the hold, so the slide that cancels never closes the conversation.
final class AirVoiceHoldTests: XCTestCase {
    private var kept: [AnyObject] = []
    /// Let go before `kept`: an input manager says "not typing" through its submanagers as it goes.
    private var screens: [AnyObject] = []
    private var directories: [URL] = []
    private var window: UIWindow?
    private var now = Date(timeIntervalSince1970: 1_764_604_800)
    /// The field's own ways to a screen reader, kept while a test listens (listen()).
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?

    override func tearDown() {
        if let post = postBefore, let isFocused = isFocusedBefore {
            ChatInputView.post = post
            ChatInputView.isFocused = isFocused
        }
        postBefore = nil
        isFocusedBefore = nil
        window?.isHidden = true
        window = nil
        screens.removeAll()
        kept.removeAll()
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories.removeAll()
        super.tearDown()
    }

    func testTheNumbersAreThoseOfEveryClient() throws {
        XCTAssertEqual(VoiceHoldGeometry.tapDuration, 0.25)
        XCTAssertEqual(VoiceHoldGeometry.shortest, 0.7)
        XCTAssertEqual(VoiceHoldGeometry.cancelDistance, 90)
        XCTAssertEqual(VoiceHoldGeometry.lockDistance, 80)
        let (input, _, _) = try composer()
        XCTAssertEqual(try press(of: input).minimumPressDuration, 0.25, "the hold begins where a tap ends")
    }

    func testATapRecordsHandsFreeAndItsSendSendsIt() throws {
        let (input, told, host) = try composer()
        input.voiceButtonTapped()
        XCTAssertEqual(told.steps, ["start"])
        for control in ["air.chat.recording.send", "air.chat.recording.pause", "air.chat.recording.cancel"] {
            XCTAssertEqual(find(control, in: input)?.isHidden, false, "\(control): a recording by a tap is locked")
        }
        XCTAssertNil(find("air.toast", in: host), "a tap says no hint")

        // Sent at once by its Send: only a hold is measured.
        try XCTUnwrap(find("air.chat.recording.send", in: input) as? UIButton).sendActions(for: .touchUpInside)
        XCTAssertEqual(told.steps, ["start", "send"])
    }

    func testAHoldLiftedAtSevenTenthsOrLaterSendsIt() throws {
        let (input, told, host) = try composer()
        try play(input, .began, x: 360, y: 20)
        now += 0.7
        try play(input, .ended, x: 360, y: 20)
        XCTAssertEqual(told.steps, ["start", "send"])
        XCTAssertNil(find("air.toast", in: host))
    }

    func testAHoldLiftedSoonerIsDroppedWithTheHint() throws {
        let (input, told, host) = try composer()
        try play(input, .began, x: 360, y: 20)
        now += 0.69
        try play(input, .ended, x: 360, y: 20)
        XCTAssertEqual(told.steps, ["start", "drop"])
        let hint = try XCTUnwrap(find("air.toast", in: host), "no hint after a hold too short")
        XCTAssertEqual(texts(in: hint), [String(localized: "voice_recording_too_short")])
    }

    func testASlideTowardTheStartEdgeCancelsToTheLeft() throws {
        XCTAssertEqual(try slide(dx: -91, dy: 0, rightToLeft: false), ["start", "drop"])
        XCTAssertEqual(try slide(dx: -89, dy: 0, rightToLeft: false), ["start", "send"], "short of 90 points")
        XCTAssertEqual(try slide(dx: 120, dy: 0, rightToLeft: false), ["start", "send"], "toward the end edge")
    }

    func testASlideTowardTheStartEdgeCancelsToTheRightInARightToLeftInterface() throws {
        XCTAssertEqual(try slide(dx: 91, dy: 0, rightToLeft: true), ["start", "drop"])
        XCTAssertEqual(try slide(dx: 89, dy: 0, rightToLeft: true), ["start", "send"], "short of 90 points")
        XCTAssertEqual(try slide(dx: -120, dy: 0, rightToLeft: true), ["start", "send"], "toward the end edge")
    }

    func testTheCancelIsTakenBackBySlidingBack() throws {
        let (input, told, _) = try composer()
        try play(input, .began, x: 360, y: 20)
        try play(input, .changed, x: 260, y: 20)
        XCTAssertTrue(texts(in: input).contains(String(localized: "voice_recording_release_to_cancel")))
        try play(input, .changed, x: 340, y: 20)
        now += 1
        try play(input, .ended, x: 340, y: 20)
        XCTAssertEqual(told.steps, ["start", "send"])
    }

    func testASlideUpLocksAndLiftingTheFingerThenEndsNothing() throws {
        let (input, told, _) = try composer()
        try play(input, .began, x: 360, y: 20)
        try play(input, .changed, x: 330, y: -61)
        XCTAssertEqual(find("air.chat.recording.send", in: input)?.isHidden, false, "locked: Send is there")
        now += 0.3
        try play(input, .ended, x: 330, y: -61)
        XCTAssertEqual(told.steps, ["start"], "lifting the finger does not end a locked recording")
        try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIButton).sendActions(for: .touchUpInside)
        XCTAssertEqual(told.steps, ["start", "drop"])
    }

    /// KHANDAQ (redesign v2, C04, as Android's 556a2757e): a held voice note shows the row over the composer, Cancel at
    /// the start and Lock at the end; Lock does what the slide up does and the row goes; the bar shows the live wave,
    /// which takes the recorder's levels on the timer's tick and nothing while there is none.
    func testAHeldVoiceNoteShowsTheRowWithLockAndTheWave() throws {
        let (input, told, _) = try composer()
        var levels: [Float?] = [0.5, 0.9]
        input.recordingLevel = {
            return levels.isEmpty ? nil : levels.removeFirst()
        }
        try play(input, .began, x: 360, y: 20)
        input.layoutIfNeeded()
        let lock = try XCTUnwrap(find("air.chat.recording.lock", in: input) as? UIButton)
        let row = try XCTUnwrap(lock.superview)
        XCTAssertFalse(row.isHidden, "no row over a held voice note")
        XCTAssertEqual(lock.accessibilityLabel, String(localized: "voice_recording_lock"))
        XCTAssertNotNil(find("air.chat.recording.hint.cancel", in: input))
        let wave = try XCTUnwrap(find("air.chat.recording.wave", in: input) as? VoiceRecordingWaveView)
        XCTAssertFalse(wave.isHidden, "no wave in the bar of a voice note")
        XCTAssertFalse(wave.isAccessibilityElement)
        // The timer ticks every 0.2 s on the main run loop, which a full run keeps busy at times (the release run of
        // 1.4.42 had one tick in 0.7 s): the test waits for both levels, at most 5 s, not for a fixed time.
        let deadline = Date(timeIntervalSinceNow: 5)
        while !levels.isEmpty, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertEqual(wave.ring.levels.prefix(2), [0.5, 0.9], "the wave did not take the recorder's levels")
        let drawn = wave.ring.levels.count
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        XCTAssertEqual(wave.ring.levels.count, drawn, "a level that did not come drew a bar")

        lock.sendActions(for: .touchUpInside)
        XCTAssertTrue(input.isRecordingLocked, "Lock did not lock")
        XCTAssertTrue(row.isHidden, "the row stayed over a locked recording")
        now += 1
        try play(input, .ended, x: 360, y: 20)
        XCTAssertEqual(told.steps, ["start"], "lifting the finger ended a recording locked by Lock")
        try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIButton).sendActions(for: .touchUpInside)
        XCTAssertEqual(told.steps, ["start", "drop"])
        XCTAssertTrue(row.isHidden)
    }

    func testTheAxisTheFingerWentFurtherAlongWins() {
        XCTAssertEqual(VoiceHoldGeometry.slide(dx: -30, dy: -81, isRightToLeft: false), .lock)
        XCTAssertEqual(VoiceHoldGeometry.slide(dx: -100, dy: -85, isRightToLeft: false), .cancel)
        XCTAssertEqual(VoiceHoldGeometry.slide(dx: 100, dy: -85, isRightToLeft: true), .cancel)
        XCTAssertEqual(VoiceHoldGeometry.slide(dx: 0, dy: -80, isRightToLeft: false), .hold, "short of 80 points")
        XCTAssertEqual(VoiceHoldGeometry.slide(dx: -90, dy: 0, isRightToLeft: false), .hold, "short of 90 points")
    }

    /// On Android the system's Back took the slide that cancels and closed the chat. Here the swipe back of the
    /// navigation, from the edge and on iOS 26 from anywhere on the content, waits for the hold of the microphone, in
    /// either direction of the interface.
    func testTheSwipeBackWaitsForTheHoldOfTheMicrophone() throws {
        for rightToLeft in [false, true] {
            let (input, _, _) = try composer(rightToLeft: rightToLeft, inNavigation: true)
            let navigation = try XCTUnwrap(window?.rootViewController as? UINavigationController)
            XCTAssertEqual(navigation.viewControllers.count, 2)
            let hold = try press(of: input)
            let delegate = try XCTUnwrap(hold.delegate)
            let back = try XCTUnwrap(navigation.interactivePopGestureRecognizer)
            XCTAssertEqual(delegate.gestureRecognizer?(hold, shouldBeRequiredToFailBy: back), true,
                           "rightToLeft \(rightToLeft): the swipe from the edge")
            XCTAssertNotEqual(delegate.gestureRecognizer?(hold, shouldRecognizeSimultaneouslyWith: back), true)
            if #available(iOS 26.0, *), let content = navigation.interactiveContentPopGestureRecognizer {
                XCTAssertEqual(delegate.gestureRecognizer?(hold, shouldBeRequiredToFailBy: content), true,
                               "rightToLeft \(rightToLeft): the swipe from the content")
            }
            let scroll = UIPanGestureRecognizer()
            try XCTUnwrap(navigation.topViewController).view.addGestureRecognizer(scroll)
            XCTAssertNotEqual(delegate.gestureRecognizer?(hold, shouldBeRequiredToFailBy: scroll), true,
                              "only the swipe back waits")
            window?.isHidden = true
        }
    }

    func testVoiceOverHearsBothWaysOfTheMicrophone() throws {
        let (input, _, _) = try composer()
        let microphone = try XCTUnwrap(find("air.chat.voice", in: input))
        XCTAssertEqual(microphone.accessibilityLabel, String(localized: "air_compose_voice"))
        XCTAssertEqual(microphone.accessibilityHint, String(localized: "air_compose_voice_hint"))
    }

    /// The words of the hint and of VoiceOver are those of Android, so that the clients say the same. KHANDAQ (task 26):
    /// the tap of the button switches it where a circle can go, so the hint after a hold too short says the slide up,
    /// which records hands-free everywhere, Saved Messages too (Android's words of 0eda7172f). VoiceOver's hint keeps the
    /// tap: a screen reader's double tap records hands-free.
    func testTheWordsAreThoseOfAndroid() throws {
        let words: [String: (hint: String, tooShort: String)] = [
            "en": ("Hold to record, or tap to record hands-free",
                   "Too short. Hold longer, or slide up to record hands-free."),
            "ru": ("Удерживайте, чтобы записать, или нажмите, чтобы записывать без рук",
                   "Слишком коротко. Удерживайте дольше или проведите вверх, чтобы записывать без удержания."),
            "ar": ("اضغط مطولًا للتسجيل، أو اضغط مرة واحدة للتسجيل دون إمساك الزر",
                   "قصير جدًا. اضغط مع الاستمرار لمدة أطول، أو اسحب لأعلى للتسجيل دون إمساك الزر."),
            "zh": ("按住录音，或点按开始录音，无需一直按住",
                   "录音太短。请按住更久，或向上滑动开始录音，无需一直按住。"),
        ]
        for (language, expected) in words {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                                      forLocalization: language), language)
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String], language)
            XCTAssertEqual(table["air_compose_voice_hint"], expected.hint, language)
            XCTAssertEqual(table["voice_recording_too_short"], expected.tooShort, language)
        }
    }

    /// A person's chat and a group set up their composers alike: the same microphone, which a tap and a hold work
    /// the same way. KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): in both the tap switches the button between the
    /// microphone and the camera and records nothing; a recording hands-free begins as a screen reader's double tap
    /// begins it.
    func testBothChatsTakeTheSameGesture() throws {
        let choice = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        defer {
            UserDefaults.standard.set(choice, forKey: VideoMessageButtonChoice.storageKey)
        }
        for kind in ["person", "group"] {
            VideoMessageButtonChoice.recordsVideo = false
            let (input, host) = kind == "person" ? try personComposer() : try groupComposer()
            XCTAssertEqual(find("air.chat.voice", in: input)?.isHidden, false, kind)
            XCTAssertTrue(try press(of: input).delegate is AirHoldWithLargeContent, kind)
            // The conversation's own delegate would ask iOS for the microphone; these steps are the composer's.
            let told = RecordingSteps()
            kept.append(told)
            input.delegate = told
            input.holdClock = { [unowned self] in self.now }

            XCTAssertTrue(input.videoMessagesEnabled, kind)
            input.voiceButtonTapped()
            XCTAssertTrue(input.recordsVideo, "\(kind): the tap switched the button to the camera")
            input.voiceButtonTapped()
            XCTAssertFalse(input.recordsVideo, kind)
            XCTAssertEqual(told.steps, [], "\(kind): a tap records nothing")
            input.beginLockedRecording()
            XCTAssertEqual(find("air.chat.recording.send", in: input)?.isHidden, false, kind)
            try XCTUnwrap(find("air.chat.recording.cancel", in: input) as? UIButton).sendActions(for: .touchUpInside)
            try play(input, .began, x: 360, y: 20)
            now += 0.3
            try play(input, .ended, x: 360, y: 20)
            XCTAssertEqual(told.steps, ["start", "drop", "start", "drop"], kind)
            XCTAssertEqual(find("air.toast", in: host).map { texts(in: $0) } ?? [],
                           [String(localized: "voice_recording_too_short")], kind)
        }
    }

    // MARK: - A screen reader and the bar (accessibility I-09, I-37)

    /// KHANDAQ (accessibility I-09, 23.12.2026; docs/SPOKEN.md section 4): a recording the person starts from the
    /// microphone under a screen reader's focus, by its activation or by a hold, takes the focus on the time of the
    /// bar, which says the bar's words; the microphone it stood on goes. Nothing is announced.
    func testARecordingStartedFromTheMicrophoneTakesItsFocusOnTheTimeOfTheBar() throws {
        for way in ["activation", "hold"] {
            let (input, told, _) = try composer()
            let reader = listen()
            let microphone = try XCTUnwrap(find("air.chat.voice", in: input))
            reader.focused = microphone
            if way == "activation" {
                XCTAssertTrue(microphone.accessibilityActivate(), way)
            }
            else {
                try play(input, .began, x: 360, y: 20)
            }
            XCTAssertEqual(told.steps, ["start"], way)
            let time = try XCTUnwrap(find("air.chat.recording.time", in: input), way)
            XCTAssertEqual(reader.moves.map { $0 === time }, [true], "\(way): the focus did not go to the time")
            XCTAssertEqual(reader.others, [], way)
            input.abortActiveRecordingIfNeeded()
            window?.isHidden = true
        }
    }

    /// KHANDAQ (accessibility I-09): a focus that stands elsewhere stays there as the bar comes and as it goes.
    func testAFocusElsewhereStaysWhereItIsAsTheBarComesAndGoes() throws {
        let (input, told, host) = try composer()
        let reader = listen()
        let elsewhere = UILabel()
        host.addSubview(elsewhere)
        reader.focused = elsewhere
        input.voiceButtonTapped()
        XCTAssertEqual(told.steps, ["start"])
        XCTAssertEqual(reader.moves.count, 0, "the bar took a focus that stood elsewhere")
        try XCTUnwrap(find("air.chat.recording.send", in: input) as? UIButton).sendActions(for: .touchUpInside)
        XCTAssertEqual(told.steps, ["start", "send"])
        XCTAssertEqual(reader.moves.count, 0, "the bar's end moved a focus that stood elsewhere")
        XCTAssertTrue(reader.focused === elsewhere)
        XCTAssertEqual(reader.others, [])
    }

    /// KHANDAQ (accessibility I-09): as a held voice note locks, the row over the field goes: a focus on its Lock goes
    /// to Pause, which takes Lock's place as on Android, and one on its Cancel to the bar's Cancel.
    func testLockGivesItsFocusToPauseAndTheRowsCancelToTheBarsCancel() throws {
        for (from, to) in [("air.chat.recording.lock", "air.chat.recording.pause"),
                           ("air.chat.recording.hint.cancel", "air.chat.recording.cancel")] {
            let (input, _, _) = try composer()
            let reader = listen()
            try play(input, .began, x: 360, y: 20)
            let before = reader.moves.count
            let held = try XCTUnwrap(find(from, in: input) as? UIButton, from)
            reader.focused = held
            if from == "air.chat.recording.lock" {
                held.sendActions(for: .touchUpInside)
            }
            else {
                try play(input, .changed, x: 330, y: -61)
            }
            XCTAssertTrue(input.isRecordingLocked, from)
            let target = try XCTUnwrap(find(to, in: input), to)
            XCTAssertFalse(target.isHidden, to)
            XCTAssertEqual(reader.moves(after: before).map { $0 === target }, [true],
                           "\(from): its focus did not go to \(to)")
            XCTAssertEqual(reader.others, [], from)
            input.abortActiveRecordingIfNeeded()
            window?.isHidden = true
        }
    }

    /// KHANDAQ (accessibility I-09): a focus in the bar or in the row goes back to the microphone as they go, whatever
    /// ends the recording: Send, Cancel, a hold lifted, the conversation left.
    func testAFocusInTheBarGoesBackToTheMicrophoneAsTheBarGoes() throws {
        for end in ["send", "cancel", "lift", "leave"] {
            let (input, told, _) = try composer()
            let reader = listen()
            if end == "lift" {
                try play(input, .began, x: 360, y: 20)
            }
            else {
                input.voiceButtonTapped()
            }
            let before = reader.moves.count
            let standsOn = ["send": "air.chat.recording.send", "cancel": "air.chat.recording.pause",
                            "lift": "air.chat.recording.lock", "leave": "air.chat.recording.time"][end] ?? ""
            reader.focused = try XCTUnwrap(find(standsOn, in: input), standsOn)
            switch end {
                case "send", "cancel":
                    let control = "air.chat.recording.\(end)"
                    try XCTUnwrap(find(control, in: input) as? UIButton, control).sendActions(for: .touchUpInside)
                case "lift":
                    now += 1
                    try play(input, .ended, x: 360, y: 20)
                default:
                    input.abortActiveRecordingIfNeeded()
            }
            XCTAssertEqual(told.steps.count, 2, "\(end): the recording did not end")
            let microphone = try XCTUnwrap(find("air.chat.voice", in: input))
            XCTAssertFalse(microphone.isHidden, end)
            XCTAssertEqual(reader.moves(after: before).map { $0 === microphone }, [true],
                           "\(end): the focus on \(standsOn) did not go back to the microphone")
            XCTAssertEqual(reader.others, [], end)
            window?.isHidden = true
        }
    }

    /// KHANDAQ (accessibility I-37, 23.12.2026): the time of the bar says the bar's words before the time, as the title
    /// of Android's bar: "Recording a voice message" while held, "Recording locked: tap the button to send" once locked
    /// or started hands-free, "Video message" for a circle; its value is the time as it goes, read again as it changes.
    func testTheTimeSaysTheWordsOfTheBarAndTheTimeAsItGoes() throws {
        let (input, _, _) = try composer()
        try play(input, .began, x: 360, y: 20)
        let time = try XCTUnwrap(find("air.chat.recording.time", in: input) as? UILabel)
        XCTAssertEqual(time.accessibilityLabel, String(localized: "voice_recording_title"))
        XCTAssertEqual(time.accessibilityValue, time.text)
        XCTAssertNotEqual(time.accessibilityTraits & UIAccessibilityTraitUpdatesFrequently, 0, "not read again")
        try play(input, .changed, x: 330, y: -61)
        XCTAssertEqual(time.accessibilityLabel, String(localized: "voice_recording_locked"))
        // The time goes on the timer's tick, every 0.2 s on the main run loop: wait for its first second, at most 5 s.
        let start = time.text
        let deadline = Date(timeIntervalSinceNow: 5)
        while time.text == start, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertNotEqual(time.text, start, "the time did not go")
        XCTAssertEqual(time.accessibilityValue, time.text, "the value stayed behind the time")
        input.abortActiveRecordingIfNeeded()
        // Started hands-free: locked at once.
        input.voiceButtonTapped()
        XCTAssertEqual(time.accessibilityLabel, String(localized: "voice_recording_locked"))
        input.abortActiveRecordingIfNeeded()
        // A circle. Its recorder is the conversation's, the field's delegate, which RecordingSteps stands in for:
        // nothing captures a picture or a sound, and nothing asks for the camera or the microphone.
        let (askCamera, askMicrophone) = (VideoMessageAccess.askCamera, VideoMessageAccess.askMicrophone)
        var asked: [String] = []
        VideoMessageAccess.askCamera = { _ in asked.append("camera") }
        VideoMessageAccess.askMicrophone = { _ in asked.append("microphone") }
        defer {
            VideoMessageAccess.askCamera = askCamera
            VideoMessageAccess.askMicrophone = askMicrophone
        }
        input.beginLockedRecording(video: true)
        XCTAssertTrue(input.recordingIsVideo)
        XCTAssertEqual(time.accessibilityLabel, String(localized: "video_message_label"))
        input.abortActiveRecordingIfNeeded()
        XCTAssertEqual(asked, [], "a circle asked for the camera or the microphone")
    }

    // MARK: - Helpers

    /// A screen reader the field tells where its focus goes, standing nowhere yet.
    private func listen() -> ScreenReader {
        if postBefore == nil {
            postBefore = ChatInputView.post
            isFocusedBefore = ChatInputView.isFocused
        }
        let reader = ScreenReader()
        ChatInputView.post = { notification, argument in
            reader.hear(notification, argument)
        }
        ChatInputView.isFocused = { view in
            return view === reader.focused
        }
        kept.append(reader)
        return reader
    }

    /// The composer of a conversation at the bottom of a screen of its own, told of its recording by `RecordingSteps`.
    private func composer(rightToLeft: Bool = false,
                          inNavigation: Bool = false) throws -> (ChatInputView, RecordingSteps, UIView) {
        let input = ChatInputView(theme: try defaultTheme())
        input.useAirStyle()
        input.voiceButtonEnabled = true
        input.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        let told = RecordingSteps()
        input.delegate = told
        input.holdClock = { [unowned self] in self.now }

        let screen = UIViewController()
        screen.view.backgroundColor = .white
        screen.view.semanticContentAttribute = input.semanticContentAttribute
        screen.view.addSubview(input)
        let root: UIViewController
        if inNavigation {
            let navigation = UINavigationController(rootViewController: UIViewController())
            navigation.view.semanticContentAttribute = input.semanticContentAttribute
            navigation.pushViewController(screen, animated: false)
            root = navigation
        }
        else {
            root = screen
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = root
        window.isHidden = false
        self.window = window
        root.view.layoutIfNeeded()
        input.frame = CGRect(x: 0, y: screen.view.bounds.height - 64, width: screen.view.bounds.width, height: 64)
        input.layoutIfNeeded()
        kept += [input, told, root]
        return (input, told, screen.view)
    }

    /// The hold the composer's microphone has.
    private func press(of input: ChatInputView) throws -> UILongPressGestureRecognizer {
        let microphone = try XCTUnwrap(find("air.chat.voice", in: input))
        return try XCTUnwrap(microphone.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }.first)
    }

    /// Plays one step of a hold of the microphone, at `x`, `y` in the composer.
    private func play(_ input: ChatInputView, _ state: UIGestureRecognizer.State, x: CGFloat, y: CGFloat) throws {
        let played = PlayedPress(target: nil, action: nil)
        played.playedState = state
        played.playedPoint = CGPoint(x: x, y: y)
        input.voiceLongPress(played)
    }

    /// What a hold slid by `dx`, `dy` and lifted a second later does.
    private func slide(dx: CGFloat, dy: CGFloat, rightToLeft: Bool) throws -> [String] {
        let (input, told, _) = try composer(rightToLeft: rightToLeft)
        let start = CGPoint(x: rightToLeft ? 30 : 360, y: 20)
        try play(input, .began, x: start.x, y: start.y)
        try play(input, .changed, x: start.x + dx, y: start.y + dy)
        now += 1
        try play(input, .ended, x: start.x + dx, y: start.y + dy)
        window?.isHidden = true
        return told.steps
    }

    private func personComposer() throws -> (ChatInputView, UIView) {
        let (chat, realm) = try profileWithChat()
        let theme = try defaultTheme()
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter(holding: input)
        let screen = ChatInputViewManager(inputView: input,
                                          theme: theme,
                                          chat: chat,
                                          submanagerChats: chats,
                                          submanagerFiles: files,
                                          submanagerObjects: objects,
                                          presentingViewController: presenter)
        kept += [input, chats, files, objects, presenter]
        screens.append(screen)
        return (input, presenter.view)
    }

    private func groupComposer() throws -> (ChatInputView, UIView) {
        let (chat, realm) = try profileWithChat()
        let input = ChatInputView(theme: try defaultTheme())
        input.useAirStyle()
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter(holding: input)
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: chat,
                                               submanagerGroups: groups,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
        kept += [input, groups, objects, presenter]
        screens.append(screen)
        return (input, presenter.view)
    }

    private func profileWithChat() throws -> (OCTChat, RLMRealm) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("voice-hold-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        kept.append(realmManager)
        return (chat, realmManager.realm)
    }

    /// A screen in a window of its own with the composer at its bottom, as a conversation has it.
    private func presenter(holding input: ChatInputView) -> UIViewController {
        window?.isHidden = true
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        presenter.view.addSubview(input)
        input.frame = CGRect(x: 0, y: 780, width: 390, height: 64)
        input.layoutIfNeeded()
        return presenter
    }
}
