// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): a person's colours in the profile and on their
/// screen. Apply writes `theme` custom and `custom` with both sides and only the seeds chosen, keeping what a newer
/// version wrote, and the document reads back as derive.resolve reads it; the palette in force of custom is the
/// vectors'; a swatch writes both sides and Other colour the side edited; Fix, Keep and Apply waiting on unreadable;
/// Cancel, Back and the background write nothing; while custom is the theme no card has the ring.
final class AppearanceYourColoursTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        AirYourColoursController.sideAfterRemake = nil
        super.tearDown()
    }

    private func stored(_ object: [String: Any]) throws -> String {
        var object = object
        object["format"] = AppearanceDocument.format
        let data = try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    private func object(_ json: String?) throws -> [String: Any] {
        let data = try XCTUnwrap(json?.data(using: .utf8), "nothing stored")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func packed(_ hex: String) throws -> UInt32 {
        return try XCTUnwrap(KQDerive.colour(hex), hex)
    }

    /// #rrggbb or #rrggbbaa as #RRGGBBAA in a UInt32, as a palette keeps it.
    private func rgba(_ hex: String) throws -> UInt32 {
        let digits = String(hex.dropFirst())
        let value = try XCTUnwrap(UInt32(digits, radix: 16), hex)
        return digits.count == 6 ? value << 8 | 0xFF : value
    }

    /// The screen of Your colours in a window of its own, its warnings derived at once.
    private func screen(style: UIUserInterfaceStyle = .light, atOnce: Bool = true) -> AirYourColoursController {
        let controller = AirYourColoursController()
        controller.derivesAtOnce = atOnce
        controller.announcesChanges = false
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 1400))
        shown.overrideUserInterfaceStyle = style
        shown.rootViewController = UINavigationController(rootViewController: controller)
        shown.isHidden = false
        controller.view.layoutIfNeeded()
        window = shown
        return controller
    }

    // MARK: The document

    /// Apply writes theme custom and custom with its base and both sides, only the seeds chosen; the seeds at the top
    /// go, the keys that are not seeds stay; the document then reads as derive.resolve reads it.
    func testApplyWritesCustomAsTheContractSaysAndItReadsBack() throws {
        var kept: String? = try stored([
            "theme": "sand", "black": true,
            "custom": ["base": "rose", "accent": "#123456", "x-top": 1,
                       "light": ["ground": "#ffffff", "x-side": "kept"], "dark": "not an object"],
        ])
        var saves = 0
        ThemeAppearance.openProfile(stored: kept, before: .system) { kept = $0; saves += 1 }
        let light = KQSeeds(accent: 0x007BABFF, bubbleOwn: 0xD2EAFFFF)
        let dark = KQSeeds(bubbleOther: 0x26151AFF)
        XCTAssertTrue(ThemeAppearance.applyColours(AppearanceColours(base: "sand", light: light, dark: dark),
                                                   announce: false))
        XCTAssertEqual(saves, 1)
        let written = try object(kept)
        XCTAssertEqual(written["theme"] as? String, "custom")
        XCTAssertEqual(written["black"] as? Bool, true)
        let custom = try XCTUnwrap(written["custom"] as? [String: Any])
        XCTAssertEqual(custom["base"] as? String, "sand", "base is always written")
        XCTAssertNil(custom["accent"], "the seeds at the top go")
        XCTAssertEqual(custom["x-top"] as? Int, 1, "a key that is no seed stays")
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["light"] as? [String: Any])),
                       NSDictionary(dictionary: ["accent": "#007bab", "bubble-own": "#d2eaff", "x-side": "kept"]),
                       "the ground not chosen goes; a key that is no seed stays")
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["dark"] as? [String: Any])),
                       NSDictionary(dictionary: ["bubble-other": "#26151a"]))

        // Read back as derive.resolve reads a document (the vectors "documents").
        let document = try XCTUnwrap(AppearanceDocument(json: try XCTUnwrap(kept)))
        XCTAssertEqual(document.theme(systemDark: false),
                       AppearanceTheme(theme: "custom", base: "sand", variant: "light",
                                       custom: ["accent": "#007bab", "bubble-own": "#d2eaff"]))
        XCTAssertEqual(document.theme(systemDark: true),
                       AppearanceTheme(theme: "custom", base: "sand", variant: "black", custom: ["bubble-other": "#26151a"]))
        XCTAssertEqual(document.colours, AppearanceColours(base: "sand", light: light, dark: dark))

        // Nothing chosen: both sides are still written, empty.
        XCTAssertTrue(ThemeAppearance.applyColours(AppearanceColours(base: "sand", light: KQSeeds(), dark: KQSeeds()),
                                                   announce: false))
        let empty = try XCTUnwrap(try object(kept)["custom"] as? [String: Any])
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(empty["light"] as? [String: Any])),
                       NSDictionary(dictionary: ["x-side": "kept"]))
        XCTAssertEqual((empty["dark"] as? [String: Any])?.count, 0)
    }

    /// The documents of the vectors read as derive.resolve reads them, and the colours of each side are those of
    /// the side asked.
    /// KHANDAQ (redesign v2, C11 `customColors`; Android 0352b7409): Apply is the kit's main button with its check; the
    /// preview bar of Appearance keeps its words alone.
    func testApplyOfYourColoursHasTheKitsCheck() {
        func glyphs(_ button: AirButton) -> [UIImageView] {
            func walk(_ view: UIView) -> [UIView] {
                return view.subviews.flatMap { [$0] + walk($0) }
            }
            return walk(button).compactMap { $0 as? UIImageView }.filter { !$0.isHidden && $0.image != nil }
        }
        let colours = AirYourColoursController()
        XCTAssertEqual(glyphs(colours.bar.applyButton).count, 1, "Apply of Your colours has no check")
        XCTAssertEqual(glyphs(AirThemePreviewBar().applyButton).count, 0)
    }

    func testTheVectorsDocumentsReadTheirColours() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let documents = try XCTUnwrap(vectors["documents"] as? [[String: Any]])
        for vector in documents {
            var object = try XCTUnwrap(vector["document"] as? [String: Any])
            object["format"] = AppearanceDocument.format
            let data = try JSONSerialization.data(withJSONObject: object)
            let document = try XCTUnwrap(AppearanceDocument(json: String(decoding: data, as: UTF8.self)))
            let drawn = document.theme(systemDark: try XCTUnwrap(vector["system_dark"] as? Bool))
            guard drawn.theme == "custom" else {
                continue
            }
            let colours = document.colours
            XCTAssertEqual(colours.base, vector["base"] as? String, "\(object)")
            let side = drawn.variant == "light" ? colours.light : colours.dark
            XCTAssertEqual(side.document, try XCTUnwrap(vector["custom"] as? [String: String]), "\(object)")
        }
    }

    // MARK: The palette in force

    /// While a person's colours are the theme, the palette in force is the base's with them derived over it on each
    /// side: the vectors' "custom" palettes, the dark side black when the document asks.
    func testThePaletteInForceOfCustomIsTheVectors() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let custom = try XCTUnwrap(vectors["custom"] as? [[String: Any]])
        for vector in custom {
            let base = try XCTUnwrap(vector["base"] as? String)
            let variant = try XCTUnwrap(vector["variant"] as? String)
            let seeds = try XCTUnwrap(vector["custom"] as? [String: String])
            let side = variant == "light" ? "light" : "dark"
            ThemeAppearance.openProfile(stored: try stored([
                "theme": "custom", "mode": side, "black": variant == "black",
                "custom": ["base": base, side: seeds],
            ]), before: .system) { _ in }
            let palette = try XCTUnwrap(vector["palette"] as? [String: String])
            let table = variant == "light" ? KQPalette.current.light : KQPalette.current.dark
            XCTAssertEqual(table.count, KQColorRole.allCases.count)
            for role in KQColorRole.allCases where role.rawValue < table.count {
                XCTAssertEqual(String(format: "#%08x", table[role.rawValue]),
                               String(format: "#%08x", try rgba(try XCTUnwrap(palette[role.token]))),
                               "\(base)-\(variant) \(seeds) \(role.token)")
            }
            // The other side is the base's own.
            let other = variant == "light" ? KQPalette.current.dark : KQPalette.current.light
            XCTAssertEqual(other, KQPalette.table(theme: base, side: variant == "light" ? "dark" : "light"))
            XCTAssertTrue(ThemeAppearance.isCustom)
            XCTAssertNil(ThemeAppearance.markedTheme, "no card has the ring")
        }
    }

    /// While custom is the theme, a card previews its theme and Apply writes its id; custom stays for the screen.
    func testACardPreviewsItsThemeWhileCustomIsInForce() throws {
        var kept: String? = try stored(["theme": "custom", "custom": ["base": "rose", "light": ["accent": "#007bab"],
                                                                      "dark": [:]]])
        ThemeAppearance.openProfile(stored: kept, before: .light) { kept = $0 }
        XCTAssertNotEqual(KQPalette.current.light, KQPalette.table(theme: "rose", side: "light"))
        XCTAssertTrue(ThemeAppearance.preview("rose", announce: false), "the card of the base previews it")
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "rose", black: false))
        XCTAssertEqual(ThemeAppearance.markedTheme, "rose")
        XCTAssertTrue(ThemeAppearance.cancelPreview(announce: false))
        XCTAssertNotEqual(KQPalette.current.light, KQPalette.table(theme: "rose", side: "light"), "custom again")
        XCTAssertTrue(ThemeAppearance.preview("rose", announce: false))
        XCTAssertTrue(ThemeAppearance.applyPreview(announce: false))
        let written = try object(kept)
        XCTAssertEqual(written["theme"] as? String, "rose")
        XCTAssertEqual((written["custom"] as? [String: Any])?["base"] as? String, "rose", "custom stays")
        XCTAssertFalse(ThemeAppearance.isCustom)
        XCTAssertEqual(ThemeAppearance.markedTheme, "rose")
    }

    /// Appearance: the row says On while custom is the theme and no card has the ring; Settings names it Your colours.
    func testTheRowAndTheCardsWhileCustomIsTheTheme() throws {
        ThemeAppearance.openProfile(stored: try stored(["theme": "custom", "custom": ["base": "ink", "light": [:],
                                                                                      "dark": [:]]]),
                                    before: .light) { _ in }
        let appearance = AirAppearanceController()
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 900))
        shown.rootViewController = UINavigationController(rootViewController: appearance)
        shown.isHidden = false
        window = shown
        appearance.view.layoutIfNeeded()
        XCTAssertEqual(appearance.yourColoursRow.valueLabel.text, String(localized: "settings_your_colours_on"))
        XCTAssertTrue(appearance.themeCards.cards.allSatisfy { !$0.isMarked }, "no card has the ring")
        // Settings names a person's colours in force by the words of the row, not by the base (DESIGN, "The row of
        // Settings").
        XCTAssertEqual(try settingsAppearanceValue(), String(localized: "settings_your_colours"))

        ThemeAppearance.openProfile(stored: try stored(["theme": "ink"]), before: .light) { _ in }
        XCTAssertEqual(try settingsAppearanceValue(), KQPalette.name("ink", language: AppLanguage.current))
        appearance.showThemes()
        XCTAssertTrue(appearance.yourColoursRow.valueLabel.text?.isEmpty ?? true)
        XCTAssertEqual(appearance.themeCards.cards.filter { $0.isMarked }.map { $0.theme }, ["ink"])
    }

    /// The view under `view` named `identifier`, depth first.
    private static func view(_ identifier: String, in view: UIView) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        return view.subviews.lazy.compactMap { AppearanceYourColoursTests.view(identifier, in: $0) }.first
    }

    /// The value of the Appearance row of Settings as it appears.
    private func settingsAppearanceValue() throws -> String? {
        let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
        let shown = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 900))
        shown.rootViewController = settings
        shown.isHidden = false
        defer { shown.isHidden = true }
        settings.view.layoutIfNeeded()
        func row(in view: UIView) -> AirSettingRow? {
            if let row = view as? AirSettingRow, row.accessibilityIdentifier == "settings.appearance" {
                return row
            }
            return view.subviews.lazy.compactMap { row(in: $0) }.first
        }
        return try XCTUnwrap(row(in: settings.view), "no Appearance row").valueLabel.text
    }

    // MARK: The screen

    /// The screen opens with the base in force and the colours stored when their base is that theme; otherwise none.
    func testTheScreenOpensWithTheColoursOfItsBase() throws {
        ThemeAppearance.openProfile(stored: try stored(["theme": "sand", "mode": "light",
                                                        "custom": ["base": "sand", "light": ["accent": "#007bab"]]]),
                                    before: .system) { _ in }
        var controller = screen()
        XCTAssertEqual(controller.base, "sand")
        XCTAssertEqual(controller.chosen.light, KQSeeds(accent: 0x007BABFF))
        XCTAssertFalse(controller.hasChanges)
        XCTAssertTrue(controller.bar.isHidden, "no bar before a change")

        ThemeAppearance.openProfile(stored: try stored(["theme": "ink", "mode": "dark",
                                                        "custom": ["base": "sand", "light": ["accent": "#007bab"]]]),
                                    before: .system) { _ in }
        controller = screen(style: .dark)
        XCTAssertEqual(controller.base, "ink")
        XCTAssertEqual(controller.chosen.light, KQSeeds(), "colours of another base are not taken")
        XCTAssertTrue(controller.editsDark, "the side in force is edited first")
    }

    /// A swatch writes both sides, Other colour the side edited; the ring follows; Theme's takes the seed out of both.
    func testASwatchWritesBothSidesAndOtherColourOne() throws {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        let controller = screen()
        let group = try XCTUnwrap(controller.groups.first { $0.seed == .bubbleOwn })
        XCTAssertTrue(group.themesChip.isMarked)
        let swatches = KQDerive.swatches(.bubbleOwn)
        guard group.swatchChips.count == 12, swatches.count == 12 else {
            XCTFail("12 swatches of Your messages, \(group.swatchChips.count) chips")
            return
        }
        group.swatchChips[3].sendActions(for: .touchUpInside)
        let swatch = swatches[3]
        XCTAssertEqual(controller.chosen.light.bubbleOwn, swatch.light)
        XCTAssertEqual(controller.chosen.dark.bubbleOwn, swatch.dark)
        XCTAssertTrue(group.swatchChips[3].isMarked)
        XCTAssertFalse(group.themesChip.isMarked)
        XCTAssertEqual(group.swatchChips[3].accessibilityLabel, KQDerive.hex(swatch.light), "said by its #rrggbb")
        XCTAssertFalse(controller.bar.isHidden, "the bar from the first change on")

        var asked: UInt32?
        controller.pickColour = { shown, picked in
            asked = shown
            picked(0x336699FF)
        }
        let accent = try XCTUnwrap(controller.groups.first { $0.seed == .accent })
        accent.otherChip.sendActions(for: .touchUpInside)
        XCTAssertEqual(asked, KQPalette.table(theme: "air", side: "light")?[KQColorRole.accent.rawValue],
                       "the picker starts from the colour shown")
        XCTAssertEqual(controller.chosen.light.accent, 0x336699FF)
        XCTAssertNil(controller.chosen.dark.accent, "Other colour writes the side edited only")
        XCTAssertTrue(accent.otherChip.isMarked)
        XCTAssertEqual(accent.otherChip.colour, 0x336699FF)

        controller.sideControl.select(1)
        controller.sideControl.sendActions(for: .valueChanged)
        XCTAssertTrue(controller.editsDark)
        XCTAssertTrue(accent.themesChip.isMarked, "the dark side has no accent of its own")
        XCTAssertNil(accent.otherChip.colour, "a plus while it holds none")
        XCTAssertEqual(group.swatchChips[3].accessibilityLabel, KQDerive.hex(swatch.dark))

        group.themesChip.sendActions(for: .touchUpInside)
        XCTAssertNil(controller.chosen.light.bubbleOwn)
        XCTAssertNil(controller.chosen.dark.bubbleOwn)
        controller.resetRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(controller.chosen.light, KQSeeds())
        XCTAssertEqual(controller.chosen.dark, KQSeeds())
    }

    /// unreadable: Fix only, and Apply waits and says why; Fix takes the vectors' fix and Apply writes (#ababab since
    /// the kit v2 palette, tools/appearance/theme_vectors.json). Another warning: Keep hides it until that colour changes.
    func testFixKeepAndApplyWaitingOnUnreadable() throws {
        var saves = 0
        var kept: String?
        ThemeAppearance.openProfile(stored: nil, before: .light) { kept = $0; saves += 1 }
        saves = 0
        let controller = screen()
        controller.chooseOther(.bubbleOwn, colour: try packed("#777777"))
        let lines = controller.lines
        XCTAssertEqual(lines.count, 1)
        let line = try XCTUnwrap(lines.first)
        XCTAssertEqual(line.warning.code, .unreadable)
        XCTAssertEqual(line.warning.fix, try packed("#ababab"))
        XCTAssertTrue(line.fixable)
        XCTAssertFalse(line.keepable, "unreadable has Fix only")
        XCTAssertEqual(line.text, String(localized: "settings_colours_warning_side",
                                         String(localized: "settings_colours_own"),
                                         String(localized: "settings_colours_side_light"),
                                         String(localized: "settings_colours_unreadable")))
        XCTAssertTrue(line.text.hasPrefix(String(localized: "settings_colours_own")), line.text)
        XCTAssertTrue(controller.applyWaits)
        XCTAssertFalse(controller.bar.applyButton.isEnabled)
        XCTAssertFalse(controller.bar.note.isHidden)
        XCTAssertEqual(controller.bar.note.text, String(localized: "settings_colours_fix_first"))
        XCTAssertEqual(controller.bar.applyButton.accessibilityHint, String(localized: "settings_colours_fix_first"))
        XCTAssertFalse(controller.apply())
        XCTAssertEqual(saves, 0, "nothing is written while Apply waits")

        controller.fix(line)
        XCTAssertEqual(controller.chosen.light.bubbleOwn, try packed("#ababab"))
        XCTAssertTrue(controller.lines.isEmpty)
        XCTAssertTrue(controller.bar.applyButton.isEnabled)
        XCTAssertTrue(controller.bar.note.isHidden)

        controller.chooseOther(.accent, colour: try packed("#2a6fdb"))
        let accent = try XCTUnwrap(controller.lines.first)
        XCTAssertEqual(accent.warning.code, .accentMeaning)
        XCTAssertEqual(accent.warning.against, .focus)
        XCTAssertTrue(accent.keepable)
        controller.keep(accent)
        XCTAssertTrue(controller.lines.isEmpty, "kept")
        controller.chooseOther(.accent, colour: try packed("#2a70db"))
        XCTAssertEqual(controller.lines.first?.warning.code, .accentMeaning, "back once the colour changed")
        controller.chooseThemes(.accent)

        XCTAssertTrue(controller.apply())
        XCTAssertEqual(saves, 1)
        XCTAssertTrue(controller.bar.isHidden, "Apply writes and the bar goes")
        let custom = try XCTUnwrap(try object(kept)["custom"] as? [String: Any])
        XCTAssertEqual((custom["light"] as? [String: Any])?["bubble-own"] as? String, "#ababab")
        XCTAssertTrue(ThemeAppearance.isCustom)
        XCTAssertEqual(KQDerive.hex(KQPalette.current.light[KQColorRole.bubbleOwn.rawValue]), "#ababab")
    }

    /// "Fix the warning first" stands in the bar over Apply, on Apply's side, left to right and right to left (DESIGN,
    /// "The warnings"; as the desktop and Android place it); Cancel is the contract's word.
    func testFixTheWarningFirstStandsOverApply() throws {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        let direction = UIView.appearance().semanticContentAttribute
        defer {
            UIView.appearance().semanticContentAttribute = direction
        }
        for rightToLeft in [false, true] {
            // As the app in Arabic: every view made from now on reads right to left (AppLanguage), the lines of the
            // warnings too.
            UIView.appearance().semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            let controller = screen()
            if rightToLeft {
                controller.view.forceRightToLeft()
            }
            controller.chooseOther(.bubbleOwn, colour: try packed("#777777"))
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
            controller.view.layoutIfNeeded()
            let bar = controller.bar
            XCTAssertFalse(bar.note.isHidden, "Apply waits")
            let note = bar.note.convert(bar.note.bounds, to: bar)
            let apply = bar.applyButton.convert(bar.applyButton.bounds, to: bar)
            let cancel = bar.cancelButton.convert(bar.cancelButton.bounds, to: bar)
            let side = rightToLeft ? "right to left" : "left to right"
            XCTAssertGreaterThan(note.height, 0, side)
            XCTAssertLessThanOrEqual(note.maxY, apply.minY + 0.5, "\(side): over Apply")
            XCTAssertEqual(note.minX, apply.minX, accuracy: 0.5, "\(side): on Apply's side")
            XCTAssertEqual(note.maxX, apply.maxX, accuracy: 0.5, "\(side): as wide as Apply")
            XCTAssertTrue(rightToLeft ? apply.maxX <= cancel.minX : apply.minX >= cancel.maxX, "\(side): Apply at the end")
            XCTAssertEqual(bar.cancelButton.accessibilityLabel, String(localized: "settings_preview_cancel"))
            // Fix as wide as its word, at the start of its line, not across the screen.
            let fix = try XCTUnwrap(AppearanceYourColoursTests.view("settings.colours.warning.0.fix",
                                                                    in: controller.warningList), "\(side): no Fix")
            let list = controller.warningList.bounds
            let fixFrame = fix.convert(fix.bounds, to: controller.warningList)
            XCTAssertLessThan(fixFrame.width, list.width / 2, "\(side): Fix as wide as its word")
            XCTAssertEqual(rightToLeft ? fixFrame.maxX : fixFrame.minX, rightToLeft ? list.maxX : list.minX,
                           accuracy: 0.5, "\(side): Fix at the start")
            window?.isHidden = true
            window = nil
        }
    }

    /// The same code and seed on both sides is one line, "%1: %2", in the words of the light side; Fix gives each
    /// side its own fix.
    func testAWarningOfBothSidesIsOneLine() throws {
        let light = KQWarning(code: .blends, seed: .ground, token: .bubbleOther, against: .chatGround, value: 0,
                              min: 0.03, fix: 0xF4F4F4FF)
        let dark = KQWarning(code: .blends, seed: .ground, token: .bubbleOwn, against: .chatGround, value: 0,
                             min: 0.03, fix: 0x101010FF)
        let alone = KQWarning(code: .marks, seed: .accent, token: .switchOn, against: .bg, value: 2, min: 3, fix: nil)
        let lines = AirColoursLine.lines(light: [light], dark: [alone, dark])
        guard lines.count == 2 else {
            XCTFail("\(lines.count) lines")
            return
        }
        XCTAssertTrue(lines[0].both)
        XCTAssertEqual(lines[0].text, String(localized: "settings_colours_warning",
                                             String(localized: "settings_colours_ground"),
                                             String(localized: "settings_colours_blends")))
        XCTAssertTrue(lines[0].text.hasSuffix(String(localized: "settings_colours_blends")), lines[0].text)
        XCTAssertFalse(lines[1].both)
        XCTAssertTrue(lines[1].dark)
        XCTAssertFalse(lines[1].fixable, "no fix, no Fix")

        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        let controller = screen()
        controller.fix(lines[0])
        XCTAssertEqual(controller.chosen.light.ground, 0xF4F4F4FF)
        XCTAssertEqual(controller.chosen.dark.ground, 0x101010FF)
    }

    /// Cancel puts back the colours the screen opened with and stays; the app going to the background is Cancel; Back
    /// writes nothing.
    func testCancelBackAndTheBackgroundWriteNothing() throws {
        var saves = 0
        ThemeAppearance.openProfile(stored: try stored(["theme": "emerald"]), before: .light) { _ in saves += 1 }
        let controller = screen()
        controller.chooseSwatch(.ground, index: 2)
        XCTAssertTrue(controller.hasChanges)
        controller.bar.cancelButton.sendActions(for: .touchUpInside)
        XCTAssertFalse(controller.hasChanges)
        XCTAssertTrue(controller.bar.isHidden)
        XCTAssertEqual(controller.chosen.light, KQSeeds())

        controller.chooseSwatch(.ground, index: 2)
        NotificationCenter.default.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertFalse(controller.hasChanges, "the background is Cancel")

        controller.chooseSwatch(.accent, index: 1)
        let navigation = try XCTUnwrap(controller.navigationController)
        navigation.setViewControllers([UIViewController()], animated: false)
        XCTAssertEqual(saves, 0, "Cancel, the background and Back wrote nothing")
        XCTAssertFalse(ThemeAppearance.isCustom)
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "emerald", black: false))
    }

    /// Off the main thread, the warnings come back to the screen; Apply tapped before them derives at once.
    func testTheWarningsAreDerivedOffTheMainThread() throws {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        let controller = screen(atOnce: false)
        let arrived = expectation(description: "the warnings of the colours chosen")
        controller.chooseOther(.bubbleOwn, colour: try packed("#777777"))
        XCTAssertNil(controller.warnings, "being derived")
        func wait() {
            if controller.warnings != nil {
                arrived.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: wait)
            }
        }
        wait()
        waitForExpectations(timeout: 30)
        XCTAssertEqual(controller.lines.first?.warning.code, .unreadable)
        XCTAssertFalse(controller.bar.applyButton.isEnabled)

        controller.chooseOther(.bubbleOwn, colour: try packed("#a6a6a6"))
        XCTAssertNil(controller.warnings)
        XCTAssertTrue(controller.apply(), "Apply derives what it needs at once")
        XCTAssertTrue(ThemeAppearance.isCustom)
    }
}
