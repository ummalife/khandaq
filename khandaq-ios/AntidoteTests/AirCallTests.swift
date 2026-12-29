// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/**
 Calls (redesign stage 3, E9) as plain values: the call in the transcript, its length in tabular
 figures, what the call button says about someone offline, the link line of the call screen, and the
 words of the controls VoiceOver reads.
 */
class AirCallTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        use("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheLengthOfACall() {
        XCTAssertEqual(AirCallText.duration(0), "0:00")
        XCTAssertEqual(AirCallText.duration(-3), "0:00")
        XCTAssertEqual(AirCallText.duration(.nan), "0:00")
        XCTAssertEqual(AirCallText.duration(42.9), "0:42")
        XCTAssertEqual(AirCallText.duration(725), "12:05")
        XCTAssertEqual(AirCallText.duration(3729), "1:02:09")
    }

    func testACallInTheTranscript() {
        XCTAssertEqual(AirCallText.entry(answered: true, duration: 252, incoming: true), "Call, 4:12")
        XCTAssertEqual(AirCallText.entry(answered: true, duration: 1473, incoming: false), "Call, 24:33")
        // Theirs that nobody answered is missed; ours simply had no answer.
        XCTAssertEqual(AirCallText.entry(answered: false, duration: 0, incoming: true), "Missed call")
        XCTAssertEqual(AirCallText.entry(answered: false, duration: 0, incoming: false), "No answer")

        use("ru")
        XCTAssertEqual(AirCallText.entry(answered: true, duration: 252, incoming: true), "Звонок, 4:12")
        XCTAssertEqual(AirCallText.entry(answered: false, duration: 0, incoming: true), "Пропущенный звонок")
    }

    func testTheListSaysOfACallWhatTheTranscriptSays() {
        // A message of the store cannot be made here (its links are not Realm types in the test bundle),
        // so the call goes in as it lies in the message.
        let call = OCTMessageCall()
        call.callEvent = .answered
        call.callDuration = 1473
        // The forks wrote "Call finished - 24:33" under the name, a hyphen standing for a dash.
        XCTAssertEqual(ChatListContent.callPreview(call, outgoing: false), ChatListContent.Preview(text: "Call, 24:33", kind: .message))
        XCTAssertEqual(ChatListContent.callPreview(call, outgoing: true).text, "Call, 24:33")
        call.callEvent = .unanswered
        XCTAssertEqual(ChatListContent.callPreview(call, outgoing: false).text, "Missed call")
        XCTAssertEqual(ChatListContent.callPreview(call, outgoing: true).text, "No answer")

        use("ru")
        call.callEvent = .answered
        XCTAssertEqual(ChatListContent.callPreview(call, outgoing: false).text, "Звонок, 24:33")
    }

    /// The name stands between FSI and PDI in the words (docs/NAMES.md §6.2, PARITY CNT-09; #468): an Arabic name does
    /// not turn the English line around it.
    func testTheCallButtonSaysWhyACallWillNotGetThrough() {
        XCTAssertEqual(AirCallText.offlineTitle(name: "Yusuf"), "\u{2068}Yusuf\u{2069} is offline: the call will not get through")
        // With a push token their phone is woken first, with a signal that carries no text.
        XCTAssertTrue(AirCallText.offlineDetail(hasPush: true).contains("no text"))
        XCTAssertFalse(AirCallText.offlineDetail(hasPush: false).contains("signal"))

        use("ru")
        XCTAssertEqual(AirCallText.offlineTitle(name: "Юсуф"), "\u{2068}Юсуф\u{2069} не в сети: звонок не дойдёт")
        XCTAssertEqual(AirCallText.waiting(name: "Юсуф"), "Ждём, когда \u{2068}Юсуф\u{2069} появится в сети")
    }

    func testTheLinkLineOfTheCallScreen() {
        XCTAssertEqual(AirCallText.line(.direct), "Direct link")
        XCTAssertEqual(AirCallText.line(.relay), "Via a relay")
        XCTAssertEqual(AirCallText.line(.none), "No link right now")
        XCTAssertEqual(AirLinkState(friend: nil), .none)
    }

    func testTheControlsSayWhatTheyAreAndWhetherTheyAreOn() {
        let mute = CallButton(theme: nil, type: .mute, buttonSize: .small)
        XCTAssertEqual(mute.accessibilityLabel, "Microphone")
        XCTAssertEqual(mute.accessibilityValue, "on")
        // The microphone switch is selected while the microphone is muted.
        mute.isSelected = true
        XCTAssertEqual(mute.accessibilityValue, "off")

        let camera = CallButton(theme: nil, type: .video, buttonSize: .small)
        XCTAssertEqual(camera.accessibilityValue, "off")
        camera.isSelected = true
        XCTAssertEqual(camera.accessibilityValue, "on")

        let end = CallButton(theme: nil, type: .decline, buttonSize: .small)
        XCTAssertEqual(end.accessibilityLabel, "End")
        XCTAssertNil(end.accessibilityValue)
    }

    /// C07: 60 on a call that is on, 64 while it rings; a switch at rest is call-control with a white glyph, on it is
    /// call-control-on with a glyph of the ground.
    func testTheControlsOfACallTakeTheKitsSizesAndColours() {
        let end = CallButton(theme: nil, type: .decline, buttonSize: .small)
        XCTAssertEqual(end.intrinsicContentSize, CGSize(width: 60, height: 60))
        XCTAssertEqual(end.layer.cornerRadius, 30)
        XCTAssertEqual(end.backgroundColor, KQColor.dangerFill)
        let decline = CallButton(theme: nil, type: .decline, buttonSize: .big)
        XCTAssertEqual(decline.intrinsicContentSize, CGSize(width: 64, height: 64))
        XCTAssertEqual(decline.layer.cornerRadius, 32)
        // While it rings: Answer green, With video neutral, so the camera is never turned on by mistake.
        XCTAssertEqual(CallButton(theme: nil, type: .answerAudio, buttonSize: .big).backgroundColor, KQColor.liveFill)
        let withVideo = CallButton(theme: nil, type: .answerVideo, buttonSize: .big)
        XCTAssertEqual(withVideo.backgroundColor, KQColor.callControl)
        XCTAssertEqual(withVideo.tintColor, KQColor.fixedWhite)

        let speaker = CallButton(theme: nil, type: .speaker, buttonSize: .small)
        XCTAssertEqual(speaker.backgroundColor, KQColor.callControl)
        XCTAssertEqual(speaker.tintColor, KQColor.fixedWhite)
        speaker.isSelected = true
        XCTAssertEqual(speaker.backgroundColor, KQColor.callControlOn)
        XCTAssertEqual(speaker.tintColor, KQColor.callGround)
    }

    func testAControlKeepsItsWordUnderTheCircle() {
        let control = AirCallControl(button: CallButton(theme: nil, type: .decline, buttonSize: .big), title: "Decline")
        XCTAssertEqual(control.button.accessibilityLabel, "Decline")
        control.title = "Cancel"
        XCTAssertEqual(control.button.accessibilityLabel, "Cancel")

        // C07: the circle at its own side, the word under it in the caption size at 500.
        let small = AirCallControl(button: CallButton(theme: nil, type: .mute, buttonSize: .small), title: "Microphone")
        small.frame = CGRect(x: 0, y: 0, width: 84, height: 100)
        small.layoutIfNeeded()
        XCTAssertEqual(small.button.frame.size, CGSize(width: 60, height: 60))
        let caption = small.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertEqual(caption?.font.pointSize, KQFont.font(.caption, weight: 500).pointSize)
        XCTAssertEqual(caption?.frame.minY ?? 0, 68, accuracy: 0.5)
    }

    /// C07: the link bare in the middle of a call without video, a chip over video; its words in the colour of its
    /// mark, call-link while there is a link and call-ink-2 while there is none.
    func testTheLinkOfACallIsWrittenInTheColourOfItsMark() {
        let chip = AirCallLinkChip()
        XCTAssertEqual(chip.backgroundColor, KQColor.scrim)
        chip.configure(.direct)
        XCTAssertEqual(chip.label.textColor, KQColor.callLink)
        chip.configure(.relay)
        XCTAssertEqual(chip.label.textColor, KQColor.callLink)
        chip.configure(.none)
        XCTAssertEqual(chip.label.textColor, KQColor.callInk2)
        chip.isBare = true
        XCTAssertEqual(chip.backgroundColor, .clear)
        chip.isBare = false
        XCTAssertEqual(chip.backgroundColor, KQColor.scrim)

        // The mark elsewhere keeps the colours of the app.
        let mark = AirLinkMarkView()
        mark.configure(.direct)
        XCTAssertEqual(mark.color, KQColor.live)
        mark.configure(.none)
        XCTAssertEqual(mark.color, KQColor.ink3)
    }

    /// C07: the top bar is a decoration: 54 high, its mark and word not read by VoiceOver.
    func testTheTopBarOfACallIsADecoration() {
        let bar = AirCallTopBar()
        let size = bar.systemLayoutSizeFitting(CGSize(width: 390, height: 0), withHorizontalFittingPriority: .required,
                                               verticalFittingPriority: .fittingSizeLevel)
        XCTAssertEqual(size.height, KQSize.callTop)
        XCTAssertTrue(bar.brand.accessibilityElementsHidden)
        XCTAssertFalse(bar.brand.isAccessibilityElement)
        XCTAssertEqual(bar.brand.arrangedSubviews.compactMap { ($0 as? UILabel)?.text }, ["Khandaq"])
    }

    private func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }
}

/**
 KHANDAQ (calls, 27.11): the rate a call sends its video at. It was a fixed 4000 kbit/s that no loss report changed;
 it starts low now, goes down at once to toxav's suggestion when the other side loses a tenth or more of the call,
 not again while the reports still describe the rate before, and climbs back by a tenth after a quiet spell. KHANDAQ
 (task 55, docs/DESIGN-call-quality.md section 8): up to the ceiling of Camera quality (2000 kbit/s for HD, 4000 for Full
 HD) or of the network when it is lower, told as the video starts and every second after.
 */
class VideoBitRateAdapterTests: XCTestCase {
    func testACallStartsAt600AndStaysBetween150And2000() {
        let adapter = OCTVideoBitRateAdapter.forCalls()

        XCTAssertEqual(adapter.startBitRate, 600)
        XCTAssertEqual(adapter.floorBitRate, 150)
        XCTAssertEqual(adapter.ceilingBitRate, 2000)
        XCTAssertEqual(adapter.bitRate, 600)
    }

    func testALossSuggestionTakesTheRateDownAtOnceButNotUnderTheFloor() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeLossSuggestion(450, at: 101))
        XCTAssertEqual(adapter.bitRate, 450)

        XCTAssertTrue(adapter.takeLossSuggestion(40, at: 103))
        XCTAssertEqual(adapter.bitRate, 150)

        XCTAssertFalse(adapter.takeLossSuggestion(100, at: 105))
        XCTAssertEqual(adapter.bitRate, 150)
    }

    func testTheReportsJustAfterADropDoNotTakeItDownAgain() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeLossSuggestion(500, at: 101))
        XCTAssertFalse(adapter.takeLossSuggestion(400, at: 101.2))
        XCTAssertFalse(adapter.takeLossSuggestion(350, at: 102.4))
        XCTAssertEqual(adapter.bitRate, 500)

        XCTAssertTrue(adapter.takeLossSuggestion(400, at: 102.6))
        XCTAssertEqual(adapter.bitRate, 400)
    }

    func testASuggestionAboveTheRateChangesNothing() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertFalse(adapter.takeLossSuggestion(900, at: 101))
        XCTAssertEqual(adapter.bitRate, 600)
    }

    func testTheRateClimbsByATenthAfterAQuietSpellUpToTheCeiling() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertFalse(adapter.tick(at: 101))
        XCTAssertFalse(adapter.tick(at: 103.9))
        XCTAssertTrue(adapter.tick(at: 104))
        XCTAssertEqual(adapter.bitRate, 660)
        XCTAssertFalse(adapter.tick(at: 105))
        XCTAssertTrue(adapter.tick(at: 106))
        XCTAssertEqual(adapter.bitRate, 726)

        var now: TimeInterval = 106
        var climbs = 0
        while adapter.bitRate < adapter.ceilingBitRate && climbs < 100 {
            now += 2
            XCTAssertTrue(adapter.tick(at: now))
            climbs += 1
        }
        XCTAssertEqual(adapter.bitRate, 2000)
        XCTAssertFalse(adapter.tick(at: now + 10))
        XCTAssertEqual(adapter.bitRate, 2000)
    }

    func testALossReportStartsTheQuietSpellAgain() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeLossSuggestion(300, at: 101))
        XCTAssertFalse(adapter.takeLossSuggestion(250, at: 101.5))
        XCTAssertFalse(adapter.tick(at: 105))
        XCTAssertTrue(adapter.tick(at: 105.5))
        XCTAssertEqual(adapter.bitRate, 330)
    }

    func testTheSmallestClimbIs20() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)
        XCTAssertTrue(adapter.takeLossSuggestion(150, at: 101))

        XCTAssertTrue(adapter.tick(at: 105))
        XCTAssertEqual(adapter.bitRate, 170)
    }

    func testARestartGoesBackToTheStart() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)
        XCTAssertTrue(adapter.takeLossSuggestion(200, at: 101))

        adapter.restart(at: 200)
        XCTAssertEqual(adapter.bitRate, 600)
        XCTAssertTrue(adapter.takeLossSuggestion(500, at: 200.5))
        XCTAssertEqual(adapter.bitRate, 500)
    }

    /// KHANDAQ (task 55): a ceiling under the rate takes it down at once, and the rate climbs no higher.
    func testACeilingUnderTheRateTakesItDownAtOnce() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeCeiling(400, at: 101))
        XCTAssertEqual(adapter.ceilingBitRate, 400)
        XCTAssertEqual(adapter.bitRate, 400)
        XCTAssertFalse(adapter.takeCeiling(400, at: 102), "the same ceiling again changes nothing")
        XCTAssertFalse(adapter.tick(at: 120))
        XCTAssertEqual(adapter.bitRate, 400)
    }

    /// KHANDAQ (task 55): a ceiling over the rate changes nothing at once; the rate climbs to it.
    func testACeilingOverTheRateLetsItClimbThere() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertFalse(adapter.takeCeiling(4000, at: 100))
        XCTAssertEqual(adapter.ceilingBitRate, 4000)
        XCTAssertEqual(adapter.bitRate, 600)
        var now: TimeInterval = 102
        var climbs = 0
        while adapter.bitRate < adapter.ceilingBitRate && climbs < 100 {
            now += 2
            XCTAssertTrue(adapter.tick(at: now))
            climbs += 1
        }
        XCTAssertEqual(adapter.bitRate, 4000)
    }

    /// KHANDAQ (task 55): no ceiling goes under the floor.
    func testNoCeilingGoesUnderTheFloor() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeCeiling(50, at: 101))
        XCTAssertEqual(adapter.ceilingBitRate, 150)
        XCTAssertEqual(adapter.bitRate, 150)
    }

    /// KHANDAQ (task 55): the video starts at 600, or at the ceiling when it is lower (a slow mobile link's 400).
    func testARestartStartsAtTheStartOrTheCeilingWhenItIsLower() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        XCTAssertTrue(adapter.takeCeiling(400, at: 99))
        adapter.restart(at: 100)
        XCTAssertEqual(adapter.bitRate, 400)

        XCTAssertFalse(adapter.takeCeiling(1000, at: 101))
        adapter.restart(at: 102)
        XCTAssertEqual(adapter.bitRate, 600)
    }

    /// KHANDAQ (task 55): the reports just after a ceiling took the rate down describe the rate before it, as after a
    /// drop.
    func testTheReportsJustAfterACeilingDropDoNotTakeItDownAgain() {
        let adapter = OCTVideoBitRateAdapter.forCalls()
        adapter.restart(at: 100)

        XCTAssertTrue(adapter.takeCeiling(400, at: 101))
        XCTAssertFalse(adapter.takeLossSuggestion(300, at: 101.5))
        XCTAssertEqual(adapter.bitRate, 400)
        XCTAssertTrue(adapter.takeLossSuggestion(300, at: 102.6))
        XCTAssertEqual(adapter.bitRate, 300)
    }
}

