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

    func testTheLargestSizeWithTheLargestScaleIsTheClampOrTheSystemsOwnSize() {
        // The largest size with iOS's largest accessibility size (about 3.12 times its body): the body as the system
        // draws it by itself, never smaller; a caption there is the clamp itself.
        let largest = KQTypeScale.size(9, .message)
        XCTAssertEqual(largest, 2)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 16, factor: largest, system: 3.12), 49.92)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 16, factor: 1, system: 3.12), 49.92)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 12.5, factor: largest, system: 3.12), 48)
        XCTAssertEqual(KQTypeScale.messagePoints(base: 16, factor: largest, system: 2), 48)
        XCTAssertTrue(KQTypeScale.accessibilityLayout(factor: largest, system: 1))
    }

    func testTheInterfaceSizeNeverCutsARoleBelowTheSystemsOwnSize() {
        // Beyond twice the default the system's own size is the ceiling (iOS 26's largest body is 2.81 times).
        XCTAssertEqual(KQTypeScale.rolePoints(default: 17, factor: 1, system: 3.12), 53.04, accuracy: 0.0001)
        XCTAssertEqual(KQTypeScale.rolePoints(default: 16, factor: 1.5, system: 2.81), 44.96, accuracy: 0.0001)
        XCTAssertEqual(KQTypeScale.rolePoints(default: 13, factor: 1.5, system: 2), 26)
        XCTAssertEqual(KQTypeScale.rolePoints(default: 13, factor: 1.5, system: 1), 19.5)
    }

    func testMessageTextAtTheLargestSizeAndTheLargestScaleIsNeverBelowTheSystems() {
        let largest = AppearanceText(messageSize: 2, heavier: false, spacing: .normal)
        let largestScale = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
        let body = KQFont.unscaled(.body).pointSize
        let system = UIFontMetrics(forTextStyle: .body).scaledValue(for: body, compatibleWith: largestScale)
        // iOS 26 draws the body at 45 there (about 2.81 times); an iOS that draws it above 48 keeps its own size.
        XCTAssertEqual(KQTypeScale.messageFont(largest, traits: largestScale).pointSize, max(48, system), accuracy: 0.001,
                       "the clamp, or the system's own size when that is larger")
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

    func testMessageTextTakesThePersonsFacesAndOurWordsKeepPlex() throws {
        // KHANDAQ (task 16, stage 4): the face per script is for people's words (tokens.json cascade).
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        func cascade(_ font: UIFont) -> [String] {
            return (font.fontDescriptor.object(forKey: .cascadeList) as? [UIFontDescriptor] ?? [])
                .compactMap { $0.object(forKey: .name) as? String }
        }
        let plex = KQTypeScale.messageFont(AppearanceText(), traits: usual)
        XCTAssertTrue(plex.fontName.hasPrefix("IBMPlexSans") && !plex.fontName.hasPrefix("IBMPlexSansArabic"), plex.fontName)
        XCTAssertEqual(cascade(plex), ["IBMPlexSansArabic"])
        let naskh = KQTypeScale.messageFont(AppearanceText(arabic: "naskh"), traits: usual)
        XCTAssertTrue(naskh.fontName.hasPrefix("IBMPlexSans"), naskh.fontName)
        XCTAssertEqual(cascade(naskh), ["NotoNaskhArabic-Regular", "IBMPlexSansArabic"])
        let system = KQTypeScale.messageFont(AppearanceText(latin: "system", arabic: "naskh"), traits: usual)
        XCTAssertTrue(system.fontName.hasPrefix(".SFUI"), system.fontName)
        XCTAssertEqual(cascade(system), ["NotoNaskhArabic-Regular", "IBMPlexSansArabic"])
        XCTAssertEqual(system.pointSize, plex.pointSize, "the face changes, not the size")
        let both = KQTypeScale.messageFont(AppearanceText(latin: "system", arabic: "system"), traits: usual)
        XCTAssertTrue(both.fontName.hasPrefix(".SFUI"), both.fontName)
        XCTAssertEqual(cascade(both), [])

        ThemeAppearance.openProfile(stored: nil, before: .system) { _ in }
        defer { ThemeAppearance.closeProfile() }
        ThemeAppearance.chooseText(AppearanceText(latin: "system", arabic: "naskh"), announce: false)
        XCTAssertTrue(KQTypeScale.messageFont(ThemeAppearance.text, traits: usual).fontName.hasPrefix(".SFUI"))
        XCTAssertTrue(KQFont.font(.body).fontName.hasPrefix("IBMPlexSans"), "our own words stay Plex")
        XCTAssertEqual(cascade(KQFont.unscaled(.body)), ["IBMPlexSansArabic"])
    }

    func testVoiceOverSaysTheFacesInFullAndWhichIsChosen() {
        // KHANDAQ (task 16, stage 4): Plex, Naskh and System are said as the faces they are, in every language.
        for language in ["en", "ru", "ar", "zh"] {
            let path = Bundle(for: AirTypeSettings.self).path(forResource: language, ofType: "lproj")
            let bundle = path.flatMap(Bundle.init(path:))
            let keys = ["settings_font_per_script", "settings_font_latin", "settings_font_arabic", "settings_font_plex",
                        "settings_font_naskh", "settings_font_system", "settings_font_plex_spoken",
                        "settings_font_naskh_spoken", "settings_font_system_spoken"]
            let words = keys.map { bundle?.localizedString(forKey: $0, value: nil, table: nil) ?? $0 }
            XCTAssertFalse(words.contains { $0.hasPrefix("settings_") }, language)
        }
        XCTAssertEqual(AirTypeSettings.spokenFaceTitles(AppearanceText.arabicFaces).count, 3)
        ThemeAppearance.openProfile(stored: nil, before: .system) { _ in }
        defer { ThemeAppearance.closeProfile() }
        ThemeAppearance.chooseText(AppearanceText(arabic: "naskh"), announce: false)
        let settings = AirTypeSettings()
        func segments(of control: UIView, prefix: String) -> [UIView] {
            var found: [UIView] = []
            func collect(_ view: UIView) {
                if let id = view.accessibilityIdentifier, id.hasPrefix(prefix) {
                    found.append(view)
                }
                view.subviews.forEach(collect)
            }
            collect(control)
            return found
        }
        let latin = segments(of: settings.latinControl, prefix: "settings.font-latin.")
        let arabic = segments(of: settings.arabicControl, prefix: "settings.font-arabic.")
        XCTAssertEqual(latin.map { $0.accessibilityLabel ?? "" }, AirTypeSettings.spokenFaceTitles(AppearanceText.latinFaces))
        XCTAssertEqual(arabic.map { $0.accessibilityLabel ?? "" }, AirTypeSettings.spokenFaceTitles(AppearanceText.arabicFaces))
        XCTAssertEqual(latin.map { $0.accessibilityTraits & UIAccessibilityTraitSelected != 0 }, [true, false])
        XCTAssertEqual(arabic.map { $0.accessibilityTraits & UIAccessibilityTraitSelected != 0 }, [false, true, false])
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

    func testEveryUseIsThatOfTheContract() throws {
        let tokens = try AppearanceCascadeTests.json("design/system/tokens.json")
        let uses = try XCTUnwrap(tokens["use-role"] as? [String: Any])
        var named = 0
        for (name, value) in uses where !name.hasPrefix("$") {
            var spec = try XCTUnwrap(value as? [String: Any])
            guard spec["role"] != nil else { continue } // the large emoji take the emoji size
            for (key, phone) in (spec["phone"] as? [String: Any]) ?? [:] {
                spec[key] = phone
            }
            let swift = KQTypeScaleTests.swiftName(name)
            let use = try XCTUnwrap(KQTypeUse.allCases.first { "\($0)" == swift }, name)
            // A role of more than one word is written as the generator writes every name (author-name, authorName).
            XCTAssertEqual("\(use.role)", (spec["role"] as? String).map(KQTypeScaleTests.swiftName), name)
            XCTAssertEqual(use.weight, spec["weight"] as? Int, name)
            XCTAssertEqual(use.scalesWithMessage, (spec["scales"] as? String) == "message", name)
            named += 1
        }
        XCTAssertEqual(named, KQTypeUse.allCases.count)
    }

    /// A name of the tokens as DesignTokens.swift writes it: "quote-name" is quoteName.
    private static func swiftName(_ name: String) -> String {
        let parts = name.split(separator: "-").map(String.init)
        return parts[0] + parts.dropFirst().map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined()
    }

    func testAUseTakesTheSizeOfItsSetting() {
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        let xl = AppearanceText(messageSize: 1.25, heavier: false, spacing: .normal)
        let meta = KQTypeScale.font(.messageMeta, text: xl, traits: usual)
        // The time of a message takes the time role since the kit v2's iOS column (it took the caption); its text
        // style may scale a little even at the usual size.
        let time = KQFont.unscaled(.time).pointSize
        let usualTime = UIFontMetrics(forTextStyle: KQFont.textStyle(.time))
            .scaledValue(for: time, compatibleWith: usual) / time
        XCTAssertEqual(meta.pointSize, time * 1.25 * usualTime, accuracy: 0.001)
        XCTAssertEqual(meta.fontName, KQFont.unscaled(.time, weight: 400).fontName)
        // The interface keeps its size whatever the message size.
        XCTAssertEqual(KQTypeScale.font(.settingsTitle, text: xl, traits: usual).pointSize, KQFont.unscaled(.body).pointSize)
        XCTAssertEqual(KQTypeScale.font(.settingsTitle, text: xl, interfaceSize: 1.25, traits: usual).pointSize,
                       KQFont.unscaled(.body).pointSize * 1.25, accuracy: 0.0001)
        // Heavier takes the message's uses one step up, not the interface's.
        let heavier = AppearanceText(messageSize: 1, heavier: true, spacing: .normal)
        XCTAssertEqual(KQTypeScale.font(.messageMeta, text: heavier, traits: usual).fontName,
                       KQFont.unscaled(.time, weight: 500).fontName)
        // A button keeps the weight of its role (600 since the kit v2's iOS column).
        XCTAssertEqual(KQTypeScale.font(.button, text: heavier, traits: usual).fontName,
                       KQFont.unscaled(.button, weight: 600).fontName)
        // At M a use is its role as the system scales it, as KQFont.font draws it.
        let larger = UITraitCollection(preferredContentSizeCategory: .extraExtraLarge)
        let system = UIFontMetrics(forTextStyle: KQFont.textStyle(.time))
            .scaledFont(for: KQFont.unscaled(.time), compatibleWith: larger)
        XCTAssertSameFace(KQTypeScale.font(.messageMeta, text: AppearanceText(), traits: larger), system)
        XCTAssertFalse(KQTypeScale.sizesAreFixed(AppearanceText()))
        XCTAssertTrue(KQTypeScale.sizesAreFixed(xl))
    }

    /// The uses of the message size around message text follow it as the text does: the composer, the author's
    /// name, a quote and the time (design/DESIGN.md, "Type uses").
    func testTheComposerTheNamesTheQuotesAndTheTimesFollowTheMessageSize() throws {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        defer { ThemeAppearance.closeProfile() }
        ThemeAppearance.chooseText(AppearanceText(messageSize: 1.25, heavier: false, spacing: .normal), announce: false)
        // The sizes of the roles from the tokens, at L: the names inside a bubble take the roles of their uses
        // (f8310aee9: on a phone quote-name 13 and author-name 14), the quote's words the caption (13).
        func atL(_ role: KQFontRole) -> CGFloat {
            let points = KQFont.unscaled(role).pointSize
            let system = UIFontMetrics(forTextStyle: KQFont.textStyle(role)).scaledValue(for: points) / points
            return KQTypeScale.messagePoints(base: points, factor: 1.25, system: system)
        }

        // The quote's name, then its words (ChatReplyQuoteView adds them in this order).
        let labels = ChatReplyQuoteView(frame: .zero).subviews.compactMap { $0 as? UILabel }
        XCTAssertEqual(labels.count, 2)
        XCTAssertEqual(labels.first?.font.pointSize ?? 0, atL(KQTypeUse.quoteName.role), accuracy: 0.01)
        XCTAssertEqual(labels.last?.font.pointSize ?? 0, atL(.caption), accuracy: 0.01)

        let author = UILabel()
        AirEntryMetrics.show(author: "Aisha", color: .black, in: author)
        XCTAssertEqual(author.font.pointSize, atL(KQTypeUse.authorName.role), accuracy: 0.01)

        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let input = ChatInputView(theme: try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8)))
        input.useAirStyle()
        let field = try XCTUnwrap(KQTypeScaleTests.view(in: input) { $0.accessibilityIdentifier == "air.chat.field" }
                                  as? UITextView)
        XCTAssertEqual(field.font?.pointSize ?? 0, 20, accuracy: 0.01)

        // Back at M, the composer is the message role (the body before the kit v2's iOS column).
        ThemeAppearance.chooseText(AppearanceText(), announce: false)
        XCTAssertSameFace(KQTypeScale.font(.composer), KQFont.font(.message))
    }

    /// The interface size scales every role of the interface (KQFont) and the rows of the list, not the uses of the
    /// message size; it belongs to the profile (`type.interface`) and is put back with it.
    func testTheInterfaceSizeScalesTheInterfaceAndNotTheMessages() throws {
        var saved: String?
        ThemeAppearance.openProfile(stored: nil, before: .light) { saved = $0 }
        defer { ThemeAppearance.closeProfile() }
        XCTAssertEqual(KQFont.interfaceSize, 1)
        let composerAtM = KQTypeScale.font(.composer)
        var text = AppearanceText()
        text.interfaceSize = 1.25
        ThemeAppearance.chooseText(text, announce: false)
        XCTAssertEqual(KQFont.interfaceSize, 1.25)
        // The kit v2's iOS column: body 17 on 22.95, label 15 (tokens.json type).
        let body = KQFont.unscaled(.body).pointSize
        let labelPoints = KQFont.unscaled(.label).pointSize
        XCTAssertEqual(body, 17)
        XCTAssertEqual(labelPoints, 15)
        let system = UIFontMetrics(forTextStyle: .body).scaledValue(for: body) / body
        XCTAssertEqual(KQFont.font(.body).pointSize, KQTypeScale.rolePoints(default: body, factor: 1.25, system: system),
                       accuracy: 0.01)
        XCTAssertEqual(KQFont.font(.label, weight: 600).pointSize,
                       KQTypeScale.rolePoints(default: labelPoints, factor: 1.25,
                                              system: UIFontMetrics(forTextStyle: .subheadline).scaledValue(for: labelPoints) / labelPoints),
                       accuracy: 0.01)
        XCTAssertEqual(KQFont.lineHeight(.body), 22.95 * KQFont.font(.body).pointSize / body, accuracy: 0.01)
        XCTAssertEqual(KQTypeScale.font(.settingsTitle).pointSize, KQFont.font(.body).pointSize, accuracy: 0.01)
        XCTAssertSameFace(KQTypeScale.font(.composer), composerAtM)
        XCTAssertTrue(KQTypeScale.sizesAreFixed())
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        // The compact row grows by a quarter of its two lines (22.95 and 20.4 since the kit v2's iOS column).
        XCTAssertEqual(AirRowCell.minimumHeight(.compact, traits: usual), 56 + (22.95 + 20.4) * 0.25, accuracy: 0.01)

        let json = try XCTUnwrap(saved)
        XCTAssertEqual((try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])["type"]
                        as? [String: Any])?["interface"] as? Double, 1.25)
        ThemeAppearance.closeProfile()
        XCTAssertEqual(KQFont.interfaceSize, 1, "the sign-in is at M")
        ThemeAppearance.openProfile(stored: json, before: .light) { _ in }
        XCTAssertEqual(KQFont.interfaceSize, 1.25)
        // Out of its range a size is kept in it on reading.
        let read = try XCTUnwrap(AppearanceDocument(json: "{\"format\":\"khandaq-appearance\",\"version\":1,"
                                                    + "\"type\":{\"interface\":3.0}}"))
        XCTAssertEqual(read.text.interfaceSize, KQTypeScaleTokens.interfaceMax)
    }

    private static func view(in root: UIView, where match: (UIView) -> Bool) -> UIView? {
        if match(root) {
            return root
        }
        for child in root.subviews {
            if let found = view(in: child, where: match) {
                return found
            }
        }
        return nil
    }
}
