// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// Whether a font draws as another: the same face (its PostScript name, so family and weight), the same size and the
/// same faces after it in its cascade. Message text is built at the person's size (KQTypeScale.messageFont), so it is
/// not the very UIFont of a role scaled by the system, which also carries the text style it follows; what it draws
/// is what counts (task 16, stage 4).
func XCTAssertSameFace(_ font: UIFont?, _ expected: UIFont, file: StaticString = #file, line: UInt = #line) {
    guard let font = font else {
        XCTFail("no font, expected \(expected.fontName) at \(expected.pointSize)", file: file, line: line)
        return
    }
    func cascade(_ font: UIFont) -> [String] {
        return (font.fontDescriptor.object(forKey: .cascadeList) as? [UIFontDescriptor] ?? [])
            .compactMap { $0.object(forKey: .name) as? String }
    }
    XCTAssertEqual(font.fontName, expected.fontName, file: file, line: line)
    XCTAssertEqual(font.pointSize, expected.pointSize, accuracy: 0.01, file: file, line: line)
    XCTAssertEqual(cascade(font), cascade(expected), file: file, line: line)
}

/// KHANDAQ (task 16, stage 4): the font settings against the "type" vectors every client reads
/// (tools/appearance/theme_vectors.json, from derive.TypeScale).
final class KQTypeScaleTests: XCTestCase {
    private func type() throws -> [String: Any] {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        return try XCTUnwrap(vectors["type"] as? [String: Any], "no \"type\" in theme_vectors.json")
    }

    private func factor(_ setting: Any?, _ kind: KQTypeScale.Kind) throws -> CGFloat {
        let names = ["xs", "s", "m", "l", "xl"]
        if let name = setting as? String {
            return KQTypeScale.preset(try XCTUnwrap(names.firstIndex(of: name), name))
        }
        let number = try XCTUnwrap(setting as? Double)
        return KQTypeScale.size(CGFloat(number), kind)
    }

    private func number(_ item: [String: Any], _ key: String) throws -> CGFloat {
        return CGFloat(try XCTUnwrap(item[key] as? Double, key))
    }

