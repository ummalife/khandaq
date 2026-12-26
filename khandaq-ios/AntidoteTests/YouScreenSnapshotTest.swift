// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 My profile (task 20, docs/DESIGN-my-profile.md): who you are first (the photo with the state of your node, the
 name, the state in words), the status on its card, the four actions of your link, then the compact card of your QR
 code that opens full screen; Details closed, Password and PIN, Log out with what it means, and Delete set apart at
 the bottom. The QR card stays white in the dark theme, and on the narrowest phone (320 pt) everything keeps inside
 the margins. The copies go to a clipboard of the test and the full-screen code's Brightness raises a brightness of
 the test: never the phone's; the note under Log out follows a profile and a lock of the test, never the profile the
 simulator opened last or its lock.
 */
class YouScreenSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?
    /// The screen holds its submanager weakly, as it does the real one.
    private var user: OCTSubmanagerUserMock?

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        user = nil
        if let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) {
            Bundle.setLanguageBundle(english)
        }
        super.tearDown()
    }

    // MARK: - Pictures

    func testYou() {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 1500), style: .light)
        verifyView(controller.view)
    }

    func testYouInTheDark() {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 1500), style: .dark)
        FBSnapshotVerifyView(controller.view, identifier: "dark")
    }

    func testEverythingKeepsInsideTheMarginsOfTheNarrowestPhone() {
        let controller = makeController()
        let width: CGFloat = 320
        host(controller, size: CGSize(width: width, height: 1700), style: .light)

        let view: UIView = controller.view
        let identifiers = ["air.you.photo", "air.you.name", "air.you.editName", "air.you.presence", "air.you.statusCard",
                           "air.you.share", "air.you.copyLink", "air.you.copy", "air.you.resetLink", "air.you.qrCard",
                           "air.you.qr", "air.you.details", "air.you.security", "air.you.logout", "air.you.delete"]
        for identifier in identifiers {
            guard let found = view.firstSubview(withAccessibilityIdentifier: identifier) else {
                XCTFail("no \(identifier) on My profile")
                continue
            }
            let frame = found.convert(found.bounds, to: view)
            XCTAssertGreaterThanOrEqual(frame.minX, KQSpace.x16 - 0.5, "\(identifier) crosses the leading margin")
            XCTAssertLessThanOrEqual(frame.maxX, width - KQSpace.x16 + 0.5, "\(identifier) crosses the trailing margin")
        }
        FBSnapshotVerifyView(view, identifier: "320")
    }

    /// The largest text size of the phone, in Russian: the tiles one a row, the QR card stacked, nothing cut.
    func testYouAtTheLargestTextSize() {
        useLanguage("ru")
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 2600), style: .light, text: .accessibilityExtraExtraExtraLarge)
        XCTAssertEqual(controller.qrCard.shown, .stacked)
        XCTAssertEqual(tiles(of: controller).columns, 1)
        FBSnapshotVerifyView(controller.view, identifier: "largest-text-ru")
    }

    /// The iPad's column: the QR card upright beside who you are, the actions under both.
    func testYouOnATablet() {
        let controller = makeController()
        host(controller, size: CGSize(width: 820, height: 1180), style: .light)
        let view: UIView = controller.view
        let card = frame("air.you.qrCard", in: view)
        let photo = frame("air.you.photo", in: view)
        let status = frame("air.you.statusCard", in: view)
        XCTAssertGreaterThan(card.minX, photo.maxX)
        XCTAssertLessThan(card.minY, photo.maxY)
        XCTAssertEqual(controller.qrCard.shown, .upright)
        XCTAssertGreaterThan(frame("air.you.share", in: view).minY, max(card.maxY, status.maxY))
        XCTAssertEqual(frame("air.you.share", in: view).minY, frame("air.you.resetLink", in: view).minY, accuracy: 0.5)
        FBSnapshotVerifyView(view, identifier: "tablet")
    }

    // MARK: - The order and the element map

    /// D1: who you are above the actions, the actions above the QR card; on a 390 x 844 phone the code is
    /// qr-compact and items 1 to 5 lie in the first screen under the bar.
    func testWhoYouAreComesFirstAndTheCodeIsCompact() {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 844), style: .light)
        let view: UIView = controller.view
        let photo = frame("air.you.photo", in: view)
        let name = frame("air.you.name", in: view)
        let presence = frame("air.you.presence", in: view)
        let status = frame("air.you.statusCard", in: view)
        let share = frame("air.you.share", in: view)
        let card = frame("air.you.qrCard", in: view)
        XCTAssertLessThan(photo.maxY, name.minY)
        XCTAssertLessThan(name.maxY, presence.minY + 0.5)
        XCTAssertLessThan(presence.maxY, status.minY)
        XCTAssertLessThan(status.maxY, share.minY)
        XCTAssertLessThan(share.maxY, card.minY)
        XCTAssertEqual(photo.width, KQSize.avatarLarge, accuracy: 0.5)
        XCTAssertEqual(frame("air.you.qr", in: view).width, KQSize.qrCompact, accuracy: 0.5)
        // The status bar and the navigation bar of a 390 x 844 phone take 47 + 44 points.
        XCTAssertLessThanOrEqual(card.maxY, 844 - 47 - 44)
        // KHANDAQ (redesign v2, C10): two a row on a phone, as the kit draws them.
        XCTAssertEqual(tiles(of: controller).columns, 2)
        XCTAssertEqual(controller.qrCard.shown, .beside)
    }

    /// KHANDAQ (redesign v2, C10 `profile`): the kit's page: the camera badge on the photo opens its menu, the state
    /// in words with no dot on the photo, the status a plain line, the actions two a row with Share profile filled,
    /// Details with Password and PIN in one card, Log out and Delete as rows of the last card.
    func testMyProfileIsDrawnAsTheKitsPage() throws {
        let controller = makeController()
        try host(controller, size: CGSize(width: 390, height: 1500), style: .light, inScene: true)
        let view: UIView = controller.view

        let badge = try XCTUnwrap(view.firstSubview(withAccessibilityIdentifier: "air.you.photo.badge") as? UIControl)
        let photo = frame("air.you.photo", in: view)
        let badgeFrame = badge.convert(badge.bounds, to: view)
        XCTAssertTrue(photo.contains(CGPoint(x: badgeFrame.midX, y: badgeFrame.midY)))
        XCTAssertFalse(badge.isAccessibilityElement)
        let hit = view.hitTest(CGPoint(x: badgeFrame.maxX - 2, y: badgeFrame.maxY - 2), with: nil)
        XCTAssertTrue(hit === badge, "the badge's corner out of the photo takes no taps")
        badge.sendActions(for: .touchUpInside)
        XCTAssertTrue(controller.presentedViewController is UIAlertController)
        dismissPresented(by: controller)
        XCTAssertNotNil(controller.photoButton.network)

        let statusCard = try XCTUnwrap(view.firstSubview(withAccessibilityIdentifier: "air.you.statusCard"))
        XCTAssertEqual(statusCard.backgroundColor, UIColor.clear)
        XCTAssertEqual(controller.presence.backgroundColor, UIColor.clear)

        XCTAssertEqual(frame("air.you.share", in: view).minY, frame("air.you.copyLink", in: view).minY, accuracy: 0.5)
        XCTAssertEqual(frame("air.you.copy", in: view).minY, frame("air.you.resetLink", in: view).minY, accuracy: 0.5)
        XCTAssertGreaterThan(frame("air.you.copy", in: view).minY, frame("air.you.share", in: view).maxY)
        XCTAssertEqual(controller.shareTile.backgroundColor, KQColor.accent)
        XCTAssertEqual(controller.copyTile.backgroundColor, KQColor.surface)

        func card(of identifier: String) -> UIView? {
            var found = view.firstSubview(withAccessibilityIdentifier: identifier)
            while let next = found, next.layer.cornerRadius == 0 || next.backgroundColor == nil || next.backgroundColor == UIColor.clear {
                found = next.superview
            }
            return found
        }
        XCTAssertNotNil(card(of: "air.you.details"))
        XCTAssertTrue(card(of: "air.you.details") === card(of: "air.you.security"))
        XCTAssertTrue(card(of: "air.you.logout") === card(of: "air.you.delete"))
        XCTAssertFalse(card(of: "air.you.details") === card(of: "air.you.logout"))
        XCTAssertTrue(view.firstSubview(withAccessibilityIdentifier: "air.you.delete") is AirSettingRow)
        XCTAssertGreaterThan(frame("air.you.delete", in: view).minY, frame("air.you.logout", in: view).maxY - 0.5)
        window?.isHidden = true
        window = nil
    }

    /// KHANDAQ (task 19C, CNT-11): Status, under the status card and above the actions, says Online, Away or Busy and
    /// opens the three, the one of now checked; a pick goes to Tox. The page stays compact: items 1 to 5 still lie in
    /// the first screen (the test above).
    func testTheStatusRowStandsUnderTheStatusAndPicksOnlineAwayOrBusy() throws {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 844), style: .light)
        defer {
            AirOwnStatus.current = OCTToxUserStatus.none
        }
        let view: UIView = controller.view
        let row = frame("air.you.ownStatus", in: view)
        XCTAssertGreaterThan(row.minY, frame("air.you.statusCard", in: view).maxY)
        XCTAssertLessThan(row.maxY, frame("air.you.share", in: view).minY)
        XCTAssertEqual(controller.ownStatusRow.titleLabel.text, String(localized: "air_you_own_status"))
        XCTAssertEqual(controller.ownStatusRow.valueLabel.text, String(localized: "air_you_own_status_online"))
        // KHANDAQ (redesign v2, C10): the kit's row, as Android's: the status glyph at its start, the chevron to its
        // end (the directional glyph, mirrored right to left by its image view).
        XCTAssertNotNil(controller.ownStatusRow.iconView, "no glyph at the start")
        XCTAssertEqual(controller.ownStatusRow.iconView?.tintColor, KQColor.accent)
        XCTAssertEqual(controller.ownStatusRow.chevron.image?.flipsForRightToLeftLayoutDirection, true,
                       "the chevron does not point to the end of the row")

        let items = controller.ownStatusMenu().children.compactMap { $0 as? UIAction }
        XCTAssertEqual(items.map { $0.title }, [String(localized: "air_you_own_status_online"),
                                                String(localized: "air_you_own_status_away"),
                                                String(localized: "air_you_own_status_busy")])
        XCTAssertEqual(items.map { $0.state }, [.on, .off, .off])

        controller.pickOwnStatus(.busy)
        XCTAssertEqual(user?.userStatus, .busy)
        XCTAssertEqual(AirOwnStatus.current, .busy)
        XCTAssertEqual(controller.ownStatusRow.valueLabel.text, String(localized: "air_you_own_status_busy"))
        XCTAssertEqual(controller.ownStatusMenu().children.compactMap { ($0 as? UIAction)?.state }, [.off, .off, .on])
    }

    /// Section 3: every element of the page before keeps a place and does what it did; Change antispam is gone
    /// into Reset link (F2). The copies go to the clipboard of the test.
    func testEveryElementHasItsPlace() throws {
        let controller = makeController()
        var copied: [String] = []
        controller.copyText = { copied.append($0) }
        host(controller, size: CGSize(width: 390, height: 1500), style: .light)
        let view: UIView = controller.view
        XCTAssertNil(view.firstSubview(withAccessibilityIdentifier: "air.you.antispam"))
        XCTAssertEqual(controller.title, String(localized: "air_you_page_title"))
        XCTAssertEqual(controller.shareTile.title, String(localized: "air_you_share"))
        XCTAssertEqual(controller.resetTile.title, String(localized: "air_you_reset_link"))
        let link = KhandaqLink.ownLink(address: OCTManagerMock.demoOwnAddress, name: "Samir Valiev")
        let qr = try XCTUnwrap(view.firstSubview(withAccessibilityIdentifier: "air.you.qr") as? AirQRView)
        XCTAssertEqual(qr.text, link)

        controller.copyLinkTile.sendActions(for: .touchUpInside)
        controller.copyTile.sendActions(for: .touchUpInside)
        XCTAssertEqual(copied, [link, OCTManagerMock.demoOwnAddress])
        XCTAssertEqual(controller.shareTile.actions(forTarget: controller, forControlEvent: .touchUpInside), ["shareTapped"])
        XCTAssertEqual(controller.photoButton.actions(forTarget: controller, forControlEvent: .touchUpInside), ["photoTapped"])

        // Details is closed on every opening, and opens the three parts of the ID.
        let parts = try XCTUnwrap(view.firstSubview(withAccessibilityIdentifier: "air.you.id"))
        XCTAssertTrue(parts.isHidden)
        controller.details.sendActions(for: .touchUpInside)
        XCTAssertFalse(parts.isHidden)
        XCTAssertTrue(controller.details.isOpen)
        controller.viewWillAppear(false)
        XCTAssertTrue(parts.isHidden)
    }

    /// D5: Reset link asks first, in the danger colours, with the whole truth (F2); the antispam is the same until
    /// the verb; a new one after it, and the code is drawn again. KHANDAQ (redesign v2, C10): on the kit's card.
    func testResetLinkAsksFirst() throws {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 1500), style: .light)
        let before = OCTManagerMock.demoOwnAntispam
        controller.resetTile.sendActions(for: .touchUpInside)
        let card = try XCTUnwrap(controller.presentedViewController as? AirConfirmCardController)
        card.loadViewIfNeeded()
        let words = card.view.labels().compactMap { $0.text }
        XCTAssertTrue(words.contains(String(localized: "air_you_reset_link_title")))
        XCTAssertTrue(words.contains(String(localized: "air_you_reset_link_message")))
        XCTAssertEqual(card.verbButton.accessibilityLabel, String(localized: "air_you_reset_link_action"))
        XCTAssertEqual(card.cancelButton.accessibilityLabel, String(localized: "alert_cancel"))
        XCTAssertEqual(card.verbButton.backgroundColor, KQColor.danger)
        XCTAssertEqual(user?.nospam, before)
        let qr = try XCTUnwrap(controller.view.firstSubview(withAccessibilityIdentifier: "air.you.qr") as? AirQRView)
        let oldCode = qr.text
        controller.dismiss(animated: false, completion: nil)

        controller.resetLink()
        XCTAssertNotEqual(user?.nospam, before)
        XCTAssertNotEqual(qr.text, oldCode)
        XCTAssertEqual(qr.text, KhandaqLink.ownLink(address: user?.userAddress ?? "", name: "Samir Valiev"))
        // F2: the question names the old ID too.
        XCTAssertTrue(String(localized: "air_you_reset_link_message").contains("old ID"))
    }

    /// F9: before the profile has an ID, the four tiles wait and the card says so; Show QR code waits too.
    func testBeforeTheIdTheActionsWait() {
        let controller = makeController(address: "")
        var copied: [String] = []
        controller.copyText = { copied.append($0) }
        host(controller, size: CGSize(width: 390, height: 1500), style: .light)
        for tile in [controller.shareTile, controller.copyLinkTile, controller.copyTile, controller.resetTile] {
            XCTAssertFalse(tile.isEnabled, tile.title)
            tile.sendActions(for: .touchUpInside)
        }
        XCTAssertEqual(copied, [])
        XCTAssertNil(controller.presentedViewController)
        XCTAssertFalse(controller.qrCard.isEnabled)
        XCTAssertEqual(controller.qrCard.hintLabel.text, String(localized: "air_you_loading_id"))
        XCTAssertEqual(controller.moreItems.first { $0.identifier == "air.you.more.showQr" }?.isEnabled, false)
        controller.qrCard.sendActions(for: .touchUpInside)
        XCTAssertNil(controller.presentedViewController)
    }

    /// F3: More holds five items, each doing what the page does.
    func testMoreDoesWhatItSays() throws {
        let controller = makeController()
        let brightness = FakeBrightness(0.3)
        controller.screenBrightness = brightness
        // In the window of the app's scene: what More presents appears there, and the caret needs the key window.
        try host(controller, size: CGSize(width: 390, height: 1500), style: .light, inScene: true)
        window?.makeKey()
        XCTAssertEqual(controller.moreItems.map { $0.identifier },
                       ["air.you.more.editName", "air.you.more.editStatus", "air.you.more.changePhoto",
                        "air.you.more.showQr", "air.you.more.logout"])
        XCTAssertTrue(controller.moreItems.allSatisfy { $0.isEnabled })
        let menu = try XCTUnwrap(controller.navigationItem.rightBarButtonItem?.menu)
        XCTAssertEqual(menu.children.map { $0.title }, controller.moreItems.map { $0.title })
        XCTAssertEqual(controller.navigationItem.rightBarButtonItem?.accessibilityLabel, String(localized: "air_you_more"))

        item(controller, "air.you.more.editName").perform()
        XCTAssertTrue(controller.nameArea.isEditing)
        item(controller, "air.you.more.editStatus").perform()
        XCTAssertTrue(controller.statusArea.isEditing)
        controller.view.endEditing(true)

        item(controller, "air.you.more.changePhoto").perform()
        let photo = try XCTUnwrap(controller.presentedViewController as? UIAlertController)
        XCTAssertTrue(photo.actions.contains { $0.title == String(localized: "photo_from_photo_library") })
        dismissPresented(by: controller)

        item(controller, "air.you.more.showQr").perform()
        waitUntil { (controller.presentedViewController as? UINavigationController)?.viewControllers.first is QRViewerController }
        dismissPresented(by: controller)
        XCTAssertEqual(brightness.brightness, 0.3)

        item(controller, "air.you.more.logout").perform()
        let logout = try XCTUnwrap(controller.presentedViewController as? AirConfirmCardController)
        logout.loadViewIfNeeded()
        XCTAssertTrue(logout.view.labels().contains { $0.text == String(localized: "air_you_logout_title") })
        XCTAssertEqual(logout.verbButton.accessibilityLabel, String(localized: "air_you_logout"))
        dismissPresented(by: controller)

        // Delete asks on the card with the profile's face, its words and the red verb; Cancel keeps it.
        let deleteButton = try XCTUnwrap(controller.view.firstSubview(withAccessibilityIdentifier: "air.you.delete") as? UIControl)
        deleteButton.sendActions(for: .touchUpInside)
        let delete = try XCTUnwrap(controller.presentedViewController as? AirConfirmCardController)
        delete.loadViewIfNeeded()
        let deleteWords = delete.view.labels().compactMap { $0.text }
        XCTAssertTrue(deleteWords.contains(String(localized: "air_you_delete_title")))
        XCTAssertTrue(deleteWords.contains { $0.hasSuffix(String(localized: "air_you_delete_message_format", "").trimmingCharacters(in: .whitespaces)) })
        XCTAssertNotNil(delete.view.firstSubview(withAccessibilityIdentifier: "air.confirm.face") as? AirTileView)
        XCTAssertEqual(delete.verbButton.accessibilityLabel, String(localized: "air_you_delete_action"))
        XCTAssertEqual(delete.verbButton.backgroundColor, KQColor.danger)
        dismissPresented(by: controller)
    }

    /// Log out says what it means for the profile open now, under the button and in its question: one made with a
    /// password opens again with it, one made without a password opens again without one, on this device only. The
    /// screen asks its own question for that, so a test never reads the profile of the simulator it runs on.
    func testLogOutSaysWhatItMeansForTheProfileOpenNow() throws {
        for hasDeviceKey in [false, true] {
            let expected = String(localized: hasDeviceKey ? "air_you_logout_message_device" : "air_you_logout_message")
            let controller = makeController(hasDeviceKey: hasDeviceKey)
            try host(controller, size: CGSize(width: 390, height: 1500), style: .light, inScene: true)
            let notes = controller.view.labels().compactMap { $0.text }
            XCTAssertTrue(notes.contains(expected), "the note under Log out, key \(hasDeviceKey)")

            item(controller, "air.you.more.logout").perform()
            let logout = try XCTUnwrap(controller.presentedViewController as? AirConfirmCardController)
            logout.loadViewIfNeeded()
            XCTAssertTrue(logout.view.labels().contains { $0.text == expected }, "the question of Log out, key \(hasDeviceKey)")
            dismissPresented(by: controller)
            window?.isHidden = true
            window = nil
        }
    }

    /// KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1): with a lock on, a profile made without a
    /// password says under Log out and in its question that only someone who knows the PIN, or the lock password, can
    /// get back into it; one with a password, which stands for the PIN, and one without a lock say what they said. A
    /// lock changed while My profile was away is read again on the way back.
    func testLogOutSaysWhoCanGetBackInWithALockOn() throws {
        let cases: [(hasDeviceKey: Bool, lock: UInt8?, words: String)] = [
            (true, LockVault.formatSix, "air_you_logout_message_pin"),
            (true, LockVault.formatFour, "air_you_logout_message_pin"),
            (true, LockVault.formatPassword, "air_you_logout_message_lock_password"),
            (false, LockVault.formatSix, "air_you_logout_message"),
            (false, LockVault.formatPassword, "air_you_logout_message"),
            (true, nil, "air_you_logout_message_device"),
        ]
        for (hasDeviceKey, lock, words) in cases {
            let expected = String(localized: words)
            let controller = makeController(hasDeviceKey: hasDeviceKey, lockFormat: { lock })
            try host(controller, size: CGSize(width: 390, height: 1500), style: .light, inScene: true)
            XCTAssertTrue(controller.view.labels().contains { $0.text == expected },
                          "the note under Log out, \(words)")

            item(controller, "air.you.more.logout").perform()
            let logout = try XCTUnwrap(controller.presentedViewController as? AirConfirmCardController)
            logout.loadViewIfNeeded()
            XCTAssertTrue(logout.view.labels().contains { $0.text == expected }, "the question of Log out, \(words)")
            dismissPresented(by: controller)
            window?.isHidden = true
            window = nil
        }

        var lockNow: UInt8?
        let controller = makeController(hasDeviceKey: true, lockFormat: { lockNow })
        try host(controller, size: CGSize(width: 390, height: 1500), style: .light, inScene: true)
        lockNow = LockVault.formatPassword
        controller.viewWillAppear(false)
        let back = String(localized: "air_you_logout_message_lock_password")
        XCTAssertTrue(controller.view.labels().contains { $0.text == back },
                      "a lock set while My profile was away was not read on the way back")
    }

    /// KHANDAQ (redesign v2, C10 qr): your own code full screen is the kit's page: the code at the top with whole
    /// modules in the kit's share of the column, the name and the scan line under it, the ID card, Copy ID and Copy
    /// link with what they copy, and Share profile at the bottom.
    func testYourCodeCarriesTheIdCopyAndShare() throws {
        let controller = makeController()
        var copied = [String]()
        controller.copyText = { copied.append($0) }
        try host(controller, size: CGSize(width: 390, height: 844), style: .light, inScene: true)
        controller.qrCard.sendActions(for: .touchUpInside)
        let navigation = try XCTUnwrap(controller.presentedViewController as? UINavigationController)
        let viewer = try XCTUnwrap(navigation.viewControllers.first as? QRViewerController)
        viewer.view.layoutIfNeeded()

        let scale = viewer.view.contentScaleFactor
        let span = CGFloat(viewer.codeView.moduleCount + 2 * AirQRView.quietModules)
        XCTAssertEqual((viewer.codeView.side * scale).truncatingRemainder(dividingBy: span), 0, accuracy: 0.001)
        XCTAssertLessThanOrEqual(viewer.codeView.side, KQSize.qrPage)
        XCTAssertGreaterThan(viewer.codeView.side, KQSize.qrCompact)

        let words = viewer.view.labels().compactMap { $0.text }
        XCTAssertTrue(words.contains("Samir Valiev"))
        XCTAssertTrue(words.contains(String(localized: "air_you_qr_scan")))
        let heading = try XCTUnwrap(viewer.view.firstSubview(withAccessibilityIdentifier: "air.qr.heading"))
        XCTAssertGreaterThan(heading.convert(heading.bounds, to: viewer.view).minY,
                             viewer.codeView.convert(viewer.codeView.bounds, to: viewer.view).maxY)

        let card = try XCTUnwrap(viewer.view.firstSubview(withAccessibilityIdentifier: "air.qr.id") as? AirIdCard)
        XCTAssertEqual(card.keyLabel.text?.components(separatedBy: .whitespacesAndNewlines).joined(), OCTManagerMock.demoOwnAddress)
        for id in ["air.qr.copyId", "air.qr.copyLink"] {
            let button = try XCTUnwrap(viewer.view.firstSubview(withAccessibilityIdentifier: id) as? UIControl, id)
            button.sendActions(for: .touchUpInside)
        }
        XCTAssertEqual(copied, [OCTManagerMock.demoOwnAddress,
                                KhandaqLink.ownLink(address: OCTManagerMock.demoOwnAddress, name: "Samir Valiev")])
        let share = try XCTUnwrap(viewer.shareButton)
        XCTAssertEqual(share.accessibilityLabel, String(localized: "air_you_share"))
        XCTAssertGreaterThan(share.convert(share.bounds, to: viewer.view).minY,
                             card.convert(card.bounds, to: viewer.view).maxY)

        viewer.closeButtonPressed()
        waitUntil { controller.presentedViewController == nil }
    }

    /// D2, F7; KHANDAQ (inbox #182, "at night it blinds"; as Android #1868): the card opens the code full screen no
    /// brighter than it was. Brightness under the code turns full brightness on, a switch VoiceOver hears as selected;
    /// the earlier brightness comes back in the background and full brightness again when the app comes back, while it
    /// is on; a second tap gives the earlier one back, and so does closing the code, Brightness off when it opens again.
    func testTheCodeIsAtFullBrightnessOnlyByBrightness() throws {
        let controller = makeController()
        let brightness = FakeBrightness(0.3)
        controller.screenBrightness = brightness
        // In the window of the app's scene, where the code full screen appears and disappears as in the app.
        try host(controller, size: CGSize(width: 390, height: 844), style: .light, inScene: true)
        controller.qrCard.sendActions(for: .touchUpInside)
        let navigation = try XCTUnwrap(controller.presentedViewController as? UINavigationController)
        let viewer = try XCTUnwrap(navigation.viewControllers.first as? QRViewerController)
        waitUntil { viewer.view.window != nil }
        XCTAssertEqual(viewer.codeView.text, KhandaqLink.ownLink(address: OCTManagerMock.demoOwnAddress, name: "Samir Valiev"))
        XCTAssertEqual(brightness.brightness, 0.3, "the code raised the brightness by itself")
        viewer.view.layoutIfNeeded()
        // The largest whole-module side inside the margins of space-24, at most qr-max.
        let scale = viewer.view.contentScaleFactor
        let span = CGFloat(viewer.codeView.moduleCount + 2 * AirQRView.quietModules)
        XCTAssertEqual((viewer.codeView.side * scale).truncatingRemainder(dividingBy: span), 0, accuracy: 0.001)
        XCTAssertLessThanOrEqual(viewer.codeView.side, 390 - 2 * KQSpace.x24)
        XCTAssertGreaterThan(viewer.codeView.side, KQSize.qrCompact)

        // Brightness, under the code and its words, as wide as its words, a switch for VoiceOver.
        let button = try XCTUnwrap(viewer.view.firstSubview(withAccessibilityIdentifier: "air.qr.brightness") as? AirButton)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "settings_wallpaper_brightness"))
        let heading = try XCTUnwrap(viewer.view.firstSubview(withAccessibilityIdentifier: "air.qr.line"))
        XCTAssertGreaterThan(button.convert(button.bounds, to: viewer.view).minY,
                             heading.convert(heading.bounds, to: viewer.view).maxY)
        XCTAssertLessThan(button.bounds.width, viewer.view.bounds.width - 2 * KQSpace.x24, "Brightness takes the width")
        XCTAssertEqual(button.convert(button.bounds, to: viewer.view).midX, viewer.view.bounds.midX, accuracy: 1)
        XCTAssertFalse(button.isSelected)
        XCTAssertEqual(button.accessibilityTraits & UIAccessibilityTraitSelected, 0)

        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(brightness.brightness, 1)
        XCTAssertTrue(viewer.isBright)
        XCTAssertNotEqual(button.accessibilityTraits & UIAccessibilityTraitSelected, 0, "VoiceOver does not hear it on")
        XCTAssertNotEqual(button.accessibilityTraits & UIAccessibilityTraitButton, 0)

        NotificationCenter.default.post(name: .UIApplicationWillResignActive, object: nil)
        XCTAssertEqual(brightness.brightness, 0.3)
        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(brightness.brightness, 1)

        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(brightness.brightness, 0.3)
        XCTAssertFalse(viewer.isBright)
        XCTAssertEqual(button.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        NotificationCenter.default.post(name: .UIApplicationWillResignActive, object: nil)
        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(brightness.brightness, 0.3, "the app came back to full brightness with Brightness off")

        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(brightness.brightness, 1)
        viewer.closeButtonPressed()
        waitUntil { controller.presentedViewController == nil }
        XCTAssertEqual(brightness.brightness, 0.3)
        XCTAssertFalse(viewer.isBright, "Brightness stays on for the next opening")
    }

    /// D6, F5: the pill says the state of our node in short words and opens the Network screen; Details says how it
    /// is linked, in the words of the Network screen's Link row.
    func testThePillSaysTheStateOfTheNodeAndOpensTheNetworkScreen() throws {
        let controller = makeController()
        var state = AirNetworkState.offline
        controller.networkState = { state }
        let navigation = UINavigationController(rootViewController: controller)
        host(navigation, size: CGSize(width: 390, height: 844), style: .light)
        let connection = try XCTUnwrap(controller.view.firstSubview(withAccessibilityIdentifier: "air.you.connection"))
        let expected: [(AirNetworkState, String, String)] = [
            (.direct, "air_you_presence_online", "air_network_link_direct"),
            (.relay, "air_you_presence_online", "air_network_link_relay"),
            (.connecting, "air_network_title_connecting", "air_network_link_none"),
            (.restricted, "air_network_title_connecting", "air_network_link_none"),
            (.offline, "air_you_presence_offline", "air_network_link_none"),
        ]
        for (next, words, link) in expected {
            state = next
            NotificationCenter.default.post(name: AirSelfNetwork.didChange, object: nil)
            XCTAssertEqual(controller.presence.text, String(localized: words), "\(next)")
            XCTAssertEqual(controller.presence.accessibilityLabel, controller.presence.text, "\(next)")
            XCTAssertEqual(controller.photoButton.network, next)
            XCTAssertEqual(connection.accessibilityLabel, String(localized: "air_you_connection"))
            XCTAssertEqual(connection.accessibilityValue, String(localized: link), "\(next)")
        }
        // The pill no longer says how the node is linked.
        XCTAssertNotEqual(AirYouPresencePill.words(.direct), AirNetworkReport(state: .direct).title)
        XCTAssertEqual(AirYouPresencePill.dotColor(.direct), KQColor.live)
        XCTAssertEqual(AirYouPresencePill.dotColor(.restricted), KQColor.ink3)
        XCTAssertEqual(AirYouPresencePill.dotColor(.offline), KQColor.danger)
        controller.presence.sendActions(for: .touchUpInside)
        waitUntil { navigation.topViewController is AirNetworkController }
    }

    /// Sign-in shows the ID alone: the Connection row is My profile's.
    func testSignInShowsTheIdWithoutTheConnection() {
        let parts = AirIdPartsView()
        XCTAssertNil(parts.firstSubview(withAccessibilityIdentifier: "air.you.connection"))
        XCTAssertNotNil(AirIdPartsView(showsConnection: true).firstSubview(withAccessibilityIdentifier: "air.you.connection"))
    }

    /// The pill's dot stands beside the first line of its words, inside the pill: when the words wrap (the largest
    /// text in a narrow place) the dot stays on their first line rather than halfway down; on the page at the usual
    /// size the pill is one round line with the dot in its middle.
    func testThePillKeepsItsDotOnTheFirstLineInsideThePill() {
        let controller = makeController()
        host(controller, size: CGSize(width: 390, height: 2600), style: .light)
        checkDot(of: controller.presence, wraps: false, spot: "en usual")
        window?.isHidden = true
        window = nil

        for (language, rightToLeft) in [("ru", false), ("ar", true)] {
            useLanguage(language)
            let holder = UIViewController()
            let pill = AirYouPresencePill()
            pill.setState(.offline)
            holder.view.addSubview(pill)
            pill.translatesAutoresizingMaskIntoConstraints = false
            NSLayoutConstraint.activate([
                pill.topAnchor.constraint(equalTo: holder.view.topAnchor, constant: KQSpace.x16),
                pill.leadingAnchor.constraint(equalTo: holder.view.leadingAnchor, constant: KQSpace.x16),
                pill.widthAnchor.constraint(lessThanOrEqualToConstant: 120),
            ])
            host(holder, size: CGSize(width: 390, height: 800), style: .light, text: .accessibilityExtraExtraExtraLarge,
                 rightToLeft: rightToLeft)
            checkDot(of: pill, wraps: true, spot: "\(language) AX5 in 120 pt")
            window?.isHidden = true
            window = nil
        }
    }

    private func checkDot(of pill: AirYouPresencePill, wraps: Bool, spot: String, file: StaticString = #file,
                          line: UInt = #line) {
        let lineHeight = ceil(pill.words.font.lineHeight)
        let words = pill.words.convert(pill.words.bounds, to: pill)
        let dot = pill.dot.convert(pill.dot.bounds, to: pill)
        XCTAssertEqual(words.height > 1.5 * lineHeight, wraps, "\(spot): the words wrap", file: file, line: line)
        XCTAssertEqual(dot.midY, words.minY + lineHeight / 2, accuracy: 1, "\(spot): the dot is on the first line",
                       file: file, line: line)
        let shape = UIBezierPath(roundedRect: pill.bounds, cornerRadius: pill.layer.cornerRadius)
        for corner in [CGPoint(x: dot.minX, y: dot.minY), CGPoint(x: dot.maxX, y: dot.minY),
                       CGPoint(x: dot.minX, y: dot.maxY), CGPoint(x: dot.maxX, y: dot.maxY)] {
            XCTAssertTrue(shape.contains(corner), "\(spot): the dot is inside the pill", file: file, line: line)
        }
        if !wraps {
            XCTAssertEqual(dot.midY, pill.bounds.midY, accuracy: 1, "\(spot): one line, the dot in the middle",
                           file: file, line: line)
            XCTAssertEqual(pill.layer.cornerRadius, pill.bounds.height / 2, accuracy: 0.5, "\(spot): a round pill",
                           file: file, line: line)
        }
    }

    /// Section 2.3: at the largest text sizes and in the four languages, right to left in Arabic, no label of a tile
    /// is cut or broken in a word, and the words of the QR card are whole. The one limit is the width of a word: at
    /// the very largest size on a 320-point phone the first word of the card's Russian hint is wider than the card
    /// (it wraps there, nothing is hidden), so the card is checked there one size down.
    func testNoWordIsCutInFourLanguagesAtTheLargestText() {
        let places: [(width: CGFloat, text: UIContentSizeCategory, card: Bool)] = [
            (390, .accessibilityExtraExtraExtraLarge, true),
            (320, .accessibilityExtraExtraExtraLarge, false),
            (320, .accessibilityExtraExtraLarge, true),
        ]
        for language in ["en", "ru", "ar", "zh"] {
            useLanguage(language)
            for place in places {
                let controller = makeController()
                host(controller, size: CGSize(width: place.width, height: 2600), style: .light, text: place.text,
                     rightToLeft: language == "ar")
                let spot = "\(language) \(place.width) \(place.text.rawValue)"
                let tiles = self.tiles(of: controller)
                for tile in tiles.tiles {
                    let lines = tile.standsAlone ? Int.max : AirYouTiles.lines
                    XCTAssertTrue(AirYouTiles.labelFits(tile.title, font: tile.label.font, width: tile.label.bounds.width + 0.5, lines: lines),
                                  "\(spot): \(tile.title)")
                }
                if place.card {
                    for label in [controller.qrCard.titleLabel, controller.qrCard.hintLabel] {
                        XCTAssertTrue(AirYouTiles.labelFits(label.text ?? "", font: label.font, width: label.bounds.width + 0.5, lines: Int.max),
                                      "\(spot): \(label.text ?? "")")
                    }
                }
                window?.isHidden = true
                window = nil
            }
        }
    }

    // MARK: - Helpers

    /// My profile of a profile made with a password unless `hasDeviceKey` says otherwise, with no lock unless
    /// `lockFormat` gives one, as the references show it.
    private func makeController(address: String = OCTManagerMock.demoOwnAddress,
                                hasDeviceKey: Bool = false,
                                lockFormat: @escaping () -> UInt8? = { nil }) -> ProfileMainController {
        let user = OCTSubmanagerUserMock()
        user.userAddress = address
        if !address.isEmpty {
            user.nospam = OCTManagerMock.demoOwnAntispam
        }
        try? user.setUserName("Samir Valiev")
        try? user.setUserStatusMessage("Replying in the evening")
        self.user = user
        let controller = ProfileMainController(theme: theme, submanagerUser: user)
        controller.networkState = { .direct }
        controller.screenBrightness = FakeBrightness(0.5)
        controller.copyText = { _ in }
        controller.profileHasDeviceKey = { hasDeviceKey }
        controller.lockFormat = lockFormat
        return controller
    }

    /// In a window of its own, so the theme reaches every view as it does in the app; `inScene`, a window of the app's
    /// scene, where what the page presents appears as in the app.
    private func host(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle,
                      text: UIContentSizeCategory? = nil, rightToLeft: Bool = false, inScene: Bool) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        host(controller, in: window, style: style, text: text, rightToLeft: rightToLeft)
    }

    /// In a window of its own, so the theme reaches every view as it does in the app.
    private func host(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle,
                      text: UIContentSizeCategory? = nil, rightToLeft: Bool = false) {
        host(controller, in: UIWindow(frame: CGRect(origin: .zero, size: size)), style: style, text: text,
             rightToLeft: rightToLeft)
    }

    private func host(_ controller: UIViewController, in window: UIWindow, style: UIUserInterfaceStyle,
                      text: UIContentSizeCategory?, rightToLeft: Bool) {
        window.overrideUserInterfaceStyle = style
        if let text = text {
            let holder = UIViewController()
            holder.addChildViewController(controller)
            holder.view.addSubview(controller.view)
            controller.didMove(toParentViewController: holder)
            holder.setOverrideTraitCollection(UITraitCollection(preferredContentSizeCategory: text), forChildViewController: controller)
            window.rootViewController = holder
        }
        else {
            window.rootViewController = controller
        }
        window.isHidden = false
        controller.view.frame = window.bounds
        if rightToLeft {
            controller.view.forceRightToLeft()
        }
        // Twice: the tiles and the QR card take their shape from the width the first pass gives them.
        for _ in 0..<2 {
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
        }
        self.window = window
    }

    private func useLanguage(_ language: String) {
        if let bundle = Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)) {
            Bundle.setLanguageBundle(bundle)
        }
    }

    private func frame(_ identifier: String, in view: UIView) -> CGRect {
        guard let found = view.firstSubview(withAccessibilityIdentifier: identifier) else {
            XCTFail("no \(identifier) on My profile")
            return .zero
        }
        return found.convert(found.bounds, to: view)
    }

    private func tiles(of controller: ProfileMainController) -> AirYouTiles {
        var view: UIView? = controller.shareTile
        while let next = view, !(next is AirYouTiles) {
            view = next.superview
        }
        return view as? AirYouTiles ?? AirYouTiles(tiles: [])
    }

    private func item(_ controller: ProfileMainController, _ identifier: String) -> AirYouMoreItem {
        return controller.moreItems.first { $0.identifier == identifier }
            ?? AirYouMoreItem(identifier: identifier, title: "", isEnabled: false) { XCTFail("no \(identifier) in More") }
    }

    /// What `controller` presents, gone.
    private func dismissPresented(by controller: UIViewController, file: StaticString = #file, line: UInt = #line) {
        controller.dismiss(animated: false, completion: nil)
        waitUntil({ controller.presentedViewController == nil }, file: file, line: line)
    }

    /// Runs the main loop until `condition` holds. The timeout is generous because a presentation or a dismissal is
    /// animated and the whole suite runs on a loaded machine; it returns as soon as the condition holds.
    private func waitUntil(timeout: TimeInterval = 20, _ condition: () -> Bool, file: StaticString = #file, line: UInt = #line) {
        let end = Date().addingTimeInterval(timeout)
        while !condition() && Date() < end {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(condition(), "not in \(timeout) s", file: file, line: line)
    }
}

/// A brightness of the test: the screen of the simulator is never touched.
final class FakeBrightness: AirScreenBrightness {
    var brightness: CGFloat

    init(_ brightness: CGFloat) {
        self.brightness = brightness
    }
}

private extension UIView {
    /// Every label inside, this view's own first.
    func labels() -> [UILabel] {
        return ((self as? UILabel).map { [$0] } ?? []) + subviews.flatMap { $0.labels() }
    }

    func firstSubview(withAccessibilityIdentifier identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for view in subviews {
            if let found = view.firstSubview(withAccessibilityIdentifier: identifier) {
                return found
            }
        }
        return nil
    }
}
