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

    /// KHANDAQ (task 56, APP-15 level 2b): with no bars on either side, a role of a bar is the very colour given in its
    /// place, the theme's own object: what the views drew before the bars keeps its colour objects, which the views and
    /// their tests compare (an authored theme, a person's screens alone). With bars on a side it is a colour of its
    /// own, which draws the bar there.
    func testWithoutBarsABarRoleIsTheThemesOwnColour() throws {
        let given = [KQColor.surface, KQColor.ink2, UIColor.white]
        let palettes = [KQPalette(theme: "air", black: false), KQPalette(theme: "rose", black: true),
                        KQPalette(base: "air", black: false, light: KQSeeds(screens: 0xFFF4E0FF),
                                  dark: KQSeeds(screens: 0x1F1820FF))]
        for (index, palette) in palettes.enumerated() {
            XCTAssertNil(palette.lightBars, "palette \(index + 1)")
            XCTAssertNil(palette.darkBars, "palette \(index + 1)")
            KQPalette.current = palette
            for role in KQBarRole.allCases {
                for colour in given {
                    XCTAssertTrue(KQColor.bar(role, or: colour) === colour, "palette \(index + 1), \(role.token)")
                }
            }
        }
        for bars in try KQPaletteTests.barCases() {
            KQPalette.current = bars.palette
            XCTAssertFalse(KQColor.bar(.bar, or: KQColor.surface) === KQColor.surface, bars.name)
        }
    }
}

extension KQPaletteTests {
    /// KHANDAQ (task 56, APP-15 level 2b): the cases of the vectors "app" "custom" with a person's bars whose screens
    /// do not hold Apply, eight: each with the palette in force it makes (the person's colours on its side alone, as
    /// inForce) and the roles of its bar as the vectors give them.
    static func barCases(file: StaticString = #filePath, line: UInt = #line) throws -> [KQBarCase] {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let tolerance = try XCTUnwrap(vectors["tolerance"] as? Int, "no tolerance", file: file, line: line)
        let app = try XCTUnwrap(vectors["app"] as? [String: Any], "no \"app\"", file: file, line: line)
        let custom = try XCTUnwrap(app["custom"] as? [[String: Any]], "no \"app\".\"custom\"", file: file, line: line)
        var cases: [KQBarCase] = []
        for vector in custom {
            let seeds = try XCTUnwrap(vector["custom"] as? [String: String], "a case without colours", file: file,
                                      line: line)
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]], "a case without warnings", file: file,
                                         line: line)
            let holds = warnings.contains { $0["seed"] as? String == "screens" && $0["blocks"] as? Bool == true }
            let colours = KQSeeds(document: seeds, app: true)
            guard colours.bars != nil, !holds else {
                continue
            }
            let base = try XCTUnwrap(vector["base"] as? String, "a case without a base", file: file, line: line)
            let side = try XCTUnwrap(vector["variant"] as? String, "a case without a side", file: file, line: line)
            let variant = try XCTUnwrap(KQVariant(rawValue: side), side, file: file, line: line)
            let isDark = variant != .light
            let palette = KQPalette(base: base, black: variant == .black, light: isDark ? KQSeeds() : colours,
                                    dark: isDark ? colours : KQSeeds())
            let drawn = try XCTUnwrap(vector["palette"] as? [String: String], "a case without a palette", file: file,
                                      line: line)
            let given = seeds.keys.sorted().map { "\($0) \(seeds[$0] ?? "")" }
            let name = "\(base)-\(side) " + given.joined(separator: ", ")
            var roles: [KQBarRole: UInt32] = [:]
            for role in KQBarRole.allCases {
                let hex = try XCTUnwrap(drawn[role.token], "\(name): no \(role.token)", file: file, line: line)
                roles[role] = try KQBarCase.packed(hex)
            }
            cases.append(KQBarCase(name: name, isDark: isDark, palette: palette, roles: roles, tolerance: tolerance))
        }
        XCTAssertEqual(cases.count, 8, "the cases with bars whose screens do not hold Apply", file: file, line: line)
        return cases
    }

    /// The two cases whose bar stands against its side: the first dark bar of the light side and the first light bar
    /// of the dark side.
    static func contrastingBarCases(file: StaticString = #filePath, line: UInt = #line) throws -> [KQBarCase] {
        let cases = try barCases(file: file, line: line)
        let darkOnLight = cases.first { !$0.isDark && !$0.isLightBar }
        let lightOnDark = cases.first { $0.isDark && $0.isLightBar }
        let two = [darkOnLight, lightOnDark].compactMap { $0 }
        XCTAssertEqual(two.count, 2, "a dark bar of the light side and a light bar of the dark side", file: file,
                       line: line)
        return two
    }
}