/**
 KHANDAQ (calls stage, 26.11): the geometry of a video call by the rules all three clients follow
 (calls stage SPEC, R1 to R6), in exact numbers: the scale mode of a frame, the rect it takes, the
 size and the corners of your own picture, where a release snaps it and which video is the big one.
 */
class AirCallStageTests: XCTestCase {
    private let portraitFrame = CGSize(width: 720, height: 1280)
    private let landscapeFrame = CGSize(width: 1280, height: 720)

    func testAFrameFillsAStageOfItsOrientationAndFitsTheOther() {
        let phone = CGSize(width: 393, height: 852)
        let turned = CGSize(width: 852, height: 393)
        XCTAssertEqual(AirCallStage.scaleMode(frame: portraitFrame, stage: phone), .fill)
        XCTAssertEqual(AirCallStage.scaleMode(frame: landscapeFrame, stage: phone), .fit)
        XCTAssertEqual(AirCallStage.scaleMode(frame: landscapeFrame, stage: turned), .fill)
        XCTAssertEqual(AirCallStage.scaleMode(frame: portraitFrame, stage: turned), .fit)

        // A square counts as landscape, the frame and the stage alike.
        let square = CGSize(width: 640, height: 640)
        XCTAssertEqual(AirCallStage.scaleMode(frame: square, stage: phone), .fit)
        XCTAssertEqual(AirCallStage.scaleMode(frame: square, stage: turned), .fill)
        XCTAssertEqual(AirCallStage.scaleMode(frame: landscapeFrame, stage: CGSize(width: 600, height: 600)), .fill)
        XCTAssertEqual(AirCallStage.scaleMode(frame: portraitFrame, stage: CGSize(width: 600, height: 600)), .fit)
    }

    func testAFrameKeepsItsShapeWhetherItFillsOrFits() {
        let stage = CGRect(x: 0, y: 0, width: 393, height: 852)

        // Landscape on a portrait phone: the full width, black bars above and below.
        let fit = AirCallStage.contentRect(frame: landscapeFrame, in: stage, mode: .fit)
        XCTAssertEqual(fit.origin.x, 0, accuracy: 0.001)
        XCTAssertEqual(fit.origin.y, 315.46875, accuracy: 0.001)
        XCTAssertEqual(fit.width, 393, accuracy: 0.001)
        XCTAssertEqual(fit.height, 221.0625, accuracy: 0.001)

        // Portrait on a portrait phone: the full height, the sides cropped evenly.
        let fill = AirCallStage.contentRect(frame: portraitFrame, in: stage, mode: .fill)
        XCTAssertEqual(fill.origin.x, -43.125, accuracy: 0.001)
        XCTAssertEqual(fill.origin.y, 0, accuracy: 0.001)
        XCTAssertEqual(fill.width, 479.25, accuracy: 0.001)
        XCTAssertEqual(fill.height, 852, accuracy: 0.001)

        // The other person's landscape frame covering the upright box when swapped.
        let box = CGRect(x: 0, y: 0, width: 102, height: 181)
        let cover = AirCallStage.contentRect(frame: landscapeFrame, in: box, mode: .fill)
        XCTAssertEqual(cover.height, 181, accuracy: 0.001)
        XCTAssertEqual(cover.width, 321.7778, accuracy: 0.001)
        XCTAssertEqual(cover.midX, 51, accuracy: 0.001)
        XCTAssertEqual(cover.width / cover.height, 1280.0 / 720.0, accuracy: 0.0001)

        // No frame yet: the slot itself.
        XCTAssertEqual(AirCallStage.contentRect(frame: .zero, in: stage, mode: .fit), stage)
    }

    func testTheCameraFrameStandsAsItsPreviewTurnsIt() {
        XCTAssertEqual(AirCallStage.shownFrame(landscapeFrame, rotationAngle: 90), portraitFrame)
        XCTAssertEqual(AirCallStage.shownFrame(landscapeFrame, rotationAngle: 270), portraitFrame)
        XCTAssertEqual(AirCallStage.shownFrame(landscapeFrame, rotationAngle: 0), landscapeFrame)
        XCTAssertEqual(AirCallStage.shownFrame(landscapeFrame, rotationAngle: 180), landscapeFrame)
    }

    func testYourPictureTakesItsSizeFromTheStageAndItsShapeFromTheCamera() {
        // The examples of R3, a 9:16 frame on a phone held upright.
        XCTAssertEqual(AirCallStage.ownSize(frame: portraitFrame, stage: CGSize(width: 320, height: 568)), CGSize(width: 88, height: 156))
        XCTAssertEqual(AirCallStage.ownSize(frame: portraitFrame, stage: CGSize(width: 375, height: 667)), CGSize(width: 98, height: 174))
        XCTAssertEqual(AirCallStage.ownSize(frame: portraitFrame, stage: CGSize(width: 393, height: 852)), CGSize(width: 102, height: 181))
        XCTAssertEqual(AirCallStage.ownSize(frame: portraitFrame, stage: CGSize(width: 430, height: 932)), CGSize(width: 112, height: 199))
        XCTAssertEqual(AirCallStage.ownSize(frame: portraitFrame, stage: CGSize(width: 820, height: 1180)), CGSize(width: 168, height: 299))

        // A landscape frame gives a landscape picture (R11); the short side still comes from the stage.
        XCTAssertEqual(AirCallStage.ownSize(frame: landscapeFrame, stage: CGSize(width: 852, height: 393)), CGSize(width: 181, height: 102))
        XCTAssertEqual(AirCallStage.ownSize(frame: landscapeFrame, stage: CGSize(width: 1180, height: 820)), CGSize(width: 299, height: 168))

        // Before the camera says its shape: 3:4, upright.
        XCTAssertEqual(AirCallStage.ownSize(frame: nil, stage: CGSize(width: 393, height: 852)), CGSize(width: 102, height: 136))
        XCTAssertEqual(AirCallStage.ownSize(frame: .zero, stage: CGSize(width: 320, height: 568)), CGSize(width: 88, height: 117))
    }

