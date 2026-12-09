// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreText
import XCTest
@testable import Antidote

/// KHANDAQ (task 16, design/DESIGN.md "Appearance", the font cascade): a character of people's words is drawn by
/// the first face of the chain that has it, so the script of the text picks the face, not the interface language.
/// The chains are those of tokens.json, and every piece of tools/appearance/script_runs.json (read from the
/// repository, never from a copy) comes out of CoreText in the face the vectors name, the Naskh choice included: the
/// app carries Noto Naskh Arabic (task 16, stage 4). With the system's face for Latin and Cyrillic, the chains and
/// cases of latin-system: ui, the system's interface face, first in every interface language. Our own words take the
/// choice for Arabic of their interface language (09.12.2026, "own": naskh in Sindhi, plex in the others).
final class AppearanceCascadeTests: XCTestCase {

    func testTheChainsAreThoseOfTheTokensAndTheVectors() throws {
        let cascade = try XCTUnwrap(try AppearanceCascadeTests.json("design/system/tokens.json")["cascade"] as? [String: Any])
        let names = try AppearanceCascadeTests.iosNames()
        XCTAssertEqual(Set(try XCTUnwrap(cascade["arabic-first"] as? [String]).map { names[$0] ?? $0 }), KQFont.arabicFirst)
        XCTAssertEqual(Set(try XCTUnwrap(cascade["naskh-first"] as? [String]).map { names[$0] ?? $0 }), KQFont.naskhFirst)
        let chains = try XCTUnwrap(cascade["chains"] as? [String: [String: [String]]])
        for (arabic, orders) in chains {
            XCTAssertEqual(KQFont.chain(arabic: arabic, language: "en"), orders["default"], arabic)
            XCTAssertEqual(KQFont.chain(arabic: arabic, language: "ar"), orders["arabic-first"], arabic)
        }
        let vectors = try AppearanceCascadeTests.json("tools/appearance/script_runs.json")
        let latinSystem = try XCTUnwrap(cascade["latin-system"] as? [String: [String]])
        XCTAssertEqual(Set(latinSystem.keys), Set(chains.keys))
        for (arabic, chain) in latinSystem {
            for language in ["en", "ar"] {
                XCTAssertEqual(KQFont.chain(latin: "system", arabic: arabic, language: language), chain, "\(language)/\(arabic)")
            }
        }
        for (latin, part) in try AppearanceCascadeTests.parts(of: vectors) {
            let named = try XCTUnwrap(part["chains"] as? [String: [String]])
            for (name, chain) in named {
                let parts = name.split(separator: "/").map(String.init)
                XCTAssertEqual(KQFont.chain(latin: latin, arabic: parts[1], language: names[parts[0]] ?? parts[0]), chain,
                               "\(latin) \(name)")
            }
        }
    }

    func testEveryPieceOfTheVectorsIsDrawnByItsFace() throws {
        var checked = 0
        for (latin, part) in try AppearanceCascadeTests.parts(of: try AppearanceCascadeTests.json("tools/appearance/script_runs.json")) {
            checked += try check(try XCTUnwrap(part["cases"] as? [[String: Any]]), latin: latin)
        }
        XCTAssertGreaterThan(checked, 200, "the vectors assert characters")
    }

