// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 15): the window of a new version and the required screen (docs/UPDATES.md section 8), light, dark and
 right to left: a regular version with what is new and More on khandaq.org; an important one in the dark while a call
 holds Update; the required screen with its reason and detail, and in the dark after an Update that failed, with
 Continue for now; the window in Arabic.
 */
final class AirUpdateSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?

    private static let notes = [
        "en": "Calls connect faster.\nAlbums of up to 20 photos.\nFixes for file transfers.",
        "ru": "Звонки соединяются быстрее.\nАльбомы до 20 фото.\nИсправления передачи файлов.",
        "ar": "تتصل المكالمات بشكل أسرع.\nألبومات حتى 20 صورة.\nإصلاحات لنقل الملفات.",
        "zh-Hans": "通话连接更快。\n相册最多 20 张照片。\n修复文件传输问题。",
    ]
    private static let detail = [
        "en": "A crafted message could stop the app. Version 1.4.35 fixes it.",
        "ru": "Специально составленное сообщение могло остановить приложение. Версия 1.4.35 это исправляет.",
        "ar": "كانت رسالة مُعدّة خصيصًا قادرة على إيقاف التطبيق. يُصلح الإصدار 1.4.35 ذلك.",
        "zh-Hans": "特制的消息可能导致应用停止运行。1.4.35 版本已修复此问题。",
    ]
    private static let prompt = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.regular)
    private static let required = UpdateDecision(.required, "required", reason: "security")

    override func tearDown() {
        window?.isHidden = true
        window = nil
        // The reference images are English (SnapshotBaseTest).
        if let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) {
            Bundle.setLanguageBundle(english)
        }
        super.tearDown()
    }

    func testTheWindowOfANewVersion() {
        let controller = AirUpdateWindowController(words: words(AirUpdateSnapshotTest.prompt))
        controller.isBusy = {
            return false
        }
        host(controller, style: .light)
        XCTAssertTrue(controller.updateButton.isEnabled)
        verifyView(controller.view)
    }

    func testAnImportantVersionInTheDarkWhileACallHoldsUpdate() {
        let important = UpdateDecision(.prompt, "prompt", kind: UpdatePolicy.important)
        let controller = AirUpdateWindowController(words: words(important))
        controller.isBusy = {
            return true
        }
        host(controller, style: .dark)
        XCTAssertFalse(controller.updateButton.isEnabled)
        XCTAssertFalse(controller.busyNote.isHidden)
        FBSnapshotVerifyView(controller.view, identifier: "dark-busy")
    }

    func testTheRequiredScreen() {
        let controller = AirUpdateRequiredController(words: words(AirUpdateSnapshotTest.required))
        controller.isBusy = {
            return false
        }
        host(controller, style: .light)
        XCTAssertTrue(controller.continueButton.isHidden)
        verifyView(controller.view)
    }

    func testTheRequiredScreenInTheDarkAfterAnUpdateThatFailed() {
        let controller = AirUpdateRequiredController(words: words(AirUpdateSnapshotTest.required))
        controller.isBusy = {
            return false
        }
        controller.onUpdate = { failed in
            failed(UpdateFlow.appStoreName)
        }
        host(controller, style: .dark)
        controller.updateButton.sendActions(for: .touchUpInside)
        settle(controller.view)
        XCTAssertFalse(controller.continueButton.isHidden)
        FBSnapshotVerifyView(controller.view, identifier: "dark-failed")
    }

    // Not throwing: the reference image is named by the test's selector, and a throwing test's has a colon.
    func testTheWindowInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        Bundle.setLanguageBundle(arabic)
        let controller = AirUpdateWindowController(words: words(AirUpdateSnapshotTest.prompt, language: "ar"))
        controller.isBusy = {
            return false
        }
        controller.loadViewIfNeeded()
        controller.view.forceRightToLeft()
        host(controller, style: .light)
        FBSnapshotVerifyView(controller.view, identifier: "arabic")
    }

    // MARK: - Helpers

    private func words(_ decision: UpdateDecision, language: String = "en") -> AirUpdateWords {
        var entry = UpdateEntry()
        entry.axis = [143040]
        entry.version = "1.4.35"
        entry.released = "2026-12-03"
        entry.kind = decision.kind ?? UpdatePolicy.important
        entry.rollout = 100
        entry.remindHours = 72
        entry.notes = AirUpdateSnapshotTest.notes
        entry.notesUrl = "https://khandaq.org/"
        if decision.action == .required {
            entry.minimum = UpdateMinimum(axis: [143040], reason: "security", detail: AirUpdateSnapshotTest.detail)
        }
        return AirUpdateWords(entry: entry, decision: decision, shortVersion: "1.4.34", running: "143031",
                              language: language)
    }

    /// In a window of its own, the size of a phone, so the theme reaches every view as it does in the app.
    private func host(_ controller: UIViewController, style: UIUserInterfaceStyle) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 760))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        settle(controller.view)
        self.window = window
    }

    /// A label that wraps settles on the second pass, as it does in the app on the next frame.
    private func settle(_ view: UIView) {
        view.setNeedsLayout()
        view.layoutIfNeeded()
        view.layoutIfNeeded()
    }
}
