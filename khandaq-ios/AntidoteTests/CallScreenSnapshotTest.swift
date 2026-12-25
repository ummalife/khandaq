// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit.UIGestureRecognizerSubclass
import XCTest
@testable import Antidote

/**
 The call screens of redesign stage 3 (E9), dark in both themes: an incoming call with Decline,
 Answer with video and Answer; a call that is on, with its timer in tabular figures, the link and the
 row of controls; the wait for someone offline. The row of four controls must fit the narrowest phone
 the app runs on (320 pt) without its circles touching. KHANDAQ (redesign v2, C07): on call-ground under
 the top bar with the mark, the name and the state in the call's own styles, 60 pt controls.
 */
class CallScreenSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testIncomingCall() {
        let controller = CallIncomingController(theme: theme, callerName: "Amina Karimova")
        controller.link = .direct
        verifyScreen(controller)
    }

    /// C07: the person in the middle between the top bar and the controls; Decline, With video and Answer at 64,
    /// With video neutral; the shade keeps its identifiers.
    func testAnIncomingCallShowsThePersonInTheMiddle() {
        let controller = CallIncomingController(theme: theme, callerName: "Amina Karimova")
        controller.link = .direct
        host(controller, size: CGSize(width: 390, height: 844))
        let view = controller.view!

        XCTAssertTrue(controller.centresHead)
        XCTAssertTrue(controller.linkChip.isBare)
        let tile = controller.topContainer.subviews.first { $0 is AirTileView }
        XCTAssertEqual(tile?.isHidden, false)
        XCTAssertEqual(tile?.bounds.width ?? 0, 187, accuracy: 0.5)

        let identifiers = ["air.call.decline", "air.call.answer.video", "air.call.answer"]
        let buttons = identifiers.compactMap { view.firstSubview(withIdentifier: $0) as? CallButton }
        XCTAssertEqual(buttons.count, identifiers.count)
        for button in buttons {
            XCTAssertEqual(button.bounds.size, CGSize(width: 64, height: 64))
        }
        XCTAssertEqual(buttons.first?.backgroundColor, KQColor.dangerFill)
        XCTAssertEqual(buttons.dropFirst().first?.backgroundColor, KQColor.callControl)
        XCTAssertEqual(buttons.last?.backgroundColor, KQColor.liveFill)
        let frames = buttons.map { $0.convert($0.bounds, to: view) }
        for (left, right) in zip(frames, frames.dropFirst()) {
            XCTAssertLessThan(left.maxX, right.minX, "two controls touch")
        }

        // The head between the top bar and the controls, in their middle, 16 clear of the controls.
        let row = buttons.compactMap { $0.superview }.reduce(CGRect.null) { $0.union($1.convert($1.bounds, to: view)) }
        let head = controller.topContainer.frame
        XCTAssertGreaterThanOrEqual(head.minY, controller.topBar.frame.maxY - 0.5)
        XCTAssertLessThanOrEqual(head.maxY, row.minY - 16 + 0.5)
        XCTAssertEqual(head.midY, (controller.topBar.frame.maxY + row.minY) / 2, accuracy: 1)
        XCTAssertEqual(row.maxY, view.bounds.height - view.safeAreaInsets.bottom - 32, accuracy: 1)
    }

    /// C07: the incoming screen is given the caller (AirCallPerson, as CallCoordinator gives it): without a photo the
    /// initials of the name stay in their tone; a photo they chose shows instead.
    func testAnIncomingCallWithoutAPhotoKeepsTheInitials() {
        let friend = OCTFriend()
        friend.publicKey = String(repeating: "C", count: 64)
        friend.nickname = "Amina Karimova"
        let person = AirCallPerson(name: "Amina Karimova", friend: friend)
        XCTAssertNil(person.photo)
        XCTAssertEqual(person.tile, .person(initials: AirInitials.from("Amina Karimova"), tone: AirTone.index(for: friend.publicKey)))
        let controller = CallIncomingController(theme: theme, callerName: "Amina Karimova")
        controller.person = person
        host(controller, size: CGSize(width: 390, height: 844))
        guard let tile = controller.topContainer.subviews.first(where: { $0 is AirTileView }) else {
            return XCTFail("no tile")
        }
        let photo = tile.subviews.compactMap { $0 as? UIImageView }.first { $0.image != nil && !$0.isHidden }
        XCTAssertNil(photo, "a photo shows for a caller without one")
        let initials = tile.subviews.compactMap { $0 as? UILabel }.first
        XCTAssertEqual(initials?.text, AirInitials.from("Amina Karimova"))
        XCTAssertEqual(initials?.isHidden, false)

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        friend.avatarData = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8), format: format).pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        controller.person = AirCallPerson(name: "Amina Karimova", friend: friend)
        controller.view.layoutIfNeeded()
        XCTAssertNotNil(tile.subviews.compactMap { $0 as? UIImageView }.first { $0.image != nil && !$0.isHidden },
                        "the photo they chose does not show")
        XCTAssertTrue(initials?.text?.isEmpty ?? true)
    }

    /// SEC-05 (DESIGN-spaces.md 9.4): the screen tells the person again as the call keeps them to itself or shows them
    /// (CallCoordinator.showCaller): "Incoming call" and a tile without their initials or photo, then them again.
    func testTheCallScreenTellsThePersonAgainAsTheCallKeepsOrShowsThem() {
        let friend = OCTFriend()
        friend.publicKey = String(repeating: "C", count: 64)
        friend.nickname = "Amina Karimova"
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8), format: format)
        friend.avatarData = renderer.pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        let screens: [CallBaseController] = [CallIncomingController(theme: theme, callerName: "Amina Karimova"),
                                             CallActiveController(theme: theme, callerName: "Amina Karimova")]
        for controller in screens {
            controller.person = AirCallPerson(name: "Amina Karimova", friend: friend)
            host(controller, size: CGSize(width: 390, height: 844))
            guard let tile = controller.topContainer.subviews.first(where: { $0 is AirTileView }) else {
                return XCTFail("no tile")
            }
            let photo = { tile.subviews.compactMap { $0 as? UIImageView }.first { $0.image != nil && !$0.isHidden } }
            let initials = tile.subviews.compactMap { $0 as? UILabel }.first
            XCTAssertNotNil(photo())

            controller.callerName = String(localized: "air_call_incoming")
            controller.person = AirCallPerson(name: "", friend: nil)
            controller.view.layoutIfNeeded()
            XCTAssertEqual(controller.callerLabel.text, String(localized: "air_call_incoming"), "\(controller)")
            XCTAssertNil(photo(), "their photo stays")
            XCTAssertTrue(initials?.text?.isEmpty ?? true, "their initials stay")

            controller.callerName = "Amina Karimova"
            controller.person = AirCallPerson(name: "Amina Karimova", friend: friend)
            controller.view.layoutIfNeeded()
            XCTAssertEqual(controller.callerLabel.text, "Amina Karimova")
            XCTAssertNotNil(photo(), "their photo is not back")
        }
    }

    func testACallThatIsOn() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.link = .relay
        controller.state = .active(duration: 252)
        verifyScreen(controller)
    }

    /// C07 (no mockup: the audio call's layout): a call that still reaches the person says Calling in the state line,
    /// in the call's state type and its second ink, with no timer.
    func testACallThatIsCalling() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.state = .reaching
        host(controller, size: CGSize(width: 390, height: 844))
        assertTheStateLine(in: controller.view, says: String(localized: "air_call_calling"))
        verifyView(controller.view)
    }

    /// C07 (no mockup): an ended call says Call ended in the same line and type until its screen goes.
    func testACallThatHasEnded() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.state = .active(duration: 252)
        host(controller, size: CGSize(width: 390, height: 844))
        controller.prepareForRemoval()
        controller.view.layoutIfNeeded()
        assertTheStateLine(in: controller.view, says: String(localized: "air_call_ended"))
        verifyView(controller.view)
    }

    private func assertTheStateLine(in view: UIView, says words: String, file: StaticString = #file, line: UInt = #line) {
        guard let state = view.descendants(of: UILabel.self).first(where: { !$0.isHidden && $0.text == words }) else {
            XCTFail("no state line saying \(words)", file: file, line: line)
            return
        }
        XCTAssertEqual(state.font.pointSize, KQFont.font(.callState).pointSize, accuracy: 0.01, file: file, line: line)
        XCTAssertEqual(state.textColor, KQColor.callInk2, file: file, line: line)
        XCTAssertFalse(view.descendants(of: UILabel.self).contains { !$0.isHidden && $0.text == "4:12" },
                       "no timer beside it", file: file, line: line)
    }

    func testWaitingForSomeoneOffline() {
        let controller = AirCallWaitingController(name: "Yusuf Rahman", shortName: "Yusuf", hasPush: true)
        verifyScreen(controller)
    }

    /// C07: the kit's waiting screen, as on Android: call-ground under the top bar, the person's tile at the call
    /// screen's size, the name in Call.Name, what the app waits for in Call.State, what it does in the label size and
    /// ink-2 at most 310 wide, all in the middle of the room over Cancel, the wide pill of call-control 32 in from the
    /// safe sides and 28 over the safe bottom, which cancels.
    func testTheWaitingScreenInTheKitsStyles() {
        let controller = AirCallWaitingController(name: "Yusuf Rahman", shortName: "Yusuf", hasPush: true)
        var cancelled = 0
        controller.onCancel = { cancelled += 1 }
        host(controller, size: CGSize(width: 390, height: 844))
        let view = controller.view!
        let safe = UIEdgeInsetsInsetRect(view.bounds, view.safeAreaInsets)

        XCTAssertEqual(view.backgroundColor, KQColor.callGround)
        guard let topBar = view.subviews.first(where: { $0 is AirCallTopBar }) else {
            return XCTFail("no top bar")
        }
        XCTAssertEqual(topBar.frame.minY, safe.minY, accuracy: 0.5)
        XCTAssertEqual(topBar.frame.height, KQSize.callTop, accuracy: 0.5)

        guard let cancel = view.firstSubview(withIdentifier: "air.call.waiting.cancel") as? AirCallPillButton else {
            return XCTFail("no Cancel")
        }
        XCTAssertEqual(cancel.frame.minX, safe.minX + 32, accuracy: 0.5)
        XCTAssertEqual(cancel.frame.maxX, safe.maxX - 32, accuracy: 0.5)
        XCTAssertEqual(cancel.frame.maxY, safe.maxY - 28, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(cancel.frame.height, AirCallPillButton.minHeight - 0.5)
        XCTAssertEqual(cancel.backgroundColor, KQColor.callControl)
        XCTAssertEqual(cancel.layer.cornerRadius, KQRadius.buttonIos)
        XCTAssertEqual(cancel.titleLabel.font.pointSize, KQFont.font(.button).pointSize)
        XCTAssertEqual(cancel.titleLabel.textColor, KQColor.callInk)
        XCTAssertEqual(cancel.accessibilityLabel, String(localized: "air_call_cancel"))
        XCTAssertNotEqual(cancel.accessibilityTraits & UIAccessibilityTraitButton, 0)
        cancel.sendActions(for: .touchUpInside)
        XCTAssertEqual(cancelled, 1)

        let labels = view.visibleLabels().filter { !($0.superview is AirTileView) && !$0.isDescendant(of: topBar) }
        let name = labels.first { $0.text == "Yusuf Rahman" }
        let waiting = labels.first { $0.text == AirCallText.waiting(name: "Yusuf") }
        let detail = labels.first { $0.text == AirCallText.waitingDetail(hasPush: true) }
        XCTAssertEqual(name?.font.pointSize, KQFont.font(.callName).pointSize)
        XCTAssertEqual(name?.textColor, KQColor.callInk)
        XCTAssertEqual(waiting?.font.pointSize, KQFont.font(.callState).pointSize)
        XCTAssertEqual(waiting?.textColor, KQColor.callInk2)
        XCTAssertEqual(detail?.font.pointSize, KQFont.font(.label).pointSize)
        XCTAssertEqual(detail?.textColor, KQColor.ink2)
        XCTAssertLessThanOrEqual(detail?.bounds.width ?? .infinity, AirCallWaitingController.detailWidth + 0.5)

        // The tile, the name, the state and the detail in the middle of the room between the bar and Cancel.
        guard let tile = view.descendants(of: AirTileView.self).first else {
            return XCTFail("no tile")
        }
        XCTAssertEqual(tile.bounds.width, 187, accuracy: 0.5)
        XCTAssertEqual(tile.currentCornerRadius, 187 * AirCallStage.avatarCornerShare, accuracy: 0.01)
        let tileFrame = tile.convert(tile.bounds, to: view)
        let detailFrame = detail.map { $0.convert($0.bounds, to: view) } ?? .zero
        let room = (top: topBar.frame.maxY, bottom: cancel.frame.minY - 14)
        XCTAssertEqual((tileFrame.minY + detailFrame.maxY) / 2, (room.top + room.bottom) / 2, accuracy: 1)
        XCTAssertEqual(tileFrame.midX, view.bounds.midX, accuracy: 0.5)
    }

    /// C07: the waiting screen shows the person's photo when they have one; at the largest text the head scrolls over
    /// Cancel, which stays whole on the screen.
    func testTheWaitingScreenShowsThePhotoAndScrollsAtTheLargestText() {
        let friend = OCTFriend()
        friend.publicKey = String(repeating: "D", count: 64)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        friend.avatarData = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8), format: format).pngData { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        let controller = AirCallWaitingController(name: "Yusuf Rahman", shortName: "Yusuf", hasPush: false,
                                                  person: AirCallPerson(name: "Yusuf Rahman", friend: friend))
        let holder = UIViewController()
        holder.addChildViewController(controller)
        holder.view.addSubview(controller.view)
        controller.didMove(toParentViewController: holder)
        holder.setOverrideTraitCollection(UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge),
                                          forChildViewController: controller)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 568))
        window.rootViewController = holder
        window.isHidden = false
        self.window = window
        holder.view.frame = window.bounds
        controller.view.frame = holder.view.bounds
        holder.view.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        guard let tile = controller.view.descendants(of: AirTileView.self).first else {
            return XCTFail("no tile")
        }
        XCTAssertNotNil(tile.subviews.compactMap { $0 as? UIImageView }.first { $0.image != nil && !$0.isHidden },
                        "the photo they chose does not show")

        // With large text the tile takes min(36 % of the width, 138).
        XCTAssertEqual(tile.bounds.width, AirCallStage.avatarSide(stageWidth: 320, largeText: true), accuracy: 0.5)
        guard let scroll = controller.view.descendants(of: UIScrollView.self).first,
              let cancel = controller.view.firstSubview(withIdentifier: "air.call.waiting.cancel") else {
            return XCTFail("no scroll or no Cancel")
        }
        XCTAssertGreaterThan(scroll.contentSize.height, scroll.bounds.height, "the head does not scroll at the largest text")
        XCTAssertLessThanOrEqual(cancel.frame.maxY, controller.view.bounds.maxY - controller.view.safeAreaInsets.bottom - 28 + 0.5)
        XCTAssertGreaterThanOrEqual(cancel.frame.minY, scroll.frame.maxY + 14 - 0.5)
    }

    /// C07 (the kit's large text): at the largest text the words of the controls outgrow their columns, and the
    /// controls of a call that is on stand two to a line, each circle at the tap size with its words beside it, in
    /// their order; a call that rings keeps its row of three large circles.
    func testAtTheLargestTextTheControlsStandTwoToALine() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.link = .relay
        controller.state = .active(duration: 252)
        hostWithText(controller, size: CGSize(width: 390, height: 844), category: .accessibilityExtraExtraExtraLarge)
        let view = controller.view!
        XCTAssertTrue(controller.controlsInTwoRows)
        let identifiers = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"]
        let buttons = identifiers.compactMap { view.firstSubview(withIdentifier: $0) as? CallButton }
        XCTAssertEqual(buttons.count, identifiers.count)
        let frames = buttons.map { $0.convert($0.bounds, to: view) }
        for (button, frame) in zip(buttons, frames) {
            XCTAssertEqual(frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos), button.accessibilityIdentifier ?? "")
            XCTAssertEqual(button.layer.cornerRadius, KQSize.targetIos / 2)
            // The words beside the circle, 6 after it.
            let words = button.superview?.subviews.compactMap { $0 as? UILabel }.first
            let wordsFrame = words.map { $0.convert($0.bounds, to: view) } ?? .zero
            XCTAssertEqual(wordsFrame.minX, frame.maxX + 6, accuracy: 0.5, button.accessibilityIdentifier ?? "")
            XCTAssertEqual(wordsFrame.midY, frame.midY, accuracy: 1)
            // No word is cut in two: each fits the width of the words.
            if let words = words, let text = words.text {
                for word in text.split(separator: " ") {
                    let width = (String(word) as NSString).size(withAttributes: [.font: words.font as Any]).width
                    XCTAssertLessThanOrEqual(width, wordsFrame.width + 0.01, String(word))
                }
            }
        }
        // Microphone and Speaker on the first line, Camera and End on the second, 10 under it.
        XCTAssertEqual(frames[0].midY, frames[1].midY, accuracy: 0.5)
        XCTAssertEqual(frames[2].midY, frames[3].midY, accuracy: 0.5)
        XCTAssertLessThan(frames[0].minX, frames[1].minX)
        XCTAssertLessThan(frames[2].minX, frames[3].minX)
        let lines = buttons.compactMap { $0.superview?.superview }
        XCTAssertEqual(lines.count, 4)
        XCTAssertTrue(lines[0] === lines[1])
        XCTAssertTrue(lines[2] === lines[3])
        XCTAssertEqual(lines[2].frame.minY - lines[0].frame.maxY, AirCallStage.controlsRowGap, accuracy: 0.5)
        // The words of the first control of a line keep 12 from the circle of the second.
        for pair in [(0, 1), (2, 3)] {
            let first = buttons[pair.0].superview?.frame ?? .zero
            let second = buttons[pair.1].superview?.frame ?? .zero
            XCTAssertEqual(second.minX - first.maxX, AirCallStage.controlsColumnGap, accuracy: 0.5)
        }
        // Inside the safe area, the row's bottom where it was.
        let safe = UIEdgeInsetsInsetRect(view.bounds, view.safeAreaInsets)
        for frame in frames {
            XCTAssertTrue(safe.contains(frame))
        }
        let row = lines[2].convert(lines[2].bounds, to: view)
        XCTAssertEqual(row.maxY, safe.maxY - 32, accuracy: 1)
        verifyView(view)

        // A call that rings keeps its row of three, the circles large to answer.
        let incoming = CallIncomingController(theme: theme, callerName: "Amina Karimova")
        hostWithText(incoming, size: CGSize(width: 390, height: 844), category: .accessibilityExtraExtraExtraLarge)
        let ringing = ["air.call.decline", "air.call.answer.video", "air.call.answer"].compactMap {
            incoming.view.firstSubview(withIdentifier: $0) as? CallButton
        }
        XCTAssertEqual(ringing.count, 3)
        let ringFrames = ringing.map { $0.convert($0.bounds, to: incoming.view) }
        for frame in ringFrames {
            XCTAssertEqual(frame.size, CGSize(width: 64, height: 64))
            XCTAssertEqual(frame.midY, ringFrames[0].midY, accuracy: 0.5)
        }
    }

    /// At the usual text size the four controls stay on one line.
    func testAtTheUsualTextTheControlsStayOnOneLine() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.state = .active(duration: 5)
        hostWithText(controller, size: CGSize(width: 320, height: 568), category: .large)
        XCTAssertFalse(controller.controlsInTwoRows)
        let frames = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"].compactMap {
            controller.view.firstSubview(withIdentifier: $0)
        }.map { $0.convert($0.bounds, to: controller.view) }
        XCTAssertEqual(frames.count, 4)
        for frame in frames {
            XCTAssertEqual(frame.midY, frames[0].midY, accuracy: 0.5)
            XCTAssertEqual(frame.size, CGSize(width: KQSize.callButton, height: KQSize.callButton))
        }
    }

    func testTheRowOfControlsFitsTheNarrowestPhone() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.state = .active(duration: 5)
        host(controller, size: CGSize(width: 320, height: 568))

        let identifiers = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"]
        let frames = identifiers.compactMap { identifier -> CGRect? in
            guard let button = controller.view.firstSubview(withIdentifier: identifier) else {
                XCTFail("no \(identifier) on the call screen")
                return nil
            }
            return button.convert(button.bounds, to: controller.view)
        }
        XCTAssertEqual(frames.count, identifiers.count)
        for frame in frames {
            XCTAssertEqual(frame.width, 60, accuracy: 0.5, "a control lost its 60 pt circle")
            XCTAssertGreaterThanOrEqual(frame.minX, 0)
            XCTAssertLessThanOrEqual(frame.maxX, 320)
        }
        for (left, right) in zip(frames, frames.dropFirst()) {
            XCTAssertLessThan(left.maxX, right.minX, "two controls touch")
        }
        FBSnapshotVerifyView(controller.view, identifier: "320")
    }

    /// C07: the ground, the top bar, the name, the state and the link of a call without video as the kit draws them.
    func testTheHeadOfACallInTheKitsStyles() {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.link = .direct
        controller.state = .active(duration: 252)
        host(controller, size: CGSize(width: 390, height: 844))
        let view = controller.view!

        XCTAssertEqual(view.backgroundColor, KQColor.callGround)
        XCTAssertEqual(controller.callerLabel.textColor, KQColor.callInk)
        XCTAssertEqual(controller.callerLabel.font.pointSize, KQFont.font(.callName).pointSize)
        XCTAssertEqual(controller.infoLabel.textColor, KQColor.callInk2)
        XCTAssertEqual(controller.infoLabel.font.pointSize, KQFont.font(.callState).pointSize)
        // The link bare in the middle, its words in the colour of the link.
        XCTAssertTrue(controller.linkChip.isBare)
        XCTAssertEqual(controller.linkChip.backgroundColor, .clear)
        XCTAssertEqual(controller.linkChip.label.textColor, KQColor.callLink)

        // The top bar: 54 under the safe top, its mark and word in the middle, not read by VoiceOver.
        XCTAssertEqual(controller.topBar.frame.height, KQSize.callTop, accuracy: 0.5)
        XCTAssertEqual(controller.topBar.frame.minY, view.safeAreaInsets.top, accuracy: 0.5)
        XCTAssertEqual(controller.topBarContentFrame().midX, view.bounds.midX, accuracy: 0.5)
        XCTAssertTrue(controller.topBar.brand.accessibilityElementsHidden)
        XCTAssertFalse(controller.topBar.brand.isAccessibilityElement)

        // The person's tile: min(48 % of 390, 190) = 187, its corners 28 % of that, the head under the bar.
        guard let tile = controller.topContainer.subviews.first(where: { $0 is AirTileView }) as? AirTileView else {
            return XCTFail("no tile of the person")
        }
        XCTAssertEqual(tile.bounds.width, 187, accuracy: 0.5)
        XCTAssertEqual(tile.currentCornerRadius, 187 * 0.28, accuracy: 0.01)
        XCTAssertGreaterThanOrEqual(controller.topContainer.frame.minY, controller.topBar.frame.maxY - 0.5)

        // A switch that is on: call-control-on with a glyph of the ground.
        controller.mute = true
        let mic = view.firstSubview(withIdentifier: "air.call.mic") as? CallButton
        XCTAssertEqual(mic?.backgroundColor, KQColor.callControlOn)
        XCTAssertEqual(mic?.tintColor, KQColor.callGround)
    }

    private func verifyScreen(_ controller: UIViewController) {
        host(controller, size: CGSize(width: 390, height: 844))
        verifyView(controller.view)
    }

    /// In a window of its own under a holder that gives it a text size, as the phone's setting would.
    private func hostWithText(_ controller: UIViewController, size: CGSize, category: UIContentSizeCategory) {
        let holder = UIViewController()
        holder.addChildViewController(controller)
        holder.view.addSubview(controller.view)
        controller.didMove(toParentViewController: holder)
        holder.setOverrideTraitCollection(UITraitCollection(preferredContentSizeCategory: category),
                                          forChildViewController: controller)
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.rootViewController = holder
        window.isHidden = false
        holder.view.frame = window.bounds
        controller.view.frame = holder.view.bounds
        holder.view.layoutIfNeeded()
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        self.window = window
    }

    /// In a window of its own, so the dark override of the call screens reaches every view as it does
    /// in the app.
    private func host(_ controller: UIViewController, size: CGSize) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        self.window = window
    }
}