    func testYourPictureStandsInACornerClearOfTheHeadAndTheRow() {
        let stage = CGRect(x: 0, y: 0, width: 393, height: 852)
        let area = AirCallStage.ownArea(stage: stage, safeInsets: UIEdgeInsets(top: 59, left: 0, bottom: 34, right: 0))
        XCTAssertEqual(area, CGRect(x: 16, y: 75, width: 361, height: 727))

        let size = CGSize(width: 102, height: 181)
        // Nothing in the way: 16 in from the safe edges.
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .bottomRight, area: area, obstacles: []),
                       CGRect(x: 275, y: 621, width: 102, height: 181))
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .topLeft, area: area, obstacles: []),
                       CGRect(x: 16, y: 75, width: 102, height: 181))

        let row = CGRect(x: 16, y: 700, width: 361, height: 86)
        let head = CGRect(x: 100, y: 99, width: 193, height: 110)
        let obstacles = [row, head]
        // 16 above the row, 16 below the head.
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .bottomRight, area: area, obstacles: obstacles),
                       CGRect(x: 275, y: 503, width: 102, height: 181))
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .bottomLeft, area: area, obstacles: obstacles),
                       CGRect(x: 16, y: 503, width: 102, height: 181))
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .topRight, area: area, obstacles: obstacles),
                       CGRect(x: 275, y: 225, width: 102, height: 181))
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .topLeft, area: area, obstacles: obstacles),
                       CGRect(x: 16, y: 225, width: 102, height: 181))

        // A short name leaves the top corner free beside it.
        let shortHead = CGRect(x: 160, y: 99, width: 73, height: 110)
        XCTAssertEqual(AirCallStage.ownRect(size: size, corner: .topRight, area: area, obstacles: [row, shortHead]),
                       CGRect(x: 275, y: 75, width: 102, height: 181))

        // Bottom trailing by default: bottom right, bottom left in a right-to-left language.
        XCTAssertEqual(AirCallStage.Corner.bottomTrailing(rightToLeft: false), .bottomRight)
        XCTAssertEqual(AirCallStage.Corner.bottomTrailing(rightToLeft: true), .bottomLeft)
    }

    func testYourPictureStaysOnTheStageWhereThereIsNoRoomToClearEverything() {
        // A phone on its side with a wide head: above the row the picture would cross the head, above
        // the head it would leave the stage, so it stops at the top of the area.
        let area = CGRect(x: 16, y: 16, width: 536, height: 288)
        let size = CGSize(width: 156, height: 88)
        let row = CGRect(x: 92, y: 202, width: 384, height: 86)
        let head = CGRect(x: 16, y: 40, width: 536, height: 130)
        let rect = AirCallStage.ownRect(size: size, corner: .bottomRight, area: area, obstacles: [row, head])
        XCTAssertEqual(rect, CGRect(x: 396, y: 16, width: 156, height: 88))
        XCTAssertTrue(area.contains(rect))
    }

    func testAReleaseSnapsToTheCornerItsSpeedCarriesTheBoxTo() {
        XCTAssertEqual(AirCallStage.projected(CGPoint(x: 10, y: 20), velocity: CGPoint(x: 100, y: -200)), CGPoint(x: 25, y: -10))

        let area = CGRect(x: 16, y: 75, width: 361, height: 727)
        let size = CGSize(width: 102, height: 181)
        // Let go still: the nearest corner.
        XCTAssertEqual(AirCallStage.snapCorner(center: CGPoint(x: 200, y: 300), velocity: .zero, size: size, area: area, obstacles: []),
                       .topRight)
        XCTAssertEqual(AirCallStage.snapCorner(center: CGPoint(x: 180, y: 600), velocity: .zero, size: size, area: area, obstacles: []),
                       .bottomLeft)
        // Flicked down and to the left: 0.15 s of the speed carries it to (-100, 750).
        XCTAssertEqual(AirCallStage.snapCorner(center: CGPoint(x: 200, y: 300), velocity: CGPoint(x: -2000, y: 3000), size: size,
                                               area: area, obstacles: []),
                       .bottomLeft)
        // Flicked up from the bottom right corner.
        XCTAssertEqual(AirCallStage.snapCorner(center: CGPoint(x: 326, y: 711.5), velocity: CGPoint(x: 0, y: -4000), size: size,
                                               area: area, obstacles: []),
                       .topRight)
    }

    func testATapSwapsTheBigAndTheSmallVideoOnlyWhenThereAreTwo() {
        let normal = AirCallStage.placement(remote: true, own: true, swapped: false)
        XCTAssertEqual(normal.stage, .remote)
        XCTAssertEqual(normal.box, .own)

        let swapped = AirCallStage.placement(remote: true, own: true, swapped: true)
        XCTAssertEqual(swapped.stage, .own)
        XCTAssertEqual(swapped.box, .remote)

        let remoteOnly = AirCallStage.placement(remote: true, own: false, swapped: true)
        XCTAssertEqual(remoteOnly.stage, .remote)
        XCTAssertNil(remoteOnly.box)

        // Your camera before the other person's video: in the box, over the dark ground.
        let ownOnly = AirCallStage.placement(remote: false, own: true, swapped: false)
        XCTAssertNil(ownOnly.stage)
        XCTAssertEqual(ownOnly.box, .own)

        let none = AirCallStage.placement(remote: false, own: false, swapped: false)
        XCTAssertNil(none.stage)
        XCTAssertNil(none.box)
    }

    func testTheFeedOfTheOtherPersonTakesTheShapeOfItsFrames() {
        // objcTox's view of the remote video, fed as toxav feeds it.
        let feed: OCTVideoView = OCTVideoView()
        XCTAssertEqual(feed.intrinsicContentSize.width, UIViewNoIntrinsicMetric)

        let slot = AirCallVideoSlot(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        slot.show(feed)
        slot.layoutIfNeeded()
        // No frame yet: the whole stage, black.
        XCTAssertEqual(feed.frame, slot.bounds)

        feed.enqueue(makePixelBuffer(width: 1280, height: 720))
        XCTAssertEqual(feed.intrinsicContentSize, landscapeFrame)
        slot.layoutIfNeeded()
        XCTAssertEqual(slot.scaleMode, .fit)
        XCTAssertEqual(feed.frame.origin.y, 315.46875, accuracy: 0.001)
        XCTAssertEqual(feed.frame.width, 393, accuracy: 0.001)
        XCTAssertEqual(feed.frame.height, 221.0625, accuracy: 0.001)

        // The other person turns their phone upright.
        feed.enqueue(makePixelBuffer(width: 720, height: 1280))
        XCTAssertEqual(feed.intrinsicContentSize, portraitFrame)
        slot.layoutIfNeeded()
        XCTAssertEqual(slot.scaleMode, .fill)
        XCTAssertEqual(feed.frame.origin.x, -43.125, accuracy: 0.001)
        XCTAssertEqual(feed.frame.height, 852, accuracy: 0.001)

        // In the box it always covers.
        slot.isBox = true
        slot.frame = CGRect(x: 0, y: 0, width: 181, height: 102)
        slot.layoutIfNeeded()
        XCTAssertEqual(slot.scaleMode, .fill)
        XCTAssertEqual(feed.frame.width, 181, accuracy: 0.001)
        XCTAssertEqual(feed.frame.height, 321.7778, accuracy: 0.001)
        // C07: the call-self corners on call-tile.
        XCTAssertEqual(slot.layer.cornerRadius, KQRadius.callSelf)
        XCTAssertEqual(slot.backgroundColor, KQColor.callTile)
        XCTAssertEqual(slot.layer.borderWidth, KQStroke.hairline)
    }

    /// C07: the video card is the room between the top bar and the row, 10 in from the sides; none with the person
    /// in the middle or without room. The stage as the card has the call-tile corners on call-tile, the whole screen
    /// none on black.
    func testTheVideoCardTakesTheRoomBetweenTheTopBarAndTheRow() {
        XCTAssertEqual(AirCallStage.videoCard(personInMiddle: false, zoneLeft: 0, zoneTop: 113, zoneRight: 393, zoneBottom: 680,
                                              inset: AirCallStage.cardInset),
                       CGRect(x: 10, y: 113, width: 373, height: 567))
        XCTAssertEqual(AirCallStage.videoCard(personInMiddle: false, zoneLeft: 59, zoneTop: 54, zoneRight: 793, zoneBottom: 234,
                                              inset: AirCallStage.cardInset),
                       CGRect(x: 69, y: 54, width: 714, height: 180))
        XCTAssertNil(AirCallStage.videoCard(personInMiddle: true, zoneLeft: 0, zoneTop: 113, zoneRight: 393, zoneBottom: 680, inset: 10))
        // The row above the bar, or a zone narrower than the insets: no room, never a rect turned the right way.
        XCTAssertNil(AirCallStage.videoCard(personInMiddle: false, zoneLeft: 0, zoneTop: 113, zoneRight: 393, zoneBottom: 100, inset: 10))
        XCTAssertNil(AirCallStage.videoCard(personInMiddle: false, zoneLeft: 0, zoneTop: 113, zoneRight: 20, zoneBottom: 680, inset: 10))

        // Your picture scaled down with its shape until it fits a small card, never up.
        XCTAssertEqual(AirCallStage.fitInside(CGSize(width: 97, height: 172), room: CGSize(width: 341, height: 148)),
                       CGSize(width: 83, height: 148))
        XCTAssertEqual(AirCallStage.fitInside(CGSize(width: 97, height: 172), room: CGSize(width: 341, height: 535)),
                       CGSize(width: 97, height: 172))
        XCTAssertEqual(AirCallStage.fitInside(CGSize(width: 97, height: 172), room: .zero), CGSize(width: 97, height: 172))

        let stage = AirCallVideoSlot()
        XCTAssertEqual(stage.layer.cornerRadius, 0)
        XCTAssertEqual(stage.backgroundColor, KQColor.fixedBlack)
        stage.isCard = true
        XCTAssertEqual(stage.layer.cornerRadius, KQRadius.callTile)
        XCTAssertEqual(stage.backgroundColor, KQColor.callTile)
        XCTAssertEqual(stage.layer.borderWidth, 0)
        stage.isCard = false
        XCTAssertEqual(stage.layer.cornerRadius, 0)
        XCTAssertEqual(stage.backgroundColor, KQColor.fixedBlack)

        // The gradient under the head: call-ground at 92 %, 81 % and gone, with the card's top corners.
        let ground = AirCallHeadGround()
        XCTAssertEqual(AirCallHeadGround.alphas, [0.92, 0.81, 0])
        XCTAssertEqual((ground.layer as? CAGradientLayer)?.colors?.count, 3)
        XCTAssertEqual(ground.layer.cornerRadius, KQRadius.callTile)
        XCTAssertEqual(ground.layer.maskedCorners, [.layerMinXMinYCorner, .layerMaxXMinYCorner])
        XCTAssertFalse(ground.isUserInteractionEnabled)
    }

    /// R9, C07: the person's tile takes min(48 % of the stage's width, 190), with large text min(36 %, 138), as on
    /// Android (AirCallStage.avatarDp); its corners 28 % of its side, its letters 36 %.
    func testThePersonsTileTakesItsShareOfTheWidth() {
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 320, largeText: false), 154)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 375, largeText: false), 180)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 393, largeText: false), 189)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 396, largeText: false), 190)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 1180, largeText: false), 190)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 320, largeText: true), 115)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 390, largeText: true), 138)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 0, largeText: false), 0)

        let tile = AirTileView(side: 190, initialsFont: KQFont.font(.display), cornerRadius: KQRadius.sheet)
        tile.configure(style: .person(initials: "AK", tone: 0), photo: nil)
        tile.frame = CGRect(x: 0, y: 0, width: 190, height: 190)
        tile.layoutIfNeeded()
        // Without shares the radius it was made with.
        XCTAssertEqual(tile.currentCornerRadius, KQRadius.sheet)
        tile.sideShares = (corner: AirCallStage.avatarCornerShare, initials: AirCallStage.avatarInitialsShare)
        tile.layoutIfNeeded()
        XCTAssertEqual(tile.currentCornerRadius, 53.2, accuracy: 0.001)
        let letters = tile.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertEqual(letters?.font.pointSize, 68)
        // Short of room the tile gives way, and its corners and letters with it.
        tile.frame = CGRect(x: 0, y: 0, width: 100, height: 100)
        tile.layoutIfNeeded()
        XCTAssertEqual(tile.currentCornerRadius, 28, accuracy: 0.001)
        XCTAssertEqual(letters?.font.pointSize, 36)
    }

    func testTheCameraOfACallIsCrossedOutWhileOff() {
        let camera = CallButton(theme: nil, type: .video, buttonSize: .small)
        let off = png(camera.image(for: .normal))
        let on = png(camera.image(for: .selected))
        XCTAssertNotNil(off)
        XCTAssertNotNil(on)
        XCTAssertNotEqual(off, on)
        XCTAssertEqual(camera.image(for: .normal)?.size, camera.image(for: .selected)?.size)
        // Pressed or disabled, a switch that is on keeps the glyph of on.
        XCTAssertEqual(png(camera.image(for: [.selected, .highlighted])), on)
        XCTAssertEqual(png(camera.image(for: [.selected, .disabled])), on)
        let mute = CallButton(theme: nil, type: .mute, buttonSize: .small)
        XCTAssertEqual(png(mute.image(for: [.selected, .highlighted])), png(mute.image(for: .selected)))
    }

    /// C07: the controls carry the kit's line glyphs at 24 pt, as on Android; a switch shows the glyph of its state.
    func testTheControlsOfACallCarryTheKitsGlyphs() {
        let glyphs: [(CallButton.ButtonType, String, String?)] = [
            (.decline, "phone-off", nil),
            (.answerAudio, "phone", nil),
            (.answerVideo, "video", nil),
            (.mute, "mic", "mic-off"),
            (.speaker, "volume-2", nil),
            (.video, "video-off", "video"),
        ]
        for (type, normal, selected) in glyphs {
            let button = CallButton(theme: nil, type: type, buttonSize: .small)
            XCTAssertEqual(button.image(for: .normal)?.size, CGSize(width: CallButton.glyphSide, height: CallButton.glyphSide), normal)
            XCTAssertEqual(button.image(for: .normal)?.renderingMode, .alwaysTemplate, normal)
            XCTAssertEqual(png(button.image(for: .normal)), png(CallButton.glyph(normal)), normal)
            if let selected = selected {
                XCTAssertEqual(png(button.image(for: .selected)), png(CallButton.glyph(selected)), selected)
            }
        }
        XCTAssertEqual(CallButton.glyphSide, 24)
    }

    /// C07: the person's tile and the waiting detail take the kit's tokens (.km-portrait, .km-audio p), at the sizes
    /// they had.
    func testTheCallPortraitAndTheWaitingDetailTakeTheKitsTokens() {
        XCTAssertEqual(AirCallStage.avatarWidthShare, KQRatio.callPortrait)
        XCTAssertEqual(AirCallStage.avatarMax, KQSize.callPortrait)
        XCTAssertEqual(AirCallStage.avatarCornerShare, KQRatio.callPortraitCorner)
        XCTAssertEqual(AirCallWaitingController.detailWidth, KQSize.callDetail)
        XCTAssertEqual(KQRatio.callPortrait, 0.48)
        XCTAssertEqual(KQSize.callPortrait, 190)
        XCTAssertEqual(KQRatio.callPortraitCorner, 0.28)
        XCTAssertEqual(KQSize.callDetail, 310)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 393, largeText: false), 189)
        XCTAssertEqual(AirCallStage.avatarSide(stageWidth: 430, largeText: false), 190)
    }

    /// C07 (the kit's large text, as on Android): two to a line once the widest words, at 80 %, outgrow a column of
    /// the one line; never while the call rings, never without words or room.
    func testTheControlsStandTwoToALineOnlyWhenTheirWordsOutgrowTheirColumns() {
        let share = AirCallControl.captionMinShare
        XCTAssertEqual(share, 0.8)
        XCTAssertFalse(AirCallStage.controlsInTwoRows(ringing: false, widestWords: 72, minShare: share, columnRoom: 72))
        XCTAssertFalse(AirCallStage.controlsInTwoRows(ringing: false, widestWords: 90, minShare: share, columnRoom: 72))
        XCTAssertTrue(AirCallStage.controlsInTwoRows(ringing: false, widestWords: 91, minShare: share, columnRoom: 72))
        XCTAssertFalse(AirCallStage.controlsInTwoRows(ringing: true, widestWords: 200, minShare: share, columnRoom: 72))
        XCTAssertFalse(AirCallStage.controlsInTwoRows(ringing: false, widestWords: 0, minShare: share, columnRoom: 72))
        XCTAssertFalse(AirCallStage.controlsInTwoRows(ringing: false, widestWords: 200, minShare: share, columnRoom: 0))

        // A control beside its words: the circle at the tap size, round; back under its words, as it was.
        let control = AirCallControl(button: CallButton(theme: nil, type: .mute, buttonSize: .small), title: "Microphone")
        control.wordsBeside = true
        control.frame = CGRect(x: 0, y: 0, width: 180, height: 60)
        control.layoutIfNeeded()
        XCTAssertEqual(control.button.frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(control.button.frame.minX, 0)
        XCTAssertEqual(control.button.layer.cornerRadius, KQSize.targetIos / 2)
        XCTAssertGreaterThan(control.wordsWidth, 0)

        // Beside a narrow room the words shrink until their longest word fits, never to less than half their size,
        // and the width that decides the lines stays the one at their own size.
        let natural = control.wordsWidth
        let caption = control.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertNotNil(caption)
        let naturalSize = caption?.font.pointSize ?? 0
        control.frame = CGRect(x: 0, y: 0, width: KQSize.targetIos + KQSpace.x6 + ceil(natural * 0.7), height: 60)
        control.setNeedsLayout()
        control.layoutIfNeeded()
        let shrunk = caption?.font.pointSize ?? 0
        XCTAssertLessThan(shrunk, naturalSize)
        XCTAssertGreaterThanOrEqual(shrunk, floor(naturalSize * AirCallControl.besideMinShare))
        let fitted = ceil(("Microphone" as NSString).size(withAttributes: [.font: caption?.font as Any]).width)
        XCTAssertLessThanOrEqual(fitted, control.bounds.width - KQSize.targetIos - KQSpace.x6)
        XCTAssertEqual(control.wordsWidth, natural)

        control.wordsBeside = false
        control.frame = CGRect(x: 0, y: 0, width: 84, height: 100)
        control.layoutIfNeeded()
        XCTAssertEqual(control.button.frame.size, CGSize(width: KQSize.callButton, height: KQSize.callButton))
        XCTAssertEqual(control.button.frame.midX, 42, accuracy: 0.5)
        XCTAssertEqual(control.button.layer.cornerRadius, KQSize.callButton / 2)
        // Under the circle again the words are as those of a control that never stood beside, on one line that
        // shrinks (R7).
        let fresh = AirCallControl(button: CallButton(theme: nil, type: .mute, buttonSize: .small), title: "Microphone")
        let freshSize = fresh.subviews.compactMap { $0 as? UILabel }.first?.font.pointSize ?? -1
        XCTAssertEqual(caption?.font.pointSize ?? 0, freshSize, accuracy: 0.01)
        XCTAssertEqual(caption?.numberOfLines, 1)
        XCTAssertEqual(caption?.adjustsFontSizeToFitWidth, true)
    }

    private func png(_ image: UIImage?) -> Data? {
        return image.flatMap { UIImagePNGRepresentation($0) }
    }

    private func makePixelBuffer(width: Int, height: Int) -> CVPixelBuffer {
        var buffer: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()] as CFDictionary
        let status = CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA, attributes, &buffer)
        XCTAssertEqual(status, kCVReturnSuccess)
        return buffer!
    }
}

/**
 KHANDAQ (task 23, 06.12.2026): your own picture on a call, as values. The owner's iPhone, upright, showed it in a box
 on its side, and after the app came back from the background the picture on its side in an upright box. The call
 screen turns the preview by how the screen stands and reads the box's shape from that same turn; the frames we send
 turn by how the phone is held, and a buffer the connection left at the sensor's landscape is turned the way its
 camera needs. No camera: made-up previews and made-up buffers.
 */
class AirCallSelfViewTests: XCTestCase {
    private let sensor = CGSize(width: 640, height: 480)

