// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 3, part 1): the port of the wallpapers of tools/appearance/derive.py (KQBackgrounds) against
/// the vectors "backgrounds" of tools/appearance/theme_vectors.json: the documents exactly, the gradients and the inks
/// within the tolerance, the fit of one side and of both sides (the wallpaper drawn and what moved exactly, the
/// warnings with their sides and fixes); the tables build.py writes (KQBackgroundTokens) against
/// tools/appearance/patterns.json (each number within 0.0001) and design/system/tokens.json. Part 2: the documents of
/// a chat's own entry and the solid colour per side, what Apply writes and what Reset for this chat leaves (the vectors
/// "writes" and "resets", exactly), aurora's own default intensity and the hue of the Solid colour tile.
final class KQBackgroundTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var backgrounds: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        backgrounds = try XCTUnwrap(vectors["backgrounds"] as? [String: Any], "no \"backgrounds\" in the vectors")
    }

    private func cases(_ key: String) throws -> [[String: Any]] {
        let found = try XCTUnwrap(backgrounds[key] as? [[String: Any]], "no backgrounds.\(key)")
        XCTAssertFalse(found.isEmpty, "backgrounds.\(key) is empty")
        return found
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

    private func table(_ key: String) throws -> [UInt32] {
        let parts = key.split(separator: "-").map(String.init)
        XCTAssertEqual(parts.count, 2, key)
        return try XCTUnwrap(KQPalette.table(theme: parts[0], side: parts[1]), "no palette \(key)")
    }

    private func variant(_ name: Any?) throws -> KQVariant {
        return try XCTUnwrap((name as? String).flatMap(KQVariant.init(rawValue:)), "\(String(describing: name)) is no side")
    }

    /// Two wallpapers' fields as the reference writes them: the same keys, numbers equal, words equal.
    private func assertSameFields(_ got: [String: Any], _ expected: [String: Any], _ message: String,
                                  file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(Set(got.keys), Set(expected.keys), message, file: file, line: line)
        for (key, value) in expected {
            switch value {
                case let number as NSNumber where CFGetTypeID(number) != CFBooleanGetTypeID():
                    XCTAssertEqual((got[key] as? NSNumber)?.doubleValue, number.doubleValue, "\(key) of \(message)",
                                   file: file, line: line)
                case let words as String:
                    XCTAssertEqual(got[key] as? String, words, "\(key) of \(message)", file: file, line: line)
                case let object as [String: Any]:
                    assertSameFields(got[key] as? [String: Any] ?? [:], object, "\(key) of \(message)", file: file,
                                     line: line)
                default:
                    XCTFail("\(key) of \(message): a value the test does not know, \(value)", file: file, line: line)
            }
        }
    }

    // MARK: - The document

    /// Every stored document reads as derive.resolve_background reads it, the chat's own entry included.
    func testTheDocumentsReadAsTheVectors() throws {
        for vector in try cases("documents") {
            let document = try XCTUnwrap(vector["document"] as? [String: Any])
            let chat = vector["chat"] as? String
            var expected = try XCTUnwrap(vector["background"] as? [String: Any])
            let scope = try XCTUnwrap(expected.removeValue(forKey: "scope") as? String)
            let got = KQBackgrounds.resolve(document, chat: chat)
            XCTAssertEqual(got.scope, scope, "\(document)")
            assertSameFields(got.background.fields, expected, "\(document)")
            // And what the profile's document reads: for the chat, and for every chat with no key.
            var object = document
            object["format"] = AppearanceDocument.format
            let data = try JSONSerialization.data(withJSONObject: object)
            let read = try XCTUnwrap(AppearanceDocument(json: String(decoding: data, as: UTF8.self)))
            XCTAssertEqual(read.background(forChat: chat), got.background, "\(document)")
            XCTAssertEqual(read.hasOwnBackground(chat: chat), scope == "chat", "\(document)")
            if scope == "all" {
                XCTAssertEqual(read.background, got.background, "\(document)")
            }
        }
    }

    /// A JSON value as sorted text: what "exactly" compares (true is not 1, 0.0 is 0).
    private func canonical(_ value: Any) throws -> String {
        let data = try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed])
        return String(decoding: data, as: UTF8.self)
    }

    /// A document of the vectors as the profile keeps it, and back without its format.
    private func profileDocument(_ object: [String: Any]) throws -> AppearanceDocument {
        var stored = object
        stored["format"] = AppearanceDocument.format
        let data = try JSONSerialization.data(withJSONObject: stored)
        return try XCTUnwrap(AppearanceDocument(json: String(decoding: data, as: UTF8.self)))
    }

    private func withoutFormat(_ document: AppearanceDocument) -> [String: Any] {
        var object = document.object
        object.removeValue(forKey: "format")
        return object
    }

    /// What Apply writes, exactly as derive.write_background and derive.write_chat_background do: the port, and the
    /// profile's document set to the wallpaper chosen as the screen holds it (KQBackground, its fields).
    func testTheWritesAreThoseOfTheVectors() throws {
        let writes = try cases("writes")
        XCTAssertTrue(writes.contains { $0["chat"] is String } && writes.contains { $0["chat"] is NSNull })
        for vector in writes {
            let document = try XCTUnwrap(vector["document"] as? [String: Any])
            let chosen = try XCTUnwrap(vector["chosen"] as? [String: Any])
            let expected = try canonical(try XCTUnwrap(vector["written"]))
            let chat = vector["chat"] as? String
            let written = chat.map { KQBackgrounds.writeChatBackground(document, chat: $0, chosen) }
                ?? KQBackgrounds.writeBackground(document, chosen)
            XCTAssertEqual(try canonical(written), expected, "\(document) \(String(describing: chat))")

            // The screen's wallpaper writes its fields as chosen.
            XCTAssertEqual(try canonical(KQBackgrounds.read(chosen).fields), try canonical(chosen))
            var profile = try profileDocument(document)
            if let chat = chat {
                profile.setChatBackground(KQBackgrounds.read(chosen), chat: chat)
            }
            else {
                profile.setBackground(KQBackgrounds.read(chosen))
            }
            XCTAssertEqual(try canonical(withoutFormat(profile)), expected, "the profile: \(document)")
        }
    }

    /// Reset for this chat, exactly as derive.reset_chat_background: every spelling of the key goes, an empty "chats"
    /// stays an object, a document without one stays without it.
    func testTheResetsAreThoseOfTheVectors() throws {
        for vector in try cases("resets") {
            let document = try XCTUnwrap(vector["document"] as? [String: Any])
            let chat = try XCTUnwrap(vector["chat"] as? String)
            let expected = try canonical(try XCTUnwrap(vector["written"]))
            XCTAssertEqual(try canonical(KQBackgrounds.resetChatBackground(document, chat: chat)), expected, "\(document)")
            var profile = try profileDocument(document)
            let changed = profile.resetChatBackground(chat: chat)
            XCTAssertEqual(try canonical(withoutFormat(profile)), expected, "the profile: \(document)")
            let before = try canonical(document)
            XCTAssertEqual(changed, expected != before, "\(document): what changed")
        }
    }

    /// Aurora starts fainter than the other patterns (backgrounds.defaults.pattern-intensity), read or made.
    func testAuroraStartsAtItsOwnIntensity() {
        XCTAssertEqual(KQBackgrounds.read(["kind": "pattern", "pattern": "aurora"]).intensity, 0.4)
        XCTAssertEqual(KQBackgrounds.read(["kind": "pattern", "pattern": "dunes"]).intensity, 0.5)
        XCTAssertEqual(KQBackground.pattern("aurora").intensity, 0.4)
        XCTAssertEqual(KQBackground.pattern("khatam").intensity, 0.5)
        XCTAssertEqual(KQBackgrounds.defaultIntensity("aurora"), 0.4)
        XCTAssertEqual(KQBackgrounds.defaultIntensity(nil), KQBackgroundTokens.defaults.intensity)
    }

    /// Python's round(x, 4), half to even on the value as it is.
    func testRoundingIsThatOfTheReference() {
        XCTAssertEqual(KQBackgrounds.round4(0.2 - 0.02), 0.18)
        XCTAssertEqual(KQBackgrounds.round4(0.04000000000000001), 0.04)
        XCTAssertEqual(KQBackgrounds.round4(-0.0), 0)
        XCTAssertEqual(KQBackgrounds.round4(1.23456), 1.2346)
        XCTAssertEqual(KQBackgrounds.round4(0.03 - 0.005), 0.025)
    }

    // MARK: - Colours

    /// The two stops of a gradient over every authored palette, the black side's both black.
    func testTheGradientsOfEveryPalette() throws {
        let gradients = try XCTUnwrap(backgrounds["gradients"] as? [String: [String]])
        XCTAssertEqual(gradients.count, KQPalette.themes.count * KQPalette.sides.count)
        for (key, stops) in gradients {
            XCTAssertEqual(stops.count, 2, key)
            let got = KQBackgrounds.gradientStops(try table(key))
            XCTAssertTrue(try near(got.top, try packed(stops[0])), "\(key): \(hex(got.top)) for \(stops[0])")
            XCTAssertTrue(try near(got.bottom, try packed(stops[1])), "\(key): \(hex(got.bottom)) for \(stops[1])")
        }
    }

    /// The stops of every authored palette at each brightness of the vectors (#890), where the stop's chroma lands on
    /// every step somewhere.
    func testTheGradientsAtEveryBrightness() throws {
        let gradients = try XCTUnwrap(backgrounds["gradients_by_brightness"] as? [String: [String: [String]]])
        XCTAssertEqual(gradients.count, KQPalette.themes.count * KQPalette.sides.count)
        for (key, byBrightness) in gradients {
            let palette = try table(key)
            XCTAssertFalse(byBrightness.isEmpty, key)
            for (brightness, stops) in byBrightness {
                let value = try XCTUnwrap(Double(brightness), brightness)
                XCTAssertEqual(stops.count, 2, key)
                let got = KQBackgrounds.gradientStops(palette, brightness: value)
                XCTAssertTrue(try near(got.top, try packed(stops[0])), "\(key) \(brightness): \(hex(got.top)) for \(stops[0])")
                XCTAssertTrue(try near(got.bottom, try packed(stops[1])),
                              "\(key) \(brightness): \(hex(got.bottom)) for \(stops[1])")
            }
        }
    }

    /// A stop the bubbles blend with loses chroma a step at a time, not more: the authored palettes take the first
    /// chroma, so a bubble of theirs is set near it. The stops are derive.gradient_stops' for these palettes (the kit
    /// v2's): ink-dark with their bubble #102030 stops at chroma 0.005, sand-light with #e2fce6 too. On the kit v2's
    /// ink-dark the bubble #02101f of before no longer meets the stop, which keeps its whole chroma.
    func testTheGradientsStopLosesChromaAStepAtATime() throws {
        for (key, theirs, top, bottom) in [("ink-dark", "#102030", "#111d2d", "#1b1d1f"),
                                           ("sand-light", "#e2fce6", "#f7f1e6", "#eff3f0")] {
            var palette = try table(key)
            palette[KQColorRole.bubbleOther.rawValue] = try packed(theirs)
            let got = KQBackgrounds.gradientStops(palette)
            XCTAssertTrue(try near(got.top, try packed(top)), "\(key): \(hex(got.top)) for \(top)")
            XCTAssertTrue(try near(got.bottom, try packed(bottom)), "\(key): \(hex(got.bottom)) for \(bottom)")
        }
    }

    /// The ink of a pattern at its alpha and the colours it shows: a tile's mean by its coverage, aurora's third of
    /// its middle, the dunes where all four stack.
    func testTheInksAndTheirSamples() throws {
        for vector in try cases("inks") {
            let key = try XCTUnwrap(vector["palette"] as? String)
            let palette = try table(key)
            let pattern = try XCTUnwrap(vector["pattern"] as? String)
            let intensity = try XCTUnwrap(vector["intensity"] as? Double)
            let ink = KQBackgrounds.withAlpha(palette[KQColorRole.ink3.rawValue], KQBackgrounds.patternAlpha(intensity))
            XCTAssertTrue(try near(ink, try packed(try XCTUnwrap(vector["ink"] as? String))), "\(vector)")
            let background = KQBackgrounds.read(["kind": "pattern", "pattern": pattern, "intensity": intensity])
            let side = try variant(key.split(separator: "-").last.map(String.init))
            let samples = KQBackgrounds.samples(palette, background, side: side)
            let expected = try XCTUnwrap(vector["samples"] as? [String])
            XCTAssertEqual(samples.count, expected.count, "\(vector)")
            for (got, want) in zip(samples, expected) {
                XCTAssertTrue(try near(got, try packed(want)), "\(key) \(pattern) \(intensity): \(hex(got)) for \(want)")
            }
        }
    }

    // MARK: - The fit

    /// What the person chose: the stored entry the fit started from ("stored"; "background" is what it drew).
    private func chosen(_ vector: [String: Any]) throws -> KQBackground {
        return KQBackgrounds.read(try XCTUnwrap(vector["stored"] as? [String: Any], "no \"stored\" in \(vector)"))
    }

    private func photoSamples(_ vector: [String: Any]) throws -> [UInt32]? {
        return try (vector["photo_samples"] as? [String])?.map { try packed($0) }
    }

    private func assertMoves(_ got: [KQBackgroundMove], _ expected: [[String: Any]], withSides: Bool, _ message: String) {
        XCTAssertEqual(got.count, expected.count, "\(message): \(got)")
        for (move, want) in zip(got, expected) {
            XCTAssertEqual(move.setting, want["setting"] as? String, message)
            XCTAssertEqual(move.from, want["from"] as? Double, message)
            XCTAssertEqual(move.to, want["to"] as? Double, message)
            if withSides {
                XCTAssertEqual(move.sides.map { $0.rawValue }, want["sides"] as? [String], message)
            }
        }
    }

    /// The fit of one side: the wallpaper drawn and what moved exactly, the warning and a solid colour's fix.
    func testTheFitOfOneSide() throws {
        for vector in try cases("fit") {
            let theme = try XCTUnwrap(vector["theme"] as? String)
            let side = try variant(vector["side"])
            let palette = try table("\(theme)-\(side.rawValue)")
            let seeds = KQDeriveTokens.seeds(theme: theme, dark: side.isDark)
            let got = KQBackgrounds.fit(palette, try chosen(vector), side: side, photoSamples: try photoSamples(vector),
                                        seeds: seeds)
            let message = "\(theme) \(side.rawValue) \(String(describing: vector["background"]))"
            assertSameFields(got.background.fields, try XCTUnwrap(vector["background"] as? [String: Any]), message)
            assertMoves(got.moved, try XCTUnwrap(vector["moved"] as? [[String: Any]]), withSides: false, message)
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]])
            XCTAssertEqual(got.warnings.count, warnings.count, message)
            for (warning, want) in zip(got.warnings, warnings) {
                XCTAssertEqual(warning.code.rawValue, want["code"] as? String, message)
                XCTAssertEqual(warning.hasFix, want.keys.contains("fix"), message)
                if let fix = want["fix"] as? String {
                    let gotFix = try XCTUnwrap(warning.fixes[side] ?? nil, "\(message): no fix")
                    XCTAssertTrue(try near(gotFix, try packed(fix)), "\(message): \(hex(gotFix)) for \(fix)")
                }
            }
        }
    }

    /// What Apply writes: the light side and the night side fitted at once; the sides that forced each move and those
    /// that still blend.
    func testTheFitOfBothSides() throws {
        for vector in try cases("fit_both") {
            let theme = try XCTUnwrap(vector["theme"] as? String)
            let night = try variant(vector["night"])
            let palettes: [KQVariant: [UInt32]] = [.light: try table("\(theme)-light"),
                                                   night: try table("\(theme)-\(night.rawValue)")]
            let seeds: [KQVariant: KQSeeds] = [.light: KQDeriveTokens.seeds(theme: theme, dark: false),
                                               night: KQDeriveTokens.seeds(theme: theme, dark: true)]
            let got = KQBackgrounds.fitBoth(palettes, try chosen(vector), photoSamples: try photoSamples(vector),
                                            seeds: seeds)
            let message = "\(theme) \(night.rawValue) \(String(describing: vector["background"]))"
            assertSameFields(got.background.fields, try XCTUnwrap(vector["background"] as? [String: Any]), message)
            assertMoves(got.moved, try XCTUnwrap(vector["moved"] as? [[String: Any]]), withSides: true, message)
            let warnings = try XCTUnwrap(vector["warnings"] as? [[String: Any]])
            XCTAssertEqual(got.warnings.count, warnings.count, message)
            for (warning, want) in zip(got.warnings, warnings) {
                XCTAssertEqual(warning.code.rawValue, want["code"] as? String, message)
                XCTAssertEqual(warning.sides.map { $0.rawValue }, want["sides"] as? [String], message)
                XCTAssertEqual(warning.hasFix, want.keys.contains("fix"), message)
                for (side, fix) in want["fix"] as? [String: Any] ?? [:] {
                    let gotFix = warning.fixes[try variant(side)] ?? nil
                    if let fix = fix as? String {
                        let value = try XCTUnwrap(gotFix, "\(message): no fix on \(side)")
                        XCTAssertTrue(try near(value, try packed(fix)), "\(message): \(hex(value)) for \(fix)")
                    } else {
                        XCTAssertNil(gotFix, "\(message): a fix where the reference has none")
                    }
                }
            }
        }
    }

    // MARK: - The tables build.py writes

    /// The geometry of every pattern is that of patterns.json, each number within 0.0001, the coverage included.
    func testTheGeometryIsThatOfPatternsJson() throws {
        let patterns = try AppearanceCascadeTests.json("tools/appearance/patterns.json")
        XCTAssertEqual(Set(patterns.keys), Set(KQBackgroundTokens.geometry.keys))
        func close(_ a: Double, _ b: Any?, _ what: String) {
            XCTAssertEqual(a, (b as? NSNumber)?.doubleValue ?? .nan, accuracy: 0.0001, what)
        }
        for (id, value) in patterns {
            let spec = try XCTUnwrap(value as? [String: Any])
            let geometry = try XCTUnwrap(KQBackgroundTokens.geometry[id], id)
            switch (spec["kind"] as? String, geometry) {
                case ("tile"?, .tile(let tile)):
                    let size = try XCTUnwrap(spec["tile"] as? [Any])
                    close(tile.width, size.first, "\(id) width")
                    close(tile.height, size.last, "\(id) height")
                    XCTAssertEqual(tile.closed, spec["closed"] as? Bool, id)
                    let lines = try XCTUnwrap(spec["lines"] as? [[Any]])
                    XCTAssertEqual(tile.lines.count, lines.count, id)
                    for (line, want) in zip(tile.lines, lines) {
                        XCTAssertEqual(line.count, want.count, id)
                        for (a, b) in zip(line, want) {
                            close(a, b, "\(id) line")
                        }
                    }
                    let dots = try XCTUnwrap(spec["dots"] as? [[Any]])
                    XCTAssertEqual(tile.dots.count, dots.count, id)
                    for (dot, want) in zip(tile.dots, dots) {
                        XCTAssertEqual(want.count, 3, id)
                        close(dot.x, want.first, "\(id) dot")
                        close(dot.y, want.dropFirst().first, "\(id) dot")
                        close(dot.radius, want.last, "\(id) dot")
                    }
                    let coverage = try XCTUnwrap(spec["coverage"] as? [Any])
                    close(tile.strokeCoverage, coverage.first, "\(id) coverage")
                    close(tile.dotCoverage, coverage.last, "\(id) coverage")
                case ("blobs"?, .blobs(let blobs)):
                    let want = try XCTUnwrap(spec["blobs"] as? [[Any]])
                    XCTAssertEqual(blobs.count, want.count, id)
                    for (blob, values) in zip(blobs, want) {
                        XCTAssertEqual(values.count, 5, id)
                        close(blob.x, values[0], "\(id) blob")
                        close(blob.y, values[1], "\(id) blob")
                        close(blob.rx, values[2], "\(id) blob")
                        close(blob.ry, values[3], "\(id) blob")
                        let role = values[4] as? String
                        XCTAssertEqual(blob.role, role == "own" ? .bubbleOwn : role == "seen" ? .markSeen : nil, id)
                    }
                case ("bands"?, .bands(let bands)):
                    let want = try XCTUnwrap(spec["bands"] as? [[Any]])
                    XCTAssertEqual(bands.count, want.count, id)
                    for (band, values) in zip(bands, want) {
                        XCTAssertEqual(values.count, 4, id)
                        close(band.y, values[0], "\(id) band")
                        close(band.amplitude, values[1], "\(id) band")
                        close(band.period, values[2], "\(id) band")
                        close(band.phase, values[3], "\(id) band")
                    }
                default:
                    XCTFail("\(id): \(String(describing: spec["kind"])) drawn as \(geometry)")
            }
        }
    }

    /// The order, the names in the four languages of the app and the constants are those of tokens.json.
    func testTheNamesAndTheConstantsAreThoseOfTheTokens() throws {
        let tokens = try AppearanceCascadeTests.json("design/system/tokens.json")
        let spec = try XCTUnwrap(tokens["backgrounds"] as? [String: Any])
        XCTAssertEqual(KQBackgroundTokens.order, spec["order"] as? [String])
        let names = try XCTUnwrap(spec["names"] as? [String: [String: String]])
        // KHANDAQ (task 25): the languages tokens.json names read its names; every other language offered has names of
        // its own, from its translation memory (design/system/build.py --check holds them to it).
        XCTAssertEqual(Set(KQBackgroundTokens.names.keys), Set(names.keys))
        for (id, generated) in KQBackgroundTokens.names {
            let authored = names[id] ?? [:]
            for (language, name) in authored {
                XCTAssertEqual(generated[language], name, "\(id) \(language)")
            }
            for language in AppLanguage.supportedCodes where authored[language] == nil {
                XCTAssertFalse((generated[language] ?? "").isEmpty, "\(id) \(language)")
            }
        }
        for id in KQBackgroundTokens.order {
            for language in ["en", "ru", "ar", "zh"] {
                XCTAssertEqual(KQBackgrounds.name(id, language: language), names[id]?[language], "\(id) \(language)")
            }
        }
        func number(_ path: [String]) throws -> Double {
            var node: Any = spec
            for key in path {
                node = try XCTUnwrap((node as? [String: Any])?[key], path.joined(separator: "."))
            }
            return try XCTUnwrap((node as? NSNumber)?.doubleValue, path.joined(separator: "."))
        }
        func pair(_ name: String) throws -> [Double] {
            let ranges = try XCTUnwrap(spec["ranges"] as? [String: [Double]])
            return try XCTUnwrap(ranges[name], name)
        }
        typealias T = KQBackgroundTokens
        XCTAssertEqual(T.unit, try number(["unit"]))
        XCTAssertEqual(T.stroke, try number(["stroke"]))
        XCTAssertEqual(T.inkAlpha.base, try number(["ink-alpha", "base"]))
        XCTAssertEqual(T.inkAlpha.perIntensity, try number(["ink-alpha", "per-intensity"]))
        XCTAssertEqual(T.inkAlpha.soft, try number(["ink-alpha", "soft"]))
        XCTAssertEqual(T.defaults.intensity, try number(["defaults", "intensity"]))
        XCTAssertEqual(T.defaults.scale, try number(["defaults", "scale"]))
        XCTAssertEqual(T.defaults.brightness, try number(["defaults", "brightness"]))
        XCTAssertEqual(T.defaults.dimLight, try number(["defaults", "dim", "light"]))
        XCTAssertEqual(T.defaults.dimDark, try number(["defaults", "dim", "dark"]))
        XCTAssertEqual(T.defaults.blur, try number(["defaults", "blur"]))
        let own = try XCTUnwrap((spec["defaults"] as? [String: Any])?["pattern-intensity"] as? [String: Double])
        XCTAssertEqual(T.patternIntensity, own)
        XCTAssertEqual(T.solidHue, try number(["defaults", "solid-hue"]))
        XCTAssertEqual([T.intensityRange.low, T.intensityRange.high], try pair("intensity"))
        XCTAssertEqual([T.scaleRange.low, T.scaleRange.high], try pair("scale"))
        XCTAssertEqual([T.brightnessRange.low, T.brightnessRange.high], try pair("brightness"))
        XCTAssertEqual([T.dimRange.low, T.dimRange.high], try pair("dim"))
        XCTAssertEqual([T.blurRange.low, T.blurRange.high], try pair("blur"))
        XCTAssertEqual(T.fit.intensityStep, try number(["fit", "intensity-step"]))
        XCTAssertEqual(T.fit.dimStep, try number(["fit", "dim-step"]))
        XCTAssertEqual(T.fit.brightnessStep, try number(["fit", "brightness-step"]))
        XCTAssertEqual(T.fit.gradientChroma, try number(["fit", "gradient-chroma"]))
        XCTAssertEqual(T.fit.gradientChromaStep, try number(["fit", "gradient-chroma-step"]))
        let centre = try XCTUnwrap((spec["draw"] as? [String: Any])?["radial-centre"] as? [Double])
        XCTAssertEqual([T.radialCentre.x, T.radialCentre.y], centre)
        XCTAssertEqual(T.radialRadius, try number(["draw", "radial-radius"]))
        XCTAssertEqual(T.waveStep, try number(["draw", "wave-step"]))
        XCTAssertEqual(T.blobMean, try number(["draw", "blob-mean"]))
        XCTAssertEqual(T.steps.intensity, try number(["steps", "intensity"]))
        XCTAssertEqual(T.steps.scale, try number(["steps", "scale"]))
        XCTAssertEqual(T.steps.brightness, try number(["steps", "brightness"]))
        XCTAssertEqual(T.steps.dim, try number(["steps", "dim"]))
        XCTAssertEqual(T.steps.blur, try number(["steps", "blur"]))
    }
}