/**
 KHANDAQ (calls stage, 26.11): the real call screen on each class of device, with test cards for the
 videos (the other person's 9:16 and 16:9, your own 9:16): a video call with the controls, the videos
 swapped, a call without video. Each screen is held to the rules of the calls stage: the box of your
 picture inside the safe edges and clear of the head and the row (R5), the shape of every video kept
 (R1, R2), the row at most 384 wide in the middle (R7), the group of a call without video in the middle
 (R9), no debug words (R10), the same screen in both themes of the app (R12). With KHANDAQ_CALL_SHOTS_DIR
 set (TEST_RUNNER_KHANDAQ_CALL_SHOTS_DIR for xcodebuild) the screens are also written there as PNG.
 */
class CallStageScreenshotTest: SnapshotBaseTest {
    private struct Device {
        let name: String
        let size: CGSize
        /// The notch, the status bar and the home indicator of the device, as the safe area gives them.
        let insets: UIEdgeInsets
        let isPad: Bool
    }

    private enum Scene: String {
        /// The other person's video upright, yours in the box.
        case remotePortrait = "remote-portrait"
        /// The other person's video on its side.
        case remoteLandscape = "remote-landscape"
        /// After a tap on the box: your camera on the stage, theirs in the box.
        case swapped
        /// No video either way.
        case audio
    }