    func testThePreviewTurnsWithTheScreenAndNeverWithThePhone() {
        XCTAssertEqual(AirCallCamera.previewRotationAngle(for: .portrait), 90)
        XCTAssertEqual(AirCallCamera.previewRotationAngle(for: .landscapeRight), 0)
        XCTAssertEqual(AirCallCamera.previewRotationAngle(for: .landscapeLeft), 180)
        XCTAssertEqual(AirCallCamera.previewRotationAngle(for: .portraitUpsideDown), 270)
        // A screen that has not said how it stands is taken as upright.
        XCTAssertEqual(AirCallCamera.previewRotationAngle(for: .unknown), 90)
    }

    func testTheScreenStandsAsItsSceneSaysElseByItsShape() {
        let upright = CGSize(width: 393, height: 852)
        let turned = CGSize(width: 852, height: 393)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: .landscapeLeft, stage: upright), .landscapeLeft)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: .portrait, stage: turned), .portrait)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: .unknown, stage: turned), .landscapeRight)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: nil, stage: upright), .portrait)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: nil, stage: .zero), .portrait)
        XCTAssertEqual(AirCallCamera.interfaceOrientation(scene: nil, stage: CGSize(width: 600, height: 600)), .portrait)
    }

    func testTheBoxTakesTheShapeOfTheTurnThePreviewHas() {
        // Turned upright: the 4:3 sensor stands 3:4.
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 90)
        XCTAssertEqual(AirCallCamera.shownFrame(of: preview, angle: 90), CGSize(width: 480, height: 640))
        // Still at the turn something else gave it, the shape it shows, not the one the screen is about to give.
        preview.turnedElsewhere(to: 0)
        XCTAssertEqual(AirCallCamera.shownFrame(of: preview, angle: 90), sensor)
        preview.turnedElsewhere(to: 270)
        XCTAssertEqual(AirCallCamera.shownFrame(of: preview, angle: 0), CGSize(width: 480, height: 640))
        // No connection yet: the turn the screen will give it.
        let unconnected = MadeUpCameraPreview(sensor: sensor, angle: nil)
        XCTAssertEqual(AirCallCamera.shownFrame(of: unconnected, angle: 90), CGSize(width: 480, height: 640))
        XCTAssertEqual(AirCallCamera.shownFrame(of: unconnected, angle: 180), sensor)
        // No camera yet: Standard's 4:3, turned.
        let noCamera = MadeUpCameraPreview(sensor: nil, angle: 90)
        XCTAssertEqual(AirCallCamera.shownFrame(of: noCamera, angle: 90), CGSize(width: 3, height: 4))
        // A layer that only holds an image is the image's shape.
        let still = CALayer()
        XCTAssertNil(AirCallCamera.shownFrame(of: still, angle: 90))
    }

    func testTheOrientationsOfTheOldConnectionTurnAsTheAngles() {
        for angle: CGFloat in [0, 90, 180, 270] {
            XCTAssertEqual(AirCallCamera.rotationAngle(of: AirCallCamera.videoOrientation(forRotationAngle: angle)), angle)
        }
        XCTAssertEqual(AirCallCamera.videoOrientation(forRotationAngle: -90), .portraitUpsideDown)
        XCTAssertEqual(AirCallCamera.videoOrientation(forRotationAngle: 450), .portrait)
    }

    func testTheFramesWeSendTurnAsThePhoneIsHeld() {
        func angle(_ device: UIDeviceOrientation, _ lastHeld: UIDeviceOrientation = .unknown,
                   _ screen: UIInterfaceOrientation = .portrait) -> CGFloat {
            return OCTVideoEngine.captureRotationAngle(device: device, lastHeld: lastHeld, interface: screen)
        }
        // Held: upright, upside down, on its left side (the home button on the right), on its right side.
        XCTAssertEqual(angle(.portrait), 90)
        XCTAssertEqual(angle(.portraitUpsideDown), 270)
        XCTAssertEqual(angle(.landscapeLeft), 0)
        XCTAssertEqual(angle(.landscapeRight), 180)
        // An upright call screen does not turn a phone held on its side: the other person sees us upright.
        XCTAssertEqual(angle(.landscapeLeft, .portrait, .portrait), 0)
        // Lying flat or not known: as it was last held.
        XCTAssertEqual(angle(.faceUp, .landscapeRight), 180)
        XCTAssertEqual(angle(.faceDown, .landscapeLeft), 0)
        XCTAssertEqual(angle(.unknown, .portrait, .landscapeRight), 90)
        // Never held yet: as the screen stands.
        XCTAssertEqual(angle(.faceUp, .faceUp, .landscapeRight), 0)
        XCTAssertEqual(angle(.unknown, .unknown, .landscapeLeft), 180)
        XCTAssertEqual(angle(.unknown, .unknown, .portraitUpsideDown), 270)
        XCTAssertEqual(angle(.unknown, .unknown, .unknown), 90)
    }

    /// Task 55: the turn of the frames we send is the camera's level where the system gives one: the Center Stage
    /// front camera of the iPhone 17 line stands level at 0 on an upright phone, a quarter less than any camera before.
    func testTheFramesWeSendTakeTheLevelOfTheCameraWhereTheSystemGivesOne() {
        func angle(_ level: CGFloat?, _ device: UIDeviceOrientation, _ lastHeld: UIDeviceOrientation = .unknown,
                   _ screen: UIInterfaceOrientation = .portrait) -> CGFloat {
            return OCTVideoEngine.captureRotationAngle(level: level.map { NSNumber(value: Double($0)) }, device: device,
                                                       lastHeld: lastHeld, interface: screen)
        }
        // Upright, and on its side with the home button on the right, where the mapping of the phone says 90 and 0.
        XCTAssertEqual(angle(0, .portrait), 0)
        XCTAssertEqual(angle(270, .landscapeLeft), 270)
        // Whatever the phone and the screen report: the level knows how the camera is mounted.
        XCTAssertEqual(angle(0, .faceUp, .landscapeRight, .landscapeLeft), 0)
        // A camera mounted as before: the level and the mapping agree.
        XCTAssertEqual(angle(90, .portrait), 90)
        // No level (before iOS 17, or no camera yet): as the phone is held, task 23.
        XCTAssertEqual(angle(nil, .portrait), 90)
        XCTAssertEqual(angle(nil, .landscapeRight), 180)
        XCTAssertEqual(angle(nil, .faceUp, .landscapeLeft), 0)
        XCTAssertEqual(angle(nil, .unknown, .unknown, .landscapeLeft), 180)
    }

    /// Task 55: a buffer is turned by what its connection did not turn, the turn asked less the connection's, whatever
    /// its shape; task 23 turned only a landscape buffer, by the turn asked.
    func testWhatTheConnectionDidNotTurnIsTurnedByTheCamera() {
        func turn(_ angle: CGFloat, _ connection: CGFloat, front: Bool) -> CGImagePropertyOrientation {
            return OCTVideoEngine.softwareTurn(rotationAngle: angle, connectionAngle: connection, frontCamera: front)
        }
        // The connection took the turn: sent as it is, upright or on its side.
        XCTAssertEqual(turn(90, 90, front: true), .up)
        XCTAssertEqual(turn(270, 270, front: false), .up)
        XCTAssertEqual(turn(0, 0, front: true), .up)
        XCTAssertEqual(turn(180, 180, front: false), .up)
        XCTAssertEqual(turn(90, 450, front: true), .up)
        // The connection took none: a quarter, the front camera's way verified on a call, the back camera's the other.
        XCTAssertEqual(turn(90, 0, front: true), .left)
        XCTAssertEqual(turn(90, 0, front: false), .right)
        XCTAssertEqual(turn(270, 0, front: true), .right)
        XCTAssertEqual(turn(270, 0, front: false), .left)
        XCTAssertEqual(turn(-90, 0, front: true), .right)
        XCTAssertEqual(turn(450, 0, front: false), .right)
        // A half turn is the same for both cameras; task 23 sent it as it was.
        XCTAssertEqual(turn(180, 0, front: true), .down)
        XCTAssertEqual(turn(0, 180, front: false), .down)
        // The Center Stage front camera: level at 0 while its connection keeps a turn of its own, a quarter back.
        XCTAssertEqual(turn(0, 90, front: true), .right)
        XCTAssertEqual(turn(0, 90, front: false), .left)
        XCTAssertEqual(turn(0, 270, front: true), .left)
    }

    /// Task 55: a buffer of the drawn camera of a walk comes with no connection, already as a connection turns it: it
    /// has the turn asked, and nothing is left to turn.
    func testABufferWithoutAConnectionHasTheTurnAsked() {
        for asked: CGFloat in [0, 90, 180, 270] {
            let given = OCTVideoEngine.rotationAngle(of: nil, asked: asked)
            XCTAssertEqual(given, asked)
            let remaining = OCTVideoEngine.softwareTurn(rotationAngle: asked, connectionAngle: given, frontCamera: true)
            XCTAssertEqual(remaining, .up)
        }
    }

    func testATurnedBufferHasItsSidesSwappedAndItsCornerWhereTheTurnTakesIt() {
        // A made-up NV12 frame of 64x48, its top left 16x12 bright.
        let source = makeMarkedBuffer(width: 64, height: 48)
        let cases: [(CGImagePropertyOrientation, CGSize, Corner)] = [
            (.right, CGSize(width: 48, height: 64), .topRight),
            (.left, CGSize(width: 48, height: 64), .bottomLeft),
            (.down, CGSize(width: 64, height: 48), .bottomRight),
        ]
        for (orientation, size, corner) in cases {
            guard let turned = OCTVideoEngine.copyPixelBuffer(source, turnedBy: orientation) else {
                XCTFail("no buffer turned \(orientation.rawValue)")
                continue
            }
            XCTAssertEqual(CGSize(width: CVPixelBufferGetWidth(turned), height: CVPixelBufferGetHeight(turned)), size,
                           "turned \(orientation.rawValue)")
            XCTAssertEqual(brightestCorner(of: turned), corner, "turned \(orientation.rawValue)")
        }
    }

    // MARK: - Buffers

    private enum Corner {
        case topLeft
        case topRight
        case bottomLeft
        case bottomRight
    }

    private func makeMarkedBuffer(width: Int, height: Int) -> CVPixelBuffer {
        var buffer: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()] as CFDictionary
        XCTAssertEqual(CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                                           attributes, &buffer), kCVReturnSuccess)
        let made = buffer!
        CVPixelBufferLockBaseAddress(made, [])
        let luma = CVPixelBufferGetBaseAddressOfPlane(made, 0)!.assumingMemoryBound(to: UInt8.self)
        let lumaRow = CVPixelBufferGetBytesPerRowOfPlane(made, 0)
        for y in 0..<height {
            for x in 0..<width {
                luma[y * lumaRow + x] = (x < width / 4 && y < height / 4) ? 235 : 16
            }
        }
        let chroma = CVPixelBufferGetBaseAddressOfPlane(made, 1)!.assumingMemoryBound(to: UInt8.self)
        let chromaRow = CVPixelBufferGetBytesPerRowOfPlane(made, 1)
        for y in 0..<(height / 2) {
            for x in 0..<width {
                chroma[y * chromaRow + x] = 128
            }
        }
        CVPixelBufferUnlockBaseAddress(made, [])
        return made
    }

    /// The corner whose eighth of the luma is the brightest.
    private func brightestCorner(of buffer: CVPixelBuffer) -> Corner? {
        CVPixelBufferLockBaseAddress(buffer, .readOnly)
        defer {
            CVPixelBufferUnlockBaseAddress(buffer, .readOnly)
        }
        guard let base = CVPixelBufferGetBaseAddressOfPlane(buffer, 0) else {
            return nil
        }
        let luma = base.assumingMemoryBound(to: UInt8.self)
        let row = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let width = CVPixelBufferGetWidthOfPlane(buffer, 0)
        let height = CVPixelBufferGetHeightOfPlane(buffer, 0)
        let side = max(1, min(width, height) / 8)
        func mean(_ left: Bool, _ top: Bool) -> Int {
            let x0 = left ? 0 : width - side
            let y0 = top ? 0 : height - side
            var sum = 0
            for y in y0..<(y0 + side) {
                for x in x0..<(x0 + side) {
                    sum += Int(luma[y * row + x])
                }
            }
            return sum / (side * side)
        }
        let means: [(Corner, Int)] = [(.topLeft, mean(true, true)), (.topRight, mean(false, true)),
                                      (.bottomLeft, mean(true, false)), (.bottomRight, mean(false, false))]
        let best = means.max { $0.1 < $1.1 }!
        // Bright in one corner only.
        return means.filter { $0.1 > 128 }.count == 1 ? best.0 : nil
    }
}

/// KHANDAQ (task 23): a made-up camera preview for the call screen. It shows a made-up picture of a person the way
/// AVFoundation shows a camera: the sensor's frame turned clockwise by the turn its connection has, so the person stands
/// upright only when that turn matches how the phone is held (`heldAngle`, 90 for upright). No camera is opened.
final class MadeUpCameraPreview: CALayer, AirCallCameraPreview {
    var sensorFrame: CGSize?
    /// How the made-up phone is held, as the turn that would show the person upright.
    var heldAngle: CGFloat = 90
    /// Every turn the call screen asked for.
    private(set) var turnsAsked: [CGFloat] = []
    private var angle: CGFloat?
    /// Task 55: the turn of the level the system gives the made-up camera (MadeUpPreviewLevel); nil for none, as before
    /// iOS 17.
    var levelAngle: CGFloat?
    /// Task 55: the made-up camera, by its unique ID.
    var cameraID: String? = "made-up camera"
    /// Task 55: how many levels were made, and the last one while something holds it.
    private(set) var levelsMade = 0
    private(set) weak var lastLevel: MadeUpPreviewLevel?

    init(sensor: CGSize?, angle: CGFloat?) {
        self.sensorFrame = sensor
        self.angle = angle
        super.init()
        redraw()
    }