    func testSizesAreThoseOfTheVectors() throws {
        let type = try self.type()
        let message = try XCTUnwrap(type["message_size"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(message.count, 18)
        for item in message {
            XCTAssertEqual(try factor(item["setting"], .message), try number(item, "factor"), "\(item)")
        }
        for item in try XCTUnwrap(type["interface_size"] as? [[String: Any]]) {
            XCTAssertEqual(try factor(item["setting"], .interface), try number(item, "factor"), "\(item)")
        }
        XCTAssertEqual(KQTypeScale.presetIndex(0.9375), 1)
        XCTAssertNil(KQTypeScale.presetIndex(1.05))
    }

    func testPointsAndLinesAreThoseOfTheVectors() throws {
        let type = try self.type()
        let message = try XCTUnwrap(type["message_px"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(message.count, 10)
        for item in message {
            let factor = try number(item, "factor"), system = try number(item, "system")
            let points = KQTypeScale.messagePoints(base: try number(item, "base"), factor: factor, system: system)
            XCTAssertEqual(points, try number(item, "px"), accuracy: 0.01, "\(item)")
            XCTAssertEqual(KQTypeScale.accessibilityLayout(factor: factor, system: system),
                           item["accessibility_layout"] as? Bool, "\(item)")
        }
        for item in try XCTUnwrap(type["role_px"] as? [[String: Any]]) {
            let points = KQTypeScale.rolePoints(default: try number(item, "default"), factor: try number(item, "factor"),
                                                system: try number(item, "system"))
            XCTAssertEqual(points, try number(item, "px"), accuracy: 0.01, "\(item)")
        }
        for item in try XCTUnwrap(type["line_px"] as? [[String: Any]]) {
            let spacing = try XCTUnwrap(KQTypeScale.Spacing(rawValue: try XCTUnwrap(item["spacing"] as? String)))
            let line = KQTypeScale.line(defaultLine: try number(item, "default_line"),
                                        defaultPoints: try number(item, "default_px"), points: try number(item, "px"),
                                        spacing: spacing)
            XCTAssertEqual(line, try number(item, "line"), accuracy: 0.01, "\(item)")
        }
    }

    func testTheLargestSizeWithTheLargestScaleIsTheClamp() {
        // The largest size with iOS's largest accessibility size (about 3.12 times its body) is the clamp itself.
        let largest = KQTypeScale.size(9, .message)
        XCTAssertEqual(largest, 2)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 16, factor: largest, system: 3.12), 48)
        XCTAssertTrue(KQTypeScale.accessibilityLayout(factor: largest, system: 1))
    }

    func testMessageTextAtTheLargestSizeAndTheLargestScaleIsTheClamp() {
        let largest = AppearanceText(messageSize: 2, heavier: false, spacing: .normal)
        let largestScale = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
        XCTAssertEqual(KQTypeScale.messageFont(largest, traits: largestScale).pointSize, 48)
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        XCTAssertEqual(KQTypeScale.messageFont(AppearanceText(), traits: usual).pointSize,
                       KQFont.unscaled(.body).pointSize, "M at the usual size draws the body role as before")
        let heavier = AppearanceText(messageSize: 1, heavier: true, spacing: .normal)
        XCTAssertNotEqual(KQTypeScale.messageFont(heavier, traits: usual).fontName,
                          KQTypeScale.messageFont(AppearanceText(), traits: usual).fontName)
        XCTAssertEqual(KQTypeScale.lineMultiple(.normal), 1)
        XCTAssertEqual(KQTypeScale.lineMultiple(.relaxed), 1.5 / 1.375, accuracy: 0.0001)
    }

    func testTheSystemsBoldTextTurnsHeavierOnWithoutTouchingTheChoice() {
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        let regular = KQTypeScale.messageFont(AppearanceText(), traits: usual).fontName
        let heavier = KQTypeScale.messageFont(AppearanceText(messageSize: 1, heavier: true, spacing: .normal),
                                              traits: usual).fontName
        let system = KQTypeScale.boldText
        defer { KQTypeScale.boldText = system }
        KQTypeScale.boldText = { true }
        var saved: String?
        ThemeAppearance.openProfile(stored: nil, before: .system) { saved = $0 }
        defer { ThemeAppearance.closeProfile() }
        XCTAssertEqual(KQTypeScale.messageFont(ThemeAppearance.text, traits: usual).fontName, heavier)
        XCTAssertFalse(ThemeAppearance.text.heavier, "the saved choice stays Regular")
        XCTAssertFalse(saved?.contains("heavier") ?? false)
        KQTypeScale.boldText = { false }
        XCTAssertEqual(KQTypeScale.messageFont(ThemeAppearance.text, traits: usual).fontName, regular)
    }

    func testVoiceOverSaysThePresetsInFullAndWhichIsChosen() {
        // KHANDAQ (task 16, stage 4): XS to XL are short on the screen and said in full, in every language of the app.
        let english = ["Extra small", "Small", "Medium", "Large", "Extra large"]
        for language in ["en", "ru", "ar", "zh"] {
            let path = Bundle(for: AirTypeSettings.self).path(forResource: language, ofType: "lproj")
            let bundle = path.flatMap(Bundle.init(path:))
            let spoken = ["settings_size_xs", "settings_size_s", "settings_size_m", "settings_size_l", "settings_size_xl"]
                .map { bundle?.localizedString(forKey: $0, value: nil, table: nil) ?? $0 }
            XCTAssertEqual(Set(spoken).count, 5, language)
            XCTAssertFalse(spoken.contains { $0.hasPrefix("settings_") }, language)
            if language == "en" {
                XCTAssertEqual(spoken, english)
            }
        }
        ThemeAppearance.openProfile(stored: nil, before: .system) { _ in }
        defer { ThemeAppearance.closeProfile() }
        let settings = AirTypeSettings()
        var segments: [UIView] = []
        func collect(_ view: UIView) {
            if let id = view.accessibilityIdentifier, id.hasPrefix("settings.message-size."),
               AirTypeSettings.presetTitles.map({ "settings.message-size.\($0.lowercased())" }).contains(id) {
                segments.append(view)
            }
            view.subviews.forEach(collect)
        }
        collect(settings.sizeControl)
        XCTAssertEqual(segments.map { $0.accessibilityLabel ?? "" }, AirTypeSettings.spokenPresetTitles)
        XCTAssertEqual(segments.map { $0.accessibilityTraits & UIAccessibilityTraitSelected != 0 }, [false, false, true, false, false])
    }

    func testTheExactSizeIsWrittenAsTheAppsLanguageWritesIt() {
        // Not as the phone's region writes it ("%100" in a Turkish region under an English interface).
        XCTAssertEqual(AirTypeSettings.percent(1, language: "en"), "100%")
        XCTAssertEqual(AirTypeSettings.percent(0.875, language: "en"), "87.5%")
        let russian = AirTypeSettings.percent(1.25, language: "ru")
        XCTAssertTrue(russian.hasPrefix("125") && russian.hasSuffix("%"), russian)
        let arabic = AirTypeSettings.percent(1.25, language: "ar")
        XCTAssertTrue(arabic.contains("\u{0661}\u{0662}\u{0665}"), arabic)
    }

    func testHeavierIsThatOfTheVectors() throws {
        let weights = try XCTUnwrap(try type()["heavier"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(weights.count, 5)
        for item in weights {
            XCTAssertEqual(KQTypeScale.heavier(try XCTUnwrap(item["weight"] as? Int)), item["heavier"] as? Int)
        }
    }
}