    private let devices = [
        Device(name: "phone-320x568", size: CGSize(width: 320, height: 568),
               insets: UIEdgeInsets(top: 20, left: 0, bottom: 0, right: 0), isPad: false),
        Device(name: "phone-375x667", size: CGSize(width: 375, height: 667),
               insets: UIEdgeInsets(top: 20, left: 0, bottom: 0, right: 0), isPad: false),
        Device(name: "phone-393x852", size: CGSize(width: 393, height: 852),
               insets: UIEdgeInsets(top: 59, left: 0, bottom: 34, right: 0), isPad: false),
        Device(name: "phone-430x932", size: CGSize(width: 430, height: 932),
               insets: UIEdgeInsets(top: 59, left: 0, bottom: 34, right: 0), isPad: false),
        Device(name: "phone-852x393", size: CGSize(width: 852, height: 393),
               insets: UIEdgeInsets(top: 0, left: 59, bottom: 21, right: 59), isPad: false),
        Device(name: "ipad-820x1180", size: CGSize(width: 820, height: 1180),
               insets: UIEdgeInsets(top: 24, left: 0, bottom: 20, right: 0), isPad: true),
        Device(name: "ipad-1180x820", size: CGSize(width: 1180, height: 820),
               insets: UIEdgeInsets(top: 24, left: 0, bottom: 20, right: 0), isPad: true),
    ]

