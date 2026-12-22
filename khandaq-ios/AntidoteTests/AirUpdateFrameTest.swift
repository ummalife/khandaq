// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (accessibility, task 38): the buttons of the window of a new version and of the required screen stay in sight
 at any size of the text (docs/UPDATES.md section 8). In the rooms the probe of 22.12.2026 measured (the card at half
 height on a small phone, the required screen on a phone on its side, the largest sizes) every button the screen shows
 is whole in what it shows before any scroll, and at the accessibility sizes the card opens at full height. A card
 whose buttons would take more than half of it scrolls as one column. The size of the text is the trait of the
 presented screen (iOS 17's trait overrides), the phone the simulator's own.
 */
final class AirUpdateFrameTest: XCTestCase {
    private var windows: [UIWindow] = []

    private static let notes = ["en": "Calls connect faster.\nAlbums of up to 20 photos.\nFixes for file transfers."]
    private static let detail = ["en": "A crafted message could stop the app. Version 1.4.35 fixes it."]
    private static let phone = CGSize(width: 402, height: 874)
    private static let smallPhone = CGSize(width: 375, height: 667)

    override func setUpWithError() throws {
        try super.setUpWithError()
        guard #available(iOS 17.0, *) else {
            throw XCTSkip("trait overrides came with iOS 17")
        }
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false, completion: nil)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        spin(0.1)
        super.tearDown()
    }

    func testOnASmallPhoneUpdateAndLaterAreInSightOfTheCardAtHalfHeight() throws {
        let card = try showCard(in: AirUpdateFrameTest.smallPhone, category: .large, busy: false)
        XCTAssertNotEqual(card.navigationController?.sheetPresentationController?.selectedDetentIdentifier, .large)
        assertInSight(card.updateButton, of: card)
        assertInSight(card.laterButton, of: card)
    }

    func testAtTheAccessibilitySizesTheCardOpensAtFullHeightWithItsButtonsInSight() throws {
        let sizes: [UIContentSizeCategory] = [.accessibilityMedium, .accessibilityExtraLarge,
                                              .accessibilityExtraExtraExtraLarge]
        for category in sizes {
            let card = try showCard(in: AirUpdateFrameTest.phone, category: category, busy: false)
            XCTAssertEqual(card.navigationController?.sheetPresentationController?.selectedDetentIdentifier, .large,
                           category.rawValue)
            assertInSight(card.updateButton, of: card, category.rawValue)
            assertInSight(card.laterButton, of: card, category.rawValue)
            closeAll()
        }
    }

    func testAtTheDefaultSizeTheCardOpensAtHalfHeightWithItsButtonsInSight() throws {
        let card = try showCard(in: AirUpdateFrameTest.phone, category: .large, busy: true)
        XCTAssertNotEqual(card.navigationController?.sheetPresentationController?.selectedDetentIdentifier, .large)
        assertInSight(card.updateButton, of: card)
        assertInSight(card.laterButton, of: card)
    }

    /// The foot of Update, the line of a call and Later would take more than half of the card: all of it scrolls.
    func testABusyCardAtHalfHeightOnASmallPhoneScrollsAsOneColumn() throws {
        let card = try showCard(in: AirUpdateFrameTest.smallPhone, category: .large, busy: true)
        XCTAssertFalse(card.busyNote.isHidden)
        XCTAssertTrue(card.laterButton.isDescendant(of: card.scroll), "Later is reached by the scroll")
        XCTAssertTrue(card.updateButton.isDescendant(of: card.scroll))
    }

    func testTheRequiredScreenOnItsSideKeepsUpdateInSight() throws {
        // On its side the window stands clear of the screen's edges, and the screen takes the insets of the phone on
        // its side: the island's side and the home bar.
        let side = UIEdgeInsets(top: 0, left: 62, bottom: 21, right: 62)
        for category in [UIContentSizeCategory.large, .accessibilityExtraLarge] {
            let screen = try showRequired(in: CGRect(x: 0, y: 200, width: 874, height: 402), insets: side,
                                          category: category)
            assertInSight(screen.updateButton, of: screen, category.rawValue)
            closeAll()
        }
    }

    func testTheRequiredScreenUprightKeepsUpdateInSightAtTheLargestSize() throws {
        let screen = try showRequired(in: CGRect(origin: .zero, size: AirUpdateFrameTest.phone), insets: .zero,
                                      category: .accessibilityExtraExtraExtraLarge)
        assertInSight(screen.updateButton, of: screen)
    }

    // MARK: - Helpers

    /// The window of an offer over a screen of its own, as UpdateFlow.present shows it.
    private func showCard(in size: CGSize, category: UIContentSizeCategory,
                          busy: Bool) throws -> AirUpdateWindowController {
        let window = try makeWindow(CGRect(origin: .zero, size: size))
        let host = UIViewController()
        window.rootViewController = host
        settle(window)
        let prompt = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.regular)
        let card = AirUpdateWindowController(words: words(prompt))
        card.isBusy = {
            return busy
        }
        let navigation = PortraitNavigationController(rootViewController: card)
        navigation.modalPresentationStyle = .formSheet
        if let sheet = navigation.sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        if #available(iOS 17.0, *) {
            navigation.traitOverrides.preferredContentSizeCategory = category
        }
        host.present(navigation, animated: false, completion: nil)
        waitUntil("the card is up") {
            card.view.window != nil && !navigation.isBeingPresented
        }
        spin(0.8)
        settle(window)
        return card
    }

    /// The required screen over a screen of its own, as UpdateFlow.presentRequired shows it.
    private func showRequired(in frame: CGRect, insets: UIEdgeInsets,
                              category: UIContentSizeCategory) throws -> AirUpdateRequiredController {
        let window = try makeWindow(frame)
        let host = UIViewController()
        window.rootViewController = host
        settle(window)
        let required = UpdateDecision(.required, "required", reason: "security")
        let screen = AirUpdateRequiredController(words: words(required))
        screen.isBusy = {
            return false
        }
        screen.additionalSafeAreaInsets = insets
        if #available(iOS 17.0, *) {
            screen.traitOverrides.preferredContentSizeCategory = category
        }
        host.present(screen, animated: false, completion: nil)
        waitUntil("the required screen is up") {
            screen.view.window != nil && !screen.isBeingPresented
        }
        settle(window)
        return screen
    }

    /// The whole of `button` is on the screen before any scroll: in what the screen shows of itself, inside its safe
    /// area, and, while it stands in the scroll, inside the room the scroll shows; and it is as tall as its words make
    /// it, not stretched over the room.
    private func assertInSight(_ button: UIView, of screen: AirScrollController, _ what: String = "",
                               file: StaticString = #filePath, line: UInt = #line) {
        guard let window = screen.view.window else {
            XCTFail("the screen is in no window " + what, file: file, line: line)
            return
        }
        window.layoutIfNeeded()
        XCTAssertFalse(button.isHidden, what, file: file, line: line)
        let frame = button.convert(button.bounds, to: window)
        let outer: UIView = screen.navigationController?.view ?? screen.view
        var room = outer.convert(outer.bounds, to: window).intersection(window.bounds)
        room = room.intersection(screen.view.convert(UIEdgeInsetsInsetRect(screen.view.bounds,
                                                                           screen.view.safeAreaInsets), to: window))
        if button.isDescendant(of: screen.scroll) {
            let scroll = screen.scroll
            room = room.intersection(scroll.convert(UIEdgeInsetsInsetRect(scroll.bounds, scroll.adjustedContentInset),
                                                    to: window))
        }
        XCTAssertTrue(room.insetBy(dx: -0.5, dy: -0.5).contains(frame), "\(what) \(frame) is not whole in \(room)",
                      file: file, line: line)
        let natural = button.systemLayoutSizeFitting(CGSize(width: button.bounds.width,
                                                            height: UILayoutFittingCompressedSize.height),
                                                     withHorizontalFittingPriority: .required,
                                                     verticalFittingPriority: .fittingSizeLevel).height
        XCTAssertLessThanOrEqual(frame.height, natural + 0.5, "\(what) stretched", file: file, line: line)
    }

    private func words(_ decision: UpdateDecision) -> AirUpdateWords {
        var entry = UpdateEntry()
        entry.axis = [143040]
        entry.version = "1.4.35"
        entry.released = "2026-12-03"
        entry.kind = decision.kind ?? UpdatePolicy.important
        entry.rollout = 100
        entry.remindHours = 72
        entry.notes = AirUpdateFrameTest.notes
        entry.notesUrl = "https://khandaq.org/"
        if decision.action == .required {
            entry.minimum = UpdateMinimum(axis: [143040], reason: "security", detail: AirUpdateFrameTest.detail)
        }
        return AirUpdateWords(entry: entry, decision: decision, shortVersion: "1.4.34", running: "143031",
                              language: "en")
    }

    /// A window in the app's scene: a window of no scene never shows, and nothing is presented over it.
    private func makeWindow(_ frame: CGRect) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = AirWindow(windowScene: scene)
        window.frame = frame
        window.isHidden = false
        windows.append(window)
        return window
    }

    private func closeAll() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false, completion: nil)
        }
        spin(0.1)
        for window in windows {
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
    }

    private func settle(_ window: UIWindow) {
        window.setNeedsLayout()
        window.layoutIfNeeded()
        spin(0.05)
        window.layoutIfNeeded()
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    private func waitUntil(_ what: String, _ condition: () -> Bool) {
        let bound = Date().addingTimeInterval(10)
        while !condition(), Date() < bound {
            spin(0.02)
        }
        XCTAssertTrue(condition(), what)
    }
}

