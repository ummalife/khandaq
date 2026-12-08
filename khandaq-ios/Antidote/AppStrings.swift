// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

// KHANDAQ (task 25, docs/APP-LANGUAGES.md): the app's words in a given language, read from the .lproj folders of the app's
// bundle by the app and by its push and share extensions alike, English for a key the language lacks; and what each
// language of the set writes (AppLanguageList, generated): its direction and its digits. Foundation only: the
// extensions compile this file and AppLanguageList.swift too.

import Foundation

enum AppStrings {
    /// The language every key has: the source of the translations.
    static let english = "en"

    /// The languages whose words the clients already out recognise in a message: a forward's line, the quote of a file
    /// in a reply (docs/APP-LANGUAGES.md 2.2, decision 5). A writer in any other language puts the English words there;
    /// every reader shows them in its own words.
    static let wireLanguages: Set<String> = ["en", "ru", "ar", "zh"]

    /// The language of the words a writer in `language` puts into a message.
    static func wireLanguage(_ language: String) -> String {
        return wireLanguages.contains(language) ? language : english
    }

    /// KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): the language the app speaks when it follows the phone, in the
    /// app and in both extensions: the first offered language a tag of `tags` names, the tags in the phone's order;
    /// English when none does. `offered` and the answer are named as iOS names them (AppLanguageList: pa-Arab for pnb).
    static func systemLanguage(_ tags: [String], offered: [String]) -> String {
        for tag in tags {
            if let language = offered.first(where: { names(tag, language: $0) }) {
                return language
            }
        }
        return english
    }

    /// Whether a tag of the phone's languages or of a locale ("pa-Arab-PK", "ku_TR") names `language`: one of the
    /// language's tags (AppLanguageList.systemTags) is the tag whole or followed by more subtags, and none of its
    /// notSystemTags is; case and "_" or "-" do not matter (tools/app-languages/gen_language_lists.py names, the
    /// reference). So pa and pa-IN, Punjabi in Gurmukhi, never name the Shahmukhi of the set, nor ku-Arab-IQ, Central
    /// Kurdish, its Kurmanji; any Chinese is zh, pt-PT is pt. A language outside the set has its own code as its tag.
    static func names(_ tag: String, language: String) -> Bool {
        let tag = tag.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "_", with: "-").lowercased()
        let begins = { (prefix: String) -> Bool in tag == prefix || tag.hasPrefix(prefix + "-") }
        let tags = AppLanguageList.systemTags[language] ?? [language.lowercased()]
        return tags.contains(where: begins) && !(AppLanguageList.notSystemTags[language] ?? []).contains(where: begins)
    }

    /// Whether `language` is written right to left (languages.json "dir", AppLanguageList): ar, ur, fa, ps and, since
    /// 09.12.2026, pa-Arab, sd and ug.
    static func isRightToLeft(_ language: String) -> Bool {
        return AppLanguageList.rightToLeft.contains(language)
    }

    /// The zero of the digits `language` writes its numbers in, the other nine follow it (docs/APP-LANGUAGES.md 2.5,
    /// decided; tools/app-languages/digits.json through AppLanguageList): Arabic-Indic in Arabic, Extended Arabic-Indic
    /// in Persian and Pashto, 0 to 9 in every other language and in a language outside the set.
    static func zeroDigit(_ language: String) -> Unicode.Scalar {
        return AppLanguageList.zeroDigits[language] ?? "0"
    }

    /// The CLDR name of the digits of `language`, as a locale's "numbers" keyword takes it: arab, arabext, latn.
    static func numberingSystem(_ language: String) -> String {
        return AppLanguageList.numberingSystems[language] ?? "latn"
    }

    /// `text` with each digit, 0 to 9, Arabic-Indic or Extended Arabic-Indic, written in the digits of `language`.
    static func digits(_ text: String, language: String) -> String {
        let target = zeroDigit(language)
        var scalars = String.UnicodeScalarView()
        var changed = false
        for scalar in text.unicodeScalars {
            if let value = digitValue(of: scalar), let wanted = Unicode.Scalar(target.value + value), wanted != scalar {
                scalars.append(wanted)
                changed = true
            }
            else {
                scalars.append(scalar)
            }
        }
        return changed ? String(scalars) : text
    }

    /// The value of a digit of the three systems `digits(_:language:)` writes, nil for anything else.
    static func digitValue(of scalar: Unicode.Scalar) -> UInt32? {
        for zero in ["0", "\u{0660}", "\u{06F0}"] as [Unicode.Scalar] where scalar.value >= zero.value
            && scalar.value <= zero.value + 9 {
            return scalar.value - zero.value
        }
        return nil
    }

    /// The words of `key` in `language`: from that language's .lproj, else from English's, else the key itself. A key of
    /// Localizable.stringsdict comes as its format, which String(format:locale:) writes in the plural forms of the
    /// locale it is given.
    static func string(_ key: String, language: String) -> String {
        if let found = lookUp(key, in: table(language)) {
            return found
        }
        if language != english, let found = lookUp(key, in: table(english)) {
            return found
        }
        return key
    }

    /// The .lproj of `language` in the app's bundle; nil for a language the app does not hold.
    static func table(_ language: String) -> Bundle? {
        tablesLock.lock()
        defer {
            tablesLock.unlock()
        }
        if let known = tables[language] {
            return known
        }
        let found = appBundle.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:))
        tables[language] = .some(found)
        return found
    }

    /// Reads the words of `language` from `table` from now on, as if the app held it; nil gives the language back to the
    /// app's bundle. For the tests of a language the bundle does not hold (its words must not reach the wire).
    static func setTable(_ table: Bundle?, for language: String) {
        tablesLock.lock()
        defer {
            tablesLock.unlock()
        }
        if let table = table {
            tables[language] = .some(table)
        }
        else {
            tables[language] = nil
        }
    }

    /// The app's bundle: the main bundle in the app, the app that holds the extension in an extension (it lies in the
    /// app's PlugIns folder).
    static let appBundle: Bundle = {
        let main = Bundle.main
        return containingApp(of: main.bundleURL).flatMap { Bundle(url: $0) } ?? main
    }()

    /// The app an extension at `bundleURL` lies in (its PlugIns folder); nil for a bundle that is no extension.
    static func containingApp(of bundleURL: URL) -> URL? {
        guard bundleURL.pathExtension == "appex" else {
            return nil
        }
        let app = bundleURL.deletingLastPathComponent().deletingLastPathComponent()
        return app.pathExtension == "app" ? app : nil
    }

    /// What a table gives for a key it lacks: no text of ours holds a NUL.
    static let missing = "\u{0}"

    private static func lookUp(_ key: String, in table: Bundle?) -> String? {
        guard let table = table else {
            return nil
        }
        let found = table.localizedString(forKey: key, value: missing, table: nil)
        return found == missing ? nil : found
    }

    private static let tablesLock = NSLock()
    private static var tables: [String: Bundle?] = [:]
}