    private var windows: [UIWindow] = []

    override func tearDown() {
        windows.forEach {
            $0.isHidden = true
            $0.rootViewController = nil
        }
        windows = []
        super.tearDown()
    }

    func testTheVideoCallOnEachDevice() {
        for scene in [Scene.remotePortrait, .remoteLandscape, .swapped] {
            var sheet: [UIImage] = []
            for device in devices {
                let (controller, image) = render(device, scene: scene)
                checkStage(controller, device: device, scene: scene)
                checkRow(controller, device: device)
                checkNoDebugWords(controller, device: device)
                save(image, name: "\(device.name)-\(scene.rawValue)")
                sheet.append(image)
            }
            save(contactSheet(sheet), name: "sheet-\(scene.rawValue)")
        }
    }

    func testTheCallWithoutVideoOnEachDevice() {
        var sheet: [UIImage] = []
        for device in devices {
            let (controller, image) = render(device, scene: .audio)
            checkRow(controller, device: device)
            checkNoDebugWords(controller, device: device)

            // R9, C07: the tile, min(48 % of the width, 190), and the group in the middle between the top
            // bar and the row. A phone on its side has too little height for it, and the tile gives way.
            let tile = controller.topContainer.subviews.first { $0 is AirTileView } as? AirTileView
            XCTAssertEqual(tile?.isHidden, false, device.name)
            let wanted = AirCallStage.avatarSide(stageWidth: device.size.width, largeText: false)
            if device.size.height < 500 {
                XCTAssertLessThanOrEqual(tile?.bounds.width ?? 0, wanted + 0.5, device.name)
                XCTAssertGreaterThan(tile?.bounds.width ?? 0, 0, device.name)
            }
            else {
                XCTAssertEqual(tile?.bounds.width ?? 0, wanted, accuracy: 0.5, device.name)
            }
            XCTAssertEqual(tile?.currentCornerRadius ?? 0, (tile?.bounds.width ?? 0) * AirCallStage.avatarCornerShare, accuracy: 0.01, device.name)
            let head = controller.topContainer.frame
            let top = controller.topBar.frame.maxY
            let row = rowFrame(controller)
            XCTAssertGreaterThanOrEqual(head.minY, top - 0.5, device.name)
            XCTAssertLessThanOrEqual(head.maxY, row.minY - 16 + 0.5, device.name)
            if head.height + 32 < row.minY - top {
                XCTAssertEqual(head.midY, (top + row.minY) / 2, accuracy: 1, "\(device.name): the group is off the middle")
            }
            for slot in videoSlots(controller) {
                XCTAssertTrue(slot.isHidden, device.name)
            }
            save(image, name: "\(device.name)-audio")
            sheet.append(image)
        }
        save(contactSheet(sheet), name: "sheet-audio")
    }

    func testTheBoxFollowsTheRowWhenTheControlsHide() {
        let device = devices[2]
        let (controller, image) = render(device, scene: .remotePortrait, controlsShown: false)
        // 16 in from the safe bottom instead of 16 above the row; C07: the stage the whole screen, no card.
        XCTAssertEqual(currentBox(controller)?.frame, CGRect(x: 275, y: 621, width: 102, height: 181))
        let stage = controller.view.firstSubview(withIdentifier: "air.call.video.remote")
        XCTAssertEqual(stage?.frame, controller.view.bounds)
        XCTAssertEqual(stage?.layer.cornerRadius, 0)
        // Nothing of the row or the head is left in sight.
        let row = rowFrame(controller)
        XCTAssertGreaterThanOrEqual(row.minY, device.size.height)
        XCTAssertLessThanOrEqual(controller.topContainer.frame.maxY, 0.5)
        XCTAssertLessThanOrEqual(controller.topBar.frame.maxY, 0.5)
        save(image, name: "\(device.name)-controls-hidden")
    }

    func testTheBoxStartsBottomLeftInARightToLeftLanguage() {
        let device = devices[2]
        let (controller, image) = render(device, scene: .remotePortrait, rightToLeft: true)
        let box = currentBox(controller)
        // C07: 16 in from the start of the video card, itself 10 in from the screen.
        XCTAssertEqual(box?.frame.minX ?? 0, 26, accuracy: 0.5)
        XCTAssertEqual(box?.frame.size, CGSize(width: 97, height: 172))
        // The switch of the camera at the end of the top bar: the left one.
        let switchCamera = controller.view.firstSubview(withIdentifier: "air.call.switch.camera")
        XCTAssertTrue(switchCamera?.superview === controller.topBar)
        XCTAssertEqual(switchCamera?.frame.minX ?? 0, 10, accuracy: 0.5)
        checkStage(controller, device: device, scene: .remotePortrait)
        save(image, name: "\(device.name)-right-to-left")
    }

    func testALandscapeCameraGivesALandscapeBox() {
        let device = devices[4]
        let (controller, image) = render(device, scene: .remotePortrait, ownFrame: CGSize(width: 1280, height: 720))
        // C07: the short side of the card (180) is short; the box keeps its least short side.
        XCTAssertEqual(currentBox(controller)?.frame.size, CGSize(width: 156, height: 88))
        checkStage(controller, device: device, scene: .remotePortrait, ownFrame: CGSize(width: 1280, height: 720))
        save(image, name: "\(device.name)-own-landscape")
    }

