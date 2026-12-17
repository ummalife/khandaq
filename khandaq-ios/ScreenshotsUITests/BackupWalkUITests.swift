// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/// KHANDAQ (PRF-02, 12.12.2026): the walk of a backup in the simulator, by hand and recorded (a local tool, not run in
/// CI; skipped without KHANDAQ_WALK_BACKUP). The app runs a real profile, never the demo world: from the sign-in
/// screen, Move a profile hands over the backup (-kq-backup-import), a wrong password then the right one, what it holds,
/// a password of the restored profile's own, Restore, the notice; then Settings > Profile transfer > Export profile >
/// Make an encrypted backup, its password twice and Choose where to save, which the walk names (-kq-backup-export). Each
/// step is a screenshot in KHANDAQ_WALK_SHOTS. KHANDAQ_WALK_WRONG is a password that does not open the backup.
final class BackupWalkUITests: XCTestCase {
    private var shots = ""
    private var counter = 0
    private let app = XCUIApplication()

    private func shot(_ name: String) {
        counter += 1
        let path = String(format: "%@/%02d-%@.png", shots, counter, name)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: path))
    }

    private func element(_ identifier: String) -> XCUIElement {
        return app.descendants(matching: .any)[identifier].firstMatch
    }

    private func type(_ text: String, into identifier: String) {
        let field = app.secureTextFields[identifier].exists ? app.secureTextFields[identifier] : app.textFields[identifier]
        XCTAssertTrue(field.waitForExistence(timeout: 20), identifier)
        field.tap()
        if let value = field.value as? String, !value.isEmpty, !(field.placeholderValue == value) {
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: max(value.count, 40)))
        }
        field.typeText(text)
    }

    private func tapMain() {
        let main = app.buttons["air.step.main"]
        XCTAssertTrue(main.waitForExistence(timeout: 20))
        main.tap()
    }

    func testBackupWalk() throws {
        let env = ProcessInfo.processInfo.environment
        guard let backup = env["KHANDAQ_WALK_BACKUP"], let password = env["KHANDAQ_WALK_PASSWORD"],
              let out = env["KHANDAQ_WALK_OUT"] else {
            throw XCTSkip("the walk of a backup runs only when it is given one")
        }
        shots = env["KHANDAQ_WALK_SHOTS"] ?? NSTemporaryDirectory()
        try? FileManager.default.createDirectory(atPath: shots, withIntermediateDirectories: true)
        let wrong = env["KHANDAQ_WALK_WRONG"] ?? "Wrong 2026 word"
        let profilePassword = env["KHANDAQ_WALK_PROFILE_PASSWORD"] ?? "Restored 2026 here"
        let exportPassword = env["KHANDAQ_WALK_EXPORT_PASSWORD"] ?? "Export 2026 walk"
        // The real messenger (a backup is a real profile), as a UI test of it runs: the restored profile joins neither
        // Khandaq Community nor anything else by itself, and the local network stays off (UI_TESTING_REAL).
        app.launchArguments.append("UI_TESTING_REAL")
        app.launchArguments += ["-kq-backup-import", backup, "-kq-backup-export", out]
        // A question of the system (notifications) is answered so it stands in front of nothing.
        addUIInterruptionMonitor(withDescription: "system") { alert in
            alert.buttons.element(boundBy: 0).tap()
            return true
        }
        app.launch()

        // The sign-in screen, or the first screen when no profile is here: Move a profile.
        let move = element("air.signin.move").waitForExistence(timeout: 30) ? element("air.signin.move") : element("air.first.move")
        XCTAssertTrue(move.waitForExistence(timeout: 30), "no Move a profile")
        shot("start")
        move.tap()

        // The backup's password: a wrong one first (W20), then the right one.
        XCTAssertTrue(element("air.import.password.screen").waitForExistence(timeout: 30), "no password page")
        type(wrong, into: "air.import.password")
        tapMain()
        sleep(4)
        shot("wrong-password")
        type(password, into: "air.import.password")
        tapMain()

        // What it holds (W21, W22), then Restore.
        XCTAssertTrue(element("air.import.preview.screen").waitForExistence(timeout: 60), "no summary")
        shot("summary")
        tapMain()

        // The restored profile's own password, twice.
        XCTAssertTrue(element("air.first.password.screen").waitForExistence(timeout: 20), "no password of the profile")
        type(profilePassword, into: "air.first.password")
        type(profilePassword, into: "air.first.password.repeat")
        shot("profile-password")
        tapMain()
        sleep(2)
        shot("restoring")

        // The profile opens; the notice says what came (W26, W27).
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 120), "no notice after the restore")
        shot("restored")
        alert.buttons.firstMatch.tap()
        XCTAssertTrue(app.textFields["air.command"].waitForExistence(timeout: 30), "no Air screen")
        sleep(2)
        shot("chats")

        // Export profile: the backup first, the .tox file under it (W1 to W4).
        // KHANDAQ (redesign v2, the tabs): Settings is a tab; the gear of the Air screen is hidden while its command
        // line holds the focus, as it does when a profile first opens.
        // The keyboard of the command line stands over the bar of the tabs: the command line is left first.
        app.leaveCommandLine()
        let settingsTab = app.tabBars.buttons["air.tab.settings"]
        XCTAssertTrue(settingsTab.waitForExistence(timeout: 20), "no tab Settings")
        settingsTab.tap()
        let transfer = element("settings.transfer")
        XCTAssertTrue(transfer.waitForExistence(timeout: 20), "no Profile transfer")
        transfer.tap()
        let export = element("settings.export")
        XCTAssertTrue(export.waitForExistence(timeout: 20), "no Export profile")
        export.tap()
        let sheet = app.sheets.firstMatch
        XCTAssertTrue(sheet.waitForExistence(timeout: 20), "no export sheet")
        shot("export-sheet")
        sheet.buttons.element(boundBy: 0).tap()

        // The sheet of a backup (W5 to W13): a password that breaks the rule, then a good one twice.
        XCTAssertTrue(element("air.backup.screen").waitForExistence(timeout: 30), "no backup sheet")
        shot("backup-sheet")
        type("short1", into: "air.backup.password")
        type("short1", into: "air.backup.repeat")
        shot("backup-rule")
        type(exportPassword, into: "air.backup.password")
        type(exportPassword, into: "air.backup.repeat")
        shot("backup-ready")
        tapMain()
        sleep(1)
        shot("backup-running")
        let made = expectation(for: NSPredicate { _, _ in FileManager.default.fileExists(atPath: out) }, evaluatedWith: nil)
        wait(for: [made], timeout: 180)
        sleep(1)
        shot("backup-made")
    }
}
