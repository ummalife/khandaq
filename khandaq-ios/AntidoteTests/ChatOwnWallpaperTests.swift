// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 2, design/DESIGN.md "A wallpaper for one chat, in detail"): a chat's own wallpaper.
/// The conversation of a chat with its own entry draws it and another chat draws the wallpaper of every chat; the chat's
/// screen opens on what the chat draws, Apply writes that chat's entry only, Reset for this chat removes it at once; the
/// conversation, the corners of its pictures and the dossier's row follow at once; a swatch writes both sides and Other
/// colour the side in force, a solid colour that blends has a warning row per side with Fix; a removed contact and a
/// left or deleted group take their entry, a cleared history and a deleted chat of a contact who stays keep it; the
/// dossiers' rows, the chat list's menu and a person's on the Contacts page (inbox #242); and nothing is written once
/// the chat or its managers went. Every conversation is taken out of its window and checked gone before its managers go
/// (#893).
///
/// With TEST_RUNNER_WALLPAPER_SHOTS set to a folder, pictures for the eyes are written there: two conversations side by
/// side (one on its own wallpaper, one on that of every chat), the dossiers with their row, and the chat list's menu
/// (a marker file asks the run's script for a screenshot of the simulator, since the menu is the system's).
final class ChatOwnWallpaperTests: XCTestCase {
    private static let amina = String(repeating: "2B6B", count: 16)
    private static let bilal = String(repeating: "7C1D", count: 16)
    private static let omar = String(repeating: "5E9A", count: 16)
    private static let group = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"

    private var windows: [UIWindow] = []
    private var kept: [AnyObject] = []
    private var directories: [URL] = []
    /// The window of the test host that was key before a test's own: key again after it.
    private var previousKeyWindow: UIWindow?

    private var shots: URL? {
        return ProcessInfo.processInfo.environment["WALLPAPER_SHOTS"].map { URL(fileURLWithPath: $0) }
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        previousKeyWindow?.makeKey()
        previousKeyWindow = nil
        UIView.setAnimationsEnabled(true)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
        language("en")
        super.tearDown()
    }

    // MARK: - The profile's document

    /// What a profile saved, counted.
    private final class Store {
        var kept: String?
        var saves = 0
    }