    /// C07: the switch of the camera at the end of the top bar, the glyph alone on its 44 pt target, while your
    /// camera is on: its word to VoiceOver and on a long press.
    func testTheSwitchOfTheCameraIsAtTheEndOfTheTopBar() {
        let device = devices[2]
        let (controller, _) = render(device, scene: .remotePortrait)
        guard let button = controller.view.firstSubview(withIdentifier: "air.call.switch.camera") else {
            return XCTFail("no switch of the camera")
        }
        XCTAssertTrue(button.superview === controller.topBar)
        XCTAssertFalse(button.isHidden)
        XCTAssertEqual(button.frame.size, CGSize(width: 44, height: 44))
        XCTAssertEqual(button.frame.maxX, controller.topBar.bounds.width - 10, accuracy: 0.5)
        XCTAssertEqual(button.frame.midY, controller.topBar.bounds.midY, accuracy: 0.5)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_call_switch_camera"))
        XCTAssertTrue(button.showsLargeContentViewer)
        XCTAssertNil(button.backgroundColor)

        // After a swap it stays where it is.
        controller.boxTapped()
        controller.view.layoutIfNeeded()
        XCTAssertEqual(currentBox(controller)?.accessibilityIdentifier, "air.call.video.remote")
        XCTAssertTrue(button.superview === controller.topBar)
        XCTAssertFalse(button.isHidden)
        controller.boxTapped()
        controller.view.layoutIfNeeded()
        XCTAssertEqual(currentBox(controller)?.accessibilityIdentifier, "air.call.video.own")

        // Your camera turned off while swapped: theirs takes the card back and the switch goes.
        controller.boxTapped()
        controller.view.layoutIfNeeded()
        controller.outgoingVideo = false
        controller.videoPreviewLayer = nil
        controller.view.layoutIfNeeded()
        XCTAssertNil(currentBox(controller))
        XCTAssertTrue(button.isHidden)
        XCTAssertEqual(controller.view.firstSubview(withIdentifier: "air.call.video.remote")?.frame, controller.videoCard)
    }

    /// C07: the head at the top start of the video card over its gradient: the name and the state on one line in the
    /// body size, the name giving way first, the link 6 under them.
    func testTheHeadStandsAtTheTopStartOfTheVideoCard() {
        let device = devices[2]
        let (controller, _) = render(device, scene: .remotePortrait)
        let view = controller.view!
        guard let card = controller.videoCard else {
            return XCTFail("no video card")
        }
        let name = controller.callerLabel.convert(controller.callerLabel.bounds, to: view)
        let state = controller.infoLabel.convert(controller.infoLabel.bounds, to: view)
        XCTAssertEqual(controller.topContainer.frame.minY, card.minY + 16, accuracy: 0.5)
        XCTAssertEqual(name.minX, card.minX + 14, accuracy: 0.5)
        XCTAssertEqual(state.minX, name.maxX + 6, accuracy: 0.5)
        XCTAssertEqual(controller.callerLabel.font.pointSize, KQFont.font(.body, weight: 600).pointSize)
        XCTAssertEqual(controller.callerLabel.numberOfLines, 1)
        XCTAssertEqual(controller.infoLabel.font.pointSize, KQFont.font(.body).pointSize)
        XCTAssertEqual(controller.infoLabel.textColor, KQColor.callInk)
        XCTAssertFalse(controller.linkChip.isBare)
        let link = controller.linkChip.convert(controller.linkChip.bounds, to: view)
        XCTAssertEqual(link.minY, max(name.maxY, state.maxY) + 6, accuracy: 1)
        XCTAssertEqual(link.minX, card.minX + 14, accuracy: 0.5)

        let ground = view.subviews.first { $0 is AirCallHeadGround }
        XCTAssertEqual(ground?.isHidden, false)
        XCTAssertEqual(ground?.alpha, 1)
        XCTAssertEqual(ground?.frame.minY ?? 0, card.minY, accuracy: 0.5)
        XCTAssertEqual(ground?.frame.width ?? 0, card.width, accuracy: 0.5)
        XCTAssertEqual(ground?.frame.maxY ?? 0, link.maxY + 40, accuracy: 1)

        // A long name gives way to the timer, which stays whole on the card.
        let (long, _) = render(device, scene: .remotePortrait, name: "Amina Karimova bint Abdurrahman al-Khwarizmi al-Andalusi")
        guard let longCard = long.videoCard else {
            return XCTFail("no video card for the long name")
        }
        let timer = long.infoLabel.convert(long.infoLabel.bounds, to: long.view)
        XCTAssertLessThanOrEqual(timer.maxX, longCard.maxX - 14 + 0.5)
        XCTAssertEqual(timer.width, long.infoLabel.intrinsicContentSize.width, accuracy: 0.5)
    }

    func testTheLightAndTheDarkThemeOfTheAppRenderTheSameCallScreen() {
        let device = devices[2]
        for scene in [Scene.remotePortrait, .swapped, .audio] {
            let (_, dark) = render(device, scene: scene, style: .dark)
            let (_, light) = render(device, scene: scene, style: .light)
            XCTAssertEqual(UIImagePNGRepresentation(dark), UIImagePNGRepresentation(light), "\(scene.rawValue) differs between the themes")
            save(light, name: "\(device.name)-\(scene.rawValue)-app-light")
            save(dark, name: "\(device.name)-\(scene.rawValue)-app-dark")
        }
    }

    // MARK: - Rendering

    private func render(_ device: Device,
                        scene: Scene,
                        style: UIUserInterfaceStyle = .dark,
                        ownFrame: CGSize = CGSize(width: 720, height: 1280),
                        controlsShown: Bool = true,
                        rightToLeft: Bool = false,
                        name: String = "Amina Karimova") -> (CallActiveController, UIImage) {
        let controller = CallActiveController(theme: theme, callerName: name)
        if device.isPad, #available(iOS 17.0, *) {
            controller.traitOverrides.userInterfaceIdiom = .pad
        }
        controller.link = .relay
        controller.state = .active(duration: 252)
        if rightToLeft {
            // Every view, as an Arabic phone mirrors them: the row and the chip too, not only the box.
            controller.view.forceRightToLeft()
        }

        let window = UIWindow(frame: CGRect(origin: .zero, size: device.size))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        windows.append(window)
        controller.view.frame = window.bounds
        // The simulator's own screen gives the window its insets, once it has laid out; the device's
        // take their place.
        for _ in 0..<2 {
            controller.view.layoutIfNeeded()
            let actual = controller.view.safeAreaInsets
            let extra = controller.additionalSafeAreaInsets
            controller.additionalSafeAreaInsets = UIEdgeInsets(top: extra.top + device.insets.top - actual.top,
                                                               left: extra.left + device.insets.left - actual.left,
                                                               bottom: extra.bottom + device.insets.bottom - actual.bottom,
                                                               right: extra.right + device.insets.right - actual.right)
        }
        controller.view.layoutIfNeeded()
        XCTAssertEqual(controller.view.safeAreaInsets, device.insets, "\(device.name): the safe area is not the device's")

