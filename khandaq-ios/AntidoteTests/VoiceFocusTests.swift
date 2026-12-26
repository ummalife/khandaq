// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (APP-13 i4, docs/SPOKEN.md sections 4 and 5; Android's VoiceFocusTest): Listen and Pause of a voice note are
 one button on iOS, whose name changes at a tap and as the note ends. VoiceOver says an element's name as its focus
 comes to it, not as it changes under it, so a new name under VoiceOver's focus is said again by a layout change that
 names the button, where the focus already stands; a focus elsewhere stays, and nothing is said. The speed, which goes
 as the note ends, gives VoiceOver's focus on it to the play button. The same for the play button of a row of the
 gallery's Voice. Through ChatVoiceMessageView.post and isFocused.
 */
final class VoiceFocusTests: XCTestCase {
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?
    /// What went to VoiceOver: each layout change and the element it named.
    private var told: [(notification: UIAccessibilityNotifications, element: AnyObject?)] = []
    /// Where VoiceOver's focus stands for the test.
    private var focused: UIView?

    override func setUp() {
        super.setUp()
        postBefore = ChatVoiceMessageView.post
        isFocusedBefore = ChatVoiceMessageView.isFocused
        told = []
        focused = nil
        ChatVoiceMessageView.post = { [weak self] notification, argument in
            self?.told.append((notification, argument as AnyObject?))
        }
        ChatVoiceMessageView.isFocused = { [weak self] view in
            return self?.focused === view
        }
    }

    override func tearDown() {
        focused = nil
        told = []
        if let post = postBefore {
            ChatVoiceMessageView.post = post
        }
        if let isFocused = isFocusedBefore {
            ChatVoiceMessageView.isFocused = isFocused
        }
        super.tearDown()
    }

    /// A tap on Listen with VoiceOver's focus on it: Pause is said again, once, by a layout change that names the
    /// button; the note playing on says nothing more.
    func testListenThatBecomesPauseUnderTheFocusIsSaidAgain() throws {
        let note = ChatVoiceMessageView()
        let button = try playButton(of: note)
        focused = button
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertTrue(told.isEmpty, "Listen said again with no change of the name")

        note.update(isPlaying: true, progress: 0.1, currentTime: 1, duration: 14, enabled: true)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_pause"))
        assertSaidAgain(button, times: 1, "Pause under the focus was not said again, or not once")

        note.update(isPlaying: true, progress: 0.2, currentTime: 3, duration: 14, enabled: true)
        note.update(isPlaying: true, progress: 0.3, currentTime: 4, duration: 14, enabled: true)
        XCTAssertEqual(told.count, 1, "the note playing on said its button again")
    }

    /// The note ends with VoiceOver's focus on Pause: Listen is said again, once.
    func testPauseThatBecomesListenAsTheNoteEndsUnderTheFocusIsSaidAgain() throws {
        let note = ChatVoiceMessageView()
        let button = try playButton(of: note)
        note.update(isPlaying: true, progress: 0.9, currentTime: 13, duration: 14, enabled: true)
        XCTAssertTrue(told.isEmpty, "a name that changed with the focus elsewhere was said")
        focused = button

        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_listen"))
        assertSaidAgain(button, times: 1, "Listen at the note's end under the focus was not said again, or not once")
    }

