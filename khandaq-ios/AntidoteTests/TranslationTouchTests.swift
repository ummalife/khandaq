// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #112): Translate in the menu of a message shows the system's sheet on a clear screen over the
/// conversation. That screen stayed until SwiftUI told that the sheet went, a second or two after the sheet had left
/// the screen of a phone, and took every touch meanwhile: the log could not be scrolled.
final class TranslationTouchTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheConversationTakesTouchesUnderTheClearScreenOfTheTranslation() throws {
        try XCTSkipUnless(ChatMessageTranslation.isAvailable, "no system translation before iOS 17.4")
        let (screen, log) = try conversationOnScreen()
        let window = try XCTUnwrap(self.window)
        let point = CGPoint(x: window.bounds.midX, y: window.bounds.height * 0.25)
        let before = try hit(at: point)
        XCTAssertTrue(before.isDescendant(of: log),
                      "the log takes no touch before the translation: \(chain(of: before))")

        ChatMessageTranslation.present("Old is an experience.", from: screen)
        let cover = try XCTUnwrap(screen.presentedViewController, "no screen of the translation")
        XCTAssertTrue(cover is AirPartCover,
                      "the screen of the translation is taken for one that covers the conversation")
        XCTAssertEqual(cover.view.backgroundColor, .clear)

        // The clear screen in the window, its presentation over. It takes no touch itself, nor does the stage it
        // stands on: what is under it gets them. The system's sheet, while it is up, dims the conversation and takes
        // the touches there, as every sheet does, so the screen is asked itself.
        waitUntil("the screen of the translation is not up") { cover.view.window != nil && !cover.isBeingPresented }
        let taken = cover.view.hitTest(cover.view.convert(point, from: window), with: nil)
        XCTAssertNil(taken,
                     "the clear screen of the translation takes the touches: \(taken.map { chain(of: $0) } ?? "")")
        XCTAssertEqual(cover.presentationController?.containerView?.isUserInteractionEnabled, false,
                       "the stage of the clear screen takes the touches")

        // The system's sheet, where it comes up, takes the touches on it. Once it went, and its dim with it, the log
        // takes them again, whether the clear screen is still up or not.
        // Up and still: a sheet that is coming up is below where it stands, and its dim takes the touch there.
        waitUntil("", within: 3, required: false) {
            guard let sheet = cover.presentedViewController else {
                return false
            }
            return sheet.view.window != nil && !sheet.isBeingPresented
        }
        if let sheet = cover.presentedViewController, let sheetView = sheet.view, sheetView.window != nil {
            let inSheet = sheetView.convert(CGPoint(x: sheetView.bounds.midX, y: sheetView.bounds.midY), to: window)
            let onSheet = try hit(at: inSheet)
            XCTAssertTrue(onSheet.isDescendant(of: sheetView),
                          "the system's sheet takes no touch: \(chain(of: onSheet)); the sheet \(chain(of: sheetView))")
            sheet.dismiss(animated: false, completion: nil)
            waitUntil("the system's sheet did not go") { cover.presentedViewController == nil }
            let afterTheSheet = try hit(at: point)
            XCTAssertTrue(afterTheSheet.isDescendant(of: log),
                          "the log takes no touch once the sheet went: \(chain(of: afterTheSheet))")
        }
    }

    /// Lets the main loop run until `condition` holds; `within` only bounds a state that never comes.
    private func waitUntil(_ what: String, within seconds: TimeInterval = 10, required: Bool = true,
                           _ condition: () -> Bool) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            settle(for: 0.05)
        }
        if required {
            XCTAssertTrue(condition(), what)
        }
    }

    /// A screen with a log over the whole of it, at the root of a window of the app's scene.
    private func conversationOnScreen() throws -> (UIViewController, UITableView) {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let screen = UIViewController()
        let log = UITableView(frame: window.bounds, style: .plain)
        log.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        screen.view.addSubview(log)
        window.rootViewController = screen
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        return (screen, log)
    }

    /// The view a touch went to and the views it stands in, to say what took it.
    private func chain(of view: UIView) -> String {
        var names: [String] = []
        var current: UIView? = view
        while let one = current, names.count < 6 {
            names.append(String(describing: type(of: one)) + (one.isUserInteractionEnabled ? "" : " (no touch)"))
            current = one.superview
        }
        return names.joined(separator: " < ")
    }

    private func hit(at point: CGPoint) throws -> UIView {
        let window = try XCTUnwrap(self.window)
        return try XCTUnwrap(window.hitTest(point, with: nil), "nothing takes a touch at \(point)")
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}