        let landscapeStage = device.size.width >= device.size.height
        if scene != .audio {
            let remoteSize: CGSize
            switch scene {
                case .remoteLandscape:
                    remoteSize = CGSize(width: 1280, height: 720)
                case .remotePortrait, .audio:
                    remoteSize = CGSize(width: 720, height: 1280)
                case .swapped:
                    remoteSize = landscapeStage ? CGSize(width: 1280, height: 720) : CGSize(width: 720, height: 1280)
            }
            let remote = UIImageView(image: card(remoteSize, title: "THEM", color: UIColor(red: 0.1, green: 0.42, blue: 0.47, alpha: 1)))
            controller.outgoingVideo = true
            controller.videoFeed = remote
            let own = CALayer()
            own.contents = card(ownFrame, title: "YOU", color: UIColor(red: 0.62, green: 0.33, blue: 0.12, alpha: 1)).cgImage
            controller.videoPreviewLayer = own
        }
        controller.view.layoutIfNeeded()
        if scene == .swapped {
            controller.boxTapped()
        }
        if !controlsShown {
            controller.tapOnView()
        }
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()

        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 2
        format.opaque = true
        let image = UIGraphicsImageRenderer(bounds: controller.view.bounds, format: format).image { context in
            controller.view.layer.render(in: context.cgContext)
        }
        return (controller, image)
    }

    /// A test card: a grid of squares and a circle, which a stretch would turn into oblongs and an
    /// ellipse, a yellow border that shows the crop, and its title.
    private func card(_ size: CGSize, title: String, color: UIColor) -> UIImage {
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            let cg = context.cgContext
            color.setFill()
            cg.fill(CGRect(origin: .zero, size: size))

            UIColor(white: 1, alpha: 0.3).setStroke()
            cg.setLineWidth(2)
            for x in stride(from: CGFloat(0), through: size.width, by: 80) {
                cg.move(to: CGPoint(x: x, y: 0))
                cg.addLine(to: CGPoint(x: x, y: size.height))
            }
            for y in stride(from: CGFloat(0), through: size.height, by: 80) {
                cg.move(to: CGPoint(x: 0, y: y))
                cg.addLine(to: CGPoint(x: size.width, y: y))
            }
            cg.strokePath()

            let side = min(size.width, size.height) * 0.6
            UIColor.white.setStroke()
            cg.setLineWidth(12)
            cg.strokeEllipse(in: CGRect(x: (size.width - side) / 2, y: (size.height - side) / 2, width: side, height: side))

            UIColor.yellow.setStroke()
            cg.setLineWidth(16)
            cg.stroke(CGRect(origin: .zero, size: size).insetBy(dx: 8, dy: 8))

            let words = "\(title) \(Int(size.width))x\(Int(size.height))" as NSString
            words.draw(at: CGPoint(x: 48, y: 48), withAttributes: [
                NSAttributedStringKey.font: UIFont.boldSystemFont(ofSize: 56),
                NSAttributedStringKey.foregroundColor: UIColor.white,
            ])
        }
    }

    // MARK: - Checks

    private func videoSlots(_ controller: CallActiveController) -> [AirCallVideoSlot] {
        return ["air.call.video.remote", "air.call.video.own"].compactMap {
            controller.view.firstSubview(withIdentifier: $0) as? AirCallVideoSlot
        }
    }

    private func currentBox(_ controller: CallActiveController) -> AirCallVideoSlot? {
        return videoSlots(controller).first { !$0.isHidden && $0.isBox }
    }

    private func rowFrame(_ controller: CallActiveController) -> CGRect {
        let controls = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"].compactMap {
            controller.view.firstSubview(withIdentifier: $0)?.superview
        }
        return controls.reduce(CGRect.null) { $0.union($1.convert($1.bounds, to: controller.view)) }
    }

    /// R1, R2, R5: the stage covers the screen and keeps the frame's shape; the box has the camera's
    /// shape and size and stands 16 inside the safe edges, 16 clear of the row and the head.
    private func checkStage(_ controller: CallActiveController,
                            device: Device,
                            scene: Scene,
                            ownFrame: CGSize = CGSize(width: 720, height: 1280)) {
        let view = controller.view!
        let name = "\(device.name) \(scene.rawValue)"
        guard let box = currentBox(controller),
              let stage = videoSlots(controller).first(where: { !$0.isHidden && !$0.isBox }) else {
            return XCTFail("\(name): no stage or no box")
        }
        // C07: the stage is the video card, 10 in from the safe sides, under the top bar, 20 above the row; the box
        // takes its size from the card and stands 16 inside it.
        guard let card = controller.videoCard else {
            return XCTFail("\(name): no video card")
        }
        let safeArea = UIEdgeInsetsInsetRect(view.bounds, view.safeAreaInsets)
        XCTAssertEqual(card.minX, safeArea.minX + 10, accuracy: 0.5, name)
        XCTAssertEqual(card.maxX, safeArea.maxX - 10, accuracy: 0.5, name)
        XCTAssertEqual(card.minY, controller.topBar.frame.maxY, accuracy: 0.5, name)
        XCTAssertEqual(card.maxY, rowFrame(controller).minY - 20, accuracy: 0.5, name)
        XCTAssertEqual(stage.frame, card, name)
        XCTAssertEqual(stage.layer.cornerRadius, KQRadius.callTile, name)
        let area = card.insetBy(dx: 16, dy: 16)
        XCTAssertEqual(box.frame.size, AirCallStage.fitInside(AirCallStage.ownSize(frame: ownFrame, stage: card.size), room: area.size), name)
        XCTAssertEqual(box.layer.cornerRadius, KQRadius.callSelf, name)
        XCTAssertTrue(area.insetBy(dx: -0.5, dy: -0.5).contains(box.frame), "\(name): the box leaves the card")

        // Every video in the shape of its frame.
        for slot in [stage, box] {
            let frame = slot.frameSize ?? .zero
            let content = slot.subviews.first { $0 is UIImageView }?.frame ?? slot.layer.sublayers?.first?.frame ?? .zero
            XCTAssertGreaterThan(content.height, 0, name)
            XCTAssertEqual(content.width / max(content.height, 1), frame.width / max(frame.height, 1), accuracy: 0.01,
                           "\(name): a video is stretched")
            // Covering the box always; on the stage covering or fitting by R1.
            let mode: AirCallStage.ScaleMode = slot.isBox ? .fill : AirCallStage.scaleMode(frame: frame, stage: view.bounds.size)
            if mode == .fill {
                XCTAssertTrue(content.insetBy(dx: -0.5, dy: -0.5).contains(slot.bounds), "\(name): a video does not cover its place")
            }
            else {
                XCTAssertTrue(slot.bounds.insetBy(dx: -0.5, dy: -0.5).contains(content), "\(name): a video does not fit its place")
            }
        }

        let insets = view.safeAreaInsets
        let safe = UIEdgeInsetsInsetRect(view.bounds, insets).insetBy(dx: 16, dy: 16)
        XCTAssertTrue(safe.insetBy(dx: -0.5, dy: -0.5).contains(box.frame), "\(name): the box leaves the safe edges")
        let clearances = [rowFrame(controller), controller.headContentFrame(), controller.topBarContentFrame()].map { $0.insetBy(dx: -15.5, dy: -15.5) }
        for clearance in clearances {
            XCTAssertFalse(clearance.intersects(box.frame), "\(name): the box is closer than 16 to the row or the head")
        }
        XCTAssertTrue(controller.headOverVideo, name)
    }

    /// R7: four 60 pt circles (C07) in equal columns, at most 384 wide, in the middle of the safe width.
    private func checkRow(_ controller: CallActiveController, device: Device) {
        let view = controller.view!
        let row = rowFrame(controller)
        let safe = UIEdgeInsetsInsetRect(view.bounds, view.safeAreaInsets)
        XCTAssertLessThanOrEqual(row.width, 384.5, device.name)
        XCTAssertEqual(row.midX, safe.midX, accuracy: 0.5, device.name)
        XCTAssertEqual(row.maxY, safe.maxY - 32, accuracy: 1, device.name)
        for identifier in ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"] {
            XCTAssertEqual(view.firstSubview(withIdentifier: identifier)?.bounds.size, CGSize(width: 60, height: 60), device.name)
        }
    }

    /// R10: the only words on the screen are the head's, the controls' and the top bar's (C07).
    private func checkNoDebugWords(_ controller: CallActiveController, device: Device) {
        let row = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"].compactMap {
            controller.view.firstSubview(withIdentifier: $0)?.superview
        }
        for label in controller.view.visibleLabels() where !(label.text ?? "").isEmpty {
            let owned = label.isDescendant(of: controller.topContainer) || label.isDescendant(of: controller.topBar)
                || row.contains { label.isDescendant(of: $0) }
            XCTAssertTrue(owned, "\(device.name): \"\(label.text ?? "")\" is on the call screen")
        }
    }

    // MARK: - Files

    private func save(_ image: UIImage, name: String) {
        guard let directory = ProcessInfo.processInfo.environment["KHANDAQ_CALL_SHOTS_DIR"], !directory.isEmpty else {
            return
        }
        let url = URL(fileURLWithPath: directory, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true, attributes: nil)
        if let data = UIImagePNGRepresentation(image) {
            XCTAssertNoThrow(try data.write(to: url.appendingPathComponent("\(name).png")))
        }
    }

    /// The screens of one scene side by side, at one height, to look at together.
    private func contactSheet(_ images: [UIImage]) -> UIImage {
        let height: CGFloat = 600
        let gap: CGFloat = 24
        let widths = images.map { $0.size.width * height / $0.size.height }
        let size = CGSize(width: widths.reduce(gap) { $0 + $1 + gap }, height: height + 2 * gap)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor(white: 0.5, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            var x = gap
            for (image, width) in zip(images, widths) {
                image.draw(in: CGRect(x: x, y: gap, width: width, height: height))
                x += width + gap
            }
        }
    }
}

