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