    /// KHANDAQ (09.12.2026, design/DESIGN.md "Our own words in Sindhi take Naskh"): our own words take the choice for
    /// Arabic of their interface language, every choice of script_runs.json "own" (naskh in a language of naskh-first,
    /// plex in the others), and every case of it comes out of CoreText in its faces, at every weight our words take: a
    /// label at 500 in Sindhi too, which Noto Naskh Arabic, at 400 and 600, draws at its nearest. People's words keep the
    /// person's choice in a Sindhi interface (the case sindhi-ui-people-plex of the vectors above).
    func testOurOwnWordsTakeTheChoiceOfTheirInterfaceLanguage() throws {
        let names = try AppearanceCascadeTests.iosNames()
        let own = try XCTUnwrap(try AppearanceCascadeTests.json("tools/appearance/script_runs.json")["own"] as? [String: Any])
        let choices = try XCTUnwrap(own["choices"] as? [String: String])
        XCTAssertTrue(choices.values.contains("naskh"), "the vectors hold a language of naskh-first")
        for (language, choice) in choices {
            XCTAssertEqual(KQFont.ownArabic(language: names[language] ?? language), choice, language)
        }
        let checked = try check(try XCTUnwrap(own["cases"] as? [[String: Any]]), latin: "plex", weights: [400, 500, 600],
                                own: true)
        XCTAssertGreaterThan(checked, 60, "the vectors assert characters")
        // Every role of our words in Sindhi draws its kaf in Naskh; people's words in the person's Plex do not, nor
        // our words in Urdu.
        let kaf = "\u{06AA}"
        for role in [KQFontRole.body, .label, .heading, .caption, .display] {
            XCTAssertEqual(AppearanceCascadeTests.faces(of: kaf, in: KQFont.ownWords(role, weight: 500, language: "sd")), ["naskh"],
                           "\(role)")
        }
        XCTAssertEqual(AppearanceCascadeTests.faces(of: kaf, in: KQFont.font(.body, weight: 500, language: "sd", arabic: "plex")),
                       ["arabic"])
        XCTAssertEqual(AppearanceCascadeTests.faces(of: kaf, in: KQFont.ownWords(.label, weight: 500, language: "ur")), ["arabic"])
        XCTAssertNil(KQFont.postScriptName(family: "naskh", weight: 500), "the app carries Naskh at 400 and 600")
        XCTAssertEqual(KQFont.nearestPostScriptName(family: "naskh", weight: 500), KQFont.postScriptName(family: "naskh", weight: 400))
        XCTAssertEqual(KQFont.nearestPostScriptName(family: "arabic", weight: 500), KQFont.postScriptName(family: "arabic", weight: 500))
    }

    /// The cases of one part of the vectors, drawn with the person's choice for Latin; the characters asserted. `own`:
    /// the cases of our own words, drawn as our words are in their interface language (no choice of the case).
    private func check(_ cases: [[String: Any]], latin: String, weights: [Int] = [400, 600], own: Bool = false) throws -> Int {
        var checked = 0
        let names = try AppearanceCascadeTests.iosNames()
        for spec in cases {
            let name = try XCTUnwrap(spec["name"] as? String)
            let text = try XCTUnwrap(spec["text"] as? String)
            let ui = try XCTUnwrap(spec["ui"] as? String)
            let language = names[ui] ?? ui
            let expect = try XCTUnwrap(spec["expect"] as? [[String]])
            var arabic: String?
            if !own {
                arabic = try XCTUnwrap(spec["arabic"] as? String)
            }
            for weight in weights {
                let font = arabic.map { KQFont.font(.body, weight: weight, language: language, latin: latin, arabic: $0) }
                    ?? KQFont.ownWords(.body, weight: weight, language: language)
                let faces = AppearanceCascadeTests.faces(of: text, in: font)
                let units = Array(text.utf16)
                for pair in expect {
                    let piece = pair[0]
                    let range = (text as NSString).range(of: piece)
                    XCTAssertNotEqual(range.location, NSNotFound, "\(name): \(piece) is in the text")
                    for index in range.location..<NSMaxRange(range) where AppearanceCascadeTests.asserted(units, index) {
                        XCTAssertEqual(faces[index], pair[1],
                                       "\(name) at \(weight): U+\(String(units[index], radix: 16)) in \(piece)")
                        checked += 1
                    }
                }
            }
        }
        return checked
    }