    /// VoiceOver's focus elsewhere: the button takes its new names, nothing is said, and no focus moves.
    func testAFocusElsewhereStaysAndNothingIsSaid() throws {
        let note = ChatVoiceMessageView()
        let button = try playButton(of: note)
        let elsewhere = UILabel()
        focused = elsewhere
        note.update(isPlaying: true, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_pause"))
        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_voice_listen"))
        note.showSpeed(1.5)
        note.showSpeed(nil)
        XCTAssertTrue(told.isEmpty, "a focus that stood elsewhere was told or moved: \(told.map { $0.element })")
    }

    /// The speed goes as the note ends, with VoiceOver's focus on it: the focus goes to the play button, which says
    /// Listen by then. KHANDAQ (APP-13 i13): a new speed under its focus is said again there first, which moves
    /// nothing.
    func testTheSpeedThatGoesAtTheEndGivesTheFocusToThePlayButton() throws {
        let note = ChatVoiceMessageView()
        let button = try playButton(of: note)
        note.update(isPlaying: true, progress: 0.5, currentTime: 7, duration: 14, enabled: true)
        note.showSpeed(1.5)
        let speed = try speedButton(of: note)
        focused = speed
        note.showSpeed(2)
        assertSaidAgain(speed, times: 1, "a new speed under the focus was not said again where it stands, or not once")
        told = []

        note.update(isPlaying: false, progress: 0, currentTime: 0, duration: 14, enabled: true)
        XCTAssertTrue(told.isEmpty, "Listen was said with the focus on the speed")
        note.showSpeed(nil)
        XCTAssertNil(note.shownSpeedText)
        assertSaidAgain(button, times: 1, "the speed that went did not give its focus to the play button, or not once")
        note.showSpeed(nil)
        XCTAssertEqual(told.count, 1, "the speed gone already gave the focus again")
    }

    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5): a tap on the speed with VoiceOver's focus on it gives the next
    /// speed, which VoiceOver does not read under its focus: it is said again where the focus stands, by a layout
    /// change that names the speed, once a speed. The same speed again says nothing, and with the focus elsewhere
    /// nothing is said and no focus moves. It changed in silence.
    func testANewSpeedUnderTheFocusIsSaidAgainWhereItStands() throws {
        let note = ChatVoiceMessageView()
        note.update(isPlaying: true, progress: 0.2, currentTime: 3, duration: 14, enabled: true)
        note.showSpeed(1)
        XCTAssertTrue(told.isEmpty, "the speed that came said something")
        let speed = try speedButton(of: note)
        focused = speed
        note.showSpeed(1.5)
        XCTAssertEqual(speed.accessibilityValue, VoicePlaybackSpeed.text(for: 1.5))
        assertSaidAgain(speed, times: 1, "the new speed under the focus was not said again, or not once")
        note.showSpeed(1.5)
        assertSaidAgain(speed, times: 1, "the same speed was said again")
        focused = UILabel()
        note.showSpeed(2)
        assertSaidAgain(speed, times: 1, "a new speed with the focus elsewhere was said, or moved the focus")
    }

    /// The play button of a row of the gallery's Voice says its new name under VoiceOver's focus, as in the
    /// conversation, and nothing with the focus elsewhere.
    func testTheGallerysRowSaysItsNewNameUnderTheFocus() {
        let row = ChatGalleryRowCell(frame: CGRect(x: 0, y: 0, width: 390, height: 72))
        let entry = voiceEntry()
        row.configure(entry, first: true, last: true, day: "Today", playing: false)
        XCTAssertEqual(row.playButton.accessibilityLabel, String(localized: "air_voice_listen"))
        focused = row.playButton

        row.configure(entry, first: true, last: true, day: "Today", playing: true)
        XCTAssertEqual(row.playButton.accessibilityLabel, String(localized: "air_voice_pause"))
        assertSaidAgain(row.playButton, times: 1, "Pause of the gallery's row under the focus was not said again")
        row.configure(entry, first: true, last: true, day: "Today", playing: true)
        XCTAssertEqual(told.count, 1, "the same name was said again")

        focused = nil
        row.configure(entry, first: true, last: true, day: "Today", playing: false)
        XCTAssertEqual(row.playButton.accessibilityLabel, String(localized: "air_voice_listen"))
        XCTAssertEqual(told.count, 1, "a name that changed with the focus elsewhere was said")
    }

    /// The name of a button said again from where it is: every layout change named it, `times` in all.
    private func assertSaidAgain(_ button: UIView, times: Int, _ message: String,
                                 file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(told.count, times, message, file: file, line: line)
        for one in told {
            XCTAssertEqual(one.notification, UIAccessibilityLayoutChangedNotification, message, file: file, line: line)
            XCTAssertTrue(one.element === button, "the focus went elsewhere: \(String(describing: one.element))",
                          file: file, line: line)
        }
    }

    private func playButton(of note: ChatVoiceMessageView) throws -> AirPlayButton {
        return try XCTUnwrap(note.subviews.compactMap { $0 as? AirPlayButton }.first, "the voice note has no button")
    }

    /// The speed of the note, found by its identifier.
    private func speedButton(of note: ChatVoiceMessageView) throws -> UIView {
        var next: [UIView] = [note]
        var found: UIView?
        while found == nil, let view = next.popLast() {
            if view.accessibilityIdentifier == "air.voice.speed" {
                found = view
            }
            next.append(contentsOf: view.subviews)
        }
        return try XCTUnwrap(found, "the voice note has no speed")
    }

    /// A voice note of the gallery's Voice that is here and plays in its row.
    private func voiceEntry() -> ChatGalleryEntry {
        return ChatGalleryEntry(messageId: "voice-1", tab: .voice, kind: .voice, state: .here, tap: .play,
                                date: Date(timeIntervalSince1970: 1_766_000_000), albumKey: nil, albumIndex: 0,
                                name: "Voice message", size: 24_000, path: "/tmp/voice-1.ogg", ours: false,
                                author: "Amina", progress: 1, seconds: 14, playsInRow: false, previewOnly: false)
    }
}
