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
    /// KHANDAQ (task 18, I6): the level of notifications, pinned by its raw key, since its setter also writes what the
    /// push extension reads; without it the level follows the preview switch pinned below (Normal).
    private static let levelKey = "user-info/notification-level"
    private var levelBefore: Any?
    /// KHANDAQ (NET-04): Use IPv6 and Find contacts on the local network, pinned on (a new profile's) by their raw keys.
    private static let switchKeys = ["user-info/ipv6-enabled", "user-info/local-discovery-enabled"]
    private var switchesBefore: [Any?] = []
    private var languageBefore: String?
    private var directionBefore: [UISemanticContentAttribute] = []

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
        levelBefore = UserDefaults.standard.object(forKey: SettingsScreensSnapshotTest.levelKey)
        UserDefaults.standard.removeObject(forKey: SettingsScreensSnapshotTest.levelKey)
        defaults.chatSoundsEnabled = true
        defaults.soundSet = .drops
        defaults.autodownloadImages = .UsingWiFi
        defaults.UDPEnabled = true
        switchesBefore = SettingsScreensSnapshotTest.switchKeys.map { UserDefaults.standard.object(forKey: $0) }
        for key in SettingsScreensSnapshotTest.switchKeys {
            UserDefaults.standard.set(true, forKey: key)
        }
        defaults.LongerbgMode = false
        UserDefaults.standard.set(false, forKey: SettingsScreensSnapshotTest.callAudioOffKey)
        // The Language row names the language in effect; the strings of these snapshots are English.
        languageBefore = UserDefaults.standard.string(forKey: AppLanguage.storageKey)
        UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
        // And its direction, whatever language another run left in the shared test app at launch (AppLanguage
        // gives the views the direction of an Arabic one, through TestViewDirection): these snapshots are drawn left to
        // right.
        directionBefore = [TestViewDirection.views, TestViewDirection.tables,
                           TestViewDirection.collections]
        TestViewDirection.views = .forceLeftToRight
        TestViewDirection.tables = .forceLeftToRight
        TestViewDirection.collections = .forceLeftToRight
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
        if let level = levelBefore {
            UserDefaults.standard.set(level, forKey: SettingsScreensSnapshotTest.levelKey)
        } else {
            UserDefaults.standard.removeObject(forKey: SettingsScreensSnapshotTest.levelKey)
        }
        levelBefore = nil
        for (key, value) in zip(SettingsScreensSnapshotTest.switchKeys, switchesBefore) {
            UserDefaults.standard.set(value, forKey: key)
        }
        switchesBefore = []
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    func testSettings() {
        // KHANDAQ (redesign v2, C11 `settings`): the profile card of a profile named Amina, our node online, the ID not
        // there yet (the QR code at rest).
        let user = OCTSubmanagerUserMock()
        try? user.setUserName("Amina")
        let controller = SettingsMainController(theme: theme, submanagerObjects: nil, submanagerUser: user)
        controller.networkState = { .direct }
        host(controller, size: CGSize(width: 390, height: 900), style: .light)
        verifyView(controller.view)
    }

    func testAppearance() {
        let controller = AirAppearanceController()
        // Tall enough for the text settings, the interface size, the faces per script, the chat list and their preview
        // (task 16, stage 4), the theme cards, the black switch and Restore (stage 2b), Chat wallpaper (stage 3), and
        // Export appearance and Import appearance over Restore (stage 5).
        host(controller, size: CGSize(width: 390, height: 1820), style: .light)
        plateTheQuotes(in: controller.view)
        verifyView(controller.view)
    }

    /// The largest interface size: every role of the screen at 150 %, the message size as it was.
    func testAppearanceAtTheLargestInterfaceSize() {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        var text = AppearanceText()
        text.interfaceSize = KQTypeScaleTokens.interfaceMax
        ThemeAppearance.chooseText(text, announce: false)
        let controller = AirAppearanceController()
        host(controller, size: CGSize(width: 390, height: 2484), style: .light)
        plateTheQuotes(in: controller.view)
        verifyView(controller.view)
        ThemeAppearance.closeProfile()
    }

    func testAppearanceInTheDarkOnTheNarrowestPhone() {
        let controller = AirAppearanceController()
        let width: CGFloat = 320
        host(controller, size: CGSize(width: width, height: 1940), style: .dark)

        let segment = controller.themeControl
        XCTAssertFalse(segment.isStacked, "the three themes no longer fit on one line at 320 points")
        let frame = segment.convert(segment.bounds, to: controller.view)
        XCTAssertGreaterThanOrEqual(frame.minX, KQSpace.x16 - 0.5)
        XCTAssertLessThanOrEqual(frame.maxX, width - KQSpace.x16 + 0.5)
        plateTheQuotes(in: controller.view)
        FBSnapshotVerifyView(controller.view, identifier: "dark-320")
    }

    /// KHANDAQ (task 16, stage 2b): Appearance in every theme on every side, as the profile's theme draws it: the mode,
    /// the cards with the ring on the theme in force, the black switch and the conversation of the text preview, drawn
    /// by the real bubbles; in English left to right and in Arabic right to left. At one pixel a point, so the 36
    /// pictures stay small in the repository; Air stands at full size in the tests above.
    func testAppearanceInEveryThemeOnEverySide() {
        defer {
            ThemeAppearance.closeProfile()
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            TestViewDirection.views = .forceLeftToRight
        }
        for language in ["en", "ar"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight
            for theme in KQPalette.themes {
                for side in KQPalette.sides {
                    let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1, "theme": theme,
                                                   "mode": side == "light" ? "light" : "dark", "black": side == "black"]
                    guard let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) else {
                        XCTFail("\(document) is no JSON")
                        continue
                    }
                    ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                    XCTAssertEqual(KQPalette.current, KQPalette(theme: theme, black: side == "black"))
                    let controller = AirAppearanceController()
                    host(controller, size: CGSize(width: 390, height: 820), style: side == "light" ? .light : .dark)
                    if language == "ar" {
                        controller.view.forceRightToLeft()
                        controller.view.setNeedsLayout()
                        controller.view.layoutIfNeeded()
                    }
                    verifyAtOnePixelAPoint(controller.view, identifier: "\(language)-\(theme)-\(side)")
                    window?.isHidden = true
                    window = nil
                }
            }
        }
    }

    /// KHANDAQ (18.12.2026): the quote of a conversation's preview (ChatReplyQuoteView: the reply glyph, the name, words
    /// of Arabic and Latin) as a plate of its frame. These pictures are of the appearance (the themes, the sides, the
    /// wallpapers, the sizes): they keep where each quote stands and how large it is; its glyphs, radius and reply glyph
    /// are checked by the pictures of the bubbles (AirEntryTextCellSnapshotTest, ChatPreviewSnapshotTest).
    private func plateTheQuotes(in root: UIView) {
        func quotes(_ view: UIView) -> [UIView] {
            return view.subviews.flatMap { ($0 is ChatReplyQuoteView ? [$0] : []) + quotes($0) }
        }
        for quote in quotes(root) where !quote.isHidden {
            let plate = UIView(frame: quote.bounds)
            plate.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            plate.backgroundColor = UIColor(red: 0.5, green: 0.5, blue: 0.5, alpha: 1)
            plate.isUserInteractionEnabled = false
            quote.addSubview(plate)
        }
    }

    /// A picture of `view` at one pixel a point, compared as the snapshots are.
    private func verifyAtOnePixelAPoint(_ view: UIView, identifier: String) {
        plateTheQuotes(in: view)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        // As the snapshots draw a view: its layers as they are, in the colours its window resolved.
        let picture = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        let scale = UIScreen.main.scale
        let frame = UIImageView(image: picture)
        frame.frame = CGRect(x: 0, y: 0, width: picture.size.width / scale, height: picture.size.height / scale)
        FBSnapshotVerifyView(frame, identifier: identifier)
    }

    /// KHANDAQ (task 16, stage 2b, part 3): Your colours at a warning, in English left to right and in Arabic right to
    /// left, on the light side (a bubble of ours no ink reads on: Fix only, Apply waits and says why; an accent too near
    /// the keyboard focus) and on the dark side (an accent too near a message on its way, Fix and Keep), with a swatch
    /// of theirs chosen on both sides.
    func testYourColoursAtAWarning() {
        defer {
            ThemeAppearance.closeProfile()
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            TestViewDirection.views = .forceLeftToRight
        }
        for language in ["en", "ar"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight
            for dark in [false, true] {
                let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1, "theme": "air",
                                               "mode": dark ? "dark" : "light"]
                guard let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) else {
                    XCTFail("\(document) is no JSON")
                    continue
                }
                ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                let controller = AirYourColoursController()
                controller.derivesAtOnce = true
                controller.announcesChanges = false
                host(controller, size: CGSize(width: 390, height: 1500), style: dark ? .dark : .light)
                controller.chooseSwatch(.bubbleOther, index: 7)
                if dark {
                    controller.chooseOther(.accent, colour: 0xE0A030FF)
                } else {
                    controller.chooseOther(.bubbleOwn, colour: 0x777777FF)
                    controller.chooseOther(.accent, colour: 0x2A6FDBFF)
                }
                XCTAssertEqual(controller.editsDark, dark)
                XCTAssertFalse(controller.lines.isEmpty, "a warning stands")
                if language == "ar" {
                    controller.view.forceRightToLeft()
                }
                controller.view.setNeedsLayout()
                controller.view.layoutIfNeeded()
                controller.view.layoutIfNeeded()
                plateTheQuotes(in: controller.view)
                FBSnapshotVerifyView(controller.view, identifier: "\(language)-\(dark ? "dark" : "light")")
                window?.isHidden = true
                window = nil
            }
        }
    }

    /// KHANDAQ (task 16, stage 3): Chat wallpaper at a line of the fit, in English left to right and in Arabic right to
    /// left, on the light and the dark side of High contrast: honeycomb at full intensity and +20 % brightness, the
    /// brightness moved to +4 % for the light theme with Set back beside it, the sliders of a pattern and the bar up.
    func testChatWallpaperAtAFitLine() {
        defer {
            ThemeAppearance.closeProfile()
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            TestViewDirection.views = .forceLeftToRight
        }
        for language in ["en", "ar"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight
            for dark in [false, true] {
                let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1, "theme": "contrast",
                                               "mode": dark ? "dark" : "light"]
                guard let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) else {
                    XCTFail("\(document) is no JSON")
                    continue
                }
                ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                let controller = AirChatWallpaperController()
                controller.announcesChanges = false
                host(controller, size: CGSize(width: 390, height: 1440), style: dark ? .dark : .light)
                if language == "ar" {
                    controller.view.forceRightToLeft()
                }
                controller.choose(.pattern("honeycomb"))
                controller.choose(.intensity, 1)
                controller.choose(.brightness, 0.2)
                XCTAssertEqual(controller.moves.map { $0.to }, [0.04], "the brightness moves")
                let brightness = controller.sliders.first { $0.setting == .brightness }
                XCTAssertEqual(AppLanguage.current, language)
                XCTAssertEqual(brightness?.valueLabel.text, AirWallpaperSetting.brightness.words(0.04, language: language),
                               "the value in the digits of the app's language")
                if language == "ar" {
                    XCTAssertEqual(brightness?.valueLabel.text?.contains("٤"), true, "Arabic-Indic digits in Arabic")
                }
                XCTAssertFalse(controller.bar.isHidden, "a warning never holds Apply")
                controller.view.setNeedsLayout()
                controller.view.layoutIfNeeded()
                controller.view.layoutIfNeeded()
                plateTheQuotes(in: controller.view)
                FBSnapshotVerifyView(controller.view, identifier: "\(language)-\(dark ? "dark" : "light")")
                window?.isHidden = true
                window = nil
            }
        }
    }

    /// KHANDAQ (task 16, stage 3, part 2): a chat's own wallpaper on its screen, titled with the chat's name: Solid colour
    /// chosen with the ground swatches of Your colours and Other colour, Brightness, Reset for this chat at the bottom
    /// and the bar up; in English and Arabic, light and dark.
    func testAChatsWallpaperWithItsSolidColour() {
        defer {
            ThemeAppearance.closeProfile()
            ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            TestViewDirection.views = .forceLeftToRight
        }
        let key = String(repeating: "2B6B", count: 16)
        for language in ["en", "ar"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight
            for dark in [false, true] {
                let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1, "mode": dark ? "dark" : "light",
                                               "chats": [key: ["kind": "pattern", "pattern": "arcs"]]]
                guard let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) else {
                    XCTFail("\(document) is no JSON")
                    continue
                }
                ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                // The bars in the profile's theme, as the app sets them when a profile opens (AppCoordinator).
                ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
                let controller = AirChatWallpaperController(chat: ChatWallpaperTarget(key: key, name: "Amina", isThere: { true }))
                controller.announcesChanges = false
                // In a navigation stack, so its title, the chat's name, shows.
                host(UINavigationController(rootViewController: controller), size: CGSize(width: 390, height: 1620),
                     style: dark ? .dark : .light)
                if language == "ar" {
                    controller.view.forceRightToLeft()
                }
                controller.choose(.solid)
                controller.chooseSwatch(4)
                controller.choose(.brightness, -0.04)
                XCTAssertEqual(controller.tile, .solid)
                XCTAssertFalse(controller.bar.isHidden, "the bar from the first change on")
                XCTAssertFalse(controller.resetButton.isHidden || controller.resetButton.superview?.superview?.isHidden == true,
                               "Reset for this chat while the chat has its own entry")
                guard let shown = window else {
                    XCTFail("no window")
                    continue
                }
                shown.setNeedsLayout()
                shown.layoutIfNeeded()
                shown.layoutIfNeeded()
                plateTheQuotes(in: shown)
                FBSnapshotVerifyView(shown, identifier: "\(language)-\(dark ? "dark" : "light")")
                window?.isHidden = true
                window = nil
            }
        }
    }

    /// KHANDAQ (task 16, stage 3): the conversation of the text settings, the real bubbles, on every wallpaper at its
    /// default settings (None, Gradient, Radial, the nine patterns) in light, dark and black, in English and Arabic. At
    /// one pixel a point, as the matrix of themes.
    func testAConversationOnEveryWallpaper() {
        defer {
            ThemeAppearance.closeProfile()
            Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set("en", forKey: AppLanguage.storageKey)
            TestViewDirection.views = .forceLeftToRight
        }
        let cell = CGSize(width: 220, height: 400)
        let columns = 4
        // Your photo draws a picture of the person's (ChatPhotoTests draws one made by the test).
        let kinds = AirWallpaperTileKind.all.filter { $0 != .photo }
        let rows = (kinds.count + columns - 1) / columns
        for language in ["en", "ar"] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            TestViewDirection.views = language == "ar" ? .forceRightToLeft : .forceLeftToRight
            for side in KQPalette.sides {
                let document: [String: Any] = ["format": AppearanceDocument.format, "version": 1,
                                               "mode": side == "light" ? "light" : "dark", "black": side == "black"]
                guard let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) else {
                    XCTFail("\(document) is no JSON")
                    continue
                }
                ThemeAppearance.openProfile(stored: String(decoding: data, as: UTF8.self), before: .system) { _ in }
                let holder = UIViewController()
                holder.loadViewIfNeeded()
                holder.view.backgroundColor = KQColor.bg
                for (index, kind) in kinds.enumerated() {
                    let preview = AirWallpaperPreview()
                    preview.wallpaper.shown = kind.background(AirWallpaperSettings())
                    preview.frame = CGRect(x: CGFloat(index % columns) * (cell.width + KQSpace.x8),
                                           y: CGFloat(index / columns) * (cell.height + KQSpace.x8),
                                           width: cell.width, height: cell.height)
                    holder.view.addSubview(preview)
                }
                let size = CGSize(width: CGFloat(columns) * (cell.width + KQSpace.x8) - KQSpace.x8,
                                  height: CGFloat(rows) * (cell.height + KQSpace.x8) - KQSpace.x8)
                host(holder, size: size, style: side == "light" ? .light : .dark)
                if language == "ar" {
                    holder.view.forceRightToLeft()
                    holder.view.setNeedsLayout()
                    holder.view.layoutIfNeeded()
                }
                verifyAtOnePixelAPoint(holder.view, identifier: "\(language)-\(side)")
                window?.isHidden = true
                window = nil
            }
        }
    }

    /// KHANDAQ (task 16, stage 4): the preview of the text settings at the largest message size with the largest
    /// system text size, the clamp itself: the bubbles, the quote, the times and the statuses, none of them cut.
    func testTheTextPreviewAtTheLargestSizeWithTheLargestScale() {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        defer { ThemeAppearance.closeProfile() }
        ThemeAppearance.chooseText(AppearanceText(messageSize: 2, heavier: false, spacing: .normal), announce: false)
        let host = UIViewController()
        let holder = UIViewController()
        holder.addChildViewController(host)
        holder.view.addSubview(host.view)
        host.didMove(toParentViewController: holder)
        holder.setOverrideTraitCollection(
            UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge), forChildViewController: host)
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 375, height: 1400))
        shown.overrideUserInterfaceStyle = .light
        shown.rootViewController = holder
        shown.isHidden = false
        defer { shown.isHidden = true }
        let preview = AirTypePreview()
        host.view.addSubview(preview)
        preview.fill()
        let size = preview.sizeThatFits(CGSize(width: 375, height: CGFloat.greatestFiniteMagnitude))
        preview.frame = CGRect(origin: .zero, size: size)
        preview.backgroundColor = KQColor.bg
        preview.layoutIfNeeded()
        XCTAssertEqual(preview.traitCollection.preferredContentSizeCategory, .accessibilityExtraExtraExtraLarge)
        plateTheQuotes(in: preview)
        FBSnapshotVerifyView(preview, identifier: "largest")
    }

    /// KHANDAQ (task 16, stage 4): the preview in the system's face for Latin and Cyrillic and Naskh for Arabic: our
    /// words in the test's English in the system's face, Amina's Arabic with its marks in Naskh, our own words of the
    /// app (the name in the quote, the times) still Plex.
    func testTheTextPreviewInTheSystemsLatinAndNaskh() {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        defer { ThemeAppearance.closeProfile() }
        ThemeAppearance.chooseText(AppearanceText(latin: "system", arabic: "naskh"), announce: false)
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 375, height: 600))
        shown.overrideUserInterfaceStyle = .light
        shown.isHidden = false
        defer { shown.isHidden = true }
        let preview = AirTypePreview()
        shown.addSubview(preview)
        preview.fill()
        let size = preview.sizeThatFits(CGSize(width: 375, height: CGFloat.greatestFiniteMagnitude))
        preview.frame = CGRect(origin: .zero, size: size)
        preview.backgroundColor = KQColor.bg
        preview.layoutIfNeeded()
        plateTheQuotes(in: preview)
        FBSnapshotVerifyView(preview, identifier: "system-naskh")
    }

    func testNotifications() {
        let controller = AirNotificationsController()
        // The system state is pinned: the simulator's own would make the picture depend on it.
        controller.readSystemState = { $0(SystemNotificationState(authorization: .authorized, sound: .enabled)) }
        // KHANDAQ (redesign v2, C11 `notify`): the whole page, down to Groups.
        host(controller, size: CGSize(width: 390, height: 1040), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testSounds() {
        let controller = AirSoundsController()
        host(controller, size: CGSize(width: 390, height: 360), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testChats() {
        // KHANDAQ (task 43): Mirror video messages as a new profile has it, off, not what the simulator keeps.
        let defaults = UserDefaultsManager()
        let mirror = defaults.mirrorVideoMessages
        defaults.mirrorVideoMessages = false
        defer {
            defaults.mirrorVideoMessages = mirror
        }
        let controller = AirChatsController(submanagerObjects: nil)
        // KHANDAQ (task 27): the hint of Hide emoji of living beings says what the rules hide; it takes six lines.
        // KHANDAQ (X-6): Text formatting and Colored names in groups under it.
        // KHANDAQ (task 43, SET-16): then Mirror video messages, its card and the three lines of its note under it, the
        // last whole with the margin under it (at 660 it was cut in half).
        // KHANDAQ (MSG-45, task 52): then Double-tap reaction, its card and the two lines of its note under it, whole
        // with the same margin (at 720 the card was cut).
        host(controller, size: CGSize(width: 390, height: 840), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testDataAndStorage() {
        let controller = AirDataStorageController()
        host(controller, size: CGSize(width: 390, height: 360), style: .light)
        FBSnapshotVerifyView(controller.view)
    }

    func testCalls() {
        // The rows as a new profile has them (CALL-05): High, both switches on, HD; not what the simulator keeps. The
        // camera gives Full HD, as the camera of a phone does (task 55); the simulator has none that does.
        let suiteName = "khandaq.tests.calls-snapshot"
        UserDefaults().removePersistentDomain(forName: suiteName)
        defer { UserDefaults().removePersistentDomain(forName: suiteName) }
        let controller = AirCallsController()
        controller.defaults = UserDefaults(suiteName: suiteName)!
        controller.fullHdAvailable = { true }
        host(controller, size: CGSize(width: 390, height: 820), style: .light)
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
        // KHANDAQ (NET-03, NET-04): Use IPv6 and Find contacts on the local network under Use UDP; taller to keep
        // Restore default network settings in the picture.
        let controller = SettingsAdvancedController(theme: theme)
        // KHANDAQ (task 45, NET-08): Bootstrap nodes as a new profile has it, Built-in, not what the simulator keeps;
        // 80 points taller for its card, so what the picture held under it stays in it.
        controller.ownNodesStore = OwnNodesStore(support: FileManager.default.temporaryDirectory
            .appendingPathComponent("no-own-nodes-\(UUID().uuidString)", isDirectory: true))
        host(controller, size: CGSize(width: 390, height: 800), style: .light)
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
