// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

class SnapshotBaseTest: FBSnapshotTestCase {
    var theme: Theme!

    var image: UIImage {
        get {
            let bundle = Bundle(for: type(of: self))
            return UIImage(named: "icon", in:bundle, compatibleWith: nil)!
        }
    }

    override func setUp() {
        super.setUp()
        TestRunTrail.shared.start()

        // Reference images belong in the repository next to this file, not inside the built test
        // bundle — that default is why every snapshot test failed with "reference image not found".
        // Derived from #file so it holds no matter how the tests are launched (scheme environment
        // variables do not reach the test process when the scheme reuses the launch action's).
        let referenceDir = URL(fileURLWithPath: #file)
                .deletingLastPathComponent()
                .appendingPathComponent("ReferenceImages")
                .path
        setenv("FB_REFERENCE_IMAGE_DIR", referenceDir, 1)

        // Re-record after a deliberate visual change: FB_RECORD_MODE=1 in the scheme's test action.
        recordMode = (ProcessInfo.processInfo.environment["FB_RECORD_MODE"] == "1")

        // The reference images are English. Without pinning the language the snapshots render in
        // whatever the machine/simulator happens to be set to (a QA pass left this one on ru/ar) and
        // every text-bearing cell "differs from the reference" for no reason at all.
        // Only the string lookup is pinned — AppLanguage.set() would also force a layout direction on
        // UIView.appearance(), which is exactly what verifyView() flips per snapshot.
        if let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) {
            Bundle.setLanguageBundle(english)
        }


        let filepath = Bundle.main.path(forResource: "default-theme", ofType: "yaml")!
        let yamlString = try! NSString(contentsOfFile:filepath, encoding:String.Encoding.utf8.rawValue) as String

        theme = try! Theme(yamlString: yamlString)
    }

    /// KHANDAQ (iOS 27, 19.12.2026, main): the identifier of a picture of a navigation bar on this system. The bar of iOS 27
    /// is 54 points high (44 on iOS 26), its title lower and the actions of a conversation drawn on it, so its pictures
    /// are their own there, named for the system ("light-ios27", recorded on 27.2); those of iOS 26 keep their names.
    func perSystem(_ identifier: String) -> String {
        if #available(iOS 27.0, *) {
            return identifier + "-ios27"
        }
        return identifier
    }

    func verifyView(_ view: UIView) {
        FBSnapshotVerifyView(view, identifier: "normal")

        view.forceRightToLeft()
        FBSnapshotVerifyView(view, identifier: "right-to-left")
    }
}

/// KHANDAQ (TestFlight 143031): the classes whose tests ran in this process, in their order, from the first snapshot test
/// on. A test that fails on what an earlier test left behind (a keyboard still up) names the class that ran before it.
final class TestRunTrail: NSObject, XCTestObservation {
    static let shared = TestRunTrail()

    private var started = false
    private var classes: [String] = []

    func start() {
        guard !started else {
            return
        }
        started = true
        XCTestObservationCenter.shared.addTestObserver(self)
    }

    func testCaseDidFinish(_ testCase: XCTestCase) {
        let name = String(describing: type(of: testCase))
        if classes.last != name {
            classes.append(name)
        }
    }

    /// The class whose tests ran last before those of `testCase`, nil when the trail began after it.
    func classBefore(_ testCase: XCTestCase) -> String? {
        let name = String(describing: type(of: testCase))
        return classes.last { $0 != name }
    }
}

// KHANDAQ (calls stage, 26.11): not private, so the screenshots of the call stage mirror the whole
// screen the way an Arabic phone does.
extension UIView {
    /// The view and every view under it right to left as a phone in Arabic draws them: each view's
    /// semanticContentAttribute, as the in-app language turns them, and the direction of the traits, as the app gives
    /// its windows (AppLanguage.applyDirection): the window's when the view stands in a window of the test, the view's
    /// own otherwise. KHANDAQ (19.12.2026, main, the RTL audit): only the views were turned, so a picture from the right
    /// kept every glyph that mirrors (an arrow, a chevron, Reply) pointing as from the left, and the way back that
    /// pointed the wrong way on a phone in Arabic passed so.
    func forceRightToLeft() {
        turnEveryViewRightToLeft()
        if let window = window, window !== UIApplication.shared.delegate?.window ?? nil {
            AppLanguage.applyDirection(to: window, language: "ar")
        }
        else if #available(iOS 17.0, *) {
            traitOverrides.layoutDirection = .rightToLeft
        }
        if #available(iOS 17.0, *) {
            updateTraitsIfNeeded()
        }
    }

    private func turnEveryViewRightToLeft() {
        semanticContentAttribute = .forceRightToLeft
        for view in subviews {
            view.turnEveryViewRightToLeft()
        }
    }
}