    override init(layer: Any) {
        let other = layer as? MadeUpCameraPreview
        sensorFrame = other?.sensorFrame
        angle = other?.angle
        heldAngle = other?.heldAngle ?? 90
        levelAngle = other?.levelAngle
        cameraID = other?.cameraID
        super.init(layer: layer)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var shownRotationAngle: CGFloat? {
        return angle
    }

    func turnPreview(to angle: CGFloat) {
        turnsAsked.append(angle)
        guard self.angle != nil else {
            return
        }
        self.angle = angle
        redraw()
    }

    /// Something other than the call screen turns the preview: objcTox turned it by the phone before task 23.
    func turnedElsewhere(to angle: CGFloat) {
        self.angle = angle
        redraw()
    }

    func makeLevel(changed: @escaping () -> Void) -> AirCallPreviewLevel? {
        guard let angle = levelAngle else {
            return nil
        }
        let level = MadeUpPreviewLevel(angle: angle, changed: changed)
        levelsMade += 1
        lastLevel = level
        return level
    }

    /// The picture as the turn shows it: the person, upright when the turn matches how the phone is held. Yellow over
    /// the head, blue under the shoulders, so a test can read which way is up.
    private func redraw() {
        let sensor = sensorFrame ?? CGSize(width: 640, height: 480)
        let turn = angle ?? heldAngle
        let shown = AirCallStage.shownFrame(sensor, rotationAngle: turn)
        // What the camera looks at: the person, in the shape the sensor has as the phone is held.
        let upright = AirCallStage.shownFrame(sensor, rotationAngle: heldAngle)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        let image = UIGraphicsImageRenderer(size: shown, format: format).image { context in
            let cg = context.cgContext
            cg.translateBy(x: shown.width / 2, y: shown.height / 2)
            cg.rotate(by: (turn - heldAngle) * .pi / 180)
            cg.translateBy(x: -upright.width / 2, y: -upright.height / 2)
            MadeUpCameraPreview.drawPerson(in: CGRect(origin: .zero, size: upright), context: cg)
        }
        contents = image.cgImage
    }

    static func drawPerson(in rect: CGRect, context cg: CGContext) {
        UIColor(red: 0.62, green: 0.33, blue: 0.12, alpha: 1).setFill()
        cg.fill(rect)
        UIColor.yellow.setFill()
        cg.fill(CGRect(x: rect.minX, y: rect.minY, width: rect.width, height: rect.height * 0.15))
        UIColor.blue.setFill()
        cg.fill(CGRect(x: rect.minX, y: rect.maxY - rect.height * 0.15, width: rect.width, height: rect.height * 0.15))
        UIColor.white.setFill()
        let head = rect.width * 0.4
        cg.fillEllipse(in: CGRect(x: rect.midX - head / 2, y: rect.minY + rect.height * 0.22, width: head, height: head * 1.2))
        cg.fill(CGRect(x: rect.midX - rect.width * 0.3, y: rect.minY + rect.height * 0.6, width: rect.width * 0.6,
                       height: rect.height * 0.25))
        let words = "UP" as NSString
        words.draw(at: CGPoint(x: rect.minX + rect.width * 0.08, y: rect.minY + rect.height * 0.02), withAttributes: [
            NSAttributedStringKey.font: UIFont.boldSystemFont(ofSize: rect.height * 0.09),
            NSAttributedStringKey.foregroundColor: UIColor.black,
        ])
    }
}

/// KHANDAQ (task 55): a made-up level of a camera's preview (AirCallPreviewLevel): its turn, changed as a test says
/// and told as AVCaptureDevice.RotationCoordinator tells it.
final class MadeUpPreviewLevel: AirCallPreviewLevel {
    private(set) var previewAngle: CGFloat
    private let changed: () -> Void

    init(angle: CGFloat, changed: @escaping () -> Void) {
        previewAngle = angle
        self.changed = changed
    }

    /// The screen turned: the level has a new turn and tells it.
    func turn(to angle: CGFloat) {
        previewAngle = angle
        changed()
    }
}

/**
 KHANDAQ (APP-13 i6, docs/SPOKEN.md section 5; Android's AirCallStageController.describeTile and swap): the two
 pictures of a video call to VoiceOver. The small one is an element with its name, "Your camera" or "Their video", a
 button that says it swaps the pictures while there is another one; the big one is none. VoiceOver's double tap on it
 swaps them and sends VoiceOver's focus to the small picture, the other one now; a finger's tap and their video
 coming or going send it nowhere. The call screen is the real one, without picture in picture; where the focus is
 sent is heard through CallActiveController.post.
 */
final class AirCallPicturesVoiceOverTests: XCTestCase {
    private var window: UIWindow?
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    /// Each layout change posted and the element it named.
    private var sent: [(notification: UIAccessibilityNotifications, element: AnyObject?)] = []

    override func setUp() {
        super.setUp()
        AirCallOnTop.systemCanForTests = false
        postBefore = CallActiveController.post
        sent = []
        CallActiveController.post = { [weak self] notification, argument in
            self?.sent.append((notification, argument as AnyObject?))
        }
    }

    override func tearDown() {
        if let post = postBefore {
            CallActiveController.post = post
        }
        AirCallOnTop.systemCanForTests = nil
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// A video call on the screen of a phone: their video and your camera as asked.
    private func callScreen(theirs: Bool, yours: Bool) -> CallActiveController {
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina Karimova")
        controller.state = .active(duration: 12)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        self.window = window
        if yours {
            controller.outgoingVideo = true
            controller.videoPreviewLayer = CALayer()
        }
        if theirs {
            controller.videoFeed = UIView()
        }
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        return controller
    }

    private func slot(_ identifier: String, of controller: CallActiveController) throws -> AirCallVideoSlot {
        let slots = controller.view.subviews.compactMap { $0 as? AirCallVideoSlot }
        return try XCTUnwrap(slots.first { $0.accessibilityIdentifier == identifier }, "no slot \(identifier)")
    }

    func testTheSmallPictureIsAButtonThatSaysWhatItIsAndTheBigOneIsNoElement() throws {
        let controller = callScreen(theirs: true, yours: true)
        let own = try slot("air.call.video.own", of: controller)
        let remote = try slot("air.call.video.remote", of: controller)
        XCTAssertTrue(own.isBox)
        XCTAssertTrue(own.isAccessibilityElement, "VoiceOver does not find the small picture")
        XCTAssertEqual(own.accessibilityLabel, String(localized: "air_call_self_view"))
        XCTAssertEqual(own.accessibilityHint, String(localized: "air_call_swap_views"))
        XCTAssertTrue(own.accessibilityTraits & UIAccessibilityTraitButton != 0, "the small picture is no button")
        XCTAssertFalse(remote.isAccessibilityElement, "VoiceOver finds the big picture")
        XCTAssertTrue(sent.isEmpty, "the call screen sent VoiceOver's focus by itself")
    }

    func testVoiceOversDoubleTapSwapsThePicturesAndTheSmallOneTakesTheFocus() throws {
        let controller = callScreen(theirs: true, yours: true)
        let own = try slot("air.call.video.own", of: controller)
        let remote = try slot("air.call.video.remote", of: controller)

        XCTAssertTrue(own.accessibilityActivate(), "VoiceOver's double tap did nothing")
        XCTAssertTrue(remote.isBox, "the pictures did not swap")
        XCTAssertTrue(remote.isAccessibilityElement)
        XCTAssertEqual(remote.accessibilityLabel, String(localized: "air_call_their_view"))
        XCTAssertEqual(remote.accessibilityHint, String(localized: "air_call_swap_views"))
        XCTAssertFalse(own.isAccessibilityElement, "the big picture is still an element")
        XCTAssertEqual(sent.count, 1, "VoiceOver's focus was not sent, or not once")
        XCTAssertEqual(sent.first?.notification, UIAccessibilityLayoutChangedNotification)
        XCTAssertTrue(sent.first?.element === remote, "VoiceOver's focus went elsewhere than the small picture")

        XCTAssertTrue(remote.accessibilityActivate())
        XCTAssertTrue(own.isBox, "the pictures did not swap back")
        XCTAssertEqual(sent.count, 2)
        XCTAssertTrue(sent.last?.element === own, "VoiceOver's focus did not come back to your camera")
    }

    func testAFingersTapSwapsThePicturesWithTheirNamesAndSendsNoFocus() throws {
        let controller = callScreen(theirs: true, yours: true)
        let own = try slot("air.call.video.own", of: controller)
        let remote = try slot("air.call.video.remote", of: controller)
        controller.boxTapped()
        controller.view.layoutIfNeeded()
        XCTAssertTrue(remote.isBox, "the tap did not swap the pictures")
        XCTAssertTrue(remote.isAccessibilityElement)
        XCTAssertEqual(remote.accessibilityLabel, String(localized: "air_call_their_view"))
        XCTAssertEqual(remote.accessibilityHint, String(localized: "air_call_swap_views"))
        XCTAssertFalse(own.isAccessibilityElement, "the big picture is still an element")
        XCTAssertTrue(sent.isEmpty, "a finger's tap sent VoiceOver's focus")
    }

    func testYourCameraAloneIsNamedAndSwapsNothing() throws {
        let controller = callScreen(theirs: false, yours: true)
        let own = try slot("air.call.video.own", of: controller)
        XCTAssertTrue(own.isBox)
        XCTAssertTrue(own.isAccessibilityElement)
        XCTAssertEqual(own.accessibilityLabel, String(localized: "air_call_self_view"))
        XCTAssertNil(own.accessibilityHint, "a picture alone says it swaps")
        XCTAssertFalse(own.accessibilityTraits & UIAccessibilityTraitButton != 0, "a picture alone is a button")
        XCTAssertFalse(own.accessibilityActivate(), "a picture alone took the double tap")
        XCTAssertTrue(own.isBox)
        XCTAssertTrue(sent.isEmpty)
    }

    func testTheirVideoComingOrGoingSendsNoFocus() throws {
        let controller = callScreen(theirs: false, yours: true)
        let own = try slot("air.call.video.own", of: controller)
        let remote = try slot("air.call.video.remote", of: controller)
        controller.videoFeed = UIView()
        controller.view.layoutIfNeeded()
        XCTAssertTrue(sent.isEmpty, "their video coming sent VoiceOver's focus")
        XCTAssertEqual(own.accessibilityHint, String(localized: "air_call_swap_views"), "the box does not say it swaps")

        XCTAssertTrue(own.accessibilityActivate())
        XCTAssertEqual(sent.count, 1)
        XCTAssertTrue(remote.isBox)
        controller.videoFeed = nil
        controller.view.layoutIfNeeded()
        XCTAssertEqual(sent.count, 1, "their video going sent VoiceOver's focus")
        XCTAssertTrue(own.isBox, "your camera did not become the box again")
        XCTAssertNil(own.accessibilityHint)
    }
}

/**
 KHANDAQ (task 33, 15.12.2026): the owner's iPhone (iOS 26, 1.4.41) showed his own picture turned on the call screen.
 Task 23 turned the preview only where its connection took the angle (isVideoRotationAngleSupported) and did nothing
 otherwise; now the old orientation turns it where the connection still takes one, else the preview's layer turns
 itself. The call screen is the real one; its preview is a layer that turns as AVCaptureVideoPreviewLayer does
 (AirCallCamera.turn), on a connection that refuses the angle. Not used on a device with a camera.
 */
class AirCallPreviewFallbackTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The call screen of a video call, upright, with `preview` as your camera's preview.
    private func callScreen(with preview: CALayer) -> CallActiveController {
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Amina Karimova")
        controller.state = .active(duration: 12)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.layoutIfNeeded()
        self.window = window
        controller.outgoingVideo = true
        controller.videoPreviewLayer = preview
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        return controller
    }

    func testAPreviewWhoseConnectionTakesNoTurnIsTurnedUprightByItsOwnLayer() {
        let preview = StubbornCameraPreview()
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.stubborn.anglesAsked, [90], "the call screen asked for the upright turn")
        XCTAssertEqual(preview.stubborn.previewTurn, 0, "the connection kept the sensor's landscape")
        XCTAssertEqual(preview.airPreviewLayerTurn, 90, "no fallback: the preview stays on its side")
        XCTAssertEqual(preview.shownRotationAngle, 90)
        // The slot reads the upright shape, and the layer turned a quarter stands over its place with its sides
        // swapped: the sensor's landscape inside, upright on the screen.
        guard let slot = preview.superlayer?.delegate as? AirCallVideoSlot, let shape = slot.layerFrame else {
            return XCTFail("the preview is in no slot of video")
        }
        XCTAssertEqual(shape, CGSize(width: 480, height: 640))
        let place = AirCallStage.contentRect(frame: shape, in: slot.bounds, mode: slot.scaleMode)
        XCTAssertEqual(preview.frame.minX, place.minX, accuracy: 0.5)
        XCTAssertEqual(preview.frame.minY, place.minY, accuracy: 0.5)
        XCTAssertEqual(preview.frame.width, place.width, accuracy: 0.5)
        XCTAssertEqual(preview.frame.height, place.height, accuracy: 0.5)
        XCTAssertGreaterThan(preview.frame.height, preview.frame.width, "the picture stands upright")
        XCTAssertEqual(preview.bounds.width, place.height, accuracy: 0.5)
        XCTAssertEqual(preview.bounds.height, place.width, accuracy: 0.5)
    }

