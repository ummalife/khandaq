// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 2b, part 2, design/DESIGN.md "Themes on the clients"): the six themes and black in the
/// profile. The palette in force is the open profile's theme on the side of the mode and the system, black when it
/// asks; a preview writes nothing until Apply and Cancel puts the theme in force back; Restore makes the document a
/// new profile's and keeps what a newer version wrote; the roles of the screens before Air follow the palette; the
/// names are those of tokens.json; a card is drawn in its own theme. The profiles here are their stored text.
final class AppearanceThemeTests: XCTestCase {
    private let light = UITraitCollection(userInterfaceStyle: .light)
    private let dark = UITraitCollection(userInterfaceStyle: .dark)

    override func tearDown() {
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        super.tearDown()
    }

    private func authored(_ key: String) throws -> [String: String] {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let authored = try XCTUnwrap(vectors["authored"] as? [String: [String: String]], "no \"authored\"")
        return try XCTUnwrap(authored[key], "no \(key)")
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

    /// #RRGGBB of a colour as drawn at `traits`.
    private func hex(_ color: UIColor, _ traits: UITraitCollection? = nil) -> String {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        (traits.map { color.resolvedColor(with: $0) } ?? color).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return String(format: "#%02x%02x%02x", Int((red * 255).rounded()), Int((green * 255).rounded()),
                      Int((blue * 255).rounded()))
    }

    // MARK: The document

    func testAThemeAndBlackAreWrittenOnlyWhereTheyReadDifferently() throws {
        var document = try XCTUnwrap(AppearanceDocument(json: try stored(["theme": "dusk", "black": "yes",
                                                                         "x-newer": [1, 2]])))
        XCTAssertEqual(document.themeChoice, "air", "a theme not known reads as Air")
        XCTAssertFalse(document.black, "only JSON's true is black")
        document.themeChoice = "air"
        document.black = false
        XCTAssertEqual(document.object["theme"] as? String, "dusk", "what reads the same is not written")
        XCTAssertEqual(document.object["black"] as? String, "yes")
        document.themeChoice = "sand"
        document.black = true
        XCTAssertEqual(document.object["theme"] as? String, "sand")
        XCTAssertEqual(document.object["black"] as? Bool, true)
        document.themeChoice = "dusk"
        XCTAssertEqual(document.themeChoice, "sand", "a theme not known is not written")
        XCTAssertEqual(document.object["x-newer"] as? [Int], [1, 2])
        XCTAssertEqual(document.theme(systemDark: true), AppearanceTheme(theme: "sand", base: "sand", variant: "black",
                                                                        custom: nil))

        var empty = AppearanceDocument()
        empty.themeChoice = "air"
        empty.black = false
        XCTAssertEqual(empty.object["theme"] as? String, "air", "a value missing is written")
        XCTAssertEqual(empty.object["black"] as? Bool, false)
    }

    func testRestoreIsANewProfileWithWhatANewerVersionWroteKept() throws {
        let full: [String: Any] = [
            "version": 1, "mode": "dark", "theme": "custom", "black": true,
            "custom": ["base": "rose", "accent": "#123456"], "background": ["kind": "pattern"], "chats": ["AB": [:]],
            "density": "regular", "type": ["message": 1.5, "interface": 1.2, "weight": "heavier", "x-type": 1],
            "x-newer": ["kept": true], "accent-sync": "on",
        ]
        let restored = try XCTUnwrap(AppearanceDocument(json: try stored(full))).restored()
        var expected = AppearanceDocument.newProfile().object
        expected["x-newer"] = ["kept": true]
        expected["accent-sync"] = "on"
        XCTAssertEqual(NSDictionary(dictionary: restored.object), NSDictionary(dictionary: expected))
        XCTAssertEqual(restored.theme(systemDark: false), AppearanceTheme(theme: "air", base: "air", variant: "light",
                                                                         custom: nil))
        XCTAssertEqual(restored.mode, .system)
        XCTAssertEqual(restored.density, .compact)
        XCTAssertEqual(restored.text, AppearanceText())
    }

    /// KHANDAQ (task 56, APP-15 level 1, design/DESIGN.md "Colours of the whole app"): the documents of the vectors
    /// "app" read as derive.resolve_app reads them: what resolve gives, and the person's bars and screens of the side
    /// in force, from that side or from the top of custom; none for an authored theme.
    func testTheAppDocumentsReadTheirBarsAndScreens() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let app = try XCTUnwrap(vectors["app"] as? [String: Any], "no \"app\"")
        let documents = try XCTUnwrap(app["documents"] as? [[String: Any]], "no \"app\".\"documents\"")
        XCTAssertGreaterThanOrEqual(documents.count, 7)
        for vector in documents {
            let object = try XCTUnwrap(vector["document"] as? [String: Any])
            let document = try XCTUnwrap(AppearanceDocument(json: try stored(object)))
            let systemDark = try XCTUnwrap(vector["system_dark"] as? Bool)
            XCTAssertEqual(document.theme(systemDark: systemDark),
                           AppearanceTheme(theme: try XCTUnwrap(vector["theme"] as? String),
                                           base: try XCTUnwrap(vector["base"] as? String),
                                           variant: try XCTUnwrap(vector["variant"] as? String),
                                           custom: vector["custom"] as? [String: String]), "\(object)")
            XCTAssertEqual(document.appSeeds(systemDark: systemDark), vector["app"] as? [String: String], "\(object)")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 1): Apply of Your colours keeps a person's bars and screens on each side as they
    /// hold there, though the screen does not show them yet, as Android's Apply of APP-15 level 3: a side's own stay on
    /// it, those at the top of custom go to each side that has no object of its own, and the top keeps none. Bars that
    /// are no colour stay where they were, as a key that is no seed.
    func testApplyOfYourColoursKeepsBarsAndScreensAsTheyHold() throws {
        var document = try XCTUnwrap(AppearanceDocument(json: try stored([
            "theme": "custom",
            "custom": ["base": "rose", "accent": "#123456", "bars": "#FFFFFF", "screens": "#fffcf7", "x-top": 1,
                       "light": ["screens": "#F4F0E8", "ground": "#ffffff", "bars": "white", "x-side": true]],
        ])))
        XCTAssertEqual(document.appSeeds(systemDark: false), ["screens": "#f4f0e8"])
        XCTAssertEqual(document.appSeeds(systemDark: true), ["bars": "#ffffff", "screens": "#fffcf7"])
        let light = KQSeeds(accent: 0x007BABFF), dark = KQSeeds(bubbleOther: 0x26151AFF)
        document.setColours(AppearanceColours(base: "sand", light: light, dark: dark))
        let custom = try XCTUnwrap(document.object["custom"] as? [String: Any])
        for seed in ["accent", "bars", "screens"] {
            XCTAssertNil(custom[seed], "\(seed) stays at the top")
        }
        XCTAssertEqual(custom["x-top"] as? Int, 1, "a key that is no seed stays")
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["light"] as? [String: Any])),
                       NSDictionary(dictionary: ["accent": "#007bab", "screens": "#f4f0e8", "bars": "white",
                                                 "x-side": true]),
                       "the side's own screens stay, its bars that are no colour too; those at the top do not hold here")
        XCTAssertEqual(NSDictionary(dictionary: try XCTUnwrap(custom["dark"] as? [String: Any])),
                       NSDictionary(dictionary: ["bubble-other": "#26151a", "bars": "#ffffff", "screens": "#fffcf7"]),
                       "those at the top, which held on this side, come to it")
        XCTAssertEqual(document.themeChoice, "custom")
        XCTAssertEqual(document.appSeeds(systemDark: false), ["screens": "#f4f0e8"])
        XCTAssertEqual(document.appSeeds(systemDark: true), ["bars": "#ffffff", "screens": "#fffcf7"])
        XCTAssertEqual(document.colours, AppearanceColours(base: "sand", light: light, dark: dark))
    }

    // MARK: The palette in force

    func testThePaletteInForceIsTheOpenProfilesThemeOnTheSideOfTheModeAndBlack() throws {
        ThemeAppearance.openProfile(stored: try stored(["theme": "ink", "black": true]), before: .system) { _ in }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "ink", black: true))
        XCTAssertEqual(hex(KQColor.bg, light), try authored("ink-light")["bg"])
        XCTAssertEqual(hex(KQColor.bg, dark), try authored("ink-black")["bg"])
        XCTAssertEqual(hex(KQColor.bubbleOwn, dark), try authored("ink-black")["bubble-own"])

        ThemeAppearance.openProfile(stored: try stored(["theme": "rose", "mode": "light"]), before: .system) { _ in }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "rose", black: false))
        XCTAssertEqual(hex(KQColor.bubbleOwn, dark), try authored("rose-dark")["bubble-own"])

        // A theme not known draws as Air; so does the sign-in, whatever the profile drew.
        ThemeAppearance.openProfile(stored: try stored(["theme": "dusk"]), before: .system) { _ in }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
        ThemeAppearance.openProfile(stored: try stored(["theme": "emerald"]), before: .system) { _ in }
        ThemeAppearance.closeProfile()
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
    }

    func testEachProfileKeepsAThemeOfItsOwn() throws {
        var first: String?
        var second: String?
        ThemeAppearance.startNewProfile { first = $0 }
        ThemeAppearance.startNewProfile { second = $0 }

        ThemeAppearance.openProfile(stored: first, before: .system) { first = $0 }
        XCTAssertTrue(ThemeAppearance.preview("sand", announce: false))
        XCTAssertTrue(ThemeAppearance.applyPreview(announce: false))
        ThemeAppearance.openProfile(stored: second, before: .system) { second = $0 }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false), "the other profile kept Air")
        XCTAssertTrue(ThemeAppearance.preview("emerald", announce: false))
        XCTAssertTrue(ThemeAppearance.applyPreview(announce: false))
        ThemeAppearance.chooseBlack(true, announce: false)

        ThemeAppearance.openProfile(stored: first, before: .system) { first = $0 }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "sand", black: false))
        ThemeAppearance.openProfile(stored: second, before: .system) { second = $0 }
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "emerald", black: true))
        XCTAssertEqual(try object(first)["theme"] as? String, "sand")
        XCTAssertEqual(try object(second)["theme"] as? String, "emerald")
        XCTAssertEqual(try object(second)["black"] as? Bool, true)
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): the palette in force draws the
    /// person's bars and screens of each side as KQDerive.app derives them, the black side taking the dark ones, and
    /// the roles of a bar only on a side with bars. A second profile with the same colours of the conversation and
    /// other bars and screens draws its own: the palette kept from the first is not taken for it.
    func testThePaletteInForceDrawsTheBarsAndScreensOfEachSide() throws {
        let accent: UInt32 = 0x2A6FDBFF
        let sides: [(light: KQSeeds, dark: KQSeeds)] = [
            (KQSeeds(accent: accent, bars: 0xFFFFFFFF, screens: 0xFFFCF7FF),
             KQSeeds(accent: accent, screens: 0x1F1820FF)),
            (KQSeeds(accent: accent, bars: 0x1C252FFF),
             KQSeeds(accent: accent, bars: 0x0A3537FF, screens: 0x1F1820FF)),
        ]
        for (index, side) in sides.enumerated() {
            let custom: [String: Any] = ["base": "rose", "light": side.light.document, "dark": side.dark.document]
            ThemeAppearance.openProfile(stored: try stored(["theme": "custom", "black": true, "custom": custom]),
                                        before: .system) { _ in }
            let light = KQDerive.app(base: "rose", colours: side.light, variant: .light)
            let dark = KQDerive.app(base: "rose", colours: side.dark, variant: .black)
            XCTAssertEqual(KQPalette.current, KQPalette(theme: "rose", black: true, light: light.palette,
                                                        dark: dark.palette, lightBars: light.bars, darkBars: dark.bars),
                           "profile \(index + 1)")
            XCTAssertEqual(hex(KQColor.surface, self.light),
                           KQDerive.hex(side.light.screens ?? light.palette[KQColorRole.surface.rawValue]),
                           "profile \(index + 1): the screens of the light side")
            XCTAssertEqual(hex(KQColor.surface, self.dark), "#1f1820",
                           "profile \(index + 1): the screens of the dark side")
            XCTAssertEqual(hex(KQColor.bar(.bar, or: KQColor.surface), self.light), KQDerive.hex(side.light.bars ?? 0),
                           "profile \(index + 1): the bars of the light side")
            XCTAssertEqual(hex(KQColor.bar(.bar, or: KQColor.surface), self.dark),
                           side.dark.bars.map(KQDerive.hex) ?? "#1f1820",
                           "profile \(index + 1): the bars of the dark side, else its screens")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2a): a document another device wrote, or a look imported from a link, may bring
    /// screens that hold Apply (Your colours applies none): the palette in force draws the theme's screens on that side
    /// with the person's bars there, derived on them, and the other side as it is, its screens and its bars. The
    /// document keeps what it was given.
    func testScreensThatHoldApplyOnOneSideDrawTheThemesThere() throws {
        let light = KQSeeds(bars: 0x808080FF, screens: 0x1C252FFF)
        let dark = KQSeeds(bars: 0x0A3537FF, screens: 0x262A30FF)
        let custom: [String: Any] = ["base": "air", "light": light.document, "dark": dark.document]
        XCTAssertTrue(KQDerive.app(base: "air", colours: light, variant: .light).appWarnings
            .contains { $0.seed == .screens && $0.blocks }, "the screens of the light side hold Apply")
        XCTAssertTrue(KQDerive.app(base: "air", colours: dark, variant: .dark).appWarnings.isEmpty,
                      "those of the dark side give no warning")
        var drawn = light
        drawn.screens = nil
        let shownLight = KQDerive.app(base: "air", colours: drawn, variant: .light)
        let shownDark = KQDerive.app(base: "air", colours: dark, variant: .dark)
        let expected = KQPalette(theme: "air", black: false, light: shownLight.palette, dark: shownDark.palette,
                                 lightBars: shownLight.bars, darkBars: shownDark.bars)

        var synced: String? = try stored(["theme": "custom", "custom": custom])
        ThemeAppearance.openProfile(stored: synced, before: .system) { synced = $0 }
        XCTAssertEqual(KQPalette.current, expected, "a document another device wrote")
        let themes = KQDerive.customPalette(base: "air", colours: KQSeeds(), variant: .light)
        XCTAssertEqual(hex(KQColor.surface, self.light), KQDerive.hex(themes[KQColorRole.surface.rawValue]),
                       "the theme's screens, light")
        XCTAssertEqual(hex(KQColor.surface, self.dark), "#262a30", "the person's screens, dark")

        var imported: String? = try stored(["theme": "air"])
        ThemeAppearance.openProfile(stored: imported, before: .system) { imported = $0 }
        let look: [String: Any] = ["theme": "custom", "custom": custom]
        let json = try JSONSerialization.data(withJSONObject: look, options: [.sortedKeys])
        let head = "1." + KQExchange.base64url(json)
        let link = "https://khandaq.org/a#" + head + "." + KhandaqLink.linkCheck(kind: "a", head: head)
        XCTAssertTrue(ThemeAppearance.applyLook(try XCTUnwrap(KQExchange.readLink(link).look), announce: false))
        XCTAssertEqual(KQPalette.current, expected, "a look imported from a link")
        let written = try XCTUnwrap(try object(imported)["custom"] as? [String: Any])
        XCTAssertEqual((written["light"] as? [String: Any])?["screens"] as? String, "#1c252f",
                       "the document keeps the screens it was given")
    }

    /// KHANDAQ (task 56, APP-15 level 2a): a change of a person's bars alone makes the app again, though the table of
    /// the side on the screen stays as it was (AppCoordinator.makesAgain, KQPalette.drawsSide): the bar of the tabs
    /// takes the bars in force as it is made. Bars that come or go on the side not on the screen only restyle the
    /// window, as any change there does.
    func testAChangeOfBarsAloneMakesTheAppAgain() throws {
        func opened(_ light: KQSeeds) throws -> KQPalette {
            let custom: [String: Any] = ["base": "air", "light": light.document, "dark": [String: Any]()]
            ThemeAppearance.openProfile(stored: try stored(["theme": "custom", "custom": custom]),
                                        before: .system) { _ in }
            return KQPalette.current
        }
        var light = KQSeeds(screens: 0xFFF4E0FF)
        let withoutBars = try opened(light)
        light.bars = 0x00675AFF
        let withBars = try opened(light)
        XCTAssertEqual(withBars.light, withoutBars.light, "the table of the light side stays")
        XCTAssertNotNil(withBars.lightBars, "the bars of the light side are drawn")
        for (palette, applied, what) in [(withBars, withoutBars, "bars that come"),
                                         (withoutBars, withBars, "bars that go")] {
            XCTAssertTrue(AppCoordinator.makesAgain(dark: false, appliedDark: false, palette: palette,
                                                    applied: applied), "\(what), the light side on the screen")
            XCTAssertFalse(AppCoordinator.makesAgain(dark: true, appliedDark: true, palette: palette,
                                                     applied: applied), "\(what), the dark side on the screen")
        }
        XCTAssertFalse(AppCoordinator.makesAgain(dark: false, appliedDark: false, palette: withBars,
                                                 applied: withBars), "the same bars")
        XCTAssertTrue(AppCoordinator.makesAgain(dark: true, appliedDark: false, palette: withBars,
                                                applied: withBars), "the other side on the screen")
    }

    func testAPreviewWritesNothingUntilApplyAndCancelPutsTheThemeInForceBack() throws {
        var saves = 0
        var kept: String? = try stored(["theme": "air", "x-newer": 7])
        ThemeAppearance.openProfile(stored: kept, before: .system) { kept = $0; saves += 1 }

        XCTAssertTrue(ThemeAppearance.preview("rose", announce: false))
        XCTAssertEqual(saves, 0, "a preview writes nothing")
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "rose", black: false))
        XCTAssertEqual(ThemeAppearance.theme, "air")
        XCTAssertEqual(ThemeAppearance.shownTheme, "rose")
        XCTAssertFalse(ThemeAppearance.preview("rose", announce: false), "the theme previewed is no change")
        XCTAssertFalse(ThemeAppearance.preview("dusk", announce: false), "a theme not known is not previewed")

        // The card of the theme in force is Cancel.
        XCTAssertTrue(ThemeAppearance.preview("air", announce: false))
        XCTAssertNil(ThemeAppearance.previewTheme)
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))

        XCTAssertTrue(ThemeAppearance.preview("ink", announce: false))
        XCTAssertTrue(ThemeAppearance.cancelPreview(announce: false))
        XCTAssertFalse(ThemeAppearance.cancelPreview(announce: false), "no preview is open")
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
        XCTAssertEqual(saves, 0)

        // Black applies at once and keeps the preview open.
        XCTAssertTrue(ThemeAppearance.preview("ink", announce: false))
        ThemeAppearance.chooseBlack(true, announce: false)
        XCTAssertEqual(saves, 1)
        XCTAssertEqual(ThemeAppearance.previewTheme, "ink")
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "ink", black: true))
        XCTAssertEqual(try object(kept)["theme"] as? String, "air", "black wrote no theme")

        XCTAssertTrue(ThemeAppearance.applyPreview(announce: false))
        XCTAssertFalse(ThemeAppearance.applyPreview(announce: false), "nothing is previewed any more")
        XCTAssertEqual(saves, 2)
        XCTAssertNil(ThemeAppearance.previewTheme)
        XCTAssertEqual(ThemeAppearance.theme, "ink")
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "ink", black: true))
        XCTAssertEqual(try object(kept)["theme"] as? String, "ink")
        XCTAssertEqual(try object(kept)["x-newer"] as? Int, 7)

        // A preview left open is not carried into the next profile, nor into the sign-in.
        XCTAssertTrue(ThemeAppearance.preview("sand", announce: false))
        ThemeAppearance.closeProfile()
        XCTAssertNil(ThemeAppearance.previewTheme)
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
        XCTAssertFalse(ThemeAppearance.preview("sand", announce: false), "no profile, no preview")
    }

    func testRestorePutsWhatANewProfileStartsWithInForce() throws {
        var kept: String? = try stored(["mode": "dark", "theme": "sand", "black": true, "density": "regular",
                                        "type": ["message": 1.5, "interface": 1.2], "x-newer": "kept"])
        ThemeAppearance.openProfile(stored: kept, before: .system) { kept = $0 }
        XCTAssertTrue(ThemeAppearance.preview("rose", announce: false))
        ThemeAppearance.restore(announce: false)

        XCTAssertNil(ThemeAppearance.previewTheme)
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
        XCTAssertEqual(ThemeAppearance.text, AppearanceText())
        XCTAssertEqual(KQFont.interfaceSize, 1)
        XCTAssertEqual(ThemeAppearance.density, .compact)
        if UserDefaultsManager().launchThemePreference == nil {
            XCTAssertEqual(ThemeAppearance.preference, .system)
        }
        var expected = AppearanceDocument.newProfile().object
        expected["x-newer"] = "kept"
        XCTAssertEqual(NSDictionary(dictionary: try object(kept)), NSDictionary(dictionary: expected))
    }

    // MARK: The screens before Air, the names, the cards

    /// The roles of the screens before Air come from the palette in force: with Air, the yaml build.py wrote, colour
    /// for colour; with another theme, its colours.
    func testTheOldRolesFollowThePaletteInForce() throws {
        for (resource, isDark) in [("default-theme", false), ("dark-theme", true)] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: resource, ofType: "yaml"))
            let yaml = try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
            let drawn = try ThemeAppearance.loadTheme(dark: isDark)
            for type in Theme.ColorType.allValues {
                XCTAssertEqual(hex(drawn.colorForType(type)), hex(yaml.colorForType(type)), "\(resource) \(type.rawValue)")
            }
        }
        KQPalette.current = KQPalette(theme: "sand", black: true)
        let sandLight = try authored("sand-light")
        let sandBlack = try authored("sand-black")
        let day = try ThemeAppearance.loadTheme(dark: false)
        let night = try ThemeAppearance.loadTheme(dark: true)
        XCTAssertEqual(hex(day.colorForType(.NormalBackground)), sandLight["surface"])
        XCTAssertEqual(hex(night.colorForType(.NormalBackground)), sandBlack["surface"])
        XCTAssertEqual(hex(night.colorForType(.SettingsBackground)), sandBlack["bg"])
        XCTAssertEqual(hex(day.colorForType(.NormalText)), sandLight["ink"])
        // The lock and the placeholder before a profile stay Air (design/DESIGN.md, "Before a profile is open").
        XCTAssertEqual(hex(ThemeAppearance.systemTheme().colorForType(.NormalBackground)),
                       hex(Theme(palette: KQPalette(theme: "air", black: false),
                                 dark: ThemeAppearance.systemIsDark).colorForType(.NormalBackground)))
        XCTAssertEqual(hex(ThemeAppearance.placeholderBackgroundColor, light), try authored("air-light")["surface"])
    }

    func testTheNamesAreThoseOfTokens() throws {
        let tokens = try AppearanceCascadeTests.json("design/system/tokens.json")
        let themes = try XCTUnwrap(tokens["themes"] as? [String: Any])
        let ids = themes.keys.filter { !$0.hasPrefix("$") }
        XCTAssertEqual(Set(ids), Set(KQPalette.themes))
        for id in ids {
            let spec = try XCTUnwrap(themes[id] as? [String: Any])
            let names = try XCTUnwrap(spec["names"] as? [String: String], id)
            for language in AppLanguage.supportedCodes {
                if let name = names[language] {
                    XCTAssertEqual(KQPalette.name(id, language: language), name, "\(id) \(language)")
                } else {
                    // KHANDAQ (task 25): a language beyond tokens.json's names the theme from its translation memory
                    // (design/system/build.py --check holds them to it).
                    XCTAssertFalse(KQPalette.name(id, language: language).isEmpty, "\(id) \(language)")
                }
            }
            XCTAssertEqual(KQPalette.name(id, language: "he"), names["en"], "\(id): a language outside the set reads English")
        }
        XCTAssertEqual(KQPalette.name("dusk", language: "en"), "dusk")
    }

    /// A card is said "Theme: <name>", the name in the app's language (design/DESIGN.md, "A card").
    func testACardIsSaidByItsName() {
        let card = AirThemeCard(theme: "sand")
        let name = KQPalette.name("sand", language: AppLanguage.current)
        XCTAssertEqual(card.accessibilityLabel, String(localized: "settings_theme_card", name))
        XCTAssertTrue(card.accessibilityLabel?.hasSuffix(name) ?? false, card.accessibilityLabel ?? "no label")
        XCTAssertFalse(card.accessibilityLabel?.contains("(null)") ?? true, card.accessibilityLabel ?? "no label")
    }

    /// A card is drawn in its own theme on the side asked, whatever the palette in force, which it leaves as it was.
    func testACardIsDrawnInItsOwnTheme() throws {
        KQPalette.current = KQPalette(theme: "ink", black: false)
        for (side, isDark, black) in [("light", false, false), ("dark", true, false), ("black", true, true)] {
            let image = AirThemeCardArt.image(theme: "rose", black: black, dark: isDark, rightToLeft: false)
            XCTAssertEqual(image.size, CGSize(width: KQSize.themeCard, height: KQSize.themeCardHeight))
            let colours = try authored("rose-\(side)")
            // Bottom left: the ground (inside the round corner); top left, above the words: theirs; bottom right,
            // under the words: ours.
            XCTAssertEqual(pixel(image, at: CGPoint(x: 5, y: 74)), colours["chat-ground"], "\(side) ground")
            XCTAssertEqual(pixel(image, at: CGPoint(x: 22, y: 10)), colours["bubble-other"], "\(side) theirs")
            XCTAssertEqual(KQPalette.current, KQPalette(theme: "ink", black: false), "the palette in force is back")
        }
        let mirrored = AirThemeCardArt.image(theme: "rose", black: false, dark: false, rightToLeft: true)
        XCTAssertEqual(pixel(mirrored, at: CGPoint(x: KQSize.themeCard - 22, y: 10)), try authored("rose-light")["bubble-other"],
                       "right to left, theirs stands at the right")
    }

    /// KHANDAQ (19.12.2026, main): right to left the card is the mirror of the card left to right: our bubble as tall,
    /// the mark beside the words, not on a line of its own under them, and both bubbles whole in the card. A Latin "Aa"
    /// ran against the interface, so our bubble grew a line for the mark and the card cut it.
    func testARightToLeftCardIsTheMirrorOfALeftToRightOne() throws {
        let leftToRight = AirThemeCardArt.conversation(dark: false, rightToLeft: false)
        let leftMark = try XCTUnwrap(mark(of: leftToRight.ours), "our bubble has no mark")
        XCTAssertGreaterThan(leftMark.frame.midX, leftToRight.ours.bounds.midX, "left to right the mark ends the words")
        for dark in [false, true] {
            let mirrored = AirThemeCardArt.conversation(dark: dark, rightToLeft: true)
            let stage = mirrored.stage.bounds
            XCTAssertEqual(mirrored.ours.frame.height, leftToRight.ours.frame.height, accuracy: 0.5,
                           "dark \(dark): our bubble grew a line right to left")
            XCTAssertEqual(mirrored.theirs.frame.height, leftToRight.theirs.frame.height, accuracy: 0.5)
            XCTAssertEqual(mirrored.ours.frame.width, leftToRight.ours.frame.width, accuracy: 0.5)
            for bubble in [mirrored.theirs, mirrored.ours] {
                XCTAssertTrue(stage.contains(bubble.frame), "dark \(dark): \(bubble.frame) leaves the card \(stage)")
            }
            XCTAssertLessThan(mirrored.ours.frame.minX, mirrored.theirs.frame.minX, "ours stands at the left")
            XCTAssertEqual(mirrored.ours.frame.minX, stage.width - leftToRight.ours.frame.maxX, accuracy: 0.5,
                           "ours is not the mirror of ours")
            // Beside the words, on their line, at their left.
            let rightMark = try XCTUnwrap(mark(of: mirrored.ours), "our bubble has no mark")
            XCTAssertEqual(rightMark.frame.midY, leftMark.frame.midY, accuracy: 0.5,
                           "dark \(dark): the mark has a line of its own")
            XCTAssertLessThan(rightMark.frame.midX, mirrored.ours.bounds.midX, "dark \(dark): the mark does not end the words")
        }
        XCTAssertEqual(AirThemeCardArt.sample(rightToLeft: false), "Aa")
        XCTAssertEqual(AirThemeCardArt.sample(rightToLeft: true), "\u{200F}Aa")
    }

    private func mark(of bubble: BubbleView) -> AirEntryMeta? {
        return bubble.subviews.compactMap { $0 as? AirEntryMeta }.first
    }

    /// #rrggbb of the pixel at `point` (in points) of `image`; "outside" off the picture.
    private func pixel(_ image: UIImage, at point: CGPoint) -> String {
        guard let cgImage = image.cgImage else {
            return "no picture"
        }
        let x = Int(point.x * image.scale)
        let y = Int(point.y * image.scale)
        guard x >= 0, y >= 0, x < cgImage.width, y < cgImage.height else {
            return "outside"
        }
        guard let space = CGColorSpace(name: CGColorSpace.sRGB) else {
            return "no colour space"
        }
        var bytes = [UInt8](repeating: 0, count: 4)
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8,
                                          bytesPerRow: 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: -x, y: y - cgImage.height + 1, width: cgImage.width, height: cgImage.height))
            return true
        }
        guard drawn else {
            return "no context"
        }
        return String(format: "#%02x%02x%02x", bytes[0], bytes[1], bytes[2])
    }
}