/// KHANDAQ (task 56, APP-15 level 2b): a case of the vectors with a person's bars on one side
/// (KQPaletteTests.barCases): the palette in force it makes, its side, and the roles of its bar as the vectors give
/// them, which the views drawn on a bar are held to within the vectors' tolerance (ThemeChromeTest,
/// HeaderBarItemsTests, PresenceInTheTitleTests, AirKitRedesignTests). The other side has no bars.
struct KQBarCase {
    let name: String
    let isDark: Bool
    let palette: KQPalette
    /// The roles of the bar, #RRGGBBAA.
    let roles: [KQBarRole: UInt32]
    let tolerance: Int

    /// The interface style of the side of the case.
    var style: UIUserInterfaceStyle {
        return isDark ? .dark : .light
    }

    var traits: UITraitCollection {
        return UITraitCollection(userInterfaceStyle: style)
    }

    /// The interface style of the other side, which has no bars.
    var otherStyle: UIUserInterfaceStyle {
        return isDark ? .light : .dark
    }

    var otherTraits: UITraitCollection {
        return UITraitCollection(userInterfaceStyle: otherStyle)
    }

    /// A light bar: its ink darker than its ground, as the vectors draw them.
    var isLightBar: Bool {
        return KQBarCase.luminance(role(.barInk)) < KQBarCase.luminance(role(.bar))
    }

    /// The status bar over the bar: dark icons on a light bar, light ones on a dark bar.
    var statusBar: UIStatusBarStyle {
        return isLightBar ? .darkContent : .lightContent
    }

    func role(_ role: KQBarRole) -> UInt32 {
        return roles[role] ?? 0
    }

    /// Puts the palette of the case in force and the app's look with the theme of its side, as the app applies them
    /// once a person's colours change; the views made after it take its colours.
    @discardableResult
    func use() -> Theme {
        return KQBarCase.use(palette, dark: isDark)
    }

    @discardableResult
    static func use(_ palette: KQPalette, dark: Bool) -> Theme {
        KQPalette.current = palette
        let theme = Theme(palette: palette, dark: dark)
        ThemeChrome.applyGlobalAppearance(theme)
        return theme
    }

    /// Air in force again, with the app's look (ThemeAppearance.resolvedTheme).
    static func restore() {
        KQPalette.current = KQPalette(theme: "air", black: false)
        ThemeChrome.applyGlobalAppearance(ThemeAppearance.resolvedTheme())
    }

    /// `colour` on the side of the case is `role` of its bar, within the tolerance.
    func expect(_ colour: UIColor?, is role: KQBarRole, _ what: String, file: StaticString = #filePath,
                line: UInt = #line) {
        guard let colour = colour else {
            XCTFail("\(name): \(what) has no colour", file: file, line: line)
            return
        }
        expect(shown: KQBarCase.packed(colour, traits), is: role, what, file: file, line: line)
    }

    /// The colour of a layer (a border, a shape) on the side of the case is `role` of its bar.
    func expect(layer colour: CGColor?, is role: KQBarRole, _ what: String, file: StaticString = #filePath,
                line: UInt = #line) {
        expect(colour.map { UIColor(cgColor: $0) }, is: role, what, file: file, line: line)
    }

    /// A colour as it is drawn, #RRGGBBAA, is `role` of the bar of the case.
    func expect(shown value: UInt32?, is role: KQBarRole, _ what: String, file: StaticString = #filePath,
                line: UInt = #line) {
        guard let value = value else {
            XCTFail("\(name): nothing drawn for \(what)", file: file, line: line)
            return
        }
        let wanted = self.role(role)
        XCTAssertTrue(KQBarCase.near(value, wanted, tolerance: tolerance),
                      "\(name): \(what) is \(KQBarCase.hex(value)), wants \(role.token) \(KQBarCase.hex(wanted))",
                      file: file, line: line)
    }

