// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Settings (redesign stage 3, E18): the list of sections, Appearance with the theme segment (also dark on
 the narrowest phone, where the segment still fits on one line), Notifications, Sounds, Chats, Data and storage, Calls,
 Profile transfer, Network and Help (task 19C, SET-06). The stored values the screens show are pinned for the run and
 put back afterwards.
 */
class SettingsScreensSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?
    private var stored: (groupEvents: Bool, preview: Bool, attachments: UserDefaultsManager.AutodownloadImages,
                         udp: Bool, longerBackground: Bool, callAudioOff: Bool, chatSounds: Bool, soundSet: SoundSet)?
    private static let callAudioOffKey = "KhandaqCallAudioVPIODisabled"
    private var languageBefore: String?

    override func setUp() {
        super.setUp()
        let defaults = UserDefaultsManager()
        stored = (defaults.groupShowSystemMessages, defaults.showNotificationPreview,
                  defaults.autodownloadImages, defaults.UDPEnabled, defaults.LongerbgMode,
                  UserDefaults.standard.bool(forKey: SettingsScreensSnapshotTest.callAudioOffKey), defaults.chatSoundsEnabled,
                  defaults.soundSet)
        // The theme of the system, as before a profile opens (the test host may have opened one). Not through
        // ThemeAppearance.preference on purpose: its setter would rebuild the app around the tests.
        ThemeAppearance.closeProfile()
        defaults.groupShowSystemMessages = false
        defaults.showNotificationPreview = true
        defaults.chatSoundsEnabled = true
        defaults.soundSet = .drops
        defaults.autodownloadImages = .UsingWiFi
        defaults.UDPEnabled = true
        defaults.LongerbgMode = false
        UserDefaults.standard.set(false, forKey: SettingsScreensSnapshotTest.callAudioOffKey)
        // The Language row names the language in effect; the strings of these snapshots are English.
        languageBefore = UserDefaults.standard.string(forKey: AppLanguage.storageKey)
        UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        if let stored = stored {
            let defaults = UserDefaultsManager()
            defaults.groupShowSystemMessages = stored.groupEvents
            defaults.showNotificationPreview = stored.preview
            defaults.chatSoundsEnabled = stored.chatSounds
            defaults.soundSet = stored.soundSet
            defaults.autodownloadImages = stored.attachments
            defaults.UDPEnabled = stored.udp
            defaults.LongerbgMode = stored.longerBackground
            UserDefaults.standard.set(stored.callAudioOff, forKey: SettingsScreensSnapshotTest.callAudioOffKey)
        }
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        super.tearDown()
    }

    func testSettings() {
        let controller = SettingsMainController(theme: theme, submanagerObjects: nil)
        host(controller, size: CGSize(width: 390, height: 900), style: .light)
        verifyView(controller.view)
    }

    func testAppearance() {
        let controller = AirAppearanceController()
        host(controller, size: CGSize(width: 390, height: 420), style: .light)
        verifyView(controller.view)
    }

    func testAppearanceInTheDarkOnTheNarrowestPhone() {
        let controller = AirAppearanceController()
        let width: CGFloat = 320
        host(controller, size: CGSize(width: width, height: 420), style: .dark)

        let segment = controller.themeControl
        XCTAssertFalse(segment.isStacked, "the three themes no longer fit on one line at 320 points")
        let frame = segment.convert(segment.bounds, to: controller.view)
        XCTAssertGreaterThanOrEqual(frame.minX, KQSpace.x16 - 0.5)
        XCTAssertLessThanOrEqual(frame.maxX, width - KQSpace.x16 + 0.5)
        FBSnapshotVerifyView(controller.view, identifier: "dark-320")
    }

    func testNotifications() {
        let controller = AirNotificationsController()
        // The system state is pinned: the simulator's own would make the picture depend on it.
        controller.readSystemState = { $0(SystemNotificationState(authorization: .authorized, sound: .enabled)) }
        host(controller, size: CGSize(width: 390, height: 560), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testSounds() {
        let controller = AirSoundsController()
        host(controller, size: CGSize(width: 390, height: 360), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testChats() {
        let controller = AirChatsController(submanagerObjects: nil)
        host(controller, size: CGSize(width: 390, height: 240), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testDataAndStorage() {
        let controller = AirDataStorageController()
        host(controller, size: CGSize(width: 390, height: 360), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testCalls() {
        let controller = AirCallsController()
        host(controller, size: CGSize(width: 390, height: 200), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testHelp() {
        let controller = AirHelpController()
        host(controller, size: CGSize(width: 390, height: 200), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testTransfer() {
        let controller = AirTransferController()
        host(controller, size: CGSize(width: 390, height: 280), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testNetwork() {
        let controller = SettingsAdvancedController(theme: theme)
        host(controller, size: CGSize(width: 390, height: 560), style: .light)
        verifyView(controller.view)
    }

    /// In a window of its own, so the theme reaches every view as it does in the app.
    private func host(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        // A label that wraps settles on the second pass, as it does in the app on the next frame.
        controller.view.layoutIfNeeded()
        self.window = window
    }
}
