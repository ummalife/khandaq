// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 2b, part 1): the palettes at run time (design/DESIGN.md, "Themes on the clients"). Every
/// table of KQPalette is the vectors "authored" to the last digit, a document reads as the vectors "documents"
/// (tools/appearance/theme_vectors.json, from derive.py), KQColor follows the palette in force, and with Air in force
/// every colour is the one of tokens.json, as before the palettes.
final class KQPaletteTests: XCTestCase {
    private let light = UITraitCollection(userInterfaceStyle: .light)
    private let dark = UITraitCollection(userInterfaceStyle: .dark)

    override func tearDown() {
        KQPalette.current = KQPalette(theme: "air", black: false)
        super.tearDown()
    }

    private func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
    }

    /// #rrggbb or #rrggbbaa as KQPalette keeps it, #RRGGBBAA in a UInt32.
    private func packed(_ hex: String) throws -> UInt32 {
        let digits = String(hex.dropFirst())
        XCTAssertTrue(hex.hasPrefix("#") && (digits.count == 6 || digits.count == 8), hex)
        let value = try XCTUnwrap(UInt32(digits, radix: 16), hex)
        return digits.count == 6 ? value << 8 | 0xFF : value
    }

    /// The colour as it is drawn, #RRGGBBAA, from its sRGB components.
    private func packed(_ color: UIColor, _ traits: UITraitCollection) -> UInt32 {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha].reduce(UInt32(0)) { $0 << 8 | UInt32(($1 * 255).rounded()) }
    }

    private func hex(_ value: UInt32) -> String {
        return String(format: "#%08X", value)
    }

    /// Within the vectors' tolerance in every channel, alpha included.
    private func near(_ a: UInt32, _ b: UInt32, tolerance: Int) -> Bool {
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= tolerance && abs(x.green - y.green) <= tolerance
            && abs(x.blue - y.blue) <= tolerance && abs(x.alpha - y.alpha) <= tolerance
    }

    /// A case of the vectors "app" "custom" (task 56: a person's bars and screens): its base, its side, a person's
    /// colours with their bars and screens, and whether its screens hold Apply, as its warnings say.
    private typealias AppCase = (vector: [String: Any], base: String, variant: KQVariant, colours: KQSeeds, holds: Bool,
                                 name: String)

    private func appCases() throws -> [AppCase] {
        let app = try XCTUnwrap(try vectors()["app"] as? [String: Any], "no \"app\"")
        let custom = try XCTUnwrap(app["custom"] as? [[String: Any]], "no \"app\".\"custom\"")
        return try custom.map { vector -> AppCase in
            let base = try XCTUnwrap(vector["base"] as? String)
            let variant = try XCTUnwrap(KQVariant(rawValue: try XCTUnwrap(vector["variant"] as? String)))
            let colours = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]), app: true)
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]])
            let holds = warnings.contains { $0["seed"] as? String == "screens" && $0["blocks"] as? Bool == true }
            return (vector, base, variant, colours, holds, "\(base)-\(variant.rawValue) \(colours.document)")
        }
    }

    /// The palette in force of a person's colours on the side of `variant` over `base`, none on the other side.
    private func inForce(_ base: String, _ variant: KQVariant, _ colours: KQSeeds) -> KQPalette {
        let light = variant == .light ? colours : KQSeeds(), dark = variant == .light ? KQSeeds() : colours
        return KQPalette(base: base, black: variant == .black, light: light, dark: dark)
    }

    /// KHANDAQ (task 56, APP-15 level 2a): the authored palette of `base` with a person's bars on a side or both, the
    /// roles of a bar derived as KQDerive.app derives them (the vectors "app"): the palette the views of a bar are
    /// drawn in, whatever the palette in force is made of (AirTabsTests, ThemeChromeTest).
    static func withBars(base: String = "air", light: UInt32?, dark: UInt32?) -> KQPalette {
        let authored = KQPalette(theme: base, black: false)
        func bars(_ seed: UInt32?, _ variant: KQVariant) -> [UInt32]? {
            return seed.flatMap { KQDerive.app(base: base, colours: KQSeeds(bars: $0), variant: variant).bars }
        }
        return KQPalette(theme: authored.theme, black: false, light: authored.light, dark: authored.dark,
                         lightBars: bars(light, .light), darkBars: bars(dark, .dark))
    }

    func testEveryTableIsTheAuthoredVectors() throws {
        let authored = try XCTUnwrap(try vectors()["authored"] as? [String: [String: String]], "no \"authored\"")
        XCTAssertEqual(authored.count, KQPalette.themes.count * KQPalette.sides.count)
        for theme in KQPalette.themes {
            for side in KQPalette.sides {
                let expected = try XCTUnwrap(authored["\(theme)-\(side)"], "\(theme)-\(side) is not in the vectors")
                let table = try XCTUnwrap(KQPalette.table(theme: theme, side: side), "no table \(theme)-\(side)")
                XCTAssertEqual(table.count, KQColorRole.allCases.count, "\(theme)-\(side)")
                XCTAssertEqual(Set(expected.keys), Set(KQColorRole.allCases.map { $0.token }), "\(theme)-\(side)")
                guard table.count == KQColorRole.allCases.count else {
                    continue
                }
                for role in KQColorRole.allCases {
                    let want = try packed(try XCTUnwrap(expected[role.token], role.token))
                    XCTAssertEqual(hex(table[role.rawValue]), hex(want), "\(theme)-\(side) \(role.token)")
                }
            }
        }
        XCTAssertNil(KQPalette.table(theme: "dusk", side: "light"))
        XCTAssertNil(KQPalette.table(theme: "air", side: "dusk"))
    }

    /// The default palette draws as before it: every colour of KQColor, at the light and the dark traits, is the one
    /// of tokens.json (a derived role, accent or chat-ground, is the Air colour it names).
    func testAirInForceIsTodaysTokens() throws {
        let tokens = try AppearanceCascadeTests.json("design/system/tokens.json")
        let colours = try XCTUnwrap(tokens["color"] as? [String: [String: Any]])
        let derive = try XCTUnwrap(tokens["derive"] as? [String: Any])
        let roles = try XCTUnwrap(derive["roles"] as? [String: [String: Any]])
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
        XCTAssertEqual(KQColor.all.count, colours.count + roles.count)
        XCTAssertEqual(Set(KQColor.all.map { $0.token }), Set(colours.keys).union(roles.keys))
        for (token, color) in KQColor.all {
            let spec = try XCTUnwrap(colours[token] ?? roles[token], token)
            for (scheme, traits) in [("light", light), ("dark", dark)] {
                let want = try packed(try XCTUnwrap(spec[scheme] as? String, "\(token) \(scheme)"))
                XCTAssertEqual(hex(packed(color, traits)), hex(want), "\(token) \(scheme)")
            }
        }
    }

    func testColoursFollowThePaletteInForce() throws {
        let authored = try XCTUnwrap(try vectors()["authored"] as? [String: [String: String]])
        let sand = try XCTUnwrap(authored["sand-light"])
        let sandBlack = try XCTUnwrap(authored["sand-black"])
        let roseDark = try XCTUnwrap(authored["rose-dark"])

        KQPalette.current = KQPalette(theme: "sand", black: true)
        for (token, color) in KQColor.all {
            XCTAssertEqual(hex(packed(color, light)), hex(try packed(try XCTUnwrap(sand[token], token))), token)
            XCTAssertEqual(hex(packed(color, dark)), hex(try packed(try XCTUnwrap(sandBlack[token], token))), token)
        }
        // The same colour object draws the new palette: nothing made before the change keeps the old one.
        let own = KQColor.bubbleOwn
        KQPalette.current = KQPalette(theme: "rose", black: false)
        XCTAssertEqual(hex(packed(own, dark)), hex(try packed(try XCTUnwrap(roseDark["bubble-own"]))))

        KQPalette.current = KQPalette(theme: "dusk", black: false)
        XCTAssertEqual(KQPalette.current, KQPalette(theme: "air", black: false))
    }

    func testDocumentsReadAsTheVectors() throws {
        let documents = try XCTUnwrap(try vectors()["documents"] as? [[String: Any]], "no \"documents\"")
        XCTAssertGreaterThanOrEqual(documents.count, 18)
        for item in documents {
            var object = try XCTUnwrap(item["document"] as? [String: Any])
            object["format"] = AppearanceDocument.format
            let data = try JSONSerialization.data(withJSONObject: object)
            let document = try XCTUnwrap(AppearanceDocument(json: String(decoding: data, as: UTF8.self)))
            let systemDark = try XCTUnwrap(item["system_dark"] as? Bool)
            let expected = AppearanceTheme(theme: try XCTUnwrap(item["theme"] as? String),
                                           base: try XCTUnwrap(item["base"] as? String),
                                           variant: try XCTUnwrap(item["variant"] as? String),
                                           custom: item["custom"] as? [String: String])
            XCTAssertEqual(document.theme(systemDark: systemDark), expected, "\(item)")
        }
    }

    // MARK: - Colours of the whole app (task 56, APP-15 level 2a)

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): the palette in force draws a
    /// person's bars and screens of a side as the vectors "app" "custom" give them: every role of the palette within
    /// the tolerance, and the roles of a bar there exactly when the person set bars; the other side, with none of the
    /// person's colours, is drawn as before and has no bars. The cases whose screens hold Apply are those of
    /// testTheScreensThatHoldApplyStayTheThemes.
    func testThePaletteInForceDrawsTheBarsAndScreensOfTheVectors() throws {
        let tolerance = try XCTUnwrap(try vectors()["tolerance"] as? Int)
        var drawn = 0
        for (vector, base, variant, colours, holds, name) in try appCases() where !holds {
            drawn += 1
            let palette = inForce(base, variant, colours)
            let isDark = variant != .light
            let table = isDark ? palette.dark : palette.light
            let want = try XCTUnwrap(vector["palette"] as? [String: String], name)
            XCTAssertEqual(table.count, KQColorRole.allCases.count, name)
            for role in KQColorRole.allCases where role.rawValue < table.count {
                let expected = try packed(try XCTUnwrap(want[role.token], "\(name) \(role.token)"))
                XCTAssertTrue(near(table[role.rawValue], expected, tolerance: tolerance),
                              "\(name) \(role.token): \(hex(table[role.rawValue])), wants \(hex(expected))")
            }
            for role in KQBarRole.allCases {
                let got = palette.bar(role, dark: isDark)
                guard colours.bars != nil else {
                    XCTAssertNil(got, "\(name) \(role.token): no bars set")
                    continue
                }
                let expected = try packed(try XCTUnwrap(want[role.token], "\(name) \(role.token)"))
                guard let value = got else {
                    XCTFail("\(name): no \(role.token) in the palette in force")
                    continue
                }
                XCTAssertTrue(near(value, expected, tolerance: tolerance),
                              "\(name) \(role.token): \(hex(value)), wants \(hex(expected))")
            }
            let other: KQVariant = isDark ? .light : .dark
            XCTAssertEqual(isDark ? palette.light : palette.dark,
                           KQDerive.customPalette(base: base, colours: KQSeeds(), variant: other),
                           "\(name), the other side")
            XCTAssertNil(isDark ? palette.lightBars : palette.darkBars, "\(name), the other side")
        }
        XCTAssertEqual(drawn, 10, "the cases that set no screens or draw them")
    }

    /// KHANDAQ (task 56, APP-15 level 2a): bars on one side only: that side of the palette in force has the roles of a
    /// bar, the other none. KQColor.bar draws a role of a bar where the side the traits ask for has one, and there
    /// the colour given where it has none, and follows the palette in force as it changes; a picture of one side
    /// keeps that side's bars; the side with bars is not drawn as it is without them, though its table is the same, so
    /// the app is made again when they come or go (AppCoordinator).
    func testBarsOfOneSideAreThatSidesAlone() throws {
        let seed: UInt32 = 0x00675AFF
        let palette = KQPalette(base: "air", black: false, light: KQSeeds(bars: seed), dark: KQSeeds())
        let derived = try XCTUnwrap(KQDerive.app(base: "air", colours: KQSeeds(bars: seed), variant: .light).bars)
        XCTAssertEqual(palette.lightBars, derived)
        XCTAssertNil(palette.darkBars)
        XCTAssertEqual(palette.bar(.bar, dark: false), seed)
        XCTAssertNil(palette.bar(.bar, dark: true))
        XCTAssertEqual(palette.onlySide(dark: false).darkBars, derived, "a picture of the light side")
        XCTAssertNil(palette.onlySide(dark: true).lightBars, "a picture of the dark side")
        let plain = KQPalette(theme: palette.theme, black: palette.black, light: palette.light, dark: palette.dark)
        XCTAssertFalse(palette.drawsSide(dark: false, like: plain), "the light side: its bars")
        XCTAssertTrue(palette.drawsSide(dark: true, like: plain), "the dark side: bars on neither")

        KQPalette.current = palette
        let ground = KQColor.bar(.bar, or: KQColor.surface)
        let chosen = KQColor.bar(.barAccent, or: KQColor.accent)
        XCTAssertEqual(hex(packed(ground, light)), hex(seed))
        XCTAssertEqual(hex(packed(chosen, light)), hex(derived[KQBarRole.barAccent.rawValue]))
        XCTAssertEqual(hex(packed(ground, dark)), hex(packed(KQColor.surface, dark)))
        XCTAssertEqual(hex(packed(chosen, dark)), hex(packed(KQColor.accent, dark)))
        // The same colour object draws the palette in force once it changes: an authored theme has no bars.
        KQPalette.current = KQPalette(theme: "sand", black: false)
        XCTAssertEqual(hex(packed(ground, light)), hex(packed(KQColor.surface, light)))
        XCTAssertEqual(hex(packed(chosen, light)), hex(packed(KQColor.accent, light)))
    }

    /// KHANDAQ (task 56, APP-15 level 2a): a side whose screens hold Apply (the guard; Your colours applies none, but a
    /// look imported or synced may bring them) draws the theme's screens and every other seed of the person, their
    /// bars among them, derived on the theme's screens: the cases of the vectors "app" "custom" whose screens hold
    /// Apply.
    func testTheScreensThatHoldApplyStayTheThemes() throws {
        var held = 0
        var withBars = 0
        for (_, base, variant, colours, holds, name) in try appCases() where holds {
            held += 1
            var without = colours
            without.screens = nil
            let palette = inForce(base, variant, colours)
            let isDark = variant != .light
            let expected = KQDerive.app(base: base, colours: without, variant: variant)
            XCTAssertEqual(isDark ? palette.dark : palette.light, expected.palette, name)
            XCTAssertEqual(isDark ? palette.darkBars : palette.lightBars, expected.bars, "\(name): the bars")
            if colours.bars != nil {
                withBars += 1
                XCTAssertNotNil(isDark ? palette.darkBars : palette.lightBars, "\(name): the bars are drawn")
            }
        }
        XCTAssertEqual(held, 4, "the cases whose screens hold Apply")
        XCTAssertGreaterThanOrEqual(withBars, 1, "a case with bars beside the screens held")
    }

    /// A value that only looks like true leaves the dark side as it is: JSON's 1 is a number, not true.
    func testBlackIsOnlyTrue() throws {
        for (json, variant) in [("true", "black"), ("1", "dark"), ("\"true\"", "dark"), ("false", "dark")] {
            let text = "{\"format\":\"\(AppearanceDocument.format)\",\"mode\":\"dark\",\"black\":\(json)}"
            let document = try XCTUnwrap(AppearanceDocument(json: text))
            XCTAssertEqual(document.theme(systemDark: false).variant, variant, json)
        }
    }
}
