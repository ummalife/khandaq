// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (APP-13 i23, docs/SPOKEN.md section 5): the screen round the overlay of a video message in a chat with a
/// person and in a group, each pushed in the app's navigation controller. While the overlay stands, the field alone
/// stands over its dimming, raised over the conversation with the overlay right under it, so that what a conversation
/// draws after its field goes under the dimming with the log, takes no touch and leaves what VoiceOver reads; the
/// header's bar goes under a dimming of its own, takes no touch and leaves the reading from the lock, as the
/// conversation does, only while the conversation is on the screen; no scroll view under the overlay scrolls to its
/// top at a tap of the status bar; VoiceOver's escape on the field, the overlay or the preview goes back as the way
/// back does, and the swipe back stays. All of it comes back as the overlay goes. As Android's overlay covers all of
/// its content, the toolbar in it (CircleOverlay, APP-13 a7). KHANDAQ (APP-13 i24): a swipe back given up keeps the
/// live circle and the preview, and one that goes through ends the live circle once the conversation is gone, as
/// Android's circle lives till its Back is done. KHANDAQ (APP-13 i25): a call's screen coming over the conversation
/// drops a live circle or voice note, held or hands-free, with nothing sent, the finger lifted to answer sending
/// nothing, and pauses the preview with no sound, leaving it with its Send and Delete; VoiceOver reads the call alone
/// while its screen stands. The pictures and the sound are those of SyntheticVideoMessageSource, never a device of this
/// machine, a voice note is told to a stand-in of the test (VoiceSteps), and nothing asks for the camera or the
/// microphone.
///
/// With TEST_RUNNER_OVERLAY_SHOTS set to a folder, pictures for the eyes are written there: each conversation with no
/// circle, with its live circle locked and with its preview.
final class VideoMessageOverlayScreenTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var choiceBefore: Any?
    /// The field's own ways to a screen reader, kept while a test listens (listen()).
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?
    private var focusedElementBefore: (() -> Any?)?

    override func setUp() {
        super.setUp()
        VideoMessageAccess.statuses = { (.allowed, .allowed) }
        VideoCirclePlayer.soundVolume = 0
        choiceBefore = UserDefaults.standard.object(forKey: VideoMessageButtonChoice.storageKey)
        VideoMessageButtonChoice.recordsVideo = true
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        if let post = postBefore, let isFocused = isFocusedBefore, let focusedElement = focusedElementBefore {
            ChatInputView.post = post
            ChatInputView.isFocused = isFocused
            ChatInputView.focusedElement = focusedElement
        }
        postBefore = nil
        isFocusedBefore = nil
        focusedElementBefore = nil
        VideoMessageRecorder.makeSource = { VideoMessageCamera() }
        VideoMessageAccess.statuses = {
            let status = { (status: AVAuthorizationStatus) -> VideoMessageAccess.Status in
                status == .authorized ? .allowed : (status == .notDetermined ? .notAsked : .denied)
            }
            return (status(AVCaptureDevice.authorizationStatus(for: .video)),
                    status(AVCaptureDevice.authorizationStatus(for: .audio)))
        }
        UserDefaults.standard.set(choiceBefore, forKey: VideoMessageButtonChoice.storageKey)
        // What `kept` holds stays as long as the test case, as XCTest keeps it: a conversation's input manager says
        // "not typing" through its submanagers as it goes (AirAbsenceTests says why).
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - What stands over the overlay

    /// Over the live circle and over its preview only the field stands: what the conversation draws after its field
    /// (and a strip of the test's own drawn so) is under the dimming, takes no touch there and is not read, while Stop,
    /// Cancel and Switch camera, then Send and Delete, take a touch and work. Between Stop and the preview, and after
    /// it, the conversation's views stand in their order and are read as they were.
    func testOnlyTheFieldStandsOverTheOverlayAndWhatItCoversTakesNoTouchAndIsNotRead() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            let strip = self.strip(over: chat)
            let order = chat.host.subviews.map { ObjectIdentifier($0) }
            let hiddenBefore = chat.host.subviews.map { $0.accessibilityElementsHidden }
            chat.input.beginLockedRecording(video: true)
            let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: chat.host), chat.name)
            // The screen laid out, as it is before any touch can come: the live circle came in this turn of the run
            // loop, its Switch camera not placed yet.
            chat.window.layoutIfNeeded()
            XCTAssertTrue(chat.host.subviews.last === chat.input, "\(chat.name): the field is not over all")
            XCTAssertEqual(over(live, in: chat), [], "\(chat.name): over the live circle's dimming")
            XCTAssertEqual(touchedThrough(live, in: chat), [],
                           "\(chat.name): a touch on the live circle's dimming reaches")
            XCTAssertEqual(read(besides: live, in: chat), [], "\(chat.name): read under the locked circle")
            let stop = try button("air.chat.recording.send", of: chat)
            let cancel = try button("air.chat.recording.cancel", of: chat)
            XCTAssertEqual(reached([stop, cancel, live.switchButton], in: chat), [true, true, true],
                           "\(chat.name): Stop, Cancel and Switch camera take no touch")
            try waitUntilGiven(chat)
            stop.sendActions(for: .touchUpInside)
            XCTAssertEqual(chat.host.subviews.map { ObjectIdentifier($0) }, order,
                           "\(chat.name): the conversation's views out of their order between Stop and the preview")
            XCTAssertNil(chat.input.escapeOfTheOverlay,
                         "\(chat.name): the field's escape stays between Stop and the preview")
            let preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
            XCTAssertTrue(chat.host.subviews.last === chat.input, "\(chat.name): the field is not over the preview")
            XCTAssertEqual(over(preview, in: chat), [], "\(chat.name): over the preview's dimming")
            XCTAssertEqual(touchedThrough(preview, in: chat), [],
                           "\(chat.name): a touch on the preview's dimming reaches")
            XCTAssertEqual(read(besides: preview, in: chat), [], "\(chat.name): read under the preview")
            XCTAssertEqual(reached([preview.sendButton, preview.deleteButton], in: chat), [true, true],
                           "\(chat.name): Send and Delete take no touch")
            if let files = chat.files {
                preview.sendButton.sendActions(for: .touchUpInside)
                XCTAssertEqual(files.sentFileIds.count, 1, "\(chat.name): Send sent nothing")
            }
            else {
                preview.deleteButton.sendActions(for: .touchUpInside)
            }
            XCTAssertNil(preview.superview, chat.name)
            XCTAssertEqual(chat.host.subviews.map { ObjectIdentifier($0) }, order,
                           "\(chat.name): the conversation's views out of their order after the preview")
            XCTAssertEqual(chat.host.subviews.map { $0.accessibilityElementsHidden }, hiddenBefore,
                           "\(chat.name): the conversation is not read as it was")
            XCTAssertNil(chat.input.escapeOfTheOverlay, "\(chat.name): the field's escape stays after the preview")
            XCTAssertFalse(strip.accessibilityElementsHidden, chat.name)
        }
    }

    // MARK: - The header

    /// The header's bar goes under a dimming of its own as the overlay comes, held too, which follows the bar's frame,
    /// takes the touch there and goes with the overlay; the bar takes no touch while it stands, and leaves the reading
    /// as the circle locks, as the conversation does, a focus on it going to Stop.
    func testTheHeaderGoesUnderADimmingOfItsOwnWithNoTouchAndLeavesTheReadingFromTheLock() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            let reader = listen()
            let bar = chat.bar
            XCTAssertNil(dimming(of: chat), "\(chat.name): a dimming before any circle")
            XCTAssertTrue(takesTouch(bar), chat.name)
            try play(chat.input, .began, x: 360, y: 20)
            XCTAssertNotNil(circleFirstView(VideoMessageRecordingView.self, in: chat.host), "\(chat.name): no overlay")
            let dim = try XCTUnwrap(dimming(of: chat), "\(chat.name): held, the header has no dimming of its own")
            layOut(chat)
            XCTAssertTrue(close(frameInWindow(dim), frameInWindow(bar)), "\(chat.name): the dimming is not the bar's")
            XCTAssertTrue(drawnOver(dim, bar), "\(chat.name): the dimming is drawn under the bar")
            XCTAssertFalse(takesTouch(bar), "\(chat.name): held, the header takes a touch")
            let middle = bar.convert(CGPoint(x: bar.bounds.midX, y: bar.bounds.midY), to: nil)
            XCTAssertTrue(chat.window.hitTest(middle, with: nil) === dim,
                          "\(chat.name): a touch on the header reaches it")
            XCTAssertFalse(bar.accessibilityElementsHidden, "\(chat.name): held, the header is out of the reading")
            reader.focused = bar
            try play(chat.input, .changed, x: 350, y: -70)
            XCTAssertTrue(chat.input.isRecordingLocked, chat.name)
            XCTAssertTrue(bar.accessibilityElementsHidden, "\(chat.name): locked, the header is read")
            let stop = try button("air.chat.recording.send", of: chat)
            XCTAssertEqual(said(reader.moves, [("Stop", stop)]), ["Stop"],
                           "\(chat.name): a focus on the header did not go to Stop as the circle locked")
            // The screen grows: the dimming follows the bar.
            chat.window.frame = CGRect(x: 0, y: 0, width: 430, height: 932)
            layOut(chat)
            XCTAssertTrue(close(frameInWindow(dim), frameInWindow(bar)),
                          "\(chat.name): the dimming did not follow the bar")
            XCTAssertTrue(drawnOver(dim, bar), "\(chat.name): the dimming went under the bar")
            try button("air.chat.recording.cancel", of: chat).sendActions(for: .touchUpInside)
            XCTAssertNil(dim.superview, "\(chat.name): the dimming stays as the circle went")
            XCTAssertTrue(takesTouch(bar), "\(chat.name): the header takes no touch after the circle")
            XCTAssertFalse(bar.accessibilityElementsHidden, "\(chat.name): the header is out of the reading after it")
            XCTAssertEqual(reader.others, [], chat.name)
        }
    }

    /// A screen pushed over the conversation while the preview waits has its bar as ever, with no dimming, its touch
    /// and its reading; back on the conversation, the header is under the dimming again until the preview goes. The
    /// preview itself stays as it was.
    func testAScreenOverTheConversationHasItsBarAsEverAndTheDimmingComesBackWithTheConversation() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            chat.input.beginLockedRecording(video: true)
            try waitUntilGiven(chat)
            try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
            let preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
            XCTAssertNotNil(dimming(of: chat), "\(chat.name): the preview's header has no dimming")
            XCTAssertTrue(chat.bar.accessibilityElementsHidden, chat.name)
            chat.navigation.pushViewController(UIViewController(), animated: false)
            settle(for: 0.4)
            XCTAssertNil(chat.screen.view.window, "\(chat.name): the conversation stays on the window")
            XCTAssertNil(dimming(of: chat), "\(chat.name): the bar of the screen over the conversation is dimmed")
            XCTAssertTrue(takesTouch(chat.bar), "\(chat.name): the bar of the screen over takes no touch")
            XCTAssertFalse(chat.bar.accessibilityElementsHidden, "\(chat.name): the bar of the screen over is not read")
            _ = chat.navigation.popViewController(animated: false)
            settle(for: 0.4)
            XCTAssertNotNil(preview.window, "\(chat.name): the preview did not come back with the conversation")
            XCTAssertNotNil(dimming(of: chat), "\(chat.name): back on the preview, the header has no dimming")
            XCTAssertFalse(takesTouch(chat.bar), "\(chat.name): back on the preview, the header takes a touch")
            XCTAssertTrue(chat.bar.accessibilityElementsHidden, "\(chat.name): back on the preview, the header is read")
            preview.deleteButton.sendActions(for: .touchUpInside)
            XCTAssertNil(dimming(of: chat), chat.name)
            XCTAssertTrue(takesTouch(chat.bar), chat.name)
            XCTAssertFalse(chat.bar.accessibilityElementsHidden, chat.name)
        }
    }

    // MARK: - The status bar and the way back

    /// A tap of the status bar scrolls no log under the overlay to its top, as Android has no such tap: the group's log
    /// scrolls to its top only while no overlay stands; the chat's never does (#37).
    func testATapOfTheStatusBarScrollsNoLogUnderTheOverlay() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            let log = try XCTUnwrap(chat.host.subviews.first { $0 is UITableView } as? UITableView,
                                    "\(chat.name): no log")
            let before = log.scrollsToTop
            XCTAssertEqual(before, group, "\(chat.name): the log's scroll to the top before any circle")
            chat.input.beginLockedRecording(video: true)
            XCTAssertFalse(log.scrollsToTop, "\(chat.name): the log under the live circle scrolls to its top")
            try waitUntilGiven(chat)
            try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
            XCTAssertEqual(log.scrollsToTop, before,
                           "\(chat.name): the log's scroll to the top between Stop and the preview")
            let preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
            XCTAssertFalse(log.scrollsToTop, "\(chat.name): the log under the preview scrolls to its top")
            preview.deleteButton.sendActions(for: .touchUpInside)
            XCTAssertEqual(log.scrollsToTop, before, "\(chat.name): the log's scroll to the top after the preview")
        }
    }

    /// VoiceOver's escape on the field (its Stop, Cancel or time), on the live circle or on the preview goes back as
    /// the way back does, as TalkBack's Back leaves the conversation on Android: the conversation goes, and the live
    /// circle with it; the screen gone back to has its header as ever. With no overlay the field's escape does nothing
    /// of its own, and the swipe back stays on while the overlay stands.
    func testVoiceOversEscapeOnTheFieldTheOverlayOrThePreviewGoesBackAsTheWayBackDoes() throws {
        for group in [false, true] {
            for on in ["the field", "the live circle", "the preview"] {
                let chat = try conversation(group: group)
                let what = "\(chat.name), \(on)"
                XCTAssertNil(chat.input.escapeOfTheOverlay, "\(what): the field has an escape with no circle")
                XCTAssertFalse(chat.input.accessibilityPerformEscape(),
                               "\(what): an escape with no circle did something")
                XCTAssertTrue(chat.navigation.topViewController === chat.screen, what)
                chat.input.beginLockedRecording(video: true)
                let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: chat.host), what)
                XCTAssertEqual(chat.navigation.interactivePopGestureRecognizer?.isEnabled, true,
                               "\(what): the swipe back is off while the overlay stands")
                let target: UIView
                switch on {
                    case "the field":
                        target = chat.input
                    case "the live circle":
                        target = live
                    default:
                        try waitUntilGiven(chat)
                        try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
                        target = try waitForView(VideoMessagePreviewView.self, in: chat.host)
                }
                XCTAssertTrue(target.accessibilityPerformEscape(), "\(what): the escape did nothing")
                waitUntilGone(chat)
                guard chat.navigation.topViewController !== chat.screen else {
                    XCTFail("\(what): the conversation stays")
                    continue
                }
                XCTAssertNil(live.superview, "\(what): the live circle stays")
                if on != "the preview" {
                    XCTAssertNil(chat.input.escapeOfTheOverlay, "\(what): the field's escape stays as the circle went")
                }
                XCTAssertNil(dimming(of: chat), "\(what): the header of the screen gone back to is dimmed")
                XCTAssertFalse(holdsTouch(chat.bar), "\(what): the header gone back to takes no touch")
                XCTAssertFalse(chat.bar.accessibilityElementsHidden, "\(what): the header gone back to is not read")
            }
        }
    }

    // MARK: - A swipe back given up (APP-13 i24)

    /// KHANDAQ (APP-13 i24): a swipe back given up keeps the live circle and the preview as they were, as Android's
    /// circle lives till its Back is done: the recording goes on under the swipe and after it, under the header's
    /// dimming, and Stop gives its preview; the preview waits on. The swipe is the transition of the app's navigation
    /// controller driven by the test (SwipeBack), as a finger drives the system's swipe back, given up at 40 %.
    func testASwipeBackGivenUpKeepsTheLiveCircleAndThePreviewAsTheyWere() throws {
        for group in [false, true] {
            for on in ["the live circle", "the preview"] {
                let chat = try conversation(group: group)
                let what = "\(chat.name), \(on)"
                chat.input.beginLockedRecording(video: true)
                let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: chat.host), what)
                var preview: VideoMessagePreviewView?
                if on == "the preview" {
                    try waitUntilGiven(chat)
                    try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
                    preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
                }
                let swipe = try swipeBack(chat, to: 0.4, what)
                XCTAssertEqual(chat.input.isRecording, preview == nil, "\(what): the recording as the swipe began")
                swipe.interaction.cancel()
                waitUntilStill(chat)
                chat.navigation.delegate = nil
                XCTAssertTrue(chat.navigation.topViewController === chat.screen, "\(what): the conversation went")
                if let preview = preview {
                    XCTAssertNotNil(preview.window, "\(what): the preview went with the swipe given up")
                }
                else {
                    guard chat.input.isRecording, live.window != nil else {
                        XCTFail("\(what): the live circle went with the swipe given up")
                        continue
                    }
                }
                let dim = dimming(of: chat)
                XCTAssertNotNil(dim, "\(what): the header lost its dimming with the swipe given up")
                XCTAssertTrue(dim.map { drawnOver($0, chat.bar) } ?? true,
                              "\(what): the header's dimming went under the bar with the swipe")
                XCTAssertFalse(takesTouch(chat.bar), "\(what): the header takes a touch after the swipe")
                if preview == nil {
                    try waitUntilGiven(chat)
                    try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
                    preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
                }
                try XCTUnwrap(preview, what).deleteButton.sendActions(for: .touchUpInside)
                XCTAssertNil(dimming(of: chat), what)
                XCTAssertTrue(takesTouch(chat.bar), what)
            }
        }
    }

    /// KHANDAQ (APP-13 i24): a swipe back that goes through ends the live circle once the conversation is gone, not as
    /// the swipe begins: dropped with nothing said and nothing sent, its overlay, the header's dimming and the field's
    /// escape gone with it; the screen gone back to has its header as ever.
    func testASwipeBackThatGoesThroughEndsTheLiveCircleOnceTheConversationIsGone() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            chat.input.beginLockedRecording(video: true)
            let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: chat.host), chat.name)
            let swipe = try swipeBack(chat, to: 0.6, chat.name)
            XCTAssertTrue(chat.input.isRecording, "\(chat.name): the recording ended as the swipe back began")
            XCTAssertNotNil(live.superview, "\(chat.name): the live circle went as the swipe back began")
            swipe.interaction.finish()
            waitUntilStill(chat)
            chat.navigation.delegate = nil
            guard chat.navigation.topViewController !== chat.screen else {
                XCTFail("\(chat.name): the conversation stays")
                continue
            }
            XCTAssertFalse(chat.input.isRecording, "\(chat.name): the recording goes on with the conversation gone")
            XCTAssertNil(live.superview, "\(chat.name): the live circle stays with the conversation gone")
            XCTAssertNil(circleFirstView(AirToast.self, in: chat.host), "\(chat.name): the drop said something")
            if let files = chat.files {
                XCTAssertEqual(files.sentFileIds.count, 0, "\(chat.name): a circle went with the conversation")
            }
            XCTAssertNil(chat.input.escapeOfTheOverlay, "\(chat.name): the field's escape stays")
            XCTAssertNil(dimming(of: chat), "\(chat.name): the header of the screen gone back to is dimmed")
            XCTAssertFalse(holdsTouch(chat.bar), "\(chat.name): the header gone back to takes no touch")
            XCTAssertFalse(chat.bar.accessibilityElementsHidden, "\(chat.name): the header gone back to is not read")
        }
    }

    // MARK: - A call's screen (APP-13 i25)

    /// KHANDAQ (APP-13 i25): a call's screen coming over the conversation drops its live circle, held or locked, with
    /// nothing said and nothing sent, its overlay, the header's dimming and the field's escape gone with it; the finger
    /// lifted to answer then sends nothing. Each circle is longer than a second and held for 5 seconds by the field's
    /// clock, so that a lift would send it and Stop would give its preview.
    func testACallsScreenDropsALiveCircleHeldOrLockedAndTheFingerLiftedThenSendsNothing() throws {
        for group in [false, true] {
            for held in [true, false] {
                let chat = try conversation(group: group)
                let what = "\(chat.name), \(held ? "held" : "locked")"
                chat.input.holdClock = { Date(timeIntervalSince1970: 0) }
                if held {
                    try play(chat.input, .began, x: 360, y: 20)
                }
                else {
                    chat.input.beginLockedRecording(video: true)
                }
                let live = try XCTUnwrap(circleFirstView(VideoMessageRecordingView.self, in: chat.host), what)
                try waitUntilGiven(chat)
                chat.input.holdClock = { Date(timeIntervalSince1970: 5) }
                let call = try showCall(over: chat, what)
                XCTAssertFalse(chat.input.isRecording, "\(what): the circle goes on under the call's screen")
                XCTAssertNil(live.superview, "\(what): the live circle stays under the call's screen")
                if held {
                    try play(chat.input, .ended, x: 360, y: 20)
                }
                XCTAssertNil(cameOf(chat, within: 4), "\(what): something came of the circle the call's screen dropped")
                XCTAssertNil(chat.input.escapeOfTheOverlay, "\(what): the field's escape stays")
                XCTAssertNil(dimming(of: chat), "\(what): the header stays dimmed")
                try hideCall(call, what)
            }
        }
    }

    /// KHANDAQ (APP-13 i25): a call's screen coming over the conversation pauses the preview of its circle as a tap
    /// pauses it, its sound off from then on, and leaves it standing; the call's screen gone, it stays paused, a tap
    /// plays it on with no sound, and Send sends it (the chat) or Delete deletes it (the group).
    func testACallsScreenPausesThePreviewWithNoSoundAndLeavesItWithItsSendAndDelete() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            chat.input.beginLockedRecording(video: true)
            try waitUntilGiven(chat)
            try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
            let preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
            let player = try XCTUnwrap(preview.player, chat.name)
            XCTAssertGreaterThan(player.rate, 0, "\(chat.name): the preview does not play")
            XCTAssertFalse(player.isMuted, chat.name)
            let call = try showCall(over: chat, chat.name)
            guard preview.window != nil, preview.player === player else {
                XCTFail("\(chat.name): the preview went with the call's screen")
                try hideCall(call, chat.name)
                continue
            }
            XCTAssertEqual(player.rate, 0, "\(chat.name): the preview plays on under the call's screen")
            XCTAssertTrue(player.isMuted, "\(chat.name): the preview keeps its sound under the call's screen")
            XCTAssertEqual(preview.circle.accessibilityLabel, String(localized: "air_media_play_video"), chat.name)
            XCTAssertEqual(sent(by: chat), 0, "\(chat.name): the call's screen sent the preview")
            try hideCall(call, chat.name)
            XCTAssertEqual(player.rate, 0, "\(chat.name): the preview played on by itself as the call's screen went")
            XCTAssertTrue(preview.circle.accessibilityActivate(), chat.name)
            XCTAssertGreaterThan(player.rate, 0, "\(chat.name): a tap does not play the preview after the call")
            XCTAssertTrue(player.isMuted, "\(chat.name): the preview's sound came back before it went")
            if group {
                preview.deleteButton.sendActions(for: .touchUpInside)
                XCTAssertEqual(sent(by: chat), 0, "\(chat.name): Delete sent the preview")
            }
            else {
                preview.sendButton.sendActions(for: .touchUpInside)
                XCTAssertEqual(sent(by: chat), 1, "\(chat.name): Send did not send the preview")
            }
            XCTAssertNil(preview.superview, "\(chat.name): the preview stays")
        }
    }

    /// KHANDAQ (APP-13 i25): while a call's screen stands VoiceOver reads the call alone, and the conversation again
    /// once the screen goes, made small or at the call's end: the call's screen is modal for it, and the screens under
    /// it are out of the reading, as VoiceOver leaves only the views beside a modal one and the call's screen stands in
    /// a container of its own (reachedByVoiceOver: the model of it here). The screen it is shown over is out of the
    /// reading by its own flag (accessibilityElementsHidden), read as it is, whatever the model makes of the views of
    /// UIKit around the call in the test's window.
    func testVoiceOverReadsTheCallAloneWhileItsScreenStandsAndTheConversationAgainOnceItGoes() throws {
        for group in [false, true] {
            let chat = try conversation(group: group)
            let field = try XCTUnwrap(circleView(withIdentifier: "air.chat.voice", in: chat.input), chat.name)
            let under: [UIView] = [field, chat.bar]
            XCTAssertEqual(reachedByVoiceOver(under), [true, true], "\(chat.name): before the call")
            let call = try showCall(over: chat, chat.name)
            let shownOver = try XCTUnwrap(call.presentingViewController?.view, chat.name)
            XCTAssertTrue(shownOver.accessibilityElementsHidden,
                          "\(chat.name): the screen under the call's screen is in the reading")
            let screen = try XCTUnwrap(call.topViewController, chat.name)
            XCTAssertTrue(screen.view.accessibilityViewIsModal, "\(chat.name): the call's screen is not modal")
            let answer = try XCTUnwrap(circleView(withIdentifier: "air.call.answer", in: screen.view), chat.name)
            let decline = try XCTUnwrap(circleView(withIdentifier: "air.call.decline", in: screen.view), chat.name)
            XCTAssertEqual(reachedByVoiceOver(under), [false, false],
                           "\(chat.name): VoiceOver reads the conversation under the call's screen")
            XCTAssertEqual(reachedByVoiceOver([answer, decline]), [true, true],
                           "\(chat.name): VoiceOver does not read the call")
            // Made small, as the call's picture in picture takes it away, and back.
            try hideCall(call, chat.name)
            XCTAssertFalse(shownOver.accessibilityElementsHidden,
                           "\(chat.name): the call's screen made small, the screen under it is out of the reading")
            XCTAssertEqual(reachedByVoiceOver(under), [true, true],
                           "\(chat.name): the call's screen made small, the conversation is not read again")
            try present(call, over: chat, chat.name)
            XCTAssertTrue(shownOver.accessibilityElementsHidden,
                          "\(chat.name): back from small, the screen under the call's screen is in the reading")
            XCTAssertEqual(reachedByVoiceOver(under), [false, false],
                           "\(chat.name): back from small, VoiceOver reads the conversation under the call's screen")
            XCTAssertEqual(reachedByVoiceOver([answer, decline]), [true, true],
                           "\(chat.name): back from small, VoiceOver does not read the call")
            // The call's end.
            try hideCall(call, chat.name)
            XCTAssertFalse(shownOver.accessibilityElementsHidden,
                           "\(chat.name): after the call, the screen under it is out of the reading")
            XCTAssertEqual(reachedByVoiceOver(under), [true, true],
                           "\(chat.name): after the call, the conversation is not read again")
        }
    }

    /// KHANDAQ (APP-13 i25): a call's screen coming over the conversation drops its voice note too, held or hands-free,
    /// with nothing sent, and the finger lifted to answer then sends nothing. The field tells its recording to a
    /// stand-in of the test (VoiceSteps) in the place of its input manager, so that nothing records and nothing asks
    /// for the microphone: from the call's screen to the field's drop the way is the circle's.
    func testACallsScreenDropsAVoiceNoteHeldOrHandsFreeAndTheFingerLiftedThenSendsNothing() throws {
        VideoMessageButtonChoice.recordsVideo = false
        for group in [false, true] {
            for held in [true, false] {
                let chat = try conversation(group: group)
                let what = "\(chat.name), \(held ? "held" : "hands-free")"
                let told = VoiceSteps()
                kept.append(told)
                chat.input.delegate = told
                chat.input.holdClock = { Date(timeIntervalSince1970: 0) }
                if held {
                    try play(chat.input, .began, x: 360, y: 20)
                }
                else {
                    chat.input.beginLockedRecording(video: false)
                }
                XCTAssertEqual(told.steps, ["start"], what)
                XCTAssertFalse(chat.input.recordingIsVideo, what)
                chat.input.holdClock = { Date(timeIntervalSince1970: 5) }
                let call = try showCall(over: chat, what)
                XCTAssertFalse(chat.input.isRecording, "\(what): the voice note goes on under the call's screen")
                if held {
                    try play(chat.input, .ended, x: 360, y: 20)
                }
                XCTAssertEqual(told.steps, ["start", "drop"], "\(what): the call's screen did not drop the voice note")
                XCTAssertNil(circleFirstView(AirToast.self, in: chat.host), "\(what): the drop said something")
                try hideCall(call, what)
                chat.input.abortActiveRecordingIfNeeded()
            }
        }
    }

    // MARK: - Pictures for the eyes

    /// Each conversation with no circle, with its live circle locked and with its preview, a strip of the test's own
    /// drawn after the field.
    func testPicturesOfTheOverlayOverAChatAndAGroup() throws {
        guard let folder = ProcessInfo.processInfo.environment["OVERLAY_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("TEST_RUNNER_OVERLAY_SHOTS names no folder")
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        for group in [false, true] {
            let chat = try conversation(group: group, live: true)
            _ = strip(over: chat)
            let kind = group ? "group" : "chat"
            try shoot(chat, to: folder.appendingPathComponent("\(kind)-1-at-rest.png"))
            chat.input.beginLockedRecording(video: true)
            settle(for: 0.4)
            try shoot(chat, to: folder.appendingPathComponent("\(kind)-2-live.png"))
            try waitUntilGiven(chat)
            try button("air.chat.recording.send", of: chat).sendActions(for: .touchUpInside)
            let preview = try waitForView(VideoMessagePreviewView.self, in: chat.host)
            settle(for: 0.4)
            try shoot(chat, to: folder.appendingPathComponent("\(kind)-3-preview.png"))
            preview.deleteButton.sendActions(for: .touchUpInside)
        }
    }

    // MARK: - The conversations

    /// A conversation on the screen of a window: the controller pushed in the app's navigation controller over a screen
    /// of the test's own, its field, and the source its circles record.
    private struct Conversation {
        let name: String
        let screen: UIViewController
        let navigation: UINavigationController
        let window: UIWindow
        let input: ChatInputView
        let source: SyntheticVideoMessageSource
        /// The source gave every picture and its sound (or was stopped first).
        let given: Given
        /// The files a chat with a person sends through; nil for the group.
        let files: KeptFilesMock?
        /// What the group sends through; nil for the chat.
        let groups: OCTSubmanagerGroupsMock?

        var host: UIView {
            return screen.view
        }

        var bar: UINavigationBar {
            return navigation.navigationBar
        }
    }

    /// A profile of the test's own with a chat with a contact, or a group with one other member.
    private final class World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let objects: OCTSubmanagerObjectsMock

        init(realmManager: OCTRealmManager, chat: OCTChat) {
            self.realmManager = realmManager
            self.chat = chat
            objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        }

        func write(_ body: (RLMRealm) throws -> Void) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            do {
                try body(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }

    private func world(group: Bool) throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("circle-screen-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        if group {
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 2
            chat.lastReadDateInterval = Date().timeIntervalSince1970
            realmManager.add(chat)
            let world = World(realmManager: realmManager, chat: chat)
            kept.append(world.objects)
            try world.write { realm in
                let member = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
                member.chatUniqueIdentifier = chat.uniqueIdentifier
                member.peerId = 7
                member.peerName = "Member"
                member.peerPublicKeyHex = String(repeating: "A1", count: 32)
                realm.add(member)
            }
            return world
        }
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Contact"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let world = World(realmManager: realmManager, chat: chat)
        kept.append(world.objects)
        return world
    }

    /// Whether a source of the tests gave everything, heard from the start: it tells so once, on the main queue.
    fileprivate final class Given {
        var done = false
    }

    /// The chat with the contact or the group, pushed over a screen of the test's own, its circles recording
    /// `seconds` of the tests' source, `live` at the pace of a camera (its pictures shown in the live circle).
    private func conversation(group: Bool, seconds: Double = 1.6, live: Bool = false) throws -> Conversation {
        let source = SyntheticVideoMessageSource(seconds: seconds, live: live)
        let given = Given()
        source.onDone = {
            given.done = true
        }
        VideoMessageRecorder.makeSource = { source }
        let world = try self.world(group: group)
        let realm: RLMRealm = world.realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        user.publicKey = String(repeating: "C0DE", count: 16)
        let screen: UIViewController
        var files: KeptFilesMock?
        var groupFiles: OCTSubmanagerGroupsMock?
        if group {
            let groups = OCTSubmanagerGroupsMock()
            groupFiles = groups
            groups.realm = realm
            groups.selfPublicKey = String(repeating: "C0DE", count: 16)
            groups.onlinePeers[world.chat.groupNumber] = [7]
            let friends = OCTSubmanagerFriendsMock()
            let delegate = QuietOverlayGroup()
            kept += [groups, friends, chats, user, delegate]
            screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: world.chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: world.objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        }
        else {
            let sent = KeptFilesMock()
            files = sent
            let delegate = QuietOverlayConversation()
            kept += [chats, sent, user, delegate]
            screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: world.chat,
                                           submanagerChats: chats,
                                           submanagerObjects: world.objects,
                                           submanagerFiles: sent,
                                           submanagerUser: user,
                                           delegate: delegate)
        }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = AirWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let navigation = KhandaqNavigationController(rootViewController: UIViewController())
        window.rootViewController = navigation
        window.isHidden = false
        navigation.pushViewController(screen, animated: false)
        window.layoutIfNeeded()
        windows.append(window)
        settle(for: 0.6)
        let input = try XCTUnwrap(circleFirstView(ChatInputView.self, in: screen.view), "no field")
        return Conversation(name: group ? "the group" : "the chat", screen: screen, navigation: navigation,
                            window: window, input: input, source: source, given: given, files: files,
                            groups: groupFiles)
    }

    /// A strip the test draws after the field, over its place, as a conversation draws its strips, its tray and its
    /// reply: it took a touch and was read over the overlay's dimming before APP-13 i23.
    private func strip(over chat: Conversation) -> UILabel {
        let frame = CGRect(x: 0, y: chat.input.frame.minY - 48, width: chat.host.bounds.width, height: 44)
        let strip = UILabel(frame: frame)
        strip.text = "In transit"
        strip.backgroundColor = KQColor.surface
        strip.isUserInteractionEnabled = true
        chat.host.addSubview(strip)
        kept.append(strip)
        return strip
    }

    // MARK: - Looking

    /// A view of the conversation's screen by its identifier, its words, or its kind.
    private func name(_ view: UIView) -> String {
        if let identifier = view.accessibilityIdentifier, !identifier.isEmpty {
            return identifier
        }
        if let text = (view as? UILabel)?.text {
            return "\"\(text)\""
        }
        return String(describing: type(of: view))
    }

    /// The views of the conversation's screen over `overlay` that are seen, the field aside.
    private func over(_ overlay: UIView, in chat: Conversation) -> [String] {
        let views = chat.host.subviews
        guard let index = views.firstIndex(where: { $0 === overlay }) else {
            return ["no overlay"]
        }
        return views[(index + 1)...].filter { $0 !== chat.input && seen($0) }.map { name($0) }
    }

    /// Whether VoiceOver reaches each view, by what it is told: none of the views on the way from the window to it out
    /// of the reading, hidden or clear, and none of them beside a modal view, whose siblings VoiceOver leaves.
    private func reachedByVoiceOver(_ views: [UIView]) -> [Bool] {
        return views.map { view in
            guard view.window != nil else {
                return false
            }
            var step: UIView? = view
            while let current = step {
                if !seen(current) || current.accessibilityElementsHidden {
                    return false
                }
                let siblings = current.superview?.subviews ?? []
                if siblings.contains(where: { $0 !== current && $0.accessibilityViewIsModal && seen($0) }) {
                    return false
                }
                step = current.superview
            }
            return true
        }
    }

    /// The files the conversation sent: through its files for a person, through the group's for the group.
    private func sent(by chat: Conversation) -> Int {
        return chat.files?.sentFileIds.count ?? chat.groups?.sentFilePaths.count ?? 0
    }

    /// What came of the conversation's circle within `seconds`: a file that went, its preview, or a word over the
    /// field; nil for nothing.
    private func cameOf(_ chat: Conversation, within seconds: TimeInterval) -> String? {
        let until = Date(timeIntervalSinceNow: seconds)
        repeat {
            if sent(by: chat) > 0 {
                return "a file went"
            }
            if circleFirstView(VideoMessagePreviewView.self, in: chat.host) != nil {
                return "a preview"
            }
            if circleFirstView(AirToast.self, in: chat.host) != nil {
                return "a word over the field"
            }
            settle(for: 0.05)
        } while Date() < until
        return nil
    }

    /// The views of the conversation's screen that are seen and that VoiceOver reads, the field and `overlay` aside.
    private func read(besides overlay: UIView, in chat: Conversation) -> [String] {
        return chat.host.subviews
            .filter { $0 !== chat.input && $0 !== overlay && seen($0) && !$0.accessibilityElementsHidden }
            .map { name($0) }
    }

    private func seen(_ view: UIView) -> Bool {
        return !view.isHidden && view.alpha > 0.01
    }

    /// What a touch reaches at points of `overlay`, 30 points apart, other than the overlay: the view of the screen it
    /// is in, once each.
    private func touchedThrough(_ overlay: UIView, in chat: Conversation) -> [String] {
        var reached: [String] = []
        let frame = overlay.frame
        var y = frame.minY + 15
        while y < frame.maxY {
            var x = frame.minX + 15
            while x < frame.maxX {
                if let hit = chat.host.hitTest(CGPoint(x: x, y: y), with: nil), !hit.isDescendant(of: overlay) {
                    var top = hit
                    while let superview = top.superview, superview !== chat.host {
                        top = superview
                    }
                    let what = name(top)
                    if !reached.contains(what) {
                        reached.append(what)
                    }
                }
                x += 30
            }
            y += 30
        }
        return reached
    }

    /// Whether a touch at the middle of each control reaches it, on the conversation's window.
    private func reached(_ controls: [UIView], in chat: Conversation) -> [Bool] {
        return controls.map { control in
            let middle = control.convert(CGPoint(x: control.bounds.midX, y: control.bounds.midY), to: nil)
            return chat.window.hitTest(middle, with: nil).map { $0.isDescendant(of: control) } ?? false
        }
    }

    /// Whether the bar takes a touch on its row of the title, as UIKit asks it for one: the bar's own hit test at
    /// points 30 apart along the row, wherever the header's dimming stands (KhandaqNavigationBar.holdTouch). For a bar
    /// with its way back on the row: a screen pushed over another.
    private func takesTouch(_ bar: UINavigationBar) -> Bool {
        let y = min(bar.bounds.height, KhandaqNavigationBar.rowHeight) / 2
        return stride(from: CGFloat(15), to: bar.bounds.width, by: 30).contains { x in
            bar.hitTest(CGPoint(x: x, y: y), with: nil) != nil
        }
    }

    /// Whether something holds the bar's touch (KhandaqNavigationBar.holdTouch): for the bar of the screen gone back
    /// to, which has nothing on its row to touch.
    private func holdsTouch(_ bar: UINavigationBar) -> Bool {
        return (bar as? KhandaqNavigationBar)?.touchHeld ?? false
    }

    /// The dimming over the header's bar, while it stands.
    private func dimming(of chat: Conversation) -> UIView? {
        return circleView(withIdentifier: "air.chat.circle.header-dimming", in: chat.navigation.view)
    }

    private func button(_ identifier: String, of chat: Conversation) throws -> UIButton {
        return try XCTUnwrap(circleView(withIdentifier: identifier, in: chat.input) as? UIButton,
                             "\(chat.name): no \(identifier)")
    }

    /// Whether `view` is drawn over `under`, both views of one superview.
    private func drawnOver(_ view: UIView, _ under: UIView) -> Bool {
        guard let views = view.superview?.subviews, under.superview === view.superview,
              let mine = views.firstIndex(where: { $0 === view }),
              let theirs = views.firstIndex(where: { $0 === under }) else {
            return false
        }
        return mine > theirs
    }

    private func frameInWindow(_ view: UIView) -> CGRect {
        return view.convert(view.bounds, to: nil)
    }

    private func close(_ one: CGRect, _ other: CGRect) -> Bool {
        return abs(one.minX - other.minX) < 0.5 && abs(one.minY - other.minY) < 0.5
            && abs(one.width - other.width) < 0.5 && abs(one.height - other.height) < 0.5
    }

    private func said(_ moves: [UIView?], _ names: [(String, UIView)]) -> [String] {
        return moves.map { view in
            guard let view = view else {
                return "nothing"
            }
            return names.first { $0.1 === view }?.0 ?? "another view"
        }
    }

    /// A screen reader the field tells where its focus goes (ChatInputView.post, isFocused and focusedElement),
    /// standing nowhere yet.
    private func listen() -> ScreenReader {
        if postBefore == nil {
            postBefore = ChatInputView.post
            isFocusedBefore = ChatInputView.isFocused
            focusedElementBefore = ChatInputView.focusedElement
        }
        let reader = ScreenReader()
        ChatInputView.post = { notification, argument in
            reader.hear(notification, argument)
        }
        ChatInputView.isFocused = { view in
            return view === reader.focused
        }
        ChatInputView.focusedElement = {
            return reader.focused
        }
        kept.append(reader)
        return reader
    }

    private func play(_ input: ChatInputView, _ state: UIGestureRecognizer.State, x: CGFloat, y: CGFloat) throws {
        let press = CirclePress(target: nil, action: nil)
        press.playedState = state
        press.playedPoint = CGPoint(x: x, y: y)
        input.voiceLongPress(press)
    }

    // MARK: - Waits and pictures

    private func settle(for seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    /// The navigation's views laid out, the header's dimming with them, and a turn of the run loop after.
    private func layOut(_ chat: Conversation) {
        chat.navigation.view.setNeedsLayout()
        chat.window.layoutIfNeeded()
        settle(for: 0.2)
        chat.window.layoutIfNeeded()
    }

    /// Until the source of the conversation's circle has given everything, two minutes at most.
    private func waitUntilGiven(_ chat: Conversation, timeout: TimeInterval = 120) throws {
        let until = Date(timeIntervalSinceNow: timeout)
        while !chat.given.done && Date() < until {
            settle(for: 0.05)
        }
        _ = try XCTUnwrap(chat.given.done ? chat.source : nil, "\(chat.name): the source did not give everything")
    }

    private func waitForView<T: UIView>(_ type: T.Type, in root: UIView, timeout: TimeInterval = 30) throws -> T {
        let until = Date(timeIntervalSinceNow: timeout)
        while Date() < until {
            if let found = circleFirstView(type, in: root) {
                return found
            }
            settle(for: 0.05)
        }
        return try XCTUnwrap(circleFirstView(type, in: root), "no \(type)")
    }

    /// The screen of a call that comes in, over the conversation as CallCoordinator shows it: in the call's own
    /// navigation (CallScreenNavigationController), presented over what the window shows, once it stands.
    private func showCall(over chat: Conversation, _ what: String) throws -> CallScreenNavigationController {
        let screen = CallIncomingController(theme: ThemeAppearance.resolvedTheme(), callerName: "Caller")
        let call = CallScreenNavigationController(callScreen: screen)
        try present(call, over: chat, what)
        return call
    }

    /// The call's screen presented over the topmost screen of the conversation's window, as CallCoordinator shows it at
    /// the call's start and from picture in picture, once it stands, 3 seconds at most.
    private func present(_ call: CallScreenNavigationController, over chat: Conversation, _ what: String) throws {
        var top: UIViewController = chat.navigation
        while let shown = top.presentedViewController {
            top = shown
        }
        top.present(call, animated: true)
        let until = Date(timeIntervalSinceNow: 3)
        while Date() < until, call.view.window == nil || call.isBeingPresented || call.transitionCoordinator != nil {
            settle(for: 0.05)
        }
        settle(for: 0.1)
        _ = try XCTUnwrap(call.view.window, "\(what): the call's screen did not come")
    }

    /// The call's screen gone as CallCoordinator takes it away, made small or at the call's end: its presenter
    /// dismisses it; 3 seconds at most.
    private func hideCall(_ call: CallScreenNavigationController, _ what: String) throws {
        call.presentingViewController?.dismiss(animated: true)
        let until = Date(timeIntervalSinceNow: 3)
        while Date() < until, call.viewIfLoaded?.window != nil || call.presentingViewController != nil {
            settle(for: 0.05)
        }
        settle(for: 0.1)
        XCTAssertNil(call.viewIfLoaded?.window, "\(what): the call's screen stays")
    }

    /// Until the conversation has left the window, its way back over, 2 seconds at most.
    private func waitUntilGone(_ chat: Conversation) {
        let until = Date(timeIntervalSinceNow: 2)
        while Date() < until, chat.screen.view.window != nil || chat.navigation.transitionCoordinator != nil {
            settle(for: 0.05)
        }
        settle(for: 0.1)
    }

    /// The conversation's swipe back begun and held at `fraction` of its way: the pop of the app's navigation
    /// controller, driven as a finger drives the system's swipe back (SwipeBack).
    private func swipeBack(_ chat: Conversation, to fraction: CGFloat, _ what: String) throws -> SwipeBack {
        let swipe = SwipeBack()
        kept.append(swipe)
        chat.navigation.delegate = swipe
        _ = chat.navigation.popViewController(animated: true)
        let until = Date(timeIntervalSinceNow: 2)
        while !swipe.began && Date() < until {
            settle(for: 0.02)
        }
        _ = try XCTUnwrap(swipe.began ? swipe : nil, "\(what): the swipe back did not begin")
        swipe.interaction.update(fraction)
        settle(for: 0.1)
        XCTAssertNotNil(chat.navigation.transitionCoordinator, "\(what): the swipe back ended by itself")
        return swipe
    }

    /// Until the navigation has no change of its stack under way or waiting, 3 seconds at most.
    private func waitUntilStill(_ chat: Conversation) {
        let until = Date(timeIntervalSinceNow: 3)
        while Date() < until, chat.navigation.transitionCoordinator != nil
            || (chat.navigation as? KhandaqNavigationController)?.isChangingStack == true {
            settle(for: 0.02)
        }
        settle(for: 0.1)
    }

    /// The window drawn at two pixels a point, as AirAppearanceExchangeTests draws its screens (a window of the test
    /// host is on no screen, so drawHierarchy gives black).
    private func shoot(_ chat: Conversation, to url: URL) throws {
        let window = chat.window
        window.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image), "no picture").write(to: url)
    }
}

private final class QuietOverlayConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/// What a conversation's field tells of its voice note, in the place of its input manager: nothing records and nothing
/// asks for the microphone, as AirVoiceHoldTests hears its composer.
private final class VoiceSteps: ChatInputViewDelegate {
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

private final class QuietOverlayGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

/// KHANDAQ (APP-13 i24): the swipe back of these tests, a pop the test drives by hand, as a finger drives UIKit's, to
/// give up or to take (StackGuardTests' SwipeBack): UIKit runs it as any interactive transition, the screens'
/// appearance as it begins, and as it is given up or taken.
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
            let givenUp = transitionContext.transitionWasCancelled
            if givenUp {
                // As UIKit's own swipe back: the screen that was to come leaves the window again.
                to.removeFromSuperview()
            }
            transitionContext.completeTransition(!givenUp)
        })
    }
}