    func testAMirroredPreviewWhoseConnectionTakesNoTurnIsTurnedByItsLayerTheOtherWay() {
        // The front camera's: its connection mirrors the picture inside the layer, and the layer turns outside it.
        let preview = StubbornCameraPreview()
        preview.stubborn.mirrors = true
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.stubborn.anglesAsked, [90], "turned once, and never again")
        XCTAssertEqual(preview.airPreviewLayerTurn, 270, "the same sign as the back camera's stands the picture upside down")
        // A quarter counterclockwise: -90 degrees.
        let turn = preview.affineTransform()
        XCTAssertEqual(turn.a, 0, accuracy: 0.0001)
        XCTAssertEqual(turn.b, -1, accuracy: 0.0001)
        XCTAssertEqual(turn.c, 1, accuracy: 0.0001)
        XCTAssertEqual(turn.d, 0, accuracy: 0.0001)
        XCTAssertEqual(preview.shownRotationAngle, 90)
        guard let slot = preview.superlayer?.delegate as? AirCallVideoSlot, let shape = slot.layerFrame else {
            return XCTFail("the preview is in no slot of video")
        }
        let place = AirCallStage.contentRect(frame: shape, in: slot.bounds, mode: slot.scaleMode)
        XCTAssertEqual(preview.frame.width, place.width, accuracy: 0.5)
        XCTAssertEqual(preview.frame.height, place.height, accuracy: 0.5)
        XCTAssertEqual(preview.bounds.width, place.height, accuracy: 0.5)
    }

    func testAPreviewWhoseConnectionKeepsItsTurnUnderTheOldOrientationIsTurnedByItsOwnLayer() {
        // iOS 17 and later may take videoOrientation and keep videoRotationAngle as it was.
        let preview = StubbornCameraPreview()
        preview.stubborn.takesOrientation = true
        preview.stubborn.ignoresOrientation = true
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.stubborn.orientationsSet, [.portrait])
        XCTAssertEqual(preview.stubborn.previewTurn, 0)
        XCTAssertEqual(preview.airPreviewLayerTurn, 90, "the old orientation was trusted and the preview stays on its side")
        XCTAssertEqual(preview.shownRotationAngle, 90)
    }

    func testAPreviewWhoseConnectionTakesTheOldOrientationIsTurnedByIt() {
        let preview = StubbornCameraPreview()
        preview.stubborn.takesOrientation = true
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.stubborn.orientationsSet, [.portrait])
        XCTAssertEqual(preview.stubborn.previewTurn, 90)
        XCTAssertEqual(preview.airPreviewLayerTurn, 0, "the layer is not turned on top of the connection")
        XCTAssertEqual(preview.shownRotationAngle, 90)
    }

    func testAConnectionThatTakesTheAngleTurnsThePreviewAndTheLayerNotAtAll() {
        let connection = StubbornPreviewConnection()
        connection.takesAngle = true
        let layer = CALayer()
        layer.airPreviewLayerTurn = 270
        AirCallCamera.turn(connection, layer: layer, to: 90)
        XCTAssertEqual(connection.previewTurn, 90)
        XCTAssertTrue(connection.orientationsSet.isEmpty)
        XCTAssertEqual(layer.airPreviewLayerTurn, 0)
        XCTAssertTrue(CATransform3DIsIdentity(layer.transform))
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
    }

    func testTheLayerTurnsByWhatTheConnectionsOwnTurnLacks() {
        let connection = StubbornPreviewConnection()
        connection.stuckAt = 180
        let layer = CALayer()
        AirCallCamera.turn(connection, layer: layer, to: 90)
        XCTAssertEqual(layer.airPreviewLayerTurn, 270)
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
        AirCallCamera.turn(connection, layer: layer, to: 180)
        XCTAssertEqual(layer.airPreviewLayerTurn, 0)
        XCTAssertEqual(AirCallCamera.quarterTurn(-90), 270)
        XCTAssertEqual(AirCallCamera.quarterTurn(450), 90)
    }

    func testAMirroredPictureTurnsItsLayerTheOtherWay() {
        let connection = StubbornPreviewConnection()
        connection.mirrors = true
        let layer = CALayer()
        AirCallCamera.turn(connection, layer: layer, to: 90)
        XCTAssertEqual(layer.airPreviewLayerTurn, 270)
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
        connection.stuckAt = 180
        AirCallCamera.turn(connection, layer: layer, to: 90)
        XCTAssertEqual(layer.airPreviewLayerTurn, 90)
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
        AirCallCamera.turn(connection, layer: layer, to: 270)
        XCTAssertEqual(layer.airPreviewLayerTurn, 270)
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 270)
        // The other camera, not mirrored, behind the same layer: the turn it shows is read again, and set the other way.
        connection.mirrors = false
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
        AirCallCamera.turn(connection, layer: layer, to: 270)
        XCTAssertEqual(layer.airPreviewLayerTurn, 90)
        // A mirrored connection that takes the angle turns no layer.
        connection.mirrors = true
        connection.takesAngle = true
        AirCallCamera.turn(connection, layer: layer, to: 90)
        XCTAssertEqual(layer.airPreviewLayerTurn, 0)
        XCTAssertEqual(AirCallCamera.shownAngle(connection, layer: layer), 90)
    }

    func testALayerTurnedAQuarterHasItsSidesSwappedOverItsPlace() {
        let layer = CALayer()
        let place = CGRect(x: 10, y: 20, width: 90, height: 160)
        layer.airPreviewLayerTurn = 90
        AirCallCamera.place(layer, in: place)
        XCTAssertEqual(layer.bounds.size, CGSize(width: 160, height: 90))
        XCTAssertEqual(layer.position, CGPoint(x: 55, y: 100))
        XCTAssertEqual(layer.frame.width, 90, accuracy: 0.001)
        XCTAssertEqual(layer.frame.height, 160, accuracy: 0.001)
        layer.airPreviewLayerTurn = 180
        AirCallCamera.place(layer, in: place)
        XCTAssertEqual(layer.bounds.size, place.size)
        layer.airPreviewLayerTurn = 0
        AirCallCamera.place(layer, in: place)
        XCTAssertEqual(layer.frame, place)
    }
}

/// KHANDAQ (task 33): a connection of a preview that takes no turn by videoRotationAngle, as some iPhones answered on
/// iOS 17 and later; it takes the old orientation only when told to, and the angle only when told to.
final class StubbornPreviewConnection: AirCallPreviewConnection {
    var takesAngle = false
    var takesOrientation = false
    /// Takes the old orientation and keeps its own turn, as iOS 17 and later may.
    var ignoresOrientation = false
    /// Mirrors the picture, as the front camera's connection does.
    var mirrors = false
    /// The turn the connection stays at while it takes none.
    var stuckAt: CGFloat = 0
    private(set) var anglesAsked: [CGFloat] = []
    private(set) var orientationsSet: [AVCaptureVideoOrientation] = []
    private var turn: CGFloat?

    var previewTurn: CGFloat {
        return turn ?? stuckAt
    }

    var mirrorsPreview: Bool {
        return mirrors
    }

    func turnByAngle(_ angle: CGFloat) -> Bool {
        anglesAsked.append(angle)
        guard takesAngle else {
            return false
        }
        turn = angle
        return true
    }

    func turnByOrientation(_ angle: CGFloat) -> Bool {
        guard takesOrientation else {
            return false
        }
        let orientation = AirCallCamera.videoOrientation(forRotationAngle: angle)
        orientationsSet.append(orientation)
        if !ignoresOrientation {
            turn = AirCallCamera.rotationAngle(of: orientation)
        }
        return true
    }
}

/// KHANDAQ (task 33): a camera's preview that turns as AVCaptureVideoPreviewLayer does (AirCallCamera.turn and
/// shownAngle), on a stubborn connection. No camera is opened.
final class StubbornCameraPreview: CALayer, AirCallCameraPreview {
    let stubborn: StubbornPreviewConnection
    /// Task 55: the turn of the level the system gives the camera; nil for none, as before iOS 17.
    var levelAngle: CGFloat?
    let cameraID: String? = "stubborn camera"

    override init() {
        stubborn = StubbornPreviewConnection()
        super.init()
    }

    override init(layer: Any) {
        stubborn = (layer as? StubbornCameraPreview)?.stubborn ?? StubbornPreviewConnection()
        levelAngle = (layer as? StubbornCameraPreview)?.levelAngle
        super.init(layer: layer)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var sensorFrame: CGSize? {
        return CGSize(width: 640, height: 480)
    }

    var shownRotationAngle: CGFloat? {
        return AirCallCamera.shownAngle(stubborn, layer: self)
    }

    func turnPreview(to angle: CGFloat) {
        AirCallCamera.turn(stubborn, layer: self, to: angle)
    }

    func makeLevel(changed: @escaping () -> Void) -> AirCallPreviewLevel? {
        return levelAngle.map { MadeUpPreviewLevel(angle: $0, changed: changed) }
    }
}

/**
 KHANDAQ (task 55, 28.12.2026): on the iPhone 17 and 18 lines your own picture in a video call stood a quarter turned,
 on its side. The sensor of their Center Stage front camera is mounted upright, where every front camera before it lay
 on its side (Apple, WWDC26 session 341), and the call screen turned the preview by a fixed mapping of the screen made
 for the cameras before (90 for an upright screen). The preview now takes the level the system gives its camera
 (AVCaptureDevice.RotationCoordinator, iOS 17 and later; AirCallPreviewLevel), and the box takes the shape that turn
 shows: wider than tall for that camera on an upright screen. Without a level, as the screen stands (task 23). The call
 screen is the real one; its preview and its level are made up. Not used on a device with a camera.
 */
final class AirCallCameraLevelTests: XCTestCase {
    private let sensor = CGSize(width: 640, height: 480)
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The call screen of a video call, upright, with `preview` as your camera's preview.
    private func callScreen(with preview: CALayer) -> CallActiveController {
        let controller = CallActiveController(theme: ThemeAppearance.resolvedTheme(), callerName: "Video Caller")
        controller.state = .active(duration: 12)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.layoutIfNeeded()
        self.window = window
        controller.outgoingVideo = true
        controller.videoPreviewLayer = preview
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        return controller
    }

    /// The shape of the box of your camera.
    private func box(of preview: CALayer) -> CGSize? {
        return (preview.superlayer?.delegate as? AirCallVideoSlot)?.layerFrame
    }

    /// The main queue has run what was put on it before.
    private func waitForTheMainQueue() {
        let ran = expectation(description: "the main queue ran")
        DispatchQueue.main.async {
            ran.fulfill()
        }
        wait(for: [ran], timeout: 2)
    }

    func testThePreviewOfACameraMountedUprightTakesItsLevelAndStandsUprightInAWideBox() {
        // The Center Stage front camera: its picture stands level at 0 on an upright screen.
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 90)
        preview.heldAngle = 0
        preview.levelAngle = 0
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.levelsMade, 1)
        XCTAssertEqual(preview.turnsAsked, [0], "the preview was not turned to its camera's level")
        XCTAssertEqual(preview.shownRotationAngle, preview.heldAngle, "the picture stands on its side")
        XCTAssertEqual(box(of: preview), sensor, "the box is not the shape the level shows")
    }

    func testThePreviewOfACameraMountedAsBeforeTakesItsLevelToo() {
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 0)
        preview.levelAngle = 90
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.turnsAsked, [90])
        XCTAssertEqual(preview.shownRotationAngle, preview.heldAngle)
        XCTAssertEqual(box(of: preview), CGSize(width: 480, height: 640))
    }

    func testAChangeTheLevelTellsTurnsThePreviewAndItsBoxAgain() {
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 0)
        preview.heldAngle = 0
        preview.levelAngle = 0
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.turnsAsked, [], "a preview at its level was turned")
        guard let level = preview.lastLevel else {
            return XCTFail("no level was made for the camera")
        }
        // The screen turns: the level tells its new turn on the main queue.
        preview.heldAngle = 270
        level.turn(to: 270)
        waitForTheMainQueue()
        XCTAssertEqual(preview.turnsAsked, [270])
        XCTAssertEqual(preview.shownRotationAngle, preview.heldAngle)
        XCTAssertEqual(box(of: preview), CGSize(width: 480, height: 640))
        XCTAssertEqual(preview.levelsMade, 1, "the level was made again")
    }

    func testWithoutALevelThePreviewTurnsAsTheScreenStands() {
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 0)
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.levelsMade, 0)
        XCTAssertEqual(preview.turnsAsked, [90])
        XCTAssertEqual(box(of: preview), CGSize(width: 480, height: 640))
    }

    func testALevelIsMadeOnceForACameraAndLetGoWithIt() {
        let preview = MadeUpCameraPreview(sensor: sensor, angle: 90)
        preview.levelAngle = 90
        let controller = callScreen(with: preview)
        controller.outgoingVideo = true
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        XCTAssertEqual(preview.levelsMade, 1)
        weak var first = preview.lastLevel
        XCTAssertNotNil(first)
        // The other camera has a level of its own; the one before is no longer followed.
        preview.cameraID = "the other camera"
        preview.heldAngle = 0
        preview.levelAngle = 0
        controller.outgoingVideo = true
        XCTAssertEqual(preview.levelsMade, 2)
        XCTAssertNil(first, "the level of the camera before is still held")
        XCTAssertEqual(preview.turnsAsked, [0])
        XCTAssertEqual(box(of: preview), sensor)
        // No preview, no level.
        weak var second = preview.lastLevel
        XCTAssertNotNil(second)
        controller.videoPreviewLayer = nil
        XCTAssertNil(second, "the level is held without a preview")
    }

    func testAPreviewWhoseConnectionKeepsAQuarterTurnIsTurnedToItsLevelByItsLayer() {
        // The Center Stage front camera's connection keeps a turn of its own; this one takes no other.
        let preview = StubbornCameraPreview()
        preview.stubborn.stuckAt = 90
        preview.stubborn.mirrors = true
        preview.levelAngle = 0
        _ = callScreen(with: preview)
        XCTAssertEqual(preview.stubborn.anglesAsked, [0])
        XCTAssertEqual(preview.airPreviewLayerTurn, 90, "the mirrored picture turns its layer against the connection")
        XCTAssertEqual(preview.shownRotationAngle, 0)
        XCTAssertEqual(box(of: preview), sensor)
    }
}

/**
 KHANDAQ (task 55): the level of the camera is followed wherever its pictures are made, by the code: the frames a call
 sends (OCTVideoEngine, while video is sent), the pictures a group's live video sends (OCTNgcGroupLiveVideo, while
 our camera captures), and the preview of the call screen (AVCaptureVideoPreviewLayer). None of them opens a camera on
 the simulator, so their sources are read.
 */
final class AirCallCameraLevelWiringTests: XCTestCase {
    private static let engine = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTVideoEngine.m"
    private static let level = "local_pod_repo/objcTox/Classes/Private/Manager/Video/OCTCaptureLevel.m"
    private static let groupVideo = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupLiveVideo.m"

    /// The body of the method `selector` of `methods` (ForumTopicWiringTests.methods).
    private func body(_ selector: String, of methods: [String: String]) throws -> String {
        return try XCTUnwrap(methods[selector], "no method \(selector)")
    }

    func testTheLevelIsTheCoordinatorsAngleForACaptureLevelWithTheHorizon() throws {
        let text = try ForumTopicWiringTests.source(Self.level)
        let methods = ForumTopicWiringTests.methods(of: text)
        try ForumTopicWiringTests.assertInOrder(try body("levelOfCamera:changed:", of: methods), [
            "if (@available(iOS 17.0, *)) {",
            "initWithDevice:camera previewLayer:nil]",
            "[coordinator addObserver:level",
        ])
        XCTAssertTrue(text.contains("kOCTCaptureLevelKeyPath = @\"videoRotationAngleForHorizonLevelCapture\";"))
        XCTAssertTrue(try body("angle", of: methods).contains("coordinator.videoRotationAngleForHorizonLevelCapture"))
        try ForumTopicWiringTests.assertInOrder(try body("stop", of: methods), [
            "self.changed = nil;",
            "removeObserver:self",
        ])
        XCTAssertTrue(try body("dealloc", of: methods).contains("[self stop];"))
    }