// MARK: - The rule of the foot (AirUpdateFoot)

/// Where AirUpdateFoot puts the buttons, by its numbers and as the room of a screen changes.
final class AirUpdateFootRuleTest: XCTestCase {
    func testTheFootComesOnlyWhenTheColumnDoesNotFitAndTakesAtMostHalfOfTheHeight() {
        // The card at half height on a small phone: 333 high, no safe area (the probe of 22.12.2026).
        XCTAssertFalse(AirUpdateFoot.standsInFoot(column: 300, foot: 133, height: 333, top: 0, bottom: 0), "it fits")
        XCTAssertFalse(AirUpdateFoot.standsInFoot(column: 333, foot: 133, height: 333, top: 0, bottom: 0),
                       "it fits to the end of its buttons")
        XCTAssertTrue(AirUpdateFoot.standsInFoot(column: 374, foot: 133, height: 333, top: 0, bottom: 0))
        XCTAssertTrue(AirUpdateFoot.standsInFoot(column: 374, foot: 166.5, height: 333, top: 0, bottom: 0), "half")
        XCTAssertFalse(AirUpdateFoot.standsInFoot(column: 421, foot: 180, height: 333, top: 0, bottom: 0),
                       "more than half: everything scrolls")
        // The required screen upright under the island, over the home bar: the room is 778 high, the half 406.
        XCTAssertFalse(AirUpdateFoot.standsInFoot(column: 778, foot: 120, height: 874, top: 62, bottom: 34))
        XCTAssertTrue(AirUpdateFoot.standsInFoot(column: 1077, foot: 120, height: 874, top: 62, bottom: 34))
        XCTAssertTrue(AirUpdateFoot.standsInFoot(column: 1077, foot: 406, height: 874, top: 62, bottom: 34))
        XCTAssertFalse(AirUpdateFoot.standsInFoot(column: 1077, foot: 407, height: 874, top: 62, bottom: 34))
    }