    func testEveryWeightOfTextCarriesTheOtherFaceAfterIt() {
        for weight in [400, 500, 600] {
            for (language, first, second) in [("en", "IBMPlexSans", "IBMPlexSansArabic"), ("ar", "IBMPlexSansArabic", "IBMPlexSans")] {
                let font = KQFont.font(.label, weight: weight, language: language, arabic: "plex")
                XCTAssertTrue(font.fontName.hasPrefix(first), "\(language) \(weight): \(font.fontName)")
                XCTAssertFalse(first == "IBMPlexSans" && font.fontName.hasPrefix("IBMPlexSansArabic"), font.fontName)
                let cascade = font.fontDescriptor.object(forKey: .cascadeList) as? [UIFontDescriptor] ?? []
                let names = cascade.compactMap { $0.object(forKey: .name) as? String }
                XCTAssertEqual(names.count, 1, "\(language) \(weight): \(names)")
                XCTAssertTrue(names.first?.hasPrefix(second) ?? false, "\(language) \(weight): \(names)")
            }
        }
        let system = KQFont.font(.body, weight: 400, language: "ar", arabic: "system")
        XCTAssertTrue(system.fontName.hasPrefix("IBMPlexSans") && !system.fontName.hasPrefix("IBMPlexSansArabic"))
        // The words of a bar keep their size, not their cascade.
        let unscaled = KQFont.unscaled(.body, weight: 600)
        let names = (unscaled.fontDescriptor.object(forKey: .cascadeList) as? [UIFontDescriptor] ?? [])
            .compactMap { $0.object(forKey: .name) as? String }
        XCTAssertTrue(unscaled.fontName.hasPrefix("IBMPlexSans"), unscaled.fontName)
        XCTAssertEqual(names.count, 1, "\(names)")
    }

    // MARK: - CoreText

    /// The parts of the vectors by the choice for Latin: the cases of Plex, then those of the system's face.
    private static func parts(of vectors: [String: Any]) throws -> [(String, [String: Any])] {
        return [("plex", vectors), ("system", try XCTUnwrap(vectors["latin-system"] as? [String: Any]))]
    }

    /// The face of every UTF-16 unit of `text` as CoreText lays it out in `font`: text, arabic, naskh, ui (the
    /// system's interface face, .SFUI) or system.
    private static func faces(of text: String, in font: UIFont) -> [String] {
        let string = NSAttributedString(string: text, attributes: [.font: font])
        let line = CTLineCreateWithAttributedString(string)
        var faces = Array(repeating: "none", count: (text as NSString).length)
        let runs = CTLineGetGlyphRuns(line) as? [CTRun] ?? []
        for run in runs {
            let attributes = CTRunGetAttributes(run) as NSDictionary
            let runFont = attributes[kCTFontAttributeName as String] as! CTFont
            let postScript = CTFontCopyPostScriptName(runFont) as String
            let face: String
            if postScript.hasPrefix("IBMPlexSansArabic") {
                face = "arabic"
            } else if postScript.hasPrefix("IBMPlexSans") {
                face = "text"
            } else if postScript.hasPrefix("NotoNaskhArabic") {
                face = "naskh"
            } else if postScript.hasPrefix(".SFUI") {
                face = "ui"
            } else {
                face = "system"
            }
            let range = CTRunGetStringRange(run)
            for index in range.location..<(range.location + range.length) {
                faces[index] = face
            }
        }
        return faces
    }

    /// Spaces, joiners and variation selectors draw nothing of their own: the vectors do not assert them.
    private static func asserted(_ units: [UInt16], _ index: Int) -> Bool {
        let unit = units[index]
        if [0x20, 0xA0, 0x202F, 0x200C, 0x200D, 0xFE0E, 0xFE0F].contains(unit) {
            return false
        }
        if let scalar = Unicode.Scalar(unit), CharacterSet.whitespacesAndNewlines.contains(scalar) {
            return false
        }
        return true
    }

    // MARK: - Reading the vectors

    /// The set's codes as iOS names the languages (tools/app-languages/system_language_vectors.json "codes"): Punjabi
    /// in Shahmukhi, pnb, is pa-Arab.
    static func iosNames() throws -> [String: String] {
        return try XCTUnwrap((try json("tools/app-languages/system_language_vectors.json")["codes"]
            as? [String: [String: String]])?["ios"])
    }

    /// A file of the checkout the tests were built from.
    static func json(_ path: String) throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent(path)
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}
