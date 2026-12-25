// Smoke test: real OCTManager, create profile, public group, send message.

import XCTest

class GroupSmokeUITests: XCTestCase {
    private var profileName: String!

    override func setUp() {
        super.setUp()
        continueAfterFailure = false
        // An own name keeps to docs/NAMES.md, as the first page checks it: letters, single spaces and digits. An
        // underscore is punctuation there, and Next stayed off under it.
        profileName = "QA Group \(Int(Date().timeIntervalSince1970))"
    }

    func testCreateGroupAndSendMessage() {
        let app = XCUIApplication()
        // The real messenger, with a profile of its own: it must not join the real Khandaq Community.
        app.launchArguments.append("UI_TESTING_REAL")
        app.launch()

        dismissSystemAlerts(in: app)
        createAccountIfNeeded(in: app)

        XCTAssertTrue(app.returnToAir(timeout: 30), "Air screen missing")
        dismissSystemAlerts(in: app)

        let createButton = app.buttons["air.create"]
        XCTAssertTrue(createButton.waitForExistence(timeout: 15), "Create button missing")
        createButton.tap()

        let newGroup = app.buttons["air.newGroup"]
        XCTAssertTrue(newGroup.waitForExistence(timeout: 5), "New group action missing")
        newGroup.tap()

        // One sheet: the name, who can join (open by the group key here), nobody to invite.
        let nameField = app.textViews["air.newGroup.name"]
        XCTAssertTrue(nameField.waitForExistence(timeout: 5), "New group sheet missing")
        nameField.tap()
        nameField.typeText("QA NGC Group")

        // Who can join is the kit's option row (redesign v2, C06): its menu offers the answers.
        let privacy = app.descendants(matching: .any)["air.newGroup.privacy"]
        XCTAssertTrue(privacy.waitForExistence(timeout: 5), "Privacy choice missing")
        privacy.tap()
        let open = app.buttons.matching(NSPredicate(format: "label == %@", appText("air_group_privacy_open"))).firstMatch
        XCTAssertTrue(open.waitForExistence(timeout: 5), "the menu of who can join did not open")
        open.tap()

        let create = app.buttons["air.newGroup.create"]
        XCTAssertTrue(create.waitForExistence(timeout: 5))
        XCTAssertTrue(create.isEnabled, "Create group waits for nothing once the group is named")
        create.tap()

        let input = app.textViews.element(boundBy: 0)
        XCTAssertTrue(input.waitForExistence(timeout: 30), "Group chat input not visible")

        let message = "ios_ui_smoke_\(Int(Date().timeIntervalSince1970))"
        input.tap()
        input.typeText(message)

        let send = app.buttons[localizedString("chat_send_button")]
        XCTAssertTrue(send.waitForExistence(timeout: 5))
        send.tap()

        // The bubble is a text view whose label ends in the room of its time (a zero width space or a line separator,
        // BubbleView): the text begins it. With nobody else in the group the text waits there to be sent.
        let shown = app.textViews.matching(NSPredicate(format: "label BEGINSWITH %@", message)).firstMatch
        XCTAssertTrue(shown.waitForExistence(timeout: 20), "Sent message not shown")
    }
}

private extension GroupSmokeUITests {
    /// A question of the system is declined, in any language, by its first button: Don't Allow on the notification
    /// request, which comes at launch in the language of the device, not of the test (BackupWalkUITests answers it
    /// the same way). English titles alone matched nothing in another language, and XCTest's own handler of a
    /// question nobody answers tapped Allow.
    func dismissSystemAlerts(in app: XCUIApplication) {
        addUIInterruptionMonitor(withDescription: "System alerts, declined") { alert -> Bool in
            let first = alert.buttons.element(boundBy: 0)
            guard first.exists else {
                return false
            }
            first.tap()
            return true
        }
        app.tapNeutralPoint()
    }

    func createAccountIfNeeded(in app: XCUIApplication) {
        guard app.textFields["air.first.name"].waitForExistence(timeout: 8) else {
            return
        }
        XCTAssertTrue(app.createFirstProfile(name: profileName, password: "qa_pass_1"),
                      "Main UI did not appear after signup")
    }

    /// A text of the app in English, from the copy of its strings the test bundle carries: the items of a menu are
    /// found by their words, as the identifier of a UIAction does not reach the tests.
    private func appText(_ key: String) -> String {
        let bundle = Bundle(for: GroupSmokeUITests.self)
        guard let path = bundle.path(forResource: "en", ofType: "lproj"), let table = Bundle(path: path) else {
            return key
        }
        return table.localizedString(forKey: key, value: key, table: nil)
    }
}