    func testTheButtonsGoToTheFootAndBackAsTheRoomChanges() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = AirWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 402, height: 874)
        window.isHidden = false
        defer {
            window.rootViewController = nil
            window.isHidden = true
        }
        var entry = UpdateEntry()
        entry.axis = [143040]
        entry.version = "1.4.35"
        entry.kind = UpdatePolicy.regular
        // Notes of eight lines: the column, about 500 high, fits a phone and not a room of 400.
        entry.notes = ["en": "Calls connect faster.\nAlbums of up to 20 photos.\nFixes for file transfers.\n"
                           + "Voice messages keep their place.\nThe list of chats opens sooner.\n"
                           + "Group calls hold more people.\nA reply shows the photo it answers.\n"
                           + "Searching a chat finds words in files."]
        let decision = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.regular)
        let card = AirUpdateWindowController(words: AirUpdateWords(entry: entry, decision: decision,
                                                                   shortVersion: "1.4.34", running: "143031",
                                                                   language: "en"))
        card.isBusy = {
            return false
        }
        window.rootViewController = card
        window.layoutIfNeeded()
        XCTAssertFalse(card.foot.inFoot, "the whole column fits a phone")
        XCTAssertTrue(card.foot.section.superview === card.column)
        XCTAssertNil(card.foot.bar.superview)
        XCTAssertLessThanOrEqual(card.scroll.contentSize.height, card.scroll.frame.height
                                 - card.scroll.adjustedContentInset.top - card.scroll.adjustedContentInset.bottom + 0.5)

        // 500 high: the column does not fit the room under the island, the foot (Update and Later, about 150 with
        // its margins and the home bar) takes less than half.
        window.frame = CGRect(x: 0, y: 0, width: 402, height: 500)
        window.layoutIfNeeded()
        XCTAssertTrue(card.foot.inFoot, "a room of 500 does not hold it")
        XCTAssertTrue(card.foot.section.superview === card.foot.bar)
        XCTAssertLessThan(card.foot.bar.frame.height, card.view.bounds.height / 2,
                          "the foot stays as low as its buttons")
        XCTAssertFalse(card.column.arrangedSubviews.contains(card.foot.section))
        let views = card.view.subviews
        XCTAssertLessThan(try XCTUnwrap(views.firstIndex(of: card.scroll)),
                          try XCTUnwrap(views.firstIndex(of: card.foot.bar)), "the words come before the buttons")
        XCTAssertEqual(card.scroll.frame.maxY, card.foot.bar.frame.minY, accuracy: 0.5, "the words scroll above it")
        XCTAssertEqual(card.foot.bar.frame.maxY, card.view.bounds.maxY, accuracy: 0.5)

        window.frame = CGRect(x: 0, y: 0, width: 402, height: 874)
        window.layoutIfNeeded()
        XCTAssertFalse(card.foot.inFoot, "back in the column")
        XCTAssertTrue(card.column.arrangedSubviews.last === card.foot.section)
        XCTAssertNil(card.foot.bar.superview)
        XCTAssertEqual(card.scroll.frame.maxY, card.view.bounds.maxY, accuracy: 0.5)
    }
}
