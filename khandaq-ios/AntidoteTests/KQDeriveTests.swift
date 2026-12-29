// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 2b, part 3): the port of tools/appearance/derive.py (KQDerive) against the vectors every
/// client reads (tools/appearance/theme_vectors.json): OKLCH there and back, the gamut, WCAG contrast, the automatic
/// ink, the 18 authored palettes derived from their seeds, a person's colours (every colour within the tolerance, the
/// warnings with their code, seed, token, against and fix) and the swatches of Your colours, exactly.
final class KQDeriveTests: XCTestCase {
    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
    }

    /// #rrggbb or #rrggbbaa as #RRGGBBAA in a UInt32.
    private func packed(_ hex: String, file: StaticString = #filePath, line: UInt = #line) throws -> UInt32 {
        let digits = String(hex.dropFirst())
        XCTAssertTrue(hex.hasPrefix("#") && (digits.count == 6 || digits.count == 8), hex, file: file, line: line)
        let value = try XCTUnwrap(UInt32(digits, radix: 16), hex, file: file, line: line)
        return digits.count == 6 ? value << 8 | 0xFF : value
    }

    private func hex(_ value: UInt32) -> String {
        return String(format: "#%08x", value)
    }

    /// Within the vectors' tolerance in every channel, alpha included.
    private func near(_ a: UInt32, _ b: UInt32) throws -> Bool {
        let tolerance = try XCTUnwrap(vectors["tolerance"] as? Int)
        let x = KQDerive.channels(a), y = KQDerive.channels(b)
        return abs(x.red - y.red) <= tolerance && abs(x.green - y.green) <= tolerance
            && abs(x.blue - y.blue) <= tolerance && abs(x.alpha - y.alpha) <= tolerance
    }

    private func cases(_ key: String) throws -> [[String: Any]] {
        return try XCTUnwrap(vectors[key] as? [[String: Any]], "no \"\(key)\"")
    }

    /// A section of the vectors "app" (task 56: a person's bars and screens).
    private func app(_ key: String) throws -> Any {
        let app = try XCTUnwrap(vectors["app"] as? [String: Any], "no \"app\"")
        return try XCTUnwrap(app[key], "no \"app\".\"\(key)\"")
    }

    /// A warning as the vectors give it: code, seed, token, against, the value to the third digit, the minimum, and the
    /// fix within the tolerance.
    private func check(_ expected: [String: Any], code: KQWarningCode, seed: String, token: String, against: String?,
                       value: Double, min: Double, fix: UInt32?, _ name: String) throws {
        XCTAssertEqual(code.rawValue, expected["code"] as? String, name)
        XCTAssertEqual(seed, expected["seed"] as? String, name)
        XCTAssertEqual(token, expected["token"] as? String, name)
        XCTAssertEqual(against, expected["against"] as? String, name)
        XCTAssertEqual(value, try XCTUnwrap(expected["value"] as? Double, name), accuracy: 0.001, name)
        XCTAssertEqual(min, try XCTUnwrap(expected["min"] as? Double, name), name)
        if let want = expected["fix"] as? String {
            let got = try XCTUnwrap(fix, "\(name): no fix, wants \(want)")
            XCTAssertTrue(try near(got, try packed(want)), "\(name) fix \(hex(got)), wants \(want)")
        } else {
            XCTAssertNil(fix, name)
        }
    }

    /// A case of the vectors "app" "custom": its base, its side and a person's colours, bars and screens among them.
    private func appCase(_ vector: [String: Any]) throws -> (base: String, variant: KQVariant, colours: KQSeeds,
                                                            name: String) {
        let base = try XCTUnwrap(vector["base"] as? String)
        let variant = try XCTUnwrap(KQVariant(rawValue: try XCTUnwrap(vector["variant"] as? String)))
        let colours = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]), app: true)
        return (base, variant, colours, "\(base)-\(variant.rawValue) \(colours.document)")
    }

    func testOklchThereAndBack() throws {
        let oklch = try cases("oklch")
        XCTAssertFalse(oklch.isEmpty)
        for vector in oklch {
            let colour = try packed(try XCTUnwrap(vector["hex"] as? String))
            let lch = KQDerive.oklch(colour)
            XCTAssertEqual(lch.l, try XCTUnwrap(vector["l"] as? Double), accuracy: 1e-4, "\(vector)")
            XCTAssertEqual(lch.c, try XCTUnwrap(vector["c"] as? Double), accuracy: 1e-4, "\(vector)")
            if let hue = vector["h"] as? Double {
                XCTAssertEqual(lch.h, hue, accuracy: 1e-2, "\(vector)")
            }
            XCTAssertEqual(hex(KQDerive.fromOklch(lch.l, lch.c, lch.h)),
                           hex(try packed(try XCTUnwrap(vector["back"] as? String))), "\(vector)")
        }
    }

    /// Out of the gamut the chroma goes, never the hue or the lightness.
    func testTheGamut() throws {
        let gamut = try cases("gamut")
        XCTAssertFalse(gamut.isEmpty)
        for vector in gamut {
            let got = KQDerive.fromOklch(try XCTUnwrap(vector["l"] as? Double), try XCTUnwrap(vector["c"] as? Double),
                                         try XCTUnwrap(vector["h"] as? Double))
            XCTAssertEqual(hex(got), hex(try packed(try XCTUnwrap(vector["hex"] as? String))), "\(vector)")
        }
    }

    func testContrastAndTheAutomaticInk() throws {
        for vector in try cases("contrast") {
            let ratio = KQDerive.worstContrast(try packed(try XCTUnwrap(vector["fg"] as? String)),
                                               try packed(try XCTUnwrap(vector["bg"] as? String)))
            XCTAssertEqual(ratio, try XCTUnwrap(vector["ratio"] as? Double), accuracy: 0.01, "\(vector)")
        }
        let inks = try cases("auto_ink")
        XCTAssertFalse(inks.isEmpty)
        for vector in inks {
            let ink = KQDerive.autoInk(try packed(try XCTUnwrap(vector["fill"] as? String)),
                                       dark: try packed(try XCTUnwrap(vector["dark"] as? String)),
                                       light: try packed(try XCTUnwrap(vector["light"] as? String)))
            XCTAssertEqual(hex(ink), hex(try packed(try XCTUnwrap(vector["ink"] as? String))), "\(vector)")
        }
    }

    /// Every authored palette derived on the phone from its seeds is its vector, and the table build.py wrote, to the
    /// last digit, and breaks no rule.
    func testTheAuthoredPalettesDeriveFromTheirSeeds() throws {
        let authored = try XCTUnwrap(vectors["authored"] as? [String: [String: String]])
        for theme in KQPalette.themes {
            for variant in KQVariant.allCases {
                let expected = try XCTUnwrap(authored["\(theme)-\(variant.rawValue)"])
                let derived = KQDerive.palette(KQDerive.themeSeeds(theme, variant: variant), variant: variant)
                XCTAssertEqual(derived.failures, [], "\(theme)-\(variant.rawValue)")
                XCTAssertEqual(derived.palette, KQPalette.table(theme: theme, side: variant.rawValue),
                               "\(theme)-\(variant.rawValue)")
                guard derived.palette.count == KQColorRole.allCases.count else {
                    XCTFail("\(theme)-\(variant.rawValue): \(derived.palette.count) roles")
                    continue
                }
                for role in KQColorRole.allCases {
                    let want = try packed(try XCTUnwrap(expected[role.token], role.token))
                    XCTAssertEqual(hex(derived.palette[role.rawValue]), hex(want), "\(theme)-\(variant.rawValue) \(role.token)")
                }
            }
        }
    }

    /// A person's colours over an authored theme: the palette within the tolerance, and the warnings in their order
    /// with their code, seed, token, against, value, least and fix.
    func testAPersonsColoursAndTheirWarnings() throws {
        let custom = try cases("custom")
        XCTAssertGreaterThanOrEqual(custom.count, 12)
        for vector in custom {
            let base = try XCTUnwrap(vector["base"] as? String)
            let variant = try XCTUnwrap(KQVariant(rawValue: try XCTUnwrap(vector["variant"] as? String)))
            let colours = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]))
            let name = "\(base)-\(variant.rawValue) \(colours.document)"
            let got = KQDerive.custom(base: base, colours: colours, variant: variant)
            let palette = try XCTUnwrap(vector["palette"] as? [String: String])
            XCTAssertEqual(got.palette.count, KQColorRole.allCases.count, name)
            XCTAssertEqual(KQDerive.customPalette(base: base, colours: colours, variant: variant), got.palette, name)
            for role in KQColorRole.allCases where role.rawValue < got.palette.count {
                let want = try packed(try XCTUnwrap(palette[role.token], role.token))
                XCTAssertTrue(try near(got.palette[role.rawValue], want),
                              "\(name) \(role.token): \(hex(got.palette[role.rawValue])), wants \(hex(want))")
            }
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]])
            XCTAssertEqual(got.warnings.count, warnings.count, "\(name): \(got.warnings)")
            for (warning, expected) in zip(got.warnings, warnings) {
                XCTAssertEqual(warning.code.rawValue, expected["code"] as? String, name)
                XCTAssertEqual(warning.seed.rawValue, expected["seed"] as? String, name)
                XCTAssertEqual(warning.token.token, expected["token"] as? String, name)
                XCTAssertEqual(warning.against?.token, expected["against"] as? String, name)
                XCTAssertEqual(warning.value, try XCTUnwrap(expected["value"] as? Double), accuracy: 0.001, name)
                XCTAssertEqual(warning.min, try XCTUnwrap(expected["min"] as? Double), name)
                if let fix = expected["fix"] as? String {
                    let got = try XCTUnwrap(warning.fix, "\(name): no fix, wants \(fix)")
                    XCTAssertTrue(try near(got, try packed(fix)), "\(name) fix \(hex(got)), wants \(fix)")
                } else {
                    XCTAssertNil(warning.fix, name)
                }
            }
        }
    }

    /// KHANDAQ (redesign v2, design/DESIGN.md "Mute switch"): the phones draw the kit's switch, a knob in surface on an
    /// ink-2 track, accent when on. In every authored palette and every person's palette of the vectors the knob holds
    /// 4.5:1 on both tracks and both tracks 3:1 on the grounds of a row, which the rules ink-2 on surface and accent on
    /// surface keep.
    func testThePhonesSwitchHoldsItsKnobAndTracksInEveryPalette() throws {
        var palettes: [(name: String, palette: [UInt32])] = []
        for theme in KQPalette.themes {
            for variant in KQVariant.allCases {
                let seeds = KQDerive.themeSeeds(theme, variant: variant)
                palettes.append(("\(theme)-\(variant.rawValue)", KQDerive.palette(seeds, variant: variant).palette))
            }
        }
        for vector in try cases("custom") {
            let base = try XCTUnwrap(vector["base"] as? String)
            let variant = try XCTUnwrap(KQVariant(rawValue: try XCTUnwrap(vector["variant"] as? String)))
            let colours = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]))
            palettes.append(("\(base)-\(variant.rawValue) \(colours.document)",
                             KQDerive.custom(base: base, colours: colours, variant: variant).palette))
        }
        XCTAssertEqual(palettes.count, 18 + 12)
        for (name, palette) in palettes {
            guard palette.count == KQColorRole.allCases.count else {
                XCTFail("\(name): \(palette.count) roles")
                continue
            }
            let knob = palette[KQColorRole.surface.rawValue]
            for track in [KQColorRole.ink2, .accent] {
                let colour = palette[track.rawValue]
                XCTAssertGreaterThanOrEqual(KQDerive.worstContrast(knob, colour), 4.5,
                                            "\(name) \(track.token) under the knob")
                for ground in [KQColorRole.bg, .surface, .raised, .sunken] {
                    XCTAssertGreaterThanOrEqual(KQDerive.worstContrast(colour, palette[ground.rawValue]), 3.0,
                                                "\(name) \(track.token) on \(ground.token)")
                }
            }
        }
    }

    /// KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): the media screens are drawn in the dark side of the
    /// theme in force. In every dark and black palette, authored or a person's of the vectors, the accent holds 4.5:1
    /// on fixed-black and media-shade, and on-accent 4.5:1 on the accent.
    func testTheAccentOfEveryDarkSideReadsOnTheMediaGrounds() throws {
        var palettes: [(name: String, palette: [UInt32])] = []
        for theme in KQPalette.themes {
            for variant in KQVariant.allCases where variant != .light {
                let seeds = KQDerive.themeSeeds(theme, variant: variant)
                palettes.append(("\(theme)-\(variant.rawValue)", KQDerive.palette(seeds, variant: variant).palette))
            }
        }
        for vector in try cases("custom") {
            let base = try XCTUnwrap(vector["base"] as? String)
            let variant = try XCTUnwrap(KQVariant(rawValue: try XCTUnwrap(vector["variant"] as? String)))
            if variant == .light {
                continue
            }
            let colours = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]))
            palettes.append(("\(base)-\(variant.rawValue) \(colours.document)",
                             KQDerive.custom(base: base, colours: colours, variant: variant).palette))
        }
        XCTAssertGreaterThan(palettes.count, 12)
        for (name, palette) in palettes {
            guard palette.count == KQColorRole.allCases.count else {
                XCTFail("\(name): \(palette.count) roles")
                continue
            }
            let accent = palette[KQColorRole.accent.rawValue]
            for ground in [KQColorRole.fixedBlack, .mediaShade] {
                XCTAssertGreaterThanOrEqual(KQDerive.worstContrast(accent, palette[ground.rawValue]), 4.5,
                                            "\(name) accent on \(ground.token)")
            }
            XCTAssertGreaterThanOrEqual(KQDerive.worstContrast(palette[KQColorRole.onAccent.rawValue], accent), 4.5,
                                        "\(name) on-accent")
        }
    }

    /// The swatches of Your colours, as derive.py makes them: computed from their spec on the phone and as build.py
    /// wrote them.
    func testTheSwatchesAreTheVectorsExactly() throws {
        let swatches = try XCTUnwrap(vectors["swatches"] as? [String: [[String: Any]]])
        XCTAssertEqual(Set(swatches.keys), Set(KQSeed.allCases.map { $0.rawValue }))
        for seed in KQSeed.allCases {
            let expected = try XCTUnwrap(swatches[seed.rawValue])
            let derived = KQDerive.swatches(seed)
            let written = KQDeriveTokens.swatches.filter { $0.seed == seed }
            XCTAssertEqual(derived.count, expected.count, seed.rawValue)
            XCTAssertEqual(written.count, expected.count, seed.rawValue)
            XCTAssertEqual(expected.count, seed == .accent ? 8 : 12, seed.rawValue)
            for (index, vector) in expected.enumerated() where index < derived.count && index < written.count {
                let light = try packed(try XCTUnwrap(vector["light"] as? String))
                let dark = try packed(try XCTUnwrap(vector["dark"] as? String))
                XCTAssertEqual(derived[index].hue, try XCTUnwrap(vector["hue"] as? Double), "\(seed.rawValue) \(index)")
                XCTAssertEqual(hex(derived[index].light), hex(light), "\(seed.rawValue) \(index) light")
                XCTAssertEqual(hex(derived[index].dark), hex(dark), "\(seed.rawValue) \(index) dark")
                XCTAssertEqual(hex(written[index].light), hex(light), "\(seed.rawValue) \(index) light, written")
                XCTAssertEqual(hex(written[index].dark), hex(dark), "\(seed.rawValue) \(index) dark, written")
            }
        }
    }

    // MARK: - Colours of the whole app (task 56, APP-15 level 1)

    /// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): a person's bars and screens over an authored
    /// theme, the vectors "app": every colour of the palette within the tolerance, and the roles of a bar there exactly
    /// when the person set bars.
    func testAPersonsBarsAndScreensDeriveTheVectors() throws {
        let custom = try XCTUnwrap(try app("custom") as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(custom.count, 14)
        for vector in custom {
            let (base, variant, colours, name) = try appCase(vector)
            let got = KQDerive.app(base: base, colours: colours, variant: variant)
            let palette = try XCTUnwrap(vector["palette"] as? [String: String])
            XCTAssertEqual(got.palette.count, KQColorRole.allCases.count, name)
            for role in KQColorRole.allCases where role.rawValue < got.palette.count {
                let want = try packed(try XCTUnwrap(palette[role.token], "\(name) \(role.token)"))
                XCTAssertTrue(try near(got.palette[role.rawValue], want),
                              "\(name) \(role.token): \(hex(got.palette[role.rawValue])), wants \(hex(want))")
            }
            let barRoles = colours.bars == nil ? 0 : KQBarRole.allCases.count
            XCTAssertEqual(palette.count, KQColorRole.allCases.count + barRoles, name)
            guard colours.bars != nil else {
                XCTAssertNil(got.bars, name)
                continue
            }
            let bars = try XCTUnwrap(got.bars, "\(name): no roles of a bar")
            XCTAssertEqual(bars.count, KQBarRole.allCases.count, name)
            for role in KQBarRole.allCases where role.rawValue < bars.count {
                let want = try packed(try XCTUnwrap(palette[role.token], "\(name) \(role.token)"))
                XCTAssertTrue(try near(bars[role.rawValue], want),
                              "\(name) \(role.token): \(hex(bars[role.rawValue])), wants \(hex(want))")
            }
        }
    }

    /// KHANDAQ (task 56): the warnings of a person's colours with their bars and screens, in the order of the vectors:
    /// those of the conversation's seeds first, a rule counted there only when it breaks without bars and screens too,
    /// then those of bars and screens, each with its fix and whether it holds Apply.
    func testAPersonsBarsAndScreensWarnAsTheVectors() throws {
        for vector in try XCTUnwrap(try app("custom") as? [[String: Any]]) {
            let (base, variant, colours, name) = try appCase(vector)
            let got = KQDerive.app(base: base, colours: colours, variant: variant)
            let expected = try XCTUnwrap(vector["warnings"] as? [[String: Any]])
            let split = expected.firstIndex { $0["blocks"] != nil } ?? expected.count
            let conversation = Array(expected[..<split]), barsAndScreens = Array(expected[split...])
            XCTAssertTrue(barsAndScreens.allSatisfy { $0["blocks"] != nil },
                          "\(name): those of bars and screens come last")
            XCTAssertEqual(got.warnings.count, conversation.count, "\(name): \(got.warnings)")
            for (warning, want) in zip(got.warnings, conversation) {
                try check(want, code: warning.code, seed: warning.seed.rawValue, token: warning.token.token,
                          against: warning.against?.token, value: warning.value, min: warning.min, fix: warning.fix,
                          name)
            }
            XCTAssertEqual(got.appWarnings.count, barsAndScreens.count, "\(name): \(got.appWarnings)")
            for (warning, want) in zip(got.appWarnings, barsAndScreens) {
                try check(want, code: warning.code, seed: warning.seed.rawValue, token: warning.token.token,
                          against: warning.against.token, value: warning.value, min: warning.min, fix: warning.fix,
                          name)
                XCTAssertEqual(warning.blocks, want["blocks"] as? Bool, "\(name) \(warning.code.rawValue)")
            }
        }
    }

    /// KHANDAQ (task 56): the swatches of bars and screens, as derive.py makes them: the neutral pair first, with no
    /// hue, then a pair at each hue; computed from their spec on the phone and as build.py wrote them.
    func testTheSwatchesOfBarsAndScreensAreTheVectorsExactly() throws {
        let swatches = try XCTUnwrap(try app("swatches") as? [String: [[String: Any]]])
        XCTAssertEqual(Set(swatches.keys), Set(KQAppSeed.allCases.map { $0.rawValue }))
        for seed in KQAppSeed.allCases {
            let expected = try XCTUnwrap(swatches[seed.rawValue])
            let derived = KQDerive.appSwatches(seed)
            let written = KQDeriveTokens.appSwatches.filter { $0.seed == seed }
            XCTAssertEqual(expected.count, 12, seed.rawValue)
            XCTAssertEqual(derived.count, expected.count, seed.rawValue)
            XCTAssertEqual(written.count, expected.count, seed.rawValue)
            for (index, vector) in expected.enumerated() where index < derived.count && index < written.count {
                let light = try packed(try XCTUnwrap(vector["light"] as? String))
                let dark = try packed(try XCTUnwrap(vector["dark"] as? String))
                let hue = vector["hue"] as? Double
                XCTAssertEqual(hue == nil, index == 0, "\(seed.rawValue) \(index): only the neutral pair has no hue")
                XCTAssertEqual(derived[index].hue, hue, "\(seed.rawValue) \(index)")
                XCTAssertEqual(written[index].hue, hue, "\(seed.rawValue) \(index), written")
                XCTAssertEqual(hex(derived[index].light), hex(light), "\(seed.rawValue) \(index) light")
                XCTAssertEqual(hex(derived[index].dark), hex(dark), "\(seed.rawValue) \(index) dark")
                XCTAssertEqual(hex(written[index].light), hex(light), "\(seed.rawValue) \(index) light, written")
                XCTAssertEqual(hex(written[index].dark), hex(dark), "\(seed.rawValue) \(index) dark, written")
            }
        }
    }

    /// KHANDAQ (task 56, APP-15 level 1; level 2a): Your colours and the preview of an import do not show a person's
    /// bars and screens yet (their level 3): the seeds a document's side gives them, a person's colours with their
    /// warnings and the palette they draw are those of the conversation's seeds alone, whatever bars and screens lie
    /// beside them. The palette in force draws them (testThePaletteInForceTakesEverySeedButScreensThatHoldApply).
    func testYourColoursPassOverBarsAndScreens() throws {
        let custom = try XCTUnwrap(try app("custom") as? [[String: Any]])
        XCTAssertTrue(custom.contains { ($0["custom"] as? [String: String])?["screens"] != nil })
        for vector in custom {
            let (base, variant, every, name) = try appCase(vector)
            let four = KQSeeds(document: try XCTUnwrap(vector["custom"] as? [String: String]))
            XCTAssertTrue(every.holdsApp, name)
            XCTAssertFalse(four.holdsApp, name)
            XCTAssertEqual(four, every.conversation, name)
            XCTAssertEqual(KQDerive.customPalette(base: base, colours: every, variant: variant),
                           KQDerive.customPalette(base: base, colours: four, variant: variant), name)
            let withThem = KQDerive.custom(base: base, colours: every, variant: variant)
            let without = KQDerive.custom(base: base, colours: four, variant: variant)
            XCTAssertEqual(withThem.palette, without.palette, name)
            XCTAssertEqual(withThem.warnings, without.warnings, name)
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2a, design/DESIGN.md "Colours of the whole app"): the palette in force takes a
    /// person's screens only while no warning of theirs holds Apply (the guard), on either side; every other seed,
    /// their bars among them, it takes as it is, laid over the theme's (KQDerive.drawnSeeds, as Android's
    /// KqDerive.drawnSeeds of level 4). Against every case of the vectors "app" "custom": whether the screens of a case
    /// hold Apply is what its warnings say.
    func testThePaletteInForceTakesEverySeedButScreensThatHoldApply() throws {
        var held = Set<KQVariant>()
        var drawn = Set<KQVariant>()
        for vector in try XCTUnwrap(try app("custom") as? [[String: Any]]) {
            let (base, variant, colours, name) = try appCase(vector)
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]], name)
            let holds = warnings.contains { $0["seed"] as? String == "screens" && $0["blocks"] as? Bool == true }
            var withoutScreens = colours
            withoutScreens.screens = nil
            XCTAssertEqual(KQDerive.screensHoldApply(base: base, colours: colours, variant: variant), holds, name)
            XCTAssertEqual(KQDerive.drawnSeeds(base: base, colours: colours, variant: variant),
                           KQDerive.themeSeeds(base, variant: variant).laying(holds ? withoutScreens : colours), name)
            if colours.screens != nil {
                if holds {
                    held.insert(variant)
                } else {
                    drawn.insert(variant)
                }
            }
        }
        XCTAssertEqual(held, [.light, .dark], "screens held on both sides")
        XCTAssertEqual(drawn, [.light, .black], "screens drawn on the light side and the black one")
        // A warning of the conversation that holds Apply keeps the screens drawn: the guard is theirs alone.
        for (variant, screens) in [(KQVariant.light, UInt32(0xFFFCF7FF)), (.dark, UInt32(0x262A30FF))] {
            let colours = KQSeeds(bubbleOwn: 0x777777FF, screens: screens)
            let warnings = KQDerive.app(base: "air", colours: colours, variant: variant).warnings
            XCTAssertTrue(warnings.contains { $0.seed == .bubbleOwn && $0.code == .unreadable },
                          "\(variant.rawValue): the bubble holds Apply, \(warnings)")
            XCTAssertFalse(KQDerive.screensHoldApply(base: "air", colours: colours, variant: variant), variant.rawValue)
            XCTAssertEqual(KQDerive.drawnSeeds(base: "air", colours: colours, variant: variant),
                           KQDerive.themeSeeds("air", variant: variant).laying(colours), variant.rawValue)
        }
    }

    /// The seeds of a document's side: #rrggbb in any case, anything else left out; written back in lower case.
    func testTheSeedsOfADocument() {
        let seeds = KQSeeds(document: ["accent": "#2A6FDB", "ground": "#12345", "bubble-own": "white",
                                       "bubble-other": 7, "glow": "#ffffff"])
        XCTAssertEqual(seeds, KQSeeds(accent: 0x2A6FDBFF))
        XCTAssertEqual(seeds.document, ["accent": "#2a6fdb"])
        XCTAssertNil(KQDerive.colour("#2a6fd"))
        XCTAssertNil(KQDerive.colour("#2a6fdg"))
        XCTAssertNil(KQDerive.colour("2a6fdbb"))
        XCTAssertEqual(KQDerive.hex(0x0A0B0CFF), "#0a0b0c")
    }
}