    func testTheFramesWeSendFollowTheLevelOfTheCameraInUseWhileVideoIsSent() throws {
        let text = try ForumTopicWiringTests.source(Self.engine)
        let methods = ForumTopicWiringTests.methods(of: text)
        try ForumTopicWiringTests.assertInOrder(try body("setGeneratesOrientationNotifications:", of: methods), [
            "beginGeneratingDeviceOrientationNotifications]",
            "[self followLevelOfCamera:[self cameraInUse]];",
            "endGeneratingDeviceOrientationNotifications]",
            "[self.captureLevel stop];",
            "self.captureLevel = nil;",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("followLevelOfCamera:", of: methods), [
            "[self.captureLevel stop];",
            "if (self.generatesOrientationNotifications) {",
            "[OCTCaptureLevel levelOfCamera:camera changed:",
            "[weakSelf orientationChanged];",
            "[self orientationChanged];",
        ])
        // A camera set up or switched to is followed in place of the one before.
        let setUp = try body("setupAndReturnError:", of: methods)
        XCTAssertTrue(setUp.contains("[self followLevelOfCamera:videoCaptureDevice];"))
        XCTAssertTrue(try body("actuallySetCamera:error:", of: methods).contains("[self followLevelOfCamera:dev];"))
        // The turn asked is the level's where there is one, and the connection is turned by it.
        try ForumTopicWiringTests.assertInOrder(try body("orientationChanged", of: methods), [
            "OCTCaptureLevel *level = self.captureLevel;",
            "captureRotationAngleForLevelAngle:(level ? @(level.angle) : nil)",
            "self.captureRotationAngle = angle;",
            "[self applyCaptureRotationAngle:angle toConnection:conn];",
        ])
        // What the connection did not turn is turned, by the turn asked less the connection's.
        let captured = try body("captureOutput:didOutputSampleBuffer:fromConnection:", of: methods)
        try ForumTopicWiringTests.assertInOrder(captured, [
            "const CGFloat asked = self.captureRotationAngle;",
            "[OCTVideoEngine rotationAngleOfConnection:connection asked:asked];",
            "softwareTurnForRotationAngle:asked",
            "connectionAngle:given",
            "[OCTVideoEngine copyPixelBuffer:imageBuffer turnedBy:turn];",
        ])
        XCTAssertFalse(text.contains("softwareTurnForBufferWidth"), "a buffer is still turned by its shape")
        // The level stops with the engine, on the main thread.
        try ForumTopicWiringTests.assertInOrder(try body("dealloc", of: methods), [
            "OCTCaptureLevel *level = _captureLevel;",
            "dispatch_get_main_queue()",
            "[level stop];",
        ])
    }

    func testTheGroupSeesUsLevelFromEitherCamera() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groupVideo))
        let start = try body("startLiveCaptureForGroupNumber:remoteFrameBlock:localFrameBlock:error:", of: methods)
        try ForumTopicWiringTests.assertInOrder(start, [
            "connection.videoOrientation = AVCaptureVideoOrientationPortrait;",
            "self.videoOutput = output;",
            "[self followLevelOfCamera:device];",
            "[session startRunning];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("switchCamera", of: methods), [
            "[session commitConfiguration];",
            "[self followLevelOfCamera:[OCTNgcGroupLiveVideo cameraOfSession:session]];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("followLevelOfCamera:", of: methods), [
            "[self.captureLevel stop];",
            "if (! self.captureActive) {",
            "[OCTCaptureLevel levelOfCamera:camera changed:",
            "[weakSelf turnPicturesToLevelAngle:angle];",
            "[self turnPicturesToLevelAngle:level.angle];",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("turnPicturesToLevelAngle:", of: methods), [
            "dispatch_async(self.videoQueue,",
            "[connection isVideoRotationAngleSupported:angle]",
            "connection.videoRotationAngle = angle;",
        ])
        try ForumTopicWiringTests.assertInOrder(try body("stopLiveCapture", of: methods), [
            "OCTCaptureLevel *level = self.captureLevel;",
            "self.captureLevel = nil;",
            "[level stop];",
            "[self.captureSession stopRunning];",
        ])
    }

    func testYourPreviewFollowsTheLevelOfItsCamera() throws {
        let calls = try ForumTopicWiringTests.source("Antidote/AirCalls.swift")
        try ForumTopicWiringTests.assertInOrder(calls, [
            "final class AirCallRotationLevel: AirCallPreviewLevel {",
            "AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: previewLayer)",
            "coordinator.observe(\\.videoRotationAngleForHorizonLevelPreview, options: [.new])",
            "observation?.invalidate()",
            "return coordinator.videoRotationAngleForHorizonLevelPreview",
            "extension AVCaptureVideoPreviewLayer: AirCallCameraPreview {",
            "return airShownCamera?.uniqueID",
            "guard #available(iOS 17.0, *), let camera = airShownCamera else {",
            "return AirCallRotationLevel(camera: camera, previewLayer: self, changed: changed)",
        ])
        let screen = try ForumTopicWiringTests.source("Antidote/CallActiveController.swift")
        try ForumTopicWiringTests.assertInOrder(screen, [
            "func updateOwnFrame() -> Bool {",
            "let angle = ownPreviewAngle(of: layer)",
            "preview.turnPreview(to: angle)",
            "frame = AirCallCamera.shownFrame(of: layer, angle: angle)",
            "previewLevel = nil",
            "func ownPreviewAngle(of layer: CALayer) -> CGFloat {",
            "self?.cameraMayHaveChanged()",
        ])
    }
}

/**
 KHANDAQ (redesign v2, C07): the panel of a group's live video over its chat (GroupNgcVideoOverlayView) on the kit's
 group call, as on Android: call-ground, the sender's tile and yours side by side with the call-tile corners, the
 quality on your tile, and Microphone and Stop under them. Stop stops your group video only: you stay in the group.
 */