    @discardableResult
    private func open(_ document: [String: Any], wallpapers: URL? = nil) throws -> Store {
        var object = document
        object["format"] = AppearanceDocument.format
        let store = Store()
        store.kept = String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
                            as: UTF8.self)
        ThemeAppearance.openProfile(stored: store.kept, before: .system, wallpapers: wallpapers) { json in
            store.kept = json
            store.saves += 1
        }
        return store
    }

    private func object(_ json: String?) throws -> [String: Any] {
        let data = try XCTUnwrap(json?.data(using: .utf8), "nothing stored")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func chats(_ store: Store) throws -> [String: Any] {
        return try object(store.kept)["chats"] as? [String: Any] ?? [:]
    }

    /// The language as the app sets it: the bundle, the views, lists and bars, and the direction of the windows (a
    /// window made later takes it in keyWindow).
    private func language(_ code: String) {
        AppLanguage.set(code)
    }

    private func hex(_ value: UInt32) -> String {
        return String(format: "#%08x", value)
    }

    /// A window of the test's own, key and visible as the app's is (a push completes there), and laid out.
    private func keyWindow(height: CGFloat = 844, style: UIUserInterfaceStyle = .light,
                           root: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: height)
        window.overrideUserInterfaceStyle = style
        window.rootViewController = root
        if previousKeyWindow == nil {
            previousKeyWindow = scene.windows.first { $0.isKeyWindow && $0 !== window }
        }
        window.makeKeyAndVisible()
        AppLanguage.applyDirection(to: window)
        window.layoutIfNeeded()
        return window
    }

    /// Back, as the navigation's button does, and the turns of the main loop until `screen` is on top (two seconds at
    /// most): a push in flight finishes first.
    private func pop(_ navigation: UINavigationController, to screen: UIViewController) {
        let deadline = Date().addingTimeInterval(2)
        while navigation.transitionCoordinator != nil, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        navigation.popViewController(animated: false)
        while navigation.topViewController !== screen, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        navigation.view.layoutIfNeeded()
    }

    /// Waits up to two seconds for `object` to go, as a screen goes once the turns of the main loop that held it ran.
    private func waitGone(_ object: () -> AnyObject?) {
        let deadline = Date().addingTimeInterval(2)
        while object() != nil, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    // MARK: - The screen

    private func target(_ key: String, name: String = "Amina", there: @escaping () -> Bool = { true }) -> ChatWallpaperTarget {
        return ChatWallpaperTarget(key: key, name: name, isThere: there)
    }

    /// The chat's screen in a window of its own, pushed over a screen in a navigation stack.
    private func screen(_ chat: ChatWallpaperTarget?, style: UIUserInterfaceStyle = .light,
                        rightToLeft: Bool = false) -> AirChatWallpaperController {
        let controller = AirChatWallpaperController(chat: chat)
        controller.announcesChanges = false
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 1700))
        window.overrideUserInterfaceStyle = style
        let navigation = UINavigationController(rootViewController: UIViewController())
        window.rootViewController = navigation
        window.isHidden = false
        navigation.pushViewController(controller, animated: false)
        // The pushed screen is in the window, with the window's traits, once the window laid itself out.
        window.layoutIfNeeded()
        if rightToLeft {
            controller.view.forceRightToLeft()
        }
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        windows.append(window)
        return controller
    }

    /// Whether a view stands on the screen: in a window, neither it nor a view around it hidden.
    private func isShown(_ view: UIView) -> Bool {
        guard view.window != nil else {
            return false
        }
        var node: UIView? = view
        while let current = node {
            if current.isHidden || current.alpha == 0 {
                return false
            }
            node = current.superview
        }
        return true
    }

    // MARK: - Opening

    /// The chat's screen opens on what the chat draws: its own entry with Reset for this chat, else the wallpaper of
    /// every chat without it; titled with the chat's name; Solid colour last among its tiles.
    func testTheChatsScreenOpensOnWhatTheChatDraws() throws {
        try open(["mode": "light", "background": ["kind": "pattern", "pattern": "khatam"],
                  "chats": [ChatOwnWallpaperTests.amina.lowercased(): ["kind": "gradient", "gradient": "radial"]]])
        let own = screen(target(ChatOwnWallpaperTests.amina))
        XCTAssertEqual(own.title, "Amina")
        XCTAssertEqual(own.shown, .gradient(radial: true))
        XCTAssertTrue(try XCTUnwrap(own.tiles.first { $0.kind == .gradient(radial: true) }).isMarked)
        XCTAssertTrue(own.hasOwnEntry)
        XCTAssertTrue(isShown(own.resetButton), "Reset for this chat while the chat has its own entry")
        XCTAssertTrue(own.bar.isHidden)
        // KHANDAQ (redesign v2, C11 `wallpaper`): Solid colour is the last tile; Your photo is the row under them.
        XCTAssertEqual(own.tiles.map { $0.kind }, AirWallpaperTileKind.all.filter { $0 != .photo } + [.solid],
                       "Solid colour last of the tiles")

        let other = screen(target(ChatOwnWallpaperTests.bilal, name: "Bilal"))
        XCTAssertEqual(other.title, "Bilal")
        XCTAssertEqual(other.shown, .pattern("khatam"), "the wallpaper of every chat")
        XCTAssertFalse(other.hasOwnEntry)
        XCTAssertFalse(isShown(other.resetButton), "no Reset for this chat without an entry of its own")
        XCTAssertTrue(other.bar.isHidden)
    }

    // MARK: - Apply and Reset

    /// Apply on a chat's screen writes that chat's entry only: under the key in upper case, the other spelling gone,
    /// the entry's unknown keys kept; the wallpaper of every chat, the other chats and the rest of the document as
    /// they were. Nothing once the chat went.
    func testApplyOnAChatsScreenWritesOnlyThatChatsEntry() throws {
        let background: [String: Any] = ["kind": "pattern", "pattern": "dots", "x-entry": "kept"]
        let store = try open(["mode": "light", "x-top": 1, "background": background,
                              "chats": [ChatOwnWallpaperTests.amina.lowercased(): ["kind": "pattern", "pattern": "dots", "later": 1],
                                        ChatOwnWallpaperTests.bilal: ["kind": "none"]]])
        let controller = screen(target(ChatOwnWallpaperTests.amina))
        controller.choose(.pattern("zellij"))
        XCTAssertEqual(store.saves, 0, "a tile writes nothing")
        XCTAssertTrue(controller.apply())
        XCTAssertEqual(store.saves, 1)
        let written = try object(store.kept)
        XCTAssertEqual(written["x-top"] as? Int, 1)
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(written["background"] as? [String: Any])),
                       NSDictionary(dictionary: background), "the wallpaper of every chat as it was")
        let chats = try self.chats(store)
        XCTAssertEqual(Set(chats.keys), [ChatOwnWallpaperTests.amina, ChatOwnWallpaperTests.bilal])
        let entry = try XCTUnwrap(chats[ChatOwnWallpaperTests.amina] as? [String: Any])
        XCTAssertEqual(Set(entry.keys), ["kind", "pattern", "intensity", "scale", "brightness", "later"])
        XCTAssertEqual(entry["pattern"] as? String, "zellij")
        XCTAssertEqual(entry["later"] as? Int, 1)
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(chats[ChatOwnWallpaperTests.bilal] as? [String: Any])),
                       NSDictionary(dictionary: ["kind": "none"]))
        XCTAssertEqual(ThemeAppearance.background, KQBackgrounds.read(background))
        XCTAssertEqual(ThemeAppearance.background(forChat: ChatOwnWallpaperTests.amina), .pattern("zellij"))
        XCTAssertTrue(controller.bar.isHidden)
        XCTAssertTrue(isShown(controller.resetButton), "the chat has its own entry now")

        // The chat went while its screen was open: Apply writes nothing.
        var there = true
        let gone = screen(target(ChatOwnWallpaperTests.bilal, name: "Bilal", there: { there }))
        gone.choose(.pattern("arcs"))
        there = false
        XCTAssertFalse(gone.apply())
        XCTAssertEqual(store.saves, 1, "a chat that went is not written")
        XCTAssertEqual(ThemeAppearance.background(forChat: ChatOwnWallpaperTests.bilal), KQBackground.none)
    }

    /// Reset for this chat acts at once, without a question: every spelling of the key goes, the screen stays and shows
    /// the wallpaper of every chat, the bar and Reset go.
    func testResetForThisChatRemovesItAtOnce() throws {
        let store = try open(["mode": "light", "background": ["kind": "pattern", "pattern": "khatam"],
                              "chats": [ChatOwnWallpaperTests.amina.lowercased(): ["kind": "solid", "colour": "#f4e9dc"],
                                        ChatOwnWallpaperTests.amina: ["kind": "pattern", "pattern": "dots"]]])
        let controller = screen(target(ChatOwnWallpaperTests.amina))
        XCTAssertEqual(controller.shown, .pattern("dots"))
        controller.choose(.gradient(radial: false))
        XCTAssertFalse(controller.bar.isHidden)
        controller.resetButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(store.saves, 1, "Reset writes at once")
        XCTAssertNil(controller.presentedViewController, "Reset asks nothing")
        XCTAssertTrue(try chats(store).isEmpty, "no spelling of the key left")
        XCTAssertNotNil(try object(store.kept)["chats"] as? [String: Any], "an empty chats stays an object")
        XCTAssertEqual(controller.shown, .pattern("khatam"), "the screen shows the wallpaper of every chat")
        XCTAssertTrue(controller.bar.isHidden)
        XCTAssertFalse(isShown(controller.resetButton))
        XCTAssertTrue(controller.navigationController?.topViewController === controller, "the screen stays")
        XCTAssertEqual(ThemeAppearance.background(forChat: ChatOwnWallpaperTests.amina), .pattern("khatam"))

        // The chat went: Reset writes nothing.
        try open(["mode": "light", "chats": [ChatOwnWallpaperTests.bilal: ["kind": "none"]]])
        let gone = screen(target(ChatOwnWallpaperTests.bilal, name: "Bilal", there: { false }))
        XCTAssertFalse(gone.resetForChat())
        XCTAssertTrue(ThemeAppearance.hasOwnBackground(chat: ChatOwnWallpaperTests.bilal))
    }

    // MARK: - Solid colour

    /// The Solid colour tile shows the chat's own solid colour, else the ground swatch of Your colours at solid-hue
    /// (the sand of the vectors).
    func testTheSolidTileShowsTheChatsOwnColourElseTheSand() throws {
        try open(["mode": "light"])
        let plain = screen(target(ChatOwnWallpaperTests.amina))
        let tile = try XCTUnwrap(plain.tiles.first { $0.kind == .solid }?.wallpaper.shown)
        XCTAssertEqual(tile.colourLight, "#fdf1e8")
        XCTAssertEqual(tile.colourDark, "#110904")
        XCTAssertEqual(AirSolidColour.of(tile), AirSolidColour.standard)

        try open(["mode": "light", "chats": [ChatOwnWallpaperTests.amina: ["kind": "solid", "colour": ["light": "#F4E9DC",
                                                                                                        "dark": "#1e2622"]]]])
        let own = screen(target(ChatOwnWallpaperTests.amina))
        let ownTile = try XCTUnwrap(own.tiles.first { $0.kind == .solid })
        XCTAssertTrue(ownTile.isMarked)
        XCTAssertEqual(ownTile.wallpaper.shown?.colourLight, "#f4e9dc")
        XCTAssertEqual(ownTile.wallpaper.shown?.colourDark, "#1e2622")
        XCTAssertFalse(own.solidGroup.isHidden, "its swatches and Other colour")
        XCTAssertEqual(own.sliders.filter { !$0.isHidden }.map { $0.setting }, [.brightness])
    }

    /// A swatch writes both sides; Other colour opens on the colour of the side in force and writes only that side; the
    /// ring is on a swatch only while both sides are its colours.
    func testASwatchWritesBothSidesAndOtherColourOne() throws {
        let store = try open(["mode": "light"])
        let controller = screen(target(ChatOwnWallpaperTests.amina), style: .light)
        controller.choose(.solid)
        XCTAssertEqual(AirSolidColour.of(controller.shown), AirSolidColour.standard)
        let swatches = controller.solidGroup.swatches
        // A swatch other than the sand the tile starts on, on both sides.
        let standard = AirSolidColour.standard
        let index = try XCTUnwrap(swatches.firstIndex { $0.light != standard.light && $0.dark != standard.dark })
        controller.solidGroup.swatchChips[index].sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.shown.solidColour(dark: false).map(hex), hex(swatches[index].light))
        XCTAssertEqual(controller.shown.solidColour(dark: true).map(hex), hex(swatches[index].dark))
        XCTAssertTrue(controller.solidGroup.swatchChips[index].isMarked)
        XCTAssertFalse(controller.solidGroup.otherChip.isMarked)
        XCTAssertTrue(controller.apply())
        let written = try XCTUnwrap(try chats(store)[ChatOwnWallpaperTests.amina] as? [String: Any])
        XCTAssertEqual(written["colour"] as? [String: String],
                       ["light": KQDerive.hex(swatches[index].light), "dark": KQDerive.hex(swatches[index].dark)],
                       "a swatch writes both sides")

        var opened: UInt32?
        controller.pickColour = { colour, picked in
            opened = colour
            picked(0x123456FF)
        }
        controller.solidGroup.otherChip.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened.map(hex), hex(swatches[index].light), "Other colour opens on the light side in force")
        XCTAssertEqual(controller.shown.solidColour(dark: false).map(hex), "#123456ff")
        XCTAssertEqual(controller.shown.solidColour(dark: true).map(hex), hex(swatches[index].dark), "the dark side stays")
        XCTAssertTrue(controller.solidGroup.otherChip.isMarked, "one side off the swatch: the ring on Other colour")
        XCTAssertTrue(controller.solidGroup.swatchChips.allSatisfy { !$0.isMarked })
        XCTAssertTrue(controller.apply())
        XCTAssertEqual((try chats(store)[ChatOwnWallpaperTests.amina] as? [String: Any])?["colour"] as? [String: String],
                       ["light": "#123456", "dark": KQDerive.hex(swatches[index].dark)])

        // On the dark side: the dark colour only.
        try open(["mode": "dark", "chats": [ChatOwnWallpaperTests.amina: ["kind": "solid",
                                                                          "colour": ["light": "#f4e9dc", "dark": "#1e2622"]]]])
        let dark = screen(target(ChatOwnWallpaperTests.amina), style: .dark)
        var openedDark: UInt32?
        dark.pickColour = { colour, picked in
            openedDark = colour
            picked(0x345678FF)
        }
        dark.solidGroup.otherChip.sendActions(for: .touchUpInside)
        XCTAssertEqual(openedDark.map(hex), "#1e2622ff", "Other colour opens on the dark side in force")
        XCTAssertEqual(dark.shown.solidColour(dark: true).map(hex), "#345678ff")
        XCTAssertEqual(dark.shown.solidColour(dark: false).map(hex), "#f4e9dcff", "the light side stays")

        // The side in force a swatch's, the other not: the ring on Other colour, not on that swatch.
        try open(["mode": "light", "chats": [ChatOwnWallpaperTests.amina: ["kind": "solid",
                                                                          "colour": ["light": KQDerive.hex(swatches[index].light),
                                                                                     "dark": "#000000"]]]])
        let mixed = screen(target(ChatOwnWallpaperTests.amina), style: .light)
        XCTAssertTrue(mixed.solidGroup.otherChip.isMarked, "one side off the swatch: the ring on Other colour")
        XCTAssertFalse(mixed.solidGroup.swatchChips[index].isMarked)
    }

    /// A solid colour the bubbles blend with has a warning row for the side it blends on, with Fix, which sets that side
    /// to the fix of derive.fit_both (Air light, white: #f4f4f4 within the tolerance); the other side stays. A warning
    /// never holds Apply.
    func testASolidColourThatBlendsHasAWarningRowPerSideWithFix() throws {
        try open(["mode": "light"])
        let controller = screen(target(ChatOwnWallpaperTests.amina), style: .light)
        controller.pickColour = { _, picked in
            picked(0xFFFFFFFF)
        }
        controller.choose(.solid)
        let darkBefore = controller.solid.dark
        controller.solidGroup.otherChip.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.blendingSides, [.light])
        let rows = controller.solidWarnings.arrangedSubviews.compactMap { $0 as? AirWallpaperFitLine }
        XCTAssertEqual(rows.count, 1, "a row for the side it blends on")
        XCTAssertEqual(rows.first?.words.text, "Messages blend into the background in the light theme")
        XCTAssertTrue(controller.warningLabel.isHidden)
        XCTAssertFalse(controller.bar.isHidden, "a warning never holds Apply")
        let fix = try XCTUnwrap(rows.first?.setBackButton, "the row offers Fix")
        XCTAssertEqual(fix.accessibilityIdentifier, "settings.wallpaper.solid.fix.light")
        fix.sendActions(for: .touchUpInside)
        let fixed = try XCTUnwrap(controller.shown.solidColour(dark: false))
        let reference: UInt32 = 0xF4F4F4FF
        let a = KQDerive.channels(fixed), b = KQDerive.channels(reference)
        XCTAssertLessThanOrEqual(max(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)), 1, hex(fixed))
        XCTAssertEqual(controller.solid.dark, darkBefore, "the other side stays")
        XCTAssertTrue(controller.blendingSides.isEmpty)
        XCTAssertTrue(controller.solidWarnings.isHidden)
    }

    // MARK: - Two actions in a row

    /// On a chat's screen, the rows of two actions read in the screen's direction: Fix beside its warning at the end,
    /// Set back beside its line at the end, Cancel at the start of the bar and Apply at its end, Reset for this chat at
    /// the start; on the right left to right, on the left right to left.
    func testTheRowsOfTwoActionsReadInTheScreensDirection() throws {
        for rightToLeft in [false, true] {
            language(rightToLeft ? "ar" : "en")
            try open(["mode": "light", "chats": [ChatOwnWallpaperTests.amina: ["kind": "pattern", "pattern": "arcs"]]])
            let controller = screen(target(ChatOwnWallpaperTests.amina), rightToLeft: rightToLeft)
            controller.pickColour = { _, picked in
                picked(0xFFFFFFFF)
            }
            controller.choose(.solid)
            controller.solidGroup.otherChip.sendActions(for: .touchUpInside)
            controller.choose(.brightness, 0.2)
            controller.view.layoutIfNeeded()
            controller.view.layoutIfNeeded()
            let side = rightToLeft ? "right to left" : "left to right"
            let rows = controller.solidWarnings.arrangedSubviews.compactMap { $0 as? AirWallpaperFitLine }
            let warning = try XCTUnwrap(rows.first, "\(side): no warning row")
            let fix = try XCTUnwrap(warning.setBackButton, "\(side): no Fix")
            let line = try XCTUnwrap(controller.fitList.arrangedSubviews.first as? AirWallpaperFitLine, "\(side): no fit line")
            let setBack = try XCTUnwrap(line.setBackButton)
            for (row, button, name) in [(warning, fix, "Fix"), (line, setBack, "Set back")] {
                let words = row.words.convert(row.words.bounds, to: controller.view)
                let frame = button.convert(button.bounds, to: controller.view)
                XCTAssertGreaterThan(frame.width, 0, "\(side): \(name)")
                XCTAssertLessThan(frame.width, row.bounds.width / 2, "\(side): \(name) as wide as its word")
                XCTAssertEqual(frame.midY, words.midY, accuracy: max(words.height, frame.height) / 2, "\(side): \(name) beside its line")
                if rightToLeft {
                    XCTAssertLessThan(frame.maxX, words.minX + 0.5, "\(side): \(name) on the left")
                } else {
                    XCTAssertGreaterThan(frame.minX, words.maxX - 0.5, "\(side): \(name) on the right")
                }
            }
            let cancel = controller.bar.cancelButton.convert(controller.bar.cancelButton.bounds, to: controller.view)
            let apply = controller.bar.applyButton.convert(controller.bar.applyButton.bounds, to: controller.view)
            let reset = controller.resetButton.convert(controller.resetButton.bounds, to: controller.view)
            XCTAssertLessThan(reset.width, controller.view.bounds.width / 2, "\(side): Reset as wide as its words")
            if rightToLeft {
                XCTAssertGreaterThan(cancel.minX, apply.minX, "right to left: Cancel on the right, Apply on the left")
                XCTAssertGreaterThan(reset.midX, controller.view.bounds.midX, "right to left: Reset at the start, on the right")
            } else {
                XCTAssertLessThan(cancel.minX, apply.minX, "left to right: Cancel on the left, Apply on the right")
                XCTAssertLessThan(reset.midX, controller.view.bounds.midX, "left to right: Reset at the start, on the left")
            }
            windows.forEach { $0.isHidden = true }
            windows = []
            ThemeAppearance.closeProfile()
            language("en")
        }
    }

    /// The pills of the Solid colour ("Other colour") are round at both ends whatever their height: the radius is
    /// half the height the chip has after layout, at the usual text size and at a large one (#883 left a straight
    /// stroke at each end of a chip taller than KQSize.chip).
    func testThePillsAreRoundAtTheirHeight() throws {
        try open(["mode": "light", "chats": [ChatOwnWallpaperTests.amina: ["kind": "solid", "colour": "#f4e9dc"]]])
        for size in [UIContentSizeCategory.large, .accessibilityExtraLarge] {
            let controller = screen(target(ChatOwnWallpaperTests.amina))
            if #available(iOS 17.0, *), let window = controller.view.window {
                window.traitOverrides.preferredContentSizeCategory = size
                window.layoutIfNeeded()
                controller.view.setNeedsLayout()
                controller.view.layoutIfNeeded()
                controller.view.layoutIfNeeded()
            }
            let chip = controller.solidGroup.otherChip
            XCTAssertGreaterThan(chip.bounds.height, 0, "\(size.rawValue)")
            XCTAssertEqual(chip.layer.cornerRadius, chip.bounds.height / 2, accuracy: 0.01,
                           "\(size.rawValue): a pill \(chip.bounds.height) high with a radius of \(chip.layer.cornerRadius)")
        }
    }

    // MARK: - The conversations

    /// The conversation of a chat with its own entry draws it (a pattern, a solid colour of the side drawn), another
    /// chat draws the wallpaper of every chat; in light and dark, English and Arabic. With a folder, both are written
    /// side by side.
    func testAConversationDrawsItsChatsOwnWallpaperAndAnotherThatOfEveryChat() throws {
        let swatch = KQDerive.swatches(.ground)[3]
        let owns: [(name: String, entry: [String: Any])] = [
            ("honeycomb", ["kind": "pattern", "pattern": "honeycomb", "intensity": 0.8]),
            ("solid", ["kind": "solid", "colour": ["light": KQDerive.hex(swatch.light), "dark": KQDerive.hex(swatch.dark)]]),
        ]
        let everyChat: [String: Any] = ["kind": "pattern", "pattern": "dots"]
        for own in owns {
            for dark in [false, true] {
                for code in ["en", "ar"] {
                    language(code)
                    try open(["mode": dark ? "dark" : "light", "background": everyChat,
                              "chats": [ChatOwnWallpaperTests.amina: own.entry]])
                    let message = "\(own.name) \(dark ? "dark" : "light") \(code)"
                    let profile = try makeProfile()
                    let pictures = try [ChatOwnWallpaperTests.amina, ChatOwnWallpaperTests.bilal].map { key -> UIImage in
                        try withConversation(profile, key: key, dark: dark) { (screen: ChatPrivateController, window: UIWindow) -> UIImage in
                            let wallpaper = try XCTUnwrap(firstView(ChatWallpaperView.self, in: screen.view), message)
                            XCTAssertEqual(wallpaper.chatKey, key, message)
                            if key == ChatOwnWallpaperTests.amina {
                                XCTAssertEqual(wallpaper.background, KQBackgrounds.read(own.entry), message)
                                if own.name == "solid" {
                                    XCTAssertEqual(hex(wallpaper.groundValue), hex(dark ? swatch.dark : swatch.light),
                                                   "\(message): the solid colour of the side drawn")
                                }
                            }
                            else {
                                XCTAssertEqual(wallpaper.background, KQBackgrounds.read(everyChat),
                                               "\(message): another chat draws the wallpaper of every chat")
                            }
                            return render(window)
                        }
                    }
                    if let folder = shots, pictures.count == 2 {
                        try writeSideBySide(pictures, to: folder.appendingPathComponent(
                            "pair-\(own.name)-\(dark ? "dark" : "light")-\(code).png"))
                    }
                    ThemeAppearance.closeProfile()
                }
            }
        }
    }

    /// KHANDAQ (task 16, stage 3, part 3): a conversation on Your photo, the wallpaper of every chat: the stored picture
    /// (made by the test) drawn under the dim of its side and never mirrored, its sun at the top left in Arabic too,
    /// the wallpaper's pixels the same in both directions, the corners of a place's map cut so the photo shows in them;
    /// a chat whose own photo lost its file draws its plain ground with those corners painted in it, its row says None
    /// and its entry stays. In light and dark, English and Arabic; with a folder, both side by side.
    func testAConversationOnAPhotoAndAChatWhosePhotoIsGone() throws {
        let wallpapers = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-photo-\(UUID().uuidString)", isDirectory: true)
        directories.append(wallpapers)
        let id = "00000000000000a7", gone = "00000000000000b8"
        let data = try XCTUnwrap(ChatWallpaperPhotos.encode(try ChatPhotoTests.scene(900, 1600)))
        try ChatWallpaperPhotos.write(data, id: id, in: wallpapers)
        for dark in [false, true] {
            var layers: [UIImage] = []
            // The rows of each layer the wallpaper covers whole (a layer is drawn at a pixel a point): its picture has one
            // more where the wallpaper ends a fraction of a point into it, drawn there in part.
            var fullRows: [Int] = []
            for code in ["en", "ar"] {
                language(code)
                let message = "\(dark ? "dark" : "light") \(code)"
                let store = try open(["mode": dark ? "dark" : "light",
                                      "background": ["kind": "photo", "photo": id, "dim": ["light": 0.1, "dark": 0.35]],
                                      "chats": [ChatOwnWallpaperTests.bilal: ["kind": "photo", "photo": gone]]],
                                     wallpapers: wallpapers)
                XCTAssertEqual(ChatWallpaperTarget.rowValue(chat: ChatOwnWallpaperTests.bilal), AirWallpaperTileKind.none.name,
                               "\(message): the row of a photo without its file")
                let profile = try makeProfile()
                let pictures = try [ChatOwnWallpaperTests.amina, ChatOwnWallpaperTests.bilal].map { key -> UIImage in
                    try withConversation(profile, key: key, dark: dark, place: true) { (screen: ChatPrivateController, window: UIWindow) -> UIImage in
                        let wallpaper = try XCTUnwrap(firstView(ChatWallpaperView.self, in: screen.view), message)
                        defer {
                            // The corners of the place's map show what the wallpaper draws there: cut over the photo,
                            // painted over the plain ground.
                            // A mask is a pass off screen: over the plain ground the log has none, over the photo only the
                            // cuts of the place's picture.
                            if let log = firstView(UITableView.self, in: screen.view) {
                                var layers = [log.layer], masked: [CALayer] = []
                                while let layer = layers.popLast() {
                                    if layer.mask != nil {
                                        masked.append(layer)
                                    }
                                    layers.append(contentsOf: layer.sublayers ?? [])
                                }
                                let cuts = masked.filter { $0.mask is AirBubbleCutLayer }
                                XCTAssertEqual(cuts.count, masked.count, "\(message): a mask other than a cut in the log: \(masked)")
                                if key == ChatOwnWallpaperTests.amina {
                                    XCTAssertFalse(cuts.isEmpty, "\(message): the place's corners cut over the photo")
                                }
                                else {
                                    XCTAssertTrue(masked.isEmpty, "\(message): no mask over the plain ground")
                                }
                            }
                            if let place = allViews(BubbleView.self, in: screen.view).first(where: { $0.pictureView != nil }) {
                                let cut = place.pictureView?.layer.mask is AirBubbleCutLayer
                                XCTAssertEqual(cut, key == ChatOwnWallpaperTests.amina, "\(message): the corners cut over a photo only")
                                for tip in [CGPoint(x: 1, y: 1), CGPoint(x: place.bounds.width - 2, y: 1)] {
                                    let drawn = KQDerive.channels(ChatOwnWallpaperTests.pixel(of: screen.view, at: place.convert(tip, to: screen.view)))
                                    let ground = KQDerive.channels(ChatOwnWallpaperTests.pixel(of: wallpaper, at: place.convert(tip, to: wallpaper)))
                                    let off = abs(drawn.red - ground.red) + abs(drawn.green - ground.green) + abs(drawn.blue - ground.blue)
                                    XCTAssertLessThanOrEqual(off, 6, "\(message), \(key == ChatOwnWallpaperTests.amina ? "Amina" : "Bilal"): "
                                                             + "the corner of the map is \(drawn), the wallpaper \(ground)")
                                }
                            }
                            else {
                                XCTFail("\(message): no place's map in the conversation")
                            }
                        }
                        if key == ChatOwnWallpaperTests.amina {
                            XCTAssertEqual(wallpaper.background.photo, id, message)
                            let deadline = Date().addingTimeInterval(10)
                            while wallpaper.photoDrawn == nil, Date() < deadline {
                                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
                                wallpaper.layoutIfNeeded()
                            }
                            XCTAssertNotNil(wallpaper.photoDrawn, "\(message): the stored picture drawn")
                            let sun = ChatOwnWallpaperTests.sunniest(wallpaper)
                            XCTAssertGreaterThan(sun.left, sun.right + 60, "\(message): the sun at the top left, never mirrored")
                            layers.append(ChatOwnWallpaperTests.layer(of: wallpaper))
                            fullRows.append(Int(wallpaper.bounds.height.rounded(.down)))
                        }
                        else {
                            XCTAssertEqual(wallpaper.background, KQBackground.none, "\(message): its photo's file is gone")
                            XCTAssertNil(wallpaper.photoDrawn, message)
                        }
                        return render(window)
                    }
                }
                if let folder = shots, pictures.count == 2 {
                    try writeSideBySide(pictures, to: folder.appendingPathComponent("pair-photo-\(dark ? "dark" : "light")-\(code).png"))
                }
                XCTAssertEqual((try chats(store)[ChatOwnWallpaperTests.bilal] as? [String: Any])?["photo"] as? String, gone,
                               "\(message): the entry stays")
                ThemeAppearance.closeProfile()
            }
            XCTAssertEqual(layers.count, 2)
            // The same picture in both directions: over the rows both logs have whole (the composer is not as tall in
            // every language), every pixel within a few levels (the picture is decoded at the size of the first layout).
            // The last row of a layer whose wallpaper ends within it is the wallpaper's edge, not its picture: on iOS 27.2
            // the layers were 638 and 637 rows, the rows 0 to 635 within 1 level, and row 636, the last of the shorter,
            // off by 30 and 88 (window ihib, 20.12.2026).
            if layers.count == 2, fullRows.count == 2, let en = layers[0].cgImage, let ar = layers[1].cgImage {
                XCTAssertEqual(en.width, ar.width, "\(dark ? "dark" : "light"): the wallpaper's width")
                let a = ChatWallpaperPhotos.pixels(en), b = ChatWallpaperPhotos.pixels(ar)
                let rows = Swift.min(en.height, ar.height, fullRows[0], fullRows[1])
                var worst = 0
                for index in 0..<Swift.min(rows * en.width, a.count, b.count) where a[index] != b[index] {
                    let x = KQDerive.channels(a[index]), y = KQDerive.channels(b[index])
                    worst = Swift.max(worst, abs(x.red - y.red) + abs(x.green - y.green) + abs(x.blue - y.blue))
                }
                XCTAssertLessThanOrEqual(worst, 8, "\(dark ? "dark" : "light"): the wallpaper the same right to left "
                                             + "(\(rows) rows of \(en.height) and \(ar.height), whole \(fullRows))")
            }
        }
        XCTAssertEqual(ChatWallpaperPhotos.names(in: wallpapers), ["\(id).jpg"])
    }

    /// Apply and Reset for this chat on the chat's screen, opened from the dossier's row: the conversation under it,
    /// the corners of its pictures and the dossier's row follow at once, nothing made again; Back returns to the
    /// conversation with its dossier open. Shots of the dossier with "Same as all chats" and with the chat's own.
    func testTheConversationAndTheDossierFollowApplyAndReset() throws {
        UIView.setAnimationsEnabled(false)
        for code in ["en", "ar"] {
            language(code)
            let store = try open(["mode": "light", "background": ["kind": "pattern", "pattern": "khatam"]])
            let profile = try makeProfile()
            try withConversation(profile, key: ChatOwnWallpaperTests.amina, dark: false) { (screen: ChatPrivateController, window: UIWindow) -> Void in
                let wallpaper = try XCTUnwrap(firstView(ChatWallpaperView.self, in: screen.view))
                let log = try XCTUnwrap(firstView(UITableView.self, in: screen.view))
                let probe = UIView()
                log.addSubview(probe)
                func cornerGround() -> String {
                    let colour = ChatWallpaperView.logGround(around: probe)
                        .resolvedColor(with: UITraitCollection(userInterfaceStyle: .light))
                    let rgb = ChatOwnWallpaperTests.rgb(colour)
                    return hex(KQDerive.pack(rgb.0, rgb.1, rgb.2))
                }
                /// The colour drawn at a corner of the wallpaper's layers, as they stand now.
                func drawnGround() -> UInt32 {
                    return ChatOwnWallpaperTests.pixel(of: wallpaper, at: CGPoint(x: 1, y: 1))
                }
                let khatamGround = hex(KQPalette.current.value(.chatGround, dark: false))
                XCTAssertEqual(cornerGround(), khatamGround)
                try XCTUnwrap(firstView(ChatPrivateTitleView.self, in: window), "no header").sendActions(for: .touchUpInside)
                window.layoutIfNeeded()
                let dossier = try XCTUnwrap(firstView(AirDossierView.self, in: screen.view), "no dossier")
                XCTAssertEqual(dossier.wallpaperRow.accessibilityValue, ChatOwnWallpaperTests.same(code))
                try assertRenameInTheBar(of: screen, "\(code), opened")
                // KHANDAQ (redesign v2, C08 `contact`): the kit's order of the card: Notifications, Auto-delete,
                // Wallpaper.
                let rows = try XCTUnwrap(dossier.notifyRow.superview as? UIStackView)
                let notifyAt = try XCTUnwrap(rows.arrangedSubviews.firstIndex(of: dossier.notifyRow))
                let wallpaperAt = try XCTUnwrap(rows.arrangedSubviews.firstIndex(of: dossier.wallpaperRow))
                XCTAssertGreaterThan(wallpaperAt, notifyAt, "Wallpaper not after Notifications")
                XCTAssertEqual(wallpaperAt, rows.arrangedSubviews.count - 1, "Wallpaper not last of the card")
                if let folder = shots {
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
                    try write(render(window), to: folder.appendingPathComponent("dossier-same-\(code).png"))
                }

                dossier.wallpaperRow.sendActions(for: .touchUpInside)
                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
                let navigation = try XCTUnwrap(screen.navigationController)
                let chatScreen = try XCTUnwrap(navigation.topViewController as? AirChatWallpaperController,
                                               "the row opens the chat's screen")
                chatScreen.announcesChanges = false
                chatScreen.loadViewIfNeeded()
                XCTAssertEqual(chatScreen.chat?.key, ChatOwnWallpaperTests.amina)
                XCTAssertEqual(chatScreen.title, "Amina")
                chatScreen.choose(.solid)
                XCTAssertTrue(chatScreen.apply())
                XCTAssertEqual(store.saves, 1)
                let solid = AirSolidColour.standard
                XCTAssertEqual(wallpaper.background, chatScreen.shown, "the conversation draws it at once")
                XCTAssertEqual(hex(wallpaper.groundValue), hex(solid.light))
                XCTAssertTrue(ChatOwnWallpaperTests.near(drawnGround(), solid.light),
                              "its layers drawn again at once, no layout asked: \(hex(drawnGround()))")
                XCTAssertEqual(cornerGround(), hex(solid.light), "the corners of its pictures follow")
                XCTAssertEqual(dossier.wallpaperRow.accessibilityValue, ChatOwnWallpaperTests.solidWord(code),
                               "the dossier's row says it")
                XCTAssertTrue(navigation.viewControllers.contains(screen), "nothing made again")

                XCTAssertTrue(chatScreen.resetForChat())
                XCTAssertEqual(store.saves, 2)
                XCTAssertEqual(wallpaper.background, .pattern("khatam"), "the conversation draws every chat's at once")
                XCTAssertFalse(ChatOwnWallpaperTests.near(drawnGround(), solid.light),
                               "its layers drawn again at once: \(hex(drawnGround()))")
                XCTAssertEqual(cornerGround(), khatamGround)
                XCTAssertEqual(dossier.wallpaperRow.accessibilityValue, ChatOwnWallpaperTests.same(code))

                chatScreen.choose(.solid)
                XCTAssertTrue(chatScreen.apply())
                pop(navigation, to: screen)
                XCTAssertTrue(navigation.topViewController === screen,
                              "Back returns to the conversation: \(navigation.viewControllers)")
                XCTAssertTrue(dossier.superview != nil, "with its dossier open")
                // Updated while the conversation was under the chat's screen, the page keeps its bar with Rename.
                window.layoutIfNeeded()
                try assertRenameInTheBar(of: screen, "\(code), after Apply and Back")
                if let folder = shots {
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
                    try write(render(window), to: folder.appendingPathComponent("dossier-own-\(code).png"))
                }
                probe.removeFromSuperview()
            }
            ThemeAppearance.closeProfile()
        }
    }

    // MARK: - A chat that goes

    /// A removed contact and a deleted (left) group take their entry; clearing a history keeps it, and so does deleting
    /// the chat of a contact who stays.
    func testARemovedContactOrALeftGroupTakesItsEntryAndClearingHistoryKeepsIt() throws {
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let bilal = try friendChat(profile, key: ChatOwnWallpaperTests.bilal, name: "Bilal")
        let group = try groupChat(profile)
        let store = try open(["mode": "light",
                              "chats": [ChatOwnWallpaperTests.amina.lowercased(): ["kind": "none"],
                                        ChatOwnWallpaperTests.bilal: ["kind": "pattern", "pattern": "arcs"],
                                        ChatOwnWallpaperTests.group: ["kind": "gradient"]]])
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = profile.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        kept += [chats, friends, groups]

        // Clearing the histories keeps the entries.
        chats.removeAllMessages(in: amina.chat, removeChat: false)
        groups.removeAllMessages(in: group, removeChat: false, leaveGroup: false)
        XCTAssertEqual(try self.chats(store).count, 3)

        // Bilal's chat deleted, Bilal kept: the entry stays with the contact.
        ChatListContent.removeChats([bilal.chat], submanagerChats: chats, submanagerGroups: groups)
        XCTAssertNotNil(try self.chats(store)[ChatOwnWallpaperTests.bilal], "a contact who stays keeps the entry")

        // Amina removed: her entry goes, whatever its spelling.
        AirContactRemoval.remove(amina.friend, submanagerChats: chats, submanagerFriends: friends)
        XCTAssertTrue(amina.friend.isInvalidated, "the contact is gone")
        XCTAssertFalse(ThemeAppearance.hasOwnBackground(chat: ChatOwnWallpaperTests.amina))
        XCTAssertEqual(Set(try self.chats(store).keys), [ChatOwnWallpaperTests.bilal, ChatOwnWallpaperTests.group])

        // The group left and deleted: its entry goes.
        ChatListContent.removeChats([group], submanagerChats: chats, submanagerGroups: groups)
        XCTAssertEqual(Set(try self.chats(store).keys), [ChatOwnWallpaperTests.bilal])
    }

    // MARK: - The dossiers and the menu

    /// The dossier's row says the chat's own wallpaper by the names of the row of Appearance, or Same as all chats.
    func testTheRowSaysTheChatsWallpaperOrSameAsAllChats() throws {
        let cases: [([String: Any]?, String)] = [
            (nil, "Same as all chats"), (["kind": "none"], "None"), (["kind": "pattern", "pattern": "khatam"], "Khatam"),
            (["kind": "gradient", "gradient": "radial"], "Radial"), (["kind": "gradient"], "Gradient"),
            (["kind": "solid", "colour": ["light": "#f4e9dc", "dark": "#1e2622"]], "Solid colour"),
            (["kind": "photo", "photo": "0123456789abcdef"], "None"),
        ]
        for (entry, value) in cases {
            var document: [String: Any] = ["mode": "light", "background": ["kind": "pattern", "pattern": "dots"]]
            if let entry = entry {
                document["chats"] = [ChatOwnWallpaperTests.amina.lowercased(): entry]
            }
            try open(document)
            XCTAssertEqual(ChatWallpaperTarget.rowValue(chat: ChatOwnWallpaperTests.amina), value, "\(String(describing: entry))")
        }
    }

    /// The group's dossier has Wallpaper on the plate of Notifications, right under it; its value follows Apply on the
    /// group's screen at once. With a folder, the dossier is written as a picture.
    func testTheGroupsDossierHasWallpaperUnderNotifications() throws {
        try open(["mode": "light"])
        let profile = try makeProfile()
        let group = try groupChat(profile)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        groups.selfRoles[41] = .user
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let files = OCTSubmanagerFilesMock()
        let friends = OCTSubmanagerFriendsMock()
        kept += [groups, objects, chats, files, friends]
        weak var gone: AirGroupDossierController?
        try autoreleasepool {
            let dossier = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(), chat: group,
                                                    submanagerGroups: groups, submanagerObjects: objects,
                                                    submanagerChats: chats, submanagerFiles: files,
                                                    submanagerFriends: friends)
            gone = dossier
            UIView.setAnimationsEnabled(false)
            let navigation = UINavigationController(rootViewController: UIViewController())
            let window = try keyWindow(height: 1600, root: navigation)
            navigation.pushViewController(dossier, animated: false)
            window.layoutIfNeeded()
            defer {
                window.rootViewController = nil
                window.isHidden = true
            }
            XCTAssertEqual(dossier.wallpaperRow.accessibilityValue, "Same as all chats")
            let plate = try XCTUnwrap(dossier.notifyRow.superview as? UIStackView)
            XCTAssertEqual(plate.arrangedSubviews.firstIndex(of: dossier.wallpaperRow),
                           plate.arrangedSubviews.firstIndex(of: dossier.notifyRow).map { $0 + 1 })
            XCTAssertTrue(ThemeAppearance.applyChatBackground(.pattern("zellij"), chat: ChatOwnWallpaperTests.group))
            XCTAssertEqual(dossier.wallpaperRow.accessibilityValue, "Zellij", "the row follows at once")
            dossier.wallpaperRow.sendActions(for: .touchUpInside)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            let opened = try XCTUnwrap(navigation.topViewController as? AirChatWallpaperController)
            XCTAssertEqual(opened.chat?.key, ChatOwnWallpaperTests.group)
            XCTAssertEqual(opened.title, "Book club")
            pop(navigation, to: dossier)
            XCTAssertTrue(navigation.topViewController === dossier,
                          "Back returns to the dossier: \(navigation.viewControllers)")
            if let folder = shots {
                dossier.scroll.setContentOffset(CGPoint(x: 0, y: max(0, dossier.wallpaperRow
                    .convert(dossier.wallpaperRow.bounds, to: dossier.scroll).minY - 500)), animated: false)
                window.layoutIfNeeded()
                try write(render(window), to: folder.appendingPathComponent("group-dossier-en.png"))
            }
        }
        waitGone { gone }
        XCTAssertNil(gone, "the group's dossier outlived its test")
    }

    /// "Wallpaper" stands in the menu of a person's and a group's row and opens the chat's screen; Saved Messages has
    /// none. KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1): after Pin, Mute notifications and Add to favorites (the
    /// desktop's order); it stood before Mute notifications.
    func testWallpaperStandsInTheChatsMenuAfterFavorites() throws {
        try open(["mode": "light"])
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let group = try groupChat(profile)
        let saved = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        saved.lastActivityDateInterval = 1
        profile.manager.add(saved)
        let table = UITableView()
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        kept += [table, chats, groups, objects, friends, list]
        let holder = UIViewController()
        holder.view.addSubview(table)
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        UIView.setAnimationsEnabled(false)
        let navigation = UINavigationController(rootViewController: holder)
        let window = try keyWindow(root: navigation)
        windows.append(window)

        let wallpaper = String(localized: "chat_wallpaper_item")
        XCTAssertEqual(wallpaper, "Wallpaper")
        for (chat, has) in [(amina.chat, true), (group, true), (saved, false)] {
            let elements = try menu(of: chat.uniqueIdentifier, in: list, table: table)
            let titles = elements.map { $0.title }
            XCTAssertEqual(titles.contains(wallpaper), has, "\(titles)")
            guard has else {
                continue
            }
            let at = try XCTUnwrap(titles.firstIndex(of: wallpaper))
            let pin = try XCTUnwrap(titles.firstIndex { $0 == String(localized: "chat_pin_action") || $0 == String(localized: "air_pin_remove") })
            let mute = try XCTUnwrap(elements.firstIndex { ($0 as? UIMenu)?.identifier.rawValue == "chat.notify" },
                                     "no Mute notifications: \(titles)")
            let favorite = try XCTUnwrap(titles.firstIndex(of: String(localized: "chat_filter_add_favorite")), "\(titles)")
            XCTAssertEqual([pin, mute, favorite, at], [0, 1, 2, 3], "Pin, Mute, Add to favorites, Wallpaper: \(titles)")
            let action = try XCTUnwrap(elements[at] as? UIAction)
            try perform(action)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            let opened = try XCTUnwrap(navigation.topViewController as? AirChatWallpaperController, "\(titles)")
            XCTAssertEqual(opened.chat?.key, ChatWallpaperTarget.key(of: chat))
            pop(navigation, to: holder)
            XCTAssertTrue(navigation.topViewController === holder, "Back returns to the list: \(navigation.viewControllers)")
        }
        XCTAssertNil(ChatWallpaperMenu.action(for: saved, from: table))
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5): the menu of each kind of row, in the words and the order of the
    /// contract: a person (Info, Invite to group, Rename, Delete and Remove contact), a group that shares its key (Copy
    /// Group ID, Leave the group, Delete) and Saved Messages (Pin, Select, Delete); what cannot be undone stands last,
    /// after a line, in the danger colour. A person had no Info and no Invite to group, a group no Copy Group ID and no
    /// Leave the group, and its Delete asked whether to clear its history or to leave it.
    func testTheMenuOfEachRowIsTheOneOfTheContract() throws {
        // The pins are the app's, in its defaults: none for this test, so Saved Messages stands pinned by itself and the
        // others not; the device's are put back after it.
        let pinKeys = ["user-info/pinned-chat-keys", "user-info/saved-unpinned"]
        let storedPins = pinKeys.map { UserDefaults.standard.object(forKey: $0) }
        pinKeys.forEach { UserDefaults.standard.removeObject(forKey: $0) }
        defer {
            for (key, value) in zip(pinKeys, storedPins) {
                UserDefaults.standard.set(value, forKey: key)
            }
        }
        try open(["mode": "light"])
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let group = try groupChat(profile)
        let saved = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        saved.lastActivityDateInterval = 1
        profile.manager.add(saved)
        let table = UITableView()
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        kept += [table, chats, groups, objects, friends, list]
        let holder = UIViewController()
        holder.view.addSubview(table)
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let window = try keyWindow(root: UINavigationController(rootViewController: holder))
        windows.append(window)

        func words(_ keys: [String]) -> [String] {
            return keys.map { String(localized: $0) }
        }
        let common = ["chat_pin_action", "chat_notify_mute", "chat_filter_add_favorite", "chat_wallpaper_item",
                      "group_info_button", "air_menu_select"]
        let expected: [(OCTChat, [String], [String])] = [
            (amina.chat, words(common + ["air_menu_invite_to_group", "air_dossier_rename"]),
             words(["alert_delete", "air_menu_remove_contact"])),
            // A member may change the name while the founder has not locked the topic (objcTox).
            (group, words(common + ["air_menu_copy_group_id", "air_dossier_rename"]), words(["air_group_leave", "alert_delete"])),
            (saved, words(["air_pin_remove", "air_menu_select"]), words(["alert_delete"])),
        ]
        for (chat, plain, last) in expected {
            let elements = try menu(of: chat.uniqueIdentifier, in: list, table: table)
            let danger = try XCTUnwrap(elements.last as? UIMenu, "no part after a line: \(elements.map { $0.title })")
            XCTAssertTrue(danger.options.contains(.displayInline))
            XCTAssertEqual(Array(elements.dropLast()).map { $0.title }, plain)
            XCTAssertEqual(danger.children.map { $0.title }, last)
            for item in danger.children {
                XCTAssertTrue((item as? UIAction)?.attributes.contains(.destructive) ?? false, "\(item.title) not in danger")
            }
        }

        // Invite to group: To new group, then each group, by its name.
        let personItems = try menu(of: amina.chat.uniqueIdentifier, in: list, table: table)
        let invite = try XCTUnwrap(personItems.first { $0.title == String(localized: "air_menu_invite_to_group") } as? UIMenu)
        XCTAssertEqual(invite.children.first?.title, String(localized: "air_menu_invite_new_group"))
        let groupsPart = try XCTUnwrap(invite.children.last as? UIMenu)
        XCTAssertEqual(groupsPart.children.map { $0.title },
                       [String(localized: "air_menu_invite_to_group_format", NameDisplay.isolate("Book club"))])

        // Copy Group ID puts the group's key on the app's pasteboard (AppPasteboard): here one of the test's own, the
        // system's general pasteboard left alone, neither written nor read.
        let groupItems = try menu(of: group.uniqueIdentifier, in: list, table: table)
        let copy = try XCTUnwrap(groupItems.first { $0.title == String(localized: "air_menu_copy_group_id") } as? UIAction)
        let pasteboardName = UIPasteboard.Name("khandaq.tests.copy-group-id.\(UUID().uuidString)")
        let pasteboard = try XCTUnwrap(UIPasteboard(name: pasteboardName, create: true))
        let appPasteboard = AppPasteboard.current
        AppPasteboard.current = pasteboard
        defer {
            AppPasteboard.current = appPasteboard
            UIPasteboard.remove(withName: pasteboard.name)
        }
        try perform(copy)
        XCTAssertEqual(pasteboard.string, ChatOwnWallpaperTests.group.lowercased())

        // A group by invitation only gives no key.
        profile.realm.beginWriteTransaction()
        group.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        try profile.realm.commitWriteTransaction()
        XCTAssertFalse(try menu(of: group.uniqueIdentifier, in: list, table: table).map { $0.title }
                        .contains(String(localized: "air_menu_copy_group_id")))
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1; docs/GROUP-SETTINGS.md section 8, rule 5): Delete of a group asks
    /// once, "Delete Book club?", with Delete in the danger colour, and the group goes; Leave the group asks the question
    /// of the dossier. Delete asked whether to clear the history or to leave.
    func testDeleteAndLeaveOfAGroupsRowAskOnce() throws {
        try open(["mode": "light"])
        let profile = try makeProfile()
        let group = try groupChat(profile)
        let table = UITableView()
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        let presented = PresentedQuestions()
        list.delegate = presented
        kept += [table, chats, groups, objects, friends, list, presented]
        let holder = UIViewController()
        holder.view.addSubview(table)
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let window = try keyWindow(root: UINavigationController(rootViewController: holder))
        windows.append(window)

        let elements = try menu(of: group.uniqueIdentifier, in: list, table: table)
        let danger = try XCTUnwrap(elements.last as? UIMenu)
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): Leave the group asks the dossier's question, whether
        // the history stays, with two verbs in the danger colour.
        for (verb, title, message, answers) in [
            ("alert_delete", String(localized: "air_group_delete_title_format", NameDisplay.isolate("Book club")),
             String(localized: "air_group_delete_message"), ["alert_delete"]),
            ("air_group_leave", String(localized: "air_group_leave_title_format", NameDisplay.isolate("Book club")),
             String(localized: "air_group_leave_message"), ["air_group_leave_keep", "air_group_leave_delete"]),
        ] {
            let item = try XCTUnwrap(danger.children.first { $0.title == String(localized: verb) } as? UIAction)
            try perform(item)
            let question = try XCTUnwrap(presented.controllers.last as? UIAlertController, "\(verb) did not ask")
            XCTAssertEqual(question.title, title)
            XCTAssertEqual(question.message, message)
            XCTAssertEqual(question.actions.map { $0.title ?? "" },
                           answers.map { String(localized: $0) } + [String(localized: "alert_cancel")])
            XCTAssertEqual(question.actions.filter { $0.style == .destructive }.count, answers.count, verb)
        }
        XCTAssertFalse(group.isInvalidated, "the group went before the question was answered")
    }

    // MARK: - The Contacts page

    /// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a long press on a person of the Contacts page opens the menu of
    /// their row in the chat list without Select: for a person with a conversation and for a contact with none yet, the
    /// items in the same order and words, what cannot be undone last, after a line, in the danger colour. Each row has
    /// the system's menu interaction, which gives that menu (VoiceOver offers it as the row's; heard on a device only).
    func testAPersonOnTheContactsPageHasTheMenuOfTheirRowWithoutSelect() throws {
        try withoutPins {
            try open(["mode": "light"])
            let world = try contactsWorld()
            let select = String(localized: "air_menu_select")
            // A person's row in the chat list is their chat's, a contact's with no conversation their key.
            let listRows: [(key: String, id: String)] = [(ChatOwnWallpaperTests.amina, world.amina.chat.uniqueIdentifier),
                                                         (ChatOwnWallpaperTests.bilal, ChatOwnWallpaperTests.bilal)]
            for (key, id) in listRows {
                let listed = try menu(of: id, in: world.list, table: world.table)
                let paged = try XCTUnwrap(world.page.personMenu(for: key)?.children, "no menu for \(key)")
                XCTAssertEqual(paged.dropLast().map { $0.title },
                               listed.dropLast().map { $0.title }.filter { $0 != select })
                let danger = try XCTUnwrap(paged.last as? UIMenu, "no part after a line: \(paged.map { $0.title })")
                XCTAssertTrue(danger.options.contains(.displayInline))
                XCTAssertEqual(danger.children.map { $0.title }, (listed.last as? UIMenu)?.children.map { $0.title })
                for item in danger.children {
                    XCTAssertTrue((item as? UIAction)?.attributes.contains(.destructive) ?? false,
                                  "\(item.title) not in danger")
                }
            }
            func words(_ keys: [String]) -> [String] {
                return keys.map { String(localized: $0) }
            }
            let amina = try XCTUnwrap(world.page.personMenu(for: ChatOwnWallpaperTests.amina)?.children)
            XCTAssertEqual(amina.dropLast().map { $0.title },
                           words(["chat_pin_action", "chat_notify_mute", "chat_filter_add_favorite", "chat_wallpaper_item",
                                  "group_info_button", "air_menu_invite_to_group", "air_dossier_rename"]))
            XCTAssertEqual((amina.last as? UIMenu)?.children.map { $0.title },
                           words(["alert_delete", "air_menu_remove_contact"]))
            let bilal = try XCTUnwrap(world.page.personMenu(for: ChatOwnWallpaperTests.bilal)?.children)
            XCTAssertEqual(bilal.dropLast().map { $0.title }, words(["air_menu_invite_to_group", "air_dossier_rename"]))
            XCTAssertEqual((bilal.last as? UIMenu)?.children.map { $0.title }, words(["air_menu_remove_contact"]))

            // Each row gives it by the system's menu interaction, the long press.
            let rows = allViews(AirContactRow.self, in: world.page.view)
            XCTAssertEqual(Set(rows.map { $0.person.publicKey }),
                           [ChatOwnWallpaperTests.amina, ChatOwnWallpaperTests.bilal, ChatOwnWallpaperTests.omar])
            for row in rows {
                XCTAssertTrue(row.isAccessibilityElement)
                let interaction = try XCTUnwrap(row.interactions.compactMap { $0 as? UIContextMenuInteraction }.first,
                                                "no menu on the row of \(row.person.name)")
                let configuration = try XCTUnwrap(interaction.delegate?.contextMenuInteraction(
                    interaction, configurationForMenuAtLocation: CGPoint(x: row.bounds.midX, y: row.bounds.midY)))
                XCTAssertEqual(try items(of: configuration).map { $0.title },
                               world.page.personMenu(for: row.person.publicKey)?.children.map { $0.title })
            }
        }
    }

    /// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): the menu of a person on the Contacts page does what the chat list's
    /// does. Pin and Add to favorites show on the chat list's row; Info and To new group go where the page's owner sends
    /// them; Wallpaper opens over the page and Rename edits the nickname; Delete asks the chat list's question, and the
    /// person stays, a contact with no conversation now; Remove contact asks the chat list's question, and the person
    /// leaves the page. While a menu is open the page is not drawn again under it.
    func testThePersonsMenuOnTheContactsPageAsksAndDoesAsTheChatLists() throws {
        try withoutPins {
            try open(["mode": "light"])
            UIView.setAnimationsEnabled(false)
            let world = try contactsWorld()
            let page = world.page
            func item(_ word: String, of key: String) throws -> UIAction {
                let items = try XCTUnwrap(page.personMenu(for: key)?.children, "no menu for \(key)")
                let danger = (items.last as? UIMenu)?.children ?? []
                let all: [UIMenuElement] = Array(items.dropLast()) + danger
                return try XCTUnwrap(all.first { $0.title == String(localized: word) } as? UIAction, "no \(word)")
            }
            // The question the chat list asks for the same item of the same row.
            let questions = PresentedQuestions()
            world.list.delegate = questions
            kept.append(questions)
            func listQuestion(_ word: String, of id: String) throws -> UIViewController? {
                let danger = try XCTUnwrap(try menu(of: id, in: world.list, table: world.table).last as? UIMenu)
                try perform(try XCTUnwrap(danger.children.first { $0.title == String(localized: word) } as? UIAction))
                return questions.controllers.last
            }

            // Pin and Add to favorites, on the chat list's row.
            try perform(try item("chat_pin_action", of: ChatOwnWallpaperTests.amina))
            try perform(try item("chat_filter_add_favorite", of: ChatOwnWallpaperTests.amina))
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            let listed = try XCTUnwrap(entry(of: world.amina.chat.uniqueIdentifier, in: world.list))
            XCTAssertNotNil(listed.pinOrder, "the chat list's row is not pinned")
            XCTAssertTrue(listed.isFavorite, "the chat list's row is not in favorites")
            XCTAssertNotNil(try item("air_pin_remove", of: ChatOwnWallpaperTests.amina))
            XCTAssertNotNil(try item("chat_filter_remove_favorite", of: ChatOwnWallpaperTests.amina))

            // Info: the conversation; To new group: the contact.
            var info: OCTChat?
            var newGroup: OCTFriend?
            page.onPersonInfo = { info = $0 }
            page.onNewGroup = { newGroup = $0 }
            try perform(try item("group_info_button", of: ChatOwnWallpaperTests.amina))
            XCTAssertEqual(info?.uniqueIdentifier, world.amina.chat.uniqueIdentifier)
            let invite = try XCTUnwrap(page.personMenu(for: ChatOwnWallpaperTests.bilal)?.children
                                        .first { $0.title == String(localized: "air_menu_invite_to_group") } as? UIMenu)
            let toNewGroup = try XCTUnwrap(invite.children.first as? UIAction)
            XCTAssertEqual(toNewGroup.title, String(localized: "air_menu_invite_new_group"))
            try perform(toNewGroup)
            XCTAssertEqual(newGroup?.publicKey, ChatOwnWallpaperTests.bilal)

            // Wallpaper: the chat's screen over the page, Back to the page; Rename: the editor of the nickname.
            try perform(try item("chat_wallpaper_item", of: ChatOwnWallpaperTests.amina))
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            let wallpaper = try XCTUnwrap(world.navigation.topViewController as? AirChatWallpaperController,
                                          "\(world.navigation.viewControllers)")
            XCTAssertEqual(wallpaper.chat?.key, ChatWallpaperTarget.key(of: world.amina.chat))
            pop(world.navigation, to: page)
            XCTAssertTrue(world.navigation.topViewController === page, "Back returns to the page")
            try perform(try item("air_dossier_rename", of: ChatOwnWallpaperTests.bilal))
            let rename = try presented(UINavigationController.self, over: world.navigation, by: "Rename")
            XCTAssertTrue(rename.viewControllers.first is TextEditController, "\(rename.viewControllers)")
            closePresented(over: world.navigation)

            // Delete: the chat list's question; the person stays, with no conversation.
            let listDelete = try listQuestion("alert_delete", of: world.amina.chat.uniqueIdentifier)
            try perform(try item("alert_delete", of: ChatOwnWallpaperTests.amina))
            let delete = try presented(UIAlertController.self, over: world.navigation, by: "Delete")
            try assertSameQuestion(delete, as: listDelete)
            XCTAssertFalse(world.amina.chat.isInvalidated, "the chat went before the question was answered")
            try tap(String(localized: "alert_delete"), on: delete)
            closePresented(over: world.navigation)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            XCTAssertTrue(world.amina.chat.isInvalidated, "the conversation is still there")
            XCTAssertFalse(world.amina.friend.isInvalidated, "the contact went with the conversation")
            XCTAssertTrue(page.shown.contains { $0.publicKey == ChatOwnWallpaperTests.amina })
            let contact = try XCTUnwrap(page.personMenu(for: ChatOwnWallpaperTests.amina)?.children)
            XCTAssertEqual(contact.dropLast().map { $0.title },
                           [String(localized: "air_menu_invite_to_group"), String(localized: "air_dossier_rename")])

            // Remove contact: the chat list's question; the person leaves the page.
            let listRemove = try listQuestion("air_menu_remove_contact", of: world.omar.chat.uniqueIdentifier)
            try perform(try item("air_menu_remove_contact", of: ChatOwnWallpaperTests.omar))
            let remove = try presented(UIAlertController.self, over: world.navigation, by: "Remove contact")
            try assertSameQuestion(remove, as: listRemove)
            XCTAssertFalse(world.omar.friend.isInvalidated, "the contact went before the question was answered")
            try tap(String(localized: "alert_delete"), on: remove)
            closePresented(over: world.navigation)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            XCTAssertTrue(world.omar.friend.isInvalidated, "the contact is still there")
            XCTAssertFalse(page.shown.contains { $0.publicKey == ChatOwnWallpaperTests.omar },
                           "the person stays on the page")
            XCTAssertNil(page.personMenu(for: ChatOwnWallpaperTests.omar))

            // A menu open: a new name waits until it went.
            let row = try XCTUnwrap(allViews(AirContactRow.self, in: page.view)
                                        .first { $0.person.publicKey == ChatOwnWallpaperTests.bilal })
            let interaction = try XCTUnwrap(row.interactions.compactMap { $0 as? UIContextMenuInteraction }.first)
            let configuration = try XCTUnwrap(page.contextMenuInteraction(interaction,
                                                                          configurationForMenuAtLocation: .zero))
            page.contextMenuInteraction(interaction, willDisplayMenuFor: configuration, animator: nil)
            world.profile.realm.beginWriteTransaction()
            world.bilal.nickname = "Bilal Ahmed"
            try world.profile.realm.commitWriteTransaction()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            // As the page hears the change (its contacts' notification), however late that comes.
            page.showPeople()
            XCTAssertTrue(page.shown.contains { $0.name == "Bilal" }, "drawn again under the open menu")
            page.contextMenuInteraction(interaction, willEndFor: configuration, animator: nil)
            XCTAssertTrue(page.shown.contains { $0.name == "Bilal Ahmed" }, "not drawn once the menu went")
        }
    }

    /// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): Info of a person, from the Contacts page as from the chat list
    /// (ChatsTabCoordinator.showPersonInfo), opens their conversation on Chats with its dossier, once: from the list,
    /// with the conversation on top already, and twice in a row while another conversation is still being pushed (the
    /// stack takes one change at a time, KhandaqNavigationController). One conversation is pushed, one dossier opens.
    /// The conversations are checked gone before their managers go, as every conversation of these tests.
    func testInfoOfAPersonOpensTheirConversationWithItsDossierOnce() throws {
        try open(["mode": "light"])
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let bilal = try friendChat(profile, key: ChatOwnWallpaperTests.bilal, name: "Bilal")
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = profile.realm
        var held: [AnyObject] = [chats, objects, groups, files, user, friends]
        weak var first: ChatPrivateController?
        weak var other: ChatPrivateController?
        weak var last: ChatPrivateController?
        try autoreleasepool {
            let stack = KhandaqNavigationController(rootViewController: UIViewController())
            let coordinator = ChatsTabCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects,
                                                  submanagerChats: chats, submanagerGroups: groups,
                                                  submanagerFiles: files, submanagerUser: user,
                                                  submanagerFriends: friends, navigationController: stack)
            // The push of another conversation runs its course for real: the stack takes what comes meanwhile after it.
            UIView.setAnimationsEnabled(true)
            let window = try keyWindow(root: stack)
            defer {
                window.rootViewController = nil
                window.isHidden = true
            }
            /// The turns of the main loop until the stack has taken its changes and the screen on top has come.
            func settle() {
                let deadline = Date().addingTimeInterval(5)
                repeat {
                    RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
                } while (stack.isChangingStack || stack.transitionCoordinator != nil) && Date() < deadline
                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
            }
            /// The conversations of the stack, each with the dossiers open in it.
            func conversations() -> [String] {
                return stack.viewControllers.compactMap { $0 as? ChatPrivateController }.map { conversation in
                    let name = conversation.chat.uniqueIdentifier == amina.chat.uniqueIdentifier ? "Amina" : "Bilal"
                    let dossiers = conversation.viewIfLoaded.map { allViews(AirDossierView.self, in: $0).count } ?? 0
                    return "\(name), dossiers \(dossiers)"
                }
            }

            coordinator.showPersonInfo(amina.chat, animated: false)
            settle()
            XCTAssertEqual(conversations(), ["Amina, dossiers 1"], "from the list")
            first = stack.topViewController as? ChatPrivateController

            coordinator.showPersonInfo(amina.chat, animated: false)
            settle()
            XCTAssertEqual(conversations(), ["Amina, dossiers 1"], "on top already")
            XCTAssertTrue(first != nil && stack.topViewController === first, "the conversation was pushed again")

            _ = stack.popToRootViewController(animated: false)
            settle()
            XCTAssertEqual(conversations(), [])
            coordinator.showChat(bilal.chat, animated: true)
            XCTAssertTrue(stack.isChangingStack, "Bilal's conversation is not on its way")
            other = stack.comingTopViewController as? ChatPrivateController
            coordinator.showPersonInfo(amina.chat, animated: false)
            coordinator.showPersonInfo(amina.chat, animated: false)
            settle()
            XCTAssertEqual(conversations(), ["Amina, dossiers 1"], "while another conversation was being pushed")
            last = stack.topViewController as? ChatPrivateController
        }
        waitGone { first ?? other ?? last }
        XCTAssertNil(first ?? other ?? last, "a conversation outlived its test")
        held.removeAll()
    }

    /// The question a page asks is the one the chat list asks: its title, words and answers, the verb in danger.
    private func assertSameQuestion(_ question: UIAlertController, as listed: UIViewController?,
                                    file: StaticString = #filePath, line: UInt = #line) throws {
        let expected = try XCTUnwrap(listed as? UIAlertController, "the chat list asked nothing", file: file, line: line)
        XCTAssertEqual(question.title, expected.title, file: file, line: line)
        XCTAssertEqual(question.message, expected.message, file: file, line: line)
        XCTAssertEqual(question.preferredStyle, expected.preferredStyle, file: file, line: line)
        XCTAssertEqual(question.actions.map { $0.title }, expected.actions.map { $0.title }, file: file, line: line)
        XCTAssertEqual(question.actions.map { $0.style }, expected.actions.map { $0.style }, file: file, line: line)
    }

    /// What `screen` presents, once UIKit shows it (five seconds at most), its presentation over before it is answered
    /// and taken away.
    private func presented<T: UIViewController>(_ type: T.Type, over screen: UIViewController,
                                                by asker: String) throws -> T {
        let deadline = Date().addingTimeInterval(5)
        while !(screen.presentedViewController is T), Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        let shown = try XCTUnwrap(screen.presentedViewController as? T, "\(asker) presented nothing")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        return shown
    }

    /// What `screen` presents taken away, and gone, before the next is asked for (an answer by its handler leaves a
    /// question up).
    private func closePresented(over screen: UIViewController) {
        screen.dismiss(animated: false, completion: nil)
        let deadline = Date().addingTimeInterval(5)
        while screen.presentedViewController != nil, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
    }

    /// Answers a question as a tap on `title` does.
    private func tap(_ title: String, on sheet: UIAlertController) throws {
        let action = try XCTUnwrap(sheet.actions.first { $0.title == title }, "no \(title)")
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    /// The row of `id` in the chat list as it shows it.
    private func entry(of id: String, in list: AirListDataSource) -> AirEntry? {
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices {
                if let entry = list.snapshot.entry(at: IndexPath(row: row, section: section)), entry.id == id {
                    return entry
                }
            }
        }
        return nil
    }

    /// `body` with no chat pinned nor in favorites in the app's defaults; the device's are put back after it.
    private func withoutPins(_ body: () throws -> Void) throws {
        let keys = ["user-info/pinned-chat-keys", "user-info/saved-unpinned", "user-info/favorite-chat-keys"]
        let stored = keys.map { UserDefaults.standard.object(forKey: $0) }
        keys.forEach { UserDefaults.standard.removeObject(forKey: $0) }
        defer {
            for (key, value) in zip(keys, stored) {
                UserDefaults.standard.set(value, forKey: key)
            }
        }
        try body()
    }

    /// The chat list and the Contacts page of one profile, each in a window: Amina and Omar with a conversation, Bilal a
    /// contact with none yet, and the group Book club.
    private struct ContactsWorld {
        let profile: Profile
        let amina: (friend: OCTFriend, chat: OCTChat)
        let bilal: OCTFriend
        let omar: (friend: OCTFriend, chat: OCTChat)
        let table: UITableView
        let list: AirListDataSource
        let page: AirContactsPage
        /// The root of the page's window, where its questions are presented.
        let navigation: UINavigationController
    }

    private func contactsWorld() throws -> ContactsWorld {
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let omar = try friendChat(profile, key: ChatOwnWallpaperTests.omar, name: "Omar")
        let bilal = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        bilal.nickname = "Bilal"
        bilal.publicKey = ChatOwnWallpaperTests.bilal
        bilal.capabilities2 = ""
        profile.manager.add(bilal)
        _ = try groupChat(profile)
        let table = UITableView()
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.realm
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = profile.realm
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        let page = AirContactsPage(objects: objects, chats: chats, friends: friends, groups: groups,
                                   theme: ThemeAppearance.resolvedTheme())
        kept += [table, chats, groups, objects, friends, list, page]
        let holder = UIViewController()
        holder.view.addSubview(table)
        table.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        windows.append(try keyWindow(root: UINavigationController(rootViewController: holder)))
        let navigation = UINavigationController(rootViewController: page)
        windows.append(try keyWindow(root: navigation))
        return ContactsWorld(profile: profile, amina: amina, bilal: bilal, omar: omar, table: table, list: list,
                             page: page, navigation: navigation)
    }

    /// With a folder only: the menu of a person's row open in the list, in English and Arabic, as the system draws it.
    /// The menu is drawn by the system out of the app's layers, so the test asks the run's script for a screenshot of
    /// the simulator (a file "menu-<language>.ready" in the folder, answered by "menu-<language>.taken").
    func testAShotOfTheChatsMenu() throws {
        guard let folder = shots else {
            throw XCTSkip("a picture for the eyes, only with TEST_RUNNER_WALLPAPER_SHOTS")
        }
        // The language as the app sets it, its collection views and the window's direction included: the system's menu
        // is laid out by them.
        defer {
            AppLanguage.set("en")
        }
        for code in ["en", "ar"] {
            AppLanguage.set(code)
            try open(["mode": "light", "background": ["kind": "pattern", "pattern": "dots"],
                      "chats": [ChatOwnWallpaperTests.amina: ["kind": "pattern", "pattern": "honeycomb"]]])
            let profile = try makeProfile()
            let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
            _ = try groupChat(profile)
            let table = UITableView()
            let chats = OCTSubmanagerChatsMock(realm: profile.realm)
            let groups = OCTSubmanagerGroupsMock()
            groups.realm = profile.realm
            let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
            let friends = OCTSubmanagerFriendsMock()
            let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table, submanagerChats: chats,
                                         submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
            kept += [table, chats, groups, objects, friends, list]
            let holder = UIViewController()
            holder.view.backgroundColor = KQColor.bg
            holder.view.addSubview(table)
            let navigation = UINavigationController(rootViewController: holder)
            let window = try keyWindow(height: UIScreen.main.bounds.height, root: navigation)
            window.frame = UIScreen.main.bounds
            AppLanguage.applyDirection(to: window)
            table.frame = UIEdgeInsetsInsetRect(holder.view.bounds, UIEdgeInsets(top: 120, left: 0, bottom: 0, right: 0))
            windows.append(window)
            list.willAppear()
            window.layoutIfNeeded()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
            var path: IndexPath?
            for (section, content) in list.snapshot.sections.enumerated() {
                for row in content.items.indices
                    where list.snapshot.entry(at: IndexPath(row: row, section: section))?.id == amina.chat.uniqueIdentifier {
                    path = IndexPath(row: row, section: section)
                }
            }
            let row = try XCTUnwrap(path, "no row of Amina")
            let interaction = try XCTUnwrap(table.interactions.compactMap { $0 as? UIContextMenuInteraction }.first,
                                            "the list has no menu interaction")
            let presenting = NSSelectorFromString("_presentMenuAtLocation:")
            guard interaction.responds(to: presenting) else {
                throw XCTSkip("this system opens no menu from a test")
            }
            typealias Present = @convention(c) (AnyObject, Selector, CGPoint) -> Void
            let present = unsafeBitCast(interaction.method(for: presenting), to: Present.self)
            let rect = table.rectForRow(at: row)
            present(interaction, presenting, CGPoint(x: rect.midX, y: rect.midY))
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 2))
            let ready = folder.appendingPathComponent("menu-\(code).ready")
            let taken = folder.appendingPathComponent("menu-\(code).taken")
            try? FileManager.default.removeItem(at: taken)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try Data().write(to: ready)
            let deadline = Date().addingTimeInterval(20)
            while !FileManager.default.fileExists(atPath: taken.path), Date() < deadline {
                RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
            }
            XCTAssertTrue(FileManager.default.fileExists(atPath: taken.path), "no screenshot was taken")
            try? FileManager.default.removeItem(at: ready)
            try? FileManager.default.removeItem(at: taken)
            interaction.dismissMenu()
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 1))
            window.rootViewController = nil
            window.isHidden = true
            ThemeAppearance.closeProfile()
        }
    }

    // MARK: - Gone

    /// The dossier's row of a conversation whose managers went opens nothing; the menu has no item for a chat that went.
    func testTheRowAndTheItemDoNothingOnceTheChatOrItsManagersWent() throws {
        try open(["mode": "light"])
        let profile = try makeProfile()
        let amina = try friendChat(profile, key: ChatOwnWallpaperTests.amina, name: "Amina")
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietOwnWallpaperConversation()
        kept += [chats, objects, user, delegate]
        var files: OCTSubmanagerFilesMock? = OCTSubmanagerFilesMock()
        weak var filesGone = files
        weak var gone: ChatPrivateController?
        try autoreleasepool {
            let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: amina.chat,
                                               submanagerChats: chats, submanagerObjects: objects,
                                               submanagerFiles: try XCTUnwrap(files), submanagerUser: user,
                                               delegate: delegate)
            gone = screen
            UIView.setAnimationsEnabled(false)
            let navigation = UINavigationController(rootViewController: screen)
            let window = try keyWindow(root: navigation)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
            defer {
                window.rootViewController = nil
                window.isHidden = true
            }
            try XCTUnwrap(firstView(ChatPrivateTitleView.self, in: window), "no header").sendActions(for: .touchUpInside)
            window.layoutIfNeeded()
            let dossier = try XCTUnwrap(firstView(AirDossierView.self, in: screen.view))
            files = nil
            XCTAssertNil(filesGone, "the files manager is still held")
            dossier.wallpaperRow.sendActions(for: .touchUpInside)
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
            XCTAssertTrue(navigation.topViewController === screen, "a conversation whose managers went opened the screen")
        }
        waitGone { gone }
        XCTAssertNil(gone, "the conversation outlived its test")

        // A screen opened from it while the managers were there writes nothing once they went.
        var there = true
        let opened = screen(target(ChatOwnWallpaperTests.amina, there: { there }))
        opened.choose(.pattern("lines"))
        there = false
        XCTAssertFalse(opened.apply())
        XCTAssertFalse(ThemeAppearance.hasOwnBackground(chat: ChatOwnWallpaperTests.amina))

        // A chat that went has no item.
        let realm = profile.realm
        realm.beginWriteTransaction()
        realm.delete(amina.chat)
        try realm.commitWriteTransaction()
        XCTAssertNil(ChatWallpaperMenu.action(for: amina.chat, from: UIView()))
        XCTAssertNil(ChatWallpaperTarget.key(of: amina.chat))
    }

    /// KHANDAQ (redesign v2, C08 `contact`): Rename is the pencil at the trailing end of the bar the contact profile
    /// takes from the conversation, said by its word.
    private func assertRenameInTheBar(of screen: UIViewController, _ message: String,
                                      file: StaticString = #filePath, line: UInt = #line) throws {
        let rename = try XCTUnwrap(screen.navigationItem.rightBarButtonItems?.first, "\(message): no Rename",
                                   file: file, line: line)
        XCTAssertEqual(rename.accessibilityIdentifier, "air.chat.dossier.rename", message, file: file, line: line)
        XCTAssertEqual(rename.accessibilityLabel, String(localized: "air_dossier_rename"), message, file: file, line: line)
        XCTAssertEqual((screen.navigationItem.titleView as? AirBarTitle)?.text, String(localized: "air_dossier_page_title"),
                       message, file: file, line: line)
    }

    private static func find(_ identifier: String, in view: UIView) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for subview in view.subviews {
            if let found = find(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    // MARK: - The menu's pieces

    /// The items of the menu the list gives a row (its action provider, which UIKit keeps to itself).
    private func menu(of id: String, in list: AirListDataSource, table: UITableView) throws -> [UIMenuElement] {
        var path: IndexPath?
        for (section, content) in list.snapshot.sections.enumerated() {
            for row in content.items.indices where list.snapshot.entry(at: IndexPath(row: row, section: section))?.id == id {
                path = IndexPath(row: row, section: section)
            }
        }
        let indexPath = try XCTUnwrap(path, "the list has no row \(id)")
        return try items(of: try XCTUnwrap(list.tableView(table, contextMenuConfigurationForRowAt: indexPath, point: .zero)))
    }

    /// The items of the menu a configuration makes (its action provider, which UIKit keeps to itself).
    private func items(of configuration: UIContextMenuConfiguration) throws -> [UIMenuElement] {
        let key = "actionProvider"
        guard configuration.responds(to: NSSelectorFromString(key)), let provider = configuration.value(forKey: key) else {
            XCTFail("the menu's configuration keeps no action provider here")
            return []
        }
        typealias Provider = @convention(block) ([UIMenuElement]) -> UIMenu?
        let make = unsafeBitCast(provider as AnyObject, to: Provider.self)
        return try XCTUnwrap(make([]), "no menu").children
    }

    /// Runs an item's handler as a tap does (UIAction keeps it to itself).
    private func perform(_ action: UIAction) throws {
        let key = "handler"
        guard action.responds(to: NSSelectorFromString(key)), let handler = action.value(forKey: key) else {
            XCTFail("the item keeps no handler here")
            return
        }
        typealias Handler = @convention(block) (UIAction) -> Void
        unsafeBitCast(handler as AnyObject, to: Handler.self)(action)
    }

    // MARK: - The profile and its conversations

    private struct Profile {
        let manager: OCTRealmManager
        let realm: RLMRealm
    }

    /// A profile of the test's own, with Amina's and Bilal's chats each made when asked.
    private func makeProfile() throws -> Profile {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-wallpaper-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let manager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        kept.append(manager)
        return Profile(manager: manager, realm: manager.realm)
    }

    /// A contact and their chat, with a few messages a minute apart; then a place they sent (a bubble whose picture is
    /// the map's tile) when asked.
    private func friendChat(_ profile: Profile, key: String, name: String,
                            place: Bool = false) throws -> (friend: OCTFriend, chat: OCTChat) {
        let friendClass = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self)
        // The rows are of the classes `appClass` gives: `as? OCTFriend` asks the test bundle's copy of objcTox alone.
        if let row = friendClass.objects(in: profile.realm, with: NSPredicate(format: "publicKey == %@", key)).firstObject(),
           let chat = profile.manager.getOrCreateChat(with: unsafeBitCast(row, to: OCTFriend.self)) {
            return (unsafeBitCast(row, to: OCTFriend.self), chat)
        }
        let friend = friendClass.init()
        friend.nickname = name
        friend.publicKey = key
        friend.capabilities2 = ""
        profile.manager.add(friend)
        let chat = try XCTUnwrap(profile.manager.getOrCreateChat(with: friend))
        let texts: [(String, Bool)] = [
            ("As-salamu alaykum! Are you coming on Friday?", false), ("Wa alaykum as-salam, yes, after Jumu'ah", true),
            ("السلام عليكم، نلتقي بعد الصلاة", false), ("Отлично, до встречи", true),
        ] + (place ? [(LocationMessage.payload(latitude: 41.00824, longitude: 28.97836), false)] : [])
        let start: TimeInterval = 1_800_000_000
        profile.realm.beginWriteTransaction()
        for (index, text) in texts.enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = text.1 ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            words.text = text.0
            words.isDelivered = text.1
            message.messageText = words
            profile.realm.add(message)
        }
        chat.lastReadDateInterval = start + 60 * TimeInterval(texts.count)
        chat.lastActivityDateInterval = start + 60 * TimeInterval(texts.count)
        try profile.realm.commitWriteTransaction()
        return (friend, chat)
    }

    private func allViews<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        return view.subviews.flatMap { subview -> [T] in
            ((subview as? T).map { [$0] } ?? []) + allViews(type, in: subview)
        }
    }

    /// The group Book club, joined as a member.
    private func groupChat(_ profile: Profile) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = ChatOwnWallpaperTests.group.lowercased()
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        chat.lastActivityDateInterval = 3
        profile.manager.add(chat)
        return chat
    }

    /// A conversation with the contact of `key` in a window of a phone's size on a side, laid out, given to `body`;
    /// then taken apart: out of its window, the window hidden, the screen let go and checked gone before its managers go.
    @discardableResult
    private func withConversation<T>(_ profile: Profile, key: String, dark: Bool, place: Bool = false,
                                     _ body: (ChatPrivateController, UIWindow) throws -> T) throws -> T {
        let pair = try friendChat(profile, key: key, name: key == ChatOwnWallpaperTests.amina ? "Amina" : "Bilal",
                                  place: place)
        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: profile.realm)
        let objects = OCTSubmanagerObjectsMock(realm: profile.realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietOwnWallpaperConversation()
        var held: [AnyObject] = [chats, objects, files, user, delegate]
        weak var gone: ChatPrivateController?
        let result: T = try autoreleasepool {
            let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: pair.chat, submanagerChats: chats,
                                               submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                               delegate: delegate)
            gone = screen
            ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
            let window = try keyWindow(style: dark ? .dark : .light,
                                       root: UINavigationController(rootViewController: screen))
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
            window.layoutIfNeeded()
            defer {
                window.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
                window.rootViewController = nil
                window.isHidden = true
            }
            XCTAssertTrue(screen.view.window === window, "the conversation is not in its window")
            return try body(screen, window)
        }
        waitGone { gone }
        XCTAssertNil(gone, "the conversation with \(key) outlived its test")
        held.removeAll()
        return result
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }

    // MARK: - Pictures

    private func render(_ window: UIWindow) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        return UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
    }

    private func write(_ image: UIImage, to url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
    }

    /// Two pictures of the same size side by side, 16 points apart.
    private func writeSideBySide(_ pictures: [UIImage], to url: URL) throws {
        let size = pictures[0].size
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let gap: CGFloat = 16
        let image = UIGraphicsImageRenderer(size: CGSize(width: size.width * 2 + gap, height: size.height), format: format).image { _ in
            for (index, picture) in pictures.enumerated() {
                picture.draw(at: CGPoint(x: CGFloat(index) * (size.width + gap), y: 0))
            }
        }
        try write(image, to: url)
    }

    // MARK: - Words

    private static func same(_ code: String) -> String {
        return code == "ar" ? "مثل كل الدردشات" : "Same as all chats"
    }

    private static func solidWord(_ code: String) -> String {
        return code == "ar" ? "لون واحد" : "Solid colour"
    }

    /// A view's layers as they stand, at one pixel a point.
    private static func layer(of view: UIView) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        return UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
    }

    /// The most sun-like value (red and green over blue) in the top half of a view's left third and of its right third.
    private static func sunniest(_ view: UIView) -> (left: Int, right: Int) {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: view.bounds, format: format).image { context in
            view.layer.render(in: context.cgContext)
        }
        guard let picture = image.cgImage else {
            return (0, 0)
        }
        let pixels = ChatWallpaperPhotos.pixels(picture)
        let width = picture.width, height = picture.height
        var left = 0, right = 0
        for y in stride(from: 0, to: height / 2, by: 2) {
            for x in stride(from: 0, to: width, by: 2) where x < width / 3 || x >= width - width / 3 {
                guard pixels.indices.contains(y * width + x) else {
                    continue
                }
                let c = KQDerive.channels(pixels[y * width + x])
                let sunny = c.red + c.green - c.blue
                if x < width / 3 {
                    left = Swift.max(left, sunny)
                }
                else {
                    right = Swift.max(right, sunny)
                }
            }
        }
        return (left, right)
    }

    /// The colour of a pixel of a view's layers as they stand, rendered at one pixel a point, #RRGGBBAA.
    private static func pixel(of view: UIView, at point: CGPoint) -> UInt32 {
        var bytes = [UInt8](repeating: 0, count: 4)
        guard let space = CGColorSpace(name: CGColorSpace.sRGB) else {
            return 0
        }
        bytes.withUnsafeMutableBytes { buffer in
            guard let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                          space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return
            }
            // The pixel at `point` from the top left (Core Graphics counts from the bottom).
            context.translateBy(x: -point.x, y: point.y + 1 - view.bounds.height)
            context.translateBy(x: 0, y: view.bounds.height)
            context.scaleBy(x: 1, y: -1)
            view.layer.render(in: context)
        }
        return UInt32(bytes[0]) << 24 | UInt32(bytes[1]) << 16 | UInt32(bytes[2]) << 8 | UInt32(bytes[3])
    }

    /// Two colours within one step in each of red, green and blue.
    private static func near(_ a: UInt32, _ b: UInt32) -> Bool {
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= 1 && abs(x.green - y.green) <= 1 && abs(x.blue - y.blue) <= 1
    }

    /// The sRGB channels of a colour, 0 to 255.
    private static func rgb(_ color: UIColor) -> (Double, Double, Double) {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return (Double(red) * 255, Double(green) * 255, Double(blue) * 255)
    }
}

private final class QuietOwnWallpaperConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}

/// KHANDAQ (X-1): what the list asks its screen to present (the questions of a row's menu).
private final class PresentedQuestions: AirListDataSourceDelegate {
    var controllers: [UIViewController] = []

    func airList(_ list: AirListDataSource, didSelectChat chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestGroupInfo chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestPersonInfo chat: OCTChat) {}
    func airList(_ list: AirListDataSource, didRequestNewGroupWith friend: OCTFriend) {}
    func airList(_ list: AirListDataSource, present controller: UIViewController) {
        controllers.append(controller)
    }
    func airListDidUpdate(_ list: AirListDataSource) {}
    func airListSelectionDidChange(_ list: AirListDataSource) {}
    func airList(_ list: AirListDataSource, didRequestSelectionStartingAt indexPath: IndexPath) {}
}