    /// `colour` on `traits` is drawn as `theme` is there: what stays the theme's beside the bars.
    func expect(_ colour: UIColor?, as theme: UIColor, on traits: UITraitCollection, _ what: String,
                file: StaticString = #filePath, line: UInt = #line) {
        guard let colour = colour else {
            XCTFail("\(name): \(what) has no colour", file: file, line: line)
            return
        }
        XCTAssertEqual(KQBarCase.hex(KQBarCase.packed(colour, traits)), KQBarCase.hex(KQBarCase.packed(theme, traits)),
                       "\(name): \(what)", file: file, line: line)
    }

    /// The colour as it is drawn on `traits`, #RRGGBBAA, from its sRGB components.
    static func packed(_ colour: UIColor, _ traits: UITraitCollection) -> UInt32 {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        colour.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        var value: UInt32 = 0
        for channel in [red, green, blue, alpha] {
            let clamped = min(max(channel, 0), 1)
            value = value << 8 | UInt32((clamped * 255).rounded())
        }
        return value
    }

    /// #rrggbb or #rrggbbaa as the vectors write it, #RRGGBBAA in a UInt32.
    static func packed(_ hex: String) throws -> UInt32 {
        let digits = String(hex.dropFirst())
        XCTAssertTrue(hex.hasPrefix("#") && (digits.count == 6 || digits.count == 8), hex)
        let value = try XCTUnwrap(UInt32(digits, radix: 16), hex)
        return digits.count == 6 ? value << 8 | 0xFF : value
    }

    static func hex(_ value: UInt32) -> String {
        return String(format: "#%08X", value)
    }

    /// Within `tolerance` in every channel, alpha included.
    static func near(_ a: UInt32, _ b: UInt32, tolerance: Int) -> Bool {
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= tolerance && abs(x.green - y.green) <= tolerance
            && abs(x.blue - y.blue) <= tolerance && abs(x.alpha - y.alpha) <= tolerance
    }

    /// The relative luminance of WCAG 2.
    static func luminance(_ value: UInt32) -> Double {
        let channels = KQDerive.channels(value)
        func linear(_ channel: Int) -> Double {
            let share = Double(channel) / 255
            return share <= 0.03928 ? share / 12.92 : pow((share + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(channels.red) + 0.7152 * linear(channels.green) + 0.0722 * linear(channels.blue)
    }

    /// The colour `view` shows at `point` (in its own points) as its layers render it: one pixel at scale 1 in sRGB.
    static func shown(_ view: UIView, at point: CGPoint) -> UInt32? {
        guard let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
            return nil
        }
        context.translateBy(x: -point.x, y: -point.y)
        view.layer.render(in: context)
        guard let data = context.data else {
            return nil
        }
        let pixel = data.bindMemory(to: UInt8.self, capacity: 4)
        return (0..<4).reduce(UInt32(0)) { $0 << 8 | UInt32(pixel[$1]) }
    }

    /// The traits of the window passed down to every view under it and the views laid out, as a turn of the run loop
    /// does.
    static func settle(_ view: UIView) {
        let root: UIView = view.window ?? view
        if #available(iOS 17.0, *) {
            var views = [root]
            while let next = views.popLast() {
                next.updateTraitsIfNeeded()
                views.append(contentsOf: next.subviews)
            }
        }
        root.setNeedsLayout()
        root.layoutIfNeeded()
    }

    /// `view` at the top of a page of the screens (`ground`) in a window of `style`, `size` large, its traits passed
    /// down and laid out; the window is the test's to hide.
    static func placed(_ view: UIView, size: CGSize, style: UIUserInterfaceStyle,
                       ground: UIColor = KQColor.surface) -> UIWindow {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: size.width, height: max(size.height, 300)))
        window.overrideUserInterfaceStyle = style
        let host = UIViewController()
        host.view.backgroundColor = ground
        window.rootViewController = host
        window.isHidden = false
        host.view.addSubview(view)
        view.frame = CGRect(origin: .zero, size: size)
        settle(view)
        return window
    }

    /// `view` placed in a window of the side of the case.
    func placed(_ view: UIView, size: CGSize) -> UIWindow {
        return KQBarCase.placed(view, size: size, style: style)
    }
}