class GroupVideoPanelTests: XCTestCase {
    /// C07 (as on Android, bind_ngc_faces): a tile without a picture shows a face, a row's tile at the size of a
    /// call's circle in its middle: the group's on the sender's tile while nobody sends, yours on your tile while your
    /// camera sends nothing; while someone sends and their frame is not there yet, the wait turns instead.
    func testATileWithoutAPictureShowsItsFace() {
        let panel = GroupNgcVideoOverlayView(frame: CGRect(x: 0, y: 0, width: 393, height: 600))
        panel.setFaces(group: .group(initials: "TE", tone: 2), photo: nil, own: .me(initials: "AK"))
        panel.setVisible(true)
        panel.layoutIfNeeded()
        // The call's own colours in either appearance of the app, the faces' too.
        XCTAssertEqual(panel.overrideUserInterfaceStyle, .dark)
        guard let group = panel.descendant(withIdentifier: "air.group.video.face.group") as? AirTileView,
              let own = panel.descendant(withIdentifier: "air.group.video.face.own") as? AirTileView,
              let wait = panel.descendants(of: UIActivityIndicatorView.self).first else {
            return XCTFail("the faces and the wait")
        }
        for face in [group, own] {
            XCTAssertFalse(face.isHidden)
            XCTAssertEqual(face.bounds.size, CGSize(width: KQSize.callButton, height: KQSize.callButton))
            XCTAssertEqual(face.center.x, (face.superview?.bounds.midX) ?? 0, accuracy: 0.5)
            XCTAssertEqual(face.center.y, (face.superview?.bounds.midY) ?? 0, accuracy: 0.5)
            XCTAssertEqual(face.currentCornerRadius, KQSize.callButton * KQRatio.avatarCorner, accuracy: 0.01)
            XCTAssertFalse(face.isAccessibilityElement)
        }
        XCTAssertFalse(wait.isAnimating)

        // Someone sends: the wait for their frame, then their picture.
        panel.setSenders(2)
        XCTAssertTrue(group.isHidden)
        XCTAssertTrue(wait.isAnimating)
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
        }
        panel.updateRemoteFrame(frame)
        XCTAssertTrue(group.isHidden)
        XCTAssertFalse(wait.isAnimating)
        // Your camera: your picture, and your face again when it sends nothing.
        panel.updateLocalFrame(frame)
        XCTAssertTrue(own.isHidden)
        panel.updateLocalFrame(nil)
        XCTAssertFalse(own.isHidden)
        // Hidden, nothing turns.
        panel.updateRemoteFrame(nil)
        XCTAssertTrue(wait.isAnimating)
        panel.setVisible(false)
        XCTAssertFalse(wait.isAnimating)
        // Cleared: nobody sends, the group's face.
        panel.setVisible(true)
        panel.clearFrames()
        XCTAssertFalse(group.isHidden)
        XCTAssertFalse(wait.isAnimating)
    }

    func testStopStopsYourVideoAndNeverLeavesTheGroup() {
        let panel = GroupNgcVideoOverlayView()
        var stopped = 0
        var microphone = 0
        var quality = 0
        panel.onStopVideo = { stopped += 1 }
        panel.onMicrophone = { microphone += 1 }
        panel.onQualityToggle = { quality += 1 }
        panel.setVisible(true)
        guard let stop = button(in: panel, "air.group.video.stop") else {
            return XCTFail("no Stop")
        }
        // Its word is the call's End (W6); VoiceOver says what it stops: the group's video, not the group.
        XCTAssertEqual(stop.accessibilityLabel, String(localized: "air_group_video_stop_name"))
        XCTAssertTrue(words(in: panel).contains(String(localized: "air_call_end")))
        stop.sendActions(for: .touchUpInside)
        XCTAssertEqual(stopped, 1)
        XCTAssertEqual(microphone, 0)
        XCTAssertEqual(quality, 0)
        // The panel leaves its own going to the chat, which stops the video first; nothing else is asked of it.
        XCTAssertFalse(panel.isHidden)
        XCTAssertEqual((stop as? CallButton)?.type, .decline)
        XCTAssertEqual(stop.backgroundColor, KQColor.dangerFill)
    }

    func testTheMicrophoneFollowsTheGroupsLiveAudio() {
        let panel = GroupNgcVideoOverlayView()
        var microphone = 0
        panel.onMicrophone = { microphone += 1 }
        guard let mic = button(in: panel, "air.group.video.mic") as? CallButton else {
            return XCTFail("no Microphone")
        }
        XCTAssertEqual(mic.accessibilityLabel, String(localized: "air_call_mic"))
        // Live audio off: the microphone is off, its switch on.
        XCTAssertTrue(mic.isSelected)
        XCTAssertEqual(mic.accessibilityValue, String(localized: "air_call_mic_off"))
        panel.setLiveAudio(true)
        XCTAssertFalse(mic.isSelected)
        XCTAssertEqual(mic.accessibilityValue, String(localized: "air_call_mic_on"))
        XCTAssertEqual(mic.backgroundColor, KQColor.callControl)
        panel.setLiveAudio(false)
        XCTAssertTrue(mic.isSelected)
        XCTAssertEqual(mic.backgroundColor, KQColor.callControlOn)
        mic.sendActions(for: .touchUpInside)
        XCTAssertEqual(microphone, 1)
    }

    /// W6 (as on Android): the kit's group call on the whole screen, its frame `single`: the top bar (Minimise, the
    /// mark and the word), the group's name and the clock, the sender's tile over yours, the row of Microphone, Speaker
    /// and End, the quality on your tile, the words of who sends over a shade.
    func testThePanelStandsOnTheKitsGroupCall() {
        let panel = GroupNgcVideoOverlayView(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        panel.setVisible(true)
        panel.setGroupName("Trip to Elbrus")
        // Frames larger than the panel: they fit their tiles and leave the controls in their place.
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 720, height: 1280)).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 720, height: 1280))
        }
        panel.updateRemoteFrame(frame)
        panel.updateLocalFrame(frame)
        panel.layoutIfNeeded()
        XCTAssertEqual(panel.backgroundColor, KQColor.callGround)

        guard let remote = panel.descendant(withIdentifier: "air.group.video.remote"),
              let own = panel.descendant(withIdentifier: "air.group.video.own"),
              let theirs = remote.superview, let yours = own.superview,
              let stop = button(in: panel, "air.group.video.stop"), let mic = button(in: panel, "air.group.video.mic"),
              let speaker = button(in: panel, "air.group.video.speaker"),
              let camera = button(in: panel, "air.group.video.camera"),
              let quality = button(in: panel, "air.group.video.quality"),
              let minimize = button(in: panel, "air.group.video.minimize"),
              let name = panel.descendant(withIdentifier: "air.group.video.name") as? UILabel else {
            return XCTFail("a part of the panel is missing")
        }
        for tile in [theirs, yours] {
            XCTAssertEqual(tile.backgroundColor, KQColor.callTile)
            XCTAssertEqual(tile.layer.cornerRadius, KQRadius.callTile)
            XCTAssertTrue(tile.clipsToBounds)
        }
        // The top bar at the top, Minimise at its start; the group's name under it, a heading.
        XCTAssertEqual(panel.topBar.frame.minY, 0, accuracy: 0.5)
        XCTAssertEqual(panel.topBar.frame.height, KQSize.callTop, accuracy: 0.5)
        XCTAssertTrue(minimize.superview === panel.topBar)
        XCTAssertEqual(minimize.frame.minX, 10, accuracy: 0.5)
        XCTAssertEqual(name.text, "Trip to Elbrus")
        XCTAssertNotEqual(name.accessibilityTraits & UIAccessibilityTraitHeader, 0)
        let nameFrame = name.convert(name.bounds, to: panel)
        XCTAssertGreaterThanOrEqual(nameFrame.minY, panel.topBar.frame.maxY - 0.5)
        XCTAssertEqual(nameFrame.minX, 16, accuracy: 0.5)
        // The sender's tile over yours, 10 in from the sides, 6 between, as high as each other.
        XCTAssertEqual(theirs.frame.minX, 10, accuracy: 0.5)
        XCTAssertEqual(theirs.frame.maxX, 383, accuracy: 0.5)
        XCTAssertEqual(theirs.frame.minY, nameFrame.maxY + 10, accuracy: 1)
        XCTAssertEqual(yours.frame.minY, theirs.frame.maxY + GroupNgcVideoOverlayView.tileGap, accuracy: 0.5)
        XCTAssertEqual(yours.frame.width, theirs.frame.width, accuracy: 0.5)
        XCTAssertEqual(yours.frame.height, theirs.frame.height, accuracy: 0.5)

        // The controls 12 under the tiles and 14 over the bottom, 60 pt circles, in the kit's order.
        let frames = [mic, speaker, camera, stop].map { $0.convert($0.bounds, to: panel) }
        for control in frames {
            XCTAssertEqual(control.width, KQSize.callButton, accuracy: 0.5)
            XCTAssertEqual(control.height, KQSize.callButton, accuracy: 0.5)
            XCTAssertEqual(control.midY, frames[0].midY, accuracy: 0.5)
            XCTAssertEqual(control.minY, yours.frame.maxY + 12, accuracy: 0.5)
        }
        XCTAssertLessThan(frames[0].minX, frames[1].minX)
        XCTAssertLessThan(frames[1].minX, frames[2].minX)
        XCTAssertLessThan(frames[2].minX, frames[3].minX)
        XCTAssertEqual(panel.controls.frame.maxY, 852 - 14, accuracy: 0.5)
        XCTAssertEqual(speaker.accessibilityLabel, String(localized: "air_call_speaker"))
        XCTAssertEqual((speaker as? CallButton)?.type, .speaker)

        // The quality on your tile, at its top end on its 44 pt target; on while your video goes in high quality.
        XCTAssertTrue(quality.superview === yours)
        XCTAssertEqual(quality.frame, CGRect(x: yours.bounds.width - 48, y: 4, width: 44, height: 44))
        XCTAssertEqual(quality.accessibilityLabel, String(localized: "group_live_video_quality_toggle"))
        XCTAssertEqual(quality.accessibilityValue, String(localized: "group_live_video_quality_low"))
        XCTAssertEqual(quality.backgroundColor, KQColor.callControl)
        panel.setHighQuality(true)
        XCTAssertEqual(quality.accessibilityValue, String(localized: "group_live_video_quality_high"))
        XCTAssertEqual(quality.backgroundColor, KQColor.callControlOn)
        XCTAssertEqual(quality.tintColor, KQColor.callGround)

        // Who sends, at the bottom start of their tile over its shade, while it is known.
        let shades = panel.descendants(of: GroupVideoNameShade.self)
        XCTAssertEqual(shades.count, 2)
        XCTAssertFalse(words(in: panel).contains("Videos: 2"))
        panel.setStreamInfo("Videos: 2")
        panel.layoutIfNeeded()
        XCTAssertTrue(words(in: panel).contains("Videos: 2"))
        XCTAssertTrue(shades.allSatisfy { !$0.isHidden })
        XCTAssertTrue(words(in: panel).contains(String(localized: "air_you")))
        panel.clearFrames()
        XCTAssertFalse(words(in: panel).contains("Videos: 2"))
        XCTAssertEqual(GroupVideoNameShade.alphas, [0, 0.87, 0.87])
    }

    /// W6: Minimise (and VoiceOver's escape) gives the chat back; the clock counts from the start of the video while
    /// the call shows; Speaker follows where the sound goes and asks the chat to move it.
    func testMinimiseTheClockAndTheSpeaker() {
        let panel = GroupNgcVideoOverlayView(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        var minimised = 0
        var speaker = 0
        panel.onMinimize = { minimised += 1 }
        panel.onSpeaker = { speaker += 1 }
        guard let minimize = button(in: panel, "air.group.video.minimize"),
              let loud = button(in: panel, "air.group.video.speaker") as? CallButton,
              let timer = panel.descendant(withIdentifier: "air.group.video.timer") as? UILabel else {
            return XCTFail("no Minimise, Speaker or clock")
        }
        XCTAssertEqual(minimize.accessibilityLabel, String(localized: "air_call_minimize"))
        minimize.sendActions(for: .touchUpInside)
        XCTAssertEqual(minimised, 1)
        XCTAssertTrue(panel.accessibilityPerformEscape())
        XCTAssertEqual(minimised, 2)

        XCTAssertEqual(GroupNgcVideoOverlayView.clock(since: nil, now: Date()), "")
        let now = Date()
        XCTAssertEqual(GroupNgcVideoOverlayView.clock(since: now.addingTimeInterval(-252), now: now), AppDigits.local("4:12"))
        panel.setVisible(true)
        panel.setStarted(now.addingTimeInterval(-252))
        XCTAssertEqual(timer.text, AppDigits.local("4:12"))
        panel.setStarted(nil)
        XCTAssertEqual(timer.text, "")

        // The group's sound starts on the loudspeaker: Speaker on; the chat says where it goes.
        XCTAssertTrue(loud.isSelected)
        XCTAssertEqual(loud.accessibilityValue, String(localized: "air_call_speaker_on"))
        panel.setSpeaker(false)
        XCTAssertFalse(loud.isSelected)
        XCTAssertEqual(loud.accessibilityValue, String(localized: "air_call_speaker_off"))
        loud.sendActions(for: .touchUpInside)
        XCTAssertEqual(speaker, 1)
        XCTAssertTrue(AirGroupCallSound.options(onSpeaker: true).contains(.defaultToSpeaker))
        XCTAssertFalse(AirGroupCallSound.options(onSpeaker: false).contains(.defaultToSpeaker))
        XCTAssertTrue(AirGroupCallSound.options(onSpeaker: false).contains(.allowBluetoothHFP))
    }

    /// W6 (parity with Android): Flip at the end of the top bar, as the kit has it, turns our camera to the other side;
    /// the engine turns it on its capture queue: the back from the front, the front from any other, the front camera's
    /// picture mirrored and the back camera's not.
    func testFlipTurnsOurCameraToTheOtherSide() {
        let panel = GroupNgcVideoOverlayView(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        var flips = 0
        panel.onFlip = { flips += 1 }
        panel.layoutIfNeeded()
        guard let flip = button(in: panel, "air.group.video.flip") else {
            return XCTFail("no Flip")
        }
        XCTAssertTrue(flip.superview === panel.topBar)
        XCTAssertEqual(flip.frame.maxX, panel.topBar.bounds.width - 10, accuracy: 0.5)
        XCTAssertEqual(flip.frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(flip.accessibilityLabel, String(localized: "air_call_switch_camera"))
        flip.sendActions(for: .touchUpInside)
        XCTAssertEqual(flips, 1)

        XCTAssertEqual(OCTNgcGroupLiveVideo.position(after: .front), .back)
        XCTAssertEqual(OCTNgcGroupLiveVideo.position(after: .back), .front)
        XCTAssertEqual(OCTNgcGroupLiveVideo.position(after: .unspecified), .front)
        XCTAssertTrue(OCTNgcGroupLiveVideo.mirrorsPicture(at: .front))
        XCTAssertFalse(OCTNgcGroupLiveVideo.mirrorsPicture(at: .back))
        // No capture runs: our picture is the front camera's, and Flip changes nothing.
        let engine = OCTNgcGroupLiveVideo(sendPacketBlock: { _, _, _, _ in true })
        XCTAssertTrue(engine.isUsingFrontCamera())
        engine.switchCamera()
        XCTAssertTrue(engine.isUsingFrontCamera())
        let mock = OCTSubmanagerGroupsMock()
        mock.switchGroupLiveVideoCamera()
        XCTAssertFalse(mock.isGroupLiveVideoFrontCamera())
    }

    /// W6 (parity with Android): Camera between Speaker and End, as the kit has it: on from the start, off while we keep
    /// watching (the engine stops our camera and sends no picture of ours), on again.
    func testCameraTurnsOursOffWhileWeKeepWatching() {
        let panel = GroupNgcVideoOverlayView()
        var asked = 0
        panel.onCamera = { asked += 1 }
        guard let camera = button(in: panel, "air.group.video.camera") as? CallButton else {
            return XCTFail("no Camera")
        }
        XCTAssertEqual(camera.type, .video)
        XCTAssertEqual(camera.accessibilityLabel, String(localized: "air_call_camera"))
        XCTAssertTrue(camera.isSelected)
        XCTAssertEqual(camera.accessibilityValue, String(localized: "air_call_camera_on"))
        camera.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked, 1)
        panel.setCamera(false)
        XCTAssertFalse(camera.isSelected)
        XCTAssertEqual(camera.accessibilityValue, String(localized: "air_call_camera_off"))

        // The engine: on from the start, off and on again as asked, whether or not a capture runs.
        let engine = OCTNgcGroupLiveVideo(sendPacketBlock: { _, _, _, _ in true })
        XCTAssertTrue(engine.isCameraEnabled())
        engine.setCameraEnabled(false)
        XCTAssertFalse(engine.isCameraEnabled())
        engine.setCameraEnabled(true)
        XCTAssertTrue(engine.isCameraEnabled())
        let mock = OCTSubmanagerGroupsMock()
        mock.setGroupLiveVideoCameraEnabled(false)
        XCTAssertFalse(mock.isGroupLiveVideoCameraEnabled())
    }

    /// W6 (parity with Android): Next on the sender's tile with two senders or more: the engine shows the next member
    /// who sends video, in the order of their keys, from their next frame (until it comes the one shown stays out), and
    /// the name it gives is the one shown.
    func testNextShowsTheNextSender() {
        let panel = GroupNgcVideoOverlayView(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        var asked = 0
        panel.onNext = { asked += 1 }
        panel.layoutIfNeeded()
        guard let next = button(in: panel, "air.group.video.next"),
              let remote = panel.descendant(withIdentifier: "air.group.video.remote") else {
            return XCTFail("no Next")
        }
        XCTAssertTrue(next.superview === remote.superview)
        XCTAssertEqual(next.frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
        XCTAssertEqual(next.accessibilityLabel, String(localized: "air_group_video_next"))
        XCTAssertTrue(next.isHidden)
        panel.setSenders(1)
        XCTAssertTrue(next.isHidden)
        panel.setSenders(2)
        XCTAssertFalse(next.isHidden)
        next.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked, 1)
        panel.clearFrames()
        XCTAssertTrue(next.isHidden)

        XCTAssertNil(OCTNgcGroupLiveVideo.peer(after: nil, among: []))
        XCTAssertEqual(OCTNgcGroupLiveVideo.peer(after: nil, among: ["CC", "AA", "BB"]), "AA")
        XCTAssertEqual(OCTNgcGroupLiveVideo.peer(after: "AA", among: ["CC", "AA", "BB"]), "BB")
        XCTAssertEqual(OCTNgcGroupLiveVideo.peer(after: "cc", among: ["CC", "AA", "BB"]), "AA")
        XCTAssertEqual(OCTNgcGroupLiveVideo.peer(after: "DD", among: ["CC", "AA", "BB"]), "AA")

        let a = String(repeating: "A", count: 64)
        let b = String(repeating: "B", count: 64)
        let engine = OCTNgcGroupLiveVideo(sendPacketBlock: { _, _, _, _ in true })
        XCTAssertNil(engine.showNextIncomingVideoPeer(forGroupNumber: 3), "nobody sends")
        // Two members send in group 3 (the packets are noted whether or not a capture runs).
        var packet = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x21])
        packet.append(Data(count: 7))
        XCTAssertTrue(engine.handleIncomingPacket(withGroupNumber: 3, peerId: 7, peerPublicKeyHex: a, data: packet))
        XCTAssertTrue(engine.handleIncomingPacket(withGroupNumber: 3, peerId: 8, peerPublicKeyHex: b, data: packet))
        // The first to come is shown, the other stays out.
        XCTAssertTrue(engine.showsFrame(fromPeerId: 7, publicKeyHex: a))
        XCTAssertFalse(engine.showsFrame(fromPeerId: 8, publicKeyHex: b))
        XCTAssertEqual(engine.primaryRecentIncomingVideoPeerPublicKeyHex(forGroupNumber: 3, withinSeconds: 5), a)
        // Next: the other from their next frame; the one shown until then stays out; the name is theirs.
        XCTAssertEqual(engine.showNextIncomingVideoPeer(forGroupNumber: 3), b)
        XCTAssertEqual(engine.primaryRecentIncomingVideoPeerPublicKeyHex(forGroupNumber: 3, withinSeconds: 5), b)
        XCTAssertFalse(engine.showsFrame(fromPeerId: 7, publicKeyHex: a))
        XCTAssertTrue(engine.showsFrame(fromPeerId: 8, publicKeyHex: b))
        XCTAssertFalse(engine.showsFrame(fromPeerId: 7, publicKeyHex: a))
        // And round again.
        XCTAssertEqual(engine.showNextIncomingVideoPeer(forGroupNumber: 3), a)
        XCTAssertTrue(engine.showsFrame(fromPeerId: 7, publicKeyHex: a))

        let mock = OCTSubmanagerGroupsMock()
        mock.showNextGroupLiveVideoSender(for: nil)
        XCTAssertEqual(mock.nexts, 1)
    }

    /// W6: the call is its own screen over the chat, the chat as it is under it, VoiceOver kept to the call.
    func testTheGroupCallIsAScreenOverTheChat() {
        let panel = GroupNgcVideoOverlayView()
        let call = AirGroupCallController(panel: panel)
        XCTAssertEqual(call.modalPresentationStyle, .overFullScreen)
        XCTAssertEqual(call.overrideUserInterfaceStyle, .dark)
        XCTAssertEqual(call.preferredStatusBarStyle, .lightContent)
        call.loadViewIfNeeded()
        XCTAssertTrue(panel.superview === call.view)
        XCTAssertTrue(call.view.accessibilityViewIsModal)
        XCTAssertFalse(call.isShown)
    }

    private func button(in view: UIView, _ identifier: String) -> UIControl? {
        return view.descendant(withIdentifier: identifier) as? UIControl
    }

    private func words(in view: UIView) -> [String] {
        return view.descendants(of: UILabel.self).filter { !$0.isHidden }.compactMap { $0.text }
    }
}

private extension UIView {
    func descendant(withIdentifier identifier: String) -> UIView? {
        for view in subviews {
            if view.accessibilityIdentifier == identifier {
                return view
            }
            if let found = view.descendant(withIdentifier: identifier) {
                return found
            }
        }
        return nil
    }

    func descendants<T: UIView>(of type: T.Type) -> [T] {
        return subviews.flatMap { view -> [T] in
            return ((view as? T).map { [$0] } ?? []) + view.descendants(of: type)
        }
    }
}