/**
 KHANDAQ (redesign v2, C07): the panel of a group's live video over its chat on the kit's group call: their video and
 yours in the call-tile tiles, who sends at the bottom start of theirs, the quality on yours, Microphone and Stop under
 them; left to right and mirrored.
 */
class GroupVideoPanelSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheGroupVideoPanel() {
        let panel = GroupNgcVideoOverlayView()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.overrideUserInterfaceStyle = .dark
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        self.window = window
        host.view.addSubview(panel)
        panel.frame = host.view.bounds
        panel.setVisible(true)
        panel.updateRemoteFrame(picture(CGSize(width: 720, height: 1280), color: UIColor(red: 0.1, green: 0.42, blue: 0.47, alpha: 1)))
        panel.updateLocalFrame(picture(CGSize(width: 720, height: 1280), color: UIColor(red: 0.62, green: 0.33, blue: 0.12, alpha: 1)))
        panel.setStreamInfo(String(localized: "group_live_video_streams_format", UInt64(2), "Amina Karimova" as NSString))
        panel.setGroupName("Trip to Elbrus")
        panel.setStarted(Date(timeIntervalSinceNow: -252))
        panel.setHighQuality(true)
        panel.setLiveAudio(true)
        panel.layoutIfNeeded()
        verifyView(panel)
    }

    /// C07 (the kit's calls/joining and calls/audio, as on Android): the panel before any picture: the group's face on
    /// the sender's tile while nobody sends, with the words that say so, and your face on yours.
    func testTheGroupVideoPanelWhileNobodySends() {
        let panel = GroupNgcVideoOverlayView()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.overrideUserInterfaceStyle = .dark
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        self.window = window
        host.view.addSubview(panel)
        panel.frame = host.view.bounds
        panel.setFaces(group: .group(initials: AirInitials.from("Trip to Elbrus"), tone: 2), photo: nil,
                       own: .me(initials: AirInitials.from("Amina Karimova")))
        panel.setVisible(true)
        panel.updateRemoteFrame(nil)
        panel.setSenders(0)
        panel.setStreamInfo(String(localized: "group_live_video_streams_empty"))
        panel.setGroupName("Trip to Elbrus")
        panel.layoutIfNeeded()
        verifyView(panel)
    }

    /// A made-up frame: a ground with a white ring in its middle, so its shape shows.
    private func picture(_ size: CGSize, color: UIColor) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            color.setFill()
            context.fill(CGRect(origin: .zero, size: size))
            let side = min(size.width, size.height) * 0.6
            let ring = CGRect(x: (size.width - side) / 2, y: (size.height - side) / 2, width: side, height: side)
            UIColor.white.setStroke()
            let path = UIBezierPath(ovalIn: ring)
            path.lineWidth = side / 30
            path.stroke()
        }
    }
}

/// KHANDAQ (task 23): a pan that reports the drag a test plays through it.
private final class ScriptedBoxPan: UIPanGestureRecognizer {
    var scriptedState: UIGestureRecognizer.State = .possible
    var scriptedTranslation: CGPoint = .zero
    var scriptedVelocity: CGPoint = .zero

    override var state: UIGestureRecognizer.State {
        get { return scriptedState }
        set { scriptedState = newValue }
    }

    override func translation(in view: UIView?) -> CGPoint {
        return scriptedTranslation
    }

    override func setTranslation(_ translation: CGPoint, in view: UIView?) {
        scriptedTranslation = translation
    }

    override func velocity(in view: UIView?) -> CGPoint {
        return scriptedVelocity
    }
}

/**
 KHANDAQ (task 23, 06.12.2026): your own picture on the real call screen, from a made-up camera (MadeUpCameraPreview: a
 picture of a person, yellow over the head, shown the way AVFoundation shows a camera). The owner's upright iPhone showed
 it in a box on its side; back from the background, the picture lay on its side in an upright box at the top left. The
 screen turns the preview by how it stands itself, whatever turned it before (objcTox turned it by the phone), takes the
 box's shape from that turn, and keeps the box in its corner when the system takes a drag. With KHANDAQ_CALL_SHOTS_DIR
 set the screens are written there as PNG too. No camera, no microphone, no call.
 */
class CallSelfViewScreenTest: SnapshotBaseTest {
    private var windows: [UIWindow] = []
    private let uprightPhone = CGSize(width: 393, height: 852)
    private let uprightInsets = UIEdgeInsets(top: 59, left: 0, bottom: 34, right: 0)

    override func tearDown() {
        windows.forEach {
            $0.isHidden = true
            $0.rootViewController = nil
        }
        windows = []
        super.tearDown()
    }

    /// Screenshot 1: an upright phone whose preview was turned on its side (by the phone's own orientation).
    func testAnUprightScreenShowsYouUprightInAnUprightBox() {
        let camera = MadeUpCameraPreview(sensor: CGSize(width: 640, height: 480), angle: 0)
        let (controller, image) = render(camera: camera, size: uprightPhone, insets: uprightInsets)
        XCTAssertEqual(camera.shownRotationAngle, 90, "the preview was left as the phone turned it")
        guard let box = ownBox(controller) else {
            return XCTFail("no box")
        }
        XCTAssertEqual(box.frame.size, CGSize(width: 97, height: 129), "the box is not upright 3:4")
        // C07: bottom trailing in the video card, 16 in from its edges; the card 10 in from the screen and 20
        // above the row.
        XCTAssertEqual(box.frame.maxX, 367, accuracy: 0.5)
        XCTAssertEqual(box.frame.maxY, rowFrame(controller).minY - 36, accuracy: 0.5)
        assertUpright(image, box: box.frame)
        save(image, name: "self-view-upright")
        FBSnapshotVerifyView(controller.view, identifier: "upright")
    }

    /// Screenshot 2: the swipe home that took the app to the background began on the box, the person had put the box
    /// in a corner, and in the background something turned the preview again.
    func testBackFromTheBackgroundYouStayUprightWhereYouLeftTheBox() {
        let camera = MadeUpCameraPreview(sensor: CGSize(width: 640, height: 480), angle: 90)
        let (controller, _) = render(camera: camera, size: uprightPhone, insets: uprightInsets)
        guard let box = ownBox(controller) else {
            return XCTFail("no box")
        }
        // The controls hidden, the box stands just over the home indicator; the swipe home starts on it, and the
        // system takes the touch: the drag is cancelled at the speed of the swipe, upwards.
        controller.tapOnView()
        controller.view.layoutIfNeeded()
        let bottomRight = box.frame
        XCTAssertEqual(bottomRight, CGRect(x: 275, y: 666, width: 102, height: 136))
        play(on: box, of: controller, [(.began, .zero, .zero), (.changed, CGPoint(x: -10, y: -150), .zero),
                                       (.cancelled, .zero, CGPoint(x: -300, y: -3200))])
        controller.view.layoutIfNeeded()
        XCTAssertEqual(box.frame, bottomRight, "the swipe home threw the box to another corner")

        // The controls back, the person throws the box to the top left.
        controller.tapOnView()
        controller.view.layoutIfNeeded()
        play(on: box, of: controller, [(.began, .zero, .zero), (.changed, CGPoint(x: -200, y: -300), .zero),
                                       (.ended, .zero, CGPoint(x: -900, y: -1800))])
        controller.view.layoutIfNeeded()
        let topLeft = box.frame
        XCTAssertEqual(topLeft.origin.x, 26, accuracy: 0.5, "the throw did not take the box to the left")
        XCTAssertLessThan(topLeft.midY, uprightPhone.height / 2, "the throw did not take the box to the top")

        // In the background objcTox turned the preview by the phone; the app comes back.
        camera.turnedElsewhere(to: 0)
        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        controller.view.layoutIfNeeded()
        XCTAssertEqual(camera.shownRotationAngle, 90, "the preview stayed on its side after the background")
        XCTAssertEqual(box.frame, topLeft, "the box left the corner it was put in")
        let image = snapshot(controller)
        assertUpright(image, box: box.frame)
        save(image, name: "self-view-after-background")
        FBSnapshotVerifyView(controller.view, identifier: "after-background")
    }

