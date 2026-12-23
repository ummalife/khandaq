// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (accessibility B, APP-12, docs/SPOKEN.md): what VoiceOver hears between the parts of one text the app puts
/// together for it, in the language of the app: between the parts of a list ("Amina, online"; "،" in Arabic, "、" in
/// Japanese), between a label and what it labels ("Pinned Message: See you at five"), and between two sentences ("۔" in
/// Urdu). The code wrote ", ", ": " and ". " in every language. Each separator is the text between the two places of a
/// format of the language (air_spoken_parts_format, air_spoken_label_format, air_spoken_sentences_format), so the
/// translation memory holds it as it holds the language's other formats of two parts, as Android's SpokenJoin reads
/// it. Only the separator comes from here: each place keeps its own rule for a part that is empty or ends with a full
/// stop.
struct SpokenJoin: Equatable {
    private static let first = "%1$@"
    private static let second = "%2$@"

    /// The separators the code wrote before, those of English: where a format breaks rule 2, and for a test.
    static let english = SpokenJoin(parts: ", ", afterLabel: ": ", sentences: ". ")

    /// Between the parts of a list: ", " in English.
    let parts: String
    /// Between a label and what it labels: ": " in English. Not `label`, which the literal ratchet of the appearance
    /// (scripts/check-appearance-literals.py) reads as the system's colour.
    let afterLabel: String
    /// Between two sentences: ". " in English.
    let sentences: String

    /// The separators of the app's language as it is now (AppLanguage): read as a text is said, so a change of the
    /// language is heard at once (docs/SPOKEN.md, rule 3).
    static var current: SpokenJoin {
        return SpokenJoin(parts: between(format(of: "air_spoken_parts_format"), otherwise: english.parts),
                          afterLabel: between(format(of: "air_spoken_label_format"), otherwise: english.afterLabel),
                          sentences: between(format(of: "air_spoken_sentences_format"), otherwise: english.sentences))
    }

    /// The text between the two places of `format`: ", " of "%1$@, %2$@", "،" and its space of "%1$@، %2$@";
    /// `otherwise` for a format that is not the first place, a separator and the second place, in that order (rule 2).
    static func between(_ format: String?, otherwise: String) -> String {
        guard let format = format, format.hasPrefix(first), format.hasSuffix(second),
              format.count > first.count + second.count else {
            return otherwise
        }
        let separator = String(format.dropFirst(first.count).dropLast(second.count))
        return separator.contains("%") ? otherwise : separator
    }

    /// The words of `key` as the app's language has them, the places of the format as they are.
    private static func format(of key: String) -> String {
        return NSLocalizedString(key, tableName: nil, bundle: Bundle.main, value: "", comment: "")
    }
}
