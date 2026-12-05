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

    /// A value that only looks like true leaves the dark side as it is: JSON's 1 is a number, not true.
    func testBlackIsOnlyTrue() throws {
        for (json, variant) in [("true", "black"), ("1", "dark"), ("\"true\"", "dark"), ("false", "dark")] {
            let text = "{\"format\":\"\(AppearanceDocument.format)\",\"mode\":\"dark\",\"black\":\(json)}"
            let document = try XCTUnwrap(AppearanceDocument(json: text))
            XCTAssertEqual(document.theme(systemDark: false).variant, variant, json)
        }
    }
}