    /// A screen on its side (an iPad, a phone in a landscape screen): the preview turns with it and the box lies down.
    func testAScreenOnItsSideShowsYouUprightInABoxOnItsSide() {
        let camera = MadeUpCameraPreview(sensor: CGSize(width: 640, height: 480), angle: 90)
        camera.heldAngle = 0
        let (controller, image) = render(camera: camera, size: CGSize(width: 852, height: 393),
                                         insets: UIEdgeInsets(top: 0, left: 59, bottom: 21, right: 59))
        XCTAssertEqual(camera.shownRotationAngle, 0)
        // C07: the card's short side is short on a phone on its side; the box keeps its least short side.
        XCTAssertEqual(ownBox(controller)?.frame.size, CGSize(width: 117, height: 88))
        assertUpright(image, box: ownBox(controller)?.frame)
        save(image, name: "self-view-landscape")
    }

    /// Turned while the call is on: once the screen stands, the preview and the box stand with it.
    func testTurningTheScreenTurnsThePreviewAndTheBox() {
        let camera = MadeUpCameraPreview(sensor: CGSize(width: 1280, height: 720), angle: 90)
        let (controller, _) = render(camera: camera, size: uprightPhone, insets: uprightInsets)
        XCTAssertEqual(ownBox(controller)?.frame.size, CGSize(width: 97, height: 172))
        camera.heldAngle = 0
        windows.last?.frame = CGRect(x: 0, y: 0, width: 852, height: 393)
        controller.view.frame = CGRect(x: 0, y: 0, width: 852, height: 393)
        controller.view.layoutIfNeeded()
        XCTAssertEqual(camera.shownRotationAngle, 0)
        // C07: on its side, from the video card, whose height the insets of the window decide.
        let lying = ownBox(controller)?.frame.size ?? .zero
        XCTAssertGreaterThan(lying.width, lying.height)
        XCTAssertEqual(lying, boxSize(controller, frame: CGSize(width: 1280, height: 720)))
        // Upright again.
        camera.heldAngle = 90
        windows.last?.frame = CGRect(origin: .zero, size: uprightPhone)
        controller.view.frame = CGRect(origin: .zero, size: uprightPhone)
        controller.view.layoutIfNeeded()
        XCTAssertEqual(camera.shownRotationAngle, 90)
        XCTAssertEqual(ownBox(controller)?.frame.size, CGSize(width: 97, height: 172))
        // Each turn asked once, only when the screen stood otherwise.
        XCTAssertEqual(camera.turnsAsked, [0, 90])
    }

    /// C07: the box your camera takes on the video card: its size from the card, inside it 16 in.
    private func boxSize(_ controller: CallActiveController, frame: CGSize) -> CGSize {
        let card = controller.videoCard ?? controller.view.bounds
        return AirCallStage.fitInside(AirCallStage.ownSize(frame: frame, stage: card.size), room: card.insetBy(dx: 16, dy: 16).size)
    }

    // MARK: - Rendering

    private func render(camera: MadeUpCameraPreview, size: CGSize, insets: UIEdgeInsets) -> (CallActiveController, UIImage) {
        let controller = CallActiveController(theme: theme, callerName: "Amina Karimova")
        controller.link = .relay
        controller.state = .active(duration: 252)
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = .dark
        window.rootViewController = controller
        window.isHidden = false
        windows.append(window)
        controller.view.frame = window.bounds
        for _ in 0..<2 {
            controller.view.layoutIfNeeded()
            let actual = controller.view.safeAreaInsets
            let extra = controller.additionalSafeAreaInsets
            controller.additionalSafeAreaInsets = UIEdgeInsets(top: extra.top + insets.top - actual.top,
                                                               left: extra.left + insets.left - actual.left,
                                                               bottom: extra.bottom + insets.bottom - actual.bottom,
                                                               right: extra.right + insets.right - actual.right)
        }
        controller.view.layoutIfNeeded()
        let remoteSize = size.width > size.height ? CGSize(width: 1280, height: 720) : CGSize(width: 720, height: 1280)
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        let remote = UIImageView(image: UIGraphicsImageRenderer(size: remoteSize, format: format).image { context in
            UIColor(red: 0.1, green: 0.42, blue: 0.47, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: remoteSize))
        })
        controller.outgoingVideo = true
        controller.videoFeed = remote
        controller.videoPreviewLayer = camera
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        return (controller, snapshot(controller))
    }

    private func snapshot(_ controller: CallActiveController) -> UIImage {
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 2
        format.opaque = true
        return UIGraphicsImageRenderer(bounds: controller.view.bounds, format: format).image { context in
            controller.view.layer.render(in: context.cgContext)
        }
    }

    private func ownBox(_ controller: CallActiveController) -> UIView? {
        return controller.view.firstSubview(withIdentifier: "air.call.video.own")
    }

    private func rowFrame(_ controller: CallActiveController) -> CGRect {
        let controls = ["air.call.mic", "air.call.speaker", "air.call.camera", "air.call.end"].compactMap {
            controller.view.firstSubview(withIdentifier: $0)?.superview
        }
        return controls.reduce(CGRect.null) { $0.union($1.convert($1.bounds, to: controller.view)) }
    }

    /// Plays a drag on the box: each step a state, the finger's move since the last step and the speed.
    private func play(on box: UIView, of controller: CallActiveController,
                      _ steps: [(UIGestureRecognizer.State, CGPoint, CGPoint)]) {
        let pan = ScriptedBoxPan(target: nil, action: nil)
        box.addGestureRecognizer(pan)
        defer {
            box.removeGestureRecognizer(pan)
        }
        for (state, translation, velocity) in steps {
            pan.scriptedState = state
            pan.scriptedTranslation = translation
            pan.scriptedVelocity = velocity
            controller.boxPanned(pan)
        }
    }

    /// The person stands upright in the box: yellow over the head near its top, blue near its bottom.
    private func assertUpright(_ image: UIImage, box: CGRect?, file: StaticString = #file, line: UInt = #line) {
        guard let box = box, let cg = image.cgImage else {
            return XCTFail("no box or no picture", file: file, line: line)
        }
        let scale = CGFloat(cg.width) / image.size.width
        let top = pixel(cg, at: CGPoint(x: box.midX * scale, y: (box.minY + box.height * 0.06) * scale))
        let bottom = pixel(cg, at: CGPoint(x: box.midX * scale, y: (box.maxY - box.height * 0.06) * scale))
        XCTAssertTrue(top.red > 200 && top.green > 200 && top.blue < 80, "no yellow over the head: \(top)", file: file, line: line)
        XCTAssertTrue(bottom.blue > 200 && bottom.red < 80, "no blue under the shoulders: \(bottom)", file: file, line: line)
    }

    private func pixel(_ image: CGImage, at point: CGPoint) -> (red: Int, green: Int, blue: Int) {
        var data = [UInt8](repeating: 0, count: 4)
        let space = CGColorSpaceCreateDeviceRGB()
        let info = CGImageAlphaInfo.premultipliedLast.rawValue
        guard let context = CGContext(data: &data, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
                                      bitmapInfo: info) else {
            return (0, 0, 0)
        }
        context.draw(image, in: CGRect(x: -point.x.rounded(.down), y: point.y.rounded(.down) - CGFloat(image.height) + 1,
                                       width: CGFloat(image.width), height: CGFloat(image.height)))
        return (Int(data[0]), Int(data[1]), Int(data[2]))
    }

    private func save(_ image: UIImage, name: String) {
        guard let directory = ProcessInfo.processInfo.environment["KHANDAQ_CALL_SHOTS_DIR"], !directory.isEmpty else {
            return
        }
        let url = URL(fileURLWithPath: directory, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true, attributes: nil)
        if let data = UIImagePNGRepresentation(image) {
            XCTAssertNoThrow(try data.write(to: url.appendingPathComponent("\(name).png")))
        }
    }
}

private extension UIView {
    func visibleLabels() -> [UILabel] {
        guard !isHidden, alpha > 0.01 else {
            return []
        }
        var labels = subviews.flatMap { $0.visibleLabels() }
        if let label = self as? UILabel {
            labels.append(label)
        }
        return labels
    }
}

private extension UIView {
    func descendants<T: UIView>(of type: T.Type) -> [T] {
        return subviews.flatMap { view -> [T] in
            return ((view as? T).map { [$0] } ?? []) + view.descendants(of: type)
        }
    }

    func firstSubview(withIdentifier identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for view in subviews {
            if let found = view.firstSubview(withIdentifier: identifier) {
                return found
            }
        }
        return nil
    }
}
