// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 GRP-10 on the screens (docs/GROUP-SETTINGS.md section 4, rules 6 and 9; section 6, rule 4): the card of an invitation
 offers Join with a password beside Join and Decline; the settings of a group whose members refused our password say
 "Invalid group password." as the value of Group password, with Enter password; while the join by its ID that took
 another waits, the line of 9.4 stands under it.

 With TEST_RUNNER_GRP10_SHOTS set to a folder, pictures of the card and of the settings are written there
 (testShotsOfTheScreens), in English and Russian, light and dark.
 */
final class GroupInvitationScreensTests: XCTestCase {
    private var windows: [UIWindow] = []

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        AppLanguage.set("en")
        super.tearDown()
    }

    func testTheCardOfAnInvitationOffersJoinWithAPassword() throws {
        let cell = card(kind: .group(name: "Reading circle", inviter: "Amina", inviterOnline: true))
        let button = try XCTUnwrap(view(in: cell, "air.invite.joinWithPassword") as? UIControl,
                                   "the card of an invitation offers no Join with a password")
        XCTAssertTrue(shown(button, in: cell))
        XCTAssertEqual(button.accessibilityLabel, "Join with a password")
    }

    func testTheCardOfAContactsRequestHasNoJoinWithAPassword() {
        let cell = card(kind: .contact)
        let button = view(in: cell, "air.invite.joinWithPassword")
        XCTAssertFalse(button.map { shown($0, in: cell) } ?? false)
    }

    /// Section 6, rule 4: the value of Group password, which opens Enter password.
    func testTheSettingsOfAGroupThatRefusedOurPasswordOfferEnterPassword() throws {
        let groups = PasswordJoinGroups()
        groups.offers = true
        let settings = try open(GroupInfoController(chat: try chat(), submanagerGroups: groups))

        let row = try XCTUnwrap(view(in: settings.view, "air.group.settings.password") as? AirSettingRow,
                                "the settings of a member say nothing of the password refused")
        XCTAssertEqual(row.titleLabel.text, "Group password")
        XCTAssertEqual(row.valueLabel.text, "Invalid group password.")
        XCTAssertTrue(row.isEnabled && row.isUserInteractionEnabled)
    }

    /// Rule 9.4: while the join by its ID waits, the line under Group password asks a member to invite us again.
    func testTheSettingsSayTheLineWhileTheJoinWaits() throws {
        let groups = PasswordJoinGroups()
        groups.inviterKey = ""
        let settings = try open(GroupInfoController(chat: try chat(), submanagerGroups: groups))

        XCTAssertNotNil(view(in: settings.view, "air.group.settings.password"), "no Group password while the join waits")
        let texts = labels(in: settings.view)
        XCTAssertTrue(texts.contains("If the group does not open, ask a member to invite you again."), "\(texts)")
    }

    /// Pictures for the eyes: the card of an invitation, and the settings of a member of a group that refused our
    /// password and of one whose join by its ID waits.
    func testShotsOfTheScreens() throws {
        guard let folder = ProcessInfo.processInfo.environment["GRP10_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("TEST_RUNNER_GRP10_SHOTS names no folder")
        }
        UIView.setAnimationsEnabled(false)
        defer {
            UIView.setAnimationsEnabled(true)
        }
        for code in ["en", "ru"] {
            AppLanguage.set(code)
            for dark in [false, true] {
                let suffix = "\(dark ? "dark" : "light")-\(code)"
                let style: UIUserInterfaceStyle = dark ? .dark : .light

                let list = UITableViewController(style: .plain)
                list.tableView.register(AirRequestCell.self, forCellReuseIdentifier: AirRequestCell.reuseIdentifier)
                let source = CardSource(card: card(kind: .group(name: "Reading circle", inviter: "Amina", inviterOnline: true)))
                list.tableView.dataSource = source
                list.tableView.rowHeight = UITableViewAutomaticDimension
                host(list, style: style, height: 360)
                list.tableView.reloadData()
                try shoot(list, "card-\(suffix)", in: folder)
                _ = source

                let refused = PasswordJoinGroups()
                refused.offers = true
                let settingsRefused = GroupInfoController(chat: try chat(), submanagerGroups: refused)
                host(UINavigationController(rootViewController: settingsRefused), style: style)
                settingsRefused.viewWillAppear(false)
                try shoot(settingsRefused, "settings-refused-\(suffix)", in: folder)

                let waiting = PasswordJoinGroups()
                waiting.inviterKey = ""
                let settingsWaiting = GroupInfoController(chat: try chat(), submanagerGroups: waiting)
                host(UINavigationController(rootViewController: settingsWaiting), style: style)
                settingsWaiting.viewWillAppear(false)
                try shoot(settingsWaiting, "settings-waiting-\(suffix)", in: folder)
                windows.forEach {
                    $0.rootViewController = nil
                    $0.isHidden = true
                }
                windows = []
            }
        }
    }

    // MARK: - Helpers

    private func card(kind: AirRequestKind) -> AirRequestCell {
        let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
        cell.configure(with: AirRequest(id: "invite-1",
                                        publicKey: String(repeating: "7E", count: 32),
                                        message: "",
                                        timeText: "09:41",
                                        date: 0,
                                        kind: kind))
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: 260)
        cell.layoutIfNeeded()
        return cell
    }

    private func chat() throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 9
        chat.groupChatIdHex = String(repeating: "B", count: 64)
        chat.groupName = "Reading circle"
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        return chat
    }

    private func open(_ settings: GroupInfoController) throws -> GroupInfoController {
        host(UINavigationController(rootViewController: settings), style: .light)
        settings.loadViewIfNeeded()
        settings.viewWillAppear(false)
        settings.view.layoutIfNeeded()
        return settings
    }

    @discardableResult
    private func host(_ controller: UIViewController, style: UIUserInterfaceStyle, height: CGFloat = 844) -> UIViewController {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: height))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
        return controller
    }

    /// The window drawn at two pixels a point (a window of the test host is on no screen, so drawHierarchy gives black).
    private func shoot(_ controller: UIViewController, _ name: String, in folder: URL) throws {
        let window = try XCTUnwrap(controller.view.window)
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        window.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: folder.appendingPathComponent("\(name).png"))
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for child in root.subviews {
            if let found = view(in: child, identifier) {
                return found
            }
        }
        return nil
    }

    /// Whether `view` and what holds it up to `root` are shown.
    private func shown(_ view: UIView, in root: UIView) -> Bool {
        var current: UIView? = view
        while let each = current, each !== root {
            if each.isHidden {
                return false
            }
            current = each.superview
        }
        return true
    }

    private func labels(in root: UIView) -> [String] {
        return ((root as? UILabel)?.text.map { [$0] } ?? []) + root.subviews.flatMap { labels(in: $0) }
    }
}

/// The groups submanager as the screens ask it: whether Enter password is offered, and the join that waits.
private final class PasswordJoinGroups: OCTSubmanagerGroupsMock {
    var offers = false
    /// nil: no join waits; "": one waits, nobody's invitation was taken.
    var inviterKey: String?

    override func groupOffersPasswordEntry(for chat: OCTChat!) -> Bool {
        return offers
    }

    override func groupPasswordJoinInviterKey(for chat: OCTChat!) -> String? {
        return inviterKey
    }
}

/// One row: the card.
private final class CardSource: NSObject, UITableViewDataSource {
    let card: AirRequestCell

    init(card: AirRequestCell) {
        self.card = card
        super.init()
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return 1
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        return card
    }
}
